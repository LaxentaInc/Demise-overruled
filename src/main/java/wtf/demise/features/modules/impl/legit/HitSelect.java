package wtf.demise.features.modules.impl.legit;

import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.MathHelper;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.misc.TickEvent;
import wtf.demise.events.impl.player.MoveInputEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.SliderValue;
import wtf.demise.utils.math.TimerUtils;
import wtf.demise.utils.player.PlayerUtils;

@ModuleInfo(name = "HitSelect", description = "Tick-accurate hit selection with i-frame pacing and trade retaliation.")
public class HitSelect extends Module {
    private final SliderValue maxWaitTicks = new SliderValue("Max wait ticks", 6, 2, 15, 1, this);
    private final SliderValue engageRange = new SliderValue("Engage range", 3.2f, 2.0f, 4.5f, 0.1f, this);
    private final SliderValue healthThreshold = new SliderValue("Health threshold", 14, 4, 20, 1, this);
    private final BoolValue comboPacing = new BoolValue("Combo pacing", true, this);
    private final BoolValue wTapOnRetaliate = new BoolValue("W-Tap on retaliate", true, this);
    private final BoolValue teamCheck = new BoolValue("Team check", false, this);

    // consumed by minecraft.clickmouse() to suppress wasted clicks
    public boolean blockClicking;

    private enum Phase {
        OPENING,
        COMBO_SUSTAIN,
        TRADE
    }

    private Phase currentPhase = Phase.OPENING;
    private EntityLivingBase lastTarget;
    private int ticksInRange;
    private int lastPlayerHurtTime;
    private int lastTargetHurtTime;
    private boolean wTapThisTick;

    private int retaliateTicksLeft;
    private int ticksSinceOurLastHit;
    private int tradeTicksLeft;

    private final TimerUtils disengageTimer = new TimerUtils();
    private final TimerUtils idleTimer = new TimerUtils();
    private boolean wasInRange;

    @Override
    public void onEnable() {
        resetState();
    }

    @Override
    public void onDisable() {
        resetState();
    }

    private void resetState() {
        blockClicking = false;
        currentPhase = Phase.OPENING;
        lastTarget = null;
        ticksInRange = 0;
        lastPlayerHurtTime = 0;
        lastTargetHurtTime = 0;
        wTapThisTick = false;
        retaliateTicksLeft = 0;
        ticksSinceOurLastHit = 0;
        tradeTicksLeft = 0;
        wasInRange = false;
        idleTimer.reset();
        disengageTimer.reset();
    }

    @EventTarget
    public void onTick(TickEvent e) {
        if (mc.thePlayer == null || mc.theWorld == null || mc.currentScreen != null) {
            blockClicking = false;
            return;
        }

        EntityLivingBase target = PlayerUtils.getTarget(8, teamCheck.get());
        if (target == null) {
            resetState();
            return;
        }

        if (target != lastTarget) {
            resetState();
            lastTarget = target;
        }

        // only engage hitselect when the opponent is roughly facing us
        float angleToUs = (float) (MathHelper.atan2(mc.thePlayer.posZ - target.posZ, mc.thePlayer.posX - target.posX) * 180.0 / Math.PI - 90.0);
        float facingDiff = Math.abs(MathHelper.wrapAngleTo180_float(angleToUs - target.rotationYawHead));
        if (facingDiff > 120.0f) {
            blockClicking = false;
            ticksInRange = 0;
            return;
        }

        double distance = PlayerUtils.getDistanceToEntityBox(target);

        boolean playerJustGotHit = mc.thePlayer.hurtTime > lastPlayerHurtTime;
        boolean targetJustGotHit = target.hurtTime > lastTargetHurtTime;
        lastPlayerHurtTime = mc.thePlayer.hurtTime;
        lastTargetHurtTime = target.hurtTime;

        if (mc.thePlayer.hurtTime > 0 || target.hurtTime > 0) {
            idleTimer.reset();
        }

        if (idleTimer.hasTimeElapsed(800)) {
            currentPhase = Phase.OPENING;
            ticksSinceOurLastHit = 0;
            ticksInRange = 0;
            retaliateTicksLeft = 0;
        }

        if (targetJustGotHit) {
            ticksSinceOurLastHit = 0;
        } else {
            ticksSinceOurLastHit++;
        }

        if (distance <= engageRange.get()) {
            ticksInRange++;
            wasInRange = true;
            disengageTimer.reset();
        } else {
            if (wasInRange && !disengageTimer.hasTimeElapsed(450)) {
                blockClicking = false;
                return;
            }
            blockClicking = false;
            ticksInRange = 0;
            retaliateTicksLeft = 0;
            return;
        }

        boolean lowHealth = mc.thePlayer.getHealth() < healthThreshold.get();

        switch (currentPhase) {
            case OPENING: {
                if (lowHealth) {
                    blockClicking = false;
                    if (targetJustGotHit) {
                        currentPhase = Phase.COMBO_SUSTAIN;
                    }
                    return;
                }

                if (playerJustGotHit) {
                    retaliateTicksLeft = 5;
                    if (wTapOnRetaliate.get()) {
                        wTapThisTick = true;
                    }
                }

                if (retaliateTicksLeft > 0) {
                    retaliateTicksLeft--;
                    blockClicking = false;
                    if (targetJustGotHit) {
                        currentPhase = Phase.COMBO_SUSTAIN;
                        retaliateTicksLeft = 0;
                    }
                    return;
                }

                if (ticksInRange >= (int) maxWaitTicks.get()) {
                    blockClicking = false;
                    if (targetJustGotHit) {
                        currentPhase = Phase.COMBO_SUSTAIN;
                    }
                    return;
                }

                blockClicking = true;
                break;
            }

            case COMBO_SUSTAIN: {
                if (playerJustGotHit) {
                    currentPhase = Phase.TRADE;
                    tradeTicksLeft = 5;
                    blockClicking = false;
                    return;
                }

                if (ticksSinceOurLastHit > 15) {
                    currentPhase = Phase.OPENING;
                    ticksInRange = 0;
                    retaliateTicksLeft = 0;
                    blockClicking = true;
                    return;
                }

                // suppress wasted clicks while target still has >2 ticks of i-frames
                if (comboPacing.get() && target.hurtTime > 2) {
                    blockClicking = true;
                } else {
                    blockClicking = false;
                }
                break;
            }

            case TRADE: {
                tradeTicksLeft--;
                blockClicking = false;

                if (targetJustGotHit) {
                    currentPhase = Phase.COMBO_SUSTAIN;
                    return;
                }

                if (tradeTicksLeft <= 0) {
                    if (lowHealth) {
                        currentPhase = Phase.COMBO_SUSTAIN;
                    } else {
                        currentPhase = Phase.OPENING;
                        ticksInRange = 0;
                        retaliateTicksLeft = 0;
                    }
                }
                break;
            }
        }
    }

    @EventTarget
    public void onMovementInput(MoveInputEvent e) {
        if (wTapThisTick) {
            e.setForward(0);
            wTapThisTick = false;
        }
    }
}
