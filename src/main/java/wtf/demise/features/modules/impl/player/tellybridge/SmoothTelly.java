package wtf.demise.features.modules.impl.player.tellybridge;

import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.block.BlockAir;
import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.item.ItemBlock;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import org.lwjglx.input.Keyboard;
import wtf.demise.events.impl.player.MoveInputEvent;
import wtf.demise.features.modules.impl.player.tellybridge.TellyUtils.BlockData;

// humanized s-curve telly submodule: predictive 14-tick landing return, monotonic anchor sweep, and pd lateral damping
public class SmoothTelly implements TellySubmodule {
    private static final Minecraft mc = Minecraft.getMinecraft();

    private boolean wasOnGround = true;
    private float initialYaw = 0.0f;
    private double laneCenterX = 0.0;
    private double laneCenterZ = 0.0;
    private boolean latCorrecting = false;
    private boolean groundCorrecting = false;
    private int bridgeY = 0;
    private long jumpStartMs = 0L;
    private long landStartMs = 0L;
    private int lastPlaceTick = -1;

    private boolean returning = true;
    private boolean outStartedThisJump = false;
    private boolean backStartThisJump = false;
    private long arcStartMs = 0L;
    private long arcDurationMs = 190L;
    private float arcStartYaw = 0.0f;
    private float arcStartPitch = 22.0f;
    private float arcTargetYaw = 0.0f;
    private float arcTargetPitch = 22.0f;

    private long cycleTurnDelayMs = 10L;
    private long cycleOutDurMs = 175L;
    private long cycleBackDurMs = 140L;
    private long cycleLandPauseMs = 40L;
    private float cycleOutYawOffset = 175.0f;
    private float cycleHoldYawDrift = 5.2f;
    private float cycleOutStartPitch = 60.5f;
    private float cycleLandYawOffset = 0.0f;
    private float cycleLandPitch = 22.0f;
    private float followPitch = 60.5f;
    // records exact 360*k revolution of initial yaw at takeoff so return arcs unwind without 360 wrapping
    private float cycleForwardYaw = 0.0f;

    @Override
    public String getProfileName() {
        return "SMOOTH";
    }

    @Override
    public void activate(TellyConfig config) {
        long now = System.currentTimeMillis();
        wasOnGround = mc.thePlayer.onGround;
        jumpStartMs = now;
        landStartMs = now;
        lastPlaceTick = -1;
        // snap initial yaw to the nearest cardinal rail so off-angle starts never walk diagonally off the 1-block lane
        initialYaw = Math.round(mc.thePlayer.rotationYaw / 90.0f) * 90.0f;
        laneCenterX = Math.floor(mc.thePlayer.posX) + 0.5;
        laneCenterZ = Math.floor(mc.thePlayer.posZ) + 0.5;
        latCorrecting = false;
        groundCorrecting = false;
        bridgeY = (int) Math.floor(mc.thePlayer.posY - 1.0);
        rollLandingVariance(config);
        rollJumpVariance(config);
        returning = true;
        outStartedThisJump = false;
        arcStartMs = now;
        arcDurationMs = 140L;
        arcStartYaw = mc.thePlayer.rotationYaw;
        arcStartPitch = mc.thePlayer.rotationPitch;
        arcTargetYaw = arcStartYaw + MathHelper.wrapAngleTo180_float((initialYaw + cycleLandYawOffset) - arcStartYaw);
        arcTargetPitch = cycleLandPitch;
        followPitch = cycleOutStartPitch;
        cycleForwardYaw = arcTargetYaw - cycleLandYawOffset;
    }

    @Override
    public void deactivate() {
        TellyUtils.restorePhysicalKeys();
    }

    @Override
    public void onRender3D(float dtSec, TellyConfig config) {
        long now = System.currentTimeMillis();
        long airMs = mc.thePlayer.onGround ? 0L : (now - jumpStartMs);
        updateRotationPhase(now, airMs, config);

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
            // continue a subtle horizontal sweep during placement hold so yaw never freezes flat across placements
            long holdElapsed = Math.max(0L, elapsed - arcDurationMs);
            float holdT = MathHelper.clamp_float((float) holdElapsed / 300.0f, 0.0f, 1.0f);
            desiredYaw = arcTargetYaw + cycleHoldYawDrift * holdT;
            // track visible anchor side face window smoothly and fall back to base bridge floor if dropping below step-up top
            updateFollowPitch(now - jumpStartMs, dtSec);
            desiredPitch = followPitch;
        }

