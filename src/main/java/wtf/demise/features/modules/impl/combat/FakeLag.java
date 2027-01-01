package wtf.demise.features.modules.impl.combat;

import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.network.Packet;
import net.minecraft.network.play.client.*;
import net.minecraft.network.play.server.S08PacketPlayerPosLook;
import net.minecraft.util.BlockPos;
import net.minecraft.util.MathHelper;
import org.lwjgl.opengl.GL11;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.misc.WorldChangeEvent;
import wtf.demise.events.impl.packet.PacketEvent;
import wtf.demise.events.impl.player.UpdateEvent;
import wtf.demise.events.impl.render.Render3DEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.modules.impl.misc.CombatRecorder;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.ModeValue;
import wtf.demise.features.values.impl.SliderValue;
import wtf.demise.utils.math.MathUtils;
import wtf.demise.utils.packet.PacketUtils;
import wtf.demise.utils.player.PlayerUtils;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ThreadLocalRandom;

import static org.lwjgl.opengl.GL11.GL_ALL_ATTRIB_BITS;

@ModuleInfo(name = "FakeLag", description = "FIFO pulse lag-peek that stutters your movement to opponents without breaking tick order.")
public class FakeLag extends Module {
    private final ModeValue mode = new ModeValue("Mode", new String[]{"BurstTeleport", "StaggerVulcan"}, "BurstTeleport", this);
    private final SliderValue delay = new SliderValue("Hold window (ms)", 180, 60, 400, 5, this);
    private final SliderValue pulseCooldown = new SliderValue("Pulse cooldown (ms)", 200, 50, 400, 10, this, () -> mode.is("BurstTeleport"));
    private final SliderValue slowTimer = new SliderValue("Slow timer", 1.0f, 0.50f, 1.0f, 0.05f, this, () -> mode.is("BurstTeleport")); // might wanna do 0.8 ngl
    private final SliderValue maxPackets = new SliderValue("Max packets", 4, 2, 16, 1, this, () -> mode.is("BurstTeleport"));
    private final BoolValue approachOnly = new BoolValue("Approach only", true, this, () -> mode.is("BurstTeleport"));
    private final BoolValue flushOnHit = new BoolValue("Flush on hit", false, this, () -> mode.is("BurstTeleport"));
    private final SliderValue releasePace = new SliderValue("Release pace (ms)", 14, 5, 35, 1, this, () -> mode.is("StaggerVulcan"));
    private final BoolValue pingAware = new BoolValue("Ping aware", true, this);
    private final BoolValue realPos = new BoolValue("Display real pos", true, this);

    private final Deque<Packet<?>> packetQueue = new ArrayDeque<>();
    private final Object lock = new Object();

    public static boolean blinking = false, picked = false;
    public EntityPlayer target;

    private long holdStartTime = 0L;
    private long holdUntilTime = 0L;
    private long nextReleaseTime = 0L;
    private long lastAttackTime = 0L;
    private long setbackCooldownUntil = 0L;
    private int queuedAttacks = 0;
    private int targetBurstHits = 2;
    private boolean draining = false;
    private static int lastKnownPingMs = 80;

    private static double x, y, z;
    private double lerpX, lerpY, lerpZ;

    // telemetry exposed to CombatRecorder
    public static volatile int queueSize = 0;
    public static volatile long lastDelayMs = 0L;
    public static volatile String lastAction = "idle";

    @Override
    public void onEnable() {
        resetState();
    }

    @Override
    public void onDisable() {
        flushAll("disabled");
        resetState();
    }

    @EventTarget
    public void onWorldChange(WorldChangeEvent e) {
        flushAll("world_change");
        resetState();
    }

    private void resetState() {
        if (mc.timer != null) {
            mc.timer.timerSpeed = 1.0f;
        }
        synchronized (lock) {
            packetQueue.clear();
            queueSize = 0;
            queuedAttacks = 0;
        }
        blinking = false;
        picked = false;
        target = null;
        holdStartTime = 0L;
        holdUntilTime = 0L;
        nextReleaseTime = 0L;
        lastAttackTime = 0L;
        setbackCooldownUntil = 0L;
        targetBurstHits = 2;
        draining = false;
        lastDelayMs = 0L;
        lastAction = "idle";
        if (mc.thePlayer != null) {
            x = lerpX = mc.thePlayer.posX;
            y = lerpY = mc.thePlayer.posY;
            z = lerpZ = mc.thePlayer.posZ;
        }
    }

