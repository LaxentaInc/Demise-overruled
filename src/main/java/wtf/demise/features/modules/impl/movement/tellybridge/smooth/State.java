package wtf.demise.features.modules.impl.movement.tellybridge.smooth;

import net.minecraft.block.BlockAir;
import net.minecraft.client.Minecraft;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MathHelper;

// shared bridge-axis geometry, canonical yaw tracking, and cycle state
public final class State {
    private static final Minecraft mc = Minecraft.getMinecraft();

    public boolean wasOnGround = true;
    public float initialYaw = 0.0f;
    // canonical forward angle congruent to initialyaw mod 360 so return arcs never wrap 360
    public float canonicalForwardYaw = 0.0f;
    public double laneCenterX = 0.0;
    public double laneCenterZ = 0.0;
    public boolean latCorrecting = false;
    public boolean groundCorrecting = false;
    public boolean pauseBraking = false;
    public int bridgeY = 0;

    public long jumpStartMs = 0L;
    public long landStartMs = 0L;
    public int lastPlaceTick = -1;
    public float lastTickYaw = 0.0f;
    public int placedThisAir = 0;
    public int placedUpThisAir = 0;

    public void resetOnActivate() {
        long now = System.currentTimeMillis();
        wasOnGround = mc.thePlayer.onGround;
        jumpStartMs = now;
        landStartMs = now;
        lastPlaceTick = -1;
        lastTickYaw = mc.thePlayer.rotationYaw;
        placedThisAir = 0;
        placedUpThisAir = 0;

        // snap initial yaw to nearest cardinal rail so off-angle starts stay aligned to the 1-block lane
        initialYaw = Math.round(mc.thePlayer.rotationYaw / 90.0f) * 90.0f;
        canonicalForwardYaw = mc.thePlayer.rotationYaw + MathHelper.wrapAngleTo180_float(initialYaw - mc.thePlayer.rotationYaw);
        laneCenterX = Math.floor(mc.thePlayer.posX) + 0.5;
        laneCenterZ = Math.floor(mc.thePlayer.posZ) + 0.5;
        latCorrecting = false;
        groundCorrecting = false;
        pauseBraking = false;
        bridgeY = (int) Math.floor(mc.thePlayer.posY - 1.0);
    }

    public void resyncCanonicalYawIfNeeded() {
        if (Math.abs(mc.thePlayer.rotationYaw - canonicalForwardYaw) > 240.0f) {
            canonicalForwardYaw = mc.thePlayer.rotationYaw + MathHelper.wrapAngleTo180_float(initialYaw - mc.thePlayer.rotationYaw);
        }
    }

    public double computeRightOffset() {
        double initRad = Math.toRadians(initialYaw);
        double rightX = -Math.cos(initRad);
        double rightZ = -Math.sin(initRad);
        return (mc.thePlayer.posX - laneCenterX) * rightX + (mc.thePlayer.posZ - laneCenterZ) * rightZ;
    }

    public double computeRightVel() {
        double initRad = Math.toRadians(initialYaw);
        double rightX = -Math.cos(initRad);
        double rightZ = -Math.sin(initRad);
        return mc.thePlayer.motionX * rightX + mc.thePlayer.motionZ * rightZ;
    }

    // locks lane center onto isolated 1-wide bridge blocks without letting stray side placements hijack the lane
    public void snapIsolatedLaneCenter() {
        BlockPos under = new BlockPos(mc.thePlayer.posX, bridgeY, mc.thePlayer.posZ);
        if (mc.theWorld.getBlockState(under).getBlock() instanceof BlockAir) {
            return;
        }
        EnumFacing rightFace = EnumFacing.fromAngle(initialYaw).rotateY();
        boolean leftAir = mc.theWorld.getBlockState(under.offset(rightFace.getOpposite())).getBlock() instanceof BlockAir;
        boolean rightAir = mc.theWorld.getBlockState(under.offset(rightFace)).getBlock() instanceof BlockAir;
        if (leftAir && rightAir) {
            double initRad = Math.toRadians(initialYaw);
            double rightX = -Math.cos(initRad);
            double rightZ = -Math.sin(initRad);
            double shift = Math.abs(((under.getX() + 0.5) - laneCenterX) * rightX + ((under.getZ() + 0.5) - laneCenterZ) * rightZ);
            if (shift < 0.6) {
                laneCenterX = under.getX() + 0.5;
                laneCenterZ = under.getZ() + 0.5;
            }
        }
    }
}
