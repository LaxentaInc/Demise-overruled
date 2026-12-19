package wtf.demise.features.modules.impl.misc;

import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.network.Packet;
import net.minecraft.network.play.client.C03PacketPlayer;
import net.minecraft.network.play.client.C08PacketPlayerBlockPlacement;
import net.minecraft.network.play.server.S08PacketPlayerPosLook;
import net.minecraft.network.play.server.S23PacketBlockChange;
import net.minecraft.util.MathHelper;
import org.lwjglx.input.Keyboard;
import org.lwjglx.input.Mouse;
import wtf.demise.Demise;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.packet.PacketEvent;
import wtf.demise.events.impl.player.UpdateEvent;
import wtf.demise.events.impl.render.Render2DEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.gui.font.Fonts;
import wtf.demise.utils.misc.ChatUtils;

import java.awt.*;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;

@ModuleInfo(name = "TellyRecorder", description = "Per-ms Telly bridging telemetry recorder flushed live to telly_recording.txt.")
public class TellyRecorder extends Module {
    private PrintWriter writer = null;
    private long startMs = 0L;
    private long lastSampleMs = 0L;
    private int sampleCount = 0;
    private int tickCounter = 0;
    private float initialYaw = 0.0f;
    private float lastSentYaw = 0.0f;
    private boolean hasLastSentYaw = false;
    private boolean isRecording = false;

    @Override
    public void onEnable() {
        if (mc.thePlayer == null) {
            return;
        }
        startMs = System.currentTimeMillis();
        lastSampleMs = startMs;
        sampleCount = 0;
        tickCounter = 0;
        initialYaw = mc.thePlayer.rotationYaw;
        lastSentYaw = mc.thePlayer.rotationYaw;
        hasLastSentYaw = false;

        try {
            File saveFile = new File(Demise.INSTANCE.getMainDir(), "telly_recording.txt");
            if (saveFile.getParentFile() != null) {
                saveFile.getParentFile().mkdirs();
            }
            writer = new PrintWriter(new FileWriter(saveFile, false), true);
            writer.println("=== TELLY BRIDGE MS-BY-MS TELEMETRY LOG ===");
            writer.println("InitialYaw=" + String.format("%.2f", initialYaw));
            writer.println("TimeMs | dtMs | Tick | Air | Gnd | PosX     | PosY    | PosZ     | VelXZ  | VelY   | Yaw    | Pitch  | W | A | S | D | Spc | LMB | RMB");
            isRecording = true;
            ChatUtils.sendMessageClient("TellyRecorder started (per-ms live flush): " + saveFile.getAbsolutePath());
        } catch (IOException e) {
            ChatUtils.sendMessageClient("Failed to open telly_recording.txt: " + e.getMessage());
            isRecording = false;
        }
    }

    @Override
    public void onDisable() {
        isRecording = false;
        if (writer != null) {
            writer.println("=== END samples=" + sampleCount + " ticks=" + tickCounter + " ===");
            writer.flush();
            writer.close();
            writer = null;
        }
        ChatUtils.sendMessageClient("TellyRecorder stopped. Saved " + sampleCount + " ms-samples.");
    }

    @EventTarget
    public void onUpdate(UpdateEvent e) {
        if (isRecording) {
            tickCounter++;
        }
    }