    public static double getGhostX() { return x; }
    public static double getGhostY() { return y; }
    public static double getGhostZ() { return z; }

    private long randomRange(long minMs, long maxMs) {
        if (maxMs <= minMs) {
            return minMs;
        }
        return ThreadLocalRandom.current().nextLong(minMs, maxMs + 1L);
    }

    private int getPingMs() {
        if (mc.getNetHandler() == null || mc.thePlayer == null) {
            return lastKnownPingMs;
        }
        NetworkPlayerInfo info = mc.getNetHandler().getPlayerInfo(mc.thePlayer.getUniqueID());
        if (info != null && info.getResponseTime() > 0) {
            lastKnownPingMs = MathHelper.clamp_int(info.getResponseTime(), 1, 1000);
        }
        return lastKnownPingMs;
    }

    private void startHoldCycle(long now) {
        int pingMs = pingAware.get() ? getPingMs() : 0;
        // trim hold window gently by ping, using lastKnownPingMs when tablist ping reports 0
        long baseHold = pingAware.get()
                ? Math.max(70L, (long) delay.get() - (long) (pingMs * 0.35))
                : (long) delay.get();
        long minHold = Math.max(40L, (long) (baseHold * 0.8));
        long maxHold = Math.max(minHold + 15L, (long) (baseHold * 1.2));
        holdStartTime = now;
        holdUntilTime = now + randomRange(minHold, maxHold);
        nextReleaseTime = 0L;
        targetBurstHits = ThreadLocalRandom.current().nextInt(1, 3);
        draining = false;
    }

    private void dispatchPacket(Packet<?> pkt) {
        if (pkt == null || mc.getNetHandler() == null) {
            return;
        }
        if (pkt instanceof C03PacketPlayer c03) {
            if (c03.isMoving()) {
                x = c03.getPositionX();
                y = c03.getPositionY();
                z = c03.getPositionZ();
            }
            CombatRecorder.recordFakeLagFlushC03();
        }
        PacketUtils.sendPacketNoEvent(pkt);
    }

    private void flushAll(String reason) {
        if (mc.timer != null) {
            mc.timer.timerSpeed = 1.0f;
        }
        int count;
        int atks;
        synchronized (lock) {
            count = packetQueue.size();
            atks = queuedAttacks;
            while (!packetQueue.isEmpty()) {
                dispatchPacket(packetQueue.pollFirst());
            }
            queuedAttacks = 0;
            queueSize = 0;
            blinking = false;
            picked = false;
            draining = false;
        }
        if (count > 0) {
            lastAction = reason;
            lastDelayMs = 0L;
            CombatRecorder.logFakeLagEvent(String.format("FLUSH_ALL reason=%s sent=%d atks=%d", reason, count, atks));
        }
    }

