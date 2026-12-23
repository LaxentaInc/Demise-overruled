package wtf.demise.features.modules.impl.misc;

import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.entity.projectile.EntityArrow;
import net.minecraft.item.ItemBow;
import net.minecraft.item.ItemStack;
import net.minecraft.network.play.client.C07PacketPlayerDigging;
import net.minecraft.network.play.server.S19PacketEntityStatus;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.MathHelper;
import wtf.demise.Demise;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.packet.PacketEvent;
import wtf.demise.events.impl.player.UpdateEvent;
import wtf.demise.events.impl.render.Render2DEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.modules.impl.combat.AntiBot;
import wtf.demise.gui.font.Fonts;
import wtf.demise.utils.misc.ChatUtils;
import wtf.demise.utils.player.PlayerUtils;

import java.awt.*;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

@ModuleInfo(name = "CombatRecorder", description = "Bow telemetry recorder: draw, release latency, arrow flight, and target movement shifts.")
public class CombatRecorder extends Module {
    private static final int PRE_BUFFER_SIZE = 10;
    private static final int PRE_DUMP_COUNT = 6;
    private static final int MAX_FLIGHT_TICKS = 70;
    private static final long MAX_SHOT_AGE_MS = 4000L;

    private File logFile;
    private long sessionStartMs = 0L;
    private int shotCounter = 0;

    // tracks current bow draw target and smoothed/raw velocity history before release
    private EntityPlayer drawTarget = null;
    private int lastDrawVelTick = -1;
    private double smoothVx = 0.0, smoothVy = 0.0, smoothVz = 0.0;
    private double prevRawVx = 0.0, prevRawVz = 0.0;
    private final Deque<PreTickSample> preBuffer = new ArrayDeque<>();

    // caches active bow draw state so C07 release packet reads exact charge ticks
    private boolean wasUsingBow = false;
    private int cachedChargeTicks = 0;

    // active arrows / shots currently being tracked in flight
    private final List<ShotTracker> activeShots = new ArrayList<>();
    private final Set<Integer> claimedArrowIds = new HashSet<>();

    private String lastSummaryHud = "None";

    // kept for FakeLag compatibility so existing callers compile without changes
    public static void logFakeLagEvent(String detail) {
        // bow recorder does not log melee fakelag events
    }

    @Override
    public void onEnable() {
        resetState();
        sessionStartMs = System.currentTimeMillis();
        logFile = new File(Demise.INSTANCE.getMainDir(), "bow_recording.log");
        writeLogLine("=== Bow CombatRecorder armed: " + logFile.getAbsolutePath() + " ===", true);
        ChatUtils.sendMessageClient("Bow CombatRecorder armed! Shoot targets to log telemetry -> " + logFile.getName());
    }

    @Override
    public void onDisable() {
        for (ShotTracker shot : activeShots) {
            finalizeShot(shot, "module_disabled");
        }
        activeShots.clear();
        resetState();
        if (logFile != null) {
            ChatUtils.sendMessageClient("Bow telemetry saved to: " + logFile.getAbsolutePath());
        }
    }

    private void resetState() {
        sessionStartMs = 0L;
        shotCounter = 0;
        drawTarget = null;
        lastDrawVelTick = -1;
        smoothVx = 0.0;
        smoothVy = 0.0;
        smoothVz = 0.0;
        prevRawVx = 0.0;
        prevRawVz = 0.0;
        preBuffer.clear();
        wasUsingBow = false;
        cachedChargeTicks = 0;
        activeShots.clear();
        claimedArrowIds.clear();
        lastSummaryHud = "None";
    }

    private long elapsedMs() {
        return sessionStartMs == 0L ? 0L : (System.currentTimeMillis() - sessionStartMs);
    }

