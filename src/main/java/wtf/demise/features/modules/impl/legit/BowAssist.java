package wtf.demise.features.modules.impl.legit;

import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemBow;
import net.minecraft.item.ItemStack;
import net.minecraft.util.MathHelper;
import wtf.demise.Demise;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.render.Render3DEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.modules.impl.combat.AntiBot;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.SliderValue;
import wtf.demise.utils.player.PlayerUtils;

import java.util.UUID;

@ModuleInfo(name = "BowAssist", description = "Legit physical bow aim assist with 1.8.9 drag, velocity, and ping prediction.")
public class BowAssist extends Module {
    private final SliderValue fov = new SliderValue("FOV", 45, 10, 180, 1, this);
    private final SliderValue maxRange = new SliderValue("Max range", 55, 10, 100, 1, this);
    private final SliderValue aimSpeed = new SliderValue("Aim speed", 480, 40, 720, 10, this);
    private final SliderValue relaxZone = new SliderValue("Relax zone", 1.8f, 0.0f, 5.0f, 0.2f, this);
    private final SliderValue hitChance = new SliderValue("Hit chance", 100, 10, 100, 5, this);
    private final BoolValue pingLead = new BoolValue("Ping lead", true, this);
    private final BoolValue requireLos = new BoolValue("Require LOS", true, this);
    private final BoolValue ignoreTeams = new BoolValue("Ignore teams", true, this);
    private final BoolValue ignoreBots = new BoolValue("Ignore bots", true, this);
    private final BoolValue ignoreInvis = new BoolValue("Ignore invisibles", true, this);

    private EntityPlayer lockedTarget;
    private UUID lockedTargetId;
    private long lastFrameNanos = 0L;
    private float gcdYawRemainder = 0.0f;
    private float gcdPitchRemainder = 0.0f;
    private boolean wasDrawingBow = false;
    private boolean shotWillHit = true;
    private float missYawOffset = 0.0f;
    private float missPitchOffset = 0.0f;
    private int lastVelTick = -1;
    private int lastValidPingMs = 0;
    private double smoothVx = 0.0;
    private double smoothVy = 0.0;
    private double smoothVz = 0.0;
    private int zeroRawTicks = 0;
    private static final int VEL_WINDOW = 6;
    private final double[] histX = new double[VEL_WINDOW];
    private final double[] histZ = new double[VEL_WINDOW];
    private int histCount = 0;
    private int histHead = 0;

    @Override
    public void onDisable() {
        resetState();
    }

    private void resetState() {
        lockedTarget = null;
        lockedTargetId = null;
        lastVelTick = -1;
        gcdYawRemainder = 0.0f;
        gcdPitchRemainder = 0.0f;
        wasDrawingBow = false;
        shotWillHit = true;
        missYawOffset = 0.0f;
        missPitchOffset = 0.0f;
        smoothVx = 0.0;
        smoothVy = 0.0;
        smoothVz = 0.0;
        zeroRawTicks = 0;
        histCount = 0;
        histHead = 0;
    }

