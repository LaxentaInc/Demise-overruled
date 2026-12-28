package wtf.demise.features.modules.impl.legit;

import net.minecraft.block.Block;
import net.minecraft.block.BlockAir;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.misc.WorldChangeEvent;
import wtf.demise.events.impl.player.MotionEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.SliderValue;
import wtf.demise.utils.player.InventoryUtils;
import wtf.demise.utils.player.PlayerUtils;
import wtf.demise.utils.player.rotation.RotationUtils;

@ModuleInfo(name = "AutoClutch", description = "Clutches on nearby blocks when falling over the void without hijacking your movement.")
public class AutoClutch extends Module {
    private final SliderValue turnSpeed = new SliderValue("Turn speed", 75.0f, 20.0f, 180.0f, 5.0f, this);
    private final SliderValue reach = new SliderValue("Reach", 4.4f, 3.0f, 4.5f, 0.1f, this);
    private final SliderValue minFallDistance = new SliderValue("Min fall distance", 0.2f, 0.05f, 2.5f, 0.05f, this);
    private final SliderValue minDrop = new SliderValue("Min drop distance", 2.5f, 1.5f, 8.0f, 0.5f, this);
    private final SliderValue maxBlocks = new SliderValue("Max blocks", 3.0f, 1.0f, 6.0f, 1.0f, this);
    private final SliderValue placeDelayMs = new SliderValue("Place delay (ms)", 30.0f, 0.0f, 200.0f, 5.0f, this);
    private final BoolValue voidOnly = new BoolValue("Void only", true, this);
    private final BoolValue autoSwitch = new BoolValue("Auto switch", true, this);
    private final BoolValue switchBack = new BoolValue("Switch back", true, this, autoSwitch::get);
    private final BoolValue gcdFix = new BoolValue("Mouse GCD fix", true, this);

    private ClutchTarget lockedTarget = null;
    private int savedSlot = -1;
    private int placedThisFall = 0;
    private long lastPlaceTime = 0L;
    private boolean clutching = false;

    public boolean isClutching() {
        return isEnabled() && clutching;
    }

    @Override
    public void onDisable() {
        resetClutchState();
    }

    @EventTarget
    public void onWorldChange(WorldChangeEvent e) {
        resetClutchState();
    }

    @EventTarget
    public void onMotion(MotionEvent e) {
        if (e.isPost()) {
            return;
        }

        if (mc.thePlayer == null || mc.theWorld == null || mc.playerController == null || mc.currentScreen != null) {
            resetClutchState();
            return;
        }

        if (mc.thePlayer.onGround || mc.thePlayer.isOnLadder() || mc.thePlayer.isInWater()
                || mc.thePlayer.isInLava() || mc.thePlayer.capabilities.isFlying) {
            resetClutchState();
            return;
        }

        if (placedThisFall >= (int) maxBlocks.get() || (clutching && hasSupportUnderFeet())) {
            finishClutchAndLeave();
            return;
        }

        if (mc.thePlayer.motionY >= -0.06 || mc.thePlayer.fallDistance < minFallDistance.get()) {
            if (clutching) {
                finishClutchAndLeave();
            }
            return;
        }

        boolean overVoid = PlayerUtils.overVoid();
        boolean inDanger = overVoid || (!voidOnly.get() && isDropDeepEnough());
        if (!inDanger) {
            if (clutching) {
                finishClutchAndLeave();
            }
            return;
        }

        int blockSlot = findHotbarBlockSlot();
        if (blockSlot < 0 || (!autoSwitch.get() && mc.thePlayer.inventory.currentItem != blockSlot)) {
            finishClutchAndLeave();
            return;
        }

        // keep the locked target while it is still valid so the camera never thrashes between blocks
        if (lockedTarget != null && !isTargetStillValid(lockedTarget)) {
            lockedTarget = null;
        }
        if (lockedTarget == null) {
            lockedTarget = findBestClutchTarget();
        }
        if (lockedTarget == null) {
            return;
        }

        // refresh aim angles to the locked block face as the player falls
        float[] targetRot = RotationUtils.getRotations(RotationUtils.getVec3(lockedTarget.supportPos, lockedTarget.face));
        clutching = true;

        // wait for clutchtimer to restore 1.0x tick rate before rotating or placing
        if (mc.timer.timerSpeed < 0.99f) {
            return;
        }

        applySmoothCameraSnap(targetRot[0], targetRot[1]);

        if (lastPlaceTime != 0L && System.currentTimeMillis() - lastPlaceTime < (long) placeDelayMs.get()) {
            return;
        }

        float[] activeRot = new float[]{mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch};

        MovingObjectPosition ray = RotationUtils.rayTraceSafe(activeRot, reach.get(), 1.0f);
        if (ray == null || ray.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK || ray.sideHit == EnumFacing.DOWN) {
            return;
        }

        BlockPos placedPos = ray.getBlockPos().offset(ray.sideHit);
        if (!(mc.theWorld.getBlockState(placedPos).getBlock() instanceof BlockAir) || intersectsPlayer(placedPos)) {
            return;
        }

        if (autoSwitch.get() && mc.thePlayer.inventory.currentItem != blockSlot) {
            if (savedSlot == -1) {
                savedSlot = mc.thePlayer.inventory.currentItem;
            }
            mc.thePlayer.inventory.currentItem = blockSlot;
        }

        ItemStack held = mc.thePlayer.getHeldItem();
        if (held == null || !(held.getItem() instanceof ItemBlock)) {
            return;
        }

        if (mc.playerController.onPlayerRightClick(mc.thePlayer, mc.theWorld, held, ray.getBlockPos(), ray.sideHit, ray.hitVec)) {
            mc.thePlayer.swingItem();
            placedThisFall++;
            lastPlaceTime = System.currentTimeMillis();
            // clear lock after placing so the next block (if needed) picks the newly placed support
            lockedTarget = null;
        }
    }