    @EventTarget
    public void onPacket(PacketEvent e) {
        if (!isEnabled() || mc.thePlayer == null || mc.theWorld == null) return;

        if (e.getState() == PacketEvent.State.OUTGOING) {
            if (e.getPacket() instanceof C07PacketPlayerDigging dig
                    && dig.getStatus() == C07PacketPlayerDigging.Action.RELEASE_USE_ITEM
                    && !e.isCancelled()) {
                boolean holdingBow = mc.thePlayer.getHeldItem() != null && mc.thePlayer.getHeldItem().getItem() instanceof ItemBow;
                if (holdingBow && (wasUsingBow || mc.thePlayer.isUsingItem())) {
                    int charge = cachedChargeTicks;
                    if (mc.thePlayer.isUsingItem() && mc.thePlayer.getItemInUse() != null) {
                        ItemStack bow = mc.thePlayer.getItemInUse();
                        charge = Math.max(charge, bow.getMaxItemUseDuration() - mc.thePlayer.getItemInUseCount());
                    }
                    onBowRelease(charge);
                }
            }
            return;
        }

        // detect server hurt confirmation on any actively tracked shot target
        if (e.getPacket() instanceof S19PacketEntityStatus status && status.getOpCode() == 2) {
            Entity entity = status.getEntity(mc.theWorld);
            if (entity instanceof EntityPlayer victim) {
                for (ShotTracker shot : activeShots) {
                    if (shot.target == victim && !shot.hitConfirmed) {
                        shot.hitConfirmed = true;
                        shot.hitConfirmMs = System.currentTimeMillis() - shot.releaseMs;
                        writeLogLine(String.format(
                                "[+%dms] SHOT#%d SRV_HURT tgt=%s dtRelease=%dms arrowAttached=%b minBoxDist=%.3f",
                                elapsedMs(), shot.id, victim.getName(), shot.hitConfirmMs,
                                shot.arrow != null, shot.minBoxDist
                        ), false);
                    }
                }
            }
        }
    }

    @EventTarget
    public void onUpdate(UpdateEvent e) {
        if (!isEnabled() || mc.thePlayer == null || mc.theWorld == null) return;

        boolean usingBow = mc.thePlayer.isUsingItem()
                && mc.thePlayer.getItemInUse() != null
                && mc.thePlayer.getItemInUse().getItem() instanceof ItemBow;

        if (usingBow) {
            ItemStack bow = mc.thePlayer.getItemInUse();
            cachedChargeTicks = bow.getMaxItemUseDuration() - mc.thePlayer.getItemInUseCount();
            wasUsingBow = true;
            updateDrawTracking(cachedChargeTicks);
        } else {
            if (wasUsingBow) {
                wasUsingBow = false;
                cachedChargeTicks = 0;
            }
            // keep draw target velocity warm only while using bow
            drawTarget = findBestTarget(70.0, 90.0);
            if (drawTarget != null) {
                sampleTargetVelocity(drawTarget, 0);
            } else {
                preBuffer.clear();
                lastDrawVelTick = -1;
            }
        }

        updateActiveShots();
    }

    private void updateDrawTracking(int chargeTicks) {
        EntityPlayer target = findBestTarget(70.0, 75.0);
        if (target == null) {
            drawTarget = null;
            preBuffer.clear();
            lastDrawVelTick = -1;
            return;
        }
        if (drawTarget != target) {
            drawTarget = target;
            preBuffer.clear();
            lastDrawVelTick = -1;
            smoothVx = 0.0;
            smoothVy = 0.0;
            smoothVz = 0.0;
            prevRawVx = 0.0;
            prevRawVz = 0.0;
        }
        sampleTargetVelocity(target, chargeTicks);
    }

