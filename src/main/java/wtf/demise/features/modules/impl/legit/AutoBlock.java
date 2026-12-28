package wtf.demise.features.modules.impl.legit;

import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemSword;
import net.minecraft.util.MathHelper;
import org.lwjglx.input.Mouse;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.misc.TickEvent;
import wtf.demise.events.impl.player.AttackEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.SliderValue;

import java.util.concurrent.ThreadLocalRandom;

@ModuleInfo(name = "AutoBlock", description = "Humanized ping-aware blockhitting during sword trades.")
public class AutoBlock extends Module {
    private final SliderValue maxRange = new SliderValue("Max range", 3.6f, 2.5f, 4.5f, 0.1f, this);
    private final SliderValue holdMinMs = new SliderValue("Block hold min (ms)", 50.0f, 25.0f, 150.0f, 5.0f, this);
    private final SliderValue holdMaxMs = new SliderValue("Block hold max (ms)", 95.0f, 35.0f, 200.0f, 5.0f, this);
    private final SliderValue cooldownMs = new SliderValue("Cooldown (ms)", 150.0f, 50.0f, 400.0f, 10.0f, this);
    private final SliderValue imperfection = new SliderValue("Imperfection (%)", 15.0f, 0.0f, 50.0f, 5.0f, this);
    private final BoolValue pingAware = new BoolValue("Ping-aware timing", true, this);
    private final BoolValue onlyOnClick = new BoolValue("Only while clicking", true, this);

    private boolean blocking = false;
    private boolean pendingBlock = false;
    private long blockStartAt = 0L;
    private long blockEndAt = 0L;
    private long nextAllowedAt = 0L;

    @Override
    public void onDisable() {
        releaseBlockKey();
        pendingBlock = false;
    }

    @EventTarget
    public void onAttack(AttackEvent e) {
        if (mc.thePlayer == null || mc.theWorld == null || mc.currentScreen != null) {
            return;
        }
        if (!(e.getTargetEntity() instanceof EntityLivingBase)) {
            return;
        }
        EntityLivingBase target = (EntityLivingBase) e.getTargetEntity();
        if (target.isDead || target.getHealth() <= 0 || mc.thePlayer.getDistanceToEntity(target) > maxRange.get()) {
            return;
        }
        if (onlyOnClick.get() && !Mouse.isButtonDown(0)) {
            return;
        }
        if (!isHoldingSword()) {
            return;
        }

        long now = System.currentTimeMillis();
        if (blocking || pendingBlock || now < nextAllowedAt) {
            return;
        }

        // occasional intentional skip so blockhit rhythm is never 100% mechanical
        if (ThreadLocalRandom.current().nextDouble() < (imperfection.get() / 100.0)) {
            nextAllowedAt = now + (long) cooldownMs.get();
            return;
        }

        long preDelay = ThreadLocalRandom.current().nextLong(12L, 38L);
        if (pingAware.get()) {
            long ping = getPlayerPingMs();
            // slight offset for higher ping so the block overlaps the enemy trade window
            preDelay += Math.min(45L, ping / 6L);
        }

        pendingBlock = true;
        blockStartAt = now + preDelay;
    }

    @EventTarget
    public void onTick(TickEvent e) {
        if (mc.thePlayer == null || mc.theWorld == null || mc.gameSettings == null) {
            blocking = false;
            pendingBlock = false;
            return;
        }

        if (mc.currentScreen != null || !isHoldingSword() || (onlyOnClick.get() && !Mouse.isButtonDown(0))) {
            if (blocking) {
                releaseBlockKey();
            }
            pendingBlock = false;
            return;
        }

        long now = System.currentTimeMillis();
        int useKey = mc.gameSettings.keyBindUseItem.getKeyCode();

        if (pendingBlock && now >= blockStartAt) {
            pendingBlock = false;
            blocking = true;
            KeyBinding.setKeyBindState(useKey, true);
            blockEndAt = now + sampleDelay(holdMinMs.get(), holdMaxMs.get());
            return;
        }

        if (blocking) {
            if (now >= blockEndAt) {
                releaseBlockKey();
                nextAllowedAt = now + (long) cooldownMs.get() + ThreadLocalRandom.current().nextLong(0L, 65L);
            } else {
                KeyBinding.setKeyBindState(useKey, true);
            }
        }
    }

    private void releaseBlockKey() {
        blocking = false;
        if (mc.gameSettings != null) {
            int useKey = mc.gameSettings.keyBindUseItem.getKeyCode();
            KeyBinding.setKeyBindState(useKey, Mouse.isButtonDown(1));
        }
    }

    private boolean isHoldingSword() {
        ItemStack held = mc.thePlayer.getHeldItem();
        return held != null && held.getItem() instanceof ItemSword;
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

    private long sampleDelay(float minVal, float maxVal) {
        long lo = (long) Math.min(minVal, maxVal);
        long hi = (long) Math.max(minVal, maxVal);
        if (hi <= lo) {
            return lo;
        }
        return ThreadLocalRandom.current().nextLong(lo, hi + 1L);
    }
}
