package wtf.demise.features.modules.impl.player.autobridge;

import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.util.MathHelper;
import org.lwjglx.input.Keyboard;
import wtf.demise.events.impl.player.MoveInputEvent;
import wtf.demise.features.modules.impl.player.tellybridge.TellyUtils;

import java.util.concurrent.ThreadLocalRandom;

// no-sneak moonwalk movement matching human s and a/d pacing with lane centering and user jumping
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

        state.moonwalkFlipTicks--;
        if (state.moonwalkFlipTicks <= 0) {
            state.moonwalkStrafeDir = -state.moonwalkStrafeDir;
            state.moonwalkFlipTicks = ThreadLocalRandom.current().nextInt(2, 5);
        }

        KeyBinding.setKeyBindState(mc.gameSettings.keyBindSprint.getKeyCode(), false);
    }

    public void applyMoveInput(MoveInputEvent e, BridgeState state) {
        if (mc.thePlayer == null) {
            return;
        }

        e.setSneaking(Keyboard.isKeyDown(mc.gameSettings.keyBindSneak.getKeyCode()));
        e.setJumping(Keyboard.isKeyDown(mc.gameSettings.keyBindJump.getKeyCode()));

        // wait on initial block until camera is mostly aligned so we do not walk off before turning
        float yawErr = Math.abs(MathHelper.wrapAngleTo180_float(state.targetYaw - mc.thePlayer.rotationYaw));
        float pitchErr = Math.abs(state.targetPitch - mc.thePlayer.rotationPitch);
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
        double lateralCmd = MathHelper.clamp_double(-drift * 1.9, -0.75, 0.75);

        // pace backward speed like a human moonwalker so we never skip over the 0.12-block raycast window
        double speedNow = Math.hypot(mc.thePlayer.motionX, mc.thePlayer.motionZ);
        double forwardScale = (state.isAirAhead(0.18) && speedNow > 0.13) ? 0.35 : 0.90;
        lateralCmd += state.moonwalkStrafeDir * 0.42;

        double desiredWorldX = fwdX * forwardScale + rightX * lateralCmd;
        double desiredWorldZ = fwdZ * forwardScale + rightZ * lateralCmd;

        double camRad = Math.toRadians(mc.thePlayer.rotationYaw);
        double camFwdX = -Math.sin(camRad);
        double camFwdZ = Math.cos(camRad);
        double camLeftX = Math.cos(camRad);
        double camLeftZ = Math.sin(camRad);

        float camForward = (float) (desiredWorldX * camFwdX + desiredWorldZ * camFwdZ);
        float camStrafe = (float) (desiredWorldX * camLeftX + desiredWorldZ * camLeftZ);

        float[] discrete = TellyUtils.snapToDiscreteWasd(camForward, camStrafe);

        // occasional 1-tick s release during alternating strafe just like real moonwalk rhythms
        if (discrete[0] < 0.0f && discrete[1] != 0.0f && (state.tickCounter % 4 == 0) && speedNow > 0.14) {
            discrete[0] = 0.0f;
        }

        e.setForward(discrete[0]);
        e.setStrafe(discrete[1]);
    }
}
