package wtf.demise.features.modules.impl.legit;

import net.minecraft.entity.EntityLivingBase;
import net.minecraft.network.play.server.S12PacketEntityVelocity;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.packet.PacketEvent;
import wtf.demise.events.impl.player.AttackEvent;
import wtf.demise.events.impl.player.MoveInputEvent;
import wtf.demise.events.impl.player.UpdateEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.SliderValue;
import wtf.demise.utils.math.MathUtils;
import wtf.demise.utils.math.TimerUtils;

@ModuleInfo(name = "JumpReset", description = "Automatically jump resets on the velocity tick to reduce knockback.")
public class JumpReset extends Module {
    private final SliderValue chance = new SliderValue("Chance", 90, 1, 100, 1, this);
    private final SliderValue cooldownTicks = new SliderValue("Cooldown (Ticks)", 6, 2, 20, 1, this);
    private final BoolValue hurtTimeFallback = new BoolValue("HurtTime fallback", true, this);
    private final BoolValue comboJumps = new BoolValue("Combo jumps", false, this);

    // public telemetry fields for jumpresetrecorder
    public boolean lastVelocityReceived = false;
    public boolean jumpedThisTick = false;
    public int ticksSinceLastReset = 999;

    private boolean velocityReceivedThisTick = false;
    private boolean pendingJump = false;
    private boolean pendingComboJump = false;
    private int hitCount = 0;
    private int lastHurtTime = 0;
    private final TimerUtils combatTimer = new TimerUtils();

    private boolean inComboMode = false;
    private int ticksSinceLastAttack = 999;

    @Override
    public void onDisable() {
        pendingJump = false;
        pendingComboJump = false;
        hitCount = 0;
        lastHurtTime = 0;
        velocityReceivedThisTick = false;
        ticksSinceLastReset = 999;
        inComboMode = false;
        ticksSinceLastAttack = 999;
    }

    @EventTarget
    public void onPacket(PacketEvent e) {
        if (mc.thePlayer == null || e.getState() != PacketEvent.State.INCOMING) {
            return;
        }

        if (e.getPacket() instanceof S12PacketEntityVelocity) {
            S12PacketEntityVelocity packet = (S12PacketEntityVelocity) e.getPacket();
            if (packet.getEntityID() == mc.thePlayer.getEntityId()) {
                if (Math.abs(packet.getMotionX()) > 0 || Math.abs(packet.getMotionZ()) > 0) {
                    velocityReceivedThisTick = true;
                    queueJumpIfEligible();
                }
            }
        }
    }

    @EventTarget
    public void onAttack(AttackEvent e) {
        ticksSinceLastAttack = 0;

        if (comboJumps.get() && inComboMode) {
            if (e.getTargetEntity() instanceof EntityLivingBase) {
                EntityLivingBase target = (EntityLivingBase) e.getTargetEntity();
                if (target.hurtTime <= 3) {
                    pendingComboJump = true;
                }
            } else {
                pendingComboJump = true;
            }
        }
    }

    @EventTarget
    public void onUpdate(UpdateEvent e) {
        setTag((int) cooldownTicks.get() + "t");
        jumpedThisTick = false;
        lastVelocityReceived = velocityReceivedThisTick;
        velocityReceivedThisTick = false;
        ticksSinceLastReset++;
        ticksSinceLastAttack++;

        if (combatTimer.hasTimeElapsed(5000)) {
            hitCount = 0;
        }

        if (ticksSinceLastAttack > 20) {
            inComboMode = false;
        }

        if (mc.thePlayer == null) {
            return;
        }

        // fallback on hurtTime rising edge in case s12 arrived on a previous tick boundary
        int hurtTime = mc.thePlayer.hurtTime;
        if (hurtTimeFallback.get() && hurtTime == 9 && lastHurtTime < 9) {
            queueJumpIfEligible();
        }
        lastHurtTime = hurtTime;
    }

    @EventTarget
    public void onMoveInput(MoveInputEvent e) {
        if (mc.thePlayer == null || mc.currentScreen != null) {
            pendingJump = false;
            pendingComboJump = false;
            return;
        }

        if (mc.thePlayer.isInWater() || mc.thePlayer.isInLava() || mc.thePlayer.isOnLadder()) {
            pendingJump = false;
            pendingComboJump = false;
            return;
        }

        if (pendingJump) {
            if (mc.thePlayer.onGround) {
                e.setJumping(true);
                jumpedThisTick = true;
                ticksSinceLastReset = 0;
                inComboMode = true;
            }
            pendingJump = false;
        } else if (pendingComboJump) {
            if (mc.thePlayer.onGround) {
                e.setJumping(true);
                jumpedThisTick = true;
            }
            pendingComboJump = false;
        }
    }

    private void queueJumpIfEligible() {
        if (mc.thePlayer == null || !mc.thePlayer.onGround || pendingJump) {
            return;
        }
        combatTimer.reset();
        hitCount++;

        if (ticksSinceLastReset >= (int) cooldownTicks.get()) {
            int effectiveChance = (hitCount <= 3) ? 100 : (int) chance.get();
            if (MathUtils.randomizeInt(1, 100) <= effectiveChance) {
                pendingJump = true;
            }
        }
    }
}
