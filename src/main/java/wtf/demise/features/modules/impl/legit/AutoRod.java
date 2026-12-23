package wtf.demise.features.modules.impl.legit;

import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.monster.EntityMob;
import net.minecraft.entity.passive.EntityAnimal;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemFishingRod;
import net.minecraft.item.ItemStack;
import net.minecraft.util.MathHelper;
import wtf.demise.Demise;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.player.UpdateEvent;
import wtf.demise.events.impl.render.Render2DEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.modules.impl.combat.AntiBot;
import wtf.demise.features.modules.impl.combat.KillAura;
import wtf.demise.features.modules.impl.player.Scaffold;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.MultiBoolValue;
import wtf.demise.features.values.impl.SliderValue;
import wtf.demise.utils.math.TimerUtils;
import wtf.demise.utils.misc.SpoofSlotUtils;
import wtf.demise.utils.player.PlayerUtils;

import java.util.Arrays;

@ModuleInfo(name = "AutoRod", description = "Automatically rods with 1.8.9 hook physics and physical lead aim.")
public class AutoRod extends Module {
    private static final double ROD_INITIAL_SPEED = 1.5D;
    private static final double ROD_AIR_DRAG = 0.92D;
    private static final double ROD_GRAVITY = 0.03999999910593033D;
    private static final int MAX_ROD_SIM_TICKS = 40;
    private static final int VEL_WINDOW = 6;

    private final SliderValue minRange = new SliderValue("Min range", 3.0f, 1.0f, 12.0f, 0.1f, this);
    private final SliderValue maxRange = new SliderValue("Max range", 7.5f, 1.0f, 14.0f, 0.1f, this);
    private final SliderValue maxDelay = new SliderValue("Max delay", 150, 0, 1000, 10, this);
    private final SliderValue maxRecastDelay = new SliderValue("Max recast delay", 550, 100, 1500, 25, this);
    private final SliderValue fov = new SliderValue("Fov", 90, 0, 360, 1, this);
    private final BoolValue rotate = new BoolValue("Rotate", true, this);
    private final SliderValue aimSpeed = new SliderValue("Aim speed", 480, 120, 900, 10, this, rotate::get);
    private final SliderValue aimTolerance = new SliderValue("Aim tolerance", 3.0f, 0.5f, 10.0f, 0.5f, this, rotate::get);
    private final BoolValue pingComp = new BoolValue("Ping lead", true, this, rotate::get);
    private final BoolValue onlyOnKillAura = new BoolValue("Only on kill aura", false, this);
    // referenced by KillAura to yield aura rotations while AutoRod is aiming or throwing
    public final BoolValue overrideAuraRots = new BoolValue("Override kill aura rots", false, this);

    private final MultiBoolValue allowedTargets = new MultiBoolValue("Allowed targets", Arrays.asList(
            new BoolValue("Players", true),
            new BoolValue("Non players", false),
            new BoolValue("Teams", true),
            new BoolValue("Bots", false),
            new BoolValue("Invisibles", false),
            new BoolValue("Dead", false)
    ), this);

    private final TimerUtils recastTimer = new TimerUtils();
    private final TimerUtils delayTimer = new TimerUtils();
    private boolean usingRod;
    private int oldSlot = -1;
    private long expectedFlightMs = 250L;
    private static EntityLivingBase currentTarget;
    public boolean rotating;

    // 6-tick sliding position window avoids zero-velocity collapse between multiplayer s14 packets
    private EntityLivingBase trackedTarget;
    private final double[] histX = new double[VEL_WINDOW];
    private final double[] histZ = new double[VEL_WINDOW];
    private int histCount;
    private int histHead;
    private double lastRawVx;
    private double lastRawVz;
    private double smoothVx;
    private double smoothVz;
    private int zeroRawTicks;
    private double lastValidPingMs = 150.0D;

