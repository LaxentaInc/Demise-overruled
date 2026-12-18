package wtf.demise.features.modules.impl.misc;

import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.network.play.client.C02PacketUseEntity;
import net.minecraft.network.play.client.C03PacketPlayer;
import net.minecraft.network.play.server.S0BPacketAnimation;
import net.minecraft.network.play.server.S12PacketEntityVelocity;
import net.minecraft.network.play.server.S14PacketEntity;
import net.minecraft.network.play.server.S18PacketEntityTeleport;
import net.minecraft.network.play.server.S19PacketEntityHeadLook;
import net.minecraft.network.play.server.S19PacketEntityStatus;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import org.lwjglx.input.Mouse;
import wtf.demise.Demise;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.packet.PacketEvent;
import wtf.demise.events.impl.player.AttackEvent;
import wtf.demise.events.impl.player.UpdateEvent;
import wtf.demise.events.impl.render.Render2DEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.modules.impl.combat.FakeLag;
import wtf.demise.features.modules.impl.legit.HitSelect;
import wtf.demise.gui.font.Fonts;
import wtf.demise.utils.misc.ChatUtils;
import wtf.demise.utils.player.PlayerUtils;

import java.awt.*;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;

@ModuleInfo(name = "CombatRecorder", description = "Forensic ms-precision combat, reach, KB, and packet-gap recorder.")
public class CombatRecorder extends Module {
    private static final long IDLE_PAUSE_MS = 3000L;

    private boolean recordingActive = false;
    private long sessionStartMs = 0L;
    private long lastHitActivityMs = 0L;
    private int tickCounter = 0;

    private EntityLivingBase lockedTarget = null;
    private float lastPlayerHp = -1.0f;
    private float lastTargetHp = -1.0f;

    // tracks opponent raw server-packet position and timing gaps
    private long lastTargetMovePacketMs = 0L;
    private double lastTargetPktX = 0.0;
    private double lastTargetPktY = 0.0;
    private double lastTargetPktZ = 0.0;
    private boolean hasTargetPktPos = false;

    // tracks our own outbound C03 movement packet cadence and hit-to-hurt registration latency
    private long lastC03Ms = 0L;
    private long lastClientHitMs = 0L;

    // tracks previous tick positions and rotations for per-tick delta and aim-error analysis
    private float prevPlyYaw = 0.0f, prevPlyPitch = 0.0f;
    private float prevTgtYaw = 0.0f, prevTgtHeadYaw = 0.0f, prevTgtPitch = 0.0f;
    private float prevPktTgtYaw = 0.0f, prevPktTgtPitch = 0.0f;
    private double prevPlyX = 0.0, prevPlyY = 0.0, prevPlyZ = 0.0;
    private double prevTgtX = 0.0, prevTgtY = 0.0, prevTgtZ = 0.0;
    private boolean hasPrevTickState = false;
    private long lastHeadLookMs = 0L;

    private File logFile;
    private static CombatRecorder activeInstance;

    public static void logFakeLagEvent(String detail) {
        CombatRecorder inst = activeInstance;
        if (inst != null && inst.isEnabled() && inst.recordingActive) {
            inst.writeLogLine(String.format("[+%dms] FAKELAG %s", inst.elapsedMs(), detail), false);
        }
    }

    @Override
    public void onEnable() {
        activeInstance = this;
        resetState();
        logFile = new File(Demise.INSTANCE.getMainDir(), "combat_recording.log");
        writeLogLine("=== Forensic CombatRecorder armed: " + logFile.getAbsolutePath() + " ===", true);
        ChatUtils.sendMessageClient("CombatRecorder armed! Hit someone to start recording (auto-pauses 3s after last hit).");
    }

    @Override
    public void onDisable() {
        if (recordingActive) {
            writeLogLine(String.format("[+%dms] PAUSED (module disabled) | ticks=%d", elapsedMs(), tickCounter), false);
        }
        resetState();
        if (logFile != null) {
            ChatUtils.sendMessageClient("CombatRecorder saved to: " + logFile.getAbsolutePath());
        }
    }

