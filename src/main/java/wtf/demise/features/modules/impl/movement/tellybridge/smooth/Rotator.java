package wtf.demise.features.modules.impl.movement.tellybridge.smooth;

import net.minecraft.client.Minecraft;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MathHelper;
import wtf.demise.features.modules.impl.movement.tellybridge.TellySubmodule.TellyConfig;
import wtf.demise.features.modules.impl.movement.tellybridge.TellyUtils;
import wtf.demise.features.modules.impl.movement.tellybridge.TellyUtils.BlockData;

// drives outward/return trapezoid arcs and pitch tracking across chain blocks
public final class Rotator {
    private static final Minecraft mc = Minecraft.getMinecraft();

    public boolean returning = true;
    private boolean outStartedThisJump = false;
    private long arcStartMs = 0L;
    private long arcDurationMs = 190L;
    private float arcStartYaw = 0.0f;
    private float arcStartPitch = 22.0f;
    private float arcTargetYaw = 0.0f;
    private float arcTargetPitch = 22.0f;
    private float followPitch = 62.0f;
    private float holdYawDrift = 6.0f;

    public void resetOnActivate(State state, JumpPlanner planner) {
        long now = System.currentTimeMillis();
        returning = true;
        outStartedThisJump = false;
        arcStartMs = now;
        arcDurationMs = 140L;
        arcStartYaw = mc.thePlayer.rotationYaw;
        arcStartPitch = mc.thePlayer.rotationPitch;
        arcTargetYaw = state.canonicalForwardYaw + planner.cycleLandYawOffset;
        arcTargetPitch = planner.cycleLandPitch;
        followPitch = planner.cycleOutStartPitch;
        holdYawDrift = planner.cycleHoldYawDrift;
    }

    public void freezeOnTakeoff() {
        arcTargetYaw = mc.thePlayer.rotationYaw;
        arcTargetPitch = mc.thePlayer.rotationPitch;
        arcStartYaw = mc.thePlayer.rotationYaw;
        arcStartPitch = mc.thePlayer.rotationPitch;
        outStartedThisJump = false;
    }

    public void applyRenderRotation(long now, long airMs, float dtSec, State state, JumpPlanner planner, TellyConfig config) {
        updatePhase(now, airMs, state, planner, config);

        long elapsed = Math.max(0L, now - arcStartMs);
        float rawT = MathHelper.clamp_float((float) elapsed / (float) Math.max(95L, arcDurationMs), 0.0f, 1.0f);
        float easedT = trapezoidEase(rawT);

        float desiredYaw = arcStartYaw + (arcTargetYaw - arcStartYaw) * easedT;
        float desiredPitch;
        if (returning) {
            desiredPitch = arcStartPitch + (arcTargetPitch - arcStartPitch) * easedT;
        } else if (rawT < 1.0f) {
            desiredPitch = arcStartPitch + (arcTargetPitch - arcStartPitch) * easedT;
            followPitch = desiredPitch;
        } else {
            // keep a gentle monotonic sweep during placement hold so yaw never freezes flat across placements
            long holdElapsed = Math.max(0L, elapsed - arcDurationMs);
            float holdT = MathHelper.clamp_float((float) holdElapsed / 300.0f, 0.0f, 1.0f);
            desiredYaw = arcTargetYaw + holdYawDrift * holdT;
            updateFollowPitch(now - state.jumpStartMs, dtSec, state, planner);
            desiredPitch = followPitch;
        }

        TellyUtils.applyGcdMouseStep(desiredYaw - mc.thePlayer.rotationYaw, desiredPitch - mc.thePlayer.rotationPitch);
    }