    // solved physical target angles shared between render-frame aim smoothing and tick throw gating
    private boolean hasSolvedAim;
    private float solvedYaw;
    private float solvedPitch;
    private long lastAimFrameNanos;

    @Override
    public void onDisable() {
        reset();
        clearTargetTracking();
    }

    @EventTarget
    public void onUpdate(UpdateEvent e) {
        if (mc.theWorld == null || mc.thePlayer == null) {
            return;
        }

        currentTarget = findTarget();

        if (currentTarget == null || !mc.thePlayer.canEntityBeSeen(currentTarget) || mc.thePlayer.isUsingItem() || (!getModule(KillAura.class).isEnabled() && onlyOnKillAura.get())) {
            if (!getModule(Scaffold.class).isEnabled()) {
                reset();
            }
            if (currentTarget == null) {
                clearTargetTracking();
            }
            rotating = false;
            hasSolvedAim = false;
            return;
        }

        updateTargetVelocity(currentTarget);

        float range = (float) PlayerUtils.getDistanceToEntityBox(currentTarget);
        double retractCap = usingRod ? maxRange.get() + 1.5D : maxRange.get();

        if (range >= minRange.get() && range <= retractCap && getFovAngleTo(currentTarget) <= fov.get()) {
            rotating = rotate.get() && (KillAura.currentTarget == null || overrideAuraRots.get());

            double[] aimSolution = solvePredictedRodAim(currentTarget);
            if (aimSolution != null) {
                solvedYaw = (float) aimSolution[0];
                solvedPitch = (float) aimSolution[1];
                expectedFlightMs = Math.max(150L, Math.round(aimSolution[2] * 50.0D + 100.0D));
                hasSolvedAim = true;
            } else {
                hasSolvedAim = false;
            }

            if (!usingRod) {
                // gate throw on solved aim alignment only when AutoRod controls rotations
                boolean aligned = !rotating || (hasSolvedAim && isAimAligned(solvedYaw, solvedPitch));
                if (aligned && delayTimer.hasTimeElapsed(maxDelay.get()) && currentTarget.hurtTime <= 3) {
                    if (findRod() == -1) {
                        return;
                    }
                    useRod();
                    resetInUsingRod();
                }
            } else {
                boolean hookedEntity = mc.thePlayer.fishEntity != null && mc.thePlayer.fishEntity.caughtEntity != null;
                boolean bobberGrounded = mc.thePlayer.fishEntity != null && mc.thePlayer.fishEntity.ticksExisted > 3 && (mc.thePlayer.fishEntity.onGround || mc.thePlayer.fishEntity.isCollidedHorizontally);
                long holdWindowMs = Math.min((long) maxRecastDelay.get(), Math.max(200L, expectedFlightMs));

                // swapping off the rod slot immediately destroys EntityFishHook on the server, so wait for hit or flight timeout
                if (hookedEntity || currentTarget.hurtTime >= 8 || bobberGrounded || recastTimer.hasTimeElapsed(holdWindowMs)) {
                    reset();
                }
            }
        } else {
            rotating = false;
            hasSolvedAim = false;
            reset();
        }
    }

    @EventTarget
    public void onRender2D(Render2DEvent e) {
        if (mc.theWorld == null || mc.thePlayer == null || !rotate.get() || !rotating || !hasSolvedAim || currentTarget == null) {
            lastAimFrameNanos = 0L;
            return;
        }

        // keep aiming until the rod is actually thrown, then let the player move freely while bobber flies
        if (usingRod) {
            lastAimFrameNanos = 0L;
            return;
        }

        if (mc.currentScreen != null) {
            lastAimFrameNanos = 0L;
            return;
        }

        long now = System.nanoTime();
        if (lastAimFrameNanos == 0L) {
            lastAimFrameNanos = now;
            return;
        }

        double dtSec = Math.min(0.05D, Math.max(0.0005D, (now - lastAimFrameNanos) / 1_000_000_000.0D));
        lastAimFrameNanos = now;

        applyPhysicalGcdAim(solvedYaw, solvedPitch, dtSec);
    }

