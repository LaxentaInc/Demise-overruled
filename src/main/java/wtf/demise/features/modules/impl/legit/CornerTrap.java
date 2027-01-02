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
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

@ModuleInfo(name = "CornerTrap", description = "Incrementally boxes opponents near walls/corners while fighting, then obsidian-traps them.")
public class CornerTrap extends Module {
    private final SliderValue range = new SliderValue("Range", 4.5f, 2.5f, 5.0f, 0.1f, this);
    private final SliderValue turnSpeed = new SliderValue("Turn speed", 55.0f, 25.0f, 110.0f, 5.0f, this);
    private final SliderValue stepDelayMs = new SliderValue("Step delay (ms)", 35.0f, 0.0f, 150.0f, 5.0f, this);
    private final SliderValue boxStepCooldownMs = new SliderValue("Box step cooldown (ms)", 160.0f, 50.0f, 500.0f, 10.0f, this);
    private final SliderValue pourCooldownMs = new SliderValue("Pour cooldown (ms)", 4500.0f, 1000.0f, 10000.0f, 250.0f, this);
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
    private long nextBoxAllowedAt = 0L;
    private long lastDebugAt = 0L;
    private final Map<Integer, Long> pourCooldowns = new HashMap<>();

    public boolean isTrapping() {
        return isEnabled() && stage != Stage.IDLE;
    }

    @Override
    public void onDisable() {
        finishTrap();
        pourCooldowns.clear();
    }

    @EventTarget
    public void onWorldChange(WorldChangeEvent e) {
        finishTrap();
        pourCooldowns.clear();
        nextBoxAllowedAt = 0L;
    }