    @EventTarget
    public void onRender3D(Render3DEvent e) {
        long now = System.nanoTime();
        if (mc.theWorld == null || mc.thePlayer == null || mc.currentScreen != null
                || !mc.thePlayer.isUsingItem()
                || mc.thePlayer.getItemInUse() == null
                || !(mc.thePlayer.getItemInUse().getItem() instanceof ItemBow)) {
            lastFrameNanos = now;
            resetState();
            return;
        }

        float dtSec = lastFrameNanos == 0L ? 0.016f : (float) Math.min(0.05, Math.max(0.0005, (now - lastFrameNanos) / 1_000_000_000.0));
        lastFrameNanos = now;

        EntityPlayer target = findTarget();
        if (target == null) {
            resetState();
            return;
        }

        if (lockedTargetId == null || !lockedTargetId.equals(target.getUniqueID())) {
            lockedTarget = target;
            lockedTargetId = target.getUniqueID();
            lastVelTick = -1;
            smoothVx = 0.0;
            smoothVy = 0.0;
            smoothVz = 0.0;
            zeroRawTicks = 0;
            histCount = 0;
            histHead = 0;
        } else {
            lockedTarget = target;
        }

        // update target velocity using a sliding position window so 1-2 tick packet
        // gaps never collapse lead
        if (target.ticksExisted != lastVelTick) {
            double rawVx = MathHelper.clamp_double(target.posX - target.lastTickPosX, -0.5, 0.5);
            double rawVy = target.onGround ? 0.0
                    : MathHelper.clamp_double(target.posY - target.lastTickPosY, -0.5, 0.5);
            double rawVz = MathHelper.clamp_double(target.posZ - target.lastTickPosZ, -0.5, 0.5);

            boolean flipX = (rawVx * smoothVx < 0.0) && Math.abs(rawVx) > 0.04;
            boolean flipZ = (rawVz * smoothVz < 0.0) && Math.abs(rawVz) > 0.04;
            if (flipX || flipZ) {
                // clear stale history immediately on genuine strafe reversal
                histCount = 0;
                histHead = 0;
                zeroRawTicks = 0;
                smoothVx = flipX ? rawVx : smoothVx;
                smoothVz = flipZ ? rawVz : smoothVz;
            }

            histX[histHead] = target.posX;
            histZ[histHead] = target.posZ;
            histHead = (histHead + 1) % VEL_WINDOW;
            if (histCount < VEL_WINDOW) {
                histCount++;
            }

            if (Math.hypot(rawVx, rawVz) < 0.008) {
                zeroRawTicks++;
            } else {
                zeroRawTicks = 0;
            }

            if (histCount >= 2) {
                int oldestIdx = (histHead - histCount + VEL_WINDOW) % VEL_WINDOW;
                int span = histCount - 1;
                double winVx = MathHelper.clamp_double((target.posX - histX[oldestIdx]) / span, -0.45, 0.45);
                double winVz = MathHelper.clamp_double((target.posZ - histZ[oldestIdx]) / span, -0.45, 0.45);
                // only decay to zero after 4+ consecutive stationary ticks (real stop vs packet
                // gap)
                if (zeroRawTicks >= 4) {
                    smoothVx *= 0.45;
                    smoothVz *= 0.45;
                } else {
                    smoothVx = smoothVx * 0.25 + winVx * 0.75;
                    smoothVz = smoothVz * 0.25 + winVz * 0.75;
                }
            } else {
                smoothVx = rawVx;
                smoothVz = rawVz;
            }

            smoothVy = smoothVy * 0.50 + rawVy * 0.50;
            lastVelTick = target.ticksExisted;
        }

        double latencyTicks = 0.0;
        if (pingLead.get()) {
            int pingMs = 0;
            if (mc.getNetHandler() != null && mc.getNetHandler().getPlayerInfo(mc.thePlayer.getUniqueID()) != null) {
                pingMs = MathHelper.clamp_int(
                        mc.getNetHandler().getPlayerInfo(mc.thePlayer.getUniqueID()).getResponseTime(), 0, 500);
            }
            if (pingMs > 0) {
                lastValidPingMs = pingMs;
            } else if (!mc.isSingleplayer()) {
                pingMs = lastValidPingMs > 0 ? lastValidPingMs : 150;
            }
            // add 1 tick server processing offset matching observed arrow spawn delay
            latencyTicks = (pingMs > 0 || !mc.isSingleplayer()) ? (pingMs / 50.0 + 1.0) : 0.0;
        }

        // exact minecraft 1.8.9 bow launch speed from current draw ticks
        ItemStack bow = mc.thePlayer.getItemInUse();
        int chargeTicks = bow.getMaxItemUseDuration() - mc.thePlayer.getItemInUseCount();
        float power = chargeTicks / 20.0f;
        power = (power * power + power * 2.0f) / 3.0f;
        power = MathHelper.clamp_float(power, 0.15f, 1.0f);
        double speed = power * 3.0;

        // while bow is still charging at long range, use near-full draw speed so aim does not whip -45 deg into the sky
        double directDist = Math.hypot(target.posX - mc.thePlayer.posX, target.posZ - mc.thePlayer.posZ);
        double solveSpeed = (chargeTicks < 18 && directDist > speed * 10.0) ? Math.max(speed, 2.65) : speed;

        float partialTicks = e.partialTicks();
        double eyeX = mc.thePlayer.lastTickPosX + (mc.thePlayer.posX - mc.thePlayer.lastTickPosX) * partialTicks;
        double eyeY = mc.thePlayer.lastTickPosY + (mc.thePlayer.posY - mc.thePlayer.lastTickPosY) * partialTicks
                + mc.thePlayer.getEyeHeight();
        double eyeZ = mc.thePlayer.lastTickPosZ + (mc.thePlayer.posZ - mc.thePlayer.lastTickPosZ) * partialTicks;

        double tx = target.lastTickPosX + (target.posX - target.lastTickPosX) * partialTicks;
        double ty = target.lastTickPosY + (target.posY - target.lastTickPosY) * partialTicks + target.height * 0.50;
        double tz = target.lastTickPosZ + (target.posZ - target.lastTickPosZ) * partialTicks;

        // iteratively couple lead time with simulated 0.99-drag / 0.05-gravity arrow flight time
        double flightTicks = Math.min(18.0, Math.hypot(tx - eyeX, tz - eyeZ) / Math.max(0.25, solveSpeed));
        float targetYaw = mc.thePlayer.rotationYaw;
        float targetPitch = mc.thePlayer.rotationPitch;

        for (int iter = 0; iter < 5; iter++) {
            double totalTicks = latencyTicks + Math.min(18.0, flightTicks);
            // gently damp long-horizon horizontal projection so settling or turning targets are not over-led
            double damp = totalTicks > 8.0 ? (1.0 - 0.18 * MathHelper.clamp_double((totalTicks - 8.0) / 14.0, 0.0, 1.0))
                    : 1.0;
            double horizLeadTicks = computeHorizLeadTicks(totalTicks * damp, target.onGround, target.hurtTime);
            double leadX = tx + smoothVx * horizLeadTicks;
            double leadZ = tz + smoothVz * horizLeadTicks;
            // simulate gravity on vertical motion (never project linear knockback upward into the sky)
            double leadY = predictVerticalY(ty, target.onGround, smoothVy, target.hurtTime, totalTicks);

            double dx = leadX - eyeX;
            double dy = leadY - eyeY;
            double dz = leadZ - eyeZ;
            double horiz = Math.hypot(dx, dz);

            targetYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
            double[] solved = solveArrowPitchAndFlightTicks(horiz, dy, solveSpeed);
            targetPitch = (float) solved[0];
            flightTicks = solved[1];
        }

        if (!wasDrawingBow) {
            wasDrawingBow = true;
            // roll hit chance once per arrow draw so an intentional miss stays a consistent natural near-miss
            shotWillHit = Math.random() * 100.0 <= hitChance.get();
            if (shotWillHit) {
                missYawOffset = 0.0f;
                missPitchOffset = 0.0f;
            } else {
                float side = Math.random() < 0.5 ? -1.0f : 1.0f;
                missYawOffset = side * (2.6f + (float) (Math.random() * 1.8));
                missPitchOffset = (float) ((Math.random() - 0.5) * 2.0);
            }
        }

        targetPitch = MathHelper.clamp_float(targetPitch, -90.0f, 90.0f);
        if (!shotWillHit) {
            targetYaw += missYawOffset;
            targetPitch = MathHelper.clamp_float(targetPitch + missPitchOffset, -90.0f, 90.0f);
        }

        float yawDiff = MathHelper.wrapAngleTo180_float(targetYaw - mc.thePlayer.rotationYaw);
        float pitchDiff = targetPitch - mc.thePlayer.rotationPitch;

        // relaxed triangular comfort zone (wider at torso/legs, narrower near head) prevents micro-jitter on one pixel
        float relax = (float) relaxZone.get();
        if (relax > 0.0f && pitchDiff >= -relax * 0.9f && pitchDiff <= relax * 0.8f) {
            float triT = MathHelper.clamp_float((pitchDiff + relax * 0.9f) / (1.7f * relax), 0.0f, 1.0f);
            float triHalfWidth = relax * (1.15f - 0.75f * triT);
            if (Math.abs(yawDiff) <= triHalfWidth) {
                gcdYawRemainder = 0.0f;
                gcdPitchRemainder = 0.0f;
                return;
            }
        }

        float angDist = (float) Math.hypot(yawDiff, pitchDiff);

        // gentle ease-out near the target so physical tracking feels smooth and human
        float ease = angDist < 3.5f ? Math.max(0.60f, angDist / 3.5f) : 1.0f;
        float maxStep = (float) aimSpeed.get() * ease * dtSec;

        float stepYaw = MathHelper.clamp_float(yawDiff, -maxStep, maxStep);
        float stepPitch = MathHelper.clamp_float(pitchDiff, -maxStep, maxStep);

        // carry sub-gcd remainder across high-fps frames so small per-frame steps never round to zero
        float sens = mc.gameSettings.mouseSensitivity * 0.6f + 0.2f;
        float gcd = sens * sens * sens * 8.0f * 0.15f;
        if (gcd > 0.0f) {
            float desiredYaw = stepYaw + gcdYawRemainder;
            float desiredPitch = stepPitch + gcdPitchRemainder;
            float qYaw = Math.round(desiredYaw / gcd) * gcd;
            float qPitch = Math.round(desiredPitch / gcd) * gcd;
            gcdYawRemainder = desiredYaw - qYaw;
            gcdPitchRemainder = desiredPitch - qPitch;
            stepYaw = qYaw;
            stepPitch = qPitch;
        }

        mc.thePlayer.rotationYaw += stepYaw;
        mc.thePlayer.rotationPitch = MathHelper.clamp_float(mc.thePlayer.rotationPitch + stepPitch, -90.0f, 90.0f);
    }