    // holds packets while approaching, then drains slowly in staggered intervals once hits land or hold timer expires
    private void processSchedule() {
        long now = System.currentTimeMillis();
        int released = 0;
        String drainTrigger = null;

        synchronized (lock) {
            if (packetQueue.isEmpty()) {
                if (mc.timer != null) {
                    mc.timer.timerSpeed = 1.0f;
                }
                blinking = false;
                picked = false;
                queueSize = 0;
                draining = false;
                return;
            }

            if (mode.is("BurstTeleport")) {
                int pingMs = pingAware.get() ? getPingMs() : 0;
                int cfgCap = (int) maxPackets.get();
                int effectiveCap = pingAware.get()
                        ? (pingMs >= 135 ? Math.min(cfgCap, 2) : Math.min(cfgCap, 3))
                        : cfgCap;
                long baseCd = (long) pulseCooldown.get() + (pingAware.get() ? (long) (pingMs * 0.5) : 0L);

                // if hurt became active mid-hold, drain 1 packet at a time with cooldown instead of dumping a burst
                boolean yieldNow = mc.thePlayer != null && mc.thePlayer.hurtTime > 0;
                if (yieldNow) {
                    if (now >= nextReleaseTime) {
                        Packet<?> pkt = packetQueue.pollFirst();
                        if (pkt != null) {
                            dispatchPacket(pkt);
                            if (pkt instanceof C02PacketUseEntity use && use.getAction() == C02PacketUseEntity.Action.ATTACK) {
                                queuedAttacks = Math.max(0, queuedAttacks - 1);
                            }
                        }
                        nextReleaseTime = now + 45L;
                        queueSize = packetQueue.size();
                        if (packetQueue.isEmpty()) {
                            blinking = false;
                            picked = false;
                            draining = false;
                            lastAction = "yield_hurt";
                            setbackCooldownUntil = now + 350L + pingMs;
                        }
                    }
                    return;
                }

                boolean enteredHitRange = approachOnly.get() && target != null && mc.thePlayer != null
                        && mc.thePlayer.getDistanceToEntity(target) <= 3.1f;
                boolean hitTrigger = flushOnHit.get() && queuedAttacks >= 1;
                boolean capTrigger = packetQueue.size() >= effectiveCap;
                boolean timeTrigger = holdUntilTime > 0L && now >= holdUntilTime;

                if (enteredHitRange || hitTrigger || capTrigger || timeTrigger) {
                    String why = enteredHitRange ? "burst_range" : (hitTrigger ? "burst_hit" : (capTrigger ? "burst_cap" : "burst_time"));
                    flushAll(why);
                    setbackCooldownUntil = now + randomRange(Math.max(50L, (long) (baseCd * 0.8)), (long) (baseCd * 1.2));
                } else if (mc.timer != null && slowTimer.get() < 0.99f) {
                    mc.timer.timerSpeed = slowTimer.get();
                }
                return;
            }

            if (!draining) {
                if (queuedAttacks >= targetBurstHits) {
                    draining = true;
                    drainTrigger = "hit_release";
                } else if (queuedAttacks >= 1 && lastAttackTime > 0L && now - lastAttackTime >= 55L) {
                    draining = true;
                    drainTrigger = "hit_follow";
                } else if (holdUntilTime > 0L && now >= holdUntilTime) {
                    draining = true;
                    drainTrigger = "hold_timer";
                } else if (packetQueue.size() >= 6) {
                    draining = true;
                    drainTrigger = "cap_6";
                }
                if (draining) {
                    nextReleaseTime = now;
                    lastAction = drainTrigger;
                }
            }

            if (draining && now >= nextReleaseTime) {
                Packet<?> pkt = packetQueue.pollFirst();
                if (pkt != null) {
                    dispatchPacket(pkt);
                    released++;
                    if (pkt instanceof C02PacketUseEntity use && use.getAction() == C02PacketUseEntity.Action.ATTACK) {
                        queuedAttacks = Math.max(0, queuedAttacks - 1);
                    }
                    // keep swing paired with its immediately following attack packet
                    if (pkt instanceof C0APacketAnimation && packetQueue.peekFirst() instanceof C02PacketUseEntity) {
                        Packet<?> nextPkt = packetQueue.pollFirst();
                        dispatchPacket(nextPkt);
                        released++;
                        if (nextPkt instanceof C02PacketUseEntity use && use.getAction() == C02PacketUseEntity.Action.ATTACK) {
                            queuedAttacks = Math.max(0, queuedAttacks - 1);
                        }
                    }
                }

                long baseGap = (long) releasePace.get();
                long minGap = Math.max(4L, (long) (baseGap * 0.7));
                long maxGap = Math.max(minGap + 3L, (long) (baseGap * 1.3));
                nextReleaseTime = now + randomRange(minGap, maxGap);
                queueSize = packetQueue.size();
                lastDelayMs = now - holdStartTime;

                if (packetQueue.isEmpty()) {
                    blinking = false;
                    picked = false;
                    draining = false;
                    lastAction = "drained";
                } else {
                    lastAction = "stagger_drain";
                }
            }
        }

        if (drainTrigger != null) {
            CombatRecorder.logFakeLagEvent(String.format("DRAIN_START reason=%s q=%d holdMs=%d", drainTrigger, queueSize, now - holdStartTime));
        }
        if (released > 0 && queueSize == 0) {
            CombatRecorder.logFakeLagEvent(String.format("DRAIN_DONE holdMs=%d", now - holdStartTime));
        }
    }

    @EventTarget
    public void onUpdate(UpdateEvent e) {
        if (mc.thePlayer == null || mc.theWorld == null) {
            return;
        }
        target = PlayerUtils.getTarget(10.0f, false);
        this.setTag((int) delay.get() + "ms");
    }

