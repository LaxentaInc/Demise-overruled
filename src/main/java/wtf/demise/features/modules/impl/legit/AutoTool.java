package wtf.demise.features.modules.impl.legit;

import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.BlockPos;
import net.minecraft.util.MovingObjectPosition;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.misc.TickEvent;
import wtf.demise.events.impl.player.AttackEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.SliderValue;
import wtf.demise.utils.misc.SpoofSlotUtils;
import wtf.demise.utils.player.PlayerUtils;

import java.util.concurrent.ThreadLocalRandom;

@ModuleInfo(name = "AutoTool", description = "Automatically switches to the best tool when digging with humanized delays.")
public class AutoTool extends Module {
    private final BoolValue spoof = new BoolValue("Spoof", false, this);
    private final BoolValue switchBack = new BoolValue("Switch back", true, this, () -> !spoof.get());
    private final SliderValue switchDelay = new SliderValue("Switch delay (ms)", 120.0f, 0.0f, 300.0f, 5.0f, this);
    private final SliderValue switchBackDelay = new SliderValue("Switch back delay (ms)", 67.0f, 0.0f, 400.0f, 10.0f, this, () -> switchBack.get() || spoof.get());
    private final BoolValue skipWhileHit = new BoolValue("Skip while hit", true, this);

    private int oldSlot = -1;
    private boolean wasDigging = false;
    private BlockPos targetBlockPos = null;
    private long digStartTime = 0L;
    private long digStopTime = 0L;
    private long currentSwitchWait = 0L;
    private long currentBackWait = 0L;
    private long lastHurtAt = 0L;
    private long lastAttackAt = 0L;

    @Override
    public void onDisable() {
        if (wasDigging && oldSlot != -1 && mc.thePlayer != null) {
            mc.thePlayer.inventory.currentItem = oldSlot;
        }
        resetState();
        SpoofSlotUtils.stopSpoofing();
    }

    @EventTarget
    public void onAttack(AttackEvent e) {
        if (!isEnabled() || mc.thePlayer == null || !(e.getTargetEntity() instanceof EntityLivingBase)) {
            return;
        }
        lastAttackAt = System.currentTimeMillis();

        // if we accidentally switched to a tool right as a fight started, snap back to sword immediately
        if (wasDigging && (switchBack.get() || spoof.get())) {
            if (oldSlot != -1 && mc.thePlayer.inventory.currentItem != oldSlot) {
                mc.thePlayer.inventory.currentItem = oldSlot;
                mc.playerController.syncCurrentPlayItem();
            }
            SpoofSlotUtils.stopSpoofing();
            resetState();
        }
    }

    @EventTarget
    public void onTick(TickEvent e) {
        if (mc.thePlayer == null || mc.theWorld == null || mc.currentScreen != null) {
            if (wasDigging) {
                resetState();
                SpoofSlotUtils.stopSpoofing();
            }
            return;
        }

        long now = System.currentTimeMillis();
        if (mc.thePlayer.hurtTime > 0) {
            lastHurtAt = now;
        }
        boolean aimingAtEntity = mc.objectMouseOver != null
                && mc.objectMouseOver.typeOfHit == MovingObjectPosition.MovingObjectType.ENTITY
                && mc.objectMouseOver.entityHit instanceof EntityLivingBase;
        boolean recentlyAttacked = (now - lastAttackAt) < 450L;
        boolean recentlyHurt = mc.thePlayer.hurtTime > 0 || (now - lastHurtAt) < 100L;
        boolean inCombatGrace = skipWhileHit.get() && (recentlyHurt || recentlyAttacked || aimingAtEntity);

        boolean actuallyMining = mc.playerController != null
                && mc.playerController.getIsHittingBlock()
                && mc.playerController.curBlockDamageMP > 0.0f;

        boolean pointingAtBlock = mc.gameSettings.keyBindAttack.isKeyDown()
                && mc.objectMouseOver != null
                && mc.objectMouseOver.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK
                && actuallyMining;

        // never interrupt active mining outside combat, but block starting a new switch during combat
        if (!wasDigging && inCombatGrace) {
            pointingAtBlock = false;
        }

        // if a fight starts while holding a tool from a brief block flick, force immediate switch-back
        if (wasDigging && (aimingAtEntity || recentlyAttacked)) {
            pointingAtBlock = false;
        }

        BlockPos hitPos = pointingAtBlock ? mc.objectMouseOver.getBlockPos() : null;
        int toolSlot = hitPos != null ? PlayerUtils.findTool(hitPos) : -1;

        if (hitPos != null && toolSlot != -1) {
            digStopTime = 0L;

            // reset wait timer if crosshair sweeps onto a different block so random flicks never stack up
            if (!wasDigging && (digStartTime == 0L || !hitPos.equals(targetBlockPos))) {
                targetBlockPos = hitPos;
                digStartTime = now;
                currentSwitchWait = jitterDelay(switchDelay.get());
                oldSlot = mc.thePlayer.inventory.currentItem;
            }

            if (now - digStartTime >= currentSwitchWait) {
                if (!wasDigging && spoof.get() && oldSlot != -1) {
                    SpoofSlotUtils.startSpoofing(oldSlot);
                }
                if (mc.thePlayer.inventory.currentItem != toolSlot) {
                    mc.thePlayer.inventory.currentItem = toolSlot;
                }
                wasDigging = true;
            }
        } else if (wasDigging && (switchBack.get() || spoof.get())) {
            digStartTime = 0L;
            if (digStopTime == 0L) {
                digStopTime = now;
                currentBackWait = jitterDelay(switchBackDelay.get());
            }

            if (aimingAtEntity || recentlyAttacked || now - digStopTime >= currentBackWait) {
                if (oldSlot != -1 && mc.thePlayer.inventory.currentItem != oldSlot) {
                    mc.thePlayer.inventory.currentItem = oldSlot;
                    mc.playerController.syncCurrentPlayItem();
                }
                SpoofSlotUtils.stopSpoofing();
                resetState();
            }
        } else {
            targetBlockPos = null;
            digStartTime = 0L;
            digStopTime = 0L;
            if (wasDigging) {
                resetState();
            } else {
                oldSlot = mc.thePlayer.inventory.currentItem;
            }
        }
    }

    private long jitterDelay(float baseMs) {
        if (baseMs <= 0.0f) {
            return 0L;
        }
        double factor = ThreadLocalRandom.current().nextDouble(0.8, 1.2);
        return Math.round(baseMs * factor);
    }

    private void resetState() {
        oldSlot = -1;
        wasDigging = false;
        targetBlockPos = null;
        digStartTime = 0L;
        digStopTime = 0L;
        currentSwitchWait = 0L;
        currentBackWait = 0L;
    }
}
