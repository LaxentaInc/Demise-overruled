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
import org.lwjglx.input.Keyboard;
import org.lwjglx.input.Mouse;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.misc.TickEvent;
import wtf.demise.events.impl.player.MoveInputEvent;
import wtf.demise.events.impl.player.UpdateEvent;
import wtf.demise.events.impl.render.Render3DEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.SliderValue;

@ModuleInfo(name = "TellyBridge", description = "100% physical screen/input Telly bridging activated by holding LMB + RMB.")
public class TellyBridge extends Module {
    private final BoolValue requireBothMouse = new BoolValue("Hold LMB+RMB", true, this);
    private final SliderValue turnSpeed = new SliderValue("Turn speed", 1650, 400, 2200, 25, this);
    private final SliderValue edgeThreshold = new SliderValue("Jump edge", 0.20f, 0.08f, 0.35f, 0.01f, this);
    private final SliderValue aimRelax = new SliderValue("Aim relax", 0.45f, 0.0f, 0.85f, 0.05f, this);
    private final SliderValue landPauseMs = new SliderValue("Land pause ms", 95, 0, 220, 5, this);

    private boolean active = false;
    private boolean wasOnGround = true;
    private float initialYaw = 0.0f;
    private double laneCenterX = 0.0;
    private double laneCenterZ = 0.0;
    private boolean latCorrecting = false;
    private int bridgeY = 0;
    private long jumpStartMs = 0L;
    private long landStartMs = 0L;
    private long lastFrameMs = 0L;
    private int lastPlaceTick = -1;
    private long lastMouseActiveMs = 0L;

    // single smoothstep s-curve arc state shared cleanly between outward and return rotations
    private boolean returning = true;
    private boolean outStartedThisJump = false;
    private boolean backStartThisJump = false;
    private long arcStartMs = 0L;
    private long arcDurationMs = 190L;
    private float arcStartYaw = 0.0f;
    private float arcStartPitch = 22.0f;
    private float arcTargetYaw = 0.0f;
    private float arcTargetPitch = 22.0f;

    // per-cycle randomized telly parameters derived from human telemetry distributions
    private long cycleTurnDelayMs = 10L;
    private long cycleOutDurMs = 175L;
    private long cycleBackDurMs = 140L;
    private long cycleLandPauseMs = 40L;
    private float cycleOutYawOffset = 176.0f;
    private float cycleOutStartPitch = 60.5f;
    private float cycleLandYawOffset = 0.0f;
    private float cycleLandPitch = 22.0f;
    private float followPitch = 60.5f;
    // stores the exact 360*k revolution of initialYaw at takeoff so return arcs never flip across +-180deg
    private float cycleForwardYaw = 0.0f;

    public boolean isActive() {
        return isEnabled() && active;
    }

    @Override
    public void onEnable() {
        active = false;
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
        lastFrameMs = now;
        // snap initialYaw to the nearest cardinal block axis so off-angle starts never walk sideways off the 1-block lane
        initialYaw = Math.round(mc.thePlayer.rotationYaw / 90.0f) * 90.0f;
        laneCenterX = Math.floor(mc.thePlayer.posX) + 0.5;
        laneCenterZ = Math.floor(mc.thePlayer.posZ) + 0.5;
        latCorrecting = false;
        bridgeY = (int) Math.floor(mc.thePlayer.posY - 1.0);
        rollLandingVariance();
        rollJumpVariance();
        returning = true;
        outStartedThisJump = false;
        backStartThisJump = false;
        arcStartMs = now;
        arcDurationMs = 150L;
        arcStartYaw = mc.thePlayer.rotationYaw;
        arcStartPitch = mc.thePlayer.rotationPitch;
        arcTargetYaw = arcStartYaw + MathHelper.wrapAngleTo180_float((initialYaw + cycleLandYawOffset) - arcStartYaw);
        arcTargetPitch = cycleLandPitch;
        followPitch = cycleOutStartPitch;
        cycleForwardYaw = arcTargetYaw - cycleLandYawOffset;
    }

