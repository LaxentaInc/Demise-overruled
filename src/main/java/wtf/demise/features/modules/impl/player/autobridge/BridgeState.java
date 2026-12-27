package wtf.demise.features.modules.impl.player.autobridge;

import net.minecraft.block.BlockAir;
import net.minecraft.client.Minecraft;
import net.minecraft.util.BlockPos;
import net.minecraft.util.MathHelper;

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
    public float targetPitch = 77.8f;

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
        float sideSign = rng.nextBoolean() ? 1.0f : -1.0f;
        // 54-degree sideways angle widens the raycast hit window at ~77.8 pitch
        float sideOffset = isDiagonal ? (sideSign * 10.0f) : (sideSign * 54.0f);
        targetYaw = MathHelper.wrapAngleTo180_float(backYaw + sideOffset + (float) rng.nextDouble(-1.8, 1.8));
        targetPitch = isDiagonal
                ? (float) rng.nextDouble(78.6, 79.8)
                : (float) rng.nextDouble(77.2, 78.4);

        moonwalkStrafeDir = rng.nextBoolean() ? 1 : -1;
        moonwalkFlipTicks = rng.nextInt(2, 5);
        tickCounter = 0;
        lastPlaceMs = 0L;
    }

    public double computeLateralDrift() {
        if (mc.thePlayer == null) {
            return 0.0;
        }
        double rad = Math.toRadians(laneYaw);
        double rightX = -Math.cos(rad);
        double rightZ = -Math.sin(rad);
        return (mc.thePlayer.posX - anchorX) * rightX + (mc.thePlayer.posZ - anchorZ) * rightZ;
    }

    // checks if the block one step ahead along laneYaw at bridgeY is air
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
}
