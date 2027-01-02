package wtf.demise.features.modules.impl.legit;

import net.minecraft.block.Block;
import net.minecraft.block.BlockAir;
import net.minecraft.block.BlockContainer;
import net.minecraft.block.BlockFalling;
import net.minecraft.block.BlockLiquid;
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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

@ModuleInfo(name = "CornerTrap", description = "Incrementally boxes opponents near walls/corners while fighting, then obsidian-traps them.")
public class CornerTrap extends Module {
    private final SliderValue range = new SliderValue("Range", 4.5f, 3.0f, 5.0f, 0.1f, this);
    private final SliderValue turnSpeed = new SliderValue("Turn speed", 55.0f, 25.0f, 110.0f, 5.0f, this);
    private final SliderValue stepDelayMs = new SliderValue("Step delay (ms)", 85.0f, 30.0f, 250.0f, 5.0f, this);
    private final SliderValue boxStepCooldownMs = new SliderValue("Box step cooldown (ms)", 360.0f, 120.0f, 800.0f, 20.0f, this);
    private final SliderValue pourCooldownMs = new SliderValue("Pour cooldown (ms)", 5000.0f, 1500.0f, 10000.0f, 250.0f, this);
    private final BoolValue jumpOnPour = new BoolValue("Jump on pour", true, this);
    private final BoolValue teamCheck = new BoolValue("Team check", false, this);
    private final BoolValue switchBack = new BoolValue("Switch back", true, this);
    private final BoolValue debug = new BoolValue("Debug", false, this);

    private enum Stage {
        IDLE,
        PLACE_ONE_BLOCK,
        POUR_1,
        POUR_2,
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
    private boolean lavaFirst = true;
    private int savedSlot = -1;
    private long nextActionAt = 0L;
    private long startedAt = 0L;
    private long slotSwitchedAt = 0L;
    private long nextBoxAllowedAt = 0L;
    private long lastDebugAt = 0L;
    private final Map<Integer, Long> pourCooldowns = new HashMap<>();
    // remember cells we placed or failed on so we never spam-replace broken blocks or fight hitboxes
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
        nextBoxAllowedAt = 0L;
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
        if (jumpOnPour.get() && (stage == Stage.POUR_1 || stage == Stage.POUR_2) && mc.thePlayer.onGround) {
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
            tryStartStep(now);
            return;
        }

        long maxMs = (stage == Stage.PLACE_ONE_BLOCK) ? 450L : 1400L;
        if (lockedTarget == null || lockedTarget.isDead || now - startedAt > maxMs) {
            if (singleBlockGoal != null) {
                cellCooldowns.put(singleBlockGoal, now + 500L);
            }
            finishTrap();
            return;
        }

        KeyBinding.setKeyBindState(mc.gameSettings.keyBindAttack.getKeyCode(), false);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindUseItem.getKeyCode(), false);

