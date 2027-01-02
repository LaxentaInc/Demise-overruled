package wtf.demise.features.modules.impl.legit;

import net.minecraft.client.gui.inventory.GuiContainer;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.item.ItemBow;
import net.minecraft.item.ItemBucketMilk;
import net.minecraft.item.ItemFood;
import net.minecraft.item.ItemPotion;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemSword;
import net.minecraft.util.MovingObjectPosition;
import org.lwjglx.input.Mouse;
import wtf.demise.Demise;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.misc.TickEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.modules.impl.movement.TellyBridge;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.SliderValue;

import java.io.IOException;
import java.util.concurrent.ThreadLocalRandom;

@ModuleInfo(name = "AutoClicker", description = "Automatically clicks with humanized sub-tick timing.")
public class AutoClicker extends Module {
    private final BoolValue left = new BoolValue("Left click", true, this);
    private final SliderValue leftMinCps = new SliderValue("Left min CPS", 10.0f, 1.0f, 25.0f, 0.5f, this, left::get);
    private final SliderValue leftMaxCps = new SliderValue("Left max CPS", 14.0f, 1.0f, 25.0f, 0.5f, this, left::get);
    private final BoolValue breakBlocks = new BoolValue("Break blocks (left)", true, this, left::get);

    private final BoolValue right = new BoolValue("Right click", true, this);
    private final SliderValue rightMinCps = new SliderValue("Right min CPS", 12.0f, 1.0f, 25.0f, 0.5f, this, right::get);
    private final SliderValue rightMaxCps = new SliderValue("Right max CPS", 16.0f, 1.0f, 25.0f, 0.5f, this, right::get);
    private final BoolValue inventoryClick = new BoolValue("Inventory click", false, this);

    private long nextLeftClickMs = 0L;
    private long nextRightClickMs = 0L;
    private double leftDriftCps = 0.0;
    private double rightDriftCps = 0.0;
    private long nextLeftDriftMs = 0L;
    private long nextRightDriftMs = 0L;
    private boolean wasLeftDown = false;
    private boolean wasRightDown = false;

    @Override
    public void onEnable() {
        resetState();
    }

    @Override
    public void onDisable() {
        resetState();
        if (mc.gameSettings != null) {
            KeyBinding.setKeyBindState(mc.gameSettings.keyBindAttack.getKeyCode(), false);
            KeyBinding.setKeyBindState(mc.gameSettings.keyBindUseItem.getKeyCode(), false);
        }
    }

    @EventTarget
    public void onTick(TickEvent e) {
        if (mc.thePlayer == null || mc.theWorld == null) {
            wasLeftDown = false;
            wasRightDown = false;
            return;
        }

        long now = System.currentTimeMillis();

        if (mc.currentScreen != null) {
            if (inventoryClick.get() && mc.currentScreen instanceof GuiContainer) {
                handleContainerClick(now, (GuiContainer) mc.currentScreen);
            } else {
                wasLeftDown = false;
                wasRightDown = false;
            }
            return;
        }

        if (!mc.inGameHasFocus) {
            wasLeftDown = false;
            wasRightDown = false;
            return;
        }

        if (left.get()) {
            TellyBridge tb = getModule(TellyBridge.class);
            CornerTrap ct = getModule(CornerTrap.class);
            if ((tb != null && tb.isActive()) || (ct != null && ct.isTrapping())) {
                return;
            }
            handleLeftClick(now);
        } else {
            wasLeftDown = false;
        }

        if (right.get()) {
            CornerTrap ct = getModule(CornerTrap.class);
            if (ct != null && ct.isTrapping()) {
                return;
            }
            handleRightClick(now);
        } else {
            wasRightDown = false;
        }
    }

