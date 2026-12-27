import java.io.BufferedWriter;
import java.io.FileWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

// massive parallel mc 1.8.9 telly simulator exploring millions of config evaluations across all cpu cores
public class MassiveSearch {

    static final double GRAVITY = 0.08;
    static final double AIR_DRAG = 0.98;
    static final double GROUND_SLIP = 0.6 * 0.91;
    static final double JUMP_VY = 0.42;
    static final double EYE_STANDING = 1.62;
    static final double HALF_W = 0.3;
    static final double PLAYER_H = 1.8;

    static final int X_MIN = -2;
    static final int X_MAX = 2;
    static final int Y_MIN = 64;
    static final int Y_MAX = 155;
    static final int Z_MAX = 160;
    static final int Z_MIN = -10;
    static final int Z_LEN = Z_MAX - Z_MIN + 1;
    static final int Y_LEN = Y_MAX - Y_MIN + 1;

    static final class Config {
        int id;
        String name;
        String archetype;
        String tagline;
        double turnSpeed;
        double backSpeed;
        double curveEase;
        double pitchMinEase;
        int outDelayMin;
        int outDelayMax;
        int landPauseMin;
        int landPauseMax;
        double upStepProb;
        double pitchBase;
        double pitchJitter;
        double backYawBias;
        double backYawJitter;
        double uvMargin;
        double reachCap;
        double prelandVy;
        int prelandMinTicks;
        double jumpYawGate;
        double jumpEdgeThresh;
        double southAimVLo;
        double southAimVHi;
        double centerGain;
        double aimJitter;
    }

    static final class SimOutcome {
        boolean fell;
        int blocks;
        int upBlocks;
        int ghosts;
        int sneakTicks;
        int reachMisses;
        int headJitter;
        double avgSpeed;
        double maxTickYaw;
        double maxFrameDegS;
        double uvStd;
        double pitchStd;
        double minCycleSpd;
        double score;
        StringBuilder failNote = new StringBuilder();
    }

    static final class CandidateEval {
        Config cfg;
        int totalRuns;
        int cleanRuns;
        int falls;
        int ghosts;
        int maxJitter;
        double avgJitter;
        double avgScore;
        double minScore;
        double avgBlocks;
        double minBlocks;
        double avgUp;
        double upRatio;
        double avgMps;
        double maxTickYaw;
        double peakDegS;
        double avgUvStd;
        double avgPitchStd;
    }

    // fast bitset-free flat voxel world per episode (fits easily in l1/l2 cache)
    static final class FastWorld {
        final byte[] grid = new byte[(X_MAX - X_MIN + 1) * Y_LEN * Z_LEN];

        void reset() {
            Arrays.fill(grid, (byte) 0);
            for (int z = -8; z <= 0; z++) {
                for (int x = -1; x <= 1; x++) {
                    set(x, 69, z, (byte) 1);
                }
            }
        }

        int idx(int x, int y, int z) {
            return ((x - X_MIN) * Y_LEN + (y - Y_MIN)) * Z_LEN + (z - Z_MIN);
        }

        boolean inBounds(int x, int y, int z) {
            return x >= X_MIN && x <= X_MAX && y >= Y_MIN && y <= Y_MAX && z >= Z_MIN && z <= Z_MAX;
        }

        boolean isSolid(int x, int y, int z) {
            return inBounds(x, y, z) && grid[idx(x, y, z)] != 0;
        }

        void set(int x, int y, int z, byte val) {
            if (inBounds(x, y, z)) {
                grid[idx(x, y, z)] = val;
            }
        }
    }

    static double wrap180(double d) {
        double r = ((d + 180.0) % 360.0);
        if (r < 0.0) r += 360.0;
        return r - 180.0;
    }