        switch (stage) {
            case PLACE_ONE_BLOCK:
                handleSingleBlock(now);
                break;
            case POUR_1:
                handlePour(now, Items.lava_bucket, Stage.POUR_2);
                break;
            case POUR_2:
                handlePour(now, Items.water_bucket, Stage.FINISH);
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

    private void tryStartStep(long now) {
        // search slightly wider than block reach so we can start boxing from full 4.5-block placement distance
        EntityPlayer candidate = PlayerUtils.getTarget(range.get() + 0.6f, teamCheck.get());
        if (candidate == null || candidate.isDead || candidate.isInLava()) {
            return;
        }

        BlockPos feet = new BlockPos(candidate.posX, Math.floor(candidate.posY + 0.1), candidate.posZ);
        if (!isReplaceable(feet) || !isReplaceable(feet.up())) {
            return;
        }

        int solidAroundHead = countSolidSides(feet.up());
        int lavaSlot = findHotbarItem(Items.lava_bucket);
        int waterSlot = findHotbarItem(Items.water_bucket);
        int blockSlot = findSolidBlockSlot();

        // phase 2: once back + 2 sides (3+ sides at y+1) are walled, seal the open front at y+0 first so they cannot walk out
        Long pourCd = pourCooldowns.get(candidate.getEntityId());
        if (solidAroundHead >= 3 && lavaSlot != -1 && waterSlot != -1 && (pourCd == null || now >= pourCd)) {
            BlockPos frontFootBlock = findOpenFrontFootBlock(feet, candidate);
            if (frontFootBlock != null && now >= nextBoxAllowedAt && blockSlot != -1) {
                savedSlot = mc.thePlayer.inventory.currentItem;
                lockedTarget = candidate;
                trapFeet = feet;
                singleBlockGoal = frontFootBlock;
                startedAt = now;
                nextActionAt = now;
                nextBoxAllowedAt = now + (long) boxStepCooldownMs.get();
                stage = Stage.PLACE_ONE_BLOCK;
                logDebug(now, "SEAL front(y+0) on " + candidate.getName() + " -> " + frontFootBlock);
                return;
            }

            if (findWallAnchorFor(feet.up()) != null) {
                savedSlot = mc.thePlayer.inventory.currentItem;
                lockedTarget = candidate;
                trapFeet = feet;
                startedAt = now;
                nextActionAt = now + 45L;
                pourCooldowns.put(candidate.getEntityId(), now + (long) pourCooldownMs.get());
                stage = Stage.POUR_1;
                logDebug(now, "POUR lava(y+1)->water(y+2) on " + candidate.getName() + " boxedSides=" + solidAroundHead);
                return;
            }
        }

        // phase 1: incrementally block escape routes at y+1 whenever near any wall/corner (1+ solid side)
        if (now < nextBoxAllowedAt || blockSlot == -1 || solidAroundHead < 1 || solidAroundHead >= 3) {
            return;
        }

        BlockPos nextSide = pickBestEscapeBlock(feet, candidate, now);
        if (nextSide == null) {
            return;
        }

        savedSlot = mc.thePlayer.inventory.currentItem;
        lockedTarget = candidate;
        trapFeet = feet;
        singleBlockGoal = nextSide;
        startedAt = now;
        nextActionAt = now;
        nextBoxAllowedAt = now + (long) boxStepCooldownMs.get();
        stage = Stage.PLACE_ONE_BLOCK;
        logDebug(now, "BOX step on " + candidate.getName() + " sides=" + solidAroundHead + " -> " + nextSide);
    }

    private BlockPos findOpenFrontFootBlock(BlockPos feet, EntityPlayer target) {
        EnumFacing[] dirs = {EnumFacing.NORTH, EnumFacing.SOUTH, EnumFacing.EAST, EnumFacing.WEST};
        for (EnumFacing dir : dirs) {
            BlockPos headSide = feet.up().offset(dir);
            if (!isSolidBlock(headSide)) {
                BlockPos frontFoot = feet.offset(dir);
                if (!isSolidBlock(frontFoot) && isReplaceable(frontFoot)
                        && !cellCooldowns.containsKey(frontFoot)
                        && !intersectsPlayer(frontFoot, target)
                        && !intersectsPlayer(frontFoot, mc.thePlayer)
                        && findVisiblePlacementFor(frontFoot) != null) {
                    return frontFoot;
                }
            }
        }
        return null;
    }

    private BlockPos pickBestEscapeBlock(BlockPos feet, EntityPlayer target, long now) {
        EnumFacing[] dirs = {EnumFacing.NORTH, EnumFacing.SOUTH, EnumFacing.EAST, EnumFacing.WEST};

        // compute wall normal pointing away from existing walls regardless of player camera angle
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
            BlockPos pos = feet.up().offset(dir);
            if (isSolidBlock(pos) || !isReplaceable(pos) || cellCooldowns.containsKey(pos)) {
                continue;
            }
            // never try to place a block inside the target's or our own hitbox
            if (intersectsPlayer(pos, target) || intersectsPlayer(pos, mc.thePlayer)) {
                continue;
            }
            if (findVisiblePlacementFor(pos) == null) {
                continue;
            }

            // score higher if it blocks their escape direction (velocity + away from wall)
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

    private void handleSingleBlock(long now) {
        int blockSlot = findSolidBlockSlot();
        if (blockSlot == -1 || singleBlockGoal == null || !isReplaceable(singleBlockGoal) || intersectsPlayer(singleBlockGoal, lockedTarget)) {
            if (singleBlockGoal != null) {
                cellCooldowns.put(singleBlockGoal, now + 450L);
            }
            finishTrap();
            return;
        }

        PlaceTarget pt = findVisiblePlacementFor(singleBlockGoal);
        if (pt == null) {
            cellCooldowns.put(singleBlockGoal, now + 450L);
            finishTrap();
            return;
        }

        if (mc.thePlayer.inventory.currentItem != blockSlot) {
            mc.thePlayer.inventory.currentItem = blockSlot;
            mc.playerController.syncCurrentPlayItem();
            slotSwitchedAt = now;
        }

        float[] rot = RotationUtils.getRotations(getFaceCenter(pt.support, pt.facing));
        boolean aimed = rotateSmoothly(rot[0], rot[1]);

        // wait at least ~1-2 ticks after switching slot so we never look like placing blocks with a sword
        if (aimed && now >= nextActionAt && now - slotSwitchedAt >= 65L) {
            MovingObjectPosition mop = rayTraceBlocks(mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch, range.get());
            if (mop != null && mop.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK) {
                BlockPos placedAt = mop.getBlockPos().offset(mop.sideHit);
                if (mop.getBlockPos().equals(pt.support) || placedAt.equals(singleBlockGoal)) {
                    ItemStack stack = mc.thePlayer.inventory.getStackInSlot(blockSlot);
                    if (stack != null) {
                        mc.playerController.onPlayerRightClick(mc.thePlayer, mc.theWorld, stack, mop.getBlockPos(), mop.sideHit, mop.hitVec);
                        mc.thePlayer.swingItem();
                        // remember placed cell for 1.5s so breaking it does not cause inhuman instant re-placing
                        cellCooldowns.put(singleBlockGoal, now + 1500L);
                    }
                    // hold block briefly (120..175ms) before switching back to sword so hotswap looks natural
                    stage = Stage.FINISH;
                    nextActionAt = now + ThreadLocalRandom.current().nextLong(120L, 175L);
                }
            }
        }
    }

    private void handlePour(long now, Item bucketItem, Stage nextStage) {
        int slot = findHotbarItem(bucketItem);
        if (slot == -1 || trapFeet == null || lockedTarget == null) {
            stage = nextStage;
            nextActionAt = now + (long) stepDelayMs.get();
            return;
        }

        // lava ALWAYS goes at y+1 (2nd block from enemy's feet); water ALWAYS goes over it at y+2
        BlockPos pourAir = (bucketItem == Items.lava_bucket) ? trapFeet.up() : trapFeet.up(2);
        PlaceTarget pt = findWallAnchorFor(pourAir);
        if (pt == null) {
            stage = nextStage;
            nextActionAt = now + (long) stepDelayMs.get();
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
            // require landing strictly inside pourAir (y+1 for lava, y+2 for water) so it never spills on the outside of a front wall
            if (!landPos.equals(pourAir)) {
                if (now - nextActionAt > 200L) {
                    stage = nextStage;
                    nextActionAt = now + (long) stepDelayMs.get();
                }
                return;
            }
            ItemStack stack = mc.thePlayer.inventory.getStackInSlot(slot);
            if (stack != null) {
                mc.playerController.sendUseItem(mc.thePlayer, mc.theWorld, stack);
                mc.thePlayer.swingItem();
            }
            stage = nextStage;
            // wait ~180ms after lava so lava settles and slows the target before water drops over it
            long delay = (nextStage == Stage.POUR_2)
                    ? ThreadLocalRandom.current().nextLong(165L, 210L)
                    : ThreadLocalRandom.current().nextLong(105L, 155L);
            nextActionAt = now + delay;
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

    // anchor ONLY onto vertical walls (N/S/E/W) around the exact column the enemy is standing on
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

    private PlaceTarget findPlacementFor(BlockPos airPos) {
        EnumFacing[] order = {
                EnumFacing.NORTH, EnumFacing.SOUTH, EnumFacing.EAST, EnumFacing.WEST, EnumFacing.DOWN, EnumFacing.UP
        };
        double maxDistSq = range.get() * range.get();
        for (EnumFacing offsetDir : order) {
            BlockPos neighbor = airPos.offset(offsetDir);
            if (isSolidBlock(neighbor)) {
                double dSq = mc.thePlayer.getDistanceSq(neighbor.getX() + 0.5, neighbor.getY() + 0.5, neighbor.getZ() + 0.5);
                if (dSq <= maxDistSq) {
                    return new PlaceTarget(neighbor, offsetDir.getOpposite());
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

        // ease-out human flick curve: fast initial swing with smooth deceleration and slight variance
        double frac = 0.62 * ThreadLocalRandom.current().nextDouble(0.92, 1.08);
        float yawMag = Math.min(maxYawStep, Math.max(Math.min(Math.abs(yawDiff), 12.0f), (float) (Math.abs(yawDiff) * frac)));
        float pitchMag = Math.min(maxPitchStep, Math.max(Math.min(Math.abs(pitchDiff), 10.0f), (float) (Math.abs(pitchDiff) * frac)));

        float nextYaw = curYaw + Math.copySign(yawMag, yawDiff);
        float nextPitch = MathHelper.clamp_float(curPitch + Math.copySign(pitchMag, pitchDiff), -90.0f, 90.0f);

        // apply vanilla mouse sensitivity gcd quantization so rotation deltas stay legit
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