    private void updateTargetVelocity(EntityLivingBase target) {
        if (trackedTarget != target) {
            trackedTarget = target;
            histCount = 0;
            histHead = 0;
            lastRawVx = 0.0D;
            lastRawVz = 0.0D;
            smoothVx = 0.0D;
            smoothVz = 0.0D;
            zeroRawTicks = 0;
        }

        double rawVx = target.posX - target.lastTickPosX;
        double rawVz = target.posZ - target.lastTickPosZ;

        boolean flipX = (rawVx * lastRawVx < 0.0D) && Math.abs(rawVx) > 0.04D;
        boolean flipZ = (rawVz * lastRawVz < 0.0D) && Math.abs(rawVz) > 0.04D;
        if (flipX || flipZ) {
            // flush stale pre-strafe samples immediately so counter-strafing does not overshoot
            histCount = 0;
            histHead = 0;
            smoothVx = rawVx;
            smoothVz = rawVz;
        }
        lastRawVx = rawVx;
        lastRawVz = rawVz;

        histX[histHead] = target.posX;
        histZ[histHead] = target.posZ;
        histHead = (histHead + 1) % VEL_WINDOW;
        if (histCount < VEL_WINDOW) {
            histCount++;
        }

        double winVx = rawVx;
        double winVz = rawVz;
        if (histCount >= 2) {
            int oldestIdx = (histHead - histCount + VEL_WINDOW) % VEL_WINDOW;
            int newestIdx = (histHead - 1 + VEL_WINDOW) % VEL_WINDOW;
            double span = histCount - 1;
            winVx = (histX[newestIdx] - histX[oldestIdx]) / span;
            winVz = (histZ[newestIdx] - histZ[oldestIdx]) / span;
        }

        if (Math.hypot(rawVx, rawVz) < 0.008D) {
            zeroRawTicks++;
        } else {
            zeroRawTicks = 0;
        }

        if (zeroRawTicks >= 4) {
            smoothVx *= 0.45D;
            smoothVz *= 0.45D;
        } else {
            smoothVx = smoothVx * 0.25D + winVx * 0.75D;
            smoothVz = smoothVz * 0.25D + winVz * 0.75D;
        }
    }

    private void clearTargetTracking() {
        trackedTarget = null;
        histCount = 0;
        histHead = 0;
        lastRawVx = 0.0D;
        lastRawVz = 0.0D;
        smoothVx = 0.0D;
        smoothVz = 0.0D;
        zeroRawTicks = 0;
        lastAimFrameNanos = 0L;
        hasSolvedAim = false;
    }

