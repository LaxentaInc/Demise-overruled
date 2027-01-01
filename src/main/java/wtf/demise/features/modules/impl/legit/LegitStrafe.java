package wtf.demise.features.modules.impl.legit;

import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.MathHelper;
import wtf.demise.events.annotations.EventPriority;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.player.MoveInputEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.SliderValue;
import wtf.demise.utils.player.PlayerUtils;

import java.util.concurrent.ThreadLocalRandom;

@ModuleInfo(name = "LegitStrafe", description = "Unpredictable A/D strafe shuffles and multi-tap feints away from the target's aim.")
public class LegitStrafe extends Module {
    private final SliderValue range = new SliderValue("Range", 5.0f, 3.0f, 7.0f, 0.2f, this);
    private final SliderValue quickTapMs = new SliderValue("Quick tap (ms)", 200.0f, 100.0f, 350.0f, 10.0f, this);
    private final SliderValue holdMs = new SliderValue("Hold / shuffle (ms)", 340.0f, 200.0f, 550.0f, 10.0f, this);
    private final BoolValue awayBias = new BoolValue("Bias away from aim", true, this);

    // 1.0 = left (A), -1.0 = right (D), 0.0 = brief neutral micro-gap
    private float currentStrafe = 0.0f;
    private long phaseEndAt = 0L;
    private int repeatRemaining = 0;
    private float repeatDir = 1.0f;
    private boolean inGap = false;

    @Override
    public void onDisable() {
        currentStrafe = 0.0f;
        phaseEndAt = 0L;
        repeatRemaining = 0;
        inGap = false;
    }

    @EventTarget
    @EventPriority(3)
    public void onMoveInput(MoveInputEvent event) {
        if (mc.thePlayer == null || mc.theWorld == null || mc.currentScreen != null) {
            return;
        }

        // always respect manual A/D overrides
        if (mc.gameSettings.keyBindLeft.isKeyDown()) {
            event.setStrafe(1.0f);
            return;
        }
        if (mc.gameSettings.keyBindRight.isKeyDown()) {
            event.setStrafe(-1.0f);
            return;
        }

        if (event.getForward() <= 0.0f) {
            return;
        }

        EntityLivingBase target = resolveTarget();
        if (target == null) {
            currentStrafe = 0.0f;
            phaseEndAt = 0L;
            return;
        }

        long now = System.currentTimeMillis();
        if (now >= phaseEndAt || currentStrafe == 0.0f && !inGap) {
            advanceWeavePhase(target, now);
        }

        event.setStrafe(currentStrafe);
    }

    private void advanceWeavePhase(EntityLivingBase target, long now) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();

        // after a micro-gap inside a 2x/3x feint, push the same direction again
        if (inGap && repeatRemaining > 0) {
            inGap = false;
            repeatRemaining--;
            currentStrafe = repeatDir;
            long tap = jitterMs(quickTapMs.get(), 0.85, 1.15);
            phaseEndAt = now + tap;
            return;
        }

        // if we still have repeats queued in the same direction, insert a short 55-95ms neutral release so it looks like real double/triple tapping
        if (repeatRemaining > 0) {
            inGap = true;
            currentStrafe = 0.0f;
            phaseEndAt = now + rng.nextLong(55L, 95L);
            return;
        }

        inGap = false;
        float preferredDir = computeAwayDirection(target);

        // alternate between opposite quick-taps, 300-400ms shuffles, and 2-3x same-side feints
        int roll = rng.nextInt(100);
        if (roll < 35) {
            // 2-3x feint to one side before snapping back
            repeatDir = (currentStrafe != 0.0f && rng.nextInt(100) < 70) ? -currentStrafe : preferredDir;
            repeatRemaining = rng.nextInt(1, 3); // 1 or 2 extra taps = 2x or 3x total
            currentStrafe = repeatDir;
            phaseEndAt = now + jitterMs(quickTapMs.get(), 0.85, 1.15);
        } else if (roll < 70) {
            // crisp 200ms-ish alternating quick tap
            currentStrafe = (currentStrafe != 0.0f) ? -currentStrafe : preferredDir;
            phaseEndAt = now + jitterMs(quickTapMs.get(), 0.85, 1.20);
        } else {
            // 300-400ms longer shuffle hold, biased away from their crosshair
            currentStrafe = (rng.nextInt(100) < 65) ? preferredDir : -preferredDir;
            phaseEndAt = now + jitterMs(holdMs.get(), 0.85, 1.18);
        }
    }

    private float computeAwayDirection(EntityLivingBase target) {
        if (!awayBias.get()) {
            return ThreadLocalRandom.current().nextBoolean() ? 1.0f : -1.0f;
        }
        float angleToUs = (float) (MathHelper.atan2(mc.thePlayer.posZ - target.posZ, mc.thePlayer.posX - target.posX) * 180.0 / Math.PI - 90.0);
        float diff = MathHelper.wrapAngleTo180_float(angleToUs - target.rotationYawHead);
        // if we are already on their left (diff > 0), strafe left (1.0f) to stay away from their center, and vice versa
        if (Math.abs(diff) < 8.0f) {
            return ThreadLocalRandom.current().nextBoolean() ? 1.0f : -1.0f;
        }
        return diff > 0.0f ? 1.0f : -1.0f;
    }

    private EntityLivingBase resolveTarget() {
        AimAssist aimAssist = getModule(AimAssist.class);
        if (aimAssist != null && aimAssist.isEnabled() && aimAssist.getTarget() != null) {
            EntityLivingBase t = aimAssist.getTarget();
            if (!t.isDead && t.getHealth() > 0.0f && mc.thePlayer.getDistanceToEntity(t) <= range.get()) {
                return t;
            }
        }
        return PlayerUtils.getTarget(range.get(), false);
    }

    private long jitterMs(float baseMs, double minScale, double maxScale) {
        long lo = Math.max(60L, Math.round(baseMs * minScale));
        long hi = Math.max(lo + 10L, Math.round(baseMs * maxScale));
        return ThreadLocalRandom.current().nextLong(lo, hi + 1L);
    }
}