    private void sampleTargetVelocity(EntityPlayer target, int chargeTicks) {
        if (target.ticksExisted == lastDrawVelTick) {
            return;
        }

        double rawVx = MathHelper.clamp_double(target.posX - target.lastTickPosX, -0.6, 0.6);
        double rawVy = target.onGround ? 0.0 : MathHelper.clamp_double(target.posY - target.lastTickPosY, -0.6, 0.6);
        double rawVz = MathHelper.clamp_double(target.posZ - target.lastTickPosZ, -0.6, 0.6);

        double accX = (lastDrawVelTick == -1) ? 0.0 : (rawVx - prevRawVx);
        double accZ = (lastDrawVelTick == -1) ? 0.0 : (rawVz - prevRawVz);

        if (lastDrawVelTick == -1) {
            smoothVx = rawVx;
            smoothVy = rawVy;
            smoothVz = rawVz;
        } else {
            boolean flipX = (rawVx * smoothVx < 0.0) && Math.abs(rawVx) > 0.05;
            boolean flipZ = (rawVz * smoothVz < 0.0) && Math.abs(rawVz) > 0.05;
            smoothVx = flipX ? (smoothVx * 0.15 + rawVx * 0.85) : (smoothVx * 0.30 + rawVx * 0.70);
            smoothVz = flipZ ? (smoothVz * 0.15 + rawVz * 0.85) : (smoothVz * 0.30 + rawVz * 0.70);
            smoothVy = smoothVy * 0.50 + rawVy * 0.50;
        }

        prevRawVx = rawVx;
        prevRawVz = rawVz;
        lastDrawVelTick = target.ticksExisted;

        PreTickSample sample = new PreTickSample(
                elapsedMs(),
                chargeTicks,
                target.posX, target.posY, target.posZ,
                rawVx, rawVy, rawVz,
                smoothVx, smoothVy, smoothVz,
                accX, accZ,
                target.onGround,
                target.hurtTime,
                mc.thePlayer.rotationYaw,
                mc.thePlayer.rotationPitch
        );

        preBuffer.addLast(sample);
        while (preBuffer.size() > PRE_BUFFER_SIZE) {
            preBuffer.removeFirst();
        }
    }

