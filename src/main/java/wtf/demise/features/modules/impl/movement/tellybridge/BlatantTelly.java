package wtf.demise.features.modules.impl.movement.tellybridge;

import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.block.BlockAir;
import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.item.ItemBlock;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import org.lwjglx.input.Keyboard;
import wtf.demise.events.impl.player.MoveInputEvent;
import wtf.demise.features.modules.impl.movement.tellybridge.TellyUtils.BlockData;

// blatant telly submodule implementing the exact updated telly.bak triangle aim and fast proportional curve
public class BlatantTelly implements TellySubmodule {
    private static final Minecraft mc = Minecraft.getMinecraft();

    private boolean wasOnGround = true;
    private float initialYaw = 0.0f;
    private float targetYaw = 0.0f;
    private float targetPitch = 22.0f;
    private int bridgeY = 0;
    private long jumpStartMs = 0L;
    private long landStartMs = 0L;
    private int lastPlaceTick = -1;

    private long cycleTurnDelayMs = 55L;
    private long cycleLandPauseMs = 60L;
    private float cycleBackDeltaBias = -18.0f;
    private float cycleLandYawOffset = 0.0f;
    private float cycleLandPitch = 22.0f;
    private double faceTriU = 0.5;
    private double faceTriV = 0.6;
    private BlockPos lastAimPos = null;

    @Override
    public String getProfileName() {
        return "BLATANT";
    }

    @Override
    public void activate(TellyConfig config) {
        long now = System.currentTimeMillis();
        wasOnGround = mc.thePlayer.onGround;
        jumpStartMs = now;
        landStartMs = now;
        lastPlaceTick = -1;
        // preserve the player's raw starting yaw instead of snapping to a cardinal rail
        initialYaw = mc.thePlayer.rotationYaw;
        bridgeY = (int) Math.floor(mc.thePlayer.posY - 1.0);
        rollLandingVariance(config);
        rollJumpVariance(config);
        targetYaw = initialYaw + cycleLandYawOffset;
        targetPitch = cycleLandPitch;
        lastAimPos = null;
    }

    @Override
    public void deactivate() {
        TellyUtils.restorePhysicalKeys();
    }

    @Override
    public void onRender3D(float dtSec, TellyConfig config) {
        long airMs = mc.thePlayer.onGround ? 0L : (System.currentTimeMillis() - jumpStartMs);
        boolean landingSolid = !(mc.theWorld.getBlockState(new BlockPos(mc.thePlayer.posX, bridgeY, mc.thePlayer.posZ)).getBlock() instanceof BlockAir);
        updateTargetAngles(airMs, landingSolid, config);

        // eased proportional mouse curve keeps fast initial flicks while respecting mouse sensitivity gcd
        float groundMult = mc.thePlayer.onGround ? 2.8f : 1.0f;
        float yawDiff = MathHelper.wrapAngleTo180_float(targetYaw - mc.thePlayer.rotationYaw);
        float pitchDiff = targetPitch - mc.thePlayer.rotationPitch;
        float totalDiff = (float) Math.hypot(yawDiff, pitchDiff);
        float easeScale = MathHelper.clamp_float(totalDiff / 45.0f, 0.30f, 1.45f);
        float jitter = totalDiff > 6.0f ? (1.0f + (ThreadLocalRandom.current().nextFloat() - 0.5f) * 0.16f) : 1.0f;
        float maxStep = config.turnSpeed * groundMult * easeScale * jitter * dtSec;

        float stepYaw = MathHelper.clamp_float(yawDiff, -maxStep, maxStep);
        float stepPitch = MathHelper.clamp_float(pitchDiff, -maxStep, maxStep);
        TellyUtils.applyGcdMouseStep(stepYaw, stepPitch);
    }

    @Override
    public void onTick(TellyConfig config) {
        if (mc.thePlayer.onGround || mc.thePlayer.ticksExisted == lastPlaceTick) {
            return;
        }
        long airMs = System.currentTimeMillis() - jumpStartMs;
        if (airMs < 100L || airMs >= 620L) {
            return;
        }
        BlockData targetBlock = TellyUtils.findChainBlock(initialYaw, bridgeY, 0, 0, 3);
        if (targetBlock != null) {
            tryPlace(targetBlock, config);
        }
    }