    public void updatePhase(long now, long airMs, State state, JumpPlanner planner, TellyConfig config) {
        int safeLandTicks = planner.predictSafeLandingTicks(state);
        long returnMinMs = planner.backStartThisJump ? 290L : 340L;
        long maxHoldMs = safeLandTicks > 0 ? 520L : 610L;
        boolean earlySafeReturn = safeLandTicks > 0 && ((safeLandTicks <= 4 && state.placedThisAir >= 1) || (safeLandTicks <= 5 && state.placedThisAir >= 2));
        boolean shouldReturn = mc.thePlayer.onGround || airMs >= maxHoldMs || (airMs >= returnMinMs && earlySafeReturn);
        if (shouldReturn) {
            if (outStartedThisJump) {
                startReturnArc(now, state, planner);
            }
            return;
        }
        if (airMs < planner.cycleTurnDelayMs) {
            return;
        }

        if (!outStartedThisJump) {
            returning = false;
            outStartedThisJump = true;
            arcStartMs = now;
            arcStartYaw = mc.thePlayer.rotationYaw;
            arcStartPitch = mc.thePlayer.rotationPitch;

            double rightOffset = state.computeRightOffset();
            float centerBias = MathHelper.clamp_float((float) (rightOffset * 12.0), -4.5f, 4.5f);

            // choose turn sign from current excursion when already rotated so we never wrap across front
            float relFromCanonical = arcStartYaw - state.canonicalForwardYaw;
            float outSign = Math.abs(relFromCanonical) > 12.0f
                    ? (relFromCanonical >= 0.0f ? 1.0f : -1.0f)
                    : (planner.cycleOutYawOffset >= 0.0f ? 1.0f : -1.0f);
            float aimYaw = state.canonicalForwardYaw + outSign * Math.abs(planner.cycleOutYawOffset) + centerBias;

            arcTargetYaw = aimYaw;
            float deltaOut = aimYaw - arcStartYaw;
            float driftMag = Math.abs(planner.cycleHoldYawDrift);
            holdYawDrift = deltaOut >= 0.0f ? driftMag : -driftMag;

            float effectiveSpeed = Math.max(1020.0f, Math.min(1340.0f, config.turnSpeed));
            long scaledOut = Math.round((1.334f * Math.abs(deltaOut) / effectiveSpeed) * 1000.0f);
            arcDurationMs = planner.backStartThisJump
                    ? Math.max(110L, Math.min(170L, scaledOut))
                    : Math.max(135L, Math.min(planner.cycleOutDurMs, Math.max(scaledOut, 135L)));

            arcTargetPitch = planner.backStartThisJump
                    ? MathHelper.clamp_float(Math.max(arcStartPitch, 70.0f), 66.0f, 76.0f)
                    : planner.cycleOutStartPitch;
            followPitch = arcTargetPitch;
        }
    }

    private void startReturnArc(long now, State state, JumpPlanner planner) {
        if (returning) {
            return;
        }
        returning = true;
        arcStartMs = now;
        arcDurationMs = planner.cycleBackDurMs;
        arcStartYaw = mc.thePlayer.rotationYaw;
        arcStartPitch = mc.thePlayer.rotationPitch;
        arcTargetYaw = state.canonicalForwardYaw + planner.cycleLandYawOffset;
        arcTargetPitch = planner.cycleLandPitch;
    }