    @EventTarget
    public void onMoveInput(MoveInputEvent e) {
        if (!isTrapping() || lockedTarget == null || mc.thePlayer == null) {
            return;
        }
        double dist = mc.thePlayer.getDistanceToEntity(lockedTarget);
        if (dist < 2.0) {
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

        if (stage == Stage.IDLE) {
            tryStartStep(now);
            return;
        }

        // keep hijacks short: 450ms max for a single side block, 1300ms max for pour
        long maxMs = (stage == Stage.PLACE_ONE_BLOCK) ? 450L : 1300L;
        if (lockedTarget == null || lockedTarget.isDead || now - startedAt > maxMs) {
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
                handlePour(now, lavaFirst ? Items.lava_bucket : Items.water_bucket, Stage.POUR_2);
                break;
            case POUR_2:
                handlePour(now, lavaFirst ? Items.water_bucket : Items.lava_bucket, Stage.FINISH);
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

    private void logDebug(long now, String msg) {
        if (debug.get() && now - lastDebugAt >= 700L) {
            lastDebugAt = now;
            ChatUtils.sendMessageClient("[CornerTrap] " + msg);
        }
    }

    private void tryStartStep(long now) {
        EntityPlayer candidate = PlayerUtils.getTarget(range.get(), teamCheck.get());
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

        // phase 2: once boxed on 3+ sides at y+1, pour lava (y+1) + water (y+2) in random order
        Long pourCd = pourCooldowns.get(candidate.getEntityId());
        if (solidAroundHead >= 3 && lavaSlot != -1 && waterSlot != -1 && (pourCd == null || now >= pourCd)) {
            if (findBackWallPlacementFor(feet.up()) != null) {
                savedSlot = mc.thePlayer.inventory.currentItem;
                lockedTarget = candidate;
                trapFeet = feet;
                lavaFirst = ThreadLocalRandom.current().nextBoolean();
                startedAt = now;
                nextActionAt = now;
                pourCooldowns.put(candidate.getEntityId(), now + (long) pourCooldownMs.get());
                stage = Stage.POUR_1;
                logDebug(now, "POUR on " + candidate.getName() + " boxedSides=" + solidAroundHead);
                return;
            }
        }

        // phase 1: incrementally place 1 flanking block at y+1 whenever near any wall/corner (1+ solid side)
        if (now < nextBoxAllowedAt || blockSlot == -1 || solidAroundHead < 1 || solidAroundHead >= 3) {
            return;
        }

        BlockPos nextSide = pickBestFlankBlock(feet, candidate);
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

    private BlockPos pickBestFlankBlock(BlockPos feet, EntityPlayer target) {
        EnumFacing[] dirs = {EnumFacing.NORTH, EnumFacing.SOUTH, EnumFacing.EAST, EnumFacing.WEST};
        List<BlockPos> candidates = new ArrayList<>();

        for (EnumFacing dir : dirs) {
            BlockPos pos = feet.up().offset(dir);
            if (!isSolidBlock(pos) && isReplaceable(pos) && findVisiblePlacementFor(pos) != null) {
                candidates.add(pos);
            }
        }
        if (candidates.isEmpty()) {
            return null;
        }

        // prefer sides farthest from us so we build the back/side walls first and keep hitting them into the box
        candidates.sort((a, b) -> {
            double da = mc.thePlayer.getDistanceSq(a.getX() + 0.5, a.getY() + 0.5, a.getZ() + 0.5);
            double db = mc.thePlayer.getDistanceSq(b.getX() + 0.5, b.getY() + 0.5, b.getZ() + 0.5);
            return Double.compare(db, da);
        });
        return candidates.get(0);
    }

    private void handleSingleBlock(long now) {
        int blockSlot = findSolidBlockSlot();
        if (blockSlot == -1 || singleBlockGoal == null || !isReplaceable(singleBlockGoal)) {
            finishTrap();
            return;
        }

        PlaceTarget pt = findVisiblePlacementFor(singleBlockGoal);
        if (pt == null) {
            finishTrap();
            return;
        }

        if (mc.thePlayer.inventory.currentItem != blockSlot) {
            mc.thePlayer.inventory.currentItem = blockSlot;
            mc.playerController.syncCurrentPlayItem();
        }

        float[] rot = RotationUtils.getRotations(getFaceCenter(pt.support, pt.facing));
        boolean aimed = rotateSmoothly(rot[0], rot[1]);

        if (aimed && now >= nextActionAt) {
            MovingObjectPosition mop = rayTraceBlocks(mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch, range.get());
            if (mop != null && mop.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK) {
                BlockPos placedAt = mop.getBlockPos().offset(mop.sideHit);
                if (mop.getBlockPos().equals(pt.support) || placedAt.equals(singleBlockGoal)) {
                    ItemStack stack = mc.thePlayer.inventory.getStackInSlot(blockSlot);
                    if (stack != null) {
                        mc.playerController.onPlayerRightClick(mc.thePlayer, mc.theWorld, stack, mop.getBlockPos(), mop.sideHit, mop.hitVec);
                        mc.thePlayer.swingItem();
                    }
                    finishTrap();
                }
            }
        }
    }

    private void handlePour(long now, Item bucketItem, Stage nextStage) {
        int slot = findHotbarItem(bucketItem);
        if (slot == -1 || trapFeet == null) {
            stage = nextStage;
            nextActionAt = now + (long) stepDelayMs.get();
            return;
        }

        BlockPos pourAir = (bucketItem == Items.lava_bucket) ? trapFeet.up() : trapFeet.up(2);
        PlaceTarget pt = findBackWallPlacementFor(pourAir);
        if (pt == null) {
            pt = findPlacementFor(pourAir);
        }
        if (pt == null && bucketItem == Items.water_bucket) {
            pt = findBackWallPlacementFor(trapFeet.up());
        }
        if (pt == null) {
            stage = nextStage;
            nextActionAt = now + (long) stepDelayMs.get();
            return;
        }

        if (mc.thePlayer.inventory.currentItem != slot) {
            mc.thePlayer.inventory.currentItem = slot;
            mc.playerController.syncCurrentPlayItem();
        }

        float[] rot = RotationUtils.getRotations(getFaceCenter(pt.support, pt.facing));
        boolean aimed = rotateSmoothly(rot[0], rot[1]);

        if (aimed && now >= nextActionAt) {
            MovingObjectPosition mop = rayTraceBlocks(mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch, range.get());
            if (mop == null || mop.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK) {
                return;
            }
            BlockPos landPos = mop.getBlockPos().offset(mop.sideHit);
            boolean insideTrap = mop.getBlockPos().equals(pt.support)
                    || landPos.equals(trapFeet.up())
                    || landPos.equals(trapFeet.up(2));
            if (!insideTrap) {
                if (now - nextActionAt > 180L) {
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
            nextActionAt = now + (long) stepDelayMs.get();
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
                    if (mop != null && mop.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK && mop.getBlockPos().equals(neighbor)) {
                        return new PlaceTarget(neighbor, face);
                    }
                }
            }
        }
        return null;
    }

    private PlaceTarget findBackWallPlacementFor(BlockPos airPos) {
        EnumFacing[] order = {
                EnumFacing.NORTH, EnumFacing.SOUTH, EnumFacing.EAST, EnumFacing.WEST, EnumFacing.DOWN
        };
        double maxDistSq = range.get() * range.get();
        PlaceTarget best = null;
        double farthestSq = -1.0;
        for (EnumFacing offsetDir : order) {
            BlockPos neighbor = airPos.offset(offsetDir);
            if (isSolidBlock(neighbor)) {
                double dSq = mc.thePlayer.getDistanceSq(neighbor.getX() + 0.5, neighbor.getY() + 0.5, neighbor.getZ() + 0.5);
                if (dSq <= maxDistSq && dSq > farthestSq) {
                    farthestSq = dSq;
                    best = new PlaceTarget(neighbor, offsetDir.getOpposite());
                }
            }
        }
        return best;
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
    }
}