    @Override
    public void onUpdate(TellyConfig config) {
        boolean onGround = mc.thePlayer.onGround;
        long now = System.currentTimeMillis();
        if (wasOnGround && !onGround) {
            jumpStartMs = now;
            rollJumpVariance(config);
        } else if (!wasOnGround && onGround) {
            landStartMs = now;
            rollLandingVariance(config);
        }
        wasOnGround = onGround;
        long airMs = onGround ? 0L : (now - jumpStartMs);

        if (onGround) {
            bridgeY = (int) Math.floor(mc.thePlayer.posY - 1.0);
        }

        float yawErr = Math.abs(MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - initialYaw));
        boolean jumpNow = false;
        boolean pauseAtEdge = false;
        if (onGround) {
            double sinYaw = Math.sin(Math.toRadians(initialYaw));
            double cosYaw = Math.cos(Math.toRadians(initialYaw));
            double aheadX = mc.thePlayer.posX - sinYaw * config.edgeThreshold;
            double aheadZ = mc.thePlayer.posZ + cosYaw * config.edgeThreshold;
            double tightX = mc.thePlayer.posX - sinYaw * 0.10;
            double tightZ = mc.thePlayer.posZ + cosYaw * 0.10;
            boolean edgeAir = mc.theWorld.getBlockState(new BlockPos(aheadX, bridgeY, aheadZ)).getBlock() instanceof BlockAir;
            boolean tightEdgeAir = mc.theWorld.getBlockState(new BlockPos(tightX, bridgeY, tightZ)).getBlock() instanceof BlockAir;
            boolean pauseDone = (now - landStartMs) >= cycleLandPauseMs;

            if (tightEdgeAir && yawErr < 55.0f) {
                jumpNow = true;
            } else if (edgeAir) {
                if (pauseDone && yawErr < 20.0f) {
                    jumpNow = true;
                } else {
                    pauseAtEdge = true;
                }
            }
        }