        TellyUtils.applyGcdMouseStep(desiredYaw - mc.thePlayer.rotationYaw, desiredPitch - mc.thePlayer.rotationPitch);
    }

    @Override
    public void onTick(TellyConfig config) {
        if (mc.thePlayer.onGround || returning || mc.thePlayer.ticksExisted == lastPlaceTick) {
            return;
        }
        long airMs = System.currentTimeMillis() - jumpStartMs;
        long minPlaceMs = backStartThisJump ? 40L : 100L;
        if (airMs < minPlaceMs || airMs >= 560L) {
            return;
        }
        ChainTarget target = resolveChainTarget();
        if (target.anchor != null) {
            tryPlace(target.anchor, target.floorOnly);
        }
    }

    @Override
    public void onUpdate(TellyConfig config) {
        boolean onGround = mc.thePlayer.onGround;
        long now = System.currentTimeMillis();
        if (wasOnGround && !onGround) {
            jumpStartMs = now;
            rollJumpVariance(config);
        } else if (!wasOnGround && onGround) {
            landStartMs = now;
            rollLandingVariance(config);
        }
        wasOnGround = onGround;

        if (onGround) {
            bridgeY = (int) Math.floor(mc.thePlayer.posY - 1.0);
            snapIsolatedLaneCenter();
        }

        float yawErr = Math.abs(MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - initialYaw));
        double rightOffset = computeRightOffset();
        boolean jumpNow = false;
        boolean pauseAtEdge = false;
        if (onGround) {
            double sinYaw = Math.sin(Math.toRadians(initialYaw));
            double cosYaw = Math.cos(Math.toRadians(initialYaw));
            double aheadX = mc.thePlayer.posX - sinYaw * config.edgeThreshold;
            double aheadZ = mc.thePlayer.posZ + cosYaw * config.edgeThreshold;
            double tightX = mc.thePlayer.posX - sinYaw * 0.06;
            double tightZ = mc.thePlayer.posZ + cosYaw * 0.06;
            boolean edgeAir = mc.theWorld.getBlockState(new BlockPos(aheadX, bridgeY, aheadZ)).getBlock() instanceof BlockAir;
            boolean tightEdgeAir = mc.theWorld.getBlockState(new BlockPos(tightX, bridgeY, tightZ)).getBlock() instanceof BlockAir;
            boolean pauseDone = (now - landStartMs) >= cycleLandPauseMs;

            // gently center player laterally before approaching the jump edge, then lock straight on takeoff
            if (!edgeAir && !tightEdgeAir && yawErr < 28.0f) {
                if (groundCorrecting) {
                    if (Math.abs(rightOffset) < 0.06) {
                        groundCorrecting = false;
                    }
                } else if (Math.abs(rightOffset) > 0.14) {
                    groundCorrecting = true;
                }
            } else {
                groundCorrecting = false;
            }

            if (tightEdgeAir) {
                if (yawErr < 22.0f) {
                    jumpNow = true;
                } else {
                    // hold edge momentarily if still turning forward so we never leap crooked off a corner
                    pauseAtEdge = true;
                }
            } else if (edgeAir) {
                boolean centeredOrClose = Math.abs(rightOffset) <= 0.28;
                if (pauseDone && yawErr < 18.0f && centeredOrClose) {
                    jumpNow = true;
                } else {
                    // sneak whenever waiting out pause, yaw alignment, or lateral centering so the player never steps off the lip
                    pauseAtEdge = true;
                }
            }
        } else {
            groundCorrecting = false;
        }

        // only sprint once aligned below 25 deg and not sneaking at the edge
        boolean moveForwardKey = yawErr < 75.0f;
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindSprint.getKeyCode(), yawErr < 25.0f && !pauseAtEdge && !groundCorrecting);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindSneak.getKeyCode(), pauseAtEdge || Keyboard.isKeyDown(mc.gameSettings.keyBindSneak.getKeyCode()));
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindForward.getKeyCode(), moveForwardKey);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindBack.getKeyCode(), !moveForwardKey);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindJump.getKeyCode(), jumpNow);

        long airMs = onGround ? 0L : (now - jumpStartMs);
        updateRotationPhase(now, airMs, config);
    }

    @Override
    public void onMoveInput(MoveInputEvent e) {
        float relYawDeg = MathHelper.wrapAngleTo180_float(initialYaw - mc.thePlayer.rotationYaw);

        // predictive pd lateral control damps air strafe drift while ground centering aligns before the edge
        float leftInit = 0.0f;
        if (!mc.thePlayer.onGround) {
            double initRad = Math.toRadians(initialYaw);
            double rightX = -Math.cos(initRad);
            double rightZ = -Math.sin(initRad);
            double rightOffset = computeRightOffset();
            double rightVel = mc.thePlayer.motionX * rightX + mc.thePlayer.motionZ * rightZ;
            double predRight = rightOffset + rightVel * 5.5;
            if (latCorrecting) {
                if (Math.abs(predRight) < 0.07) {
                    latCorrecting = false;
                }
            } else if (Math.abs(predRight) > 0.14) {
                latCorrecting = true;
            }
            if (latCorrecting) {
                leftInit = predRight > 0.0 ? 1.0f : -1.0f;
            }
        } else {
            latCorrecting = false;
            if (groundCorrecting && Math.abs(relYawDeg) < 28.0f) {
                leftInit = computeRightOffset() > 0.0 ? 0.55f : -0.55f;
            }
        }

        double relYawRad = Math.toRadians(relYawDeg);
        float cosRel = (float) Math.cos(relYawRad);
        float sinRel = (float) Math.sin(relYawRad);
        float projForward = cosRel + leftInit * sinRel;
        float projStrafe = -sinRel + leftInit * cosRel;
        float peak = Math.max(Math.abs(projForward), Math.abs(projStrafe));
        if (peak > 0.001f) {
            projForward /= peak;
            projStrafe /= peak;
        }
        // lock ground movement near lane alignment when already centered so w+a/w+d cannot launch sideways on takeoff
        if (mc.thePlayer.onGround && Math.abs(relYawDeg) < 38.0f && !groundCorrecting) {
            projForward = 1.0f;
            projStrafe = 0.0f;
        }

        float[] discrete = TellyUtils.snapToDiscreteWasd(projForward, projStrafe);
        e.setForward(discrete[0]);
        e.setStrafe(discrete[1]);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindLeft.getKeyCode(), discrete[1] > 0.0f);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindRight.getKeyCode(), discrete[1] < 0.0f);
    }

    // computes signed lateral offset in blocks to the right of the active bridge axis
    private double computeRightOffset() {
        double initRad = Math.toRadians(initialYaw);
        double rightX = -Math.cos(initRad);
        double rightZ = -Math.sin(initRad);
        return (mc.thePlayer.posX - laneCenterX) * rightX + (mc.thePlayer.posZ - laneCenterZ) * rightZ;
    }

    // locks lane center onto the isolated 1-wide bridge block under feet so landing offsets cannot persist
    private void snapIsolatedLaneCenter() {
        BlockPos under = new BlockPos(mc.thePlayer.posX, bridgeY, mc.thePlayer.posZ);
        if (mc.theWorld.getBlockState(under).getBlock() instanceof BlockAir) {
            return;
        }
        EnumFacing rightFace = EnumFacing.fromAngle(initialYaw).rotateY();
        boolean leftAir = mc.theWorld.getBlockState(under.offset(rightFace.getOpposite())).getBlock() instanceof BlockAir;
        boolean rightAir = mc.theWorld.getBlockState(under.offset(rightFace)).getBlock() instanceof BlockAir;
        if (leftAir && rightAir) {
            laneCenterX = under.getX() + 0.5;
            laneCenterZ = under.getZ() + 0.5;
        }
    }

    // resolves active chain target, keeping upper layer active while side face can catch before dropping to base floor
    private ChainTarget resolveChainTarget() {
        BlockData tgt1 = TellyUtils.findChainBlock(initialYaw, bridgeY, 1, 1, 4);
        BlockData tgt0 = TellyUtils.findChainBlock(initialYaw, bridgeY, 0, 0, 4);
        boolean floorOnly = false;
        if (mc.thePlayer.motionY < -0.05 && mc.thePlayer.posY < bridgeY + 1.85 && tgt0 != null) {
            if (tgt1 == null || mc.thePlayer.posY + 0.55 < tgt1.pos.getY()) {
                floorOnly = true;
            } else {
                double initRad = Math.toRadians(initialYaw);
                double fwdX = -Math.sin(initRad);
                double fwdZ = Math.cos(initRad);
                double leadDelta = (tgt0.pos.getX() - tgt1.pos.getX()) * fwdX + (tgt0.pos.getZ() - tgt1.pos.getZ()) * fwdZ;
                if (leadDelta >= -0.05) {
                    floorOnly = true;
                }
            }
        }
        BlockData chosen = (floorOnly || tgt1 == null) ? tgt0 : tgt1;
        return new ChainTarget(chosen, floorOnly);
    }

    // keeps follow pitch inside the predicted visible side-face window so high-speed descents never shoot underneath
    private void updateFollowPitch(long airMsNow, float dtSec) {
        ChainTarget target = resolveChainTarget();
        float frac = MathHelper.clamp_float((float) (airMsNow - 170L) / 250.0f, 0.0f, 1.0f);
        float sched = cycleOutStartPitch + 12.0f * frac;
        float anchorP = sched;
        double behindDist = 0.0;
        double predBehind = 0.0;
        boolean allowUp = false;
        float safeHi = 88.0f;

        if (target.anchor != null) {
            double initRad = Math.toRadians(initialYaw);
            double fwdX = -Math.sin(initRad);
            double fwdZ = Math.cos(initRad);
            EnumFacing face = target.anchor.facing;
            double edgeX = target.anchor.pos.getX() + 0.5 + face.getFrontOffsetX() * 0.5;
            double edgeZ = target.anchor.pos.getZ() + 0.5 + face.getFrontOffsetZ() * 0.5;
            behindDist = (mc.thePlayer.posX - edgeX) * fwdX + (mc.thePlayer.posZ - edgeZ) * fwdZ;
            double predX = mc.thePlayer.posX + mc.thePlayer.motionX * 1.15;
            double predZ = mc.thePlayer.posZ + mc.thePlayer.motionZ * 1.15;
            predBehind = (predX - edgeX) * fwdX + (predZ - edgeZ) * fwdZ;
            double eyeY = mc.thePlayer.posY + mc.thePlayer.getEyeHeight();
            double predEyeY = eyeY + mc.thePlayer.motionY;

            if (behindDist > 0.03) {
                double rawAim = Math.toDegrees(Math.atan2(eyeY - (target.anchor.pos.getY() + 0.62), behindDist));
                double pitTop = Math.toDegrees(Math.atan2(Math.max(0.0, eyeY - (target.anchor.pos.getY() + 0.94)), behindDist));
                double pitBot = Math.toDegrees(Math.atan2(Math.max(0.0, eyeY - (target.anchor.pos.getY() + 0.10)), behindDist));
                float safeLo = Math.min(87.5f, (float) pitTop + 1.2f);
                safeHi = Math.max(safeLo, Math.min(88.0f, (float) pitBot - 1.5f));
                anchorP = MathHelper.clamp_float((float) rawAim, safeLo, safeHi);
                if (followPitch > safeHi || mc.thePlayer.posY < target.anchor.pos.getY() + 1.65) {
                    allowUp = true;
                }
            } else if (predBehind > 0.03) {
                double rawAim = Math.toDegrees(Math.atan2(predEyeY - (target.anchor.pos.getY() + 0.62), predBehind));
                double pitTop = Math.toDegrees(Math.atan2(Math.max(0.0, predEyeY - (target.anchor.pos.getY() + 0.94)), predBehind));
                double pitBot = Math.toDegrees(Math.atan2(Math.max(0.0, predEyeY - (target.anchor.pos.getY() + 0.10)), predBehind));
                float safeLo = Math.min(87.5f, (float) pitTop + 1.2f);
                safeHi = Math.max(safeLo, Math.min(88.0f, (float) pitBot - 1.5f));
                anchorP = MathHelper.clamp_float((float) rawAim, safeLo, safeHi);
                if (followPitch > safeHi || mc.thePlayer.posY < target.anchor.pos.getY() + 1.65) {
                    allowUp = true;
                }
            } else if (target.anchor.pos.getY() > bridgeY && airMsNow >= 230L) {
                // pre-tilt before crossing step-up edge so 1 tick clears the upper top face cleanly
                anchorP = 79.5f;
            } else {
                anchorP = Math.max(sched, airMsNow >= 250L ? 74.0f : sched);
            }
        }

        float targetP = MathHelper.clamp_float(anchorP, 50.0f, 88.0f);
        if (targetP > followPitch) {
            float maxRate = (target.anchor != null && (predBehind > 0.03 || behindDist > 0.03)) ? 290.0f : 185.0f;
            followPitch = Math.min(targetP, followPitch + maxRate * dtSec);
        } else if (allowUp) {
            float upRate = (behindDist > 0.03 && followPitch > targetP + 3.0f) ? 420.0f : 260.0f;
            followPitch = Math.max(targetP, followPitch - upRate * dtSec);
        }
    }

    private record ChainTarget(BlockData anchor, boolean floorOnly) {
    }

    // integrates gravity and air drag forward up to 14 ticks to verify front, center, and back foot support
    private boolean hasSafeLandingBlock() {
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
                    boolean frontSolid = !(mc.theWorld.getBlockState(new BlockPos(nextX + fwdX * 0.28, ly, nextZ + fwdZ * 0.28)).getBlock() instanceof BlockAir);
                    boolean centerSolid = !(mc.theWorld.getBlockState(new BlockPos(nextX, ly, nextZ)).getBlock() instanceof BlockAir);
                    boolean backSolid = !(mc.theWorld.getBlockState(new BlockPos(nextX - fwdX * 0.10, ly, nextZ - fwdZ * 0.10)).getBlock() instanceof BlockAir);
                    if (frontSolid && centerSolid && backSolid) {
                        return true;
                    }
                }
            }
            sy = nextY;
            sx = nextX;
            sz = nextZ;
            svy = (svy - 0.08) * 0.98;
            svx = svx * 0.91 * 0.98 + fwdX * 0.025 * 0.98;
            svz = svz * 0.91 * 0.98 + fwdZ * 0.025 * 0.98;
            if (sy < bridgeY - 0.5) {
                return false;
            }
        }
        return false;
    }

    private void tryPlace(BlockData targetBlock, boolean floorOnly) {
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
        if (floorOnly && hitPos.getY() > bridgeY) {
            return;
        }

        double initRad = Math.toRadians(initialYaw);
        double rightX = -Math.cos(initRad);
        double rightZ = -Math.sin(initRad);
        double hitLatOffset = Math.abs(((hitPos.getX() + 0.5) - laneCenterX) * rightX + ((hitPos.getZ() + 0.5) - laneCenterZ) * rightZ);
        if (hitLatOffset > 0.55) {
            return;
        }

        boolean matchesTarget = hitPos.equals(targetBlock.pos) && mop.sideHit == targetBlock.facing;
        boolean safeUp = mop.sideHit != EnumFacing.UP || hitPos.getY() < bridgeY || (hitPos.getY() == bridgeY && mc.thePlayer.posY >= bridgeY + 1.05);
        boolean validHeight = hitPos.getY() <= bridgeY || (hitPos.getY() == bridgeY + 1 && mop.sideHit == targetBlock.facing);
        if (matchesTarget || (validHeight && mop.sideHit != EnumFacing.DOWN && safeUp && hitPos.distanceSq(targetBlock.pos) <= 4.0)) {
            KeyBinding.onTick(mc.gameSettings.keyBindUseItem.getKeyCode());
            lastPlaceTick = mc.thePlayer.ticksExisted;
        }
    }

    private void updateRotationPhase(long now, long airMs, TellyConfig config) {
        boolean safeLand = hasSafeLandingBlock();
        long returnMinMs = backStartThisJump ? 305L : 375L;
        long maxHoldMs = safeLand ? 475L : 550L;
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

            cycleForwardYaw = arcStartYaw + MathHelper.wrapAngleTo180_float(initialYaw - arcStartYaw);

            double initRad = Math.toRadians(initialYaw);
            double rightX = -Math.cos(initRad);
            double rightZ = -Math.sin(initRad);
            double rightOffset = (mc.thePlayer.posX - laneCenterX) * rightX + (mc.thePlayer.posZ - laneCenterZ) * rightZ;
            float centerBias = MathHelper.clamp_float((float) (rightOffset * 14.0), -5.0f, 5.0f);
            float aimYaw = initialYaw + cycleOutYawOffset + centerBias;

            float deltaOut = MathHelper.wrapAngleTo180_float(aimYaw - arcStartYaw);
            arcTargetYaw = arcStartYaw + deltaOut;
            // match hold drift direction to outward turn sign so camera sweeps monotonically without mid-air reversals
            float driftMag = Math.abs(cycleHoldYawDrift);
            cycleHoldYawDrift = deltaOut >= 0.0f ? driftMag : -driftMag;
            float effectiveSpeed = Math.max(1250.0f, Math.min(1650.0f, config.turnSpeed));
            long scaledOut = Math.round((1.5f * Math.abs(deltaOut) / effectiveSpeed) * 1000.0f);
            arcDurationMs = backStartThisJump
                    ? Math.max(95L, Math.min(145L, scaledOut))
                    : Math.max(115L, Math.min(cycleOutDurMs, Math.max(scaledOut, 115L)));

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
        arcTargetYaw = cycleForwardYaw + cycleLandYawOffset;
        arcTargetPitch = cycleLandPitch;
    }

    private void rollLandingVariance(TellyConfig config) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        int maxPause = Math.round(config.landPauseMs);
        if (maxPause <= 0) {
            cycleLandPauseMs = 0L;
        } else {
            // skew ground pause across a wider natural band so takeoff cadence avoids fixed intervals
            int cappedMax = Math.min(maxPause, 90);
            float u = (rng.nextFloat() + rng.nextFloat()) * 0.5f;
            cycleLandPauseMs = Math.round(u * cappedMax);
        }
        cycleLandYawOffset = (rng.nextFloat() - 0.5f) * 11.0f;
        cycleLandPitch = 18.0f + rng.nextFloat() * 10.0f;
    }

    private void rollJumpVariance(TellyConfig config) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        float effectiveSpeed = Math.max(1200.0f, Math.min(1580.0f, config.turnSpeed));
        long baseOutMs = Math.round((1.5f * 175.0f / effectiveSpeed) * 1000.0f);
        long jitteredOut = Math.round(baseOutMs * (0.90f + rng.nextFloat() * 0.18f));
        float relSigned = MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - initialYaw);
        float yawErr = Math.abs(relSigned);
        cycleTurnDelayMs = yawErr > 20.0f ? 0L : rng.nextLong(6L, 28L);
        cycleOutDurMs = Math.max(158L, Math.min(205L, jitteredOut));
        // lengthen return arc duration into a human-plausible velocity band while completing inside ground alignment
        float returnSpeed = Math.max(1150.0f, Math.min(1450.0f, effectiveSpeed * 0.90f));
        long baseBackMs = Math.round((1.5f * 175.0f / returnSpeed) * 1000.0f);
        cycleBackDurMs = Math.max(165L, Math.min(220L, Math.round(baseBackMs * (0.90f + rng.nextFloat() * 0.18f))));

        float yawMag = 173.5f + rng.nextFloat() * 3.0f;
        cycleHoldYawDrift = 4.4f + rng.nextFloat() * 2.0f;
        backStartThisJump = yawErr > 115.0f;
        // always freeze residual return arc targets on takeoff so delay frames cannot nudge opposite and trigger a 360 wrap
        arcTargetYaw = mc.thePlayer.rotationYaw;
        arcTargetPitch = mc.thePlayer.rotationPitch;
        arcStartYaw = mc.thePlayer.rotationYaw;
        arcStartPitch = mc.thePlayer.rotationPitch;
        if (yawErr > 12.0f) {
            cycleOutYawOffset = relSigned >= 0.0f ? yawMag : -yawMag;
        } else {
            cycleOutYawOffset = rng.nextBoolean() ? yawMag : -yawMag;
        }
        float relaxSpread = 2.0f * (0.35f + config.aimRelax);
        cycleOutStartPitch = MathHelper.clamp_float(62.0f + (rng.nextFloat() - 0.5f) * 2.0f * relaxSpread, 60.0f, 65.5f);
        outStartedThisJump = false;
    }
}
