package wtf.demise.features.modules.impl.misc;

import net.minecraft.block.BlockAir;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.network.Packet;
import net.minecraft.network.play.client.C08PacketPlayerBlockPlacement;
import net.minecraft.network.play.server.S08PacketPlayerPosLook;
import net.minecraft.network.play.server.S23PacketBlockChange;
import net.minecraft.network.play.server.S32PacketConfirmTransaction;
import net.minecraft.network.play.server.S3FPacketCustomPayload;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import org.lwjglx.input.Mouse;
import wtf.demise.Demise;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.packet.PacketEvent;
import wtf.demise.events.impl.player.UpdateEvent;
import wtf.demise.events.impl.render.Render2DEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.modules.impl.player.TellyBridge;
import wtf.demise.gui.font.Fonts;
import wtf.demise.utils.misc.ChatUtils;

import java.awt.*;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;

@ModuleInfo(name = "TellyRecorder", description = "Straightforward BOT vs HUMAN telly telemetry for turn scaling, relax timing, and snap diagnosis.")
public class TellyRecorder extends Module {
    private PrintWriter writer = null;
    private boolean isRecording = false;

    private long startMs = 0L;
    private long lastFrameMs = 0L;
    private float prevFrameYaw = 0.0f;
    private float prevFramePitch = 0.0f;
    private float prevTickYaw = 0.0f;
    private float prevTickPitch = 0.0f;

    private float bridgeYaw = 0.0f;
    private int bridgeY = 0;
    private boolean wasOnGround = true;
    private long lastLandMs = 0L;

    private int cycleCounter = 0;
    private int chainBlocks = 0;
    private int bestChainBlocks = 0;
    private int totalSetbacks = 0;
    private int totalGhostBlocks = 0;
    private int s32Count = 0;
    private long lastS32Ms = 0L;
    private long s32IntervalSum = 0L;
    private int s32IntervalCount = 0;
    private String serverBrand = "unknown";
    private final Map<BlockPos, Long> recentPlaces = new HashMap<BlockPos, Long>();
    private final Map<String, ActorStats> profileStats = new LinkedHashMap<String, ActorStats>();
    private CycleData activeCycle = null;

    private final ActorStats botStats = new ActorStats("BOT");
    private final ActorStats humanStats = new ActorStats("HUMAN");

    @Override
    public void onEnable() {
        if (mc.thePlayer == null) {
            return;
        }
        resetState();
        long now = System.currentTimeMillis();
        startMs = now;
        lastFrameMs = now;
        lastLandMs = now;
        bridgeYaw = Math.round(mc.thePlayer.rotationYaw / 90.0f) * 90.0f;
        bridgeY = (int) Math.floor(mc.thePlayer.posY - 1.0);
        prevFrameYaw = mc.thePlayer.rotationYaw;
        prevFramePitch = mc.thePlayer.rotationPitch;
        prevTickYaw = mc.thePlayer.rotationYaw;
        prevTickPitch = mc.thePlayer.rotationPitch;
        wasOnGround = mc.thePlayer.onGround;

        try {
            File saveFile = new File(Demise.INSTANCE.getMainDir(), "telly_recording.txt");
            if (saveFile.getParentFile() != null) {
                saveFile.getParentFile().mkdirs();
            }
            // clear previous recording on each enable so every file is one clean session
            writer = new PrintWriter(new FileWriter(saveFile, false), true);
            float gcd = getGcdStep();
            writer.println("=== TELLY BRIDGE LOG (BOT vs HUMAN) ===");
            writer.printf("#CONFIG bridgeYaw=%.1f mouseSens=%.3f degPerCount=%.5f%n",
                    bridgeYaw, mc.gameSettings.mouseSensitivity, gcd);
            isRecording = true;
            ChatUtils.sendMessageClient("TellyRecorder started -> " + saveFile.getName());
        } catch (IOException e) {
            ChatUtils.sendMessageClient("Failed to open telly_recording.txt: " + e.getMessage());
            isRecording = false;
        }
    }