    private void resetState() {
        recordingActive = false;
        sessionStartMs = 0L;
        lastHitActivityMs = 0L;
        tickCounter = 0;
        lockedTarget = null;
        lastPlayerHp = -1.0f;
        lastTargetHp = -1.0f;
        lastTargetMovePacketMs = 0L;
        hasTargetPktPos = false;
        lastC03Ms = 0L;
        lastClientHitMs = 0L;
        hasPrevTickState = false;
        lastHeadLookMs = 0L;
    }

    // computes angular error in degrees between an entity's look angles and the vector to a target point
    private float computeAimErrorDeg(double fromX, double fromEyeY, double fromZ, float yawDeg, float pitchDeg, double toX, double toY, double toZ) {
        double dx = toX - fromX;
        double dy = toY - fromEyeY;
        double dz = toZ - fromZ;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        float idealYaw = (float) (Math.atan2(dz, dx) * 180.0 / Math.PI) - 90.0f;
        float idealPitch = (float) -(Math.atan2(dy, horiz) * 180.0 / Math.PI);
        float dYaw = Math.abs(MathHelper.wrapAngleTo180_float(idealYaw - yawDeg));
        float dPitch = Math.abs(idealPitch - pitchDeg);
        return (float) Math.sqrt(dYaw * dYaw + dPitch * dPitch);
    }

    private long elapsedMs() {
        return sessionStartMs == 0L ? 0L : (System.currentTimeMillis() - sessionStartMs);
    }