    private void handleLeftClick(long now) {
        int attackKey = mc.gameSettings.keyBindAttack.getKeyCode();
        boolean physicalDown = Mouse.isButtonDown(0);

        if (!physicalDown) {
            wasLeftDown = false;
            if (mc.playerController != null && !mc.playerController.getIsHittingBlock()) {
                KeyBinding.setKeyBindState(attackKey, false);
            }
            return;
        }

        // keep vanilla attack key held while mining blocks so break progress never resets
        boolean lookingAtBlock = mc.objectMouseOver != null
                && mc.objectMouseOver.typeOfHit == MovingObjectPosition.MovingObjectType.BLOCK;
        boolean activelyMining = breakBlocks.get()
                && ((mc.playerController != null && mc.playerController.getIsHittingBlock()) || lookingAtBlock);

        if (activelyMining) {
            KeyBinding.setKeyBindState(attackKey, true);
            wasLeftDown = false;
            return;
        }

        // pause left clicks whenever using an item (including sword block) so pressTime never piles up
        if (mc.thePlayer.isUsingItem()) {
            wasLeftDown = false;
            return;
        }

        // release held attack state so runTick only executes our queued pressTime clicks
        KeyBinding.setKeyBindState(attackKey, false);

        if (!wasLeftDown) {
            wasLeftDown = true;
            leftDriftCps = pickCenterCps(leftMinCps.get(), leftMaxCps.get());
            nextLeftDriftMs = now + ThreadLocalRandom.current().nextLong(450L, 1100L);
            // wait one natural interval from the initial physical press before auto-clicking
            nextLeftClickMs = now + sampleHumanIntervalMs(leftMinCps.get(), leftMaxCps.get(), true);
            return;
        }

        if (now >= nextLeftDriftMs) {
            leftDriftCps = pickCenterCps(leftMinCps.get(), leftMaxCps.get());
            nextLeftDriftMs = now + ThreadLocalRandom.current().nextLong(450L, 1100L);
        }

        // queue clicks at runTick start; cap to 1 per tick below 19 cps to prevent 0ms double-clicks
        int maxPerTick = Math.max(leftMinCps.get(), leftMaxCps.get()) >= 19.0f ? 2 : 1;
        int clicksThisTick = 0;
        while (now >= nextLeftClickMs && clicksThisTick < maxPerTick) {
            KeyBinding.onTick(attackKey);
            clicksThisTick++;
            nextLeftClickMs += sampleHumanIntervalMs(leftMinCps.get(), leftMaxCps.get(), true);
        }
        if (nextLeftClickMs < now - 80L) {
            nextLeftClickMs = now + sampleHumanIntervalMs(leftMinCps.get(), leftMaxCps.get(), true);
        }
    }

    private void handleRightClick(long now) {
        int useKey = mc.gameSettings.keyBindUseItem.getKeyCode();
        boolean physicalDown = Mouse.isButtonDown(1);

        ItemStack held = mc.thePlayer.getHeldItem();
        boolean holdUseItem = held != null && (held.getItem() instanceof ItemSword
                || held.getItem() instanceof ItemBow
                || held.getItem() instanceof ItemFood
                || held.getItem() instanceof ItemPotion
                || held.getItem() instanceof ItemBucketMilk);

        if (!physicalDown || holdUseItem || mc.thePlayer.isUsingItem()) {
            wasRightDown = false;
            if (!physicalDown) {
                KeyBinding.setKeyBindState(useKey, false);
            }
            return;
        }

        KeyBinding.setKeyBindState(useKey, false);

        if (!wasRightDown) {
            wasRightDown = true;
            rightDriftCps = pickCenterCps(rightMinCps.get(), rightMaxCps.get());
            nextRightDriftMs = now + ThreadLocalRandom.current().nextLong(450L, 1100L);
            nextRightClickMs = now + sampleHumanIntervalMs(rightMinCps.get(), rightMaxCps.get(), false);
            return;
        }

        if (now >= nextRightDriftMs) {
            rightDriftCps = pickCenterCps(rightMinCps.get(), rightMaxCps.get());
            nextRightDriftMs = now + ThreadLocalRandom.current().nextLong(450L, 1100L);
        }

        int clicksThisTick = 0;
        while (now >= nextRightClickMs && clicksThisTick < 2) {
            KeyBinding.onTick(useKey);
            clicksThisTick++;
            nextRightClickMs += sampleHumanIntervalMs(rightMinCps.get(), rightMaxCps.get(), false);
        }
        if (nextRightClickMs < now - 100L) {
            nextRightClickMs = now + sampleHumanIntervalMs(rightMinCps.get(), rightMaxCps.get(), false);
        }
    }

    private double pickCenterCps(float minVal, float maxVal) {
        double lo = Math.min(minVal, maxVal);
        double hi = Math.max(minVal, maxVal);
        if (hi - lo < 0.05) {
            return lo;
        }
        return ThreadLocalRandom.current().nextDouble(lo, hi);
    }