    private double[] solvePredictedRodAim(EntityLivingBase target) {
        double eyeX = mc.thePlayer.posX;
        double eyeY = mc.thePlayer.posY + mc.thePlayer.getEyeHeight();
        double eyeZ = mc.thePlayer.posZ;

        double latencyTicks = 0.0D;
        if (pingComp.get()) {
            double pingMs = getPlayerPingMs();
            // add 1 tick to cover client-to-server C08PacketPlayerBlockPlacement arrival before hook spawns
            latencyTicks = Math.max(0.0D, pingMs / 50.0D) + 1.0D;
        }

        double flightTicks = Math.max(1.0D, Math.hypot(target.posX - eyeX, target.posZ - eyeZ) / ROD_INITIAL_SPEED);
        double solvedYawDeg = mc.thePlayer.rotationYaw;
        double solvedPitchDeg = mc.thePlayer.rotationPitch;

        for (int iter = 0; iter < 5; iter++) {
            double totalTicks = latencyTicks + flightTicks;
            double horizDamp = totalTicks > 8.0D
                    ? 1.0D - 0.18D * MathHelper.clamp_double((totalTicks - 8.0D) / 14.0D, 0.0D, 1.0D)
                    : 1.0D;
            double leadScale = computeHorizLeadTicks(smoothVx, smoothVz, totalTicks * horizDamp, target.onGround, target.hurtTime);

            double predX = target.posX + smoothVx * leadScale;
            double predZ = target.posZ + smoothVz * leadScale;
            double predBaseY = predictVerticalY(target, totalTicks);
            // EntityFishHook expands target aabb by 0.3f, so chest center maximizes upper and lower hit margin
            double predAimY = predBaseY + target.height * 0.50D;

            double dx = predX - eyeX;
            double dz = predZ - eyeZ;
            solvedYawDeg = Math.toDegrees(Math.atan2(dz, dx)) - 90.0D;

            // EntityFishHook spawns 0.16 laterally and 0.10 below eye height
            double yawRad = Math.toRadians(solvedYawDeg);
            double spawnX = eyeX - Math.cos(yawRad) * 0.16D;
            double spawnY = eyeY - 0.10D;
            double spawnZ = eyeZ - Math.sin(yawRad) * 0.16D;

            double horizDist = Math.hypot(predX - spawnX, predZ - spawnZ);
            double[] pitchResult = solveRodPitchAndFlightTicks(horizDist, predAimY - spawnY);
            if (pitchResult == null) {
                return null;
            }

            solvedPitchDeg = pitchResult[0];
            flightTicks = pitchResult[1];
        }

        return new double[]{solvedYawDeg, solvedPitchDeg, flightTicks};
    }

    private double predictVerticalY(EntityLivingBase target, double totalTicks) {
        double y = target.posY;
        if (target.onGround || target.hurtTime > 0) {
            return y;
        }

        double vy = target.posY - target.lastTickPosY;
        int wholeTicks = (int) Math.floor(totalTicks);
        double frac = totalTicks - wholeTicks;

        for (int t = 0; t < wholeTicks; t++) {
            double nextY = y + vy;
            if (nextY < target.posY - 2.0D && vy < 0.0D) {
                break;
            }
            y = nextY;
            vy = (vy - 0.08D) * 0.98D;
        }
        return y + vy * frac;
    }

    private double[] solveRodPitchAndFlightTicks(double horizDist, double deltaY) {
        if (horizDist < 0.25D) {
            double pitch = -Math.toDegrees(Math.atan2(deltaY, Math.max(0.05D, horizDist)));
            return new double[]{MathHelper.clamp_float((float) pitch, -89.0f, 89.0f), 1.0D};
        }

        double lo = -85.0D;
        double hi = 65.0D;
        double bestPitch = Double.NaN;
        double bestTicks = 1.0D;
        double bestDiff = Double.MAX_VALUE;

        // binary search downward from high arc to flat arc, matching EntityFishHook 1.5 speed and 0.92 drag
        for (int i = 0; i < 22; i++) {
            double mid = 0.5D * (lo + hi);
            double[] sim = simulateRodAtHorizDist(mid, horizDist);
            double yAtDist = sim[0];
            double diff = yAtDist - deltaY;

            if (Math.abs(diff) < bestDiff) {
                bestDiff = Math.abs(diff);
                bestPitch = mid;
                bestTicks = sim[1];
            }

            if (diff > 0.0D) {
                // hook arrived above target, so aim lower (more positive pitch in minecraft)
                lo = mid;
            } else {
                hi = mid;
            }
        }

        if (Double.isNaN(bestPitch) || bestDiff > 1.5D) {
            return null;
        }

        return new double[]{bestPitch, bestTicks};
    }

