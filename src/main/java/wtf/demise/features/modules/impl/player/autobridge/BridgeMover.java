package wtf.demise.features.modules.impl.player.autobridge;

import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.util.MathHelper;
import wtf.demise.events.impl.player.MoveInputEvent;
import wtf.demise.features.modules.impl.player.autobridge.BridgeState.Phase;
import wtf.demise.features.modules.impl.player.tellybridge.TellyUtils;

import java.util.concurrent.ThreadLocalRandom;

// handles legal wasd lane-keeping, ninja edge-sneaks, moonwalk strafes, and zero-fall edge clutches
public final class BridgeMover {
    private static final Minecraft mc = Minecraft.getMinecraft();

    public void updateTickMovement(BridgeState state) {
        if (mc.thePlayer == null || mc.theWorld == null) {
            return;
        }
        state.tickCounter++;

        double edgeDist = state.computeEdgeDistance();
        boolean airUnder = state.isSupportAirUnderFeet();

        if (state.phase == Phase.OPENING_JUMP) {
            state.openingTicks++;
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

        // keep sprint enabled only during forward opening jump takeoff
        boolean wantSprint = state.phase == Phase.OPENING_JUMP && state.openingTicks < 4;
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindSprint.getKeyCode(), wantSprint);
        state.wasOnGround = mc.thePlayer.onGround;
    }

    public void applyMoveInput(MoveInputEvent e, BridgeState state) {
        if (mc.thePlayer == null) {
            return;
        }

        // opening sprint jump forward before turning back
        if (state.phase == Phase.OPENING_JUMP && state.openingTicks < 4) {
            e.setForward(1.0f);
            e.setStrafe(0.0f);
            e.setSneaking(false);
            if (mc.thePlayer.onGround) {
                e.setJumping(true);
                state.lastJumpTick = state.tickCounter;
            }
            return;
        }

        double rad = Math.toRadians(state.laneYaw);
        double fwdX = -Math.sin(rad);
        double fwdZ = Math.cos(rad);
        double rightX = -Math.cos(rad);
        double rightZ = -Math.sin(rad);

        double drift = state.computeLateralDrift();
        double lateralCmd = MathHelper.clamp_double(-drift * 1.6, -0.65, 0.65);

        if (state.phase == Phase.MOONWALK && !state.edgeClutchActive) {
            lateralCmd += state.moonwalkStrafeDir * 0.45;
        }

        double edgeDist = state.computeEdgeDistance();
        double forwardSpeed = 1.0;
        if (state.edgeClutchActive && edgeDist < 0.14) {
            // hold position at the very edge until the block places
            forwardSpeed = 0.0;
        }

        double desiredWorldX = fwdX * forwardSpeed + rightX * lateralCmd;
        double desiredWorldZ = fwdZ * forwardSpeed + rightZ * lateralCmd;

        // project desired world vector into current camera-relative wasd axes
        double camRad = Math.toRadians(mc.thePlayer.rotationYaw);
        double camFwdX = -Math.sin(camRad);
        double camFwdZ = Math.cos(camRad);
        double camRightX = -Math.cos(camRad);
        double camRightZ = -Math.sin(camRad);

        float camForward = (float) (desiredWorldX * camFwdX + desiredWorldZ * camFwdZ);
        float camStrafe = (float) (desiredWorldX * camRightX + desiredWorldZ * camRightZ);

        float[] discrete = TellyUtils.snapToDiscreteWasd(camForward, camStrafe);
        e.setForward(discrete[0]);
        e.setStrafe(discrete[1]);

        boolean sneak = state.edgeClutchActive || state.sneakTicksRemaining > 0;
        e.setSneaking(sneak);

        boolean wantJump = state.phase == Phase.JUMP_CLIMB
                && mc.thePlayer.onGround
                && !state.edgeClutchActive
                && edgeDist < 0.34
                && (state.tickCounter - state.lastJumpTick) >= 8;
        if (wantJump) {
            e.setJumping(true);
            state.lastJumpTick = state.tickCounter;
        } else {
            e.setJumping(false);
        }
    }
}
