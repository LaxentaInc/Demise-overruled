package wtf.demise.features.modules.impl.player;

import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.block.BlockAir;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import org.lwjglx.input.Keyboard;
import org.lwjglx.input.Mouse;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.misc.TickEvent;
import wtf.demise.events.impl.packet.PacketEvent;
import wtf.demise.events.impl.player.MoveInputEvent;
import wtf.demise.events.impl.player.UpdateEvent;
import wtf.demise.events.impl.render.Render3DEvent;
import net.minecraft.network.play.server.S08PacketPlayerPosLook;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.SliderValue;
import wtf.demise.utils.misc.ChatUtils;

@ModuleInfo(name = "TellyBridge", description = "100% physical screen/input Telly bridging activated by holding LMB + RMB.")
public class TellyBridge extends Module {
    private final BoolValue requireBothMouse = new BoolValue("Hold LMB+RMB", true, this);
    private final BoolValue autoProbe = new BoolValue("Auto probe", false, this);
    private final SliderValue turnSpeed = new SliderValue("Turn speed", 1650, 400, 2200, 25, this);
    private final SliderValue edgeThreshold = new SliderValue("Jump edge", 0.20f, 0.08f, 0.35f, 0.01f, this);
    private final SliderValue aimRelax = new SliderValue("Aim relax", 0.45f, 0.0f, 0.85f, 0.05f, this);
    private final SliderValue landPauseMs = new SliderValue("Land pause ms", 95, 0, 220, 5, this);

    // isolated test profiles cycling one anticheat variable at a time while keeping fast telly jump geometry
    private static final ProbeProfile[] PROFILES = new ProbeProfile[]{
            new ProbeProfile("P0_DISCRETE", true, false, 1750.0f, 850.0f, 2.45f, 999.0f, 65L, 125L),
            new ProbeProfile("P1_NOWRAP", true, true, 2350.0f, 1250.0f, 2.75f, 135.0f, 30L, 85L),
            new ProbeProfile("P2_SOFT_OUT", true, true, 1150.0f, 520.0f, 2.45f, 85.0f, 65L, 125L),
            new ProbeProfile("P3_SLOW_OUT", true, true, 750.0f, 380.0f, 2.45f, 60.0f, 95L, 150L),
            new ProbeProfile("P4_SOFT_ALL", true, true, 750.0f, 380.0f, 1.95f, 60.0f, 95L, 150L)
    };

    // default to p1_nowrap: preserves exact whentellyworked bridging with discrete wasd and no 360 wrap snaps
    private static final int DEFAULT_PROFILE_INDEX = 1;

    private int probeIndex = DEFAULT_PROFILE_INDEX;
    private int probeS08 = 0;
    private long probeStartMs = 0L;
    private long probeGraceUntilMs = 0L;
    private boolean probeLocked = false;
    private int bestProbeIndex = 0;
    private int bestProbeS08 = Integer.MAX_VALUE;
    private int[] probeS08History = new int[PROFILES.length];
    private int lastBudgetTick = -1;
    private float tickYawBudgetUsed = 0.0f;

    private boolean active = false;
    private boolean wasOnGround = true;
    private float initialYaw = 0.0f;
    private float targetYaw = 0.0f;
    private float targetPitch = 22.0f;
    private int turnSign = 1;
    private boolean returningForward = false;
    private int bridgeY = 0;
    private long jumpStartMs = 0L;
    private long landStartMs = 0L;
    private long lastFrameMs = 0L;
    private int lastPlaceTick = -1;
    private long lastMouseActiveMs = 0L;

    // per-cycle and per-block humanization state
    private long cycleTurnDelayMs = 55L;
    private long cycleLandPauseMs = 60L;
    private float cycleBackDeltaBias = 14.0f;
    private float cycleLandYawOffset = 0.0f;
    private float cycleLandPitch = 22.0f;
    private double faceTriU = 0.5;
    private double faceTriV = 0.6;
    private double targetFaceU = 0.5;
    private double targetFaceV = 0.6;
    private BlockPos lastAimPos = null;
    private boolean cycleStepUp = false;
    private int airBlocksPlaced = 0;

    public boolean isActive() {
        return isEnabled() && active;
    }