    private void onBowRelease(int chargeTicks) {
        if (chargeTicks < 3) {
            return;
        }

        EntityPlayer target = drawTarget != null ? drawTarget : findBestTarget(70.0, 90.0);
        if (target == null) {
            return;
        }

        shotCounter++;
        long now = System.currentTimeMillis();

        int pingMs = 0;
        if (mc.getNetHandler() != null && mc.getNetHandler().getPlayerInfo(mc.thePlayer.getUniqueID()) != null) {
            pingMs = MathHelper.clamp_int(mc.getNetHandler().getPlayerInfo(mc.thePlayer.getUniqueID()).getResponseTime(), 0, 1000);
        }
        double latencyTicks = pingMs / 50.0;

        float power = chargeTicks / 20.0f;
        power = (power * power + power * 2.0f) / 3.0f;
        power = MathHelper.clamp_float(power, 0.15f, 1.0f);
        double launchSpeed = power * 3.0;

        double eyeX = mc.thePlayer.posX;
        double eyeY = mc.thePlayer.posY + mc.thePlayer.getEyeHeight();
        double eyeZ = mc.thePlayer.posZ;

        double tx = target.posX;
        double ty = target.posY + target.height * 0.62;
        double tz = target.posZ;
        double dist = Math.sqrt(Math.pow(tx - eyeX, 2) + Math.pow(ty - eyeY, 2) + Math.pow(tz - eyeZ, 2));

        // compute what the current constant-velocity bow solver predicts at the exact moment of release
        double flightTicks = Math.hypot(tx - eyeX, tz - eyeZ) / Math.max(0.25, launchSpeed);
        double predLeadX = tx;
        double predLeadY = ty;
        double predLeadZ = tz;
        float predYaw = mc.thePlayer.rotationYaw;
        float predPitch = mc.thePlayer.rotationPitch;

        for (int iter = 0; iter < 5; iter++) {
            double totalTicks = latencyTicks + flightTicks;
            predLeadX = tx + smoothVx * totalTicks;
            predLeadZ = tz + smoothVz * totalTicks;
            predLeadY = predictVerticalY(ty, target.onGround, smoothVy, target.hurtTime, totalTicks);

            double dx = predLeadX - eyeX;
            double dy = predLeadY - eyeY;
            double dz = predLeadZ - eyeZ;
            double horiz = Math.hypot(dx, dz);

            predYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
            double[] solved = solveArrowPitchAndFlightTicks(horiz, dy, launchSpeed);
            predPitch = (float) solved[0];
            flightTicks = solved[1];
        }

        float aimErrYaw = MathHelper.wrapAngleTo180_float(predYaw - mc.thePlayer.rotationYaw);
        float aimErrPitch = predPitch - mc.thePlayer.rotationPitch;

        double rawVx = MathHelper.clamp_double(target.posX - target.lastTickPosX, -0.6, 0.6);
        double rawVy = target.onGround ? 0.0 : MathHelper.clamp_double(target.posY - target.lastTickPosY, -0.6, 0.6);
        double rawVz = MathHelper.clamp_double(target.posZ - target.lastTickPosZ, -0.6, 0.6);

        ShotTracker shot = new ShotTracker();
        shot.id = shotCounter;
        shot.releaseMs = now;
        shot.chargeTicks = chargeTicks;
        shot.launchSpeed = launchSpeed;
        shot.pingMs = pingMs;
        shot.eyeX = eyeX;
        shot.eyeY = eyeY;
        shot.eyeZ = eyeZ;
        shot.releaseYaw = mc.thePlayer.rotationYaw;
        shot.releasePitch = mc.thePlayer.rotationPitch;
        shot.target = target;
        shot.distAtRelease = dist;
        shot.relTgtVx = rawVx;
        shot.relTgtVy = rawVy;
        shot.relTgtVz = rawVz;
        shot.relSmoothVx = smoothVx;
        shot.relSmoothVz = smoothVz;
        shot.relTgtSpeed = Math.hypot(rawVx, rawVz);
        shot.predFlightTicks = flightTicks;
        shot.predLeadX = predLeadX;
        shot.predLeadY = predLeadY;
        shot.predLeadZ = predLeadZ;
        shot.aimErrYaw = aimErrYaw;
        shot.aimErrPitch = aimErrPitch;
        shot.prevTgtX = target.posX;
        shot.prevTgtY = target.posY;
        shot.prevTgtZ = target.posZ;
        shot.lastHp = target.getHealth();
        activeShots.add(shot);

        writeLogLine(String.format(
                "[+%dms] SHOT#%d RELEASE tgt=%s dist=%.2f charge=%d spd=%.3f ping=%dms latT=%.2f | eye=(%.2f,%.2f,%.2f) plyRot=(%.2f,%.2f) | predRot=(%.2f,%.2f) aimErr=(%.2f,%.2f) predFlight=%.2f predLead=(%.2f,%.2f,%.2f) | tgtPos=(%.2f,%.2f,%.2f) rawV=(%.3f,%.3f,%.3f) smoothV=(%.3f,%.3f,%.3f) tgtSpd=%.3f gnd=%b ht=%d",
                elapsedMs(), shot.id, target.getName(), dist, chargeTicks, launchSpeed, pingMs, latencyTicks,
                eyeX, eyeY, eyeZ, shot.releaseYaw, shot.releasePitch,
                predYaw, predPitch, aimErrYaw, aimErrPitch, flightTicks, predLeadX, predLeadY, predLeadZ,
                target.posX, target.posY, target.posZ, rawVx, rawVy, rawVz, smoothVx, smoothVy, smoothVz,
                shot.relTgtSpeed, target.onGround, target.hurtTime
        ), false);

        // dump last few pre-release target ticks so we can see deceleration or strafe initiation before release
        int skip = Math.max(0, preBuffer.size() - PRE_DUMP_COUNT);
        int idx = 0;
        for (PreTickSample s : preBuffer) {
            if (idx++ < skip) continue;
            writeLogLine(String.format(
                    "  SHOT#%d PRE_TICK [+%dms] charge=%d pos=(%.3f,%.3f,%.3f) rawV=(%.3f,%.3f,%.3f) spd=%.3f acc=(%.3f,%.3f) smV=(%.3f,%.3f) gnd=%b ht=%d rot=(%.2f,%.2f)",
                    shot.id, s.elapsedMs, s.chargeTicks, s.x, s.y, s.z,
                    s.rawVx, s.rawVy, s.rawVz, Math.hypot(s.rawVx, s.rawVz),
                    s.accX, s.accZ, s.smoothVx, s.smoothVz, s.onGround, s.hurtTime, s.plyYaw, s.plyPitch
            ), false);
        }
    }

