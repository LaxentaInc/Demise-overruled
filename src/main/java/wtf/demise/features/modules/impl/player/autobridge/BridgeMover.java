package wtf.demise.features.modules.impl.player.autobridge;

import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.util.MathHelper;
import org.lwjglx.input.Keyboard;
import wtf.demise.events.impl.player.MoveInputEvent;
import wtf.demise.features.modules.impl.player.autobridge.BridgeState.Phase;
import wtf.demise.features.modules.impl.player.tellybridge.TellyUtils;

import java.util.concurrent.ThreadLocalRandom;

// handles camera-projected a/d/s lane keeping, edge sneaks, and user-controlled jumping
public final class BridgeMover {
    private static final Minecraft mc = Minecraft.getMinecraft();

    public void updateTickMovement(BridgeState state) {
        if (mc.thePlayer == null || mc.theWorld == null) {
            return;
        }
        state.tickCounter++;

        double edgeDist = state.computeEdgeDistance();
        boolean airUnder = state.isSupportAirUnderFeet();

        if (mc.thePlayer.onGround && !airUnder) {
            state.bridgeY = MathHelper.floor_double(mc.thePlayer.posY) - 1;
        }

        // safety net: if player nears an unbridged edge on ground, trigger a legit sneak clutch
        if (mc.thePlayer.onGround && (airUnder || edgeDist < 0.22)) {
            state.edgeClutchActive = true;
            state.sneakTicksRemaining = Math.max(state.sneakTicksRemaining, 2);
        } else if (edgeDist >= 0.34 && !airUnder) {
            state.edgeClutchActive = false;
        }

        if (state.phase == Phase.NINJA && mc.thePlayer.onGround && edgeDist < 0.26) {
            state.sneakTicksRemaining = Math.max(state.sneakTicksRemaining, ThreadLocalRandom.current().nextInt(1, 3));
        }

        if (state.sneakTicksRemaining > 0) {
            state.sneakTicksRemaining--;
        }

        if (state.phase == Phase.MOONWALK) {
            state.moonwalkFlipTicks--;
            if (state.moonwalkFlipTicks <= 0) {
                state.moonwalkStrafeDir = -state.moonwalkStrafeDir;
                state.moonwalkFlipTicks = ThreadLocalRandom.current().nextInt(2, 5);
            }
        }

        KeyBinding.setKeyBindState(mc.gameSettings.keyBindSprint.getKeyCode(), false);
    }

    public void applyMoveInput(MoveInputEvent e, BridgeState state) {
        if (mc.thePlayer == null) {
            return;
        }

        double rad = Math.toRadians(state.laneYaw);
        double fwdX = -Math.sin(rad);
        double fwdZ = Math.cos(rad);
        // minecraft right-hand vector for yaw is (-cos, -sin)
        double rightX = -Math.cos(rad);
        double rightZ = -Math.sin(rad);

        double drift = state.computeLateralDrift();
        double lateralCmd = MathHelper.clamp_double(-drift * 1.8, -0.75, 0.75);

        if (state.phase == Phase.MOONWALK && !state.edgeClutchActive) {
            lateralCmd += state.moonwalkStrafeDir * 0.40;
        }

        double desiredWorldX = fwdX + rightX * lateralCmd;
        double desiredWorldZ = fwdZ + rightZ * lateralCmd;

        // minecraft strafe=+1 (left / a) moves along (+cos(yaw), +sin(yaw))
        double camRad = Math.toRadians(mc.thePlayer.rotationYaw);
        double camFwdX = -Math.sin(camRad);
        double camFwdZ = Math.cos(camRad);
        double camLeftX = Math.cos(camRad);
        double camLeftZ = Math.sin(camRad);

        float camForward = (float) (desiredWorldX * camFwdX + desiredWorldZ * camFwdZ);
        float camStrafe = (float) (desiredWorldX * camLeftX + desiredWorldZ * camLeftZ);

        float[] discrete = TellyUtils.snapToDiscreteWasd(camForward, camStrafe);
        e.setForward(discrete[0]);
        e.setStrafe(discrete[1]);

        boolean sneak = state.edgeClutchActive || state.sneakTicksRemaining > 0;
        e.setSneaking(sneak);

        // let the user jump themselves whenever they press their jump key
        boolean userJump = Keyboard.isKeyDown(mc.gameSettings.keyBindJump.getKeyCode());
        e.setJumping(userJump);
    }
}
