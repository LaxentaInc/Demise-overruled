package wtf.demise.gui.altmanager.proxy;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelDuplexHandler;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import io.netty.util.ReferenceCountUtil;
import org.apache.commons.lang3.StringUtils;

import java.net.InetAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.Queue;

// rfc 1928 / rfc 1929 socks5 handshake handler for netty 4.0.x, buffering outbound minecraft packets until the tunnel opens
public final class Socks5ProxyHandler extends ChannelDuplexHandler {
    private enum State {
        GREETING,
        AUTH,
        CONNECT,
        CONNECTED,
        FAILED
    }

    private final InetAddress targetAddress;
    private final int targetPort;
    private final String username;
    private final String password;

    private State state = State.GREETING;
    private final Queue<PendingWrite> pendingWrites = new ArrayDeque<>();
    private ByteBuf readAccum = null;

    public Socks5ProxyHandler(InetAddress targetAddress, int targetPort, String username, String password) {
        this.targetAddress = targetAddress;
        this.targetPort = targetPort;
        this.username = username;
        this.password = password;
    }

    @Override
    public void channelActive(ChannelHandlerContext ctx) throws Exception {
        sendGreeting(ctx);
        super.channelActive(ctx);
    }

    private void sendGreeting(ChannelHandlerContext ctx) {
        boolean hasAuth = StringUtils.isNotBlank(username);
        ByteBuf buf = ctx.alloc().buffer(hasAuth ? 4 : 3);
        buf.writeByte(0x05);
        if (hasAuth) {
            buf.writeByte(0x02);
            buf.writeByte(0x00);
            buf.writeByte(0x02);
        } else {
            buf.writeByte(0x01);
            buf.writeByte(0x00);
        }
        ctx.writeAndFlush(buf);
    }

    private void sendAuth(ChannelHandlerContext ctx) {
        byte[] u = (username != null ? username : "").getBytes(StandardCharsets.UTF_8);
        byte[] p = (password != null ? password : "").getBytes(StandardCharsets.UTF_8);
        ByteBuf buf = ctx.alloc().buffer(3 + u.length + p.length);
        buf.writeByte(0x01);
        buf.writeByte(u.length & 0xFF);
        buf.writeBytes(u);
        buf.writeByte(p.length & 0xFF);
        buf.writeBytes(p);
        ctx.writeAndFlush(buf);
    }

