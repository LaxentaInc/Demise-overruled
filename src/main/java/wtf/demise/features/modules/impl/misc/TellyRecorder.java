package wtf.demise.features.modules.impl.misc;

import net.minecraft.block.BlockAir;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.network.Packet;
import net.minecraft.network.play.client.C03PacketPlayer;
import net.minecraft.network.play.client.C07PacketPlayerDigging;
import net.minecraft.network.play.client.C08PacketPlayerBlockPlacement;
import net.minecraft.network.play.server.S08PacketPlayerPosLook;
import net.minecraft.network.play.server.S23PacketBlockChange;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import org.lwjglx.input.Keyboard;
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
import wtf.demise.utils.packet.BlinkComponent;
import wtf.demise.utils.packet.LagUtils;

import java.awt.*;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.ArrayList;
import java.util.List;

@ModuleInfo(name = "TellyRecorder", description = "Telly bridging telemetry recorder with BOT vs HUMAN detection, chain tracking, turn/aim relaxation, and setback diagnostics.")
public class TellyRecorder extends Module {
    private PrintWriter writer = null;
    private boolean isRecording = false;

    private long startMs = 0L;
    private int tickCounter = 0;

    // bridge axis and centerline locked at enable (and updated when chain resets on ground)
    private float bridgeYaw = 0.0f;
    private double anchorX = 0.0;
    private double anchorZ = 0.0;
    private int bridgeY = 0;

    // per-tick camera and packet tracking
    private float prevTickYaw = 0.0f;
    private float prevTickPitch = 0.0f;
    private float lastSentYaw = 0.0f;
    private float lastSentPitch = 0.0f;
    private boolean hasLastSentRot = false;
    private int c03CountInTick = 0;
    private int c03MoveCountInTick = 0;

    // sub-tick frame camera metrics accumulated between UpdateEvent ticks
    private long lastFrameMs = 0L;
    private float prevFrameYaw = 0.0f;
    private float prevFramePitch = 0.0f;
    private float prevFrameDYaw = 0.0f;
    private int frameStepsInTick = 0;
    private float frameMaxDegPerSec = 0.0f;
    private int frameYawReversals = 0;
    private int frameGcdMatches = 0;

    // ground / air cycle state
    private boolean wasOnGround = true;
    private int cycleCounter = 0;
    private CycleTracker activeCycle = null;

    // chain tracking across consecutive jumps
    private int chainBlocks = 0;
    private int chainJumps = 0;
    private int bestChainBlocks = 0;
    private int bestChainJumps = 0;
    private int totalSetbacks = 0;
    private long lastLandMs = 0L;

    private final ActorStats botStats = new ActorStats("BOT");
    private final ActorStats humanStats = new ActorStats("HUMAN");

    @Override
    public void onEnable() {
        if (mc.thePlayer == null) {
            return;
        }
        resetState();
        startMs = System.currentTimeMillis();
        lastFrameMs = startMs;
        bridgeYaw = Math.round(mc.thePlayer.rotationYaw / 90.0f) * 90.0f;
        anchorX = Math.floor(mc.thePlayer.posX) + 0.5;
        anchorZ = Math.floor(mc.thePlayer.posZ) + 0.5;
        bridgeY = (int) Math.floor(mc.thePlayer.posY - 1.0);
        prevTickYaw = mc.thePlayer.rotationYaw;
        prevTickPitch = mc.thePlayer.rotationPitch;
        prevFrameYaw = mc.thePlayer.rotationYaw;
        prevFramePitch = mc.thePlayer.rotationPitch;
        wasOnGround = mc.thePlayer.onGround;

        try {
            File saveFile = new File(Demise.INSTANCE.getMainDir(), "telly_recording.txt");
            if (saveFile.getParentFile() != null) {
                saveFile.getParentFile().mkdirs();
            }
            writer = new PrintWriter(new FileWriter(saveFile, false), true);
            writer.println("=== TELLY BRIDGE TELEMETRY LOG v2 (BOT vs HUMAN) ===");
            writer.printf("BridgeYaw=%.1f Anchor=(%.1f, %d, %.1f) MouseSens=%.3f GCD=%.5f%n",
                    bridgeYaw, anchorX, bridgeY, anchorZ, mc.gameSettings.mouseSensitivity, getGcdStep());
            writer.println("#TICK TimeMs | Tick | Act | Air | Gnd | PosX | PosY | PosZ | VelXZ | VelY | Yaw | Pit | dYaw | dPit | FrmDegS | FrmN | Gcd% | Rev | Edge | Drift | AimErr(Y,P) | FaceUV | Hit | WASD_Spc_Spr_Snk | L_R | Fwd/Str");
            isRecording = true;
            ChatUtils.sendMessageClient("TellyRecorder v2 started -> " + saveFile.getName());
        } catch (IOException e) {
            ChatUtils.sendMessageClient("Failed to open telly_recording.txt: " + e.getMessage());
            isRecording = false;
        }
    }

