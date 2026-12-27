package wtf.demise.features.modules.impl.movement.autobridge;

import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.util.MathHelper;
import org.lwjglx.input.Keyboard;
import wtf.demise.events.impl.player.MoveInputEvent;
import wtf.demise.features.modules.impl.movement.tellybridge.TellyUtils;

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
        float pitchErr = Math.abs(79.6f - mc.thePlayer.rotationPitch);
        if (yawErr > 22.0f || pitchErr > 12.0f) {
            applyPhysicalWasd(0.0f, 0.0f, e);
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

        // keep player centered with a slight bias away from the 45-deg look offset so jump rays never miss sideways
        double targetOffset = -state.sideSign * 0.08;
        double errFromTarget = drift - targetOffset;
        double lateralBias = Math.abs(errFromTarget) > 0.10
                ? MathHelper.clamp_double(-errFromTarget * 1.5, -0.60, 0.60)
                : 0.0;
        double desiredWorldX = fwdX + rightX * lateralBias;
        double desiredWorldZ = fwdZ + rightZ * lateralBias;

        float camForward = (float) (desiredWorldX * camFwdX + desiredWorldZ * camFwdZ);
        float camStrafe = (float) (desiredWorldX * camLeftX + desiredWorldZ * camLeftZ);
        float[] ideal = TellyUtils.snapToDiscreteWasd(camForward, camStrafe);

        // ease 1 tick earlier (0.34 ahead) so momentum drops below 0.14 blk/tick inside the edge window
        double speedNow = Math.hypot(mc.thePlayer.motionX, mc.thePlayer.motionZ);
        boolean easeEdgeTick = state.isAirAhead(0.34) && speedNow > 0.155;
        boolean organicTap = (state.tickCounter % 5 == 0);
        if (ideal[0] != 0.0f && ideal[1] != 0.0f && (easeEdgeTick || organicTap)) {
            boolean useFwd = ((state.tickCounter / 2) & 1) == 0;
            applyPhysicalWasd(useFwd ? ideal[0] : 0.0f, useFwd ? 0.0f : ideal[1], e);
        } else {
            applyPhysicalWasd(ideal[0], ideal[1], e);
        }
    }

    // drives real minecraft wasd keybindings alongside moveinputevent so keyboard state is 100% consistent
    private void applyPhysicalWasd(float forward, float strafe, MoveInputEvent e) {
        e.setForward(forward);
        e.setStrafe(strafe);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindForward.getKeyCode(), forward > 0.0f);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindBack.getKeyCode(), forward < 0.0f);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindLeft.getKeyCode(), strafe > 0.0f);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindRight.getKeyCode(), strafe < 0.0f);
    }
}