    // selects the closest enemy to the crosshair within fov and range with mild
    // target stickiness
    private EntityPlayer findTarget() {
        EntityPlayer best = null;
        double bestScore = Double.MAX_VALUE;
        double rangeLimit = maxRange.get();
        double fovLimit = fov.get();
        AntiBot antiBot = getModule(AntiBot.class);

        for (EntityPlayer p : mc.theWorld.playerEntities) {
            if (p == null || p == mc.thePlayer || !p.isEntityAlive()) {
                continue;
            }
            if (ignoreInvis.get() && p.isInvisible()) {
                continue;
            }
            if (Demise.INSTANCE.getFriendManager().isFriend(p)) {
                continue;
            }
            if (ignoreTeams.get() && PlayerUtils.isInTeam(p)) {
                continue;
            }
            if (ignoreBots.get() && antiBot != null && antiBot.isBot(p)) {
                continue;
            }
            if (requireLos.get() && !mc.thePlayer.canEntityBeSeen(p)) {
                continue;
            }

            double dist = mc.thePlayer.getDistanceToEntity(p);
            if (dist > rangeLimit || dist < 1.0) {
                continue;
            }

            double dx = p.posX - mc.thePlayer.posX;
            double dy = (p.posY + p.height * 0.62) - (mc.thePlayer.posY + mc.thePlayer.getEyeHeight());
            double dz = p.posZ - mc.thePlayer.posZ;
            double horiz = Math.hypot(dx, dz);
            float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
            float pitch = (float) -Math.toDegrees(Math.atan2(dy, Math.max(0.01, horiz)));
            float ang = (float) Math.hypot(
                    MathHelper.wrapAngleTo180_float(yaw - mc.thePlayer.rotationYaw),
                    pitch - mc.thePlayer.rotationPitch);
            if (ang > fovLimit) {
                continue;
            }

            double score = (lockedTarget != null && p == lockedTarget) ? ang * 0.7 : ang;
            if (score < bestScore) {
                bestScore = score;
                best = p;
            }
        }

        return best;
    }

    // decays horizontal projection during knockback (punch ii etc.) so targets
    // decays horizontal projection only during real knockback (hurtTime > 0) so sprint-jumping is never under-led
    private double computeHorizLeadTicks(double leadTicks, boolean onGround, int hurtTime) {
        if (hurtTime <= 0) {
            return leadTicks;
        }
        double decay = onGround ? 0.62 : 0.84;
        int whole = (int) Math.floor(leadTicks);
        double frac = leadTicks - whole;
        double sum = 0.0;
        double factor = 1.0;
        for (int i = 0; i < whole; i++) {
            sum += factor;
            factor *= decay;
        }
        return sum + factor * frac;
    }

    // simulates minecraft 1.8.9 vertical gravity (vy = (vy - 0.08) * 0.98) so 
    // nockback hits never aim into the sky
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

    // 
    // binary-searches pitch on the monotonic direct-fire arc [-45, 80] using exact 1.8.9 arrow physics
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
    // 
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
}
   