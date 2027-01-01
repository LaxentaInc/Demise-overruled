package wtf.demise.features.modules.impl.legit;

import net.minecraft.block.BlockAir;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemSword;
import net.minecraft.util.BlockPos;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import org.lwjglx.input.Mouse;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.misc.TickEvent;
import wtf.demise.events.impl.player.AttackEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.SliderValue;
import wtf.demise.utils.player.InventoryUtils;

import java.util.concurrent.ThreadLocalRandom;

@ModuleInfo(name = "AutoKB", description = "Switches to your knockback stick every few hits and holds until the hit registers.")
public class AutoKB extends Module {
    private final SliderValue hitsMin = new SliderValue("Hits before KB (min)", 2.0f, 1.0f, 6.0f, 1.0f, this);
    private final SliderValue hitsMax = new SliderValue("Hits before KB (max)", 3.0f, 1.0f, 8.0f, 1.0f, this);
    private final SliderValue switchDelayMin = new SliderValue("Switch delay min (ms)", 0.0f, 0.0f, 200.0f, 5.0f, this);
    private final SliderValue switchDelayMax = new SliderValue("Switch delay max (ms)", 25.0f, 0.0f, 250.0f, 5.0f, this);
    private final SliderValue postHitHoldMin = new SliderValue("Post-hit hold min (ms)", 35.0f, 0.0f, 400.0f, 5.0f, this);
    private final SliderValue postHitHoldMax = new SliderValue("Post-hit hold max (ms)", 65.0f, 0.0f, 500.0f, 5.0f, this);
    private final SliderValue maxHoldMs = new SliderValue("Max hold timeout (ms)", 450.0f, 150.0f, 2500.0f, 50.0f, this);
    private final BoolValue pingBasedHold = new BoolValue("Ping-based hold", false, this);
    private final BoolValue edgeOnly = new BoolValue("Near edge/void only", false, this);
    private final BoolValue switchBack = new BoolValue("Switch back", true, this);

    private int previousSlot = -1;
    private int pendingSlot = -1;
    private long pendingAt = 0L;

    private int swordHits = 0;
    private int nextTriggerHits = 2;
    private boolean holdingKb = false;
    private long kbSwitchedAt = 0L;
    private long lastAttackAt = 0L;
    private boolean kbHitLanded = false;
    private long kbReturnAt = 0L;

    public boolean isHoldingKb() {
        return isEnabled() && holdingKb;
    }

    @Override
    public void onEnable() {
        resetState();
        nextTriggerHits = pickTriggerHits();
    }

    @Override
    public void onDisable() {
        resetState();
    }

    @EventTarget
    public void onAttack(AttackEvent e) {
        if (mc.thePlayer == null || mc.theWorld == null || !(e.getTargetEntity() instanceof EntityLivingBase)) {
            return;
        }

        long now = System.currentTimeMillis();
        lastAttackAt = now;
        ItemStack held = mc.thePlayer.getHeldItem();
        int heldKb = held != null ? InventoryUtils.getEnchantment(held, Enchantment.knockback) : 0;

        if (holdingKb) {
            if (heldKb > 0 && !kbHitLanded) {
                // wait a full post-hit registration window (scaled by ping if enabled) before returning
                kbHitLanded = true;
                long baseHold = sampleDelay(postHitHoldMin.get(), postHitHoldMax.get());
                long pingHold = pingBasedHold.get()
                        ? getPlayerPingMs() + ThreadLocalRandom.current().nextLong(60L, 120L)
                        : 0L;
                kbReturnAt = now + Math.max(baseHold, pingHold);
            }
            return;
        }

        // count normal hits until it is time to pull out the kb stick
        if (heldKb == 0) {
            swordHits++;
        }
    }

    @EventTarget
    public void onTick(TickEvent e) {
        if (mc.thePlayer == null || mc.theWorld == null || mc.currentScreen != null || mc.thePlayer.isUsingItem()) {
            pendingSlot = -1;
            return;
        }

        long now = System.currentTimeMillis();

        if (holdingKb) {
            boolean doneWaitingHit = kbHitLanded && now >= kbReturnAt;
            boolean lostTarget = !kbHitLanded && (now - kbSwitchedAt >= 200L) && getAimedTarget() == null;
            boolean timedOut = now - kbSwitchedAt >= (long) maxHoldMs.get();
            if (doneWaitingHit || lostTarget || timedOut) {
                if (switchBack.get() && previousSlot != -1 && mc.thePlayer.inventory.currentItem != previousSlot) {
                    mc.thePlayer.inventory.currentItem = previousSlot;
                    // sync slot immediately so the server sees sword before next click
                    mc.playerController.syncCurrentPlayItem();
                }
                holdingKb = false;
                kbHitLanded = false;
                previousSlot = -1;
                swordHits = 0;
                nextTriggerHits = pickTriggerHits();
            }
            return;
        }

        boolean activelyFighting = Mouse.isButtonDown(0) || (now - lastAttackAt <= 350L);
        if (swordHits < nextTriggerHits || !activelyFighting) {
            pendingSlot = -1;
            return;
        }

        EntityLivingBase target = getAimedTarget();
        if (target == null || target.hurtTime > 3) {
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
        }
        if (now >= pendingAt) {
            previousSlot = mc.thePlayer.inventory.currentItem;
            mc.thePlayer.inventory.currentItem = kbSlot;
            // push C09 right away so the next attack packet uses the kb stick
            mc.playerController.syncCurrentPlayItem();
            holdingKb = true;
            kbSwitchedAt = now;
            kbHitLanded = false;
            kbReturnAt = 0L;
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

    private int pickTriggerHits() {
        int lo = (int) Math.min(hitsMin.get(), hitsMax.get());
        int hi = (int) Math.max(hitsMin.get(), hitsMax.get());
        if (hi <= lo) {
            return lo;
        }
        return ThreadLocalRandom.current().nextInt(lo, hi + 1);
    }

    private long sampleDelay(float minVal, float maxVal) {
        long lo = (long) Math.min(minVal, maxVal);
        long hi = (long) Math.max(minVal, maxVal);
        if (hi <= lo) {
            return lo;
        }
        return ThreadLocalRandom.current().nextLong(lo, hi + 1L);
    }

    private long getPlayerPingMs() {
        if (mc.getNetHandler() == null || mc.thePlayer == null) {
            return 0L;
        }
        NetworkPlayerInfo info = mc.getNetHandler().getPlayerInfo(mc.thePlayer.getUniqueID());
        if (info == null) {
            return 0L;
        }
        return MathHelper.clamp_int(info.getResponseTime(), 0, 500);
    }

    private void resetState() {
        previousSlot = -1;
        pendingSlot = -1;
        pendingAt = 0L;
        swordHits = 0;
        holdingKb = false;
        kbSwitchedAt = 0L;
        lastAttackAt = 0L;
        kbHitLanded = false;
        kbReturnAt = 0L;
    }
}
