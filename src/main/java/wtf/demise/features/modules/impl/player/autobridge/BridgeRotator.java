package wtf.demise.features.modules.impl.player.autobridge;

import net.minecraft.client.Minecraft;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MathHelper;
import net.minecraft.util.Vec3;
import wtf.demise.features.modules.impl.player.tellybridge.TellyUtils;
import wtf.demise.features.modules.impl.player.tellybridge.TellyUtils.BlockData;

// keeps moonwalk yaw steady and uses ray-plane intersection to aim at the vertical center of the edge block face
public final class BridgeRotator {
    private static final Minecraft mc = Minecraft.getMinecraft();

    public void applyRenderRotation(float dtSec, BridgeState state) {
        if (mc.thePlayer == null) {
            return;
        }

        float desiredYaw = state.targetYaw;
        float desiredPitch = state.targetPitch;

        BlockData edge = state.findEdgeBlock();
        if (edge != null) {
            Vec3 eye = mc.thePlayer.getPositionEyes(1.0f);
            double planeX = edge.pos.getX() + (edge.facing == EnumFacing.EAST ? 1.0 : 0.0);
            double planeZ = edge.pos.getZ() + (edge.facing == EnumFacing.SOUTH ? 1.0 : 0.0);
            double faceCenterY = edge.pos.getY() + 0.50;

            double lookRad = Math.toRadians(desiredYaw);
            double lookX = -Math.sin(lookRad);
            double lookZ = Math.cos(lookRad);

            // compute actual horizontal ray path distance along camera yaw to the exposed block face plane
            double rayHoriz = -1.0;
            if (edge.facing.getAxis() == EnumFacing.Axis.X && Math.abs(lookX) > 0.15) {
                rayHoriz = (planeX - eye.xCoord) / lookX;
            } else if (edge.facing.getAxis() == EnumFacing.Axis.Z && Math.abs(lookZ) > 0.15) {
                rayHoriz = (planeZ - eye.zCoord) / lookZ;
            }

            if (rayHoriz > 0.15 && rayHoriz < 1.25) {
                double dy = faceCenterY - eye.yCoord;
                float facePitch = (float) -Math.toDegrees(Math.atan2(dy, Math.max(0.32, rayHoriz)));
                desiredPitch = MathHelper.clamp_float(facePitch, 74.0f, 80.5f);
            }

            if (state.isDiagonal) {
                double cx = edge.pos.getX() + 0.5 + edge.facing.getFrontOffsetX() * 0.50;
                double cz = edge.pos.getZ() + 0.5 + edge.facing.getFrontOffsetZ() * 0.50;
                float faceYaw = (float) Math.toDegrees(Math.atan2(cz - eye.zCoord, cx - eye.xCoord)) - 90.0f;
                float yawDiff = MathHelper.wrapAngleTo180_float(faceYaw - desiredYaw);
                desiredYaw = MathHelper.wrapAngleTo180_float(desiredYaw + MathHelper.clamp_float(yawDiff, -14.0f, 14.0f));
            }
        }

        float yawErr = MathHelper.wrapAngleTo180_float(desiredYaw - mc.thePlayer.rotationYaw);
        float pitchErr = desiredPitch - mc.thePlayer.rotationPitch;

        if (Math.abs(yawErr) <= 1.2f && Math.abs(pitchErr) <= 0.6f) {
            return;
        }

        float maxYaw = 920.0f * dtSec;
        float maxPitch = 680.0f * dtSec;
        float stepYaw = MathHelper.clamp_float(yawErr * 0.30f, -maxYaw, maxYaw);
        float stepPitch = MathHelper.clamp_float(pitchErr * 0.32f, -maxPitch, maxPitch);
        TellyUtils.applyGcdMouseStep(stepYaw, stepPitch);
    }
}