    @Override
    public void onDisable() {
        isRecording = false;
        if (activeCycle != null) {
            finalizeCycle(activeCycle, "STOPPED");
            activeCycle = null;
        }
        if (writer != null) {
            writeSessionSummary();
            writer.flush();
            writer.close();
            writer = null;
        }
        ChatUtils.sendMessageClient(String.format(
                "TellyRecorder stopped. Best chain: %d blk (%d jumps) | BOT cycles=%d | HUMAN cycles=%d | S08=%d",
                bestChainBlocks, bestChainJumps, botStats.cycles, humanStats.cycles, totalSetbacks));
    }

    private void resetState() {
        tickCounter = 0;
        hasLastSentRot = false;
        frameStepsInTick = 0;
        frameMaxDegPerSec = 0.0f;
        frameYawReversals = 0;
        frameGcdMatches = 0;
        prevFrameDYaw = 0.0f;
        cycleCounter = 0;
        activeCycle = null;
        chainBlocks = 0;
        chainJumps = 0;
        bestChainBlocks = 0;
        bestChainJumps = 0;
        totalSetbacks = 0;
        lastLandMs = 0L;
        botStats.reset();
        humanStats.reset();
    }

    // bot mode is active whenever TellyBridge is actively controlling or both mouse buttons are held
    private boolean isBotActive() {
        TellyBridge tb = getModule(TellyBridge.class);
        if (tb != null && tb.isActive()) {
            return true;
        }
        return Mouse.isButtonDown(0) && Mouse.isButtonDown(1);
    }

    private String actorTag(boolean bot) {
        return bot ? "BOT" : "HUMAN";
    }

    private float getGcdStep() {
        float sens = mc.gameSettings.mouseSensitivity * 0.6f + 0.2f;
        return sens * sens * sens * 8.0f * 0.15f;
    }

    private double getEdgeDistance() {
        double dirX = -Math.sin(Math.toRadians(bridgeYaw));
        double dirZ = Math.cos(Math.toRadians(bridgeYaw));
        BlockPos under = new BlockPos(mc.thePlayer.posX, bridgeY, mc.thePlayer.posZ);
        // probe forward along bridgeYaw in 0.02 block steps up to 1.0 block to measure distance to air edge
        for (double d = 0.0; d <= 1.0; d += 0.02) {
            BlockPos probe = new BlockPos(mc.thePlayer.posX + dirX * d, bridgeY, mc.thePlayer.posZ + dirZ * d);
            if (mc.theWorld.getBlockState(probe).getBlock() instanceof BlockAir) {
                if (mc.theWorld.getBlockState(under).getBlock() instanceof BlockAir) {
                    return -0.02;
                }
                return d;
            }
        }
        return 1.0;
    }

    private double getLateralDrift() {
        int absYaw = Math.abs(Math.round(bridgeYaw)) % 360;
        if (absYaw == 0 || absYaw == 180) {
            return mc.thePlayer.posX - anchorX;
        }
        return mc.thePlayer.posZ - anchorZ;
    }

    // locates the next solid block face at bridgeY so we can measure aim error and face (u,v) even when missing
    private AimMetrics computeTargetAimMetrics() {
        EnumFacing moveFacing = EnumFacing.fromAngle(bridgeYaw);
        EnumFacing backFacing = moveFacing.getOpposite();
        BlockPos footPlane = new BlockPos(mc.thePlayer.posX, bridgeY, mc.thePlayer.posZ);

        BlockPos targetSolid = null;
        for (int i = -2; i <= 3; i++) {
            BlockPos candidateAir = footPlane.offset(backFacing, i);
            BlockPos anchorSolid = candidateAir.offset(backFacing);
            if (mc.theWorld.getBlockState(candidateAir).getBlock() instanceof BlockAir
                    && !(mc.theWorld.getBlockState(anchorSolid).getBlock() instanceof BlockAir)) {
                targetSolid = anchorSolid;
                break;
            }
        }
        if (targetSolid == null) {
            return AimMetrics.NONE;
        }

        double eyeX = mc.thePlayer.posX;
        double eyeY = mc.thePlayer.posY + mc.thePlayer.getEyeHeight();
        double eyeZ = mc.thePlayer.posZ;

        double cx = targetSolid.getX() + 0.5 + moveFacing.getFrontOffsetX() * 0.5;
        double cy = targetSolid.getY() + 0.5;
        double cz = targetSolid.getZ() + 0.5 + moveFacing.getFrontOffsetZ() * 0.5;

        double dx = cx - eyeX;
        double dy = cy - eyeY;
        double dz = cz - eyeZ;
        double horiz = Math.hypot(dx, dz);
        float idealYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float idealPit = (float) -Math.toDegrees(Math.atan2(dy, horiz));

        float yawErr = MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - idealYaw);
        float pitErr = mc.thePlayer.rotationPitch - idealPit;

