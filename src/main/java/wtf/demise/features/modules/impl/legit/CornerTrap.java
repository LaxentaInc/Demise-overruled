package wtf.demise.features.modules.impl.legit;

import net.minecraft.block.Block;
import net.minecraft.block.BlockAir;
import net.minecraft.block.BlockContainer;
import net.minecraft.block.BlockFalling;
import net.minecraft.block.BlockLiquid;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.Item;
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
import wtf.demise.events.impl.player.MoveInputEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.SliderValue;
import wtf.demise.utils.misc.ChatUtils;
import wtf.demise.utils.player.PlayerUtils;
import wtf.demise.utils.player.rotation.RotationUtils;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

@ModuleInfo(name = "CornerTrap", description = "Momentum-predicted lava-first obsidian trap for walled and cornered opponents.")
public class CornerTrap extends Module {
    private final SliderValue range = new SliderValue("Range", 4.5f, 3.0f, 5.0f, 0.1f, this);
    private final SliderValue turnSpeed = new SliderValue("Turn speed", 55.0f, 25.0f, 110.0f, 5.0f, this);
    private final SliderValue stepDelayMs = new SliderValue("Step delay (ms)", 165.0f, 50.0f, 300.0f, 5.0f, this);
    private final SliderValue pourCooldownMs = new SliderValue("Pour cooldown (ms)", 5000.0f, 1500.0f, 10000.0f, 250.0f, this);
    private final BoolValue predictMomentum = new BoolValue("Predict momentum", true, this);
    private final BoolValue sealFlatWall = new BoolValue("Seal flat wall", true, this);
    private final BoolValue jumpOnPour = new BoolValue("Jump on pour", true, this);
    private final BoolValue teamCheck = new BoolValue("Team check", false, this);
    private final BoolValue switchBack = new BoolValue("Switch back", true, this);
    private final BoolValue debug = new BoolValue("Debug", false, this);

    private enum Stage {
        IDLE,
        POUR_LAVA,
        SEAL_BLOCK,
        POUR_WATER,
        FINISH
    }

    private static class PlaceTarget {
        final BlockPos support;
        final EnumFacing facing;

        PlaceTarget(BlockPos support, EnumFacing facing) {
            this.support = support;
            this.facing = facing;
        }
    }

    private Stage stage = Stage.IDLE;
    private EntityPlayer lockedTarget = null;
    private BlockPos trapFeet = null;
    private BlockPos singleBlockGoal = null;
    private int savedSlot = -1;
    private long nextActionAt = 0L;
    private long startedAt = 0L;
    private long slotSwitchedAt = 0L;
    private long lastDebugAt = 0L;
    private final Map<Integer, Long> pourCooldowns = new HashMap<>();
    private final Map<BlockPos, Long> cellCooldowns = new HashMap<>();

    public boolean isTrapping() {
        return isEnabled() && stage != Stage.IDLE;
    }

    @Override
    public void onDisable() {
        finishTrap();
        pourCooldowns.clear();
        cellCooldowns.clear();
    }

    @EventTarget
    public void onWorldChange(WorldChangeEvent e) {
        finishTrap();
        pourCooldowns.clear();
        cellCooldowns.clear();
    }

    @EventTarget
    public void onMoveInput(MoveInputEvent e) {
        if (!isTrapping() || lockedTarget == null || mc.thePlayer == null) {
            return;
        }
        double dist = mc.thePlayer.getDistanceToEntity(lockedTarget);
        if (dist < 1.8) {
            e.setForward(0.0f);
            e.setStrafe(0.0f);
        }
        if (jumpOnPour.get() && (stage == Stage.POUR_LAVA || stage == Stage.POUR_WATER) && mc.thePlayer.onGround) {
            e.setJumping(true);
        }
    }

    @EventTarget
    public void onMotion(MotionEvent e) {
        if (e.isPost()) {
            return;
        }

        if (mc.thePlayer == null || mc.theWorld == null || mc.playerController == null || mc.currentScreen != null) {
            if (isTrapping()) {
                finishTrap();
            }
            return;
        }

        long now = System.currentTimeMillis();
        pruneCellCooldowns(now);

        if (stage == Stage.IDLE) {
            tryStartTrap(now);
            return;
        }

        if (lockedTarget == null || lockedTarget.isDead || now - startedAt > 1600L) {
            finishTrap();
            return;
        }

        KeyBinding.setKeyBindState(mc.gameSettings.keyBindAttack.getKeyCode(), false);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindUseItem.getKeyCode(), false);

