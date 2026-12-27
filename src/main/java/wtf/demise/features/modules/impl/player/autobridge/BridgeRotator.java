package wtf.demise.features.modules.impl.player.autobridge;

import net.minecraft.client.Minecraft;
import net.minecraft.util.MathHelper;
import net.minecraft.util.Vec3;
import wtf.demise.features.modules.impl.player.autobridge.BridgeState.Phase;
import wtf.demise.features.modules.impl.player.tellybridge.TellyUtils;
import wtf.demise.features.modules.impl.player.tellybridge.TellyUtils.BlockData;

// handles smooth, non-glued gcd-quantized human camera rotation for straight, jump, and diagonal bridging
public final class BridgeRotator {
    private static final Minecraft mc = Minecraft.getMinecraft();

    public void applyRenderRotation(float dtSec, BridgeState state) {
        if (mc.thePlayer == null || mc.theWorld == null) {
            return;
        }

        float targetYaw = computeTargetYaw(state);
        float targetPitch = computeTargetPitch(state);

        BlockData target = state.findTargetBlock();
        if (target != null) {
            double hitX = target.pos.getX() + 0.5 + target.facing.getFrontOffsetX() * 0.49;
            double hitY = target.pos.getY() + 0.50;
            double hitZ = target.pos.getZ() + 0.5 + target.facing.getFrontOffsetZ() * 0.49;
            Vec3 eye = mc.thePlayer.getPositionEyes(1.0f);
            double dx = hitX - eye.xCoord;
            double dy = hitY - eye.yCoord;
            double dz = hitZ - eye.zCoord;
            double horiz = Math.hypot(dx, dz);
            if (horiz > 0.05) {
                float faceYaw = (float) Math.toDegrees(Math.atan2(dz, dx)) - 90.0f;
                float facePitch = (float) -Math.toDegrees(Math.atan2(dy, horiz));
                float yawDiffToFace = MathHelper.wrapAngleTo180_float(faceYaw - targetYaw);
                targetYaw = targetYaw + MathHelper.clamp_float(yawDiffToFace, -24.0f, 24.0f);
                targetPitch = MathHelper.clamp_float(facePitch + state.pitchBiasDeg, 71.0f, 83.5f);
            }
        }

        // organic multi-frequency hand wander prevents glued pixel locks and statistical flatness
        double time = System.currentTimeMillis() * 0.0065;
        targetYaw += (float) (Math.sin(time) * 1.15 + Math.sin(time * 2.3) * 0.45);
        targetPitch += (float) (Math.cos(time * 1.4) * 0.75 + Math.sin(time * 0.7) * 0.35);
        targetPitch = MathHelper.clamp_float(targetPitch, 70.5f, 84.5f);

        float yawErr = MathHelper.wrapAngleTo180_float(targetYaw - mc.thePlayer.rotationYaw);
        float pitchErr = targetPitch - mc.thePlayer.rotationPitch;

        float maxYawDegPerSec = state.edgeClutchActive ? 980.0f : 720.0f;
        float maxPitchDegPerSec = state.edgeClutchActive ? 740.0f : 520.0f;

        // soft proportional interpolation so camera glides naturally without snapping
        float yawStep = MathHelper.clamp_float(yawErr * 0.19f, -maxYawDegPerSec * dtSec, maxYawDegPerSec * dtSec);
        float pitchStep = MathHelper.clamp_float(pitchErr * 0.18f, -maxPitchDegPerSec * dtSec, maxPitchDegPerSec * dtSec);

        if (Math.abs(yawErr) > 0.12f || Math.abs(pitchErr) > 0.12f) {
            TellyUtils.applyGcdMouseStep(yawStep, pitchStep);
        }
    }

    private float computeTargetYaw(BridgeState state) {
        float backYaw = MathHelper.wrapAngleTo180_float(state.laneYaw + 180.0f);
        if (state.phase == Phase.MOONWALK) {
            return MathHelper.wrapAngleTo180_float(backYaw + state.yawBiasDeg * 0.35f);
        }
        if (state.phase == Phase.NINJA && !state.isDiagonal) {
            float sideSign = state.yawBiasDeg >= 0.0f ? 1.0f : -1.0f;
            return MathHelper.wrapAngleTo180_float(backYaw + sideSign * 38.0f + state.yawBiasDeg * 0.4f);
        }
        return MathHelper.wrapAngleTo180_float(backYaw + state.yawBiasDeg * 0.5f);
    }

    private float computeTargetPitch(BridgeState state) {
        if (!mc.thePlayer.onGround) {
            return 74.5f + state.pitchBiasDeg;
        }
        return (state.phase == Phase.MOONWALK ? 79.2f : 77.6f) + state.pitchBiasDeg;
    }
}