    private void updateFollowPitch(long airMsNow, float dtSec, State state, JumpPlanner planner) {
        BlockData anchor = resolveChainAnchor(state);
        float frac = MathHelper.clamp_float((float) (airMsNow - 170L) / 240.0f, 0.0f, 1.0f);
        float sched = planner.cycleOutStartPitch + (planner.style == JumpPlanner.Style.CLIMB ? 14.0f : 11.5f) * frac;
        float anchorP = sched;
        double behindDist = 0.0;
        double predBehind = 0.0;
        boolean allowUp = false;

        if (anchor != null) {
            double initRad = Math.toRadians(state.initialYaw);
            double fwdX = -Math.sin(initRad);
            double fwdZ = Math.cos(initRad);
            double backOffDeg = Math.abs(MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - (state.initialYaw + 180.0f)));
            double cosBack = Math.max(0.35, Math.cos(Math.toRadians(backOffDeg)));
            EnumFacing face = anchor.facing;
            double edgeX = anchor.pos.getX() + 0.5 + face.getFrontOffsetX() * 0.5;
            double edgeZ = anchor.pos.getZ() + 0.5 + face.getFrontOffsetZ() * 0.5;
            behindDist = (mc.thePlayer.posX - edgeX) * fwdX + (mc.thePlayer.posZ - edgeZ) * fwdZ;
            double predX = mc.thePlayer.posX + mc.thePlayer.motionX * 1.35;
            double predZ = mc.thePlayer.posZ + mc.thePlayer.motionZ * 1.35;
            predBehind = (predX - edgeX) * fwdX + (predZ - edgeZ) * fwdZ;
            double eyeY = mc.thePlayer.posY + mc.thePlayer.getEyeHeight();
            double predEyeY = eyeY + mc.thePlayer.motionY;

            // project horizontal distance along camera azimuth and keep aim inside [0.12..0.90] y of the side face
            if (behindDist > 0.025) {
                double effDist = behindDist / cosBack;
                double rawAim = Math.toDegrees(Math.atan2(eyeY - (anchor.pos.getY() + 0.56), effDist));
                double pitTop = Math.toDegrees(Math.atan2(Math.max(0.0, eyeY - (anchor.pos.getY() + 0.90)), effDist));
                double pitBot = Math.toDegrees(Math.atan2(Math.max(0.0, eyeY - (anchor.pos.getY() + 0.12)), effDist));
                float safeLo = Math.min(89.0f, (float) pitTop);
                float safeHi = Math.max(safeLo, Math.min(89.2f, (float) pitBot));
                anchorP = MathHelper.clamp_float((float) rawAim, safeLo, safeHi);
                if (followPitch > safeHi || mc.thePlayer.posY < anchor.pos.getY() + 1.65) {
                    allowUp = true;
                }
            } else if (predBehind > 0.025) {
                double effPredDist = predBehind / cosBack;
                double rawAim = Math.toDegrees(Math.atan2(predEyeY - (anchor.pos.getY() + 0.56), effPredDist));
                double pitTop = Math.toDegrees(Math.atan2(Math.max(0.0, predEyeY - (anchor.pos.getY() + 0.90)), effPredDist));
                double pitBot = Math.toDegrees(Math.atan2(Math.max(0.0, predEyeY - (anchor.pos.getY() + 0.12)), effPredDist));
                float safeLo = Math.min(89.0f, (float) pitTop);
                float safeHi = Math.max(safeLo, Math.min(89.2f, (float) pitBot));
                anchorP = MathHelper.clamp_float((float) rawAim, safeLo, safeHi);
                if (followPitch > safeHi || mc.thePlayer.posY < anchor.pos.getY() + 1.65) {
                    allowUp = true;
                }
            } else if (anchor.pos.getY() > state.bridgeY && airMsNow >= 210L) {
                anchorP = 79.0f;
            } else {
                anchorP = Math.max(sched, airMsNow >= 240L ? 73.5f : sched);
                if (airMsNow >= 240L && followPitch > anchorP + 1.5f) {
                    allowUp = true;
                }
            }
        }

        float targetP = MathHelper.clamp_float(anchorP, 54.0f, 89.2f);
        if (targetP > followPitch) {
            float maxRate = (anchor != null && (predBehind > 0.025 || behindDist > 0.025)) ? 340.0f : 200.0f;
            followPitch = Math.min(targetP, followPitch + maxRate * dtSec);
        } else if (allowUp) {
            float upRate = (behindDist > 0.025 && followPitch > targetP + 3.0f) ? 440.0f : 240.0f;
            followPitch = Math.max(targetP, followPitch - upRate * dtSec);
        }
    }

    private BlockData resolveChainAnchor(State state) {
        BlockData tgt1 = TellyUtils.findChainBlock(state.initialYaw, state.bridgeY, 1, 1, 5, state.laneCenterX, state.laneCenterZ);
        BlockData tgt0 = TellyUtils.findChainBlock(state.initialYaw, state.bridgeY, 0, 0, 5, state.laneCenterX, state.laneCenterZ);
        boolean floorOnly = false;
        if (mc.thePlayer.motionY < -0.05 && mc.thePlayer.posY < state.bridgeY + 1.85 && tgt0 != null) {
            if (tgt1 == null || mc.thePlayer.posY + 0.55 < tgt1.pos.getY()) {
                floorOnly = true;
            } else {
                double initRad = Math.toRadians(state.initialYaw);
                double fwdX = -Math.sin(initRad);
                double fwdZ = Math.cos(initRad);
                double leadDelta = (tgt0.pos.getX() - tgt1.pos.getX()) * fwdX + (tgt0.pos.getZ() - tgt1.pos.getZ()) * fwdZ;
                if (leadDelta >= -0.05) {
                    floorOnly = true;
                }
            }
        }
        return (floorOnly || tgt1 == null) ? tgt0 : tgt1;
    }

    private static float trapezoidEase(float t) {
        if (t <= 0.0f) {
            return 0.0f;
        }
        if (t >= 1.0f) {
            return 1.0f;
        }
        if (t < 0.25f) {
            return (8.0f / 3.0f) * t * t;
        }
        if (t <= 0.75f) {
            return (1.0f / 6.0f) + (4.0f / 3.0f) * (t - 0.25f);
        }
        float u = 1.0f - t;
        return 1.0f - (8.0f / 3.0f) * u * u;
    }
}
