package wtf.demise.features.modules.impl.legit;

import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemSword;
import net.minecraft.network.play.server.S08PacketPlayerPosLook;
import net.minecraft.util.MathHelper;
import org.lwjglx.input.Mouse;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.misc.TickEvent;
import wtf.demise.events.impl.packet.PacketEvent;
import wtf.demise.events.impl.player.AttackEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.ModeValue;
import wtf.demise.features.values.impl.SliderValue;

import java.util.concurrent.ThreadLocalRandom;

@ModuleInfo(name = "AutoBlock", description = "Humanized ping-aware blockhitting during sword trades.")
public class AutoBlock extends Module {
    private final ModeValue mode = new ModeValue("Mode", new String[]{"Legit", "QuickTap"}, "QuickTap", this);
    private final SliderValue maxRange = new SliderValue("Max range", 3.6f, 2.5f, 4.5f, 0.1f, this);
    private final SliderValue holdMinMs = new SliderValue("Block hold min (ms)", 45.0f, 20.0f, 150.0f, 5.0f, this);
    private final SliderValue holdMaxMs = new SliderValue("Block hold max (ms)", 80.0f, 25.0f, 200.0f, 5.0f, this);
    private final SliderValue cooldownMs = new SliderValue("Cooldown (ms)", 120.0f, 50.0f, 400.0f, 10.0f, this);
    private final SliderValue imperfection = new SliderValue("Imperfection (%)", 10.0f, 0.0f, 50.0f, 5.0f, this);
    private final BoolValue pingAware = new BoolValue("Ping-aware timing", true, this);
    private final BoolValue onlyOnClick = new BoolValue("Only while clicking", true, this);
    private final SliderValue quickTapChance = new SliderValue("Quick tap (%)", 90.0f, 10.0f, 100.0f, 5.0f, this, () -> mode.is("QuickTap"));
    private final SliderValue quickTapHoldMs = new SliderValue("Quick tap hold (ms)", 18.0f, 8.0f, 45.0f, 2.0f, this, () -> mode.is("QuickTap"));
    private final SliderValue maxTapStreak = new SliderValue("Max tap streak", 6.0f, 1.0f, 10.0f, 1.0f, this, () -> mode.is("QuickTap"));
    private final BoolValue setbackBackoff = new BoolValue("Setback backoff", true, this, () -> mode.is("QuickTap"));

    private boolean blocking = false;
    private boolean pendingBlock = false;
    private boolean currentIsQuickTap = false;
    private int tapStreak = 0;
    private long blockStartAt = 0L;
    private long blockEndAt = 0L;
    private long nextAllowedAt = 0L;
    private long quickTapBackoffUntil = 0L;
    private long lastTradeAt = 0L;
    private boolean idleResetActive = false;

    @Override
    public void onDisable() {
        releaseBlockKey();
        pendingBlock = false;
        currentIsQuickTap = false;
        idleResetActive = false;
        tapStreak = 0;
    }

    @EventTarget
    public void onPacket(PacketEvent e) {
        if (!mode.is("QuickTap") || !setbackBackoff.get() || mc.thePlayer == null) {
            return;
        }
        // back off from 1-tick taps if the server sends a position setback
        if (e.getPacket() instanceof S08PacketPlayerPosLook) {
            quickTapBackoffUntil = System.currentTimeMillis() + 3500L;
            tapStreak = 0;
        }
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
        lastTradeAt = now;
        if (blocking || pendingBlock || now < nextAllowedAt) {
            return;
        }
        idleResetActive = false;

        // occasional intentional skip so blockhit rhythm is never 100% mechanical
        if (ThreadLocalRandom.current().nextDouble() < (imperfection.get() / 100.0)) {
            tapStreak = 0;
            nextAllowedAt = now + (long) cooldownMs.get();
            return;
        }

        currentIsQuickTap = shouldUseQuickTap(now);
        long preDelay = currentIsQuickTap
                ? ThreadLocalRandom.current().nextLong(4L, 16L)
                : ThreadLocalRandom.current().nextLong(12L, 38L);
        if (pingAware.get()) {
            long ping = getPlayerPingMs();
            // slight offset for higher ping so the block overlaps the enemy trade window
            long maxOffset = currentIsQuickTap ? 35L : 45L;
            preDelay += Math.min(maxOffset, ping / 6L);
        }

        pendingBlock = true;
        blockStartAt = now + preDelay;
    }