    private double[] simulateRodAtHorizDist(double pitchDeg, double targetHorizDist) {
        double pitchRad = Math.toRadians(pitchDeg);
        double vx = Math.cos(pitchRad) * ROD_INITIAL_SPEED;
        double vy = -Math.sin(pitchRad) * ROD_INITIAL_SPEED;

        double px = 0.0D;
        double py = 0.0D;

        for (int tick = 1; tick <= MAX_ROD_SIM_TICKS; tick++) {
            double prevX = px;
            double prevY = py;
            // EntityFishHook moves by motion first, then applies 0.04 gravity and 0.92 air drag
            px += vx;
            py += vy;
            vy = (vy - ROD_GRAVITY) * ROD_AIR_DRAG;
            vx *= ROD_AIR_DRAG;

            if (px >= targetHorizDist) {
                double span = Math.max(1e-6D, px - prevX);
                double frac = MathHelper.clamp_double((targetHorizDist - prevX) / span, 0.0D, 1.0D);
                double interpY = prevY + (py - prevY) * frac;
                double interpTicks = (tick - 1) + frac;
                return new double[]{interpY, interpTicks};
            }
        }

        return new double[]{py, MAX_ROD_SIM_TICKS};
    }

    private void applyPhysicalGcdAim(float targetYaw, float targetPitch, double dtSec) {
        float curYaw = mc.thePlayer.rotationYaw;
        float curPitch = mc.thePlayer.rotationPitch;

        float yawDiff = MathHelper.wrapAngleTo180_float(targetYaw - curYaw);
        float pitchDiff = MathHelper.clamp_float(targetPitch, -90.0f, 90.0f) - curPitch;
        double totalErr = Math.hypot(yawDiff, pitchDiff);

        if (totalErr < 0.05D) {
            return;
        }

        float ease = totalErr <= 3.5D ? 0.60f : (float) (1.0D - Math.exp(-16.0D * dtSec));
        float maxStep = (float) (aimSpeed.get() * dtSec);

        float stepYaw = yawDiff * ease;
        float stepPitch = pitchDiff * ease;
        double stepMag = Math.hypot(stepYaw, stepPitch);
        if (stepMag > maxStep && stepMag > 1e-6D) {
            float scale = (float) (maxStep / stepMag);
            stepYaw *= scale;
            stepPitch *= scale;
        }

        // quantize deltas to vanilla mouse sensitivity gcd steps so rotations match real mouse packets
        float sens = mc.gameSettings.mouseSensitivity * 0.6f + 0.2f;
        float gcd = sens * sens * sens * 8.0f * 0.15f;

        if (gcd > 1e-5f) {
            stepYaw = Math.round(stepYaw / gcd) * gcd;
            stepPitch = Math.round(stepPitch / gcd) * gcd;
        }

        mc.thePlayer.rotationYaw = curYaw + stepYaw;
        mc.thePlayer.rotationPitch = MathHelper.clamp_float(curPitch + stepPitch, -90.0f, 90.0f);
    }

    private boolean isAimAligned(float targetYaw, float targetPitch) {
        float yawDiff = MathHelper.wrapAngleTo180_float(targetYaw - mc.thePlayer.rotationYaw);
        float pitchDiff = targetPitch - mc.thePlayer.rotationPitch;
        return Math.hypot(yawDiff, pitchDiff) <= aimTolerance.get();
    }

    private double computeHorizLeadTicks(double vx, double vz, double leadTicks, boolean onGround, int hurtTime) {
        double spd = Math.hypot(vx, vz);
        if (hurtTime <= 0 && spd <= 0.34D) {
            return leadTicks;
        }
        // knockback velocity decays every tick via air drag or ground friction instead of staying constant
        double decay = onGround ? 0.62D : 0.84D;
        int whole = (int) Math.floor(leadTicks);
        double frac = leadTicks - whole;
        double sum = 0.0D;
        double factor = 1.0D;
        for (int i = 0; i < whole; i++) {
            sum += factor;
            factor *= decay;
        }
        return sum + factor * frac;
    }