    private boolean isTargetStillValid(ClutchTarget target) {
        if (!(mc.theWorld.getBlockState(target.placePos).getBlock() instanceof BlockAir) || intersectsPlayer(target.placePos)) {
            return false;
        }
        Block supportBlock = mc.theWorld.getBlockState(target.supportPos).getBlock();
        if (supportBlock instanceof BlockAir || supportBlock.getMaterial().isReplaceable() || !supportBlock.isCollidable()) {
            return false;
        }
        Vec3 hitVec = RotationUtils.getVec3(target.supportPos, target.face);
        if (mc.thePlayer.getPositionEyes(1.0f).distanceTo(hitVec) > reach.get()) {
            return false;
        }
        float[] rot = RotationUtils.getRotations(hitVec);
        MovingObjectPosition ray = RotationUtils.rayTraceSafe(rot, reach.get(), 1.0f);
        return ray != null
                && ray.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK
                && ray.getBlockPos().equals(target.supportPos)
                && ray.sideHit == target.face;
    }

    private ClutchTarget findBestClutchTarget() {
        double predX = mc.thePlayer.posX + mc.thePlayer.motionX;
        double predY = mc.thePlayer.posY + mc.thePlayer.motionY * 0.5;
        double predZ = mc.thePlayer.posZ + mc.thePlayer.motionZ;

        int baseX = MathHelper.floor_double(predX);
        int baseY = MathHelper.floor_double(predY);
        int baseZ = MathHelper.floor_double(predZ);

        Vec3 eyes = mc.thePlayer.getPositionEyes(1.0f);
        double maxReachSq = reach.get() * reach.get();

        ClutchTarget best = null;
        double bestScore = Double.MAX_VALUE;

        // scan a compact region around and below feet (down to 3 blocks) so thin strips below are caught
        for (int dy = -3; dy <= 0; dy++) {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    BlockPos placePos = new BlockPos(baseX + dx, baseY + dy, baseZ + dz);
                    if (!(mc.theWorld.getBlockState(placePos).getBlock() instanceof BlockAir)) {
                        continue;
                    }
                    if (intersectsPlayer(placePos)) {
                        continue;
                    }

                    for (EnumFacing face : EnumFacing.values()) {
                        if (face == EnumFacing.DOWN && placePos.getY() >= baseY) {
                            continue;
                        }

                        BlockPos supportPos = placePos.offset(face.getOpposite());
                        Block supportBlock = mc.theWorld.getBlockState(supportPos).getBlock();
                        if (supportBlock instanceof BlockAir || supportBlock.getMaterial().isReplaceable() || !supportBlock.isCollidable()) {
                            continue;
                        }

                        Vec3 hitVec = RotationUtils.getVec3(supportPos, face);
                        if (eyes.squareDistanceTo(hitVec) > maxReachSq) {
                            continue;
                        }

                        float[] rot = RotationUtils.getRotations(hitVec);
                        MovingObjectPosition ray = RotationUtils.rayTraceSafe(rot, reach.get(), 1.0f);
                        if (ray == null || ray.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK
                                || !ray.getBlockPos().equals(supportPos) || ray.sideHit != face) {
                            continue;
                        }

                        double horizDist = Math.hypot(placePos.getX() + 0.5 - predX, placePos.getZ() + 0.5 - predZ);
                        double vertDist = Math.abs((placePos.getY() + 1.0) - predY);
                        float[] baseRot = new float[]{mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch};
                        float angleCost = RotationUtils.getRotationDifference(baseRot, rot);

                        double score = horizDist * 30.0 + vertDist * 20.0 + angleCost * 0.25;
                        if (score < bestScore) {
                            bestScore = score;
                            best = new ClutchTarget(placePos, supportPos, face);
                        }
                    }
                }
            }
        }

        return best;
    }

    private void applySmoothCameraSnap(float targetYaw, float targetPitch) {
        float yawDiff = RotationUtils.getAngleDifference(targetYaw, mc.thePlayer.rotationYaw);
        float pitchDiff = targetPitch - mc.thePlayer.rotationPitch;
        float totalDiff = (float) Math.hypot(yawDiff, pitchDiff);

        if (totalDiff < 0.25f) {
            return;
        }

        float stepLimit = Math.min(totalDiff, turnSpeed.get());
        float scale = stepLimit / totalDiff;
        float yawStep = yawDiff * scale;
        float pitchStep = pitchDiff * scale;

        if (gcdFix.get()) {
            float f = mc.gameSettings.mouseSensitivity * 0.6f + 0.2f;
            float gcd = f * f * f * 8.0f * 0.15f;
            if (gcd > 0.0f) {
                yawStep = Math.round(yawStep / gcd) * gcd;
                pitchStep = Math.round(pitchStep / gcd) * gcd;
            }
        }

        mc.thePlayer.rotationYaw += yawStep;
        mc.thePlayer.rotationPitch = MathHelper.clamp_float(mc.thePlayer.rotationPitch + pitchStep, -90.0f, 90.0f);
    }

    private boolean hasSupportUnderFeet() {
        BlockPos under = new BlockPos(mc.thePlayer.posX, mc.thePlayer.posY - 1.0, mc.thePlayer.posZ);
        Block block = mc.theWorld.getBlockState(under).getBlock();
        return !(block instanceof BlockAir) && !block.getMaterial().isReplaceable();
    }

    private boolean isDropDeepEnough() {
        int startY = MathHelper.floor_double(mc.thePlayer.posY);
        int targetY = Math.max(0, startY - (int) Math.ceil(minDrop.get()));
        for (int y = startY; y >= targetY; y--) {
            BlockPos pos = new BlockPos(mc.thePlayer.posX, y, mc.thePlayer.posZ);
            if (!(mc.theWorld.getBlockState(pos).getBlock() instanceof BlockAir)) {
                return false;
            }
        }
        return true;
    }

    private boolean intersectsPlayer(BlockPos pos) {
        AxisAlignedBB blockBox = new AxisAlignedBB(
                pos.getX(), pos.getY(), pos.getZ(),
                pos.getX() + 1.0, pos.getY() + 1.0, pos.getZ() + 1.0
        );
        return mc.thePlayer.getEntityBoundingBox().intersectsWith(blockBox);
    }

    private int findHotbarBlockSlot() {
        ItemStack held = mc.thePlayer.getHeldItem();
        if (held != null && held.getItem() instanceof ItemBlock && InventoryUtils.isGoodBlockStack(held)) {
            return mc.thePlayer.inventory.currentItem;
        }
        for (int i = 0; i < 9; i++) {
            ItemStack stack = mc.thePlayer.inventory.getStackInSlot(i);
            if (stack != null && stack.getItem() instanceof ItemBlock && InventoryUtils.isGoodBlockStack(stack)) {
                return i;
            }
        }
        return -1;
    }

    private void finishClutchAndLeave() {
        clutching = false;
        lockedTarget = null;
        if (savedSlot != -1 && switchBack.get() && mc.thePlayer != null) {
            mc.thePlayer.inventory.currentItem = savedSlot;
            savedSlot = -1;
        }
    }

    private void resetClutchState() {
        finishClutchAndLeave();
        placedThisFall = 0;
        lastPlaceTime = 0L;
    }

    private static final class ClutchTarget {
        private final BlockPos placePos;
        private final BlockPos supportPos;
        private final EnumFacing face;

        private ClutchTarget(BlockPos placePos, BlockPos supportPos, EnumFacing face) {
            this.placePos = placePos;
            this.supportPos = supportPos;
            this.face = face;
        }
    }
}