    private void deactivateBridge() {
        active = false;
        if (mc.gameSettings == null) {
            return;
        }
        // restore all keybinds to physical keyboard and mouse state on exit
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

    // advances camera along the active smoothstep s-curve and monotonic anchor pitch follower, quantized to minecraft mouse gcd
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
            // 140ms debounce stops autoclicker gaps from resetting initialYaw mid-jump
            deactivateBridge();
            return;
        }

        if (!active) {
            return;
        }

        float dtSec = Math.min(0.05f, Math.max(0.001f, (now - lastFrameMs) / 1000.0f));
        lastFrameMs = now;

        long airMs = mc.thePlayer.onGround ? 0L : (now - jumpStartMs);
        updateRotationPhase(now, airMs);

        long elapsed = Math.max(0L, now - arcStartMs);
        float rawT = MathHelper.clamp_float((float) elapsed / (float) Math.max(100L, arcDurationMs), 0.0f, 1.0f);
        float easedT = rawT * rawT * (3.0f - 2.0f * rawT);

        float desiredYaw = arcStartYaw + (arcTargetYaw - arcStartYaw) * easedT;
        float desiredPitch;
        if (returning) {
            desiredPitch = arcStartPitch + (arcTargetPitch - arcStartPitch) * easedT;
        } else if (rawT < 1.0f) {
            desiredPitch = arcStartPitch + (arcTargetPitch - arcStartPitch) * easedT;
            followPitch = desiredPitch;
        } else {
            // sweep gently downward and clutch toward 79deg only if landing still lacks a safe block past 440ms
            long airMsNow = System.currentTimeMillis() - jumpStartMs;
            float frac = MathHelper.clamp_float((float) (airMsNow - 190L) / 270.0f, 0.0f, 1.0f);
            float sched = cycleOutStartPitch + 11.5f * frac;
            float anchorPitch = computeAnchorPitch();
            float targetP = Math.max(sched, anchorPitch);
            if (!hasSafeLandingBlock(airMsNow) && airMsNow >= 440L) {
                targetP = Math.max(targetP, 79.0f);
            }
            if (targetP > followPitch) {
                float maxRate = 95.0f * dtSec;
                followPitch = Math.min(targetP, followPitch + maxRate);
            }
            desiredPitch = followPitch;
        }

        float stepYaw = desiredYaw - mc.thePlayer.rotationYaw;
        float stepPitch = desiredPitch - mc.thePlayer.rotationPitch;

        float sens = mc.gameSettings.mouseSensitivity * 0.6f + 0.2f;
        float gcd = sens * sens * sens * 8.0f * 0.15f;
        if (gcd > 0.0f) {
            stepYaw = Math.round(stepYaw / gcd) * gcd;
            stepPitch = Math.round(stepPitch / gcd) * gcd;
        }