    private void updateActiveShots() {
        long now = System.currentTimeMillis();
        Iterator<ShotTracker> it = activeShots.iterator();

        while (it.hasNext()) {
            ShotTracker shot = it.next();
            shot.ticksSinceRelease++;

            // try attaching the spawned EntityArrow for this shot
            if (shot.arrow == null) {
                EntityArrow found = findSpawnedArrow(shot, now);
                if (found != null) {
                    shot.arrow = found;
                    claimedArrowIds.add(found.getEntityId());
                    shot.spawnDelayMs = now - shot.releaseMs;
                    writeLogLine(String.format(
                            "[+%dms] SHOT#%d ARROW_SPAWN id=%d delayMs=%d (%.2ft) arrowPos=(%.2f,%.2f,%.2f) arrowVel=(%.3f,%.3f,%.3f)",
                            elapsedMs(), shot.id, found.getEntityId(), shot.spawnDelayMs, shot.spawnDelayMs / 50.0,
                            found.posX, found.posY, found.posZ, found.motionX, found.motionY, found.motionZ
                    ), false);
                }
            }

            EntityPlayer tgt = shot.target;
            boolean tgtValid = tgt != null && !tgt.isDead && mc.theWorld.loadedEntityList.contains(tgt);

            double tvx = 0.0, tvy = 0.0, tvz = 0.0, tSpd = 0.0;
            if (tgtValid) {
                tvx = tgt.posX - shot.prevTgtX;
                tvy = tgt.posY - shot.prevTgtY;
                tvz = tgt.posZ - shot.prevTgtZ;
                tSpd = Math.hypot(tvx, tvz);
                shot.prevTgtX = tgt.posX;
                shot.prevTgtY = tgt.posY;
                shot.prevTgtZ = tgt.posZ;
                shot.endTgtSpeed = tSpd;

                if (tSpd < 0.03) {
                    shot.tgtStoppedTicks++;
                }

                // measure turn angle relative to target's horizontal velocity at release
                if (shot.relTgtSpeed > 0.04 && tSpd > 0.04) {
                    double dot = (shot.relTgtVx * tvx + shot.relTgtVz * tvz) / (shot.relTgtSpeed * tSpd);
                    dot = MathHelper.clamp_double(dot, -1.0, 1.0);
                    double turnDeg = Math.toDegrees(Math.acos(dot));
                    if (turnDeg > shot.maxTurnDeg) {
                        shot.maxTurnDeg = turnDeg;
                    }
                }

                if (!shot.hitConfirmed && (tgt.hurtTime == 9 || tgt.getHealth() < shot.lastHp)) {
                    shot.hitConfirmed = true;
                    shot.hitConfirmMs = now - shot.releaseMs;
                }
                shot.lastHp = tgt.getHealth();
            }

            if (shot.arrow != null && tgtValid) {
                shot.flightTicks++;
                EntityArrow a = shot.arrow;
                double tgtCenterY = tgt.posY + tgt.height * 0.62;
                double dx = a.posX - tgt.posX;
                double dy = a.posY - tgtCenterY;
                double dz = a.posZ - tgt.posZ;
                double centerDist = Math.sqrt(dx * dx + dy * dy + dz * dz);
                double boxDist = distanceToBox(a.posX, a.posY, a.posZ, tgt.getEntityBoundingBox());

                if (boxDist < shot.minBoxDist) {
                    shot.minBoxDist = boxDist;
                    shot.minCenterDist = centerDist;
                    shot.closestTick = shot.flightTicks;
                    shot.missDx = dx;
                    shot.missDy = dy;
                    shot.missDz = dz;
                }

                writeLogLine(String.format(
                        "[+%dms] SHOT#%d FLIGHT t=%d aPos=(%.2f,%.2f,%.2f) aVel=(%.3f,%.3f,%.3f) inGnd=%b | tgtPos=(%.2f,%.2f,%.2f) tgtV=(%.3f,%.3f,%.3f) tgtSpd=%.3f gnd=%b ht=%d | boxDist=%.3f ctrDist=%.3f d=(%.2f,%.2f,%.2f)",
                        elapsedMs(), shot.id, shot.flightTicks,
                        a.posX, a.posY, a.posZ, a.motionX, a.motionY, a.motionZ, a.inGround,
                        tgt.posX, tgt.posY, tgt.posZ, tvx, tvy, tvz, tSpd, tgt.onGround, tgt.hurtTime,
                        boxDist, centerDist, dx, dy, dz
                ), false);

                if (a.inGround) {
                    shot.groundedTicks++;
                }

                boolean arrowGone = a.isDead || !mc.theWorld.loadedEntityList.contains(a);
                if (shot.hitConfirmed && (arrowGone || shot.groundedTicks >= 1 || boxDist < 0.6)) {
                    finalizeShot(shot, "hit_confirmed");
                    it.remove();
                    continue;
                }
                if (shot.groundedTicks >= 2 || arrowGone) {
                    finalizeShot(shot, arrowGone ? "arrow_removed" : "in_ground");
                    it.remove();
                    continue;
                }
            }

            if (shot.ticksSinceRelease >= MAX_FLIGHT_TICKS || (now - shot.releaseMs) >= MAX_SHOT_AGE_MS || !tgtValid) {
                finalizeShot(shot, !tgtValid ? "target_lost" : "timeout");
                it.remove();
            }
        }
    }