    @Override
    public void onDisable() {
        isRecording = false;
        if (activeCycle != null) {
            finishCycle(activeCycle, "STOPPED");
            activeCycle = null;
        }
        if (writer != null) {
            writeSummary();
            writer.flush();
            writer.close();
            writer = null;
        }
        ChatUtils.sendMessageClient(String.format(
                "TellyRecorder stopped. Best=%d blk | BOT=%d cyc | HUMAN=%d cyc | S08=%d",
                bestChainBlocks, botStats.cycles, humanStats.cycles, totalSetbacks));
    }

    private void resetState() {
        cycleCounter = 0;
        chainBlocks = 0;
        bestChainBlocks = 0;
        totalSetbacks = 0;
        totalGhostBlocks = 0;
        s32Count = 0;
        lastS32Ms = 0L;
        s32IntervalSum = 0L;
        s32IntervalCount = 0;
        serverBrand = "unknown";
        recentPlaces.clear();
        profileStats.clear();
        activeCycle = null;
        botStats.reset();
        humanStats.reset();
    }

    private String getActiveProfile() {
        if (!isBotActive()) {
            return "HUMAN";
        }
        TellyBridge tb = getModule(TellyBridge.class);
        if (tb != null && tb.isActive()) {
            return tb.getActiveProfileName();
        }
        return "BOT";
    }

    // bot mode is active whenever TellyBridge controls inputs or both mouse buttons are held
    private boolean isBotActive() {
        TellyBridge tb = getModule(TellyBridge.class);
        if (tb != null && tb.isActive()) {
            return true;
        }
        return Mouse.isButtonDown(0) && Mouse.isButtonDown(1);
    }

    // builds a compact string of active movement keys matching what the client sends this tick
    private String formatKeys() {
        StringBuilder sb = new StringBuilder();
        if (mc.gameSettings.keyBindForward.isKeyDown()) sb.append('W');
        if (mc.gameSettings.keyBindBack.isKeyDown()) sb.append('S');
        if (mc.gameSettings.keyBindLeft.isKeyDown()) sb.append('A');
        if (mc.gameSettings.keyBindRight.isKeyDown()) sb.append('D');
        if (mc.gameSettings.keyBindJump.isKeyDown()) sb.append('J');
        if (mc.gameSettings.keyBindSprint.isKeyDown()) sb.append('+');
        if (mc.gameSettings.keyBindSneak.isKeyDown()) sb.append('_');
        return sb.length() == 0 ? "-" : sb.toString();
    }

    private float getGcdStep() {
        float sens = mc.gameSettings.mouseSensitivity * 0.6f + 0.2f;
        return sens * sens * sens * 8.0f * 0.15f;
    }