        mc.thePlayer.rotationYaw += stepYaw;
        mc.thePlayer.rotationPitch = MathHelper.clamp_float(mc.thePlayer.rotationPitch + stepPitch, -90.0f, 90.0f);
    }

    // queues block placement inside TickEvent so vanilla runTick processes the click with fresh mouseover raycast
    @EventTarget
    public void onTick(TickEvent e) {
        if (!active || mc.thePlayer == null || mc.theWorld == null || mc.currentScreen != null) {
            return;
        }
        if (mc.thePlayer.onGround || returning || mc.thePlayer.ticksExisted == lastPlaceTick) {
            return;
        }
        long airMs = System.currentTimeMillis() - jumpStartMs;
        long minPlaceMs = backStartThisJump ? 40L : 100L;
        if (airMs < minPlaceMs || airMs >= 560L) {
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
        if (wasOnGround && !onGround) {
            jumpStartMs = now;
            rollJumpVariance();
        } else if (!wasOnGround && onGround) {
            landStartMs = now;
            rollLandingVariance();
        }
        wasOnGround = onGround;

        if (onGround) {
            bridgeY = (int) Math.floor(mc.thePlayer.posY - 1.0);
        }

        float yawErr = Math.abs(MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - initialYaw));
        boolean jumpNow = false;
        if (onGround) {
            double sinYaw = Math.sin(Math.toRadians(initialYaw));
            double cosYaw = Math.cos(Math.toRadians(initialYaw));
            double aheadX = mc.thePlayer.posX - sinYaw * edgeThreshold.get();
            double aheadZ = mc.thePlayer.posZ + cosYaw * edgeThreshold.get();
            double tightX = mc.thePlayer.posX - sinYaw * 0.10;
            double tightZ = mc.thePlayer.posZ + cosYaw * 0.10;
            boolean edgeAir = mc.theWorld.getBlockState(new BlockPos(aheadX, bridgeY, aheadZ)).getBlock() instanceof BlockAir;
            boolean tightEdgeAir = mc.theWorld.getBlockState(new BlockPos(tightX, bridgeY, tightZ)).getBlock() instanceof BlockAir;
            boolean pauseDone = (now - landStartMs) >= cycleLandPauseMs;

            if (tightEdgeAir) {
                // jump immediately at the tight edge so single-block step-ups never walk off at v.y=-0.155
                jumpNow = true;
            } else if (edgeAir && pauseDone && yawErr < 45.0f) {
                jumpNow = true;
            }
        }

        // keep physical sprint/wasd bindings aligned with camera facing without forced sneak stalls on landing
        boolean moveForwardKey = yawErr < 75.0f;
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindSprint.getKeyCode(), yawErr < 45.0f);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindSneak.getKeyCode(), Keyboard.isKeyDown(mc.gameSettings.keyBindSneak.getKeyCode()));
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindForward.getKeyCode(), moveForwardKey);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindBack.getKeyCode(), !moveForwardKey);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindJump.getKeyCode(), jumpNow);

        long airMs = onGround ? 0L : (now - jumpStartMs);
        updateRotationPhase(now, airMs);
    }

    @EventTarget
    public void onMoveInput(MoveInputEvent e) {
        if (!active || mc.thePlayer == null) {
            return;
        }

        // apply discrete a/d lateral correction only while airborne so ground movement never jitters
        float leftInit = 0.0f;
        if (!mc.thePlayer.onGround) {
            double initRad = Math.toRadians(initialYaw);
            double rightX = -Math.cos(initRad);
            double rightZ = -Math.sin(initRad);
            double rightOffset = (mc.thePlayer.posX - laneCenterX) * rightX + (mc.thePlayer.posZ - laneCenterZ) * rightZ;
            if (latCorrecting) {
                if (Math.abs(rightOffset) < 0.08) {
                    latCorrecting = false;
                }
            } else if (Math.abs(rightOffset) > 0.16) {
                latCorrecting = true;
            }
            if (latCorrecting) {
                leftInit = rightOffset > 0.0 ? 1.0f : -1.0f;
            }
        } else {
            latCorrecting = false;
        }

        double relYawRad = Math.toRadians(MathHelper.wrapAngleTo180_float(initialYaw - mc.thePlayer.rotationYaw));
        float cosRel = (float) Math.cos(relYawRad);
        float sinRel = (float) Math.sin(relYawRad);
        float projForward = cosRel + leftInit * sinRel;
        float projStrafe = -sinRel + leftInit * cosRel;
        float peak = Math.max(Math.abs(projForward), Math.abs(projStrafe));
        if (peak > 0.001f) {
            projForward /= peak;
            projStrafe /= peak;
        }

        // quantize desired forward/center vector into legal discrete {-1, 0, 1} inputs without ground counter-braking
        float[] discrete = snapToDiscreteWasd(projForward, projStrafe);
        e.setForward(discrete[0]);
        e.setStrafe(discrete[1]);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindLeft.getKeyCode(), discrete[1] > 0.0f);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindRight.getKeyCode(), discrete[1] < 0.0f);
    }

    // picks the legal keyboard direction in {-1, 0, 1} x {-1, 0, 1} closest to the desired movement vector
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

    // scans bridgeY+1 and bridgeY front-to-back along initialYaw for the leading exposed forward face
    private BlockData findChainBlock() {
        EnumFacing moveFacing = EnumFacing.fromAngle(initialYaw);
        EnumFacing backFacing = moveFacing.getOpposite();
        BlockPos feetBase = new BlockPos(mc.thePlayer.posX, bridgeY, mc.thePlayer.posZ);

        for (int yOff = 1; yOff >= 0; yOff--) {
            BlockPos plane = feetBase.up(yOff);
            for (int i = -2; i <= 4; i++) {
                BlockPos candidateAir = plane.offset(backFacing, i);
                BlockPos anchorSolid = candidateAir.offset(backFacing);
                if (mc.theWorld.getBlockState(candidateAir).getBlock() instanceof BlockAir
                        && !(mc.theWorld.getBlockState(anchorSolid).getBlock() instanceof BlockAir)) {
                    return new BlockData(anchorSolid, moveFacing);
                }
            }
        }
        return null;
    }

    // calculates downward pitch toward the leading anchor face, never dipping below cycleOutStartPitch so pitch never bounces upward
    private float computeAnchorPitch() {
        BlockData anchor = findChainBlock();
        if (anchor == null) {
            return backStartThisJump ? 73.0f : 68.0f;
        }
        double initRad = Math.toRadians(initialYaw);
        double fwdX = -Math.sin(initRad);
        double fwdZ = Math.cos(initRad);
        EnumFacing face = anchor.facing;
        double targetX = anchor.pos.getX() + 0.5 + face.getFrontOffsetX() * 0.5;
        double targetY = anchor.pos.getY() + 0.45;
        double targetZ = anchor.pos.getZ() + 0.5 + face.getFrontOffsetZ() * 0.5;
        double behindDist = (mc.thePlayer.posX - targetX) * fwdX + (mc.thePlayer.posZ - targetZ) * fwdZ;
        double clampedHoriz = Math.max(0.22, behindDist);
        double eyeY = mc.thePlayer.posY + mc.thePlayer.getEyeHeight();
        double dropY = eyeY - targetY;
        float pitch = (float) Math.toDegrees(Math.atan2(dropY, clampedHoriz));
        float minP = backStartThisJump ? 64.0f : cycleOutStartPitch;
        return MathHelper.clamp_float(pitch, minP, 76.5f);
    }

    // simulates up to 14 air ticks with minecraft gravity/drag to confirm both front and center feet land solidly on a placed block
    private boolean hasSafeLandingBlock(long airMs) {
        double initRad = Math.toRadians(initialYaw);
        double fwdX = -Math.sin(initRad);
        double fwdZ = Math.cos(initRad);
        double sy = mc.thePlayer.posY;
        double sx = mc.thePlayer.posX;
        double sz = mc.thePlayer.posZ;
        double svx = mc.thePlayer.motionX;
        double svy = mc.thePlayer.motionY;
        double svz = mc.thePlayer.motionZ;

        for (int t = 1; t <= 14; t++) {
            double nextY = sy + svy;
            double nextX = sx + svx;
            double nextZ = sz + svz;
            for (int ly = bridgeY + 1; ly >= bridgeY; ly--) {
                double top = ly + 1.0;
                if (sy >= top - 0.15 && nextY <= top) {
                    boolean frontSolid = !(mc.theWorld.getBlockState(new BlockPos(nextX + fwdX * 0.12, ly, nextZ + fwdZ * 0.12)).getBlock() instanceof BlockAir);
                    boolean backSolid = !(mc.theWorld.getBlockState(new BlockPos(nextX - fwdX * 0.12, ly, nextZ - fwdZ * 0.12)).getBlock() instanceof BlockAir);
                    if (frontSolid && backSolid) {
                        return true;
                    }
                }
            }
            sy = nextY;
            sx = nextX;
            sz = nextZ;
            svy = (svy - 0.08) * 0.98;
            svx *= 0.91 * 0.98;
            svz *= 0.91 * 0.98;
            // approximate air acceleration back toward target movement along initialYaw
            svx += fwdX * 0.02 * 0.98;
            svz += fwdZ * 0.02 * 0.98;
            if (sy < bridgeY - 0.5) {
                return false;
            }
        }
        return false;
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

        // reject stray neighboring-column placements while turning around so chains never break off-lane
        double initRad = Math.toRadians(initialYaw);
        double rightX = -Math.cos(initRad);
        double rightZ = -Math.sin(initRad);
        double hitLatOffset = Math.abs(((hitPos.getX() + 0.5) - laneCenterX) * rightX + ((hitPos.getZ() + 0.5) - laneCenterZ) * rightZ);
        if (hitLatOffset > 0.55) {
            return;
        }

        // allow primary chain faces and safe step-up extensions at bridgeY+1 side faces, blocking bridgeY+1 top faces to prevent walls
        boolean matchesTarget = hitPos.equals(targetBlock.pos) && mop.sideHit == targetBlock.facing;
        boolean safeUp = mop.sideHit != EnumFacing.UP || hitPos.getY() < bridgeY || (hitPos.getY() == bridgeY && mc.thePlayer.posY >= bridgeY + 1.05);
        boolean validHeight = hitPos.getY() <= bridgeY || (hitPos.getY() == bridgeY + 1 && mop.sideHit == targetBlock.facing);
        if (matchesTarget || (validHeight && mop.sideHit != EnumFacing.DOWN && safeUp && hitPos.distanceSq(targetBlock.pos) <= 4.0)) {
            KeyBinding.onTick(mc.gameSettings.keyBindUseItem.getKeyCode());
            lastPlaceTick = mc.thePlayer.ticksExisted;
        }
    }

    // manages the single outward arc -> monotonic anchor follow -> single unwrapped return arc per jump
    private void updateRotationPhase(long now, long airMs) {
        boolean safeLand = hasSafeLandingBlock(airMs);
        long returnMinMs = backStartThisJump ? 285L : 340L;
        long maxHoldMs = safeLand ? 485L : 545L;
        boolean shouldReturn = mc.thePlayer.onGround || airMs >= maxHoldMs || (airMs >= returnMinMs && safeLand);
        if (shouldReturn) {
            if (outStartedThisJump) {
                startReturnArc(now);
            }
            return;
        }

        if (airMs < cycleTurnDelayMs) {
            return;
        }

        if (!outStartedThisJump) {
            returning = false;
            outStartedThisJump = true;
            arcStartMs = now;
            arcStartYaw = mc.thePlayer.rotationYaw;
            arcStartPitch = mc.thePlayer.rotationPitch;

            // anchor return yaw to the exact 360*k revolution of initialYaw at takeoff so returning always unwinds backward
            cycleForwardYaw = arcStartYaw + MathHelper.wrapAngleTo180_float(initialYaw - arcStartYaw);

            double initRad = Math.toRadians(initialYaw);
            double rightX = -Math.cos(initRad);
            double rightZ = -Math.sin(initRad);
            double rightOffset = (mc.thePlayer.posX - laneCenterX) * rightX + (mc.thePlayer.posZ - laneCenterZ) * rightZ;
            float centerBias = MathHelper.clamp_float((float) (rightOffset * 24.0), -8.0f, 8.0f);
            float aimYaw = initialYaw + cycleOutYawOffset + centerBias;

            float deltaOut = MathHelper.wrapAngleTo180_float(aimYaw - arcStartYaw);
            arcTargetYaw = arcStartYaw + deltaOut;
            // scale outward arc duration proportionally to the remaining angle so mid-return jumps never snap
            float effectiveSpeed = Math.max(1250.0f, (float) turnSpeed.get());
            long scaledOut = Math.round((1.5f * Math.abs(deltaOut) / effectiveSpeed) * 1000.0f);
            arcDurationMs = backStartThisJump
                    ? Math.max(85L, Math.min(130L, scaledOut))
                    : Math.max(95L, Math.min(cycleOutDurMs, Math.max(scaledOut, 95L)));

            arcTargetPitch = backStartThisJump
                    ? MathHelper.clamp_float(Math.max(arcStartPitch, 71.5f), 68.0f, 75.5f)
                    : cycleOutStartPitch;
            followPitch = arcTargetPitch;
        }
    }

    private void startReturnArc(long now) {
        if (returning) {
            return;
        }
        returning = true;
        arcStartMs = now;
        arcDurationMs = cycleBackDurMs;
        arcStartYaw = mc.thePlayer.rotationYaw;
        arcStartPitch = mc.thePlayer.rotationPitch;
        // return directly to the takeoff forward revolution instead of re-wrapping across +-180deg
        arcTargetYaw = cycleForwardYaw + cycleLandYawOffset;
        arcTargetPitch = cycleLandPitch;
    }

    private void rollLandingVariance() {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        int maxPause = Math.round(landPauseMs.get());
        if (maxPause <= 0) {
            cycleLandPauseMs = 0L;
        } else {
            int cappedMax = Math.min(maxPause, 45);
            int minPause = Math.max(0, cappedMax / 3);
            cycleLandPauseMs = rng.nextInt(minPause, cappedMax + 1);
        }
        cycleLandYawOffset = (rng.nextFloat() - 0.5f) * 8.0f;
        cycleLandPitch = 19.0f + rng.nextFloat() * 8.0f;
    }

    private void rollJumpVariance() {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        float effectiveSpeed = Math.max(1250.0f, (float) turnSpeed.get());
        long baseOutMs = Math.round((1.5f * 176.0f / effectiveSpeed) * 1000.0f);
        long jitteredOut = Math.round(baseOutMs * (0.92f + rng.nextFloat() * 0.14f));
        cycleTurnDelayMs = rng.nextLong(5L, 15L);
        cycleOutDurMs = Math.max(145L, Math.min(200L, jitteredOut));
        cycleBackDurMs = Math.max(125L, Math.min(165L, Math.round(cycleOutDurMs * (0.78f + rng.nextFloat() * 0.10f))));

        float relSigned = MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - initialYaw);
        float yawErr = Math.abs(relSigned);
        // start immediately with zero turnaround delay when taking off mid-return so stale return motion never flips mid-air
        cycleTurnDelayMs = yawErr > 20.0f ? 0L : rng.nextLong(5L, 15L);
        cycleOutDurMs = Math.max(145L, Math.min(200L, jitteredOut));
        cycleBackDurMs = Math.max(125L, Math.min(165L, Math.round(cycleOutDurMs * (0.78f + rng.nextFloat() * 0.10f))));

        float yawMag = 174.5f + rng.nextFloat() * 4.0f;
        // only classify genuinely back-facing takeoffs (>115deg) as back-starts; intermediate angles continue on the current side
        backStartThisJump = yawErr > 115.0f;
        if (yawErr > 12.0f) {
            cycleOutYawOffset = relSigned >= 0.0f ? yawMag : -yawMag;
            // freeze any leftover ground return tail during takeoff so TellyRecorder never logs a pre-flick opposite tick
            arcTargetYaw = mc.thePlayer.rotationYaw;
            arcTargetPitch = mc.thePlayer.rotationPitch;
            arcStartYaw = mc.thePlayer.rotationYaw;
            arcStartPitch = mc.thePlayer.rotationPitch;
        } else {
            cycleOutYawOffset = rng.nextBoolean() ? yawMag : -yawMag;
        }
        float relaxSpread = 2.0f * (0.35f + aimRelax.get());
        cycleOutStartPitch = MathHelper.clamp_float(60.5f + (rng.nextFloat() - 0.5f) * 2.0f * relaxSpread, 57.5f, 64.0f);
        outStartedThisJump = false;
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

    private static final class BlockData {
        final BlockPos pos;
        final EnumFacing facing;

        BlockData(BlockPos pos, EnumFacing facing) {
            this.pos = pos;
            this.facing = facing;
        }
    }

    // returns the active profile label so TellyRecorder or external callers never hit an unimplemented stub
    public String getActiveProfileName() {
        return "BOT";
    }
}
