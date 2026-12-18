package wtf.demise.features.modules.impl.misc;

import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.network.play.client.C02PacketUseEntity;
import net.minecraft.network.play.server.S12PacketEntityVelocity;
import net.minecraft.network.play.server.S14PacketEntity;
import net.minecraft.network.play.server.S18PacketEntityTeleport;
import net.minecraft.network.play.server.S19PacketEntityStatus;
import org.lwjglx.input.Mouse;
import wtf.demise.Demise;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.packet.PacketEvent;
import wtf.demise.events.impl.player.AttackEvent;
import wtf.demise.events.impl.player.UpdateEvent;
import wtf.demise.events.impl.render.Render2DEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.modules.impl.legit.HitSelect;
import wtf.demise.gui.font.Fonts;
import wtf.demise.utils.misc.ChatUtils;
import wtf.demise.utils.player.PlayerUtils;

import java.awt.*;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;

@ModuleInfo(name = "CombatRecorder", description = "Auto-records ms-precision hits, damage, velocity, and opponent packet gaps.")
public class CombatRecorder extends Module {
    private static final long IDLE_PAUSE_MS = 3000L;

    private boolean recordingActive = false;
    private long sessionStartMs = 0L;
    private long lastHitActivityMs = 0L;
    private int tickCounter = 0;

    private EntityLivingBase lockedTarget = null;
    private float lastPlayerHp = -1.0f;
    private float lastTargetHp = -1.0f;

    // tracks opponent packet arrival deltas to expose fakelag / blink-pulse bursts
    private long lastTargetMovePacketMs = 0L;
    private double lastTargetPktX = 0.0;
    private double lastTargetPktY = 0.0;
    private double lastTargetPktZ = 0.0;
    private boolean hasTargetPktPos = false;

    private File logFile;

    @Override
    public void onEnable() {
        resetState();
        logFile = new File(Demise.INSTANCE.getMainDir(), "combat_recording.log");
        writeLogLine("=== CombatRecorder armed: " + logFile.getAbsolutePath() + " ===", true);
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
    }

    private long elapsedMs() {
        return sessionStartMs == 0L ? 0L : (System.currentTimeMillis() - sessionStartMs);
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
        }
        lastHitActivityMs = now;
    }

    @EventTarget
    public void onAttack(AttackEvent e) {
        if (!isEnabled() || mc.thePlayer == null) return;
        Entity target = e.getTargetEntity();
        EntityLivingBase living = target instanceof EntityLivingBase ? (EntityLivingBase) target : null;
        triggerRecording(living, "client_attack");

        double dist = target != null ? PlayerUtils.getDistanceToEntityBox(target) : -1.0;
        int tgtHt = living != null ? living.hurtTime : -1;
        float tgtHp = living != null ? living.getHealth() : -1.0f;
        String item = mc.thePlayer.getHeldItem() != null ? mc.thePlayer.getHeldItem().getDisplayName() : "Hand";

        writeLogLine(String.format(
                "[+%dms] CLIENT_HIT tgt=%s dist=%.3f cancelled=%b tgtHT=%d tgtHP=%.1f sprint=%b ground=%b item=%s plyPos=(%.3f,%.3f,%.3f) tgtPos=(%.3f,%.3f,%.3f)",
                elapsedMs(),
                target != null ? target.getName() : "null",
                dist,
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
                double dist = entity != null ? PlayerUtils.getDistanceToEntityBox(entity) : -1.0;
                writeLogLine(String.format(
                        "[+%dms] PKT_OUT C02_ATTACK tgt=%s dist=%.3f cancelled=%b",
                        elapsedMs(),
                        entity != null ? entity.getName() : "unknown",
                        dist,
                        e.isCancelled()
                ), false);
            }
            return;
        }

        // incoming packets: track hurt confirmations, knockback velocity, and opponent movement bursts
        if (e.getPacket() instanceof S19PacketEntityStatus status && status.getOpCode() == 2) {
            Entity entity = status.getEntity(mc.theWorld);
            if (entity == mc.thePlayer || (lockedTarget != null && entity == lockedTarget)) {
                if (entity == mc.thePlayer && lockedTarget != null) {
                    triggerRecording(lockedTarget, "self_hurt");
                } else if (entity instanceof EntityLivingBase living) {
                    triggerRecording(living, "tgt_hurt");
                }
                if (recordingActive) {
                    writeLogLine(String.format("[+%dms] SRV_HURT entity=%s hp=%.1f",
                            elapsedMs(), entity.getName(),
                            entity instanceof EntityLivingBase l ? l.getHealth() : -1.0f), false);
                }
            }
        } else if (recordingActive && e.getPacket() instanceof S12PacketEntityVelocity vel) {
            if (vel.getEntityID() == mc.thePlayer.getEntityId() || (lockedTarget != null && vel.getEntityID() == lockedTarget.getEntityId())) {
                String who = vel.getEntityID() == mc.thePlayer.getEntityId() ? "SELF" : lockedTarget.getName();
                writeLogLine(String.format("[+%dms] PKT_IN VELOCITY %s vx=%.4f vy=%.4f vz=%.4f",
                        elapsedMs(), who, vel.getMotionX() / 8000.0, vel.getMotionY() / 8000.0, vel.getMotionZ() / 8000.0), false);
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
                writeLogLine(String.format("[+%dms] PKT_IN S14_MOVE tgt=%s dt=%dms d=(%.3f,%.3f,%.3f) jump=%.3f",
                        elapsedMs(), lockedTarget.getName(), dt, dx, dy, dz, jump), false);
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
                writeLogLine(String.format("[+%dms] PKT_IN S18_TP tgt=%s dt=%dms pos=(%.3f,%.3f,%.3f) jump=%.3f",
                        elapsedMs(), lockedTarget.getName(), dt, nx, ny, nz, jump), false);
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

        writeLogLine(String.format(
                "[+%dms] TICK #%d | PlyHP=%.1f(d=%.1f) TgtHP=%.1f(d=%.1f) | PlyHT=%d TgtHT=%d Dist=%.3f | LClick=%b HSBlock=%b | PlyPos=(%.3f,%.3f,%.3f) PlyVel=(%.3f,%.3f,%.3f) | TgtPos=(%.3f,%.3f,%.3f) TgtVel=(%.3f,%.3f,%.3f) | Gnd=(%b,%b)",
                elapsedMs(), tickCounter,
                plyHp, plyDmg, tgtHp, tgtDmg,
                mc.thePlayer.hurtTime, target.hurtTime, dist,
                leftClick, blocking,
                mc.thePlayer.posX, mc.thePlayer.posY, mc.thePlayer.posZ,
                mc.thePlayer.motionX, mc.thePlayer.motionY, mc.thePlayer.motionZ,
                target.posX, target.posY, target.posZ,
                target.motionX, target.motionY, target.motionZ,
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