    private long sampleHumanIntervalMs(float minVal, float maxVal, boolean isLeft) {
        double lo = Math.max(1.0, Math.min(minVal, maxVal));
        double hi = Math.max(lo, Math.max(minVal, maxVal));
        double centerCps = isLeft ? leftDriftCps : rightDriftCps;
        if (centerCps < lo || centerCps > hi) {
            centerCps = (lo + hi) * 0.5;
        }

        double baseMs = 1000.0 / centerCps;
        double minMs = 1000.0 / (hi + 1.5);
        double maxMs = 1000.0 / Math.max(1.0, lo - 1.0);

        // gaussian jitter around the drifting cps target avoids flat uniform click distributions
        double gauss = ThreadLocalRandom.current().nextGaussian();
        double jitter = gauss * (baseMs * 0.14);

        // occasional slight hesitation mimics natural finger fatigue
        if (ThreadLocalRandom.current().nextDouble() < 0.06) {
            jitter += ThreadLocalRandom.current().nextDouble(12.0, 28.0);
        }

        long interval = Math.round(baseMs + jitter);
        return Math.max(Math.round(minMs), Math.min(Math.round(maxMs), interval));
    }

    private void handleContainerClick(long now, GuiContainer container) {
        int mouseX = Mouse.getX() * container.width / Math.max(1, mc.displayWidth);
        int mouseY = container.height - Mouse.getY() * container.height / Math.max(1, mc.displayHeight) - 1;

        if (left.get() && Mouse.isButtonDown(0)) {
            if (!wasLeftDown) {
                wasLeftDown = true;
                leftDriftCps = pickCenterCps(leftMinCps.get(), leftMaxCps.get());
                nextLeftDriftMs = now + ThreadLocalRandom.current().nextLong(450L, 1100L);
                nextLeftClickMs = now + sampleHumanIntervalMs(leftMinCps.get(), leftMaxCps.get(), true);
            } else {
                if (now >= nextLeftDriftMs) {
                    leftDriftCps = pickCenterCps(leftMinCps.get(), leftMaxCps.get());
                    nextLeftDriftMs = now + ThreadLocalRandom.current().nextLong(450L, 1100L);
                }
                int clicks = 0;
                while (now >= nextLeftClickMs && clicks < 2) {
                    dispatchContainerMouseClick(container, mouseX, mouseY, 0);
                    clicks++;
                    nextLeftClickMs += sampleHumanIntervalMs(leftMinCps.get(), leftMaxCps.get(), true);
                }
                if (nextLeftClickMs < now - 100L) {
                    nextLeftClickMs = now + sampleHumanIntervalMs(leftMinCps.get(), leftMaxCps.get(), true);
                }
            }
        } else {
            wasLeftDown = false;
        }

        if (right.get() && Mouse.isButtonDown(1)) {
            if (!wasRightDown) {
                wasRightDown = true;
                rightDriftCps = pickCenterCps(rightMinCps.get(), rightMaxCps.get());
                nextRightDriftMs = now + ThreadLocalRandom.current().nextLong(450L, 1100L);
                nextRightClickMs = now + sampleHumanIntervalMs(rightMinCps.get(), rightMaxCps.get(), false);
            } else {
                if (now >= nextRightDriftMs) {
                    rightDriftCps = pickCenterCps(rightMinCps.get(), rightMaxCps.get());
                    nextRightDriftMs = now + ThreadLocalRandom.current().nextLong(450L, 1100L);
                }
                int clicks = 0;
                while (now >= nextRightClickMs && clicks < 2) {
                    dispatchContainerMouseClick(container, mouseX, mouseY, 1);
                    clicks++;
                    nextRightClickMs += sampleHumanIntervalMs(rightMinCps.get(), rightMaxCps.get(), false);
                }
                if (nextRightClickMs < now - 100L) {
                    nextRightClickMs = now + sampleHumanIntervalMs(rightMinCps.get(), rightMaxCps.get(), false);
                }
            }
        } else {
            wasRightDown = false;
        }
    }

    private void dispatchContainerMouseClick(GuiContainer container, int mouseX, int mouseY, int button) {
        try {
            container.mouseClicked(mouseX, mouseY, button);
        } catch (IOException ex) {
            Demise.LOGGER.error("failed to dispatch inventory click in autoclicker", ex);
        }
    }

    private void resetState() {
        nextLeftClickMs = 0L;
        nextRightClickMs = 0L;
        nextLeftDriftMs = 0L;
        nextRightDriftMs = 0L;
        wasLeftDown = false;
        wasRightDown = false;
    }
}
