package wtf.demise.features.modules.impl.player.autobridge;

import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.util.MathHelper;
import org.lwjglx.input.Keyboard;
import wtf.demise.events.impl.player.MoveInputEvent;
import wtf.demise.features.modules.impl.player.tellybridge.TellyUtils;

// no-sneak moonwalk movement with natural wasd variation so polar never sees a 50-tick straight line
public final class BridgeMover {
    private static final Minecraft mc = Minecraft.getMinecraft();

    public void updateTickMovement(BridgeState state) {
        if (mc.thePlayer == null || mc.theWorld == null) {
            return;
        }
        state.tickCounter++;

        if (mc.thePlayer.onGround && state.isStandingOnSolid()) {
            state.bridgeY = MathHelper.floor_double(mc.thePlayer.posY) - 1;
        }

        KeyBinding.setKeyBindState(mc.gameSettings.keyBindSprint.getKeyCode(), false);
    }

    public void applyMoveInput(MoveInputEvent e, BridgeState state) {
        if (mc.thePlayer == null) {
            return;
        }

        e.setSneaking(Keyboard.isKeyDown(mc.gameSettings.keyBindSneak.getKeyCode()));
        e.setJumping(Keyboard.isKeyDown(mc.gameSettings.keyBindJump.getKeyCode()));

        float yawErr = Math.abs(MathHelper.wrapAngleTo180_float(state.targetYaw - mc.thePlayer.rotationYaw));
        float pitchErr = Math.abs(79.1f - mc.thePlayer.rotationPitch);
        if (yawErr > 22.0f || pitchErr > 12.0f) {
            e.setForward(0.0f);
            e.setStrafe(0.0f);
            return;
        }

        double rad = Math.toRadians(state.laneYaw);
        double fwdX = -Math.sin(rad);
        double fwdZ = Math.cos(rad);
        double rightX = -Math.cos(rad);
        double rightZ = -Math.sin(rad);

        double drift = state.computeLateralDrift();
        double camRad = Math.toRadians(mc.thePlayer.rotationYaw);
        double camFwdX = -Math.sin(camRad);
        double camFwdZ = Math.cos(camRad);
        double camLeftX = Math.cos(camRad);
        double camLeftZ = Math.sin(camRad);

        // allow natural human wander inside +-0.26 before pulling back toward center
        double lateralBias = Math.abs(drift) > 0.24
                ? MathHelper.clamp_double(-drift * 1.3, -0.55, 0.55)
                : 0.0;
        double desiredWorldX = fwdX + rightX * lateralBias;
        double desiredWorldZ = fwdZ + rightZ * lateralBias;

        float camForward = (float) (desiredWorldX * camFwdX + desiredWorldZ * camFwdZ);
        float camStrafe = (float) (desiredWorldX * camLeftX + desiredWorldZ * camLeftZ);
        float[] ideal = TellyUtils.snapToDiscreteWasd(camForward, camStrafe);

        // break up long s+a/s+d holds with organic single-axis ticks and edge-safety ticks
        double speedNow = Math.hypot(mc.thePlayer.motionX, mc.thePlayer.motionZ);
        boolean easeEdgeTick = state.isAirAhead(0.22) && speedNow > 0.175;
        boolean organicTap = (state.tickCounter % 4 == 0);
        if (ideal[0] != 0.0f && ideal[1] != 0.0f && (easeEdgeTick || organicTap)) {
            boolean useFwd = ((state.tickCounter / 2) & 1) == 0;
            e.setForward(useFwd ? ideal[0] : 0.0f);
            e.setStrafe(useFwd ? 0.0f : ideal[1]);
        } else {
            e.setForward(ideal[0]);
            e.setStrafe(ideal[1]);
        }
    }
}
