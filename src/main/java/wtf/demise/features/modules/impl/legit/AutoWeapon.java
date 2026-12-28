package wtf.demise.features.modules.impl.legit;

import net.minecraft.enchantment.Enchantment;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.ai.attributes.AttributeModifier;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemSword;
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

@ModuleInfo(name = "AutoWeapon", description = "Switches to the best sword in your hotbar with humanized delays.")
public class AutoWeapon extends Module {
    private final SliderValue switchDelayMin = new SliderValue("Switch delay min (ms)", 45.0f, 0.0f, 200.0f, 5.0f, this);
    private final SliderValue switchDelayMax = new SliderValue("Switch delay max (ms)", 95.0f, 0.0f, 250.0f, 5.0f, this);
    private final BoolValue switchBack = new BoolValue("Switch back", false, this);
    private final SliderValue switchBackDelay = new SliderValue("Switch back delay (ms)", 240.0f, 50.0f, 600.0f, 10.0f, this, switchBack::get);

    private int oldSlot = -1;
    private int pendingSlot = -1;
    private long switchReadyAt = 0L;
    private long lastCombatTime = 0L;

    @Override
    public void onDisable() {
        oldSlot = -1;
        pendingSlot = -1;
        switchReadyAt = 0L;
        lastCombatTime = 0L;
    }

    @EventTarget
    public void onTick(TickEvent e) {
        if (mc.thePlayer == null || mc.theWorld == null || mc.currentScreen != null) {
            pendingSlot = -1;
            return;
        }

        // yield to autokb while it is holding the knockback stick
        AutoKB autoKB = getModule(AutoKB.class);
        if (autoKB != null && autoKB.isHoldingKb()) {
            pendingSlot = -1;
            return;
        }

        long now = System.currentTimeMillis();
        boolean aimingEnemy = mc.objectMouseOver != null
                && mc.objectMouseOver.typeOfHit == MovingObjectPosition.MovingObjectType.ENTITY
                && mc.objectMouseOver.entityHit instanceof EntityLivingBase
                && !mc.objectMouseOver.entityHit.isDead;

        if (aimingEnemy) {
            lastCombatTime = now;
        }

        if (Mouse.isButtonDown(0) && aimingEnemy) {
            int swordSlot = findBestSwordSlot();
            if (swordSlot != -1 && swordSlot != mc.thePlayer.inventory.currentItem) {
                if (pendingSlot != swordSlot) {
                    pendingSlot = swordSlot;
                    switchReadyAt = now + sampleDelay(switchDelayMin.get(), switchDelayMax.get());
                } else if (now >= switchReadyAt) {
                    if (oldSlot == -1) {
                        oldSlot = mc.thePlayer.inventory.currentItem;
                    }
                    mc.thePlayer.inventory.currentItem = swordSlot;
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

    private long sampleDelay(float minVal, float maxVal) {
        long lo = (long) Math.min(minVal, maxVal);
        long hi = (long) Math.max(minVal, maxVal);
        if (hi <= lo) {
            return lo;
        }
        return ThreadLocalRandom.current().nextLong(lo, hi + 1L);
    }
}