    @EventTarget
    public void onRender3D(Render3DEvent e) {
        if (mc.thePlayer == null || mc.theWorld == null) {
            return;
        }

        processSchedule();

        if (!realPos.get() || mc.gameSettings.thirdPersonView == 0 || !blinking) {
            return;
        }

        lerpX = MathUtils.interpolate(lerpX, x);
        lerpY = MathUtils.interpolate(lerpY, y);
        lerpZ = MathUtils.interpolate(lerpZ, z);

        double rx = lerpX - mc.getRenderManager().viewerPosX;
        double ry = lerpY - mc.getRenderManager().viewerPosY;
        double rz = lerpZ - mc.getRenderManager().viewerPosZ;

        GlStateManager.pushMatrix();
        GL11.glPushAttrib(GL_ALL_ATTRIB_BITS);
        float lightLevel = mc.theWorld.getLight(new BlockPos(mc.thePlayer.getPositionVector()));
        GlStateManager.color(lightLevel, lightLevel, lightLevel);
        mc.getRenderManager().doRenderEntity(mc.thePlayer, rx, ry, rz, mc.thePlayer.rotationYawHead, e.partialTicks(), true, true);
        GlStateManager.popAttrib();
        GlStateManager.popMatrix();
    }

    @EventTarget
    public void onPacket(PacketEvent e) {
        if (!isEnabled() || mc.thePlayer == null || mc.theWorld == null || e.isCancelled()) {
            return;
        }

        Packet<?> packet = e.getPacket();

        if (e.getState() == PacketEvent.State.INCOMING) {
            // flush immediately and pause 500ms on server setback so vulcan never traps us in a setback loop
            if (packet instanceof S08PacketPlayerPosLook) {
                setbackCooldownUntil = System.currentTimeMillis() + 500L;
                flushAll("setback");
            }
            return;
        }

        if (e.getState() != PacketEvent.State.OUTGOING) {
            return;
        }

        long now = System.currentTimeMillis();
        if (now < setbackCooldownUntil) {
            return;
        }

        // never touch C0FPacketConfirmTransaction or C00PacketKeepAlive
        boolean isMove = packet instanceof C03PacketPlayer;
        boolean isAttack = packet instanceof C02PacketUseEntity use && use.getAction() == C02PacketUseEntity.Action.ATTACK;
        boolean isSwing = packet instanceof C0APacketAnimation;
        boolean isAction = packet instanceof C0BPacketEntityAction
                || packet instanceof C09PacketHeldItemChange
                || packet instanceof C07PacketPlayerDigging
                || packet instanceof C08PacketPlayerBlockPlacement;

        if (!isMove && !isAttack && !isSwing && !isAction) {
            return;
        }

        boolean isMoving = mc.thePlayer.moveForward != 0.0f || mc.thePlayer.moveStrafing != 0.0f;
        double distToTarget = (target != null && !target.isDead) ? mc.thePlayer.getDistanceToEntity(target) : 999.0;
        boolean inCombatRange = distToTarget <= 8.5;
        boolean takingKnockback = mc.thePlayer.hurtTime > 0;
        boolean alreadyInMeleeRange = approachOnly.get() && distToTarget <= 3.1;
        int pingMs = pingAware.get() ? getPingMs() : 0;

        // on very high ping, natural latency already covers lag-peeking so extra holding just triggers setbacks
        boolean highPingSkip = pingAware.get() && pingMs >= 180;

        if (!inCombatRange || (!isMoving && queuedAttacks == 0 && !blinking)) {
            if (blinking) {
                flushAll(!inCombatRange ? "out_of_range" : "idle");
            }
            return;
        }

        // never start a new hold while taking knockback, already inside melee range (in approachOnly), or on high ping
        if (packetQueue.isEmpty() && (takingKnockback || alreadyInMeleeRange || highPingSkip)) {
            return;
        }

        // if already holding when knockback starts, let processSchedule drain 1-by-1 instead of queuing more
        if (!packetQueue.isEmpty() && takingKnockback) {
            processSchedule();
            return;
        }

        // hold packets while approaching, and keep queuing in fifo order during staggered drain so order never breaks
        synchronized (lock) {
            if (packetQueue.isEmpty()) {
                startHoldCycle(now);
            }
            packetQueue.addLast(packet);
            if (isAttack) {
                queuedAttacks++;
                lastAttackTime = now;
            }
            e.setCancelled(true);
            queueSize = packetQueue.size();
            blinking = true;
            picked = true;
            lastDelayMs = now - holdStartTime;
            if (!draining) {
                lastAction = isAttack ? "queue_atk" : "hold";
            }
        }

        processSchedule();
    }
}
