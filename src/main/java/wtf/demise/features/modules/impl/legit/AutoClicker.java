package wtf.demise.features.modules.impl.legit;

import net.minecraft.client.settings.KeyBinding;
import net.minecraft.item.ItemSword;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import org.lwjglx.input.Mouse;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.misc.GameEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.SliderValue;
import wtf.demise.utils.math.TimerUtils;

import java.util.concurrent.ThreadLocalRandom;

@ModuleInfo(name = "AutoClicker", description = "Automatically clicks.")
public class AutoClicker extends Module {
    private final BoolValue left = new BoolValue("Left click", true, this);
    private final SliderValue lminCPS = new SliderValue("CPS (left min)", 9.0f, 1.0f, 20.0f, 0.5f, this, left::get);
    private final SliderValue lmaxCPS = new SliderValue("CPS (left max)", 12.0f, 1.0f, 20.0f, 0.5f, this, left::get);
    private final BoolValue breakBlocks = new BoolValue("Break blocks (left)", true, this, left::get);
    private final SliderValue jitter = new SliderValue("Jitter", 0.0f, 0.0f, 5.0f, 0.1f, this, left::get);
    private final BoolValue abnormalJitter = new BoolValue("Abnormal jitter", true, this, left::get);

    private final BoolValue right = new BoolValue("Right click", true, this);
    private final SliderValue rminCPS = new SliderValue("CPS (right min)", 10.0f, 1.0f, 20.0f, 0.5f, this, right::get);
    private final SliderValue rmaxCPS = new SliderValue("CPS (right max)", 13.0f, 1.0f, 20.0f, 0.5f, this, right::get);

    private final TimerUtils leftTimer = new TimerUtils();
    private final TimerUtils leftHoldTimer = new TimerUtils();
    private final TimerUtils rightTimer = new TimerUtils();
    private final TimerUtils rightHoldTimer = new TimerUtils();

    private long nextLeftDelay = 100;
    private long leftHoldDuration = 45;
    private boolean leftPendingRelease = false;

    private long nextRightDelay = 90;
    private long rightHoldDuration = 45;
    private boolean rightPendingRelease = false;

    private int leftClickCounter = 0;
    private int rightClickCounter = 0;

    @Override
    public void onEnable() {
        leftTimer.reset();
        leftHoldTimer.reset();
        rightTimer.reset();
        rightHoldTimer.reset();
        leftPendingRelease = false;
        rightPendingRelease = false;
        leftClickCounter = 0;
        rightClickCounter = 0;
    }

    @Override
    public void onDisable() {
        // ensure attack and use keybindings are released cleanly when module is toggled off
        if (mc.gameSettings != null) {
            KeyBinding.setKeyBindState(mc.gameSettings.keyBindAttack.getKeyCode(), false);
            KeyBinding.setKeyBindState(mc.gameSettings.keyBindUseItem.getKeyCode(), false);
        }
        leftPendingRelease = false;
        rightPendingRelease = false;
    }

    @EventTarget
    public void onGame(GameEvent e) {
        // guard against click simulation while inside inventory menus, chat, or when window lost focus
        if (mc.thePlayer == null || mc.theWorld == null || mc.currentScreen != null || !mc.inGameHasFocus) {
            return;
        }

        if (left.get()) {
            // poll physical left mouse button directly via lwjgl mouse polling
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

                            // calculate next delay with gaussian distribution and organic variance
                            nextLeftDelay = calculateNextDelay(lminCPS.get(), lmaxCPS.get(), true);

                            // apply subtle motor coordination cursor jitter if enabled
                            if (jitter.get() > 0.0f) {
                                applyJitter();
                            }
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

        if (right.get()) {
            // poll physical right mouse button directly via lwjgl
            boolean isPhysicalRightDown = Mouse.isButtonDown(1);

            if (isPhysicalRightDown) {
                if (rightTimer.hasTimeElapsed(nextRightDelay)) {
                    // clear native 4-tick right click cooldown delay
                    mc.rightClickDelayTimer = 0;

                    mc.rightClickMouse();

                    mc.rightClickDelayTimer = 0;

                    rightTimer.reset();

                    // calculate next right click delay
                    nextRightDelay = calculateNextDelay(rminCPS.get(), rmaxCPS.get(), false);
                }
            }
        }
    }

    private void applyJitter() {
        float strength = jitter.get();
        if (strength <= 0.0f) {
            return;
        }

        ThreadLocalRandom random = ThreadLocalRandom.current();
        float yawOffset;
        float pitchOffset;

        if (abnormalJitter.get()) {
            // abnormal hand spasm simulation: non-linear asymmetrical muscle twitch
            double angle = random.nextDouble(0, Math.PI * 2.0);
            double magnitude = (random.nextGaussian() * 0.45 + (random.nextBoolean() ? 0.35 : -0.35)) * strength;
            yawOffset = (float) (Math.cos(angle) * magnitude);
            pitchOffset = (float) (Math.sin(angle) * magnitude * 0.65);

            // occasional sudden micro-slip typical in high-tension pvp clicking
            if (random.nextDouble() < 0.15) {
                yawOffset += (random.nextBoolean() ? 0.6f : -0.6f) * strength;
            }
        } else {
            // standard gaussian cursor jitter
            yawOffset = (float) (random.nextGaussian() * 0.35 * strength);
            pitchOffset = (float) (random.nextGaussian() * 0.22 * strength);
        }

        mc.thePlayer.rotationYaw += yawOffset;
        mc.thePlayer.rotationPitch = MathHelper.clamp_float(mc.thePlayer.rotationPitch + pitchOffset, -90.0f, 90.0f);
    }

    private long calculateHoldDuration() {
        // human physical switch actuation hold duration follows a normal distribution centered at ~45ms
        double gaussian = ThreadLocalRandom.current().nextGaussian();
        long duration = (long) (45.0 + gaussian * 9.0);
        return Math.max(28L, Math.min(65L, duration));
    }

    private long calculateNextDelay(float minCps, float maxCps, boolean isLeft) {
        if (minCps > maxCps) {
            minCps = maxCps;
        }

        double meanCps = (minCps + maxCps) / 2.0;
        double stdDev = Math.max(0.4, (maxCps - minCps) / 3.2);

        // sample target cps from gaussian curve to produce organic human variance with positive skewness
        double targetCps = ThreadLocalRandom.current().nextGaussian() * stdDev + meanCps;
        targetCps = Math.max(1.0, Math.min(25.0, targetCps));

        long baseDelay = (long) (1000.0 / targetCps);

        // simulate authentic finger fatigue micro-pauses and debounce variations
        int count = isLeft ? ++leftClickCounter : ++rightClickCounter;
        if (count % ThreadLocalRandom.current().nextInt(14, 26) == 0) {
            // natural muscle reset pause (drops cps momentarily)
            baseDelay += ThreadLocalRandom.current().nextLong(35, 75);
        } else if (ThreadLocalRandom.current().nextDouble() < 0.10) {
            // slight double-tap acceleration
            baseDelay -= ThreadLocalRandom.current().nextLong(10, 22);
        }

        return Math.max(35L, baseDelay);
    }
}
