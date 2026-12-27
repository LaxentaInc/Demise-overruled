package wtf.demise.features.modules.impl.player.autobridge;

import net.minecraft.block.BlockAir;
import net.minecraft.client.Minecraft;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MathHelper;
import wtf.demise.features.modules.impl.player.tellybridge.TellyUtils.BlockData;

import java.util.concurrent.ThreadLocalRandom;

// tracks travel lane, cardinal/diagonal orientation, edge proximity, and ground bridging phases
public final class BridgeState {
    private static final Minecraft mc = Minecraft.getMinecraft();

    public enum Phase {
        NINJA,
        MOONWALK
    }

    public Phase phase = Phase.NINJA;
    public float forwardYaw = 0.0f;
    public float laneYaw = 0.0f;
    public boolean isDiagonal = false;

    public double anchorX = 0.0;
    public double anchorZ = 0.0;
    public int bridgeY = 0;

    public int phaseBlocksRemaining = 5;
    public int sneakTicksRemaining = 0;
    public int moonwalkStrafeDir = 1;
    public int moonwalkFlipTicks = 3;
    public int tickCounter = 0;

    public boolean edgeClutchActive = false;
    public int placedCount = 0;
    public long lastPlaceMs = 0L;
    public float yawBiasDeg = 0.0f;
    public float pitchBiasDeg = 0.0f;

    public void resetOnActivate(String mode, boolean autoDiagonal) {
        if (mc.thePlayer == null) {
            return;
        }
        forwardYaw = MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw);
        float absMod90 = Math.abs(forwardYaw % 90.0f);
        if (absMod90 > 45.0f) {
            absMod90 = 90.0f - absMod90;
        }
        // snap to 45-degree diagonal lane when player activates near a diagonal heading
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

        sneakTicksRemaining = 0;
        moonwalkStrafeDir = ThreadLocalRandom.current().nextBoolean() ? 1 : -1;
        moonwalkFlipTicks = 3;
        tickCounter = 0;
        edgeClutchActive = false;
        placedCount = 0;
        lastPlaceMs = 0L;
        rollHumanVariance();

        if ("Moonwalk".equalsIgnoreCase(mode)) {
            phase = Phase.MOONWALK;
            phaseBlocksRemaining = 999;
        } else if ("Ninja".equalsIgnoreCase(mode)) {
            phase = Phase.NINJA;
            phaseBlocksRemaining = 999;
        } else {
            phase = Phase.NINJA;
            phaseBlocksRemaining = ThreadLocalRandom.current().nextInt(3, 7);
        }
    }

    public boolean moonwalkSideways = false;
    public float moonwalkSideSign = 1.0f;

    public void rollHumanVariance() {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        yawBiasDeg = (float) rng.nextDouble(-7.5, 7.5);
        pitchBiasDeg = (float) rng.nextDouble(-1.8, 1.8);
        moonwalkSideways = rng.nextBoolean();
        moonwalkSideSign = rng.nextBoolean() ? 1.0f : -1.0f;
    }

    // advances between ninja and moonwalk bursts in auto-mix mode
    public void onBlockPlaced(BlockPos placedPos, String mode) {
        placedCount++;
        lastPlaceMs = System.currentTimeMillis();

        if (placedPos.getY() > bridgeY && mc.thePlayer != null && mc.thePlayer.posY >= placedPos.getY() + 0.5) {
            bridgeY = placedPos.getY();
        }

        if (!"Auto-Mix".equalsIgnoreCase(mode)) {
            return;
        }

        phaseBlocksRemaining--;
        if (phaseBlocksRemaining <= 0) {
            rollHumanVariance();
            if (phase == Phase.NINJA) {
                phase = Phase.MOONWALK;
                phaseBlocksRemaining = ThreadLocalRandom.current().nextInt(3, 7);
            } else {
                phase = Phase.NINJA;
                phaseBlocksRemaining = ThreadLocalRandom.current().nextInt(3, 8);
            }
        }
    }

    // computes perpendicular signed offset along the right-hand vector of laneYaw
    public double computeLateralDrift() {
        if (mc.thePlayer == null) {
            return 0.0;
        }
        double rad = Math.toRadians(laneYaw);
        double rightX = -Math.cos(rad);
        double rightZ = -Math.sin(rad);
        return (mc.thePlayer.posX - anchorX) * rightX + (mc.thePlayer.posZ - anchorZ) * rightZ;
    }

    // estimates remaining distance from the player's actual 0.26 hitbox footprint before stepping onto air
    public double computeEdgeDistance() {
        if (mc.thePlayer == null || mc.theWorld == null) {
            return 1.0;
        }
        double rad = Math.toRadians(laneYaw);
        double fwdX = -Math.sin(rad);
        double fwdZ = Math.cos(rad);

        for (double probe = 0.04; probe <= 0.65; probe += 0.04) {
            // probe from the trailing edge of the player's 0.26 hitbox
            double testX = mc.thePlayer.posX + fwdX * (probe - 0.24);
            double testZ = mc.thePlayer.posZ + fwdZ * (probe - 0.24);
            BlockPos check = new BlockPos(testX, bridgeY, testZ);
            if (mc.theWorld.getBlockState(check).getBlock() instanceof BlockAir) {
                return probe;
            }
        }
        return 0.65;
    }

    // checks whether the player's actual 0.25 aabb footprint has zero solid support underneath
    public boolean isSupportAirUnderFeet() {
        if (mc.thePlayer == null || mc.theWorld == null) {
            return false;
        }
        double r = 0.25;
        double px = mc.thePlayer.posX;
        double pz = mc.thePlayer.posZ;
        double[][] corners = {
                {px - r, pz - r},
                {px + r, pz - r},
                {px - r, pz + r},
                {px + r, pz + r}
        };
        for (double[] c : corners) {
            BlockPos pos = new BlockPos(c[0], bridgeY, c[1]);
            if (!(mc.theWorld.getBlockState(pos).getBlock() instanceof BlockAir)) {
                return false;
            }
        }
        return true;
    }

    // finds the leading solid block face to place against along cardinal or diagonal laneYaw
    public BlockData findTargetBlock() {
        if (mc.thePlayer == null || mc.theWorld == null) {
            return null;
        }
        double rad = Math.toRadians(laneYaw);
        double fwdX = -Math.sin(rad);
        double fwdZ = Math.cos(rad);

        int topY = !mc.thePlayer.onGround ? bridgeY + 1 : bridgeY;
        for (int y = topY; y >= bridgeY - 1; y--) {
            for (double step = 0.8; step >= -1.6; step -= 0.4) {
                BlockPos ahead = new BlockPos(
                        mc.thePlayer.posX + fwdX * step,
                        y,
                        mc.thePlayer.posZ + fwdZ * step
                );
                if (!(mc.theWorld.getBlockState(ahead).getBlock() instanceof BlockAir)) {
                    continue;
                }
                for (EnumFacing face : new EnumFacing[]{EnumFacing.NORTH, EnumFacing.SOUTH, EnumFacing.EAST, EnumFacing.WEST}) {
                    BlockPos neighbor = ahead.offset(face);
                    if (!(mc.theWorld.getBlockState(neighbor).getBlock() instanceof BlockAir)) {
                        EnumFacing placeFace = face.getOpposite();
                        double dot = placeFace.getFrontOffsetX() * fwdX + placeFace.getFrontOffsetZ() * fwdZ;
                        if (dot > 0.1) {
                            return new BlockData(neighbor, placeFace);
                        }
                    }
                }
            }
        }
        return null;
    }
}