    @EventTarget
    public void onUpdate(UpdateEvent e) {
        if (!isRecording || mc.thePlayer == null || mc.theWorld == null) {
            return;
        }

        long now = System.currentTimeMillis();
        boolean onGround = mc.thePlayer.onGround;
        boolean bot = isBotActive();

        float tickDYaw = mc.thePlayer.rotationYaw - prevTickYaw;
        float tickDPit = mc.thePlayer.rotationPitch - prevTickPitch;
        prevTickYaw = mc.thePlayer.rotationYaw;
        prevTickPitch = mc.thePlayer.rotationPitch;

        if (wasOnGround && !onGround) {
            // finalize previous cycle's ground return tracking right before starting the new jump cycle
            if (activeCycle != null) {
                finishCycle(activeCycle, "CHAIN");
                activeCycle = null;
            }
            if (Math.abs(mc.thePlayer.motionY) > 0.15 || mc.thePlayer.posY > bridgeY + 1.02) {
                long pauseMs = now - lastLandMs;
                float jumpYawErr = Math.abs(MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - bridgeYaw));
                activeCycle = new CycleData(++cycleCounter, bot ? "BOT" : "HUMAN", getActiveProfile(), now, pauseMs, jumpYawErr, mc.thePlayer.rotationYaw);
                if (writer != null) {
                    double hSpd = Math.hypot(mc.thePlayer.motionX, mc.thePlayer.motionZ);
                    writer.printf("#JUMP cyc=%d act=%s pause=%dms yaw=%.1f pit=%.1f relYaw=%.1f keys=%s spd=%.3f v=(%.3f,%.3f,%.3f)%n",
                            activeCycle.id, activeCycle.actor, pauseMs,
                            mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch,
                            MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - bridgeYaw),
                            formatKeys(), hSpd, mc.thePlayer.motionX, mc.thePlayer.motionY, mc.thePlayer.motionZ);
                }
            }
        }

        if (activeCycle != null) {
            if (bot) {
                activeCycle.actor = "BOT";
                activeCycle.profile = getActiveProfile();
            }
            activeCycle.recordTick(now, tickDYaw, tickDPit, mc.thePlayer.rotationYaw, bridgeYaw, onGround);

            if (!wasOnGround && onGround) {
                lastLandMs = now;
                bridgeY = (int) Math.floor(mc.thePlayer.posY - 1.0);
                activeCycle.landed = true;
                activeCycle.landMs = now;
                activeCycle.landYawErr = Math.abs(MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - bridgeYaw));
                if (writer != null) {
                    double hSpd = Math.hypot(mc.thePlayer.motionX, mc.thePlayer.motionZ);
                    writer.printf("#LAND cyc=%d act=%s air=%dms yaw=%.1f pit=%.1f relYaw=%.1f keys=%s spd=%.3f v=(%.3f,%.3f,%.3f)%n",
                            activeCycle.id, activeCycle.actor, (now - activeCycle.takeoffMs),
                            mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch,
                            MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - bridgeYaw),
                            formatKeys(), hSpd, mc.thePlayer.motionX, mc.thePlayer.motionY, mc.thePlayer.motionZ);
                }
            } else if (!onGround && mc.thePlayer.posY < bridgeY - 2.0) {
                finishCycle(activeCycle, "FELL");
                activeCycle = null;
                chainBlocks = 0;
            } else if (activeCycle.landed && (now - activeCycle.landMs >= 450L || activeCycle.returnComplete)) {
                finishCycle(activeCycle, "CHAIN");
                activeCycle = null;
            }
        } else if (onGround) {
            bridgeY = (int) Math.floor(mc.thePlayer.posY - 1.0);
            if (!wasOnGround) {
                lastLandMs = now;
            }
            // reset chain counter if the player stopped bridging on ground for over 1.8s
            if (now - lastLandMs > 1800L) {
                chainBlocks = 0;
            }
        }

        wasOnGround = onGround;
    }

    @EventTarget
    public void onRender2D(Render2DEvent e) {
        if (!isRecording || mc.thePlayer == null || mc.theWorld == null || mc.gameSettings == null) {
            return;
        }

        long now = System.currentTimeMillis();
        float dtSec = Math.max(0.001f, (now - lastFrameMs) / 1000.0f);
        lastFrameMs = now;

        float dYaw = mc.thePlayer.rotationYaw - prevFrameYaw;
        float dPit = mc.thePlayer.rotationPitch - prevFramePitch;
        prevFrameYaw = mc.thePlayer.rotationYaw;
        prevFramePitch = mc.thePlayer.rotationPitch;

        float degS = (float) Math.hypot(dYaw, dPit) / dtSec;
        float gcd = Math.max(0.0001f, getGcdStep());
        float countsS = ((float) Math.hypot(dYaw, dPit) / gcd) / dtSec;

        CycleData localCycle = activeCycle;
        if (localCycle != null) {
            localCycle.recordFrame(now, dYaw, dPit, degS, countsS, mc.thePlayer.rotationYaw);
        }

        ScaledResolution sr = new ScaledResolution(mc);
        String act = isBotActive() ? ("BOT:" + getActiveProfile()) : "HUMAN";
        int color = isBotActive() ? new Color(255, 170, 60).getRGB() : Color.GREEN.getRGB();
        String hud = String.format("TELLY REC [%s] Chain: %d | Best: %d | S08: %d | Ghost: %d",
                act, chainBlocks, bestChainBlocks, totalSetbacks, totalGhostBlocks);
        if (Fonts.interMedium != null && Fonts.interMedium.get(15) != null) {
            Fonts.interMedium.get(15).drawStringWithShadow(hud, sr.getScaledWidth() / 2.0f - 140, sr.getScaledHeight() - 62, color);
        }
    }

    @EventTarget
    public void onPacket(PacketEvent e) {
        if (!isRecording || mc.thePlayer == null || mc.theWorld == null) {
            return;
        }
        Packet<?> packet = e.getPacket();

        if (packet instanceof C08PacketPlayerBlockPlacement && e.getState() == PacketEvent.State.OUTGOING) {
            C08PacketPlayerBlockPlacement p = (C08PacketPlayerBlockPlacement) packet;
            if (p.getPosition() == null || p.getPlacedBlockDirection() == 255 || p.getStack() == null) {
                return;
            }
            EnumFacing dir = EnumFacing.getFront(p.getPlacedBlockDirection());
            BlockPos placed = p.getPosition().offset(dir);
            if (!(mc.theWorld.getBlockState(placed).getBlock() instanceof BlockAir)) {
                return;
            }
            chainBlocks++;
            if (chainBlocks > bestChainBlocks) {
                bestChainBlocks = chainBlocks;
            }
            recentPlaces.put(placed, System.currentTimeMillis());
            if (activeCycle != null) {
                double u = 0.5;
                double v = 0.5;
                MovingObjectPosition mop = mc.objectMouseOver;
                if (mop != null && mop.hitVec != null) {
                    Vec3 hit = mop.hitVec;
                    double lx = MathHelper.clamp_double(hit.xCoord - p.getPosition().getX(), 0.0, 1.0);
                    double ly = MathHelper.clamp_double(hit.yCoord - p.getPosition().getY(), 0.0, 1.0);
                    double lz = MathHelper.clamp_double(hit.zCoord - p.getPosition().getZ(), 0.0, 1.0);
                    if (dir == EnumFacing.UP || dir == EnumFacing.DOWN) {
                        u = lx;
                        v = lz;
                    } else if (dir == EnumFacing.NORTH || dir == EnumFacing.SOUTH) {
                        u = lx;
                        v = ly;
                    } else {
                        u = lz;
                        v = ly;
                    }
                }
                activeCycle.recordPlace(u, v, mc.thePlayer.rotationPitch);
                if (writer != null) {
                    long airMs = System.currentTimeMillis() - activeCycle.takeoffMs;
                    double hSpd = Math.hypot(mc.thePlayer.motionX, mc.thePlayer.motionZ);
                    writer.printf("#PLACE cyc=%d act=%s air=%dms yaw=%.1f pit=%.1f relYaw=%.1f keys=%s spd=%.3f v=(%.3f,%.3f,%.3f) face=%s uv=(%.2f,%.2f) gnd=%s%n",
                            activeCycle.id, activeCycle.actor, airMs,
                            mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch,
                            MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - bridgeYaw),
                            formatKeys(), hSpd, mc.thePlayer.motionX, mc.thePlayer.motionY, mc.thePlayer.motionZ,
                            dir.getName(), u, v, mc.thePlayer.onGround);
                }
            }
        } else if (packet instanceof S08PacketPlayerPosLook && e.getState() == PacketEvent.State.INCOMING) {
            S08PacketPlayerPosLook s08 = (S08PacketPlayerPosLook) packet;
            totalSetbacks++;
            double dx = s08.getX() - mc.thePlayer.posX;
            double dy = s08.getY() - mc.thePlayer.posY;
            double dz = s08.getZ() - mc.thePlayer.posZ;
            double dist = Math.hypot(dx, dz);
            String prof = activeCycle != null ? activeCycle.profile : getActiveProfile();
            if (activeCycle != null) {
                activeCycle.s08Count++;
            }
            if (writer != null) {
                writer.printf(
                        "#WARN cyc=%d act=%s prof=%s S08_SETBACK dist=%.2f d=(%.2f,%.2f,%.2f) srv=(%.2f,%.2f,%.2f) srvRot=(%.1f,%.1f) cliRot=(%.1f,%.1f) flags=%s gnd=%s%n",
                        activeCycle != null ? activeCycle.id : 0, isBotActive() ? "BOT" : "HUMAN", prof,
                        dist, dx, dy, dz, s08.getX(), s08.getY(), s08.getZ(),
                        s08.getYaw(), s08.getPitch(), mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch,
                        s08.func_179834_f().toString(), mc.thePlayer.onGround);
            }
        } else if (packet instanceof S23PacketBlockChange && e.getState() == PacketEvent.State.INCOMING) {
            S23PacketBlockChange s23 = (S23PacketBlockChange) packet;
            Long placedAt = recentPlaces.get(s23.getBlockPosition());
            if (placedAt != null && s23.getBlockState().getBlock() instanceof BlockAir) {
                long ageMs = System.currentTimeMillis() - placedAt;
                recentPlaces.remove(s23.getBlockPosition());
                if (ageMs <= 2000L) {
                    totalGhostBlocks++;
                    String prof = activeCycle != null ? activeCycle.profile : getActiveProfile();
                    if (writer != null) {
                        writer.printf("#AC_GHOST cyc=%d act=%s prof=%s pos=(%d,%d,%d) after=%dms%n",
                                activeCycle != null ? activeCycle.id : 0, isBotActive() ? "BOT" : "HUMAN", prof,
                                s23.getBlockPosition().getX(), s23.getBlockPosition().getY(), s23.getBlockPosition().getZ(), ageMs);
                    }
                }
            }
        } else if (packet instanceof S32PacketConfirmTransaction && e.getState() == PacketEvent.State.INCOMING) {
            long now = System.currentTimeMillis();
            s32Count++;
            if (lastS32Ms > 0L) {
                long dt = now - lastS32Ms;
                if (dt > 0L && dt < 2000L) {
                    s32IntervalSum += dt;
                    s32IntervalCount++;
                }
            }
            lastS32Ms = now;
        } else if (packet instanceof S3FPacketCustomPayload && e.getState() == PacketEvent.State.INCOMING) {
            S3FPacketCustomPayload payload = (S3FPacketCustomPayload) packet;
            if ("MC|Brand".equals(payload.getChannelName()) && payload.getBufferData() != null) {
                try {
                    serverBrand = payload.getBufferData().readStringFromBuffer(64);
                } catch (Exception ex) {
                    if (writer != null) {
                        writer.printf("#WARN BRAND_READ_ERROR msg=%s%n", ex.getMessage());
                    }
                }
            }
        }
    }

    private void finishCycle(CycleData c, String outcome) {
        if (writer == null) {
            return;
        }
        ActorStats stats = "BOT".equals(c.actor) ? botStats : humanStats;
        stats.absorb(c, outcome);
        ActorStats pStats = profileStats.get(c.profile);
        if (pStats == null) {
            pStats = new ActorStats(c.profile);
            profileStats.put(c.profile, pStats);
        }
        pStats.absorb(c, outcome);

        String outDirStr = c.turnOutSign > 0 ? "R" : (c.turnOutSign < 0 ? "L" : "-");
        String backDirStr = c.turnBackSign > 0 ? "R" : (c.turnBackSign < 0 ? "L" : "-");
        long outDur = c.turnOutEndMs > c.turnOutStartMs ? (c.turnOutEndMs - c.turnOutStartMs) : 0L;
        long backDur = c.turnBackEndMs > c.turnBackStartMs ? (c.turnBackEndMs - c.turnBackStartMs) : 0L;
        long outDelay = c.turnOutStartMs > 0 ? (c.turnOutStartMs - c.takeoffMs) : -1L;

        writer.printf(
                "#CYCLE id=%d act=%s prof=%s out=%s blk=%d chain=%d | outDir=%s delay=%dms dur=%dms peak=%.0fdeg/s cnt/s=%.0f maxTick=(%.1f,%.1f) | backDir=%s dur=%dms peak=%.0fdeg/s maxTick=(%.1f,%.1f) | relYaw=[%.1f..%.1f] wrap360=%s flips=%d | landPause=%dms jumpErr=%.1f landErr=%.1f s08=%d%n",
                c.id, c.actor, c.profile, outcome, c.places, chainBlocks,
                outDirStr, outDelay, outDur, c.outPeakDegS, c.outPeakCountsS, c.outMaxTickYaw, c.outMaxTickPit,
                backDirStr, backDur, c.backPeakDegS, c.backMaxTickYaw, c.backMaxTickPit,
                c.minRelYaw, c.maxRelYaw, c.wrapped360, c.dirFlips,
                c.landPauseMs, c.jumpYawErr, c.landYawErr, c.s08Count);

        if (c.wrapped360) {
            writer.printf("#WARN cyc=%d act=%s 360_WRAP relYaw=[%.1f..%.1f] outDir=%s backDir=%s%n",
                    c.id, c.actor, c.minRelYaw, c.maxRelYaw, outDirStr, backDirStr);
        }
        if (c.dirFlips > 0) {
            writer.printf("#WARN cyc=%d act=%s DIR_FLIP count=%d%n", c.id, c.actor, c.dirFlips);
        }
        if (c.outPeakDegS >= 1400.0f || c.backPeakDegS >= 1400.0f) {
            writer.printf("#WARN cyc=%d act=%s HIGH_SNAP outPeak=%.0fdeg/s backPeak=%.0fdeg/s%n",
                    c.id, c.actor, c.outPeakDegS, c.backPeakDegS);
        }
        if ("CHAIN".equals(outcome) && c.id > 1 && c.landPauseMs >= 0 && c.landPauseMs <= 55L) {
            writer.printf("#WARN cyc=%d act=%s INSTANT_JUMP landPause=%dms jumpYawErr=%.1f%n",
                    c.id, c.actor, c.landPauseMs, c.jumpYawErr);
        }
    }

    private void writeSummary() {
        double avgS32 = s32IntervalCount > 0 ? (double) s32IntervalSum / s32IntervalCount : -1.0;
        writer.printf("#AC_PROFILE brand=%s s32Count=%d s32AvgMs=%.1f ghostBlocks=%d totalS08=%d%n",
                serverBrand, s32Count, avgS32, totalGhostBlocks, totalSetbacks);
        writer.println("=== SESSION SUMMARY (BOT vs HUMAN) ===");
        botStats.write(writer);
        humanStats.write(writer);
        writer.println("=== PER-PROFILE BREAKDOWN ===");
        for (ActorStats ps : profileStats.values()) {
            ps.write(writer);
        }
        writer.println("=== END ===");
    }

    private static final class CycleData {
        final int id;
        String actor;
        String profile;
        final long takeoffMs;
        final long landPauseMs;
        final float jumpYawErr;
        final float takeoffYaw;

        boolean landed = false;
        boolean returnComplete = false;
        long landMs = 0L;
        float landYawErr = -1.0f;

        // turn phase tracking: outbound (facing away to place) vs return (unwinding back to forward)
        int turnOutSign = 0;
        int turnBackSign = 0;
        long turnOutStartMs = 0L;
        long turnOutEndMs = 0L;
        long turnBackStartMs = 0L;
        long turnBackEndMs = 0L;
        float outPeakDegS = 0.0f;
        float outPeakCountsS = 0.0f;
        float outMaxTickYaw = 0.0f;
        float outMaxTickPit = 0.0f;
        float backPeakDegS = 0.0f;
        float backMaxTickYaw = 0.0f;
        float backMaxTickPit = 0.0f;

        float minRelYaw = 0.0f;
        float maxRelYaw = 0.0f;
        int lastMoveSign = 0;
        float accumRunYaw = 0.0f;
        int dirFlips = 0;
        boolean wrapped360 = false;

        int places = 0;
        int s08Count = 0;
        double minU = 1.0, maxU = 0.0, minV = 1.0, maxV = 0.0;
        float minPit = 90.0f, maxPit = -90.0f;

        CycleData(int id, String actor, String profile, long takeoffMs, long landPauseMs, float jumpYawErr, float takeoffYaw) {
            this.id = id;
            this.actor = actor;
            this.profile = profile;
            this.takeoffMs = takeoffMs;
            this.landPauseMs = landPauseMs;
            this.jumpYawErr = jumpYawErr;
            this.takeoffYaw = takeoffYaw;
        }

        void recordFrame(long now, float dYaw, float dPit, float degS, float countsS, float curYaw) {
            float rel = curYaw - takeoffYaw;
            if (rel < minRelYaw) minRelYaw = rel;
            if (rel > maxRelYaw) maxRelYaw = rel;
            if (Math.abs(rel) > 225.0f) {
                wrapped360 = true;
            }

            if (Math.abs(dYaw) < 0.05f && Math.abs(dPit) < 0.05f) {
                return;
            }

            if (!landed) {
                if (turnOutStartMs == 0L && Math.abs(dYaw) >= 0.4f) {
                    turnOutStartMs = now;
                    turnOutSign = dYaw > 0 ? 1 : -1;
                }
                if (turnOutStartMs > 0L) {
                    turnOutEndMs = now;
                    if (degS > outPeakDegS) outPeakDegS = degS;
                    if (countsS > outPeakCountsS) outPeakCountsS = countsS;
                }
            } else {
                if (turnBackStartMs == 0L && Math.abs(dYaw) >= 0.4f) {
                    turnBackStartMs = now;
                    turnBackSign = dYaw > 0 ? 1 : -1;
                    // if returning turns in the exact same sign as turning out, the head spun 360 instead of unwinding
                    if (turnOutSign != 0 && turnBackSign == turnOutSign) {
                        wrapped360 = true;
                    }
                }
                if (turnBackStartMs > 0L) {
                    turnBackEndMs = now;
                    if (degS > backPeakDegS) backPeakDegS = degS;
                }
            }

            // count significant mid-turn direction reversals (>= 10 deg opposite swing)
            int sign = dYaw > 0 ? 1 : (dYaw < 0 ? -1 : 0);
            if (sign != 0) {
                if (sign == lastMoveSign) {
                    accumRunYaw += Math.abs(dYaw);
                } else {
                    if (lastMoveSign != 0 && accumRunYaw >= 10.0f && !landed) {
                        dirFlips++;
                    }
                    lastMoveSign = sign;
                    accumRunYaw = Math.abs(dYaw);
                }
            }
        }

        void recordTick(long now, float tickDYaw, float tickDPit, float curYaw, float bridgeYaw, boolean onGround) {
            if (!landed) {
                if (Math.abs(tickDYaw) > outMaxTickYaw) outMaxTickYaw = Math.abs(tickDYaw);
                if (Math.abs(tickDPit) > outMaxTickPit) outMaxTickPit = Math.abs(tickDPit);
            } else {
                if (Math.abs(tickDYaw) > backMaxTickYaw) backMaxTickYaw = Math.abs(tickDYaw);
                if (Math.abs(tickDPit) > backMaxTickPit) backMaxTickPit = Math.abs(tickDPit);
                float err = Math.abs(MathHelper.wrapAngleTo180_float(curYaw - bridgeYaw));
                if (onGround && err < 15.0f && turnBackStartMs > 0L) {
                    returnComplete = true;
                }
            }
        }

        void recordPlace(double u, double v, float pitch) {
            places++;
            if (u < minU) minU = u;
            if (u > maxU) maxU = u;
            if (v < minV) minV = v;
            if (v > maxV) maxV = v;
            if (pitch < minPit) minPit = pitch;
            if (pitch > maxPit) maxPit = pitch;
        }
    }

    private static final class ActorStats {
        final String name;
        int cycles = 0, falls = 0, blocks = 0, setbacks = 0;
        int wrapped360 = 0, dirFlips = 0, highSnaps = 0, instantJumps = 0;
        long outDelaySum = 0, outDelayMin = Long.MAX_VALUE, outDelayMax = 0;
        int outDelayCount = 0;
        long pauseSum = 0, pauseMin = Long.MAX_VALUE, pauseMax = 0;
        int pauseCount = 0;
        double outPeakSum = 0, outPeakMax = 0, backPeakSum = 0, backPeakMax = 0;
        double jumpErrSum = 0;
        double minU = 1.0, maxU = 0.0, minV = 1.0, maxV = 0.0;
        float minPit = 90.0f, maxPit = -90.0f;

        ActorStats(String name) {
            this.name = name;
        }

        void reset() {
            cycles = falls = blocks = setbacks = 0;
            wrapped360 = dirFlips = highSnaps = instantJumps = 0;
            outDelaySum = outDelayMax = 0;
            outDelayMin = Long.MAX_VALUE;
            outDelayCount = 0;
            pauseSum = pauseMax = 0;
            pauseMin = Long.MAX_VALUE;
            pauseCount = 0;
            outPeakSum = outPeakMax = backPeakSum = backPeakMax = jumpErrSum = 0;
            minU = minV = 1.0;
            maxU = maxV = 0.0;
            minPit = 90.0f;
            maxPit = -90.0f;
        }

        void absorb(CycleData c, String outcome) {
            cycles++;
            if ("FELL".equals(outcome)) falls++;
            blocks += c.places;
            setbacks += c.s08Count;
            if (c.wrapped360) wrapped360++;
            dirFlips += c.dirFlips;
            if (c.outPeakDegS >= 1400.0f || c.backPeakDegS >= 1400.0f) highSnaps++;
            if ("CHAIN".equals(outcome) && c.id > 1 && c.landPauseMs <= 55L) instantJumps++;

            if (c.turnOutStartMs > 0L) {
                long d = c.turnOutStartMs - c.takeoffMs;
                outDelaySum += d;
                if (d < outDelayMin) outDelayMin = d;
                if (d > outDelayMax) outDelayMax = d;
                outDelayCount++;
            }
            if (c.id > 1 && c.landPauseMs >= 0L && c.landPauseMs < 1500L) {
                pauseSum += c.landPauseMs;
                if (c.landPauseMs < pauseMin) pauseMin = c.landPauseMs;
                if (c.landPauseMs > pauseMax) pauseMax = c.landPauseMs;
                pauseCount++;
            }
            outPeakSum += c.outPeakDegS;
            if (c.outPeakDegS > outPeakMax) outPeakMax = c.outPeakDegS;
            backPeakSum += c.backPeakDegS;
            if (c.backPeakDegS > backPeakMax) backPeakMax = c.backPeakDegS;
            jumpErrSum += c.jumpYawErr;

            if (c.places > 0) {
                if (c.minU < minU) minU = c.minU;
                if (c.maxU > maxU) maxU = c.maxU;
                if (c.minV < minV) minV = c.minV;
                if (c.maxV > maxV) maxV = c.maxV;
                if (c.minPit < minPit) minPit = c.minPit;
                if (c.maxPit > maxPit) maxPit = c.maxPit;
            }
        }

        void write(PrintWriter w) {
            if (cycles == 0) {
                w.printf("#SUMMARY %-5s cycles=0%n", name);
                return;
            }
            String dMin = outDelayCount > 0 ? String.valueOf(outDelayMin) : "-";
            String dMax = outDelayCount > 0 ? String.valueOf(outDelayMax) : "-";
            long dAvg = outDelayCount > 0 ? Math.round((double) outDelaySum / outDelayCount) : -1;
            String pMin = pauseCount > 0 ? String.valueOf(pauseMin) : "-";
            String pMax = pauseCount > 0 ? String.valueOf(pauseMax) : "-";
            long pAvg = pauseCount > 0 ? Math.round((double) pauseSum / pauseCount) : -1;

            w.printf(
                    "#SUMMARY %-5s cycles=%d blk=%d falls=%d s08=%d | outDelay=%s..%s(avg=%d)ms outPeakAvg=%.0f(max=%.0f)deg/s | backPeakAvg=%.0f(max=%.0f)deg/s | landPause=%s..%s(avg=%d)ms jumpErrAvg=%.1f | wrap360=%d flips=%d highSnaps=%d instantJumps=%d | placeUV=[%.2f..%.2f,%.2f..%.2f] pit=[%.1f..%.1f]%n",
                    name, cycles, blocks, falls, setbacks,
                    dMin, dMax, dAvg, outPeakSum / cycles, outPeakMax,
                    backPeakSum / cycles, backPeakMax,
                    pMin, pMax, pAvg, jumpErrSum / cycles,
                    wrapped360, dirFlips, highSnaps, instantJumps,
                    minU <= maxU ? minU : 0.0, minU <= maxU ? maxU : 0.0,
                    minV <= maxV ? minV : 0.0, minV <= maxV ? maxV : 0.0,
                    minPit <= maxPit ? minPit : 0.0f, minPit <= maxPit ? maxPit : 0.0f);
        }
    }
}