        // ray-plane intersection against the target block face to find exact (u, v) offset even on missed frames
        double u = -1.0;
        double v = -1.0;
        Vec3 look = mc.thePlayer.getLook(1.0f);
        double planeDist = 0.0;
        double denom = 0.0;
        if (moveFacing.getFrontOffsetX() != 0) {
            denom = look.xCoord;
            planeDist = (cx - eyeX);
        } else {
            denom = look.zCoord;
            planeDist = (cz - eyeZ);
        }
        if (Math.abs(denom) > 1e-4) {
            double t = planeDist / denom;
            if (t > 0.0 && t < 8.0) {
                double hitX = eyeX + look.xCoord * t;
                double hitY = eyeY + look.yCoord * t;
                double hitZ = eyeZ + look.zCoord * t;
                v = hitY - targetSolid.getY();
                if (moveFacing.getFrontOffsetX() != 0) {
                    u = hitZ - targetSolid.getZ();
                } else {
                    u = hitX - targetSolid.getX();
                }
            }
        }

        String hitState = "MISS";
        MovingObjectPosition mop = mc.objectMouseOver;
        if (mop != null && mop.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK) {
            if (mop.getBlockPos().equals(targetSolid) && mop.sideHit == moveFacing) {
                hitState = "HIT";
            } else {
                hitState = "WRNG";
            }
        }