    private void sendConnect(ChannelHandlerContext ctx) {
        byte[] addr = targetAddress.getAddress();
        boolean ipv6 = addr.length == 16;
        ByteBuf buf = ctx.alloc().buffer(6 + addr.length);
        buf.writeByte(0x05);
        buf.writeByte(0x01); // connect command
        buf.writeByte(0x00); // reserved
        buf.writeByte(ipv6 ? 0x04 : 0x01);
        buf.writeBytes(addr);
        buf.writeShort(targetPort & 0xFFFF);
        ctx.writeAndFlush(buf);
    }

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) throws Exception {
        if (state == State.CONNECTED) {
            ctx.fireChannelRead(msg);
            return;
        }
        if (!(msg instanceof ByteBuf)) {
            ctx.fireChannelRead(msg);
            return;
        }

        ByteBuf incoming = (ByteBuf) msg;
        if (readAccum == null) {
            readAccum = ctx.alloc().buffer(incoming.readableBytes());
        }
        readAccum.writeBytes(incoming);
        incoming.release();

        try {
            if (state == State.GREETING) {
                if (readAccum.readableBytes() < 2) return;
                byte ver = readAccum.readByte();
                byte method = readAccum.readByte();
                if (ver != 0x05 || (method & 0xFF) == 0xFF) {
                    fail(ctx, new IllegalStateException("SOCKS5 greeting rejected: ver=" + ver + " method=" + method));
                    return;
                }
                if (method == 0x02) {
                    state = State.AUTH;
                    sendAuth(ctx);
                } else if (method == 0x00) {
                    state = State.CONNECT;
                    sendConnect(ctx);
                } else {
                    fail(ctx, new IllegalStateException("Unsupported SOCKS5 auth method: " + method));
                    return;
                }
            }

            if (state == State.AUTH) {
                if (readAccum.readableBytes() < 2) return;
                byte authVer = readAccum.readByte();
                byte status = readAccum.readByte();
                if (authVer != 0x01 || status != 0x00) {
                    fail(ctx, new IllegalStateException("SOCKS5 authentication failed: status=" + status));
                    return;
                }
                state = State.CONNECT;
                sendConnect(ctx);
            }

            if (state == State.CONNECT) {
                if (readAccum.readableBytes() < 4) return;
                readAccum.markReaderIndex();
                byte ver = readAccum.readByte();
                byte rep = readAccum.readByte();
                readAccum.readByte(); // reserved
                byte atyp = readAccum.readByte();

                int addrLen;
                if (atyp == 0x01) {
                    addrLen = 4;
                } else if (atyp == 0x04) {
                    addrLen = 16;
                } else if (atyp == 0x03) {
                    if (readAccum.readableBytes() < 1) {
                        readAccum.resetReaderIndex();
                        return;
                    }
                    addrLen = readAccum.readUnsignedByte();
                } else {
                    fail(ctx, new IllegalStateException("Invalid SOCKS5 ATYP: " + atyp));
                    return;
                }

                if (readAccum.readableBytes() < addrLen + 2) {
                    readAccum.resetReaderIndex();
                    return;
                }
                readAccum.skipBytes(addrLen + 2);

                if (ver != 0x05 || rep != 0x00) {
                    fail(ctx, new IllegalStateException("SOCKS5 CONNECT failed: rep=" + rep));
                    return;
                }

                state = State.CONNECTED;
                flushPendingWrites(ctx);
                if (readAccum.isReadable()) {
                    ByteBuf trailing = readAccum.readBytes(readAccum.readableBytes());
                    releaseAccum();
                    ctx.pipeline().remove(this);
                    ctx.fireChannelRead(trailing);
                } else {
                    releaseAccum();
                    ctx.pipeline().remove(this);
                }
            }
        } catch (Throwable t) {
            fail(ctx, t);
        }
    }

    @Override
    public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
        if (state == State.CONNECTED) {
            ctx.write(msg, promise);
            return;
        }
        if (state == State.FAILED) {
            ReferenceCountUtil.release(msg);
            promise.setFailure(new IllegalStateException("SOCKS5 proxy tunnel failed"));
            return;
        }
        pendingWrites.add(new PendingWrite(msg, promise));
    }

    @Override
    public void flush(ChannelHandlerContext ctx) throws Exception {
        if (state == State.CONNECTED) {
            ctx.flush();
        }
    }

    @Override
    public void handlerRemoved(ChannelHandlerContext ctx) {
        releaseAccum();
    }

    @Override
    public void exceptionCaught(ChannelHandlerContext ctx, Throwable cause) {
        fail(ctx, cause);
        ctx.fireExceptionCaught(cause);
    }

    private void flushPendingWrites(ChannelHandlerContext ctx) {
        boolean hadWrites = !pendingWrites.isEmpty();
        while (!pendingWrites.isEmpty()) {
            PendingWrite pw = pendingWrites.poll();
            ctx.write(pw.msg, pw.promise);
        }
        if (hadWrites) {
            ctx.flush();
        }
    }

    private void fail(ChannelHandlerContext ctx, Throwable cause) {
        if (state == State.FAILED) {
            return;
        }
        state = State.FAILED;
        releaseAccum();
        while (!pendingWrites.isEmpty()) {
            PendingWrite pw = pendingWrites.poll();
            ReferenceCountUtil.release(pw.msg);
            pw.promise.tryFailure(cause);
        }
        ctx.close();
    }

    private void releaseAccum() {
        if (readAccum != null) {
            readAccum.release();
            readAccum = null;
        }
    }

    private static final class PendingWrite {
        final Object msg;
        final ChannelPromise promise;

        PendingWrite(Object msg, ChannelPromise promise) {
            this.msg = msg;
            this.promise = promise;
        }
    }
}