    private EntityArrow findSpawnedArrow(ShotTracker shot, long now) {
        if (now - shot.releaseMs > shot.pingMs + 600L) {
            return null;
        }
        EntityArrow best = null;
        double bestDist = Double.MAX_VALUE;
        for (Entity ent : mc.theWorld.loadedEntityList) {
            if (!(ent instanceof EntityArrow arrow)) continue;
            if (claimedArrowIds.contains(arrow.getEntityId()) || arrow.inGround || arrow.isDead) continue;

            boolean ownerMatch = arrow.shootingEntity == mc.thePlayer;
            double d = arrow.getDistance(shot.eyeX, shot.eyeY, shot.eyeZ);
            if (ownerMatch || (arrow.shootingEntity == null && d < 6.0)) {
                if (d < bestDist) {
                    bestDist = d;
                    best = arrow;
                }
            }
        }
        return best;
    }

    private void finalizeShot(ShotTracker shot, String reason) {
        boolean hit = shot.hitConfirmed;
        String missStr = shot.minBoxDist < 999.0
                ? String.format("%.2f (d=%.2f,%.2f,%.2f)", shot.minBoxDist, shot.missDx, shot.missDy, shot.missDz)
                : "no_arrow";

        lastSummaryHud = String.format("#%d %s | minBox=%s | turn=%.0f",
                shot.id, hit ? "HIT" : "MISS",
                shot.minBoxDist < 999.0 ? String.format("%.2f", shot.minBoxDist) : "n/a",
                shot.maxTurnDeg);

        writeLogLine(String.format(
                "[+%dms] SHOT#%d SUMMARY reason=%s hit=%b dist=%.2f charge=%d spd=%.3f ping=%dms spawnMs=%d | predFlight=%.2f closestTick=%d | minBox=%.3f minCtr=%.3f miss=(%.2f,%.2f,%.2f) | aimErr=(%.2f,%.2f) | relSpd=%.3f endSpd=%.3f stopTicks=%d maxTurn=%.1fdeg",
                elapsedMs(), shot.id, reason, hit, shot.distAtRelease, shot.chargeTicks, shot.launchSpeed,
                shot.pingMs, shot.spawnDelayMs, shot.predFlightTicks, shot.closestTick,
                shot.minBoxDist < 999.0 ? shot.minBoxDist : -1.0,
                shot.minCenterDist < 999.0 ? shot.minCenterDist : -1.0,
                shot.missDx, shot.missDy, shot.missDz,
                shot.aimErrYaw, shot.aimErrPitch,
                shot.relTgtSpeed, shot.endTgtSpeed, shot.tgtStoppedTicks, shot.maxTurnDeg
        ), false);
    }