    private float getFovAngleTo(EntityLivingBase target) {
        double dx = target.posX - mc.thePlayer.posX;
        double dy = (target.posY + target.height * 0.50D) - (mc.thePlayer.posY + mc.thePlayer.getEyeHeight());
        double dz = target.posZ - mc.thePlayer.posZ;
        double horiz = Math.hypot(dx, dz);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0D);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.max(0.01D, horiz)));
        return (float) Math.hypot(
                MathHelper.wrapAngleTo180_float(yaw - mc.thePlayer.rotationYaw),
                pitch - mc.thePlayer.rotationPitch
        );
    }

    private double getPlayerPingMs() {
        if (mc.isSingleplayer() || mc.getNetHandler() == null || mc.thePlayer == null) {
            return 0.0D;
        }
        NetworkPlayerInfo info = mc.getNetHandler().getPlayerInfo(mc.thePlayer.getUniqueID());
        if (info != null && info.getResponseTime() > 0) {
            lastValidPingMs = info.getResponseTime();
        }
        return lastValidPingMs;
    }

    public EntityLivingBase findTarget() {
        EntityLivingBase target = null;
        double searchRange = usingRod ? maxRange.get() + 1.5D : maxRange.get();
        double closestDistance = searchRange + 0.4;

        for (Entity entity : mc.theWorld.loadedEntityList) {
            double distanceToEntity = PlayerUtils.getDistanceToEntityBox(entity);

            if (entity != mc.thePlayer && distanceToEntity <= searchRange) {
                if (!(entity instanceof EntityAnimal || entity instanceof EntityMob || entity instanceof EntityVillager || entity instanceof EntityPlayer)) {
                    continue;
                }

                if (entity instanceof EntityAnimal || entity instanceof EntityMob || entity instanceof EntityVillager) {
                    if (!allowedTargets.isEnabled("Non players")) continue;
                }

                if (entity.isInvisible() && !allowedTargets.isEnabled("Invisibles")) continue;
                if (entity.isDead && !allowedTargets.isEnabled("Dead")) continue;

                if (entity instanceof EntityPlayer) {
                    if (!allowedTargets.isEnabled("Players")) continue;
                    if (Demise.INSTANCE.getFriendManager().isFriend((EntityPlayer) entity)) continue;
                    if (!allowedTargets.isEnabled("Bots") && getModule(AntiBot.class).isBot((EntityPlayer) entity))
                        continue;
                    if (PlayerUtils.isInTeam(entity) && !allowedTargets.isEnabled("Teams")) continue;
                }

                if (distanceToEntity < closestDistance) {
                    target = (EntityLivingBase) entity;
                    closestDistance = distanceToEntity;
                }
            }
        }

        return target;
    }

    private void resetInUsingRod() {
        recastTimer.reset();
        usingRod = true;
    }

    private void resetOutsideOfUsingRod() {
        recastTimer.reset();
        delayTimer.reset();
        oldSlot = -1;
        usingRod = false;
    }

    private void reset() {
        // only restore slot and sync controller when we actually swapped to the rod
        if (!usingRod && oldSlot == -1) {
            return;
        }
        if (mc.thePlayer != null && oldSlot != -1) {
            mc.thePlayer.inventory.currentItem = oldSlot;
            mc.playerController.syncCurrentPlayItem();
        }
        SpoofSlotUtils.stopSpoofing();
        resetOutsideOfUsingRod();
    }

    private int findRod() {
        for (int i = 36; i < 45; i++) {
            ItemStack stack = mc.thePlayer.inventoryContainer.getSlot(i).getStack();
            if (stack != null && stack.getItem() instanceof ItemFishingRod) {
                return i;
            }
        }
        return -1;
    }

    private void useRod() {
        int rod = findRod();
        if (rod == -1) {
            return;
        }

        SpoofSlotUtils.startSpoofing(mc.thePlayer.inventory.currentItem);
        oldSlot = mc.thePlayer.inventory.currentItem;

        mc.thePlayer.inventory.currentItem = rod - 36;
        mc.playerController.sendUseItem(mc.thePlayer, mc.theWorld, mc.thePlayer.inventoryContainer.getSlot(rod).getStack());
    }
}
