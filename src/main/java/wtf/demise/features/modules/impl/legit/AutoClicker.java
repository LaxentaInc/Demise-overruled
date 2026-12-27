package wtf.demise.features.modules.impl.legit;

import net.minecraft.client.settings.KeyBinding;
import net.minecraft.item.ItemBow;
import net.minecraft.item.ItemBucketMilk;
import net.minecraft.item.ItemFood;
import net.minecraft.item.ItemPotion;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemSword;
import org.lwjglx.input.Mouse;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.misc.GameEvent;
import wtf.demise.events.impl.misc.TickEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.modules.impl.movement.AutoBridge;
import wtf.demise.features.modules.impl.movement.TellyBridge;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.SliderValue;
import wtf.demise.utils.math.TimerUtils;

import java.util.concurrent.ThreadLocalRandom;

@ModuleInfo(name = "AutoClicker", description = "Automatically clicks.")
public class AutoClicker extends Module {
    private final BoolValue left = new BoolValue("Left click", true, this);
    private final SliderValue leftDelay = new SliderValue("Click delay (ms)", 33.0f, 10.0f, 100.0f, 1.0f, this, left::get);
    private final SliderValue leftRandom = new SliderValue("Random delay (ms)", 11.0f, 0.0f, 50.0f, 1.0f, this, left::get);
    private final BoolValue breakBlocks = new BoolValue("Break blocks (left)", true, this, left::get);

    private final BoolValue right = new BoolValue("Right click", true, this);
    private final SliderValue rightDelay = new SliderValue("Right delay (ms)", 33.0f, 10.0f, 100.0f, 1.0f, this, right::get);
    private final SliderValue rightRandom = new SliderValue("Right random (ms)", 11.0f, 0.0f, 50.0f, 1.0f, this, right::get);

    private final TimerUtils leftTimer = new TimerUtils();
    private final TimerUtils rightTimer = new TimerUtils();

    private long nextLeftDelay = 33;
    private long nextRightDelay = 33;

    @Override
    public void onEnable() {
        leftTimer.reset();
        rightTimer.reset();
        nextLeftDelay = calculateDelay(leftDelay.get(), leftRandom.get());
        nextRightDelay = calculateDelay(rightDelay.get(), rightRandom.get());
    }

    @Override
    public void onDisable() {
        // ensure attack and use keybindings are released cleanly when module is toggled off
        if (mc.gameSettings != null) {
            KeyBinding.setKeyBindState(mc.gameSettings.keyBindAttack.getKeyCode(), false);
            KeyBinding.setKeyBindState(mc.gameSettings.keyBindUseItem.getKeyCode(), false);
        }
    }

    @EventTarget
    public void onGame(GameEvent e) {
        // guard against click simulation while inside inventory menus, chat, or when window lost focus
        if (mc.thePlayer == null || mc.theWorld == null || mc.currentScreen != null || !mc.inGameHasFocus) {
            return;
        }
        TellyBridge tb = getModule(TellyBridge.class);
        AutoBridge ab = getModule(AutoBridge.class);
        if ((tb != null && tb.isActive()) || (ab != null && ab.isActive())) {
            return;
        }

        if (left.get()) {
            // poll physical left mouse button directly via lwjgl
            boolean isPhysicalLeftDown = Mouse.isButtonDown(0);

            if (isPhysicalLeftDown) {
                // allow block breaking to continue uninterrupted only when actively destroying a block
                boolean activelyMining = breakBlocks.get() && mc.playerController != null && mc.playerController.getIsHittingBlock();

                if (activelyMining) {
                    // maintain attack key state so mining progress is not reset by click pulses
                    KeyBinding.setKeyBindState(mc.gameSettings.keyBindAttack.getKeyCode(), true);
                } else {
                    // permit clicks while sword blocking but pause when eating food, drinking potions, or drawing bow
                    boolean isUsingNonSword = mc.thePlayer.isUsingItem() &&
                            (mc.thePlayer.getItemInUse() == null || !(mc.thePlayer.getItemInUse().getItem() instanceof ItemSword));

                    if (!isUsingNonSword) {
                        // ensure attack key state is ungrabbed when not actively mining so block hitting is not triggered
                        KeyBinding.setKeyBindState(mc.gameSettings.keyBindAttack.getKeyCode(), false);

                        if (leftTimer.hasTimeElapsed(nextLeftDelay)) {
                            // zero out counter before and after click to bypass native 10-tick air swing lockout
                            mc.leftClickCounter = 0;

                            // execute immediate attack through client click handler
                            mc.clickMouse();

                            // ensure counter remains clear to prevent miss penalty from stalling subsequent clicks
                            mc.leftClickCounter = 0;

                            leftTimer.reset();
                            nextLeftDelay = calculateDelay(leftDelay.get(), leftRandom.get());
                        }
                    }
                }
            } else {
                // ensure attack key is released when physical button is not depressed and not actively mining
                if (mc.gameSettings != null && mc.playerController != null && !mc.playerController.getIsHittingBlock()) {
                    KeyBinding.setKeyBindState(mc.gameSettings.keyBindAttack.getKeyCode(), false);
                }
            }
        }

        // right-click placement is handled in onTick so it enters runTick at the exact vanilla input phase
    }

    @EventTarget
    public void onTick(TickEvent e) {
        if (mc.thePlayer == null || mc.theWorld == null || mc.currentScreen != null || !mc.inGameHasFocus) {
            return;
        }
        TellyBridge tb = getModule(TellyBridge.class);
        AutoBridge ab = getModule(AutoBridge.class);
        if ((tb != null && tb.isActive()) || (ab != null && ab.isActive())) {
            return;
        }
        if (!right.get()) {
            return;
        }

        int useKey = mc.gameSettings.keyBindUseItem.getKeyCode();
        boolean isPhysicalRightDown = Mouse.isButtonDown(1);
        ItemStack held = mc.thePlayer.getHeldItem();
        boolean holdUseItem = held != null && (held.getItem() instanceof ItemSword
                || held.getItem() instanceof ItemBow
                || held.getItem() instanceof ItemFood
                || held.getItem() instanceof ItemPotion
                || held.getItem() instanceof ItemBucketMilk);

        if (isPhysicalRightDown && !holdUseItem) {
            if (!mc.thePlayer.isUsingItem()) {
                // clear held state so vanilla runTick line 1595 does not double-fire alongside pressTime
                KeyBinding.setKeyBindState(useKey, false);

                if (rightTimer.hasTimeElapsed(nextRightDelay)) {
                    // queue a single pressTime click just like an external os clicker so runTick executes rightClickMouse naturally
                    KeyBinding.onTick(useKey);
                    rightTimer.reset();
                    nextRightDelay = calculateDelay(rightDelay.get(), rightRandom.get());
                }
            }
        } else if (!isPhysicalRightDown) {
            KeyBinding.setKeyBindState(useKey, false);
        }
    }

    private long calculateDelay(float baseDelay, float randomDelay) {
        long base = (long) baseDelay;
        long rand = (long) randomDelay;
        if (rand <= 0) {
            return base;
        }
        return base + ThreadLocalRandom.current().nextLong(rand + 1);
    }
}