    @EventTarget
    public void onTick(TickEvent e) {
        if (mc.thePlayer == null || mc.theWorld == null || mc.gameSettings == null) {
            blocking = false;
            pendingBlock = false;
            currentIsQuickTap = false;
            return;
        }

        long now = System.currentTimeMillis();
        if (mc.thePlayer.hurtTime > 0) {
            lastTradeAt = now;
        }
        int useKey = mc.gameSettings.keyBindUseItem.getKeyCode();

        if (mc.currentScreen != null || !isHoldingSword()) {
            if (blocking) {
                releaseBlockKey();
            }
            pendingBlock = false;
            currentIsQuickTap = false;
            idleResetActive = false;
            return;
        }

        // if user stopped clicking while not being hit and we built a quick-tap streak, do one short normal block to reset ac buffer
        if (mode.is("QuickTap") && tapStreak > 0 && !blocking && !pendingBlock
                && !Mouse.isButtonDown(0) && mc.thePlayer.hurtTime == 0 && now - lastTradeAt >= 450L) {
            tapStreak = 0;
            blocking = true;
            idleResetActive = true;
            KeyBinding.setKeyBindState(useKey, true);
            blockEndAt = now + ThreadLocalRandom.current().nextLong(40L, 66L);
            return;
        }

        if (!idleResetActive && onlyOnClick.get() && !Mouse.isButtonDown(0)) {
            if (blocking) {
                releaseBlockKey();
            }
            pendingBlock = false;
            currentIsQuickTap = false;
            return;
        }

        if (pendingBlock && now >= blockStartAt) {
            pendingBlock = false;
            blocking = true;
            KeyBinding.setKeyBindState(useKey, true);
            if (currentIsQuickTap) {
                tapStreak++;
                long jitteredTap = (long) quickTapHoldMs.get() + ThreadLocalRandom.current().nextLong(-3L, 5L);
                blockEndAt = now + Math.max(10L, jitteredTap);
            } else {
                // when not actively being hit, hold slightly longer to clear buffer cleanly; mid-trade stays crisp
                tapStreak = 0;
                if (mode.is("QuickTap")) {
                    blockEndAt = mc.thePlayer.hurtTime == 0
                            ? now + ThreadLocalRandom.current().nextLong(38L, 56L)
                            : now + ThreadLocalRandom.current().nextLong(24L, 35L);
                } else {
                    blockEndAt = now + sampleDelay(holdMinMs.get(), holdMaxMs.get());
                }
            }
            return;
        }

        if (blocking) {
            if (now >= blockEndAt) {
                releaseBlockKey();
                long baseCd = currentIsQuickTap ? Math.max(30L, (long) (cooldownMs.get() * 0.45f)) : (long) cooldownMs.get();
                long cdJitter = currentIsQuickTap ? ThreadLocalRandom.current().nextLong(0L, 20L) : ThreadLocalRandom.current().nextLong(0L, 30L);
                nextAllowedAt = now + baseCd + cdJitter;
                currentIsQuickTap = false;
                idleResetActive = false;
            } else {
                KeyBinding.setKeyBindState(useKey, true);
            }
        }
    }

    private boolean shouldUseQuickTap(long now) {
        if (!mode.is("QuickTap") || now < quickTapBackoffUntil) {
            return false;
        }
        if (tapStreak >= (int) maxTapStreak.get()) {
            return false;
        }
        return ThreadLocalRandom.current().nextDouble() < (quickTapChance.get() / 100.0);
    }

    private void releaseBlockKey() {
        blocking = false;
        if (mc.gameSettings != null) {
            int useKey = mc.gameSettings.keyBindUseItem.getKeyCode();
            KeyBinding.setKeyBindState(useKey, Mouse.isButtonDown(1));
        }
    }

    public boolean isBlockingNow() {
        return blocking;
    }

    public boolean isQuickTapMode() {
        return mode.is("QuickTap");
    }

    public int getTapStreak() {
        return tapStreak;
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