    // computes horizontal + vertical distance from player eyes to target's raw server-packet position
    private double getPktDist() {
        if (!hasTargetPktPos || mc.thePlayer == null) {
            return -1.0;
        }
        double dx = lastTargetPktX - mc.thePlayer.posX;
        double dy = lastTargetPktY - mc.thePlayer.posY;
        double dz = lastTargetPktZ - mc.thePlayer.posZ;
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    private void triggerRecording(EntityLivingBase target, String reason) {
        long now = System.currentTimeMillis();
        if (!recordingActive) {
            recordingActive = true;
            if (sessionStartMs == 0L) {
                sessionStartMs = now;
            }
            tickCounter = 0;
            lastPlayerHp = mc.thePlayer != null ? mc.thePlayer.getHealth() : -1.0f;
            lastTargetHp = target != null ? target.getHealth() : -1.0f;
            writeLogLine(String.format("[+%dms] RECORDING STARTED (%s) | target=%s",
                    elapsedMs(), reason, target != null ? target.getName() : "none"), false);
        }
        if (target != null && target != lockedTarget) {
            lockedTarget = target;
            lastTargetHp = target.getHealth();
            lastTargetMovePacketMs = now;
            lastTargetPktX = target.posX;
            lastTargetPktY = target.posY;
            lastTargetPktZ = target.posZ;
            hasTargetPktPos = true;
            prevPktTgtYaw = target.rotationYaw;
            prevPktTgtPitch = target.rotationPitch;
            hasPrevTickState = false;
            lastHeadLookMs = now;
        }
        lastHitActivityMs = now;
    }

    @EventTarget
    public void onAttack(AttackEvent e) {
        if (!isEnabled() || mc.thePlayer == null) return;
        Entity target = e.getTargetEntity();
        EntityLivingBase living = target instanceof EntityLivingBase ? (EntityLivingBase) target : null;
        triggerRecording(living, "client_attack");
        lastClientHitMs = System.currentTimeMillis();

        double boxDist = target != null ? PlayerUtils.getDistanceToEntityBox(target) : -1.0;
        double pktDist = getPktDist();
        int tgtHt = living != null ? living.hurtTime : -1;
        float tgtHp = living != null ? living.getHealth() : -1.0f;
        String item = mc.thePlayer.getHeldItem() != null ? mc.thePlayer.getHeldItem().getDisplayName() : "Hand";

        writeLogLine(String.format(
                "[+%dms] CLIENT_HIT tgt=%s boxDist=%.3f pktDist=%.3f cancelled=%b tgtHT=%d tgtHP=%.1f sprint=%b ground=%b item=%s plyPos=(%.3f,%.3f,%.3f) tgtPos=(%.3f,%.3f,%.3f)",
                elapsedMs(),
                target != null ? target.getName() : "null",
                boxDist,
                pktDist,
                e.isCancelled(),
                tgtHt,
                tgtHp,
                mc.thePlayer.isSprinting(),
                mc.thePlayer.onGround,
                item,
                mc.thePlayer.posX, mc.thePlayer.posY, mc.thePlayer.posZ,
                target != null ? target.posX : 0.0, target != null ? target.posY : 0.0, target != null ? target.posZ : 0.0
        ), false);
    }

    @EventTarget
    public void onPacket(PacketEvent e) {
        if (!isEnabled() || mc.thePlayer == null || mc.theWorld == null) return;

        if (e.getState() == PacketEvent.State.OUTGOING) {
            if (e.getPacket() instanceof C02PacketUseEntity use && use.getAction() == C02PacketUseEntity.Action.ATTACK) {
                Entity entity = use.getEntityFromWorld(mc.theWorld);
                EntityLivingBase living = entity instanceof EntityLivingBase ? (EntityLivingBase) entity : lockedTarget;
                triggerRecording(living, "c02_attack");
                double boxDist = entity != null ? PlayerUtils.getDistanceToEntityBox(entity) : -1.0;
                writeLogLine(String.format(
                        "[+%dms] PKT_OUT C02_ATTACK tgt=%s boxDist=%.3f pktDist=%.3f cancelled=%b",
                        elapsedMs(),
                        entity != null ? entity.getName() : "unknown",
                        boxDist,
                        getPktDist(),
                        e.isCancelled()
                ), false);
            } else if (recordingActive && e.getPacket() instanceof C03PacketPlayer) {
                long now = System.currentTimeMillis();
                if (lastC03Ms != 0L) {
                    long c03Dt = now - lastC03Ms;
                    // log unusual outbound c03 cadence spikes or bursts (normal tick is ~50ms)
                    if (c03Dt >= 85L || c03Dt <= 15L) {
                        writeLogLine(String.format("[+%dms] PKT_OUT C03_CADENCE dt=%dms cancelled=%b",
                                elapsedMs(), c03Dt, e.isCancelled()), false);
                    }
                }
                lastC03Ms = now;
            }
            return;
        }

        // incoming packets: track swings, hurt confirmations, knockback velocity, and opponent movement bursts
        if (recordingActive && lockedTarget != null && e.getPacket() instanceof S0BPacketAnimation anim && anim.getEntityID() == lockedTarget.getEntityId() && anim.getAnimationType() == 0) {
            double boxDist = PlayerUtils.getDistanceToEntityBox(lockedTarget);
            writeLogLine(String.format("[+%dms] PKT_IN S0B_SWING tgt=%s boxDist=%.3f pktDist=%.3f",
                    elapsedMs(), lockedTarget.getName(), boxDist, getPktDist()), false);
        } else if (e.getPacket() instanceof S19PacketEntityStatus status && status.getOpCode() == 2) {
            Entity entity = status.getEntity(mc.theWorld);
            if (entity == mc.thePlayer || (lockedTarget != null && entity == lockedTarget)) {
                if (entity == mc.thePlayer && lockedTarget != null) {
                    triggerRecording(lockedTarget, "self_hurt");
                } else if (entity instanceof EntityLivingBase living) {
                    triggerRecording(living, "tgt_hurt");
                }
                if (recordingActive) {
                    double boxDist = lockedTarget != null ? PlayerUtils.getDistanceToEntityBox(lockedTarget) : -1.0;
                    long regLatency = (entity != mc.thePlayer && lastClientHitMs > 0L) ? (System.currentTimeMillis() - lastClientHitMs) : -1L;
                    writeLogLine(String.format("[+%dms] SRV_HURT entity=%s hp=%.1f boxDist=%.3f pktDist=%.3f regMs=%d",
                            elapsedMs(), entity.getName(),
                            entity instanceof EntityLivingBase l ? l.getHealth() : -1.0f,
                            boxDist, getPktDist(), regLatency), false);
                }
            }
        } else if (recordingActive && e.getPacket() instanceof S12PacketEntityVelocity vel) {
            if (vel.getEntityID() == mc.thePlayer.getEntityId() || (lockedTarget != null && vel.getEntityID() == lockedTarget.getEntityId())) {
                String who = vel.getEntityID() == mc.thePlayer.getEntityId() ? "SELF" : lockedTarget.getName();
                double vx = vel.getMotionX() / 8000.0;
                double vy = vel.getMotionY() / 8000.0;
                double vz = vel.getMotionZ() / 8000.0;
                double kbXZ = Math.hypot(vx, vz);
                double boxDist = lockedTarget != null ? PlayerUtils.getDistanceToEntityBox(lockedTarget) : -1.0;
                writeLogLine(String.format("[+%dms] PKT_IN VELOCITY %s vx=%.4f vy=%.4f vz=%.4f kbXZ=%.4f boxDist=%.3f pktDist=%.3f",
                        elapsedMs(), who, vx, vy, vz, kbXZ, boxDist, getPktDist()), false);
            }
        } else if (recordingActive && lockedTarget != null) {
            if (e.getPacket() instanceof S14PacketEntity pkt && pkt.getEntity(mc.theWorld) == lockedTarget) {
                long now = System.currentTimeMillis();
                long dt = lastTargetMovePacketMs == 0L ? 0L : (now - lastTargetMovePacketMs);
                lastTargetMovePacketMs = now;
                double dx = pkt.getX() / 32.0;
                double dy = pkt.getY() / 32.0;
                double dz = pkt.getZ() / 32.0;
                double jump = Math.sqrt(dx * dx + dy * dy + dz * dz);
                lastTargetPktX += dx;
                lastTargetPktY += dy;
                lastTargetPktZ += dz;
                boolean hasLook = pkt.func_149060_h();
                float pktYaw = hasLook ? (pkt.func_149066_f() * 360.0f / 256.0f) : prevPktTgtYaw;
                float pktPitch = hasLook ? (pkt.func_149063_g() * 360.0f / 256.0f) : prevPktTgtPitch;
                float dYaw = hasLook ? MathHelper.wrapAngleTo180_float(pktYaw - prevPktTgtYaw) : 0.0f;
                float dPitch = hasLook ? (pktPitch - prevPktTgtPitch) : 0.0f;
                prevPktTgtYaw = pktYaw;
                prevPktTgtPitch = pktPitch;
                float aimErr = computeAimErrorDeg(lastTargetPktX, lastTargetPktY + lockedTarget.getEyeHeight(), lastTargetPktZ, pktYaw, pktPitch,
                        mc.thePlayer.posX, mc.thePlayer.posY + mc.thePlayer.getEyeHeight() * 0.65, mc.thePlayer.posZ);
                writeLogLine(String.format("[+%dms] PKT_IN S14_MOVE tgt=%s dt=%dms d=(%.3f,%.3f,%.3f) jump=%.3f pktPos=(%.3f,%.3f,%.3f) pktDist=%.3f look=%b rot=(%.1f,%.1f) dRot=(%.1f,%.1f) aimErr=%.1f",
                        elapsedMs(), lockedTarget.getName(), dt, dx, dy, dz, jump, lastTargetPktX, lastTargetPktY, lastTargetPktZ, getPktDist(),
                        hasLook, pktYaw, pktPitch, dYaw, dPitch, aimErr), false);
            } else if (e.getPacket() instanceof S18PacketEntityTeleport tp && tp.getEntityId() == lockedTarget.getEntityId()) {
                long now = System.currentTimeMillis();
                long dt = lastTargetMovePacketMs == 0L ? 0L : (now - lastTargetMovePacketMs);
                lastTargetMovePacketMs = now;
                double nx = tp.getX() / 32.0;
                double ny = tp.getY() / 32.0;
                double nz = tp.getZ() / 32.0;
                double jump = hasTargetPktPos ? Math.sqrt(Math.pow(nx - lastTargetPktX, 2) + Math.pow(ny - lastTargetPktY, 2) + Math.pow(nz - lastTargetPktZ, 2)) : 0.0;
                lastTargetPktX = nx;
                lastTargetPktY = ny;
                lastTargetPktZ = nz;
                hasTargetPktPos = true;
                float pktYaw = tp.getYaw() * 360.0f / 256.0f;
                float pktPitch = tp.getPitch() * 360.0f / 256.0f;
                prevPktTgtYaw = pktYaw;
                prevPktTgtPitch = pktPitch;
                float aimErr = computeAimErrorDeg(nx, ny + lockedTarget.getEyeHeight(), nz, pktYaw, pktPitch,
                        mc.thePlayer.posX, mc.thePlayer.posY + mc.thePlayer.getEyeHeight() * 0.65, mc.thePlayer.posZ);
                writeLogLine(String.format("[+%dms] PKT_IN S18_TP tgt=%s dt=%dms pos=(%.3f,%.3f,%.3f) jump=%.3f pktDist=%.3f rot=(%.1f,%.1f) aimErr=%.1f",
                        elapsedMs(), lockedTarget.getName(), dt, nx, ny, nz, jump, getPktDist(), pktYaw, pktPitch, aimErr), false);
            } else if (e.getPacket() instanceof S19PacketEntityHeadLook head && head.getEntity(mc.theWorld) == lockedTarget) {
                long now = System.currentTimeMillis();
                long dt = lastHeadLookMs == 0L ? 0L : (now - lastHeadLookMs);
                lastHeadLookMs = now;
                float headYaw = head.getYaw() * 360.0f / 256.0f;
                float aimErr = computeAimErrorDeg(lastTargetPktX, lastTargetPktY + lockedTarget.getEyeHeight(), lastTargetPktZ, headYaw, prevPktTgtPitch,
                        mc.thePlayer.posX, mc.thePlayer.posY + mc.thePlayer.getEyeHeight() * 0.65, mc.thePlayer.posZ);
                writeLogLine(String.format("[+%dms] PKT_IN HEAD_LOOK tgt=%s dt=%dms headYaw=%.1f aimErr=%.1f",
                        elapsedMs(), lockedTarget.getName(), dt, headYaw, aimErr), false);
            }
        }
    }

    @EventTarget
    public void onUpdate(UpdateEvent e) {
        if (!isEnabled() || mc.thePlayer == null) return;

        // resume if we took damage from a nearby opponent
        if (mc.thePlayer.hurtTime == 9) {
            EntityLivingBase nearest = PlayerUtils.getTarget(8, false);
            triggerRecording(nearest != null ? nearest : lockedTarget, "self_damage");
        }

        if (!recordingActive) return;

        // auto-pause if no hits happened for 3 seconds
        if (System.currentTimeMillis() - lastHitActivityMs >= IDLE_PAUSE_MS) {
            writeLogLine(String.format("[+%dms] PAUSED (3s idle, no hits) | ticks=%d", elapsedMs(), tickCounter), false);
            recordingActive = false;
            return;
        }

        EntityLivingBase target = (lockedTarget != null && !lockedTarget.isDead && mc.theWorld.loadedEntityList.contains(lockedTarget))
                ? lockedTarget
                : PlayerUtils.getTarget(8, false);
        if (target == null) return;
        lockedTarget = target;

        tickCounter++;

        float plyHp = mc.thePlayer.getHealth();
        float tgtHp = target.getHealth();
        float plyDmg = lastPlayerHp >= 0.0f ? (lastPlayerHp - plyHp) : 0.0f;
        float tgtDmg = lastTargetHp >= 0.0f ? (lastTargetHp - tgtHp) : 0.0f;
        lastPlayerHp = plyHp;
        lastTargetHp = tgtHp;

        if (plyDmg != 0.0f || tgtDmg != 0.0f) {
            lastHitActivityMs = System.currentTimeMillis();
        }

        HitSelect hitSelect = Demise.INSTANCE.getModuleManager().getModule(HitSelect.class);
        boolean blocking = hitSelect != null && hitSelect.isEnabled() && hitSelect.blockClicking;
        boolean leftClick = Mouse.isButtonDown(0);
        double dist = PlayerUtils.getDistanceToEntityBox(target);
        String mop = mc.objectMouseOver == null ? "NULL"
                : (mc.objectMouseOver.typeOfHit == MovingObjectPosition.MovingObjectType.ENTITY
                ? "ENT:" + (mc.objectMouseOver.entityHit != null ? mc.objectMouseOver.entityHit.getName() : "?")
                : mc.objectMouseOver.typeOfHit.name());

        double plyDx = hasPrevTickState ? (mc.thePlayer.posX - prevPlyX) : 0.0;
        double plyDy = hasPrevTickState ? (mc.thePlayer.posY - prevPlyY) : 0.0;
        double plyDz = hasPrevTickState ? (mc.thePlayer.posZ - prevPlyZ) : 0.0;
        double tgtDx = hasPrevTickState ? (target.posX - prevTgtX) : 0.0;
        double tgtDy = hasPrevTickState ? (target.posY - prevTgtY) : 0.0;
        double tgtDz = hasPrevTickState ? (target.posZ - prevTgtZ) : 0.0;

        float dPlyYaw = hasPrevTickState ? MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - prevPlyYaw) : 0.0f;
        float dPlyPitch = hasPrevTickState ? (mc.thePlayer.rotationPitch - prevPlyPitch) : 0.0f;
        float dTgtYaw = hasPrevTickState ? MathHelper.wrapAngleTo180_float(target.rotationYaw - prevTgtYaw) : 0.0f;
        float dTgtHeadYaw = hasPrevTickState ? MathHelper.wrapAngleTo180_float(target.rotationYawHead - prevTgtHeadYaw) : 0.0f;
        float dTgtPitch = hasPrevTickState ? (target.rotationPitch - prevTgtPitch) : 0.0f;

        prevPlyX = mc.thePlayer.posX;
        prevPlyY = mc.thePlayer.posY;
        prevPlyZ = mc.thePlayer.posZ;
        prevTgtX = target.posX;
        prevTgtY = target.posY;
        prevTgtZ = target.posZ;
        prevPlyYaw = mc.thePlayer.rotationYaw;
        prevPlyPitch = mc.thePlayer.rotationPitch;
        prevTgtYaw = target.rotationYaw;
        prevTgtHeadYaw = target.rotationYawHead;
        prevTgtPitch = target.rotationPitch;
        hasPrevTickState = true;

        float tgtAimErr = computeAimErrorDeg(target.posX, target.posY + target.getEyeHeight(), target.posZ,
                target.rotationYawHead, target.rotationPitch,
                mc.thePlayer.posX, mc.thePlayer.posY + mc.thePlayer.getEyeHeight() * 0.65, mc.thePlayer.posZ);
        double desync = hasTargetPktPos
                ? Math.sqrt(Math.pow(target.posX - lastTargetPktX, 2) + Math.pow(target.posY - lastTargetPktY, 2) + Math.pow(target.posZ - lastTargetPktZ, 2))
                : 0.0;

        FakeLag fakeLag = Demise.INSTANCE.getModuleManager().getModule(FakeLag.class);
        boolean flOn = fakeLag != null && fakeLag.isEnabled();
        double flGhostDist = flOn ? Math.sqrt(Math.pow(mc.thePlayer.posX - FakeLag.getGhostX(), 2) + Math.pow(mc.thePlayer.posY - FakeLag.getGhostY(), 2) + Math.pow(mc.thePlayer.posZ - FakeLag.getGhostZ(), 2)) : 0.0;
        double flGhostToTgt = flOn ? Math.sqrt(Math.pow(target.posX - FakeLag.getGhostX(), 2) + Math.pow(target.posY - FakeLag.getGhostY(), 2) + Math.pow(target.posZ - FakeLag.getGhostZ(), 2)) : dist;

        writeLogLine(String.format(
                "[+%dms] TICK #%d | PlyHP=%.1f(d=%.1f) TgtHP=%.1f(d=%.1f) | PlyHT=%d TgtHT=%d BoxDist=%.3f PktDist=%.3f Desync=%.3f | LClick=%b HSBlock=%b MOP=%s | FL=(on=%b,blink=%b,q=%d,delay=%dms,gDist=%.2f,gToTgt=%.2f,act=%s) | PlyPos=(%.3f,%.3f,%.3f) PlyD=(%.3f,%.3f,%.3f) PlyVel=(%.3f,%.3f,%.3f) PlyRot=(%.1f,%.1f) dPlyRot=(%.1f,%.1f) | TgtPos=(%.3f,%.3f,%.3f) TgtD=(%.3f,%.3f,%.3f) TgtVel=(%.3f,%.3f,%.3f) TgtRot=(%.1f,%.1f,%.1f) dTgtRot=(%.1f,%.1f,%.1f) AimErr=%.1f | Flags=(%b,%b,%b) Gnd=(%b,%b)",
                elapsedMs(), tickCounter,
                plyHp, plyDmg, tgtHp, tgtDmg,
                mc.thePlayer.hurtTime, target.hurtTime, dist, getPktDist(), desync,
                leftClick, blocking, mop,
                flOn, FakeLag.blinking, FakeLag.queueSize, FakeLag.lastDelayMs, flGhostDist, flGhostToTgt, FakeLag.lastAction,
                mc.thePlayer.posX, mc.thePlayer.posY, mc.thePlayer.posZ,
                plyDx, plyDy, plyDz,
                mc.thePlayer.motionX, mc.thePlayer.motionY, mc.thePlayer.motionZ,
                mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch, dPlyYaw, dPlyPitch,
                target.posX, target.posY, target.posZ,
                tgtDx, tgtDy, tgtDz,
                target.motionX, target.motionY, target.motionZ,
                target.rotationYaw, target.rotationYawHead, target.rotationPitch,
                dTgtYaw, dTgtHeadYaw, dTgtPitch, tgtAimErr,
                target.isSprinting(), target.isSneaking(), (target instanceof net.minecraft.entity.player.EntityPlayer p && p.isBlocking()),
                mc.thePlayer.onGround, target.onGround
        ), false);
    }