    // captures server setbacks (s08), ghost-block reverts (s23), outgoing placements (c08), and large c03 yaw snaps
    @EventTarget
    public void onPacket(PacketEvent e) {
        if (!isRecording || mc.thePlayer == null || writer == null) {
            return;
        }

        long elapsed = System.currentTimeMillis() - startMs;
        int pingMs = getPingMs();
        Packet<?> pkt = e.getPacket();

        if (e.getState() == PacketEvent.State.OUTGOING) {
            if (pkt instanceof C08PacketPlayerBlockPlacement) {
                C08PacketPlayerBlockPlacement c08 = (C08PacketPlayerBlockPlacement) pkt;
                if (c08.getPlacedBlockDirection() != 255) {
                    writer.printf("#EVT %6d C08_PLACE pos=(%d,%d,%d) dir=%d yaw=%.1f pit=%.1f ping=%dms%n",
                            elapsed, c08.getPosition().getX(), c08.getPosition().getY(), c08.getPosition().getZ(),
                            c08.getPlacedBlockDirection(), mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch, pingMs);
                }
            } else if (pkt instanceof C03PacketPlayer) {
                C03PacketPlayer c03 = (C03PacketPlayer) pkt;
                if (c03.getRotating()) {
                    float yaw = c03.getYaw();
                    if (hasLastSentYaw) {
                        float dYaw = Math.abs(MathHelper.wrapAngleTo180_float(yaw - lastSentYaw));
                        if (dYaw >= 120.0f) {
                            writer.printf("#EVT %6d C03_SNAP dYaw=%.1f from=%.1f to=%.1f gnd=%b ping=%dms%n",
                                    elapsed, dYaw, lastSentYaw, yaw, c03.isOnGround(), pingMs);
                        }
                    }
                    lastSentYaw = yaw;
                    hasLastSentYaw = true;
                }
            }
        } else if (e.getState() == PacketEvent.State.INCOMING) {
            if (pkt instanceof S08PacketPlayerPosLook) {
                S08PacketPlayerPosLook s08 = (S08PacketPlayerPosLook) pkt;
                double dist = Math.sqrt(
                        Math.pow(s08.getX() - mc.thePlayer.posX, 2)
                                + Math.pow(s08.getY() - mc.thePlayer.posY, 2)
                                + Math.pow(s08.getZ() - mc.thePlayer.posZ, 2));
                writer.printf("#EVT %6d S08_SETBACK srv=(%.2f,%.2f,%.2f) cli=(%.2f,%.2f,%.2f) dist=%.2f srvYaw=%.1f ping=%dms%n",
                        elapsed, s08.getX(), s08.getY(), s08.getZ(),
                        mc.thePlayer.posX, mc.thePlayer.posY, mc.thePlayer.posZ,
                        dist, s08.getYaw(), pingMs);
            } else if (pkt instanceof S23PacketBlockChange) {
                S23PacketBlockChange s23 = (S23PacketBlockChange) pkt;
                if (s23.getBlockPosition() != null && mc.thePlayer.getDistanceSq(s23.getBlockPosition()) <= 64.0) {
                    String blkName = s23.getBlockState() != null && s23.getBlockState().getBlock() != null
                            ? s23.getBlockState().getBlock().getUnlocalizedName()
                            : "null";
                    writer.printf("#EVT %6d S23_BLOCK pos=(%d,%d,%d) blk=%s ping=%dms%n",
                            elapsed, s23.getBlockPosition().getX(), s23.getBlockPosition().getY(),
                            s23.getBlockPosition().getZ(), blkName, pingMs);
                }
            }
        }
    }

    private int getPingMs() {
        if (mc.getNetHandler() == null || mc.thePlayer == null) {
            return -1;
        }
        NetworkPlayerInfo info = mc.getNetHandler().getPlayerInfo(mc.thePlayer.getUniqueID());
        return info != null ? info.getResponseTime() : -1;
    }

    // logs every rendered frame with exact ms delta so camera turns and key timings are captured sub-tick
    @EventTarget
    public void onRender2D(Render2DEvent e) {
        if (!isRecording || mc.thePlayer == null || writer == null) {
            return;
        }

        long now = System.currentTimeMillis();
        long elapsed = now - startMs;
        long dt = now - lastSampleMs;
        lastSampleMs = now;
        sampleCount++;

        double velXZ = Math.hypot(mc.thePlayer.motionX, mc.thePlayer.motionZ);
        boolean pressW = Keyboard.isKeyDown(mc.gameSettings.keyBindForward.getKeyCode());
        boolean pressA = Keyboard.isKeyDown(mc.gameSettings.keyBindLeft.getKeyCode());
        boolean pressS = Keyboard.isKeyDown(mc.gameSettings.keyBindBack.getKeyCode());
        boolean pressD = Keyboard.isKeyDown(mc.gameSettings.keyBindRight.getKeyCode());
        boolean pressSpc = Keyboard.isKeyDown(mc.gameSettings.keyBindJump.getKeyCode());
        boolean lmb = Mouse.isButtonDown(0);
        boolean rmb = Mouse.isButtonDown(1);

        writer.printf("%6d | %4d | %4d | %3d | %-3b | %8.3f | %7.3f | %8.3f | %6.3f | %6.3f | %6.1f | %6.1f | %c | %c | %c | %c |  %c  |  %c  |  %c%n",
                elapsed, dt, tickCounter, mc.thePlayer.offGroundTicks, mc.thePlayer.onGround,
                mc.thePlayer.posX, mc.thePlayer.posY, mc.thePlayer.posZ,
                velXZ, mc.thePlayer.motionY,
                mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch,
                pressW ? '1' : '0', pressA ? '1' : '0', pressS ? '1' : '0', pressD ? '1' : '0',
                pressSpc ? '1' : '0', lmb ? '1' : '0', rmb ? '1' : '0');

        ScaledResolution sr = new ScaledResolution(mc);
        String infoText = String.format("TELLY REC [+%dms] Samples: %d | Air: %d | Yaw: %.1f | Pitch: %.1f",
                elapsed, sampleCount, mc.thePlayer.offGroundTicks, mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch);
        Fonts.interMedium.get(16).drawStringWithShadow(infoText, 10, sr.getScaledHeight() - 40, Color.GREEN.getRGB());
    }
}