    public String getActiveProfileName() {
        if (!autoProbe.get()) {
            return PROFILES[DEFAULT_PROFILE_INDEX].name;
        }
        return PROFILES[probeIndex].name;
    }

    private ProbeProfile activeProfile() {
        if (!autoProbe.get()) {
            return PROFILES[DEFAULT_PROFILE_INDEX];
        }
        return PROFILES[probeIndex];
    }

    @Override
    public void onEnable() {
        active = false;
        probeIndex = autoProbe.get() ? 0 : DEFAULT_PROFILE_INDEX;
        probeS08 = 0;
        probeLocked = false;
        bestProbeIndex = 0;
        bestProbeS08 = Integer.MAX_VALUE;
        probeS08History = new int[PROFILES.length];
        lastFrameMs = System.currentTimeMillis();
        if (!requireBothMouse.get() && mc.thePlayer != null) {
            activateBridge();
        }
    }

    @Override
    public void onDisable() {
        deactivateBridge();
    }

    private void activateBridge() {
        if (mc.thePlayer == null) {
            return;
        }
        active = true;
        wasOnGround = mc.thePlayer.onGround;
        long now = System.currentTimeMillis();
        jumpStartMs = now;
        landStartMs = now;
        // preserve the player's actual starting yaw instead of snapping to a 90-degree cardinal rail
        initialYaw = mc.thePlayer.rotationYaw;
        // lock one turn side per bridge session so outbound and return swings never wrap 360
        turnSign = 1;
        returningForward = true;
        bridgeY = (int) Math.floor(mc.thePlayer.posY - 1.0);
        rollLandingVariance();
        rollJumpVariance();
        targetYaw = initialYaw + cycleLandYawOffset;
        targetPitch = cycleLandPitch;
        lastAimPos = null;
        lastFrameMs = now;
        if (autoProbe.get() && !probeLocked) {
            probeStartMs = now;
            probeGraceUntilMs = now + 200L;
            probeS08 = 0;
        }
    }

    // count incoming s08 setbacks per probe profile so auto-probe can rotate past flagged configs
    @EventTarget
    public void onPacket(PacketEvent e) {
        if (!active || !autoProbe.get() || e.getState() != PacketEvent.State.INCOMING) {
            return;
        }
        if (e.getPacket() instanceof S08PacketPlayerPosLook) {
            long now = System.currentTimeMillis();
            if (now >= probeGraceUntilMs) {
                probeS08++;
            }
        }
    }

