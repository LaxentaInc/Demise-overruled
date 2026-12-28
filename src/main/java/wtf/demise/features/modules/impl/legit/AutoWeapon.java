package wtf.demise.features.modules.impl.legit;

import net.minecraft.block.BlockAir;
import net.minecraft.enchantment.Enchantment;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.ai.attributes.AttributeModifier;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemSword;
import net.minecraft.util.BlockPos;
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

@ModuleInfo(name = "AutoWeapon", description = "Humanized weapon switching with smart knockback stick support.")
public class AutoWeapon extends Module {
    private final SliderValue switchDelayMin = new SliderValue("Switch delay min (ms)", 45.0f, 0.0f, 200.0f, 5.0f, this);
    private final SliderValue switchDelayMax = new SliderValue("Switch delay max (ms)", 95.0f, 0.0f, 250.0f, 5.0f, this);
    private final BoolValue switchBack = new BoolValue("Switch back", false, this);
    private final SliderValue switchBackDelay = new SliderValue("Switch back delay (ms)", 240.0f, 50.0f, 600.0f, 10.0f, this, switchBack::get);

    private final BoolValue kbStick = new BoolValue("KB stick", true, this);
    private final BoolValue edgeCheck = new BoolValue("Prefer near edge/void", true, this, kbStick::get);
    private final SliderValue kbChance = new SliderValue("Random KB chance (%)", 20.0f, 0.0f, 100.0f, 5.0f, this, kbStick::get);
    private final SliderValue kbCooldownMs = new SliderValue("KB cooldown (ms)", 1600.0f, 400.0f, 5000.0f, 100.0f, this, kbStick::get);

    private int oldSlot = -1;
    private int pendingSlot = -1;
    private long switchReadyAt = 0L;
    private long lastCombatTime = 0L;
    private long kbActiveUntil = 0L;
    private long nextKbAllowedAt = 0L;
    private int kbHitsLeft = 0;

    @Override
    public void onDisable() {
        resetState();
    }

    @EventTarget
    public void onAttack(AttackEvent e) {
        if (mc.thePlayer == null || mc.theWorld == null) {
            return;
        }
        lastCombatTime = System.currentTimeMillis();

        Entity target = e.getTargetEntity();
        if (target instanceof EntityLivingBase && kbHitsLeft > 0) {
            int heldKb = getKnockbackLevel(mc.thePlayer.getHeldItem());
            if (heldKb > 0) {
                kbHitsLeft--;
                if (kbHitsLeft <= 0) {
                    kbActiveUntil = 0L;
                }
            }
        }
    }

    @EventTarget
    public void onTick(TickEvent e) {
        if (mc.thePlayer == null || mc.theWorld == null || mc.currentScreen != null) {
            pendingSlot = -1;
            return;
        }

        long now = System.currentTimeMillis();
        EntityLivingBase target = getAimedTarget();
        boolean attacking = Mouse.isButtonDown(0) && target != null;

        if (target != null) {
            lastCombatTime = now;
        }

        if (attacking) {
            int desiredSlot = pickDesiredSlot(target, now);
            if (desiredSlot != -1 && desiredSlot != mc.thePlayer.inventory.currentItem) {
                if (pendingSlot != desiredSlot) {
                    pendingSlot = desiredSlot;
                    switchReadyAt = now + sampleDelay(switchDelayMin.get(), switchDelayMax.get());
                } else if (now >= switchReadyAt) {
                    if (oldSlot == -1) {
                        oldSlot = mc.thePlayer.inventory.currentItem;
                    }
                    mc.thePlayer.inventory.currentItem = desiredSlot;
                    pendingSlot = -1;
                }
            } else {
                pendingSlot = -1;
            }
            return;
        }

        pendingSlot = -1;

        if (switchBack.get() && oldSlot != -1 && now - lastCombatTime >= (long) switchBackDelay.get()) {
            mc.thePlayer.inventory.currentItem = oldSlot;
            oldSlot = -1;
        }
    }

    private int pickDesiredSlot(EntityLivingBase target, long now) {
        int swordSlot = findBestSwordSlot();
        if (!kbStick.get()) {
            return swordSlot;
        }

        int kbSlot = findKbStickSlot();
        if (kbSlot == -1) {
            return swordSlot;
        }

        // keep the kb stick selected briefly for the planned hit window
        if (kbHitsLeft > 0 && now < kbActiveUntil) {
            return kbSlot;
        }

        // only consider switching to kb stick when target can actually receive knockback
        if (now >= nextKbAllowedAt && target.hurtTime <= 2) {
            boolean nearDrop = edgeCheck.get() && isTargetNearDrop(target);
            double triggerChance = nearDrop ? Math.max(0.75, kbChance.get() / 100.0) : (kbChance.get() / 100.0);

            if (ThreadLocalRandom.current().nextDouble() < triggerChance) {
                kbHitsLeft = nearDrop ? 2 : 1;
                kbActiveUntil = now + ThreadLocalRandom.current().nextLong(260L, 460L);
                nextKbAllowedAt = now + (long) kbCooldownMs.get() + ThreadLocalRandom.current().nextLong(0L, 600L);
                return kbSlot;
            }

            // small backoff so we don't re-roll every single tick
            nextKbAllowedAt = now + ThreadLocalRandom.current().nextLong(180L, 350L);
        }

        return swordSlot;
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

        // probe 1.5 to 3.5 blocks behind the target along the knockback direction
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

    private int findBestSwordSlot() {
        int bestSlot = -1;
        double maxDamage = -1.0;

        for (int i = 0; i <= 8; i++) {
            ItemStack stack = mc.thePlayer.inventory.getStackInSlot(i);
            if (stack != null && stack.getItem() instanceof ItemSword) {
                double damage = stack.getAttributeModifiers().get("generic.attackDamage").stream()
                        .findFirst()
                        .map(AttributeModifier::getAmount)
                        .orElse(0.0) + 1.25 * InventoryUtils.getEnchantment(stack, Enchantment.sharpness);
                if (damage > maxDamage) {
                    maxDamage = damage;
                    bestSlot = i;
                }
            }
        }

        return bestSlot;
    }

    private int findKbStickSlot() {
        int bestSlot = -1;
        int bestScore = 0;

        for (int i = 0; i <= 8; i++) {
            ItemStack stack = mc.thePlayer.inventory.getStackInSlot(i);
            int kb = getKnockbackLevel(stack);
            if (kb > 0) {
                // prefer dedicated kb sticks (non-sword) over swords, or higher kb level
                int score = kb * 10 + (stack.getItem() instanceof ItemSword ? 0 : 5);
                if (score > bestScore) {
                    bestScore = score;
                    bestSlot = i;
                }
            }
        }

        return bestSlot;
    }

    private int getKnockbackLevel(ItemStack stack) {
        if (stack == null) {
            return 0;
        }
        return InventoryUtils.getEnchantment(stack, Enchantment.knockback);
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
        oldSlot = -1;
        pendingSlot = -1;
        switchReadyAt = 0L;
        lastCombatTime = 0L;
        kbActiveUntil = 0L;
        nextKbAllowedAt = 0L;
        kbHitsLeft = 0;
    }
}
