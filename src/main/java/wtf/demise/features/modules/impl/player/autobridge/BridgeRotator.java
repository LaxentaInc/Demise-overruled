package wtf.demise.features.modules.impl.player.autobridge;

import net.minecraft.client.Minecraft;
import net.minecraft.util.MathHelper;
import net.minecraft.util.Vec3;
import wtf.demise.features.modules.impl.player.autobridge.BridgeState.Phase;
import wtf.demise.features.modules.impl.player.tellybridge.TellyUtils;
import wtf.demise.features.modules.impl.player.tellybridge.TellyUtils.BlockData;

// handles smooth, gcd-quantized human camera rotation for all autobridge phases
public final class BridgeRotator {
    private static final Minecraft mc = Minecraft.getMinecraft();

    public void applyRenderRotation(float dtSec, BridgeState state) {
        if (mc.thePlayer == null || mc.theWorld == null) {
            return;
        }
        // during opening jump sprint, wait 3 ticks before smoothly turning back to place
        if (state.phase == Phase.OPENING_JUMP && state.openingTicks < 3) {
            return;
        }

        float targetYaw = computeTargetYaw(state);
        float targetPitch = computeTargetPitch(state);

        BlockData target = state.findTargetBlock();
        if (target != null) {
            double hitX = target.pos.getX() + 0.5 + target.facing.getFrontOffsetX() * 0.48;
            double hitY = target.pos.getY() + 0.42;
            double hitZ = target.pos.getZ() + 0.5 + target.facing.getFrontOffsetZ() * 0.48;
            Vec3 eye = mc.thePlayer.getPositionEyes(1.0f);
            double dx = hitX - eye.xCoord;
            double dy = hitY - eye.yCoord;
            double dz = hitZ - eye.zCoord;
            double horiz = Math.hypot(dx, dz);
            if (horiz > 0.05) {
                float faceYaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
                float facePitch = (float) -Math.toDegrees(Math.atan2(dy, horiz));
                // blend subtle block-face tracking with natural bridging angle
                float yawDiffToFace = MathHelper.wrapAngleTo180_float(faceYaw - targetYaw);
                targetYaw = targetYaw + MathHelper.clamp_float(yawDiffToFace, -22.0f, 22.0f);
                targetPitch = MathHelper.clamp_float(facePitch, 68.0f, 83.5f);
            }
        }

        // subtle organic hand micro-wander so rotation deltas never flatline
        double time = System.currentTimeMillis() * 0.008;
        targetYaw += (float) (Math.sin(time) * 0.85);
        targetPitch += (float) (Math.cos(time * 1.3) * 0.55);
        targetPitch = MathHelper.clamp_float(targetPitch, 65.0f, 85.0f);

        float yawErr = MathHelper.wrapAngleTo180_float(targetYaw - mc.thePlayer.rotationYaw);
        float pitchErr = targetPitch - mc.thePlayer.rotationPitch;

        float maxYawDegPerSec = state.edgeClutchActive ? 1050.0f : 760.0f;
        float maxPitchDegPerSec = state.edgeClutchActive ? 780.0f : 540.0f;

        // smooth ease-out gain prevents robotic linear snaps
        float yawStep = MathHelper.clamp_float(yawErr * 0.24f, -maxYawDegPerSec * dtSec, maxYawDegPerSec * dtSec);
        float pitchStep = MathHelper.clamp_float(pitchErr * 0.22f, -maxPitchDegPerSec * dtSec, maxPitchDegPerSec * dtSec);

        if (Math.abs(yawErr) > 0.08f || Math.abs(pitchErr) > 0.08f) {
            TellyUtils.applyGcdMouseStep(yawStep, pitchStep);
        }
    }

    private float computeTargetYaw(BridgeState state) {
        float backYaw = MathHelper.wrapAngleTo180_float(state.laneYaw + 180.0f);
        if (state.phase == Phase.MOONWALK) {
            return MathHelper.wrapAngleTo180_float(backYaw + state.yawBiasDeg * 0.35f);
        }
        if (state.phase == Phase.NINJA && !state.isDiagonal) {
            // classic 45-degree ninja offset feels natural and builds fast with s+a / s+d
            float sideSign = state.yawBiasDeg >= 0.0f ? 1.0f : -1.0f;
            return MathHelper.wrapAngleTo180_float(backYaw + sideSign * 38.0f + state.yawBiasDeg * 0.4f);
        }
        return MathHelper.wrapAngleTo180_float(backYaw + state.yawBiasDeg * 0.5f);
    }

    private float computeTargetPitch(BridgeState state) {
        if (state.phase == Phase.JUMP_CLIMB || state.phase == Phase.OPENING_JUMP) {
            return 74.5f;
        }
        if (state.phase == Phase.MOONWALK) {
            return 79.2f;
        }
        return 77.8f;
    }
}