    private void deactivateBridge() {
        active = false;
        if (mc.gameSettings == null) {
            return;
        }
        // restore all physical keybinds to real keyboard/mouse state
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindForward.getKeyCode(), Keyboard.isKeyDown(mc.gameSettings.keyBindForward.getKeyCode()));
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindBack.getKeyCode(), Keyboard.isKeyDown(mc.gameSettings.keyBindBack.getKeyCode()));
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindLeft.getKeyCode(), Keyboard.isKeyDown(mc.gameSettings.keyBindLeft.getKeyCode()));
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindRight.getKeyCode(), Keyboard.isKeyDown(mc.gameSettings.keyBindRight.getKeyCode()));
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindJump.getKeyCode(), Keyboard.isKeyDown(mc.gameSettings.keyBindJump.getKeyCode()));
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindSprint.getKeyCode(), Keyboard.isKeyDown(mc.gameSettings.keyBindSprint.getKeyCode()));
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindSneak.getKeyCode(), Keyboard.isKeyDown(mc.gameSettings.keyBindSneak.getKeyCode()));
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindUseItem.getKeyCode(), Mouse.isButtonDown(1));
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindAttack.getKeyCode(), Mouse.isButtonDown(0));
    }

    // moves the physical screen camera toward targetYaw/targetPitch quantized to minecraft mouse sensitivity gcd
    @EventTarget
    public void onRender3D(Render3DEvent e) {
        if (mc.thePlayer == null || mc.theWorld == null || mc.currentScreen != null) {
            return;
        }

        long now = System.currentTimeMillis();
        boolean lmb = Mouse.isButtonDown(0);
        boolean rmb = Mouse.isButtonDown(1);
        boolean bothHeld = !requireBothMouse.get() || (lmb && rmb);
        if (lmb || rmb) {
            lastMouseActiveMs = now;
        }

        if (bothHeld && !active) {
            activateBridge();
        } else if (active && requireBothMouse.get() && !lmb && !rmb && (now - lastMouseActiveMs >= 140L)) {
            // 140ms debounce prevents autoclicker pulses from resetting initialYaw mid-air
            deactivateBridge();
            return;
        }

        if (!active) {
            return;
        }

        float dtSec = Math.min(0.05f, Math.max(0.001f, (now - lastFrameMs) / 1000.0f));
        lastFrameMs = now;

        // sync jumpStartMs on the first airborne frame so render3d never treats takeoff as a 500ms-old landing return
        if (wasOnGround && !mc.thePlayer.onGround) {
            jumpStartMs = now;
            rollJumpVariance();
            wasOnGround = false;
        }

        // smoothly interpolate the face aim point at frame rate so per-block spread never causes step jitter
        double lerpAlpha = 1.0 - Math.exp(-dtSec * 14.0);
        faceTriU += (targetFaceU - faceTriU) * lerpAlpha;
        faceTriV += (targetFaceV - faceTriV) * lerpAlpha;

        // update targetYaw/targetPitch at frame rate so fast air motion never aims at a 50ms-stale pitch
        long airMs = mc.thePlayer.onGround ? 0L : (now - jumpStartMs);
        boolean landingSolid = !(mc.theWorld.getBlockState(new BlockPos(mc.thePlayer.posX, bridgeY, mc.thePlayer.posZ)).getBlock() instanceof BlockAir);
        updateTargetAngles(airMs, landingSolid);

        // slightly calmer ground return (2.45x, cap 1.20) paired with early 460ms return keeps jump #2 at 0 falls without 7800deg/s snaps
        ProbeProfile prof = activeProfile();
        if (mc.thePlayer.ticksExisted != lastBudgetTick) {
            lastBudgetTick = mc.thePlayer.ticksExisted;
            tickYawBudgetUsed = 0.0f;
        }
        float groundMult = mc.thePlayer.onGround ? prof.groundMult : 1.0f;
        float yawDiff = targetYaw - mc.thePlayer.rotationYaw;
        if (!prof.clampNoWrap && Math.abs(yawDiff) > 260.0f) {
            yawDiff = MathHelper.wrapAngleTo180_float(yawDiff);
        }
        float pitchDiff = targetPitch - mc.thePlayer.rotationPitch;
        float totalDiff = (float) Math.hypot(yawDiff, pitchDiff);
        // keep ground ease-out floor at 0.65 so the last 15-35deg finishes cleanly instead of drifting across jumps
        float easeScale = mc.thePlayer.onGround
                ? MathHelper.clamp_float(totalDiff / 45.0f, 0.65f, 1.20f)
                : MathHelper.clamp_float(totalDiff / 45.0f, 0.30f, 1.45f);
        float maxStep = (float) turnSpeed.get() * groundMult * easeScale * dtSec;
        float maxYawStep = maxStep;
        float maxPitchStep = maxStep;

        if (!mc.thePlayer.onGround && !returningForward) {
            // faster 35ms ramp into air flick catches block #1 cleanly without waiting on takeoff
            long airTurnElapsed = Math.max(0L, airMs - cycleTurnDelayMs);
            float ramp = MathHelper.clamp_float((airTurnElapsed + 15.0f) / 35.0f, 0.65f, 1.0f);
            maxYawStep = Math.min(maxStep, prof.outYawCap * ramp * dtSec);
            maxPitchStep = Math.min(maxStep, prof.outPitCap * ramp * dtSec);
        }

        // cap cumulative yaw moved across all render frames inside one server tick so high fps never creates giant tick snaps
        if (prof.clampNoWrap) {
            float remainingTickYaw = Math.max(0.0f, prof.maxTickYaw - tickYawBudgetUsed);
            maxYawStep = Math.min(maxYawStep, remainingTickYaw);
        }

        float stepYaw = MathHelper.clamp_float(yawDiff, -maxYawStep, maxYawStep);
        float stepPitch = MathHelper.clamp_float(pitchDiff, -maxPitchStep, maxPitchStep);

        // quantize rotation steps to minecraft's mouse sensitivity gcd so every delta maps to valid mouse counts
        float sens = mc.gameSettings.mouseSensitivity * 0.6f + 0.2f;
        float gcd = sens * sens * sens * 8.0f * 0.15f;
        if (gcd > 0.0f) {
            stepYaw = Math.round(stepYaw / gcd) * gcd;
            stepPitch = Math.round(stepPitch / gcd) * gcd;
        }

        tickYawBudgetUsed += Math.abs(stepYaw);
        mc.thePlayer.rotationYaw += stepYaw;
        mc.thePlayer.rotationPitch = MathHelper.clamp_float(mc.thePlayer.rotationPitch + stepPitch, -90.0f, 90.0f);
    }

    // queue block placement in TickEvent so it runs through vanilla runTick input handling just like a real mouse click
    @EventTarget
    public void onTick(TickEvent e) {
        if (!active || mc.thePlayer == null || mc.theWorld == null || mc.currentScreen != null) {
            return;
        }
        if (mc.thePlayer.onGround || mc.thePlayer.ticksExisted == lastPlaceTick) {
            return;
        }
        long airMs = System.currentTimeMillis() - jumpStartMs;
        if (airMs < 60L || airMs >= 640L) {
            return;
        }
        BlockData targetBlock = findChainBlock();
        if (targetBlock != null) {
            tryPhysicalPlace(targetBlock);
        }
    }

    @EventTarget
    public void onUpdate(UpdateEvent e) {
        if (mc.thePlayer == null || mc.theWorld == null || mc.currentScreen != null) {
            return;
        }
        if (!active) {
            return;
        }

        KeyBinding.setKeyBindState(mc.gameSettings.keyBindAttack.getKeyCode(), false);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindUseItem.getKeyCode(), false);

        int blockSlot = getBlockSlot();
        if (blockSlot != -1) {
            mc.thePlayer.inventory.currentItem = blockSlot;
        }

        boolean onGround = mc.thePlayer.onGround;
        long now = System.currentTimeMillis();
        if (autoProbe.get() && !probeLocked) {
            long elapsed = now - probeStartMs;
            if ((elapsed >= 1200L && probeS08 >= 4) || elapsed >= 3000L) {
                probeS08History[probeIndex] = probeS08;
                if (probeS08 < bestProbeS08) {
                    bestProbeS08 = probeS08;
                    bestProbeIndex = probeIndex;
                }
                String prevName = PROFILES[probeIndex].name;
                int prevS08 = probeS08;
                if (probeIndex + 1 < PROFILES.length) {
                    probeIndex++;
                    probeS08 = 0;
                    probeStartMs = now;
                    probeGraceUntilMs = now + 200L;
                    ChatUtils.sendMessageClient("[Probe] " + prevName + " s08=" + prevS08 + " -> trying " + PROFILES[probeIndex].name);
                } else {
                    probeIndex = bestProbeIndex;
                    probeLocked = true;
                    probeS08 = 0;
                    probeStartMs = now;
                    probeGraceUntilMs = now + 200L;
                    ChatUtils.sendMessageClient("[Probe] done! locking " + PROFILES[probeIndex].name + " (best s08=" + bestProbeS08 + ")");
                }
            }
        }
        if (wasOnGround && !onGround) {
            jumpStartMs = now;
            rollJumpVariance();
        } else if (!wasOnGround && onGround) {
            landStartMs = now;
            rollLandingVariance();
        }
        wasOnGround = onGround;
        long airMs = onGround ? 0L : (now - jumpStartMs);

        if (onGround) {
            bridgeY = (int) Math.floor(mc.thePlayer.posY - 1.0);
        }

        float yawErr = Math.abs(MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - initialYaw));
        boolean pauseDone = !onGround || (now - landStartMs) >= cycleLandPauseMs;
        boolean jumpNow = false;
        boolean pauseAtEdge = false;
        if (onGround) {
            double sinYaw = Math.sin(Math.toRadians(initialYaw));
            double cosYaw = Math.cos(Math.toRadians(initialYaw));
            double aheadX = mc.thePlayer.posX - sinYaw * edgeThreshold.get();
            double aheadZ = mc.thePlayer.posZ + cosYaw * edgeThreshold.get();
            double tightX = mc.thePlayer.posX - sinYaw * 0.10;
            double tightZ = mc.thePlayer.posZ + cosYaw * 0.10;
            boolean edgeAir = mc.theWorld.getBlockState(new BlockPos(aheadX, bridgeY, aheadZ)).getBlock() instanceof BlockAir;
            boolean tightEdgeAir = mc.theWorld.getBlockState(new BlockPos(tightX, bridgeY, tightZ)).getBlock() instanceof BlockAir;

            if (tightEdgeAir && yawErr < 55.0f) {
                // emergency edge jump at tip so we never walk off un-jumped into the void
                jumpNow = true;
            } else if (edgeAir) {
                if (pauseDone && yawErr < 14.0f) {
                    jumpNow = true;
                } else {
                    pauseAtEdge = true;
                }
            }
        }

        boolean moveForwardKey = yawErr < 75.0f;
        boolean holdLeftStrafe = !onGround;
        // sprint whenever aligned to prevent edge walk-offs when still turning back from the previous jump
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindSprint.getKeyCode(), yawErr < 22.0f && !pauseAtEdge && (pauseDone || yawErr < 15.0f));
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindSneak.getKeyCode(), pauseAtEdge || Keyboard.isKeyDown(mc.gameSettings.keyBindSneak.getKeyCode()));
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindForward.getKeyCode(), moveForwardKey);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindBack.getKeyCode(), !moveForwardKey);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindLeft.getKeyCode(), holdLeftStrafe);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindJump.getKeyCode(), jumpNow);

        boolean landingSolid = !(mc.theWorld.getBlockState(new BlockPos(mc.thePlayer.posX, bridgeY, mc.thePlayer.posZ)).getBlock() instanceof BlockAir);
        updateTargetAngles(airMs, landingSolid);
    }

    @EventTarget
    public void onMoveInput(MoveInputEvent e) {
        if (!active || mc.thePlayer == null) {
            return;
        }

        // project movement vector along initialYaw and gently center onto the parent block on ground to counter air strafe drift
        double yawRad = Math.toRadians(initialYaw);
        double fwdX = -Math.sin(yawRad);
        double fwdZ = Math.cos(yawRad);
        double rightX = -fwdZ;
        double rightZ = fwdX;

        double relYawRad = Math.toRadians(MathHelper.wrapAngleTo180_float(initialYaw - mc.thePlayer.rotationYaw));
        float projForward = (float) Math.cos(relYawRad);
        float projStrafe = (float) -Math.sin(relYawRad);

        // gently pull lateral drift back toward the parent block centerline on ground without slowing mid-air jumps
        if (mc.thePlayer.onGround) {
            double cx = Math.floor(mc.thePlayer.posX) + 0.5;
            double cz = Math.floor(mc.thePlayer.posZ) + 0.5;
            double latErr = (mc.thePlayer.posX - cx) * rightX + (mc.thePlayer.posZ - cz) * rightZ;
            if (Math.abs(latErr) > 0.06) {
                float centerPull = MathHelper.clamp_float((float) (-latErr * 1.5), -0.45f, 0.45f);
                double rotRad = Math.toRadians(mc.thePlayer.rotationYaw);
                double lookFwdX = -Math.sin(rotRad);
                double lookFwdZ = Math.cos(rotRad);
                double lookRightX = -lookFwdZ;
                double lookRightZ = lookFwdX;
                projForward += (float) ((rightX * lookFwdX + rightZ * lookFwdZ) * centerPull);
                projStrafe -= (float) ((rightX * lookRightX + rightZ * lookRightZ) * centerPull);
            }
        }

        float peak = Math.max(Math.abs(projForward), Math.abs(projStrafe));
        if (peak > 0.001f) {
            projForward /= peak;
            projStrafe /= peak;
        }

        // if still turning sharply on ground at the edge, apply counter-brake so residual momentum never walks off sideways
        float yawErr = Math.abs(MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - initialYaw));
        float outFwd = projForward;
        float outStr = projStrafe;
        if (mc.thePlayer.onGround && yawErr >= 30.0f) {
            outFwd = -projForward;
            outStr = -projStrafe;
        }

        // quantize movement inputs to legal discrete {-1, 0, 1} wasd combinations so simulation anticheats never flag analog vectors
        if (activeProfile().discreteWasd) {
            float[] discrete = snapToDiscreteWasd(outFwd, outStr);
            e.setForward(discrete[0]);
            e.setStrafe(discrete[1]);
        } else {
            e.setForward(MathHelper.clamp_float(outFwd, -1.0f, 1.0f));
            e.setStrafe(MathHelper.clamp_float(outStr, -1.0f, 1.0f));
        }
    }

    // picks the legal keyboard direction in {-1, 0, 1} x {-1, 0, 1} closest in angle to the desired movement vector
    private float[] snapToDiscreteWasd(float forward, float strafe) {
        double mag = Math.hypot(forward, strafe);
        if (mag < 0.05) {
            return new float[]{0.0f, 0.0f};
        }
        double dirX = forward / mag;
        double dirZ = strafe / mag;
        float bestF = 0.0f;
        float bestS = 0.0f;
        double bestDot = -2.0;
        for (int f = -1; f <= 1; f++) {
            for (int s = -1; s <= 1; s++) {
                if (f == 0 && s == 0) {
                    continue;
                }
                double cm = Math.hypot(f, s);
                double dot = (f / cm) * dirX + (s / cm) * dirZ;
                if (dot > bestDot) {
                    bestDot = dot;
                    bestF = f;
                    bestS = s;
                }
            }
        }
        return new float[]{bestF, bestS};
    }

    // finds the next solid block face at bridgeY along initialYaw, optionally placing on top after 3+ horizontal blocks
    private BlockData findChainBlock() {
        EnumFacing moveFacing = EnumFacing.fromAngle(initialYaw);
        EnumFacing backFacing = moveFacing.getOpposite();
        BlockPos playerFootPlane = new BlockPos(mc.thePlayer.posX, bridgeY, mc.thePlayer.posZ);

        // finish 2+ horizontal landing blocks first, then climb cleanly on top face while above bridgeY
        if (cycleStepUp && airBlocksPlaced >= 2 && mc.thePlayer.posY >= bridgeY + 1.02) {
            for (int i = -1; i <= 0; i++) {
                BlockPos topTarget = playerFootPlane.offset(backFacing, i);
                BlockPos aboveTop = topTarget.up();
                if (!(mc.theWorld.getBlockState(topTarget).getBlock() instanceof BlockAir)
                        && mc.theWorld.getBlockState(aboveTop).getBlock() instanceof BlockAir) {
                    return new BlockData(topTarget, EnumFacing.UP);
                }
            }
        }

        // scan from 2 blocks ahead back to 3 blocks behind at bridgeY so we never lose the 3rd/4th block
        for (int i = -2; i <= 3; i++) {
            BlockPos candidateAir = playerFootPlane.offset(backFacing, i);
            BlockPos anchorSolid = candidateAir.offset(backFacing);
            if (mc.theWorld.getBlockState(candidateAir).getBlock() instanceof BlockAir
                    && !(mc.theWorld.getBlockState(anchorSolid).getBlock() instanceof BlockAir)) {
                return new BlockData(anchorSolid, moveFacing);
            }
        }
        return null;
    }

    private void tryPhysicalPlace(BlockData targetBlock) {
        if (mc.thePlayer.getHeldItem() == null || !(mc.thePlayer.getHeldItem().getItem() instanceof ItemBlock)) {
            return;
        }
        if (mc.thePlayer.ticksExisted == lastPlaceTick) {
            return;
        }

        if (mc.entityRenderer != null) {
            mc.entityRenderer.getMouseOver(1.0f);
        }
        MovingObjectPosition mop = mc.objectMouseOver;
        if (mop == null || mop.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK) {
            return;
        }
        BlockPos hitPos = mop.getBlockPos();
        // allow safe top faces only after 2+ horizontal blocks are down and feet have cleared bridgeY so we never wall-block
        boolean matchesTarget = hitPos.equals(targetBlock.pos) && mop.sideHit == targetBlock.facing;
        boolean safeUp = mop.sideHit != EnumFacing.UP || hitPos.getY() < bridgeY || (cycleStepUp && airBlocksPlaced >= 2 && mc.thePlayer.posY >= bridgeY + 1.02);
        boolean safeExtraFace = hitPos.getY() <= bridgeY && mop.sideHit != EnumFacing.DOWN && safeUp && hitPos.distanceSq(targetBlock.pos) <= 2.5;
        if (matchesTarget || safeExtraFace) {
            // queue a real pressTime click into vanilla runTick instead of calling rightClickMouse outside the tick input phase
            KeyBinding.onTick(mc.gameSettings.keyBindUseItem.getKeyCode());
            lastPlaceTick = mc.thePlayer.ticksExisted;
            airBlocksPlaced++;
            // shift aim smoothly to a fresh spot inside the safe face zone so consecutive blocks never hit one exact pixel
            driftTrianglePoint();
        }
    }

    // updates targetYaw/targetPitch using per-cycle random delays and a steady triangular face comfort zone
    private void updateTargetAngles(long airMs, boolean landingSolid) {
        // hold air window slightly longer so jumps consistently hit 4 blocks and step-up cycles catch the top face
        long returnThreshold = cycleStepUp ? 520L : 480L;
        if (mc.thePlayer.onGround || (airMs >= returnThreshold && landingSolid) || airMs >= 640L) {
            returningForward = true;
            targetYaw = initialYaw + cycleLandYawOffset;
            targetPitch = cycleLandPitch;
            return;
        }

        returningForward = false;
        if (airMs < cycleTurnDelayMs) {
            // human takeoff dwell before turning directly toward the block face
            targetYaw = mc.thePlayer.rotationYaw;
            targetPitch = mc.thePlayer.rotationPitch;
            return;
        }

        BlockData aimBlock = findChainBlock();
        if (aimBlock != null) {
            lastAimPos = aimBlock.pos;
            // auto-center target back toward block middle if late in jump with fewer than 2 blocks placed so drift cannot cause falls
            if (airMs > 260L && airBlocksPlaced < 2) {
                targetFaceU += (0.5 - targetFaceU) * 0.35;
                targetFaceV += (0.58 - targetFaceV) * 0.35;
            }
            Vec3 hitVec = getTriangleFacePoint(aimBlock.pos, aimBlock.facing);
            float[] rots = getRotationsTo(hitVec);
            // keep outbound yaw on the turnSign side up to 205deg so left-strafe drift can aim past 180 without hitting the right corner
            float rawOffset = MathHelper.wrapAngleTo180_float(rots[0] - initialYaw);
            float signedOffset = rawOffset * turnSign;
            if (signedOffset < -90.0f) {
                signedOffset += 360.0f;
            }
            float clampedOffset = MathHelper.clamp_float(signedOffset, 122.0f, 205.0f);
            targetYaw = initialYaw + turnSign * clampedOffset;
            float maxPitch = aimBlock.facing == EnumFacing.UP ? 86.5f : 82.0f;
            targetPitch = MathHelper.clamp_float(rots[1], 45.0f, maxPitch);
        } else {
            targetYaw = initialYaw + turnSign * (158.0f - cycleBackDeltaBias * 0.35f);
            targetPitch = 72.0f;
        }
    }

    private void rollLandingVariance() {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        int maxPause = Math.round(landPauseMs.get());
        if (maxPause <= 0) {
            cycleLandPauseMs = 0L;
        } else {
            int minPause = Math.max(20, maxPause / 4);
            cycleLandPauseMs = rng.nextInt(minPause, maxPause + 1);
        }
        cycleLandYawOffset = (rng.nextFloat() - 0.5f) * 6.0f;
        cycleLandPitch = 18.5f + rng.nextFloat() * 9.5f;
    }

    private void rollJumpVariance() {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        ProbeProfile prof = activeProfile();
        // per-profile takeoff dwell so auto-probe can compare baseline vs slightly calmer timing
        cycleTurnDelayMs = rng.nextLong(prof.dwellMinMs, prof.dwellMaxMs);
        cycleBackDeltaBias = 6.0f + rng.nextFloat() * 18.0f;
        cycleStepUp = rng.nextFloat() < 0.45f;
        airBlocksPlaced = 0;
        pickTrianglePoint();
    }

    // samples (u, v) once per jump inside a tightened safe upside-down triangle so aim never drifts off the block edge
    private void pickTrianglePoint() {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        float relax = aimRelax.get();
        if (relax <= 0.01f) {
            faceTriU = 0.5;
            faceTriV = 0.55;
            targetFaceU = 0.5;
            targetFaceV = 0.55;
            return;
        }
        double v = 0.36 + rng.nextDouble() * 0.48;
        double normHeight = (v - 0.36) / 0.48;
        double halfWidth = relax * (0.12 + 0.26 * normHeight);
        double u = 0.5 + (rng.nextDouble() * 2.0 - 1.0) * halfWidth;
        targetFaceU = MathHelper.clamp_double(u, 0.20, 0.80);
        targetFaceV = MathHelper.clamp_double(v, 0.30, 0.86);
        faceTriU = targetFaceU;
        faceTriV = targetFaceV;
    }

    // picks a new smooth destination inside the safe face zone after each block; onRender3D interpolates toward it continuously
    private void driftTrianglePoint() {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        float relax = aimRelax.get();
        if (relax <= 0.01f) {
            return;
        }
        double v = 0.36 + rng.nextDouble() * 0.48;
        double normHeight = (v - 0.36) / 0.48;
        double halfWidth = relax * (0.12 + 0.26 * normHeight);
        double u = 0.5 + (rng.nextDouble() * 2.0 - 1.0) * halfWidth;
        targetFaceU = MathHelper.clamp_double(u, 0.20, 0.80);
        targetFaceV = MathHelper.clamp_double(v, 0.30, 0.86);
    }

    private Vec3 getTriangleFacePoint(BlockPos pos, EnumFacing face) {
        double x = pos.getX() + 0.5;
        double y = pos.getY() + 0.5;
        double z = pos.getZ() + 0.5;
        switch (face) {
            case NORTH:
                return new Vec3(pos.getX() + faceTriU, pos.getY() + faceTriV, pos.getZ());
            case SOUTH:
                return new Vec3(pos.getX() + faceTriU, pos.getY() + faceTriV, pos.getZ() + 1.0);
            case WEST:
                return new Vec3(pos.getX(), pos.getY() + faceTriV, pos.getZ() + faceTriU);
            case EAST:
                return new Vec3(pos.getX() + 1.0, pos.getY() + faceTriV, pos.getZ() + faceTriU);
            case UP:
                return new Vec3(pos.getX() + faceTriU, pos.getY() + 1.0, pos.getZ() + faceTriV);
            default:
                return new Vec3(x + face.getFrontOffsetX() * 0.5, y + face.getFrontOffsetY() * 0.5, z + face.getFrontOffsetZ() * 0.5);
        }
    }

    private float[] getRotationsTo(Vec3 target) {
        double dx = target.xCoord - mc.thePlayer.posX;
        double dy = target.yCoord - (mc.thePlayer.posY + mc.thePlayer.getEyeHeight());
        double dz = target.zCoord - mc.thePlayer.posZ;
        double horiz = Math.hypot(dx, dz);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, horiz));
        return new float[]{yaw, MathHelper.clamp_float(pitch, -90.0f, 90.0f)};
    }

    private int getBlockSlot() {
        for (int i = 0; i < 9; i++) {
            ItemStack stack = mc.thePlayer.inventory.getStackInSlot(i);
            if (stack != null && stack.getItem() instanceof ItemBlock && stack.stackSize > 0) {
                return i;
            }
        }
        return -1;
    }

    private static final class ProbeProfile {
        final String name;
        final boolean discreteWasd;
        final boolean clampNoWrap;
        final float outYawCap;
        final float outPitCap;
        final float groundMult;
        final float maxTickYaw;
        final long dwellMinMs;
        final long dwellMaxMs;

        ProbeProfile(String name, boolean discreteWasd, boolean clampNoWrap,
                     float outYawCap, float outPitCap, float groundMult, float maxTickYaw,
                     long dwellMinMs, long dwellMaxMs) {
            this.name = name;
            this.discreteWasd = discreteWasd;
            this.clampNoWrap = clampNoWrap;
            this.outYawCap = outYawCap;
            this.outPitCap = outPitCap;
            this.groundMult = groundMult;
            this.maxTickYaw = maxTickYaw;
            this.dwellMinMs = dwellMinMs;
            this.dwellMaxMs = dwellMaxMs;
        }
    }

    private static final class BlockData {
        final BlockPos pos;
        final EnumFacing facing;

        BlockData(BlockPos pos, EnumFacing facing) {
            this.pos = pos;
            this.facing = facing;
        }
    }
}
