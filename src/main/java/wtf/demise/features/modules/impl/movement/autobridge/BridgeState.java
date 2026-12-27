package wtf.demise.features.modules.impl.movement.autobridge;

import net.minecraft.block.BlockAir;
import net.minecraft.client.Minecraft;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MathHelper;
import wtf.demise.features.modules.impl.movement.tellybridge.TellyUtils.BlockData;

import java.util.concurrent.ThreadLocalRandom;

// minimal state for cardinal and diagonal no-sneak moonwalk bridging
public final class BridgeState {
    private static final Minecraft mc = Minecraft.getMinecraft();

    public float laneYaw = 0.0f;
    public boolean isDiagonal = false;

    public double anchorX = 0.0;
    public double anchorZ = 0.0;
    public int bridgeY = 0;

    public float targetYaw = 0.0f;
    public float targetPitch = 79.4f;
    public float sideSign = 1.0f;

    public int moonwalkStrafeDir = 1;
    public int moonwalkFlipTicks = 3;
    public int tickCounter = 0;
    public long lastPlaceMs = 0L;

    public void resetOnActivate(boolean autoDiagonal) {
        if (mc.thePlayer == null) {
            return;
        }
        float forwardYaw = MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw);
        float absMod90 = Math.abs(forwardYaw % 90.0f);
        if (absMod90 > 45.0f) {
            absMod90 = 90.0f - absMod90;
        }

        if (autoDiagonal && absMod90 >= 20.0f) {
            isDiagonal = true;
            laneYaw = Math.round((forwardYaw - 45.0f) / 90.0f) * 90.0f + 45.0f;
        } else {
            isDiagonal = false;
            laneYaw = Math.round(forwardYaw / 90.0f) * 90.0f;
        }
        laneYaw = MathHelper.wrapAngleTo180_float(laneYaw);

        anchorX = Math.floor(mc.thePlayer.posX) + 0.5;
        anchorZ = Math.floor(mc.thePlayer.posZ) + 0.5;
        bridgeY = MathHelper.floor_double(mc.thePlayer.posY) - 1;

        ThreadLocalRandom rng = ThreadLocalRandom.current();
        float backYaw = MathHelper.wrapAngleTo180_float(laneYaw + 180.0f);
        sideSign = rng.nextBoolean() ? 1.0f : -1.0f;
        float sideOffset = isDiagonal ? (sideSign * 10.0f) : (sideSign * 45.0f);
        targetYaw = MathHelper.wrapAngleTo180_float(backYaw + sideOffset + (float) rng.nextDouble(-1.5, 1.5));
        targetPitch = isDiagonal
                ? (float) rng.nextDouble(78.8, 79.8)
                : (float) rng.nextDouble(79.0, 79.8);

        moonwalkStrafeDir = rng.nextBoolean() ? 1 : -1;
        moonwalkFlipTicks = rng.nextInt(2, 5);
        tickCounter = 0;
        lastPlaceMs = 0L;
    }

    public double computeLateralDrift() {
        return computeLateralDriftAt(mc.thePlayer.posX, mc.thePlayer.posZ);
    }

    public double computeLateralDriftAt(double px, double pz) {
        double rad = Math.toRadians(laneYaw);
        double rightX = -Math.cos(rad);
        double rightZ = -Math.sin(rad);
        return (px - anchorX) * rightX + (pz - anchorZ) * rightZ;
    }

    // checks whether targetPos lies on the forward bridge lane rather than solid ground or random side corners
    public boolean isInBridgeLane(BlockPos targetPos) {
        if (mc.thePlayer == null) {
            return false;
        }
        double cx = targetPos.getX() + 0.5;
        double cz = targetPos.getZ() + 0.5;
        double lateral = Math.abs(computeLateralDriftAt(cx, cz));
        double maxLateral = isDiagonal ? 1.35 : 0.80;
        if (lateral > maxLateral) {
            return false;
        }
        double rad = Math.toRadians(laneYaw);
        double fwdX = -Math.sin(rad);
        double fwdZ = Math.cos(rad);
        double forwardOffset = (cx - mc.thePlayer.posX) * fwdX + (cz - mc.thePlayer.posZ) * fwdZ;
        return forwardOffset > -0.35;
    }

    // checks if the block ahead along laneYaw at bridgeY is air
    public boolean isAirAhead(double probeDist) {
        if (mc.thePlayer == null || mc.theWorld == null) {
            return false;
        }
        double rad = Math.toRadians(laneYaw);
        double checkX = mc.thePlayer.posX - Math.sin(rad) * probeDist;
        double checkZ = mc.thePlayer.posZ + Math.cos(rad) * probeDist;
        return mc.theWorld.getBlockState(new BlockPos(checkX, bridgeY, checkZ)).getBlock() instanceof BlockAir;
    }

    public boolean isStandingOnSolid() {
        if (mc.thePlayer == null || mc.theWorld == null) {
            return true;
        }
        double r = 0.25;
        double px = mc.thePlayer.posX;
        double pz = mc.thePlayer.posZ;
        double[][] corners = {{px - r, pz - r}, {px + r, pz - r}, {px - r, pz + r}, {px + r, pz + r}};
        for (double[] c : corners) {
            if (!(mc.theWorld.getBlockState(new BlockPos(c[0], bridgeY, c[1])).getBlock() instanceof BlockAir)) {
                return true;
            }
        }
        return false;
    }

    // locates the exposed forward edge block along laneYaw only when approaching an actual air gap
    public BlockData findEdgeBlock() {
        if (mc.thePlayer == null || mc.theWorld == null) {
            return null;
        }
        if (!isAirAhead(0.55) && isStandingOnSolid() && mc.thePlayer.onGround) {
            return null;
        }

        double rad = Math.toRadians(laneYaw);
        double fwdX = -Math.sin(rad);
        double fwdZ = Math.cos(rad);
        int topY = !mc.thePlayer.onGround ? bridgeY + 1 : bridgeY;

        for (int y = topY; y >= bridgeY - 1; y--) {
            for (double step = 0.65; step >= -0.85; step -= 0.25) {
                BlockPos ahead = new BlockPos(
                        mc.thePlayer.posX + fwdX * step,
                        y,
                        mc.thePlayer.posZ + fwdZ * step
                );
                if (!(mc.theWorld.getBlockState(ahead).getBlock() instanceof BlockAir)) {
                    continue;
                }
                if (!isInBridgeLane(ahead)) {
                    continue;
                }
                for (EnumFacing face : new EnumFacing[]{EnumFacing.NORTH, EnumFacing.SOUTH, EnumFacing.EAST, EnumFacing.WEST}) {
                    BlockPos neighbor = ahead.offset(face);
                    if (!(mc.theWorld.getBlockState(neighbor).getBlock() instanceof BlockAir)) {
                        EnumFacing placeFace = face.getOpposite();
                        double dot = placeFace.getFrontOffsetX() * fwdX + placeFace.getFrontOffsetZ() * fwdZ;
                        if (dot > 0.15) {
                            return new BlockData(neighbor, placeFace);
                        }
                    }
                }
            }
        }
        return null;
    }
}
