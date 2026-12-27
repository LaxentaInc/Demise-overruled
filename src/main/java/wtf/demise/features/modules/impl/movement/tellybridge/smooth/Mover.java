package wtf.demise.features.modules.impl.movement.tellybridge.smooth;

import net.minecraft.block.BlockAir;
import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.util.BlockPos;
import net.minecraft.util.MathHelper;
import org.lwjglx.input.Keyboard;
import wtf.demise.events.impl.player.MoveInputEvent;
import wtf.demise.features.modules.impl.movement.tellybridge.TellySubmodule.TellyConfig;
import wtf.demise.features.modules.impl.movement.tellybridge.TellyUtils;

// handles ground edge-jump/sneak timing and camera-projected pd lateral wasd correction
public final class Mover {
    private static final Minecraft mc = Minecraft.getMinecraft();

    public void updateGroundControls(long now, State state, JumpPlanner planner, TellyConfig config) {
        boolean onGround = mc.thePlayer.onGround;
        float yawErr = Math.abs(MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - state.initialYaw));
        double rightOffset = state.computeRightOffset();
        boolean jumpNow = false;
        boolean pauseAtEdge = false;

        if (onGround) {
            double sinYaw = Math.sin(Math.toRadians(state.initialYaw));
            double cosYaw = Math.cos(Math.toRadians(state.initialYaw));
            double aheadX = mc.thePlayer.posX - sinYaw * config.edgeThreshold;
            double aheadZ = mc.thePlayer.posZ + cosYaw * config.edgeThreshold;
            double turnGuardX = mc.thePlayer.posX - sinYaw * 0.54;
            double turnGuardZ = mc.thePlayer.posZ + cosYaw * 0.54;
            double tightX = mc.thePlayer.posX - sinYaw * 0.06;
            double tightZ = mc.thePlayer.posZ + cosYaw * 0.06;
            boolean edgeAir = mc.theWorld.getBlockState(new BlockPos(aheadX, state.bridgeY, aheadZ)).getBlock() instanceof BlockAir;
            boolean turnEdgeAir = yawErr >= 24.0f && mc.theWorld.getBlockState(new BlockPos(turnGuardX, state.bridgeY, turnGuardZ)).getBlock() instanceof BlockAir;
            boolean tightEdgeAir = mc.theWorld.getBlockState(new BlockPos(tightX, state.bridgeY, tightZ)).getBlock() instanceof BlockAir;
            boolean pauseDone = (now - state.landStartMs) >= planner.cycleLandPauseMs;

            if (!edgeAir && !turnEdgeAir && !tightEdgeAir && yawErr < 32.0f) {
                if (state.groundCorrecting) {
                    if (Math.abs(rightOffset) < 0.05) {
                        state.groundCorrecting = false;
                    }
                } else if (Math.abs(rightOffset) > 0.10) {
                    state.groundCorrecting = true;
                }
            } else {
                state.groundCorrecting = false;
            }

            if (tightEdgeAir) {
                if (yawErr < 24.0f) {
                    jumpNow = true;
                } else {
                    pauseAtEdge = true;
                }
            } else if (edgeAir || turnEdgeAir) {
                boolean centeredOrClose = Math.abs(rightOffset) <= 0.25;
                if (edgeAir && pauseDone && yawErr < 22.0f && centeredOrClose) {
                    jumpNow = true;
                } else {
                    pauseAtEdge = true;
                }
            }
        } else {
            state.groundCorrecting = false;
        }
        state.pauseBraking = onGround && pauseAtEdge;

        boolean moveForwardKey = yawErr < 75.0f;
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindSprint.getKeyCode(), yawErr < 28.0f && !pauseAtEdge);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindSneak.getKeyCode(), pauseAtEdge || Keyboard.isKeyDown(mc.gameSettings.keyBindSneak.getKeyCode()));
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindForward.getKeyCode(), moveForwardKey);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindBack.getKeyCode(), !moveForwardKey);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindJump.getKeyCode(), jumpNow || Keyboard.isKeyDown(mc.gameSettings.keyBindJump.getKeyCode()));
    }

    public void applyMoveInput(MoveInputEvent e, State state) {
        float relYawDeg = MathHelper.wrapAngleTo180_float(state.initialYaw - mc.thePlayer.rotationYaw);
        double rightOffset = state.computeRightOffset();
        double rightVel = state.computeRightVel();

        // smooth pd lateral correction in world lane space, projected into active camera yaw frame
        double leftInit = 0.0;
        if (!mc.thePlayer.onGround) {
            double predRight = rightOffset + rightVel * 5.0;
            if (state.latCorrecting) {
                if (Math.abs(predRight) < 0.035) {
                    state.latCorrecting = false;
                }
            } else if (Math.abs(predRight) > 0.065) {
                state.latCorrecting = true;
            }
            if (state.latCorrecting) {
                leftInit = MathHelper.clamp_double(rightOffset * 2.8 + rightVel * 4.8, -0.95, 0.95);
            }
        } else {
            state.latCorrecting = false;
            if (Math.abs(relYawDeg) < 42.0f && (state.groundCorrecting || Math.abs(rightOffset) > 0.045 || Math.abs(rightVel) > 0.02)) {
                leftInit = MathHelper.clamp_double(rightOffset * 3.0 + rightVel * 3.5, -0.82, 0.82);
            }
        }

        double relYawRad = Math.toRadians(relYawDeg);
        double cosRel = Math.cos(relYawRad);
        double sinRel = Math.sin(relYawRad);
        float projForward = (float) (cosRel + leftInit * sinRel);
        float projStrafe = (float) (-sinRel + leftInit * cosRel);
        float peak = Math.max(Math.abs(projForward), Math.abs(projStrafe));
        if (peak > 0.001f) {
            projForward /= peak;
            projStrafe /= peak;
        }

        // release directional keys while braking at a pause edge so residual backward input cannot push past the lip
        if (mc.thePlayer.onGround && state.pauseBraking) {
            double initRad = Math.toRadians(state.initialYaw);
            double fwdX = -Math.sin(initRad);
            double fwdZ = Math.cos(initRad);
            double alongFwd = mc.thePlayer.motionX * fwdX + mc.thePlayer.motionZ * fwdZ;
            if (Math.abs(relYawDeg) >= 35.0f || alongFwd > 0.03) {
                projForward = 0.0f;
                projStrafe = 0.0f;
            }
        }

        float[] discrete = TellyUtils.snapToDiscreteWasd(projForward, projStrafe);
        e.setForward(discrete[0]);
        e.setStrafe(discrete[1]);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindForward.getKeyCode(), discrete[0] > 0.0f);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindBack.getKeyCode(), discrete[0] < 0.0f);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindLeft.getKeyCode(), discrete[1] > 0.0f);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindRight.getKeyCode(), discrete[1] < 0.0f);
    }
}
