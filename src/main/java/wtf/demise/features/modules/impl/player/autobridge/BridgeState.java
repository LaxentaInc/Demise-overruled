package wtf.demise.features.modules.impl.player.autobridge;

import net.minecraft.block.BlockAir;
import net.minecraft.client.Minecraft;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MathHelper;
import wtf.demise.features.modules.impl.player.tellybridge.TellyUtils.BlockData;

import java.util.concurrent.ThreadLocalRandom;

// tracks travel lane, cardinal/diagonal orientation, edge proximity, and phase transitions for autobridge
public final class BridgeState {
    private static final Minecraft mc = Minecraft.getMinecraft();

    public enum Phase {
        OPENING_JUMP,
        NINJA,
        MOONWALK,
        JUMP_CLIMB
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
    public int openingTicks = 0;
    public int tickCounter = 0;
    public int lastJumpTick = -100;

    public boolean edgeClutchActive = false;
    public boolean wasOnGround = true;
    public int placedCount = 0;
    public long lastPlaceMs = 0L;
    public float yawBiasDeg = 0.0f;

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
        openingTicks = 0;
        tickCounter = 0;
        lastJumpTick = -100;
        edgeClutchActive = false;
        wasOnGround = mc.thePlayer.onGround;
        placedCount = 0;
        lastPlaceMs = 0L;
        rollYawBias();

        if ("Ninja".equalsIgnoreCase(mode)) {
            phase = Phase.NINJA;
            phaseBlocksRemaining = 999;
        } else if ("Moonwalk".equalsIgnoreCase(mode)) {
            phase = Phase.MOONWALK;
            phaseBlocksRemaining = 999;
        } else if ("Jump-Climb".equalsIgnoreCase(mode)) {
            phase = Phase.JUMP_CLIMB;
            phaseBlocksRemaining = 999;
        } else {
            phase = Phase.OPENING_JUMP;
            phaseBlocksRemaining = ThreadLocalRandom.current().nextInt(1, 3);
        }
    }

    public void rollYawBias() {
        yawBiasDeg = (float) ThreadLocalRandom.current().nextDouble(-10.0, 10.0);
    }

    // advances to the next human bridging phase when auto-mix completes a burst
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
            pickNextMixPhase();
        }
    }

    private void pickNextMixPhase() {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        rollYawBias();
        if (phase == Phase.OPENING_JUMP) {
            phase = rng.nextBoolean() ? Phase.NINJA : Phase.MOONWALK;
            phaseBlocksRemaining = rng.nextInt(4, 9);
        } else if (phase == Phase.NINJA) {
            int roll = rng.nextInt(10);
            if (roll < 5) {
                phase = Phase.MOONWALK;
                phaseBlocksRemaining = rng.nextInt(3, 7);
            } else if (roll < 8) {
                phase = Phase.JUMP_CLIMB;
                phaseBlocksRemaining = rng.nextInt(1, 3);
            } else {
                phase = Phase.NINJA;
                phaseBlocksRemaining = rng.nextInt(3, 6);
            }
        } else if (phase == Phase.MOONWALK) {
            if (rng.nextInt(10) < 7) {
                phase = Phase.NINJA;
                phaseBlocksRemaining = rng.nextInt(3, 7);
            } else {
                phase = Phase.JUMP_CLIMB;
                phaseBlocksRemaining = rng.nextInt(1, 3);
            }
        } else {
            phase = rng.nextBoolean() ? Phase.NINJA : Phase.MOONWALK;
            phaseBlocksRemaining = rng.nextInt(4, 8);
        }
    }

    // computes perpendicular signed offset from the active cardinal or diagonal lane center
    public double computeLateralDrift() {
        if (mc.thePlayer == null) {
            return 0.0;
        }
        double rad = Math.toRadians(laneYaw);
        double rightX = -Math.cos(rad);
        double rightZ = -Math.sin(rad);
        return (mc.thePlayer.posX - anchorX) * rightX + (mc.thePlayer.posZ - anchorZ) * rightZ;
    }

    // estimates remaining distance inside the current block before stepping onto air ahead
    public double computeEdgeDistance() {
        if (mc.thePlayer == null || mc.theWorld == null) {
            return 1.0;
        }
        double rad = Math.toRadians(laneYaw);
        double fwdX = -Math.sin(rad);
        double fwdZ = Math.cos(rad);

        for (double probe = 0.05; probe <= 0.65; probe += 0.05) {
            BlockPos check = new BlockPos(
                    mc.thePlayer.posX + fwdX * probe,
                    bridgeY,
                    mc.thePlayer.posZ + fwdZ * probe
            );
            if (mc.theWorld.getBlockState(check).getBlock() instanceof BlockAir) {
                return probe;
            }
        }
        return 0.65;
    }

    public boolean isSupportAirUnderFeet() {
        if (mc.thePlayer == null || mc.theWorld == null) {
            return false;
        }
        BlockPos under = new BlockPos(mc.thePlayer.posX, bridgeY, mc.thePlayer.posZ);
        return mc.theWorld.getBlockState(under).getBlock() instanceof BlockAir;
    }

    // finds the leading solid block face to place against along cardinal or diagonal laneYaw
    public BlockData findTargetBlock() {
        if (mc.thePlayer == null || mc.theWorld == null) {
            return null;
        }
        double rad = Math.toRadians(laneYaw);
        double fwdX = -Math.sin(rad);
        double fwdZ = Math.cos(rad);

        int baseY = bridgeY;
        int topY = (phase == Phase.JUMP_CLIMB || phase == Phase.OPENING_JUMP) ? baseY + 1 : baseY;

        for (int y = topY; y >= baseY - 1; y--) {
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
                        // verify the neighbor-to-ahead direction generally aligns with travel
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