        return new AimMetrics(true, yawErr, pitErr, u, v, hitState);
    }

    @EventTarget
    public void onUpdate(UpdateEvent e) {
        if (!isRecording || mc.thePlayer == null || mc.theWorld == null || writer == null) {
            return;
        }

        tickCounter++;
        long now = System.currentTimeMillis();
        long elapsed = now - startMs;
        boolean bot = isBotActive();
        String act = actorTag(bot);

        // re-anchor bridge axis when standing idle on ground for >900ms between attempts
        boolean onGround = mc.thePlayer.onGround;
        if (onGround && activeCycle == null && (now - lastLandMs > 900L)
                && Math.hypot(mc.thePlayer.motionX, mc.thePlayer.motionZ) < 0.05) {
            bridgeYaw = Math.round(mc.thePlayer.rotationYaw / 90.0f) * 90.0f;
            anchorX = Math.floor(mc.thePlayer.posX) + 0.5;
            anchorZ = Math.floor(mc.thePlayer.posZ) + 0.5;
            bridgeY = (int) Math.floor(mc.thePlayer.posY - 1.0);
        }

        double velXZ = Math.hypot(mc.thePlayer.motionX, mc.thePlayer.motionZ);
        float dYawTick = MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - prevTickYaw);
        float dPitTick = mc.thePlayer.rotationPitch - prevTickPitch;
        prevTickYaw = mc.thePlayer.rotationYaw;
        prevTickPitch = mc.thePlayer.rotationPitch;

        double edgeDist = getEdgeDistance();
        double drift = getLateralDrift();
        int gcdPct = frameStepsInTick > 0 ? Math.round((frameGcdMatches * 100.0f) / frameStepsInTick) : 100;
        AimMetrics aim = !onGround ? computeTargetAimMetrics() : AimMetrics.NONE;
        String aimErrStr = aim.valid ? String.format("%+5.1f,%+5.1f", aim.yawErr, aim.pitErr) : "  ---,  ---";
        String uvStr = (aim.valid && aim.v >= -1.0 && aim.v <= 2.0) ? String.format("%4.2f,%4.2f", aim.u, aim.v) : " ---, ---";

        boolean pressW = Keyboard.isKeyDown(mc.gameSettings.keyBindForward.getKeyCode());
        boolean pressA = Keyboard.isKeyDown(mc.gameSettings.keyBindLeft.getKeyCode());
        boolean pressS = Keyboard.isKeyDown(mc.gameSettings.keyBindBack.getKeyCode());
        boolean pressD = Keyboard.isKeyDown(mc.gameSettings.keyBindRight.getKeyCode());
        boolean pressSpc = Keyboard.isKeyDown(mc.gameSettings.keyBindJump.getKeyCode());
        boolean lmb = Mouse.isButtonDown(0);
        boolean rmb = Mouse.isButtonDown(1);

        float fwd = mc.thePlayer.movementInput != null ? mc.thePlayer.movementInput.moveForward : 0.0f;
        float str = mc.thePlayer.movementInput != null ? mc.thePlayer.movementInput.moveStrafe : 0.0f;

        writer.printf("#TICK %6d | %4d | %-5s | %2d | %c | %8.3f | %7.3f | %8.3f | %5.3f | %6.3f | %6.1f | %5.1f | %6.1f | %5.1f | %7.0f | %2d | %3d%% | %2d | %5.2f | %+5.2f | %s | %s | %-4s | %c%c%c%c_%c_%c_%c | %c%c | %+4.2f/%+4.2f%n",
                elapsed, tickCounter, act, mc.thePlayer.offGroundTicks, onGround ? '1' : '0',
                mc.thePlayer.posX, mc.thePlayer.posY, mc.thePlayer.posZ,
                velXZ, mc.thePlayer.motionY,
                mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch,
                dYawTick, dPitTick, frameMaxDegPerSec, frameStepsInTick, gcdPct, frameYawReversals,
                edgeDist, drift, aimErrStr, uvStr, aim.hitState,
                pressW ? 'W' : '-', pressA ? 'A' : '-', pressS ? 'S' : '-', pressD ? 'D' : '-',
                pressSpc ? 'J' : '-', mc.thePlayer.isSprinting() ? 'R' : '-', mc.thePlayer.isSneaking() ? 'C' : '-',
                lmb ? 'L' : '-', rmb ? 'R' : '-', fwd, str);

        // detect jump takeoff (ground -> air with upward motion or jump key)
        if (wasOnGround && !onGround) {
            if (activeCycle != null) {
                finalizeCycle(activeCycle, "INTERRUPTED");
            }
            cycleCounter++;
            if (now - lastLandMs > 800L) {
                chainBlocks = 0;
                chainJumps = 0;
                // auto-detect bridge cardinal axis from takeoff movement (or yaw if stationary) so hitUV works in any direction
                double jumpVelXZ = Math.hypot(mc.thePlayer.motionX, mc.thePlayer.motionZ);
                if (jumpVelXZ > 0.08) {
                    float moveYaw = (float) Math.toDegrees(Math.atan2(-mc.thePlayer.motionX, mc.thePlayer.motionZ));
                    bridgeYaw = Math.round(moveYaw / 90.0f) * 90.0f;
                } else {
                    bridgeYaw = Math.round(mc.thePlayer.rotationYaw / 90.0f) * 90.0f;
                }
                anchorX = Math.floor(mc.thePlayer.posX) + 0.5;
                anchorZ = Math.floor(mc.thePlayer.posZ) + 0.5;
                bridgeY = (int) Math.floor(mc.thePlayer.posY - 1.0);
            }
            float jumpYawErr = Math.abs(MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - bridgeYaw));
            activeCycle = new CycleTracker(cycleCounter, now, elapsed, mc.thePlayer.rotationYaw,
                    jumpYawErr, edgeDist, velXZ, drift, bot);
            writer.printf("#EVT %6d JUMP_TAKEOFF cyc=%d act=%s yawErr=%.1f edge=%.2f velXZ=%.3f spr=%b pit=%.1f fwd=%.2f str=%.2f%n",
                    elapsed, cycleCounter, act, jumpYawErr, edgeDist, velXZ,
                    mc.thePlayer.isSprinting(), mc.thePlayer.rotationPitch, fwd, str);
        } else if (!onGround && activeCycle != null) {
            activeCycle.updateAirTick(now, mc.thePlayer.rotationYaw, bridgeYaw, drift, frameMaxDegPerSec, Math.abs(dYawTick), aim, bot);
            if (mc.thePlayer.posY < bridgeY - 1.5) {
                finalizeCycle(activeCycle, "FELL");
                activeCycle = null;
                chainBlocks = 0;
                chainJumps = 0;
            }
        } else if (!wasOnGround && onGround) {
            lastLandMs = now;
            if (activeCycle != null) {
                activeCycle.landYawErr = Math.abs(MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - bridgeYaw));
                activeCycle.endDrift = drift;
                boolean chained = activeCycle.blocksPlaced > 0;
                if (chained) {
                    chainJumps++;
                    if (chainBlocks > bestChainBlocks) {
                        bestChainBlocks = chainBlocks;
                    }
                    if (chainJumps > bestChainJumps) {
                        bestChainJumps = chainJumps;
                    }
                } else {
                    chainBlocks = 0;
                    chainJumps = 0;
                }
                writer.printf("#EVT %6d LANDING cyc=%d act=%s blocks=%d landYawErr=%.1f drift=%+.2f gndY=%.2f%n",
                        elapsed, activeCycle.id, activeCycle.getActorSummary(),
                        activeCycle.blocksPlaced, activeCycle.landYawErr, drift, mc.thePlayer.posY);
                finalizeCycle(activeCycle, chained ? "CHAINED" : "NO_PLACE");
                activeCycle = null;
            }
        }

        wasOnGround = onGround;
        if (c03CountInTick == 0 && !mc.thePlayer.isRiding()) {
            writer.printf("#EVT %6d NO_C03_IN_TICK tick=%d viewEnt=%b blink=%b blinkQ=%d lagQ=%d%n",
                    elapsed, tickCounter, mc.getRenderViewEntity() == mc.thePlayer,
                    BlinkComponent.blinking, BlinkComponent.packets.size(), LagUtils.packets.size());
        } else if (velXZ > 0.05 && c03MoveCountInTick == 0 && !mc.thePlayer.isRiding()) {
            writer.printf("#EVT %6d C03_NO_POS tick=%d velXZ=%.3f c03=%d blink=%b lagQ=%d%n",
                    elapsed, tickCounter, velXZ, c03CountInTick, BlinkComponent.blinking, LagUtils.packets.size());
        }
        c03CountInTick = 0;
        c03MoveCountInTick = 0;
        frameStepsInTick = 0;
        frameMaxDegPerSec = 0.0f;
        frameYawReversals = 0;
        frameGcdMatches = 0;
    }

    @EventTarget
    public void onPacket(PacketEvent e) {
        if (!isRecording || mc.thePlayer == null || writer == null) {
            return;
        }

        long now = System.currentTimeMillis();
        long elapsed = now - startMs;
        int pingMs = getPingMs();
        String act = actorTag(isBotActive());
        Packet<?> pkt = e.getPacket();

        if (e.getState() == PacketEvent.State.OUTGOING) {
            if (pkt instanceof C08PacketPlayerBlockPlacement) {
                C08PacketPlayerBlockPlacement c08 = (C08PacketPlayerBlockPlacement) pkt;
                if (c08.getPlacedBlockDirection() != 255) {
                    float ox = c08.getPlacedBlockOffsetX();
                    float oy = c08.getPlacedBlockOffsetY();
                    float oz = c08.getPlacedBlockOffsetZ();
                    double centerDist = Math.abs(ox - 0.5) + Math.abs(oy - 0.5) + Math.abs(oz - 0.5);
                    long airMs = activeCycle != null ? (now - activeCycle.startMs) : 0L;

                    if (activeCycle != null) {
                        activeCycle.recordPlace(airMs, centerDist);
                    }
                    chainBlocks++;
                    if (chainBlocks > bestChainBlocks) {
                        bestChainBlocks = chainBlocks;
                    }

                    writer.printf("#EVT %6d C08_PLACE act=%s cyc=%d airMs=%d pos=(%d,%d,%d) dir=%d hit=(%.2f,%.2f,%.2f) ctrOff=%.2f yaw=%.1f pit=%.1f ping=%dms%n",
                            elapsed, act, activeCycle != null ? activeCycle.id : 0, airMs,
                            c08.getPosition().getX(), c08.getPosition().getY(), c08.getPosition().getZ(),
                            c08.getPlacedBlockDirection(), ox, oy, oz, centerDist,
                            mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch, pingMs);
                }
            } else if (pkt instanceof C07PacketPlayerDigging) {
                C07PacketPlayerDigging c07 = (C07PacketPlayerDigging) pkt;
                if (e.isCancelled()) {
                    writer.printf("#EVT %6d C07_CANCELLED status=%s pos=(%d,%d,%d) blink=%b lagQ=%d%n",
                            elapsed, c07.getStatus(), c07.getPosition().getX(), c07.getPosition().getY(), c07.getPosition().getZ(),
                            BlinkComponent.blinking, LagUtils.packets.size());
                }
            } else if (pkt instanceof C03PacketPlayer) {
                C03PacketPlayer c03 = (C03PacketPlayer) pkt;
                c03CountInTick++;
                if (c03.isMoving()) {
                    c03MoveCountInTick++;
                }
                if (e.isCancelled()) {
                    writer.printf("#EVT %6d C03_CANCELLED moving=%b rot=%b blink=%b blinkQ=%d lagQ=%d%n",
                            elapsed, c03.isMoving(), c03.getRotating(),
                            BlinkComponent.blinking, BlinkComponent.packets.size(), LagUtils.packets.size());
                }
                if (c03.getRotating()) {
                    float yaw = c03.getYaw();
                    float pit = c03.getPitch();
                    if (hasLastSentRot) {
                        float dYaw = Math.abs(MathHelper.wrapAngleTo180_float(yaw - lastSentYaw));
                        float dPit = Math.abs(pit - lastSentPitch);
                        if (dYaw >= 35.0f || dPit >= 25.0f) {
                            writer.printf("#EVT %6d C03_SNAP act=%s dYaw=%.1f dPit=%.1f from=(%.1f,%.1f) to=(%.1f,%.1f) gnd=%b ping=%dms%n",
                                    elapsed, act, dYaw, dPit, lastSentYaw, lastSentPitch, yaw, pit, c03.isOnGround(), pingMs);
                        }
                    }
                    lastSentYaw = yaw;
                    lastSentPitch = pit;
                    hasLastSentRot = true;
                }
            }
        } else if (e.getState() == PacketEvent.State.INCOMING) {
            if (pkt instanceof S08PacketPlayerPosLook) {
                S08PacketPlayerPosLook s08 = (S08PacketPlayerPosLook) pkt;
                totalSetbacks++;
                double dist = Math.sqrt(
                        Math.pow(s08.getX() - mc.thePlayer.posX, 2)
                                + Math.pow(s08.getY() - mc.thePlayer.posY, 2)
                                + Math.pow(s08.getZ() - mc.thePlayer.posZ, 2));
                if (activeCycle != null) {
                    activeCycle.setbacks++;
                }
                writer.printf("#EVT %6d S08_SETBACK act=%s cyc=%d air=%d srv=(%.2f,%.2f,%.2f) cli=(%.2f,%.2f,%.2f) dist=%.2f srvYaw=%.1f ping=%dms%n",
                        elapsed, act, activeCycle != null ? activeCycle.id : 0,
                        mc.thePlayer.offGroundTicks,
                        s08.getX(), s08.getY(), s08.getZ(),
                        mc.thePlayer.posX, mc.thePlayer.posY, mc.thePlayer.posZ,
                        dist, s08.getYaw(), pingMs);
                chainBlocks = 0;
                chainJumps = 0;
            } else if (pkt instanceof S23PacketBlockChange) {
                S23PacketBlockChange s23 = (S23PacketBlockChange) pkt;
                if (s23.getBlockPosition() != null && mc.thePlayer.getDistanceSq(s23.getBlockPosition()) <= 64.0) {
                    String blkName = s23.getBlockState() != null && s23.getBlockState().getBlock() != null
                            ? s23.getBlockState().getBlock().getUnlocalizedName()
                            : "null";
                    if (blkName.contains("air")) {
                        if (activeCycle != null) {
                            activeCycle.reverts++;
                        }
                        writer.printf("#EVT %6d S23_REVERT act=%s cyc=%d pos=(%d,%d,%d) blk=%s ping=%dms%n",
                                elapsed, act, activeCycle != null ? activeCycle.id : 0,
                                s23.getBlockPosition().getX(), s23.getBlockPosition().getY(),
                                s23.getBlockPosition().getZ(), blkName, pingMs);
                    }
                }
            }
        }
    }

    @EventTarget
    public void onRender2D(Render2DEvent e) {
        if (!isRecording || mc.thePlayer == null) {
            return;
        }

        long now = System.currentTimeMillis();
        float dtSec = Math.max(0.0005f, (now - lastFrameMs) / 1000.0f);
        lastFrameMs = now;

        float dYaw = MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - prevFrameYaw);
        float dPit = mc.thePlayer.rotationPitch - prevFramePitch;
        prevFrameYaw = mc.thePlayer.rotationYaw;
        prevFramePitch = mc.thePlayer.rotationPitch;

        if (Math.abs(dYaw) > 0.001f || Math.abs(dPit) > 0.001f) {
            frameStepsInTick++;
            float degPerSec = (float) Math.hypot(dYaw, dPit) / dtSec;
            if (degPerSec > frameMaxDegPerSec) {
                frameMaxDegPerSec = degPerSec;
            }
            if (Math.abs(dYaw) > 0.05f && Math.abs(prevFrameDYaw) > 0.05f && (dYaw * prevFrameDYaw < 0.0f)) {
                frameYawReversals++;
            }
            prevFrameDYaw = dYaw;

            float gcd = getGcdStep();
            if (gcd > 0.0f) {
                float rem = Math.abs(dYaw) % gcd;
                if (rem < gcd * 0.08f || (gcd - rem) < gcd * 0.08f) {
                    frameGcdMatches++;
                }
            }
        }

        ScaledResolution sr = new ScaledResolution(mc);
        String act = actorTag(isBotActive());
        String hud = String.format("TELLY REC [%s] Chain: %d blk (%d jmp) | Best: %d | S08: %d",
                act, chainBlocks, chainJumps, bestChainBlocks, totalSetbacks);
        int color = isBotActive() ? new Color(255, 170, 60).getRGB() : Color.GREEN.getRGB();
        Fonts.interMedium.get(16).drawStringWithShadow(hud, 10, sr.getScaledHeight() - 40, color);
    }

    private void finalizeCycle(CycleTracker cyc, String outcome) {
        if (writer == null) {
            return;
        }
        String actor = cyc.getActorSummary();
        String placeStr = cyc.placeTimesMs.isEmpty() ? "none" : String.join(",", cyc.placeTimesMs);
        double avgCtr = cyc.blocksPlaced > 0 ? (cyc.sumCenterOff / cyc.blocksPlaced) : -1.0;
        int aimHitPct = cyc.aimValidTicks > 0 ? Math.round((cyc.aimHitTicks * 100.0f) / cyc.aimValidTicks) : 0;
        String uvBox = cyc.aimHitTicks > 0
                ? String.format("[%.2f..%.2f,%.2f..%.2f]", cyc.uMin, cyc.uMax, cyc.vMin, cyc.vMax)
                : "none";

        writer.printf("#CYCLE id=%d act=%s out=%s blk=%d chainBlk=%d chainJmp=%d jumpYawErr=%.1f jumpEdge=%.2f jumpVel=%.3f turnDelayMs=%d peakDegS=%.0f peakTickYaw=%.1f returnMs=%d landYawErr=%.1f maxDrift=%.2f endDrift=%+.2f ctrOff=%.2f aimHit=%d%% hitUV=%s s08=%d s23=%d places=[%s]%n",
                cyc.id, actor, outcome, cyc.blocksPlaced, chainBlocks, chainJumps,
                cyc.jumpYawErr, cyc.jumpEdgeDist, cyc.jumpVelXZ,
                cyc.turnDelayMs, cyc.peakFrameDegS, cyc.peakTickDYaw, cyc.returnStartMs,
                cyc.landYawErr, cyc.maxAbsDrift, cyc.endDrift, avgCtr,
                aimHitPct, uvBox, cyc.setbacks, cyc.reverts, placeStr);

        if ("BOT".equals(actor)) {
            botStats.record(cyc, outcome);
        } else if ("HUMAN".equals(actor)) {
            humanStats.record(cyc, outcome);
        }
    }

    private void writeSessionSummary() {
        writer.println("=== SESSION COMPARISON SUMMARY ===");
        writer.printf("BestChainBlocks=%d BestChainJumps=%d TotalSetbacks=%d%n",
                bestChainBlocks, bestChainJumps, totalSetbacks);
        botStats.write(writer);
        humanStats.write(writer);
        writer.println("=== END ===");
    }

    private int getPingMs() {
        if (mc.getNetHandler() == null || mc.thePlayer == null) {
            return -1;
        }
        NetworkPlayerInfo info = mc.getNetHandler().getPlayerInfo(mc.thePlayer.getUniqueID());
        return info != null ? info.getResponseTime() : -1;
    }

    private static final class CycleTracker {
        final int id;
        final long startMs;
        final float jumpYaw;
        final float jumpYawErr;
        final double jumpEdgeDist;
        final double jumpVelXZ;
        int botTicks = 0;
        int humanTicks = 0;
        int blocksPlaced = 0;
        long turnDelayMs = -1L;
        long returnStartMs = -1L;
        float peakFrameDegS = 0.0f;
        float peakTickDYaw = 0.0f;
        float landYawErr = -1.0f;
        double maxAbsDrift = 0.0;
        double endDrift = 0.0;
        double sumCenterOff = 0.0;
        int aimValidTicks = 0;
        int aimHitTicks = 0;
        double uMin = 1.0, uMax = 0.0;
        double vMin = 1.0, vMax = 0.0;
        int setbacks = 0;
        int reverts = 0;
        final List<String> placeTimesMs = new ArrayList<>();

        CycleTracker(int id, long startMs, long elapsedMs, float jumpYaw, float jumpYawErr,
                     double jumpEdgeDist, double jumpVelXZ, double startDrift, boolean bot) {
            this.id = id;
            this.startMs = startMs;
            this.jumpYaw = jumpYaw;
            this.jumpYawErr = jumpYawErr;
            this.jumpEdgeDist = jumpEdgeDist;
            this.jumpVelXZ = jumpVelXZ;
            this.maxAbsDrift = Math.abs(startDrift);
            this.endDrift = startDrift;
            if (bot) {
                botTicks++;
            } else {
                humanTicks++;
            }
        }

        void updateAirTick(long now, float curYaw, float bridgeYaw, double drift,
                           float frmDegS, float tickDYaw, AimMetrics aim, boolean bot) {
            if (bot) {
                botTicks++;
            } else {
                humanTicks++;
            }
            long airMs = now - startMs;
            float fromJump = Math.abs(MathHelper.wrapAngleTo180_float(curYaw - jumpYaw));
            if (turnDelayMs < 0L && fromJump > 15.0f) {
                turnDelayMs = airMs;
            }
            float fromBridge = Math.abs(MathHelper.wrapAngleTo180_float(curYaw - bridgeYaw));
            if (blocksPlaced > 0 && returnStartMs < 0L && fromBridge < 135.0f) {
                returnStartMs = airMs;
            }
            if (frmDegS > peakFrameDegS) {
                peakFrameDegS = frmDegS;
            }
            if (tickDYaw > peakTickDYaw) {
                peakTickDYaw = tickDYaw;
            }
            if (Math.abs(drift) > maxAbsDrift) {
                maxAbsDrift = Math.abs(drift);
            }
            if (aim.valid) {
                aimValidTicks++;
                if ("HIT".equals(aim.hitState)) {
                    aimHitTicks++;
                    if (aim.u < uMin) uMin = aim.u;
                    if (aim.u > uMax) uMax = aim.u;
                    if (aim.v < vMin) vMin = aim.v;
                    if (aim.v > vMax) vMax = aim.v;
                }
            }
            endDrift = drift;
        }

        void recordPlace(long airMs, double centerOff) {
            blocksPlaced++;
            sumCenterOff += centerOff;
            placeTimesMs.add(String.valueOf(airMs));
        }

        String getActorSummary() {
            if (botTicks > 0 && humanTicks == 0) {
                return "BOT";
            }
            if (humanTicks > 0 && botTicks == 0) {
                return "HUMAN";
            }
            return botTicks >= humanTicks ? "BOT" : "HUMAN";
        }
    }

    private static final class AimMetrics {
        static final AimMetrics NONE = new AimMetrics(false, 0.0f, 0.0f, -1.0, -1.0, "---");
        final boolean valid;
        final float yawErr;
        final float pitErr;
        final double u;
        final double v;
        final String hitState;

        AimMetrics(boolean valid, float yawErr, float pitErr, double u, double v, String hitState) {
            this.valid = valid;
            this.yawErr = yawErr;
            this.pitErr = pitErr;
            this.u = u;
            this.v = v;
            this.hitState = hitState;
        }
    }

    private static final class ActorStats {
        final String name;
        int cycles = 0;
        int chained = 0;
        int falls = 0;
        int totalBlocks = 0;
        int setbacks = 0;
        double sumJumpYawErr = 0.0;
        double sumLandYawErr = 0.0;
        int landCount = 0;
        double sumPeakDegS = 0.0;
        double sumTurnDelayMs = 0.0;
        int turnCount = 0;
        double sumCtrOff = 0.0;
        int ctrCount = 0;

        ActorStats(String name) {
            this.name = name;
        }

        void reset() {
            cycles = 0;
            chained = 0;
            falls = 0;
            totalBlocks = 0;
            setbacks = 0;
            sumJumpYawErr = 0.0;
            sumLandYawErr = 0.0;
            landCount = 0;
            sumPeakDegS = 0.0;
            sumTurnDelayMs = 0.0;
            turnCount = 0;
            sumCtrOff = 0.0;
            ctrCount = 0;
        }

        void record(CycleTracker cyc, String outcome) {
            cycles++;
            if ("CHAINED".equals(outcome)) {
                chained++;
            } else if ("FELL".equals(outcome)) {
                falls++;
            }
            totalBlocks += cyc.blocksPlaced;
            setbacks += cyc.setbacks;
            sumJumpYawErr += cyc.jumpYawErr;
            sumPeakDegS += cyc.peakFrameDegS;
            if (cyc.landYawErr >= 0.0f) {
                sumLandYawErr += cyc.landYawErr;
                landCount++;
            }
            if (cyc.turnDelayMs >= 0L) {
                sumTurnDelayMs += cyc.turnDelayMs;
                turnCount++;
            }
            if (cyc.blocksPlaced > 0) {
                sumCtrOff += cyc.sumCenterOff;
                ctrCount += cyc.blocksPlaced;
            }
        }

        void write(PrintWriter out) {
            if (cycles == 0) {
                out.printf("#SUMMARY %-5s cycles=0%n", name);
                return;
            }
            out.printf("#SUMMARY %-5s cycles=%d chained=%d falls=%d blocks=%d avgBlk/cyc=%.2f setbacks=%d avgJumpYawErr=%.1f avgTurnDelayMs=%.0f avgPeakDegS=%.0f avgLandYawErr=%.1f avgCtrOff=%.2f%n",
                    name, cycles, chained, falls, totalBlocks, (double) totalBlocks / cycles, setbacks,
                    sumJumpYawErr / cycles,
                    turnCount > 0 ? sumTurnDelayMs / turnCount : -1.0,
                    sumPeakDegS / cycles,
                    landCount > 0 ? sumLandYawErr / landCount : -1.0,
                    ctrCount > 0 ? sumCtrOff / ctrCount : -1.0);
        }
    }
}
