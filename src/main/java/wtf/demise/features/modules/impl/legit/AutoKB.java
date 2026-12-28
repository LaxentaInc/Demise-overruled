package wtf.demise.features.modules.impl.legit;

import net.minecraft.block.BlockAir;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemSword;
import net.minecraft.util.BlockPos;
import net.minecraft.util.MovingObjectPosition;
import org.lwjglx.input.Mouse;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.misc.TickEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.SliderValue;
import wtf.demise.utils.player.InventoryUtils;

import java.util.concurrent.ThreadLocalRandom;

@ModuleInfo(name = "AutoKB", description = "Switches to your knockback stick when an enemy is near an edge or void.")
public class AutoKB extends Module {
    private final BoolValue edgeOnly = new BoolValue("Near edge/void only", true, this);
    private final SliderValue switchDelayMin = new SliderValue("Switch delay min (ms)", 55.0f, 0.0f, 200.0f, 5.0f, this);
    private final SliderValue switchDelayMax = new SliderValue("Switch delay max (ms)", 110.0f, 0.0f, 250.0f, 5.0f, this);
    private final SliderValue holdMinMs = new SliderValue("Min hold (ms)", 380.0f, 150.0f, 1000.0f, 20.0f, this);
    private final SliderValue cooldownMs = new SliderValue("Cooldown (ms)", 1800.0f, 500.0f, 5000.0f, 100.0f, this);
    private final BoolValue switchBack = new BoolValue("Switch back", true, this);

    private int previousSlot = -1;
    private int pendingSlot = -1;
    private long pendingAt = 0L;
    private long holdingKbUntil = 0L;
    private long nextTriggerAt = 0L;
    private boolean holdingKb = false;

    public boolean isHoldingKb() {
        return isEnabled() && holdingKb;
    }

    @Override
    public void onDisable() {
        resetState();
    }

    @EventTarget
    public void onTick(TickEvent e) {
        if (mc.thePlayer == null || mc.theWorld == null || mc.currentScreen != null || mc.thePlayer.isUsingItem()) {
            pendingSlot = -1;
            return;
        }

        long now = System.currentTimeMillis();

        // finish holding kb stick for a natural duration before considering switching back
        if (holdingKb) {
            if (now >= holdingKbUntil) {
                if (switchBack.get() && previousSlot != -1 && mc.thePlayer.inventory.currentItem != previousSlot) {
                    mc.thePlayer.inventory.currentItem = previousSlot;
                }
                holdingKb = false;
                previousSlot = -1;
            }
            return;
        }

        if (!Mouse.isButtonDown(0)) {
            pendingSlot = -1;
            return;
        }

        EntityLivingBase target = getAimedTarget();
        if (target == null || target.hurtTime > 2 || now < nextTriggerAt) {
            pendingSlot = -1;
            return;
        }

        if (edgeOnly.get() && !isTargetNearDrop(target)) {
            pendingSlot = -1;
            return;
        }

        int kbSlot = findKbStickSlot();
        if (kbSlot == -1 || kbSlot == mc.thePlayer.inventory.currentItem) {
            pendingSlot = -1;
            return;
        }

        if (pendingSlot != kbSlot) {
            pendingSlot = kbSlot;
            pendingAt = now + sampleDelay(switchDelayMin.get(), switchDelayMax.get());
        } else if (now >= pendingAt) {
            previousSlot = mc.thePlayer.inventory.currentItem;
            mc.thePlayer.inventory.currentItem = kbSlot;
            holdingKb = true;
            holdingKbUntil = now + (long) holdMinMs.get() + ThreadLocalRandom.current().nextLong(0L, 180L);
            nextTriggerAt = now + (long) cooldownMs.get() + ThreadLocalRandom.current().nextLong(0L, 600L);
            pendingSlot = -1;
        }
    }

    private EntityLivingBase getAimedTarget() {
        if (mc.objectMouseOver != null
                && mc.objectMouseOver.typeOfHit == MovingObjectPosition.MovingObjectType.ENTITY
                && mc.objectMouseOver.entityHit instanceof EntityLivingBase) {
            EntityLivingBase hit = (EntityLivingBase) mc.objectMouseOver.entityHit;
            if (!hit.isDead && hit.getHealth() > 0) {
                return hit;
            }
        }
        return null;
    }

    private boolean isTargetNearDrop(EntityLivingBase target) {
        double dx = target.posX - mc.thePlayer.posX;
        double dz = target.posZ - mc.thePlayer.posZ;
        double len = Math.hypot(dx, dz);
        if (len < 0.05) {
            return false;
        }
        dx /= len;
        dz /= len;

        // probe 1.5 to 3.5 blocks behind the target along knockback direction
        for (double dist = 1.5; dist <= 3.5; dist += 1.0) {
            double checkX = target.posX + dx * dist;
            double checkZ = target.posZ + dz * dist;
            if (isAirDrop(checkX, target.posY, checkZ)) {
                return true;
            }
        }
        return false;
    }

    private boolean isAirDrop(double x, double y, double z) {
        int startY = (int) Math.floor(y);
        int endY = Math.max(0, startY - 4);
        for (int py = startY; py >= endY; py--) {
            if (!(mc.theWorld.getBlockState(new BlockPos(x, py, z)).getBlock() instanceof BlockAir)) {
                return false;
            }
        }
        return true;
    }

    private int findKbStickSlot() {
        int bestSlot = -1;
        int bestScore = 0;

        for (int i = 0; i <= 8; i++) {
            ItemStack stack = mc.thePlayer.inventory.getStackInSlot(i);
            if (stack == null) {
                continue;
            }
            int kb = InventoryUtils.getEnchantment(stack, Enchantment.knockback);
            if (kb > 0) {
                int score = kb * 10 + (stack.getItem() instanceof ItemSword ? 0 : 5);
                if (score > bestScore) {
                    bestScore = score;
                    bestSlot = i;
                }
            }
        }

        return bestSlot;
    }

    private long sampleDelay(float minVal, float maxVal) {
        long lo = (long) Math.min(minVal, maxVal);
        long hi = (long) Math.max(minVal, maxVal);
        if (hi <= lo) {
            return lo;
        }
        return ThreadLocalRandom.current().nextLong(lo, hi + 1L);
    }

    private void resetState() {
        previousSlot = -1;
        pendingSlot = -1;
        pendingAt = 0L;
        holdingKbUntil = 0L;
        nextTriggerAt = 0L;
        holdingKb = false;
    }
}