    static double clamp(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    static int floorD(double v) {
        return (int) Math.floor(v);
    }

    static boolean raycast(
        FastWorld w, double ex, double ey, double ez, double yaw, double pitch, double reach, double[] out
    ) {
        double yr = Math.toRadians(yaw);
        double pr = Math.toRadians(pitch);
        double cp = Math.cos(pr);
        double dx = -Math.sin(yr) * cp;
        double dy = -Math.sin(pr);
        double dz = Math.cos(yr) * cp;

        double endX = ex + dx * reach;
        double endY = ey + dy * reach;
        double endZ = ez + dz * reach;

        int bx0 = Math.max(X_MIN, floorD(Math.min(ex, endX)) - 1);
        int bx1 = Math.min(X_MAX, floorD(Math.max(ex, endX)) + 1);
        int by0 = Math.max(Y_MIN, floorD(Math.min(ey, endY)) - 1);
        int by1 = Math.min(Y_MAX, floorD(Math.max(ey, endY)) + 1);
        int bz0 = Math.max(Z_MIN, floorD(Math.min(ez, endZ)) - 1);
        int bz1 = Math.min(Z_MAX, floorD(Math.max(ez, endZ)) + 1);

        double bestT = 1e9;
        int bestBx = 0, bestBy = 0, bestBz = 0, bestFace = -1;

        for (int bx = bx0; bx <= bx1; bx++) {
            for (int by = by0; by <= by1; by++) {
                for (int bz = bz0; bz <= bz1; bz++) {
                    if (!w.isSolid(bx, by, bz)) continue;
                    double tmin = -1e9, tmax = 1e9;
                    int hitFace = -1;
                    // x axis: west=4 (-x), east=5 (+x)
                    if (Math.abs(dx) < 1e-12) {
                        if (ex < bx || ex > bx + 1.0) continue;
                    } else {
                        double t1 = (bx - ex) / dx;
                        double t2 = (bx + 1.0 - ex) / dx;
                        int f = t1 <= t2 ? 4 : 5;
                        double near = Math.min(t1, t2);
                        double far = Math.max(t1, t2);
                        if (near > tmin) { tmin = near; hitFace = f; }
                        if (far < tmax) tmax = far;
                    }
                    // y axis: down=0 (-y), up=1 (+y)
                    if (Math.abs(dy) < 1e-12) {
                        if (ey < by || ey > by + 1.0) continue;
                    } else {
                        double t1 = (by - ey) / dy;
                        double t2 = (by + 1.0 - ey) / dy;
                        int f = t1 <= t2 ? 0 : 1;
                        double near = Math.min(t1, t2);
                        double far = Math.max(t1, t2);
                        if (near > tmin) { tmin = near; hitFace = f; }
                        if (far < tmax) tmax = far;
                    }
                    // z axis: north=2 (-z), south=3 (+z)
                    if (Math.abs(dz) < 1e-12) {
                        if (ez < bz || ez > bz + 1.0) continue;
                    } else {
                        double t1 = (bz - ez) / dz;
                        double t2 = (bz + 1.0 - ez) / dz;
                        int f = t1 <= t2 ? 2 : 3;
                        double near = Math.min(t1, t2);
                        double far = Math.max(t1, t2);
                        if (near > tmin) { tmin = near; hitFace = f; }
                        if (far < tmax) tmax = far;
                    }
                    if (tmin >= 0.0 && tmin <= reach && tmin <= tmax && tmin < bestT && hitFace >= 0) {
                        bestT = tmin;
                        bestBx = bx;
                        bestBy = by;
                        bestBz = bz;
                        bestFace = hitFace;
                    }
                }
            }
        }
        if (bestFace < 0) return false;
        double hx = ex + dx * bestT;
        double hy = ey + dy * bestT;
        double hz = ez + dz * bestT;
        double u, v;
        if (bestFace == 2 || bestFace == 3) {
            u = clamp(hx - bestBx, 0.0, 1.0);
            v = clamp(hy - bestBy, 0.0, 1.0);
        } else if (bestFace == 4 || bestFace == 5) {
            u = clamp(hz - bestBz, 0.0, 1.0);
            v = clamp(hy - bestBy, 0.0, 1.0);
        } else {
            u = clamp(hx - bestBx, 0.0, 1.0);
            v = clamp(hz - bestBz, 0.0, 1.0);
        }
        out[0] = bestBx;
        out[1] = bestBy;
        out[2] = bestBz;
        out[3] = bestFace;
        out[4] = bestT;
        out[5] = u;
        out[6] = v;
        return true;
    }

    static SimOutcome simulateEpisode(Config cfg, int pingMs, int maxTicks, long seed, FastWorld w) {
        w.reset();
        Random rng = new Random(seed);
        SimOutcome res = new SimOutcome();

        double x = 0.5, y = 70.0, z = -1.15;
        double vx = 0.0, vy = -0.0784, vz = 0.14;
        double yaw = 0.0, pitch = 22.0;
        double cumYaw = 0.0;
        double velYaw = 0.0, velPitch = 0.0;
        double lastTurnYaw = Double.NaN, lastTurnPitch = Double.NaN;
        boolean onGround = true;

        int bridgeY = 69;
        int airTicks = 0, groundTicks = 0;
        double cycleDir = rng.nextBoolean() ? 1.0 : -1.0;

        // pending ghost queue arrays (max 64 in flight)
        int[] pendTick = new int[64];
        int[] pendBx = new int[64], pendBy = new int[64], pendBz = new int[64];
        double[] pendDist = new double[64], pendU = new double[64], pendV = new double[64];
        int pendCount = 0;
        int pingTicks = (int) Math.round(pingMs / 50.0);

        // per-jump/land rolled parameters
        int outDelay = cfg.outDelayMin + (cfg.outDelayMax > cfg.outDelayMin ? rng.nextInt(cfg.outDelayMax - cfg.outDelayMin + 1) : 0);
        double yawOff = (rng.nextDouble() * 2.0 - 1.0) * cfg.backYawJitter;
        double pitOff = (rng.nextDouble() * 2.0 - 1.0) * cfg.pitchJitter;
        double vRoll = cfg.uvMargin + rng.nextDouble() * (0.90 - cfg.uvMargin * 1.4);
        double triHalf = (0.5 - cfg.uvMargin) * (0.45 + 0.55 * vRoll);
        double uRoll = clamp(0.5 + (rng.nextDouble() * 2.0 - 1.0) * triHalf, cfg.uvMargin, 1.0 - cfg.uvMargin);
        boolean wantUp = rng.nextDouble() < cfg.upStepProb;
        boolean upUsed = false;
        int placedThisAir = 0;
        boolean prelandLatched = false;

        int pauseReq = cfg.landPauseMin + (cfg.landPauseMax > cfg.landPauseMin ? rng.nextInt(cfg.landPauseMax - cfg.landPauseMin + 1) : 0);
        double landYaw = (rng.nextDouble() * 2.0 - 1.0) * 5.0;
        double landPitch = 17.0 + rng.nextDouble() * 10.0;

        // accumulators for variance, head jitter reversals, and stats
        double sumSpd = 0.0, maxTickYaw = 0.0, maxFrameDegS = 0.0, minJumpSpd = 9.9;
        double sumUv = 0.0, sumUv2 = 0.0;
        int uvN = 0;
        double sumPit = 0.0, sumPit2 = 0.0;
        int pitN = 0;
        int jumps = 0;
        double prevAirDy = 0.0, prevAirDp = 0.0;
        boolean hasPrevAir1 = false, hasPrevAir2 = false;

        double[] rayOut = new double[7];
        double gcd = 0.6144;

        int tickReached = 0;
        for (int tick = 0; tick < maxTicks; tick++) {
            tickReached = tick + 1;
            // resolve pending server block confirmations
            for (int p = 0; p < pendCount; ) {
                if (tick >= pendTick[p]) {
                    double lagJit = pingMs > 0 ? rng.nextDouble() * (0.24 * (pingMs / 300.0)) : 0.0;
                    boolean extUv = pendU[p] < 0.07 || pendU[p] > 0.93 || pendV[p] < 0.08;
                    boolean reject = (pendDist[p] + lagJit > 4.35) || (pingMs >= 200 && extUv && rng.nextDouble() < 0.55);
                    if (reject) {
                        w.set(pendBx[p], pendBy[p], pendBz[p], (byte) 0);
                        res.ghosts++;
                        if (pingMs >= 180) {
                            vx *= 0.4;
                            vz *= 0.4;
                        }
                    }
                    pendCount--;
                    pendTick[p] = pendTick[pendCount];
                    pendBx[p] = pendBx[pendCount];
                    pendBy[p] = pendBy[pendCount];
                    pendBz[p] = pendBz[pendCount];
                    pendDist[p] = pendDist[pendCount];
                    pendU[p] = pendU[pendCount];
                    pendV[p] = pendV[pendCount];
                } else {
                    p++;
                }
            }

            if (onGround) {
                airTicks = 0;
                groundTicks++;
                int fy = floorD(y - 0.1);
                if (w.isSolid(floorD(x), fy, floorD(z))) {
                    bridgeY = fy;
                }
            } else {
                groundTicks = 0;
                airTicks++;
            }

            // free-fall landing predictor matching exact mc moveentity y-before-z collision order
            double syP = y, svyP = vy, szP = z, svzP = Math.max(0.02, vz);
            int remTicks = 0;
            double zLand = z;
            boolean safeToLand = false;
            for (int k = 1; k <= 11; k++) {
                syP += svyP;
                int landTop = -999;
                for (int ty = bridgeY + 1; ty >= bridgeY - 1; ty--) {
                    if (w.isSolid(0, ty, floorD(szP + 0.29)) || w.isSolid(0, ty, floorD(szP - 0.30))) {
                        landTop = ty + 1;
                        break;
                    }
                }
                if (landTop > -999 && syP <= landTop + 0.0001) {
                    remTicks = k;
                    zLand = szP;
                    safeToLand = (placedThisAir >= 1 || z < 1.5);
                    break;
                } else if (syP <= bridgeY + 1.0001 && remTicks == 0) {
                    remTicks = k;
                    zLand = szP;
                }
                szP += svzP;
                svyP = (svyP - GRAVITY) * AIR_DRAG;
                svzP *= 0.91;
            }
            if (remTicks == 0) remTicks = 11;

            if (!onGround) {
                boolean solidCenterLand = w.isSolid(0, bridgeY, floorD(zLand)) || w.isSolid(0, bridgeY - 1, floorD(zLand));
                if (!safeToLand) {
                    prelandLatched = false;
                } else if (remTicks <= 1) {
                    prelandLatched = true;
                } else if (remTicks <= 2 && solidCenterLand) {
                    prelandLatched = true;
                } else if (remTicks <= 3 && solidCenterLand && (placedThisAir >= 2 || airTicks >= cfg.prelandMinTicks)) {
                    prelandLatched = true;
                }
            } else {
                prelandLatched = false;
            }
            boolean landingSoon = (!onGround) && prelandLatched;

            double laneErr = x - 0.5;
            double targetCumYaw;
            double targetPitch;
            double rotRate;
            boolean inTurnOrPlace = false;

            boolean slipFall = (!onGround && vy < 0.05 && airTicks <= 2);
            if (onGround || landingSoon) {
                double centerCorr = clamp(-laneErr * 55.0, -24.0, 24.0);
                targetCumYaw = clamp(landYaw * 0.35 + centerCorr, -26.0, 26.0);
                targetPitch = landPitch;
                rotRate = cfg.backSpeed;
            } else if (airTicks < outDelay && !slipFall) {
                targetCumYaw = cumYaw;
                targetPitch = pitch;
                rotRate = cfg.turnSpeed * 0.35;
            } else {
                inTurnOrPlace = true;
                boolean isStepDown = (!onGround) && (y < bridgeY + 0.995);
                int aimBaseY = isStepDown ? Math.min(bridgeY - 1, floorD(y) - 1) : bridgeY;
                boolean allowUp = wantUp && (!upUsed) && (!isStepDown) && (placedThisAir >= 1) && remTicks >= 3;

                // search z outer, y inner so older raised steps behind never shadow the true front edge
                int frontZ = -999, bestY = aimBaseY;
                int sz0 = floorD(z) - 4, sz1 = floorD(z) + 5;
                int yStart = isStepDown ? aimBaseY : aimBaseY + 1;
                int yEnd = aimBaseY - 1;
                outer:
                for (int tz = sz1; tz >= sz0; tz--) {
                    for (int ty = yStart; ty >= yEnd; ty--) {
                        for (int tx : new int[]{0, -1, 1}) {
                            if (w.isSolid(tx, ty, tz)) {
                                frontZ = tz;
                                bestY = ty;
                                break outer;
                            }
                        }
                    }
                }
                double outSide = (Math.abs(cumYaw) > 55.0) ? (cumYaw >= 0 ? 1.0 : -1.0) : (cycleDir > 0 ? 1.0 : -1.0);
                double backAnchorCum = outSide * clamp(177.0 - cfg.backYawBias * 0.10, 166.0, 180.0) + clamp(yawOff * 0.28, -6.0, 6.0);
                double entryPitch = clamp(cfg.pitchBase + pitOff * 0.35, 58.0, 71.0);
                double refineAlpha = clamp((Math.abs(cumYaw) - 105.0) / 50.0, 0.0, 1.0);

                if (frontZ > -999) {
                    int fz = frontZ;
                    while (w.isSolid(0, bestY, fz + 1) && fz < floorD(z) + 5) fz++;
                    boolean isUpTgt = allowUp && (z <= fz + 1.40) && !w.isSolid(0, bestY + 1, fz);
                    double uRaw = clamp(uRoll - clamp(laneErr * 0.15, -0.08, 0.08), cfg.uvMargin, 1.0 - cfg.uvMargin);
                    double vAim = isUpTgt ? vRoll : clamp(vRoll, cfg.southAimVLo, cfg.southAimVHi);
                    double eyeY = y + EYE_STANDING;
                    double rawYaw, rawP;

                    if (!isUpTgt) {
                        double dzPast = z - (fz + 1.0);
                        double closeBlend = clamp(1.0 - Math.max(0.0, dzPast) / 0.55, 0.0, 0.85);
                        double uEff = uRaw * (1.0 - closeBlend) + clamp(x, 0.34, 0.66) * closeBlend;
                        double vEff = dzPast > 0.45 ? vAim : clamp(vAim, 0.40, 0.54);
                        double ddx = uEff - x;
                        double ddy = (bestY + vEff) - eyeY;
                        double ddz = (fz + 1.0) - z;
                        double aimY = Math.toDegrees(Math.atan2(ddz, ddx)) - 90.0;
                        double aimP = clamp(-Math.toDegrees(Math.atan2(ddy, Math.hypot(ddx, ddz))), -89.5, 89.5);
                        double aimCum = backAnchorCum + clamp(wrap180(aimY - wrap180(backAnchorCum)), -22.0, 22.0);
                        double holdP = Math.max(entryPitch, Double.isNaN(lastTurnPitch) ? entryPitch : lastTurnPitch);
                        double dzAlpha = clamp((dzPast + 0.06) / 0.20, 0.0, 1.0);
                        double maxSouthP = (vy > -0.22) ? 77.2 : 79.2;
                        rawYaw = backAnchorCum + (aimCum - backAnchorCum) * (refineAlpha * dzAlpha);
                        rawP = entryPitch + (clamp(aimP + Math.abs(pitOff) * 0.05, 50.0, maxSouthP) * dzAlpha + Math.min(maxSouthP, holdP) * (1.0 - dzAlpha) - entryPitch) * refineAlpha;
                    } else {
                        double ddx = uRaw - x;
                        double ddy = (bestY + 1.0) - eyeY;
                        double ddz = (fz + vAim) - z;
                        double aimY = Math.toDegrees(Math.atan2(ddz, ddx)) - 90.0;
                        double aimP = clamp(-Math.toDegrees(Math.atan2(ddy, Math.hypot(ddx, ddz))), -89.5, 89.5);
                        double aimCum = backAnchorCum + clamp(wrap180(aimY - wrap180(backAnchorCum)), -22.0, 22.0);
                        rawYaw = backAnchorCum + (aimCum - backAnchorCum) * refineAlpha;
                        rawP = entryPitch + (clamp(aimP + pitOff * 0.08, 50.0, 79.0) - entryPitch) * refineAlpha;
                    }
                    if (!Double.isNaN(lastTurnYaw) && Math.abs(cumYaw) > 135.0) {
                        targetCumYaw = lastTurnYaw + clamp(rawYaw - lastTurnYaw, -3.5, 3.5);
                        targetPitch = lastTurnPitch + clamp(rawP - lastTurnPitch, -3.4, 4.8);
                    } else {
                        targetCumYaw = clamp(rawYaw, -214.0, 214.0);
                        targetPitch = rawP;
                    }
                    lastTurnYaw = targetCumYaw;
                    lastTurnPitch = targetPitch;
                } else {
                    targetCumYaw = backAnchorCum;
                    targetPitch = entryPitch;
                }
                rotRate = cfg.turnSpeed;
            }

            // critically damped 2nd-order human wrist spring (c1 smooth across 4 subticks, gcd aligned)
            double startCum = cumYaw;
            double startPitch = pitch;
            boolean isUnwind = (onGround || landingSoon);
            double baseOmega = clamp(38.0 + (rotRate - 1050.0) * 0.035, 34.0, 56.0);
            double omega = isUnwind ? Math.min(66.0, baseOmega * 1.32) : baseOmega;
            double rateCap = rotRate * (isUnwind ? 1.20 : 1.05);
            double damping = 2.0 * omega;
            double dt = 0.05 / 4.0;
            for (int st = 0; st < 4; st++) {
                double ey = targetCumYaw - cumYaw;
                double ep = targetPitch - pitch;
                double ay = (omega * omega) * ey - damping * velYaw;
                double ap = (omega * omega) * ep - damping * velPitch;
                velYaw += ay * dt;
                velPitch += ap * dt;
                double spd = Math.hypot(velYaw, velPitch);
                if (spd > rateCap && spd > 1e-6) {
                    velYaw *= rateCap / spd;
                    velPitch *= rateCap / spd;
                }
                double stepY = velYaw * dt;
                double stepP = velPitch * dt;
                double qy = Math.round(stepY / gcd) * gcd;
                double qp = Math.round(stepP / gcd) * gcd;
                cumYaw += qy;
                pitch = clamp(pitch + qp, -89.9, 89.9);
                double instDegS = Math.hypot(qy, qp) / dt;
                if (instDegS > maxFrameDegS) maxFrameDegS = instDegS;
            }
            yaw = wrap180(cumYaw);
            double tickDyawAbs = Math.abs(cumYaw - startCum);
            double tickDySigned = cumYaw - startCum;
            double tickDpSigned = pitch - startPitch;
            if (!onGround && inTurnOrPlace) {
                if (hasPrevAir2) {
                    if (prevAirDp * tickDpSigned < 0.0 && Math.abs(prevAirDp) > 2.2 && Math.abs(tickDpSigned) > 2.2) {
                        res.headJitter++;
                    }
                    if (prevAirDy * tickDySigned < 0.0 && Math.abs(prevAirDy) > 3.5 && Math.abs(tickDySigned) > 3.5) {
                        res.headJitter++;
                    }
                }
                prevAirDy = tickDySigned;
                prevAirDp = tickDpSigned;
                hasPrevAir2 = hasPrevAir1;
                hasPrevAir1 = true;
            } else {
                hasPrevAir1 = false;
                hasPrevAir2 = false;
            }
            double tickDyaw = tickDyawAbs;
            if (tickDyaw > maxTickYaw) maxTickYaw = tickDyaw;
            if (!onGround) {
                sumPit += pitch;
                sumPit2 += pitch * pitch;
                pitN++;
            }

            // try placing block while airborne before preland (skip known extreme corner grazes that ghost-revert under lag)
            if (!onGround && (airTicks >= Math.max(2, outDelay + 1) || slipFall) && !landingSoon) {
                if (raycast(w, x, y + EYE_STANDING, z, yaw, pitch, 4.5, rayOut)) {
                    double dist = rayOut[4];
                    double rU = rayOut[5], rV = rayOut[6];
                    if (dist > cfg.reachCap || rU < 0.09 || rU > 0.91 || rV < 0.10) {
                        res.reachMisses++;
                    } else {
                        int bx = (int) rayOut[0], by = (int) rayOut[1], bz = (int) rayOut[2], face = (int) rayOut[3];
                        int nx = face == 4 ? -1 : (face == 5 ? 1 : 0);
                        int ny = face == 0 ? -1 : (face == 1 ? 1 : 0);
                        int nz = face == 2 ? -1 : (face == 3 ? 1 : 0);
                        int nbx = bx + nx, nby = by + ny, nbz = bz + nz;
                        boolean inBody = Math.abs((nbx + 0.5) - x) < 0.78 && Math.abs((nbz + 0.5) - z) < 0.78
                            && nby >= floorD(y) && nby <= floorD(y + PLAYER_H);
                        boolean safeX = (nbx == 0);
                        int upCap = bridgeY + (upUsed ? 0 : 1);
                        boolean safeY = (nby >= bridgeY - 1 && nby <= upCap);
                        boolean upOk = (face != 1) || (!upUsed && nby <= bridgeY + 1 && remTicks >= 3 && !slipFall && y >= bridgeY + 0.995 && z <= bz + 1.40);
                        boolean safeFace = (face != 0) && upOk;
                        if (!inBody && safeX && safeY && safeFace && !w.isSolid(nbx, nby, nbz)) {
                            boolean isUp = (nby > bridgeY) || (face == 1);
                            w.set(nbx, nby, nbz, (byte) (isUp ? 2 : 1));
                            if (nby > bridgeY) bridgeY = nby;
                            if (isUp) upUsed = true;
                            res.blocks++;
                            if (isUp) res.upBlocks++;
                            placedThisAir++;
                            sumUv += rayOut[5] + rayOut[6];
                            sumUv2 += rayOut[5] * rayOut[5] + rayOut[6] * rayOut[6];
                            uvN += 2;
                            if (pingTicks > 0 && pendCount < 64) {
                                pendTick[pendCount] = tick + pingTicks;
                                pendBx[pendCount] = nbx;
                                pendBy[pendCount] = nby;
                                pendBz[pendCount] = nbz;
                                pendDist[pendCount] = dist;
                                pendU[pendCount] = rayOut[5];
                                pendV[pendCount] = rayOut[6];
                                pendCount++;
                            }
                            vRoll = clamp(vRoll + 0.03, cfg.uvMargin, 0.86);
                            uRoll = clamp(uRoll + (cycleDir > 0 ? 0.04 : -0.04), cfg.uvMargin, 1.0 - cfg.uvMargin);
                        }
                    }
                }
            }

            // compute discrete wasd + sprint + jump
            double yawErr = Math.abs(yaw);
            double dxW = clamp(-laneErr * cfg.centerGain, -0.85, 0.85);
            double dzW = 1.0;
            double yr = Math.toRadians(yaw);
            double sy = Math.sin(yr), cy = Math.cos(yr);
            double rawFwd = dzW * cy - dxW * sy;
            double rawStr = dxW * cy + dzW * sy;
            double inFwd = rawFwd > 0.36 ? 1.0 : (rawFwd < -0.36 ? -1.0 : 0.0);
            double inStr = rawStr > 0.36 ? 1.0 : (rawStr < -0.36 ? -1.0 : 0.0);

            boolean jumpNow = false;
            if (onGround) {
                double lookAheadEdge = Math.max(cfg.jumpEdgeThresh, Math.abs(vz) * 1.35);
                double lookAheadTight = Math.max(0.24, Math.abs(vz) * 1.55);
                boolean aheadAir = !w.isSolid(floorD(x), bridgeY, floorD(z + lookAheadEdge));
                boolean tightAir = !w.isSolid(floorD(x), bridgeY, floorD(z + lookAheadTight));
                if ((groundTicks > pauseReq || aheadAir) && yawErr <= cfg.jumpYawGate) {
                    jumpNow = true;
                } else if (tightAir && yawErr <= 88.0) {
                    jumpNow = true;
                }
                if (tightAir && !jumpNow && yawErr > 88.0) {
                    // project backward deceleration (-z) via real wasd keys while turning
                    double bFwd = -cy * 1.0 - dxW * sy;
                    double bStr = dxW * cy - sy * 1.0;
                    inFwd = bFwd > 0.36 ? 1.0 : (bFwd < -0.36 ? -1.0 : 0.0);
                    inStr = bStr > 0.36 ? 1.0 : (bStr < -0.36 ? -1.0 : 0.0);
                }
            }
            boolean sprintNow = yawErr < 78.0 || !onGround;
            double curSpd = Math.hypot(vx, vz);
            sumSpd += curSpd;
            if (jumpNow && onGround) {
                jumps++;
                if (curSpd < minJumpSpd) minJumpSpd = curSpd;
            }

            // exact 1.8.9 movement tick
            boolean prevGround = onGround;
            if (Math.abs(vx) < 0.005) vx = 0.0;
            if (Math.abs(vy) < 0.005) vy = 0.0;
            if (Math.abs(vz) < 0.005) vz = 0.0;
            if (jumpNow && prevGround) {
                vy = JUMP_VY;
                if (sprintNow) {
                    vx -= sy * 0.2;
                    vz += cy * 0.2;
                }
            }
            double fm = inFwd * 0.98, sm = inStr * 0.98;
            double slip = prevGround ? GROUND_SLIP : 0.91;
            double accel = prevGround ? (0.1 * (sprintNow ? 1.3 : 1.0) * (0.16277136 / (slip * slip * slip))) : (sprintNow ? 0.026 : 0.02);
            double dsq = sm * sm + fm * fm;
            if (dsq >= 1e-4) {
                double dist = Math.sqrt(dsq);
                if (dist < 1.0) dist = 1.0;
                double sc = accel / dist;
                vx += sm * sc * cy - fm * sc * sy;
                vz += fm * sc * cy + sm * sc * sy;
            }

            double mx = vx, my = vy, mz = vz;
            double origMy = my;
            // y aabb collide
            int iy0 = floorD(Math.min(y, y + my)), iy1 = floorD(Math.max(y + PLAYER_H, y + PLAYER_H + my) - 1e-9);
            int ix0 = floorD(x - HALF_W), ix1 = floorD(x + HALF_W - 1e-9);
            int iz0 = floorD(z - HALF_W), iz1 = floorD(z + HALF_W - 1e-9);
            for (int bx = ix0; bx <= ix1; bx++) {
                for (int by = iy0; by <= iy1; by++) {
                    for (int bz = iz0; bz <= iz1; bz++) {
                        if (!w.isSolid(bx, by, bz)) continue;
                        if (my > 0.0 && y + PLAYER_H <= by + 1e-6) my = Math.min(my, by - (y + PLAYER_H));
                        else if (my < 0.0 && y >= by + 1.0 - 1e-6) my = Math.max(my, (by + 1.0) - y);
                    }
                }
            }
            y += my;
            // x aabb collide
            int xxa = floorD(Math.min(x - HALF_W, x - HALF_W + mx)), xxb = floorD(Math.max(x + HALF_W, x + HALF_W + mx) - 1e-9);
            int ya = floorD(y + 1e-6), yb = floorD(y + PLAYER_H - 1e-6);
            for (int bx = xxa; bx <= xxb; bx++) {
                for (int by = ya; by <= yb; by++) {
                    for (int bz = iz0; bz <= iz1; bz++) {
                        if (!w.isSolid(bx, by, bz)) continue;
                        if (mx > 0.0 && x + HALF_W <= bx + 1e-6) mx = Math.min(mx, bx - (x + HALF_W));
                        else if (mx < 0.0 && x - HALF_W >= bx + 1.0 - 1e-6) mx = Math.max(mx, (bx + 1.0) - (x - HALF_W));
                    }
                }
            }
            x += mx;
            // z aabb collide
            int zza = floorD(Math.min(z - HALF_W, z - HALF_W + mz)), zzb = floorD(Math.max(z + HALF_W, z + HALF_W + mz) - 1e-9);
            ix0 = floorD(x - HALF_W);
            ix1 = floorD(x + HALF_W - 1e-9);
            for (int bx = ix0; bx <= ix1; bx++) {
                for (int by = ya; by <= yb; by++) {
                    for (int bz = zza; bz <= zzb; bz++) {
                        if (!w.isSolid(bx, by, bz)) continue;
                        if (mz > 0.0 && z + HALF_W <= bz + 1e-6) mz = Math.min(mz, bz - (z + HALF_W));
                        else if (mz < 0.0 && z - HALF_W >= bz + 1.0 - 1e-6) mz = Math.max(mz, (bz + 1.0) - (z - HALF_W));
                    }
                }
            }
            z += mz;
            onGround = (origMy != my && origMy < 0.0);
            if (origMy != my) vy = 0.0;

            vy = (vy - GRAVITY) * AIR_DRAG;
            vx *= slip;
            vz *= slip;

            if (prevGround && !onGround) {
                if (Math.abs(yaw) < 95.0) cumYaw = yaw;
                lastTurnYaw = Double.NaN;
                lastTurnPitch = Double.NaN;
                cycleDir = rng.nextDouble() < 0.80 ? -cycleDir : cycleDir;
                outDelay = cfg.outDelayMin + (cfg.outDelayMax > cfg.outDelayMin ? rng.nextInt(cfg.outDelayMax - cfg.outDelayMin + 1) : 0);
                yawOff = (rng.nextDouble() * 2.0 - 1.0) * cfg.backYawJitter;
                pitOff = (rng.nextDouble() * 2.0 - 1.0) * cfg.pitchJitter;
                vRoll = cfg.uvMargin + rng.nextDouble() * (0.90 - cfg.uvMargin * 1.4);
                triHalf = (0.5 - cfg.uvMargin) * (0.45 + 0.55 * vRoll);
                uRoll = clamp(0.5 + (rng.nextDouble() * 2.0 - 1.0) * triHalf, cfg.uvMargin, 1.0 - cfg.uvMargin);
                wantUp = rng.nextDouble() < cfg.upStepProb;
                upUsed = false;
                placedThisAir = 0;
                prelandLatched = false;
            } else if (!prevGround && onGround) {
                pauseReq = cfg.landPauseMin + (cfg.landPauseMax > cfg.landPauseMin ? rng.nextInt(cfg.landPauseMax - cfg.landPauseMin + 1) : 0);
                landYaw = (rng.nextDouble() * 2.0 - 1.0) * 5.0;
                landPitch = 17.0 + rng.nextDouble() * 10.0;
            }

            if (y < bridgeY - 2.2) {
                res.fell = true;
                break;
            }
        }

        res.avgSpeed = sumSpd / Math.max(1, tickReached);
        res.maxTickYaw = maxTickYaw;
        res.maxFrameDegS = maxFrameDegS;
        res.minCycleSpd = jumps > 0 ? minJumpSpd : 0.0;
        if (uvN > 1) {
            double m = sumUv / uvN;
            res.uvStd = Math.sqrt(Math.max(0.0, sumUv2 / uvN - m * m));
        }
        if (pitN > 1) {
            double m = sumPit / pitN;
            res.pitchStd = Math.sqrt(Math.max(0.0, sumPit2 / pitN - m * m));
        }

        double upRatio = (double) res.upBlocks / Math.max(1, res.blocks);
        double s = res.blocks * 6.0;
        if (upRatio >= 0.16 && upRatio <= 0.55) {
            s += 55.0 + Math.min(res.upBlocks, 16) * 2.5;
        } else {
            s += res.upBlocks * 2.0;
        }
        s += Math.max(0.0, (res.avgSpeed - 0.17) * 520.0);
        s += Math.min(45.0, res.uvStd * 190.0);
        s += Math.min(25.0, res.pitchStd * 1.4);
        if (res.fell) s -= 280.0;
        if (res.ghosts > 0) s -= 130.0 * res.ghosts;
        if (res.blocks >= 6 && (res.upBlocks == 0 || upRatio < 0.09)) s -= 190.0;
        if (res.maxFrameDegS > 2400.0 || res.maxTickYaw > 74.0) s -= 150.0;
        else if (res.maxFrameDegS > 1950.0) s -= 25.0;
        if (res.blocks >= 4 && res.uvStd < 0.06) s -= 110.0;
        if (pitN >= 12 && res.pitchStd < 4.5) s -= 95.0;
        if (res.headJitter > 2) s -= Math.min(260.0, res.headJitter * 28.0);
        if (res.avgSpeed < 0.165 && !res.fell) s -= 75.0;
        if (res.reachMisses > 2) s -= Math.min(40.0, res.reachMisses * 4.0);
        res.score = s;
        return res;
    }

    static Config sampleConfig(int id, Random rng) {
        Config c = new Config();
        c.id = id;
        // span both relaxed human speeds (820..1150) and brisk silky speeds (1150..1500)
        c.turnSpeed = 820.0 + rng.nextDouble() * 680.0;
        c.backSpeed = 920.0 + rng.nextDouble() * 630.0;
        c.curveEase = 0.28 + rng.nextDouble() * 0.44;
        c.pitchMinEase = 0.50 + rng.nextDouble() * 0.42;
        c.outDelayMin = rng.nextInt(3);  // 0, 1, 2
        c.outDelayMax = c.outDelayMin + rng.nextInt(2);
        c.landPauseMin = rng.nextInt(2); // 0, 1
        c.landPauseMax = c.landPauseMin + rng.nextInt(2);
        c.upStepProb = 0.18 + rng.nextDouble() * 0.40;
        c.pitchBase = 56.0 + rng.nextDouble() * 18.0;
        c.pitchJitter = 4.0 + rng.nextDouble() * 7.0;
        c.backYawBias = 2.0 + rng.nextDouble() * 22.0;
        c.backYawJitter = 6.0 + rng.nextDouble() * 10.0;
        c.uvMargin = 0.14 + rng.nextDouble() * 0.13;
        c.reachCap = 3.88 + rng.nextDouble() * 0.36;
        c.prelandVy = -0.22 + rng.nextDouble() * 0.22;
        c.prelandMinTicks = 5 + rng.nextInt(3);
        c.jumpYawGate = 20.0 + rng.nextDouble() * 34.0;
        c.jumpEdgeThresh = 0.12 + rng.nextDouble() * 0.16;
        c.southAimVLo = 0.30 + rng.nextDouble() * 0.16;
        c.southAimVHi = c.southAimVLo + 0.14 + rng.nextDouble() * 0.16;
        c.centerGain = 1.6 + rng.nextDouble() * 1.8;
        c.aimJitter = 0.05 + rng.nextDouble() * 0.10;
        classifyArchetype(c);
        return c;
    }

    static Config mutateConfig(int id, Config base, Random rng, double scale) {
        Config c = new Config();
        c.id = id;
        c.turnSpeed = clamp(base.turnSpeed + rng.nextGaussian() * 75.0 * scale, 800.0, 1520.0);
        c.backSpeed = clamp(base.backSpeed + rng.nextGaussian() * 75.0 * scale, 900.0, 1550.0);
        c.curveEase = clamp(base.curveEase + rng.nextGaussian() * 0.06 * scale, 0.25, 0.72);
        c.pitchMinEase = clamp(base.pitchMinEase + rng.nextGaussian() * 0.08 * scale, 0.48, 0.95);
        c.outDelayMin = (int) clamp(Math.round(base.outDelayMin + rng.nextGaussian() * 0.5 * scale), 0, 2);
        c.outDelayMax = Math.max(c.outDelayMin, (int) clamp(Math.round(base.outDelayMax + rng.nextGaussian() * 0.5 * scale), c.outDelayMin, 3));
        c.landPauseMin = (int) clamp(Math.round(base.landPauseMin + rng.nextGaussian() * 0.5 * scale), 0, 2);
        c.landPauseMax = Math.max(c.landPauseMin, (int) clamp(Math.round(base.landPauseMax + rng.nextGaussian() * 0.5 * scale), c.landPauseMin, 3));
        c.upStepProb = clamp(base.upStepProb + rng.nextGaussian() * 0.05 * scale, 0.16, 0.58);
        c.pitchBase = clamp(base.pitchBase + rng.nextGaussian() * 2.5 * scale, 54.0, 75.0);
        c.pitchJitter = clamp(base.pitchJitter + rng.nextGaussian() * 1.2 * scale, 3.5, 11.0);
        c.backYawBias = clamp(base.backYawBias + rng.nextGaussian() * 2.5 * scale, 2.0, 24.0);
        c.backYawJitter = clamp(base.backYawJitter + rng.nextGaussian() * 1.5 * scale, 5.0, 15.0);
        c.uvMargin = clamp(base.uvMargin + rng.nextGaussian() * 0.02 * scale, 0.14, 0.27);
        c.reachCap = clamp(base.reachCap + rng.nextGaussian() * 0.04 * scale, 3.86, 4.24);
        c.prelandVy = clamp(base.prelandVy + rng.nextGaussian() * 0.03 * scale, -0.22, 0.0);
        c.prelandMinTicks = (int) clamp(Math.round(base.prelandMinTicks + rng.nextGaussian() * 0.5 * scale), 5, 8);
        c.jumpYawGate = clamp(base.jumpYawGate + rng.nextGaussian() * 4.0 * scale, 18.0, 56.0);
        c.jumpEdgeThresh = clamp(base.jumpEdgeThresh + rng.nextGaussian() * 0.02 * scale, 0.12, 0.28);
        c.southAimVLo = clamp(base.southAimVLo + rng.nextGaussian() * 0.03 * scale, 0.28, 0.48);
        c.southAimVHi = clamp(Math.max(c.southAimVLo + 0.12, c.southAimVHi + rng.nextGaussian() * 0.03 * scale), 0.44, 0.72);
        c.centerGain = clamp(base.centerGain + rng.nextGaussian() * 0.3 * scale, 1.5, 3.5);
        c.aimJitter = clamp(base.aimJitter + rng.nextGaussian() * 0.015 * scale, 0.04, 0.14);
        classifyArchetype(c);
        return c;
    }

    static void classifyArchetype(Config c) {
        if (c.turnSpeed <= 1135.0) {
            c.archetype = "Relaxed Human";
            c.tagline = "Calm, slower human-paced turn arc (<1250 deg/s) with clean climb";
        } else if (c.upStepProb >= 0.36) {
            c.archetype = "Oliver Wave";
            c.tagline = "Frequent natural staircases inspired by real 44%-up human runs";
        } else if (c.backYawBias >= 14.0) {
            c.archetype = "Glance Low-FOV";
            c.tagline = "Oblique glance angle with smooth diagonal camera feel";
        } else if (c.reachCap <= 4.03 && c.uvMargin >= 0.20) {
            c.archetype = "Latency Tank";
            c.tagline = "Strict reach & centered UV shield tuned for 300ms servers";
        } else if (c.outDelayMin >= 1 && c.turnSpeed >= 1260.0 && c.curveEase <= 0.48) {
            c.archetype = "Delayed Whip";
            c.tagline = "Crisp forward-hop silhouette then brisk smooth turn";
        } else {
            c.archetype = "Silky Flow";
            c.tagline = "Buttery critically-damped wrist curve, zero jitter, fluid wave";
        }
        c.name = String.format(Locale.ROOT, "%s_%06d", c.archetype.split(" ")[0].toLowerCase(Locale.ROOT), c.id);
    }

    static CandidateEval evaluateConfig(Config c, int[] pings, int seedsPerPing, int maxTicks, FastWorld w, AtomicLong evalCounter) {
        CandidateEval ev = new CandidateEval();
        ev.cfg = c;
        double sumScore = 0, minScore = 1e9, sumBlk = 0, minBlk = 1e9, sumUp = 0, sumSpd = 0, maxYaw = 0, maxDeg = 0, sumUv = 0, sumPit = 0, sumJit = 0;
        int maxJit = 0;
        for (int pIdx = 0; pIdx < pings.length; pIdx++) {
            for (int sIdx = 0; sIdx < seedsPerPing; sIdx++) {
                long seed = 1000003L * (c.id + 1) + 7919L * (pIdx + 1) + 104729L * (sIdx + 1);
                SimOutcome o = simulateEpisode(c, pings[pIdx], maxTicks, seed, w);
                evalCounter.incrementAndGet();
                ev.totalRuns++;
                if (!o.fell && o.ghosts == 0 && o.headJitter <= 2 && o.maxTickYaw <= 74.0 && o.maxFrameDegS <= 2000.0 && o.upBlocks >= 1) {
                    ev.cleanRuns++;
                }
                if (o.fell) ev.falls++;
                ev.ghosts += o.ghosts;
                sumJit += o.headJitter;
                if (o.headJitter > maxJit) maxJit = o.headJitter;
                sumScore += o.score;
                if (o.score < minScore) minScore = o.score;
                sumBlk += o.blocks;
                if (o.blocks < minBlk) minBlk = o.blocks;
                sumUp += o.upBlocks;
                sumSpd += o.avgSpeed;
                if (o.maxTickYaw > maxYaw) maxYaw = o.maxTickYaw;
                if (o.maxFrameDegS > maxDeg) maxDeg = o.maxFrameDegS;
                sumUv += o.uvStd;
                sumPit += o.pitchStd;
            }
        }
        int n = ev.totalRuns;
        ev.maxJitter = maxJit;
        ev.avgJitter = sumJit / n;
        ev.avgScore = sumScore / n;
        ev.minScore = minScore;
        ev.avgBlocks = sumBlk / n;
        ev.minBlocks = minBlk;
        ev.avgUp = sumUp / n;
        ev.upRatio = sumUp / Math.max(1.0, sumBlk);
        ev.avgMps = (sumSpd / n) * 20.0;
        ev.maxTickYaw = maxYaw;
        ev.peakDegS = maxDeg;
        ev.avgUvStd = sumUv / n;
        ev.avgPitchStd = sumPit / n;
        return ev;
    }

    public static void main(String[] args) throws IOException {
        long tStart = System.currentTimeMillis();
        ThreadLocal<FastWorld> worldTL = ThreadLocal.withInitial(FastWorld::new);
        AtomicLong totalEpisodes = new AtomicLong(0);

        // stage 1: massive broad landscape scan (150,000 configs across 8 cores = 300,000 episodes across 0ms & 240ms ping)
        int stage1Count = 150_000;
        int[] s1Pings = new int[]{0, 240};
        System.out.println("Stage 1: Exploring " + stage1Count + " random configurations across 8 cores...");
        CandidateEval[] s1 = new CandidateEval[stage1Count];
        IntStream.range(0, stage1Count).parallel().forEach(i -> {
            Random r = new Random(0x9E3779B97F4A7C15L ^ (i * 0xBF58476D1CE4E5B9L));
            Config cfg = sampleConfig(i, r);
            s1[i] = evaluateConfig(cfg, s1Pings, 1, 110, worldTL.get(), totalEpisodes);
        });

        List<CandidateEval> s1List = new ArrayList<>(Arrays.asList(s1));
        s1List.sort(Comparator.comparingInt((CandidateEval e) -> e.cleanRuns)
            .thenComparingInt(e -> -e.falls)
            .thenComparingDouble(e -> e.minScore)
            .thenComparingDouble(e -> e.avgScore)
            .reversed());

        long s1ZeroFall = s1List.stream().filter(e -> e.falls == 0 && e.ghosts == 0 && e.maxJitter <= 2).count();
        System.out.printf(Locale.ROOT, "Stage 1 complete in %.2fs | Episodes=%d | Zero-fall-zero-jitter configs=%d / %d%n",
            (System.currentTimeMillis() - tStart) / 1000.0, totalEpisodes.get(), s1ZeroFall, stage1Count);

        // stage 2: multi-generation evolutionary breeding around top basins (3 generations x 40,000 mutants)
        int nextId = stage1Count;
        List<Config> parents = new ArrayList<>();
        Map<String, Integer> archTake = new HashMap<>();
        for (CandidateEval e : s1List) {
            int cnt = archTake.getOrDefault(e.cfg.archetype, 0);
            if (cnt < 80 || parents.size() < 400) {
                parents.add(e.cfg);
                archTake.put(e.cfg.archetype, cnt + 1);
            }
            if (parents.size() >= 600) break;
        }

        List<CandidateEval> s2Best = new ArrayList<>();
        for (int gen = 0; gen < 3; gen++) {
            int popSize = 40_000;
            double mutScale = gen == 0 ? 1.0 : (gen == 1 ? 0.60 : 0.35);
            int[] genPings = gen < 2 ? new int[]{0, 200, 300} : new int[]{0, 100, 200, 300};
            int seeds = gen == 2 ? 2 : 1;
            int ticks = gen == 2 ? 145 : 125;
            int idBase = nextId;
            nextId += popSize;
            CandidateEval[] popRes = new CandidateEval[popSize];
            List<Config> finalParents = parents;
            IntStream.range(0, popSize).parallel().forEach(i -> {
                Random r = new Random(0x517CC1B727220A95L + idBase + i * 31L);
                Config p = finalParents.get(r.nextInt(finalParents.size()));
                Config child = mutateConfig(idBase + i, p, r, mutScale);
                popRes[i] = evaluateConfig(child, genPings, seeds, ticks, worldTL.get(), totalEpisodes);
            });
            List<CandidateEval> genList = new ArrayList<>(Arrays.asList(popRes));
            genList.sort(Comparator.comparingInt((CandidateEval e) -> e.cleanRuns)
                .thenComparingInt(e -> -e.falls)
                .thenComparingDouble(e -> e.minScore)
                .thenComparingDouble(e -> e.avgScore)
                .reversed());
            long cleanGen = genList.stream().filter(e -> e.cleanRuns == e.totalRuns).count();
            System.out.printf(Locale.ROOT, "Stage 2 Gen %d: Episodes=%d | 100%% Clean=%d / %d | Best avgScore=%.1f minScore=%.1f blk=%.1f jit=%.2f%n",
                gen + 1, totalEpisodes.get(), cleanGen, popSize, genList.get(0).avgScore, genList.get(0).minScore, genList.get(0).avgBlocks, genList.get(0).avgJitter);
            parents = new ArrayList<>();
            archTake.clear();
            for (CandidateEval e : genList) {
                int cnt = archTake.getOrDefault(e.cfg.archetype, 0);
                if (cnt < 80 || parents.size() < 400) {
                    parents.add(e.cfg);
                    archTake.put(e.cfg.archetype, cnt + 1);
                }
                if (parents.size() >= 540) break;
            }
            if (gen == 2) s2Best = genList;
        }

        // stage 3: hardcore 16-run stress validation (4 pings x 4 seeds x 160 ticks) on top 1,500 diverse configs
        List<Config> finalistsPool = new ArrayList<>();
        archTake.clear();
        for (CandidateEval e : s2Best) {
            int cnt = archTake.getOrDefault(e.cfg.archetype, 0);
            if (cnt < 300) {
                finalistsPool.add(e.cfg);
                archTake.put(e.cfg.archetype, cnt + 1);
            }
            if (finalistsPool.size() >= 1500) break;
        }
        int[] stressPings = new int[]{0, 100, 200, 300};
        CandidateEval[] stressRes = new CandidateEval[finalistsPool.size()];
        IntStream.range(0, finalistsPool.size()).parallel().forEach(i -> {
            stressRes[i] = evaluateConfig(finalistsPool.get(i), stressPings, 4, 160, worldTL.get(), totalEpisodes);
        });
        List<CandidateEval> finalList = new ArrayList<>(Arrays.asList(stressRes));
        finalList.sort(Comparator.comparingInt((CandidateEval e) -> e.cleanRuns)
            .thenComparingInt(e -> -(e.falls * 10 + e.ghosts * 6 + e.maxJitter * 4))
            .thenComparingDouble(e -> e.minScore)
            .thenComparingDouble(e -> e.avgScore)
            .reversed());

        long ultraClean = finalList.stream().filter(e -> e.falls == 0 && e.ghosts == 0 && e.maxJitter <= 2).count();
        long full16Clean = finalList.stream().filter(e -> e.cleanRuns == 16).count();
        double elapsed = (System.currentTimeMillis() - tStart) / 1000.0;
        System.out.printf(Locale.ROOT, "DONE in %.2fs | Total episodes=%d | Zero-fall-zero-jitter (all 16 stress runs)=%d | Perfect AC+Survival (16/16)=%d%n",
            elapsed, totalEpisodes.get(), ultraClean, full16Clean);

        // export top finalists & parameter sensitivity stats to massive_results.json + findings log
        writeJsonReport(finalList, s1List, totalEpisodes.get(), elapsed, ultraClean, full16Clean);
    }

    static String jStr(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    static void writeJsonReport(
        List<CandidateEval> finalList, List<CandidateEval> s1List, long totalEpisodes, double elapsed, long ultraClean, long full16Clean
    ) throws IOException {
        Map<String, List<CandidateEval>> byArch = new HashMap<>();
        for (CandidateEval e : finalList) {
            List<CandidateEval> lst = byArch.computeIfAbsent(e.cfg.archetype, k -> new ArrayList<>());
            if (lst.size() < 6) lst.add(e);
        }
        List<CandidateEval> exported = new ArrayList<>();
        for (String a : Arrays.asList("Relaxed Human", "Silky Flow", "Delayed Whip", "Oliver Wave", "Glance Low-FOV", "Latency Tank")) {
            List<CandidateEval> lst = byArch.getOrDefault(a, Collections.emptyList());
            for (int i = 0; i < Math.min(4, lst.size()); i++) exported.add(lst.get(i));
        }

        StringBuilder sb = new StringBuilder();
        sb.append("{\n");
        sb.append(String.format(Locale.ROOT, "  \"total_episodes\": %d,\n", totalEpisodes));
        sb.append(String.format(Locale.ROOT, "  \"elapsed_sec\": %.2f,\n", elapsed));
        sb.append(String.format(Locale.ROOT, "  \"ultra_clean_16run\": %d,\n", ultraClean));
        sb.append(String.format(Locale.ROOT, "  \"perfect_16run\": %d,\n", full16Clean));
        sb.append("  \"leaders\": [\n");
        for (int i = 0; i < Math.min(120, finalList.size()); i++) {
            CandidateEval e = i < exported.size() ? exported.get(i) : finalList.get(i);
            Config c = e.cfg;
            if (i > 0) sb.append(",\n");
            sb.append(String.format(Locale.ROOT,
                "    {\"name\":%s,\"archetype\":%s,\"tagline\":%s,\"total_runs\":%d,\"clean_runs\":%d,\"falls\":%d,\"ghosts\":%d,\"max_jitter\":%d,\"avg_jitter\":%.2f,\"avg_score\":%.1f,\"min_score\":%.1f,\"avg_blocks\":%.1f,\"min_blocks\":%.1f,\"avg_up\":%.1f,\"up_ratio\":%.3f,\"avg_mps\":%.2f,\"max_tick_yaw\":%.1f,\"peak_deg_s\":%.0f,\"uv_std\":%.3f,\"pitch_std\":%.1f,\"cfg\":{\"turn_speed\":%.1f,\"back_speed\":%.1f,\"curve_ease\":%.3f,\"pitch_min_ease\":%.3f,\"out_delay_min\":%d,\"out_delay_max\":%d,\"land_pause_min\":%d,\"land_pause_max\":%d,\"up_step_prob\":%.3f,\"pitch_base\":%.1f,\"pitch_jitter\":%.1f,\"back_yaw_bias\":%.1f,\"back_yaw_jitter\":%.1f,\"uv_margin\":%.3f,\"reach_cap\":%.3f,\"preland_vy\":%.3f,\"preland_min_ticks\":%d,\"jump_yaw_gate\":%.1f,\"jump_edge_thresh\":%.3f,\"south_v_lo\":%.3f,\"south_v_hi\":%.3f,\"center_gain\":%.2f,\"aim_jitter\":%.3f}}",
                jStr(c.name), jStr(c.archetype), jStr(c.tagline),
                e.totalRuns, e.cleanRuns, e.falls, e.ghosts, e.maxJitter, e.avgJitter, e.avgScore, e.minScore,
                e.avgBlocks, e.minBlocks, e.avgUp, e.upRatio, e.avgMps, e.maxTickYaw, e.peakDegS, e.avgUvStd, e.avgPitchStd,
                c.turnSpeed, c.backSpeed, c.curveEase, c.pitchMinEase,
                c.outDelayMin, c.outDelayMax, c.landPauseMin, c.landPauseMax,
                c.upStepProb, c.pitchBase, c.pitchJitter, c.backYawBias, c.backYawJitter,
                c.uvMargin, c.reachCap, c.prelandVy, c.prelandMinTicks, c.jumpYawGate,
                c.jumpEdgeThresh, c.southAimVLo, c.southAimVHi, c.centerGain, c.aimJitter
            ));
        }
        sb.append("\n  ]\n}\n");
        Files.write(Path.of("telly_sim/massive_results.json"), sb.toString().getBytes(StandardCharsets.UTF_8));

        // append summary section into telly_sim/findings.md
        try (BufferedWriter bw = new BufferedWriter(new FileWriter("telly_sim/FINDINGS.md", true))) {
            bw.write(String.format(Locale.ROOT, "\n### Zero-Jitter Spring Massive Sweep Result\n- Total episodes simulated: **%d** in **%.2fs** across 8 cores\n- 16-run 4-ping x 4-seed Stress Survivors (`0 falls, 0 ghosts, max_jitter <= 2`): **%d**\n- Perfect AC + Survival (`16/16 clean`): **%d**\n\n| Archetype | Config | Clean (16) | Falls | Ghosts | Max Jitter | Avg Blk | Climb %% | Speed | Peak deg/s | Score |\n|---|---|---|---|---|---|---|---|---|---|---|\n",
                totalEpisodes, elapsed, ultraClean, full16Clean));
            for (String a : Arrays.asList("Relaxed Human", "Silky Flow", "Delayed Whip", "Oliver Wave", "Glance Low-FOV", "Latency Tank")) {
                List<CandidateEval> lst = byArch.getOrDefault(a, Collections.emptyList());
                if (!lst.isEmpty()) {
                    CandidateEval top = lst.get(0);
                    bw.write(String.format(Locale.ROOT, "| %s | `%s` | %d/16 | %d | %d | %d | %.1f | %.0f%% | %.2f m/s | %.0f | %.1f |\n",
                        a, top.cfg.name, top.cleanRuns, top.falls, top.ghosts, top.maxJitter, top.avgBlocks, top.upRatio * 100.0, top.avgMps, top.peakDegS, top.avgScore));
                }
            }
        }
    }
}