    private double distanceToBox(double x, double y, double z, AxisAlignedBB bb) {
        double cx = MathHelper.clamp_double(x, bb.minX, bb.maxX);
        double cy = MathHelper.clamp_double(y, bb.minY, bb.maxY);
        double cz = MathHelper.clamp_double(z, bb.minZ, bb.maxZ);
        return Math.sqrt(Math.pow(x - cx, 2) + Math.pow(y - cy, 2) + Math.pow(z - cz, 2));
    }

    private EntityPlayer findBestTarget(double maxRange, double maxFov) {
        EntityPlayer best = null;
        double bestScore = Double.MAX_VALUE;
        AntiBot antiBot = getModule(AntiBot.class);

        for (EntityPlayer p : mc.theWorld.playerEntities) {
            if (p == null || p == mc.thePlayer || !p.isEntityAlive()) continue;
            if (Demise.INSTANCE.getFriendManager().isFriend(p)) continue;
            if (PlayerUtils.isInTeam(p)) continue;
            if (antiBot != null && antiBot.isBot(p)) continue;

            double dist = mc.thePlayer.getDistanceToEntity(p);
            if (dist > maxRange || dist < 1.0) continue;

            double dx = p.posX - mc.thePlayer.posX;
            double dy = (p.posY + p.height * 0.62) - (mc.thePlayer.posY + mc.thePlayer.getEyeHeight());
            double dz = p.posZ - mc.thePlayer.posZ;
            double horiz = Math.hypot(dx, dz);
            float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
            float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.max(0.01, horiz)));
            float ang = (float) Math.hypot(
                    MathHelper.wrapAngleTo180_float(yaw - mc.thePlayer.rotationYaw),
                    pitch - mc.thePlayer.rotationPitch
            );
            if (ang > maxFov) continue;

