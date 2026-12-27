package wtf.demise.features.modules.impl.movement.autobridge;

import net.minecraft.client.Minecraft;
import net.minecraft.util.MathHelper;
import wtf.demise.features.modules.impl.movement.tellybridge.TellyUtils;

// smoothly turns to moonwalk angle at human speed (<= 460 deg/s) to avoid polar rotation flags
public final class BridgeRotator {
    private static final Minecraft mc = Minecraft.getMinecraft();

    public void applyRenderRotation(float dtSec, BridgeState state) {
        if (mc.thePlayer == null) {
            return;
        }

        float desiredYaw = state.targetYaw;
        // pitch slightly steeper while airborne so jump-climb rays stay inside the 1-block lane
        float desiredPitch = !mc.thePlayer.onGround ? 81.4f : state.targetPitch;

        // subtle slow hand drift so yaw/pitch never flatline at 0.000 for 50+ ticks
        double t = System.currentTimeMillis() * 0.0022;
        desiredYaw += (float) (Math.sin(t) * 1.1);
        desiredPitch += (float) (Math.cos(t * 1.3) * 0.45);

        float yawErr = MathHelper.wrapAngleTo180_float(desiredYaw - mc.thePlayer.rotationYaw);
        float pitchErr = desiredPitch - mc.thePlayer.rotationPitch;

        if (Math.abs(yawErr) <= 0.9f && Math.abs(pitchErr) <= 0.45f) {
            return;
        }

        // cap angular velocity to human flick bounds so initial turn never triggers 45-deg/tick flags
        float maxYaw = 460.0f * dtSec;
        float maxPitch = 340.0f * dtSec;
        float stepYaw = MathHelper.clamp_float(yawErr * 0.18f, -maxYaw, maxYaw);
        float stepPitch = MathHelper.clamp_float(pitchErr * 0.20f, -maxPitch, maxPitch);
        TellyUtils.applyGcdMouseStep(stepYaw, stepPitch);
    }
}