    @EventTarget
    public void onRender2D(Render2DEvent e) {
        if (!isEnabled() || mc.thePlayer == null) return;
        ScaledResolution sr = new ScaledResolution(mc);

        if (!recordingActive) {
            Fonts.outfitRegular.get(15).drawStringWithShadow("COMBAT REC: ARMED (hit to record)", 10, sr.getScaledHeight() - 40, new Color(215, 165, 65).getRGB());
            return;
        }

        long idleLeftMs = Math.max(0L, IDLE_PAUSE_MS - (System.currentTimeMillis() - lastHitActivityMs));
        String tgtText = lockedTarget != null
                ? String.format("Tgt=%s HP=%.1f HT=%d Dist=%.2f", lockedTarget.getName(), lockedTarget.getHealth(), lockedTarget.hurtTime, PlayerUtils.getDistanceToEntityBox(lockedTarget))
                : "No target";
        String infoText = String.format("REC %d ticks (pause %.1fs) | %s", tickCounter, idleLeftMs / 1000.0, tgtText);
        Fonts.outfitMedium.get(15).drawStringWithShadow(infoText, 10, sr.getScaledHeight() - 40, new Color(255, 75, 65).getRGB());
    }

    // writes and flushes every event/tick immediately so combat data is never lost
    private void writeLogLine(String line, boolean overwrite) {
        if (logFile == null) return;
        try (BufferedWriter writer = new BufferedWriter(new FileWriter(logFile, !overwrite))) {
            writer.write(line);
            writer.newLine();
            writer.flush();
        } catch (IOException ex) {
            System.err.println("[CombatRecorder] failed writing combat log: " + ex.getMessage());
            ex.printStackTrace();
        }
    }
}