        switch (stage) {
            case POUR_LAVA:
                handlePour(now, Items.lava_bucket);
                break;
            case SEAL_BLOCK:
                handleSealBlock(now);
                break;
            case POUR_WATER:
                handlePour(now, Items.water_bucket);
                break;
            case FINISH:
                if (now >= nextActionAt) {
                    finishTrap();
                }
                break;
            default:
                finishTrap();
                break;
        }
    }

    private void pruneCellCooldowns(long now) {
        Iterator<Map.Entry<BlockPos, Long>> it = cellCooldowns.entrySet().iterator();
        while (it.hasNext()) {
            if (now >= it.next().getValue()) {
                it.remove();
            }
        }
    }

    private void logDebug(long now, String msg) {
        if (debug.get() && now - lastDebugAt >= 700L) {
            lastDebugAt = now;
            ChatUtils.sendMessageClient("[CornerTrap] " + msg);
        }
    }

    private double getOneWayLatencyTicks() {
        if (mc.getNetHandler() == null || mc.thePlayer == null) {
            return 2.0;
        }
        NetworkPlayerInfo info = mc.getNetHandler().getPlayerInfo(mc.thePlayer.getUniqueID());
        int ping = (info != null && info.getResponseTime() > 0) ? info.getResponseTime() : 150;
        return MathHelper.clamp_double((ping * 0.5) / 50.0, 1.0, 3.5);
    }

    private BlockPos getPredictedFeet(EntityPlayer target) {
        double predX = target.posX;
        double predZ = target.posZ;
        if (predictMomentum.get()) {
            double lead = getOneWayLatencyTicks();
            predX += (target.posX - target.lastTickPosX) * lead;
            predZ += (target.posZ - target.lastTickPosZ) * lead;
        }
        return new BlockPos(predX, Math.floor(target.posY + 0.1), predZ);
    }

    private void tryStartTrap(long now) {
        int lavaSlot = findHotbarItem(Items.lava_bucket);
        int waterSlot = findHotbarItem(Items.water_bucket);
        if (lavaSlot == -1 || waterSlot == -1) {
            return;
        }

        EntityPlayer candidate = PlayerUtils.getTarget(range.get() + 0.6f, teamCheck.get());
        if (candidate == null || candidate.isDead || candidate.isInLava()) {
            return;
        }

        Long pourCd = pourCooldowns.get(candidate.getEntityId());
        if (pourCd != null && now < pourCd) {
            return;
        }

        BlockPos predFeet = getPredictedFeet(candidate);
        if (!isReplaceable(predFeet) || !isReplaceable(predFeet.up())) {
            return;
        }

        int wallSides = countSolidSides(predFeet.up());
        if (wallSides < 1) {
            return;
        }

        // lava-first requires a valid vertical wall at y+1 AND y+2 so water can drop straight over lava
        if (findWallAnchorFor(predFeet.up()) == null || findWallAnchorFor(predFeet.up(2)) == null) {
            return;
        }

        savedSlot = mc.thePlayer.inventory.currentItem;
        lockedTarget = candidate;
        trapFeet = predFeet;
        startedAt = now;
        nextActionAt = now;
        slotSwitchedAt = 0L;
        pourCooldowns.put(candidate.getEntityId(), now + (long) pourCooldownMs.get());
        stage = Stage.POUR_LAVA;
        logDebug(now, "LAVA-FIRST on " + candidate.getName() + " walls=" + wallSides + " pos=" + predFeet);
    }

    private BlockPos pickSealBlock(BlockPos feet, EntityPlayer target) {
        EnumFacing[] dirs = {EnumFacing.NORTH, EnumFacing.SOUTH, EnumFacing.EAST, EnumFacing.WEST};
        double wallPushX = 0.0;
        double wallPushZ = 0.0;
        for (EnumFacing dir : dirs) {
            if (isSolidBlock(feet.up().offset(dir))) {
                wallPushX -= dir.getFrontOffsetX();
                wallPushZ -= dir.getFrontOffsetZ();
            }
        }

        double velX = target.posX - target.lastTickPosX;
        double velZ = target.posZ - target.lastTickPosZ;
        double escapeX = velX * 4.0 + wallPushX;
        double escapeZ = velZ * 4.0 + wallPushZ;

        BlockPos best = null;
        double bestScore = -9999.0;
        for (EnumFacing dir : dirs) {
            // place at y+0 in front/escape path so we never block our own y+2 water raycast
            BlockPos pos = feet.offset(dir);
            if (isSolidBlock(pos) || !isReplaceable(pos) || cellCooldowns.containsKey(pos)) {
                continue;
            }
            if (intersectsPlayer(pos, target) || intersectsPlayer(pos, mc.thePlayer)) {
                continue;
            }
            if (findVisiblePlacementFor(pos) == null) {
                continue;
            }
            double dot = dir.getFrontOffsetX() * escapeX + dir.getFrontOffsetZ() * escapeZ;
            if (dot > bestScore) {
                bestScore = dot;
                best = pos;
            }
        }
        return best;
    }

    private boolean intersectsPlayer(BlockPos pos, EntityPlayer player) {
        if (player == null) {
            return false;
        }
        AxisAlignedBB blockBox = new AxisAlignedBB(pos.getX(), pos.getY(), pos.getZ(), pos.getX() + 1.0, pos.getY() + 1.0, pos.getZ() + 1.0);
        return player.getEntityBoundingBox().intersectsWith(blockBox);
    }

    private void handleSealBlock(long now) {
        int blockSlot = findSolidBlockSlot();
        if (blockSlot == -1 || singleBlockGoal == null || !isReplaceable(singleBlockGoal) || intersectsPlayer(singleBlockGoal, lockedTarget)) {
            stage = Stage.POUR_WATER;
            nextActionAt = now + 45L;
            return;
        }

        PlaceTarget pt = findVisiblePlacementFor(singleBlockGoal);
        if (pt == null) {
            stage = Stage.POUR_WATER;
            nextActionAt = now + 45L;
            return;
        }

        if (mc.thePlayer.inventory.currentItem != blockSlot) {
            mc.thePlayer.inventory.currentItem = blockSlot;
            mc.playerController.syncCurrentPlayItem();
            slotSwitchedAt = now;
        }

        float[] rot = RotationUtils.getRotations(getFaceCenter(pt.support, pt.facing));
        boolean aimed = rotateSmoothly(rot[0], rot[1]);

        if (aimed && now >= nextActionAt && now - slotSwitchedAt >= 65L) {
            MovingObjectPosition mop = rayTraceBlocks(mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch, range.get());
            if (mop != null && mop.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK) {
                BlockPos placedAt = mop.getBlockPos().offset(mop.sideHit);
                if (mop.getBlockPos().equals(pt.support) || placedAt.equals(singleBlockGoal)) {
                    ItemStack stack = mc.thePlayer.inventory.getStackInSlot(blockSlot);
                    if (stack != null) {
                        mc.playerController.onPlayerRightClick(mc.thePlayer, mc.theWorld, stack, mop.getBlockPos(), mop.sideHit, mop.hitVec);
                        mc.thePlayer.swingItem();
                        cellCooldowns.put(singleBlockGoal, now + 1500L);
                    }
                    stage = Stage.POUR_WATER;
                    nextActionAt = now + 65L;
                }
            }
        }
    }

    private void handlePour(long now, Item bucketItem) {
        int slot = findHotbarItem(bucketItem);
        if (slot == -1 || trapFeet == null || lockedTarget == null) {
            stage = Stage.FINISH;
            nextActionAt = now + 90L;
            return;
        }

        BlockPos pourAir = (bucketItem == Items.lava_bucket) ? trapFeet.up() : trapFeet.up(2);
        PlaceTarget pt = findWallAnchorFor(pourAir);
        if (pt == null) {
            stage = Stage.FINISH;
            nextActionAt = now + 90L;
            return;
        }

        if (mc.thePlayer.inventory.currentItem != slot) {
            mc.thePlayer.inventory.currentItem = slot;
            mc.playerController.syncCurrentPlayItem();
            slotSwitchedAt = now;
        }

        float[] rot = RotationUtils.getRotations(getFaceCenter(pt.support, pt.facing));
        boolean aimed = rotateSmoothly(rot[0], rot[1]);

        if (aimed && now >= nextActionAt && now - slotSwitchedAt >= 65L) {
            MovingObjectPosition mop = rayTraceBlocks(mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch, range.get());
            if (mop == null || mop.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK) {
                return;
            }
            BlockPos landPos = mop.getBlockPos().offset(mop.sideHit);
            if (!landPos.equals(pourAir)) {
                if (now - nextActionAt > 200L) {
                    finishTrap();
                }
                return;
            }

            ItemStack stack = mc.thePlayer.inventory.getStackInSlot(slot);
            if (stack != null) {
                mc.playerController.sendUseItem(mc.thePlayer, mc.theWorld, stack);
                mc.thePlayer.swingItem();
            }

            if (bucketItem == Items.lava_bucket) {
                // after lava lands and slows them, seal 1 predicted escape block on flat walls before pouring water
                int wallSides = countSolidSides(trapFeet.up());
                BlockPos seal = (sealFlatWall.get() && wallSides < 2 && findSolidBlockSlot() != -1)
                        ? pickSealBlock(trapFeet, lockedTarget)
                        : null;
                if (seal != null) {
                    singleBlockGoal = seal;
                    stage = Stage.SEAL_BLOCK;
                    nextActionAt = now + 70L;
                } else {
                    stage = Stage.POUR_WATER;
                    nextActionAt = now + (long) stepDelayMs.get();
                }
            } else {
                stage = Stage.FINISH;
                nextActionAt = now + ThreadLocalRandom.current().nextLong(120L, 175L);
            }
        }
    }

    private MovingObjectPosition rayTraceBlocks(float yaw, float pitch, double reach) {
        Vec3 eyes = mc.thePlayer.getPositionEyes(1.0f);
        float f = MathHelper.cos(-yaw * 0.017453292f - (float) Math.PI);
        float f1 = MathHelper.sin(-yaw * 0.017453292f - (float) Math.PI);
        float f2 = -MathHelper.cos(-pitch * 0.017453292f);
        float f3 = MathHelper.sin(-pitch * 0.017453292f);
        Vec3 look = new Vec3(f1 * f2, f3, f * f2);
        Vec3 end = eyes.addVector(look.xCoord * reach, look.yCoord * reach, look.zCoord * reach);
        return mc.theWorld.rayTraceBlocks(eyes, end, false, false, true);
    }

    private Vec3 getFaceCenter(BlockPos pos, EnumFacing facing) {
        return new Vec3(
                pos.getX() + 0.5 + facing.getFrontOffsetX() * 0.48,
                pos.getY() + 0.5 + facing.getFrontOffsetY() * 0.48,
                pos.getZ() + 0.5 + facing.getFrontOffsetZ() * 0.48
        );
    }

    private PlaceTarget findVisiblePlacementFor(BlockPos airPos) {
        EnumFacing[] order = {
                EnumFacing.NORTH, EnumFacing.SOUTH, EnumFacing.EAST, EnumFacing.WEST, EnumFacing.DOWN, EnumFacing.UP
        };
        double maxDistSq = range.get() * range.get();
        for (EnumFacing offsetDir : order) {
            BlockPos neighbor = airPos.offset(offsetDir);
            if (isSolidBlock(neighbor)) {
                double dSq = mc.thePlayer.getDistanceSq(neighbor.getX() + 0.5, neighbor.getY() + 0.5, neighbor.getZ() + 0.5);
                if (dSq <= maxDistSq) {
                    EnumFacing face = offsetDir.getOpposite();
                    float[] rot = RotationUtils.getRotations(getFaceCenter(neighbor, face));
                    MovingObjectPosition mop = rayTraceBlocks(rot[0], rot[1], range.get());
                    if (mop != null && mop.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK
                            && mop.getBlockPos().equals(neighbor) && mop.sideHit == face) {
                        return new PlaceTarget(neighbor, face);
                    }
                }
            }
        }
        return null;
    }

    private PlaceTarget findWallAnchorFor(BlockPos airPos) {
        EnumFacing[] order = {
                EnumFacing.NORTH, EnumFacing.SOUTH, EnumFacing.EAST, EnumFacing.WEST
        };
        double maxDistSq = range.get() * range.get();
        for (EnumFacing offsetDir : order) {
            BlockPos neighbor = airPos.offset(offsetDir);
            if (isSolidBlock(neighbor)) {
                double dSq = mc.thePlayer.getDistanceSq(neighbor.getX() + 0.5, neighbor.getY() + 0.5, neighbor.getZ() + 0.5);
                if (dSq <= maxDistSq) {
                    EnumFacing face = offsetDir.getOpposite();
                    float[] rot = RotationUtils.getRotations(getFaceCenter(neighbor, face));
                    MovingObjectPosition mop = rayTraceBlocks(rot[0], rot[1], range.get());
                    if (mop != null && mop.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK
                            && mop.getBlockPos().equals(neighbor) && mop.sideHit == face) {
                        return new PlaceTarget(neighbor, face);
                    }
                }
            }
        }
        return null;
    }

    private boolean rotateSmoothly(float targetYaw, float targetPitch) {
        float curYaw = mc.thePlayer.rotationYaw;
        float curPitch = mc.thePlayer.rotationPitch;

        float yawDiff = MathHelper.wrapAngleTo180_float(targetYaw - curYaw);
        float pitchDiff = targetPitch - curPitch;
        float maxYawStep = turnSpeed.get();
        float maxPitchStep = maxYawStep * 0.75f;

        double frac = 0.62 * ThreadLocalRandom.current().nextDouble(0.92, 1.08);
        float yawMag = Math.min(maxYawStep, Math.max(Math.min(Math.abs(yawDiff), 12.0f), (float) (Math.abs(yawDiff) * frac)));
        float pitchMag = Math.min(maxPitchStep, Math.max(Math.min(Math.abs(pitchDiff), 10.0f), (float) (Math.abs(pitchDiff) * frac)));

        float nextYaw = curYaw + Math.copySign(yawMag, yawDiff);
        float nextPitch = MathHelper.clamp_float(curPitch + Math.copySign(pitchMag, pitchDiff), -90.0f, 90.0f);

        float sens = mc.gameSettings.mouseSensitivity * 0.6f + 0.2f;
        float gcd = sens * sens * sens * 1.2f;
        if (gcd > 0.0f) {
            nextYaw = curYaw + Math.round((nextYaw - curYaw) / gcd) * gcd;
            nextPitch = MathHelper.clamp_float(curPitch + Math.round((nextPitch - curPitch) / gcd) * gcd, -90.0f, 90.0f);
        }

        mc.thePlayer.rotationYaw = nextYaw;
        mc.thePlayer.rotationPitch = nextPitch;

        return Math.abs(MathHelper.wrapAngleTo180_float(targetYaw - nextYaw)) <= 5.0f
                && Math.abs(targetPitch - nextPitch) <= 5.0f;
    }

    private int countSolidSides(BlockPos pos) {
        int blocked = 0;
        EnumFacing[] dirs = {EnumFacing.NORTH, EnumFacing.SOUTH, EnumFacing.EAST, EnumFacing.WEST};
        for (EnumFacing dir : dirs) {
            if (isSolidBlock(pos.offset(dir))) {
                blocked++;
            }
        }
        return blocked;
    }

    private boolean isSolidBlock(BlockPos pos) {
        Block block = mc.theWorld.getBlockState(pos).getBlock();
        return !(block instanceof BlockAir) && !(block instanceof BlockLiquid) && block.getMaterial().isSolid();
    }

    private boolean isReplaceable(BlockPos pos) {
        Block block = mc.theWorld.getBlockState(pos).getBlock();
        return block instanceof BlockAir || block.isReplaceable(mc.theWorld, pos);
    }

    private int findSolidBlockSlot() {
        for (int i = 0; i < 9; i++) {
            ItemStack stack = mc.thePlayer.inventory.getStackInSlot(i);
            if (stack != null && stack.getItem() instanceof ItemBlock itemBlock) {
                Block block = itemBlock.getBlock();
                if (block != null && block.isFullCube() && !(block instanceof BlockContainer) && !(block instanceof BlockFalling)) {
                    return i;
                }
            }
        }
        return -1;
    }

    private int findHotbarItem(Item item) {
        if (item == null || mc.thePlayer == null) {
            return -1;
        }
        for (int i = 0; i < 9; i++) {
            ItemStack stack = mc.thePlayer.inventory.getStackInSlot(i);
            if (stack != null && stack.getItem() == item) {
                return i;
            }
        }
        return -1;
    }

    private void finishTrap() {
        if (switchBack.get() && savedSlot != -1 && mc.thePlayer != null && mc.thePlayer.inventory.currentItem != savedSlot) {
            mc.thePlayer.inventory.currentItem = savedSlot;
            mc.playerController.syncCurrentPlayItem();
        }
        stage = Stage.IDLE;
        lockedTarget = null;
        trapFeet = null;
        singleBlockGoal = null;
        savedSlot = -1;
        nextActionAt = 0L;
        startedAt = 0L;
        slotSwitchedAt = 0L;
    }
}
