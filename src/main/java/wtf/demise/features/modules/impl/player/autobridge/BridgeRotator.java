package wtf.demise.features.modules.impl.player.autobridge;

import net.minecraft.client.Minecraft;
import net.minecraft.util.MathHelper;
import wtf.demise.features.modules.impl.player.tellybridge.TellyUtils;

// aligns camera smoothly to the moonwalk angle without per-block edge pitch snaps
public final class BridgeRotator {
    private static final Minecraft mc = Minecraft.getMinecraft();

    public void applyRenderRotation(float dtSec, BridgeState state) {
        if (mc.thePlayer == null) {
            return;
        }

        // steady moonwalk pitch (~79.6) keeps the side-face window centered at [0.21, 0.35] past edge
        float desiredYaw = state.targetYaw;
        float desiredPitch = state.isDiagonal ? 79.6f : 79.6f;

        float yawErr = MathHelper.wrapAngleTo180_float(desiredYaw - mc.thePlayer.rotationYaw);
        float pitchErr = desiredPitch - mc.thePlayer.rotationPitch;

        if (Math.abs(yawErr) <= 1.2f && Math.abs(pitchErr) <= 0.45f) {
            return;
        }

        float maxYaw = 860.0f * dtSec;
        float maxPitch = 620.0f * dtSec;
        float stepYaw = MathHelper.clamp_float(yawErr * 0.28f, -maxYaw, maxYaw);
        float stepPitch = MathHelper.clamp_float(pitchErr * 0.28f, -maxPitch, maxPitch);
        TellyUtils.applyGcdMouseStep(stepYaw, stepPitch);
    }
}