        boolean moveForwardKey = yawErr < 75.0f;
        boolean holdLeftStrafe = !onGround;
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindSprint.getKeyCode(), yawErr < 25.0f && !pauseAtEdge);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindSneak.getKeyCode(), pauseAtEdge || Keyboard.isKeyDown(mc.gameSettings.keyBindSneak.getKeyCode()));
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindForward.getKeyCode(), moveForwardKey);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindBack.getKeyCode(), !moveForwardKey);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindLeft.getKeyCode(), holdLeftStrafe);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindJump.getKeyCode(), jumpNow);

        boolean landingSolid = !(mc.theWorld.getBlockState(new BlockPos(mc.thePlayer.posX, bridgeY, mc.thePlayer.posZ)).getBlock() instanceof BlockAir);
        updateTargetAngles(airMs, landingSolid, config);
    }

    @Override
    public void onMoveInput(MoveInputEvent e) {
        double relYawRad = Math.toRadians(MathHelper.wrapAngleTo180_float(initialYaw - mc.thePlayer.rotationYaw));
        float projForward = (float) Math.cos(relYawRad);
        float projStrafe = (float) -Math.sin(relYawRad);
        float peak = Math.max(Math.abs(projForward), Math.abs(projStrafe));
        if (peak > 0.001f) {
            projForward /= peak;
            projStrafe /= peak;
        }

        float yawErr = Math.abs(MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - initialYaw));
        float outFwd = projForward;
        float outStr = projStrafe;
        if (mc.thePlayer.onGround && yawErr >= 20.0f) {
            outFwd = -projForward;
            outStr = -projStrafe;
        }

        float[] discrete = TellyUtils.snapToDiscreteWasd(outFwd, outStr);
        e.setForward(discrete[0]);
        e.setStrafe(discrete[1]);
    }

    private void tryPlace(BlockData targetBlock, TellyConfig config) {
        if (mc.thePlayer.getHeldItem() == null || !(mc.thePlayer.getHeldItem().getItem() instanceof ItemBlock)) {
            return;
        }
        if (mc.thePlayer.ticksExisted == lastPlaceTick) {
            return;
        }
        if (mc.entityRenderer != null) {
            mc.entityRenderer.getMouseOver(1.0f);
        }
        MovingObjectPosition mop = mc.objectMouseOver;
        if (mop == null || mop.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK) {
            return;
        }
        BlockPos hitPos = mop.getBlockPos();
        boolean matchesTarget = hitPos.equals(targetBlock.pos) && mop.sideHit == targetBlock.facing;
        boolean safeUp = mop.sideHit != EnumFacing.UP || hitPos.getY() < bridgeY || mc.thePlayer.posY >= bridgeY + 1.05;
        boolean safeExtraFace = hitPos.getY() <= bridgeY && mop.sideHit != EnumFacing.DOWN && safeUp && hitPos.distanceSq(targetBlock.pos) <= 2.5;
        if (matchesTarget || safeExtraFace) {
            KeyBinding.onTick(mc.gameSettings.keyBindUseItem.getKeyCode());
            lastPlaceTick = mc.thePlayer.ticksExisted;
            pickTrianglePoint(config);
        }
    }

    private void updateTargetAngles(long airMs, boolean landingSolid, TellyConfig config) {
        if (mc.thePlayer.onGround || (airMs >= 460L && landingSolid) || airMs >= 620L) {
            targetYaw = initialYaw + cycleLandYawOffset;
            targetPitch = cycleLandPitch;
            return;
        }

        if (airMs < cycleTurnDelayMs) {
            targetYaw = mc.thePlayer.rotationYaw;
            targetPitch = mc.thePlayer.rotationPitch;
            return;
        }

        if (airMs < cycleTurnDelayMs + 55L) {
            targetYaw = initialYaw + 135.0f + cycleBackDeltaBias * 0.35f;
            targetPitch = 66.0f;
            return;
        }

        BlockData aimBlock = TellyUtils.findChainBlock(initialYaw, bridgeY, 0, 0, 3);
        if (aimBlock != null) {
            if (lastAimPos == null || !lastAimPos.equals(aimBlock.pos)) {
                lastAimPos = aimBlock.pos;
                pickTrianglePoint(config);
            }
            Vec3 hitVec = getTriangleFacePoint(aimBlock.pos, aimBlock.facing);
            float[] rots = getRotationsTo(hitVec);
            float backYaw = initialYaw + 180.0f;
            float backDelta = MathHelper.wrapAngleTo180_float(rots[0] - backYaw);
            float desired = MathHelper.clamp_float(backDelta + cycleBackDeltaBias * 0.25f, -42.0f, 22.0f);
            targetYaw = backYaw + desired;
            targetPitch = MathHelper.clamp_float(rots[1], 45.0f, 82.0f);
        } else {
            targetYaw = initialYaw + 160.0f + cycleBackDeltaBias * 0.4f;
            targetPitch = 72.0f;
        }
    }

    private void rollLandingVariance(TellyConfig config) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        int maxPause = Math.round(config.landPauseMs);
        if (maxPause <= 0) {
            cycleLandPauseMs = 0L;
        } else {
            int minPause = Math.max(20, maxPause / 4);
            cycleLandPauseMs = rng.nextInt(minPause, maxPause + 1);
        }
        cycleLandYawOffset = (rng.nextFloat() - 0.5f) * 9.0f;
        cycleLandPitch = 18.5f + rng.nextFloat() * 9.5f;
    }

    private void rollJumpVariance(TellyConfig config) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        cycleTurnDelayMs = rng.nextLong(35L, 95L);
        float mag = 8.0f + rng.nextFloat() * 22.0f;
        cycleBackDeltaBias = rng.nextBoolean() ? -mag : mag;
        pickTrianglePoint(config);
    }

    // samples (u, v) inside a safe upside-down triangle on the block face: wider near top edge, narrower near bottom
    private void pickTrianglePoint(TellyConfig config) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        float relax = config.aimRelax;
        if (relax <= 0.01f) {
            faceTriU = 0.5;
            faceTriV = 0.55;
            return;
        }
        double v = 0.34 + rng.nextDouble() * 0.52;
        double normHeight = (v - 0.34) / 0.52;
        double halfWidth = relax * (0.14 + 0.34 * normHeight);
        double u = 0.5 + (rng.nextDouble() * 2.0 - 1.0) * halfWidth;
        faceTriU = MathHelper.clamp_double(u, 0.14, 0.86);
        faceTriV = MathHelper.clamp_double(v, 0.28, 0.88);
    }

    private Vec3 getTriangleFacePoint(BlockPos pos, EnumFacing face) {
        double x = pos.getX() + 0.5;
        double y = pos.getY() + 0.5;
        double z = pos.getZ() + 0.5;
        switch (face) {
            case NORTH:
                return new Vec3(pos.getX() + faceTriU, pos.getY() + faceTriV, pos.getZ());
            case SOUTH:
                return new Vec3(pos.getX() + faceTriU, pos.getY() + faceTriV, pos.getZ() + 1.0);
            case WEST:
                return new Vec3(pos.getX(), pos.getY() + faceTriV, pos.getZ() + faceTriU);
            case EAST:
                return new Vec3(pos.getX() + 1.0, pos.getY() + faceTriV, pos.getZ() + faceTriU);
            case UP:
                return new Vec3(pos.getX() + faceTriU, pos.getY() + 1.0, pos.getZ() + faceTriV);
            default:
                return new Vec3(x + face.getFrontOffsetX() * 0.5, y + face.getFrontOffsetY() * 0.5, z + face.getFrontOffsetZ() * 0.5);
        }
    }

    private float[] getRotationsTo(Vec3 target) {
        double dx = target.xCoord - mc.thePlayer.posX;
        double dy = target.yCoord - (mc.thePlayer.posY + mc.thePlayer.getEyeHeight());
        double dz = target.zCoord - mc.thePlayer.posZ;
        double horiz = Math.hypot(dx, dz);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, horiz));
        return new float[]{yaw, MathHelper.clamp_float(pitch, -90.0f, 90.0f)};
    }
}