            double score = (drawTarget != null && p == drawTarget) ? ang * 0.7 : ang;
            if (score < bestScore) {
                bestScore = score;
                best = p;
            }
        }
        return best;
    }

    private double predictVerticalY(double startY, boolean onGround, double vy, int hurtTime, double ticks) {
        if (onGround || hurtTime > 0) {
            return startY;
        }
        double simY = startY;
        double simVy = MathHelper.clamp_double(vy, -0.6, 0.35);
        int steps = Math.min(18, (int) Math.ceil(ticks));
        for (int i = 0; i < steps; i++) {
            simY += simVy;
            simVy = (simVy - 0.08) * 0.98;
            if (simY < startY - 0.5) {
                simY = startY - 0.5;
                break;
            }
        }
        return MathHelper.clamp_double(simY, startY - 0.5, startY + 1.0);
    }

    private double[] solveArrowPitchAndFlightTicks(double horizDist, double deltaY, double speed) {
        if (horizDist < 0.05) {
            return new double[]{deltaY >= 0.0 ? -90.0 : 90.0, 0.0};
        }
        double low = -45.0;
        double high = 80.0;
        double bestPitch = -Math.toDegrees(Math.atan2(deltaY, horizDist));
        double bestFlight = horizDist / Math.max(0.25, speed);

        for (int b = 0; b < 14; b++) {
            double mid = (low + high) * 0.5;
            double rad = Math.toRadians(-mid);
            double vx = Math.cos(rad) * speed;
            double vy = Math.sin(rad) * speed;

            double px = 0.0;
            double py = 0.0;
            double hitY = -9999.0;
            double hitTick = 60.0;

            for (int tick = 1; tick <= 60; tick++) {
                double prevX = px;
                double prevY = py;
                px += vx;
                py += vy;
                vx *= 0.99;
                vy = vy * 0.99 - 0.05;

                if (px >= horizDist) {
                    double frac = (horizDist - prevX) / Math.max(1e-6, px - prevX);
                    hitY = prevY + (py - prevY) * frac;
                    hitTick = (tick - 1) + frac;
                    break;
                }
                if (py < deltaY - 25.0 && vy < 0.0) {
                    break;
                }
            }

            if (hitY == -9999.0 || hitY < deltaY) {
                high = mid;
                if (hitY != -9999.0) {
                    bestPitch = mid;
                    bestFlight = hitTick;
                }
            } else {
                low = mid;
                bestPitch = mid;
                bestFlight = hitTick;
            }
        }
        return new double[]{bestPitch, bestFlight};
    }

    @EventTarget
    public void onRender2D(Render2DEvent e) {
        if (!isEnabled() || mc.thePlayer == null) return;
        ScaledResolution sr = new ScaledResolution(mc);

        String tgtStr = drawTarget != null
                ? String.format("Tgt=%s Dist=%.1f Spd=%.2f", drawTarget.getName(), mc.thePlayer.getDistanceToEntity(drawTarget), Math.hypot(smoothVx, smoothVz))
                : "No target";
        String hud = String.format("BOW REC | Shots:%d InFlight:%d | %s | Last:%s",
                shotCounter, activeShots.size(), tgtStr, lastSummaryHud);
        Color col = activeShots.isEmpty() ? new Color(215, 165, 65) : new Color(95, 225, 125);
        Fonts.outfitMedium.get(15).drawStringWithShadow(hud, 10, sr.getScaledHeight() - 40, col.getRGB());
    }

    // writes and flushes every bow event/tick immediately so telemetry is never lost
    private void writeLogLine(String line, boolean overwrite) {
        if (logFile == null) return;
        try (BufferedWriter writer = new BufferedWriter(new FileWriter(logFile, !overwrite))) {
            writer.write(line);
            writer.newLine();
            writer.flush();
        } catch (IOException ex) {
            System.err.println("[CombatRecorder] failed writing bow log: " + ex.getMessage());
            ex.printStackTrace();
        }
    }

    private static class PreTickSample {
        final long elapsedMs;
        final int chargeTicks;
        final double x, y, z;
        final double rawVx, rawVy, rawVz;
        final double smoothVx, smoothVy, smoothVz;
        final double accX, accZ;
        final boolean onGround;
        final int hurtTime;
        final float plyYaw, plyPitch;

        PreTickSample(long elapsedMs, int chargeTicks, double x, double y, double z,
                      double rawVx, double rawVy, double rawVz,
                      double smoothVx, double smoothVy, double smoothVz,
                      double accX, double accZ, boolean onGround, int hurtTime,
                      float plyYaw, float plyPitch) {
            this.elapsedMs = elapsedMs;
            this.chargeTicks = chargeTicks;
            this.x = x;
            this.y = y;
            this.z = z;
            this.rawVx = rawVx;
            this.rawVy = rawVy;
            this.rawVz = rawVz;
            this.smoothVx = smoothVx;
            this.smoothVy = smoothVy;
            this.smoothVz = smoothVz;
            this.accX = accX;
            this.accZ = accZ;
            this.onGround = onGround;
            this.hurtTime = hurtTime;
            this.plyYaw = plyYaw;
            this.plyPitch = plyPitch;
        }
    }

    private static class ShotTracker {
        int id;
        long releaseMs;
        int chargeTicks;
        double launchSpeed;
        int pingMs;
        double eyeX, eyeY, eyeZ;
        float releaseYaw, releasePitch;
        EntityPlayer target;
        double distAtRelease;
        double relTgtVx, relTgtVy, relTgtVz;
        double relSmoothVx, relSmoothVz;
        double relTgtSpeed;
        double predFlightTicks;
        double predLeadX, predLeadY, predLeadZ;
        float aimErrYaw, aimErrPitch;

        EntityArrow arrow = null;
        long spawnDelayMs = -1L;
        int ticksSinceRelease = 0;
        int flightTicks = 0;
        int groundedTicks = 0;

        double prevTgtX, prevTgtY, prevTgtZ;
        float lastHp;
        double endTgtSpeed = 0.0;
        int tgtStoppedTicks = 0;
        double maxTurnDeg = 0.0;

        boolean hitConfirmed = false;
        long hitConfirmMs = -1L;
        double minBoxDist = 999.0;
        double minCenterDist = 999.0;
        int closestTick = -1;
        double missDx = 0.0, missDy = 0.0, missDz = 0.0;
    }
}
