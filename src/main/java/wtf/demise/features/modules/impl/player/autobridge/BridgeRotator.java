package wtf.demise.features.modules.impl.player.autobridge;

import net.minecraft.client.Minecraft;
import net.minecraft.util.MathHelper;
import wtf.demise.features.modules.impl.player.tellybridge.TellyUtils;

// smoothly aligns camera once to the moonwalk angle and holds steady without jittering
public final class BridgeRotator {
    private static final Minecraft mc = Minecraft.getMinecraft();

    public void applyRenderRotation(float dtSec, BridgeState state) {
        if (mc.thePlayer == null) {
            return;
        }

        float yawErr = MathHelper.wrapAngleTo180_float(state.targetYaw - mc.thePlayer.rotationYaw);
        float pitchErr = state.targetPitch - mc.thePlayer.rotationPitch;

        // hold camera completely still once inside natural deadzone so dyaw/dpitch match human holds
        if (Math.abs(yawErr) <= 1.6f && Math.abs(pitchErr) <= 0.9f) {
            return;
        }

        float maxYaw = 920.0f * dtSec;
        float maxPitch = 640.0f * dtSec;
        float stepYaw = MathHelper.clamp_float(yawErr * 0.28f, -maxYaw, maxYaw);
        float stepPitch = MathHelper.clamp_float(pitchErr * 0.26f, -maxPitch, maxPitch);
        TellyUtils.applyGcdMouseStep(stepYaw, stepPitch);
    }
}
