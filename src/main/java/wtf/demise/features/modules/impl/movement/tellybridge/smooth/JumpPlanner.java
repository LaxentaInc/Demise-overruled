package wtf.demise.features.modules.impl.movement.tellybridge.smooth;

import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.block.BlockAir;
import net.minecraft.client.Minecraft;
import net.minecraft.util.BlockPos;
import net.minecraft.util.MathHelper;
import wtf.demise.features.modules.impl.movement.tellybridge.TellySubmodule.TellyConfig;

// selects varied jump/landing archetypes and predicts safe landing ticks
public final class JumpPlanner {
    private static final Minecraft mc = Minecraft.getMinecraft();

    public enum Style {
        FLUID,
        DELAYED_TURN,
        OBLIQUE,
        CLIMB,
        QUICK_SNAP
    }

    public Style style = Style.FLUID;
    private Style prevStyle = Style.FLUID;
    private float lastOutSign = 1.0f;

    public boolean backStartThisJump = false;
    public long cycleTurnDelayMs = 15L;
    public long cycleOutDurMs = 185L;
    public long cycleBackDurMs = 210L;
    public long cycleLandPauseMs = 30L;
    public float cycleOutYawOffset = 172.0f;
    public float cycleHoldYawDrift = 6.0f;
    public float cycleOutStartPitch = 62.0f;
    public float cycleLandYawOffset = 0.0f;
    public float cycleLandPitch = 22.0f;

    public void resetDirection() {
        lastOutSign = ThreadLocalRandom.current().nextBoolean() ? 1.0f : -1.0f;
    }

    public void rollLandingVariance(TellyConfig config) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        int maxPause = Math.round(config.landPauseMs);
        if (maxPause <= 0) {
            cycleLandPauseMs = 0L;
        } else {
            int cappedMax = Math.min(maxPause, 125);
            // mix zero-pause hops with 1-2 tick pauses for natural human cadence
            cycleLandPauseMs = rng.nextFloat() < 0.35f ? 0L : Math.round(rng.nextFloat() * cappedMax);
        }
        cycleLandYawOffset = (rng.nextFloat() - 0.5f) * 16.0f;
        cycleLandPitch = 15.0f + rng.nextFloat() * 16.0f;
    }

    public void rollJumpVariance(State state, TellyConfig config) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        style = pickStyle(rng);
        prevStyle = style;

        float relSigned = MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - state.initialYaw);
        float yawErr = Math.abs(relSigned);
        backStartThisJump = yawErr > 115.0f;

        float effectiveSpeed = Math.max(1020.0f, Math.min(1320.0f, config.turnSpeed));
        float yawMag;
        long outDurMin;
        long outDurMax;
        float pitchBase;
        float pitchSpread = 2.5f * (0.35f + config.aimRelax);

        switch (style) {
            case DELAYED_TURN:
                cycleTurnDelayMs = yawErr > 20.0f ? 0L : rng.nextLong(48L, 102L);
                yawMag = 166.0f + rng.nextFloat() * 12.0f;
                outDurMin = 145L;
                outDurMax = 190L;
                pitchBase = 63.5f;
                cycleHoldYawDrift = 5.0f + rng.nextFloat() * 4.0f;
                break;
            case OBLIQUE:
                cycleTurnDelayMs = yawErr > 20.0f ? 0L : rng.nextLong(8L, 38L);
                yawMag = 152.0f + rng.nextFloat() * 14.0f;
                outDurMin = 175L;
                outDurMax = 230L;
                pitchBase = 65.5f;
                cycleHoldYawDrift = 9.0f + rng.nextFloat() * 7.0f;
                break;
            case CLIMB:
                cycleTurnDelayMs = yawErr > 20.0f ? 0L : rng.nextLong(10L, 42L);
                yawMag = 168.0f + rng.nextFloat() * 10.0f;
                outDurMin = 165L;
                outDurMax = 215L;
                pitchBase = 57.5f;
                cycleHoldYawDrift = 4.5f + rng.nextFloat() * 3.5f;
                break;
            case QUICK_SNAP:
                cycleTurnDelayMs = yawErr > 20.0f ? 0L : rng.nextLong(4L, 20L);
                yawMag = 169.0f + rng.nextFloat() * 9.0f;
                outDurMin = 138L;
                outDurMax = 175L;
                pitchBase = 61.5f;
                cycleHoldYawDrift = 3.5f + rng.nextFloat() * 3.0f;
                break;
            case FLUID:
            default:
                cycleTurnDelayMs = yawErr > 20.0f ? 0L : rng.nextLong(10L, 46L);
                yawMag = 166.0f + rng.nextFloat() * 11.5f;
                outDurMin = 175L;
                outDurMax = 225L;
                pitchBase = 62.0f;
                cycleHoldYawDrift = 5.0f + rng.nextFloat() * 4.0f;
                break;
        }

        long scaledOutMs = Math.round((1.334f * yawMag / effectiveSpeed) * 1000.0f);
        cycleOutDurMs = Math.max(outDurMin, Math.min(outDurMax, Math.round(scaledOutMs * (0.92f + rng.nextFloat() * 0.22f))));

        float returnSpeed = Math.max(980.0f, Math.min(1180.0f, effectiveSpeed * (0.86f + rng.nextFloat() * 0.14f)));
        long baseBackMs = Math.round((1.334f * yawMag / returnSpeed) * 1000.0f);
        cycleBackDurMs = Math.max(175L, Math.min(265L, Math.round(baseBackMs * (0.92f + rng.nextFloat() * 0.20f))));

        float sign = yawErr > 12.0f
                ? (relSigned >= 0.0f ? 1.0f : -1.0f)
                : (rng.nextFloat() < 0.72f ? -lastOutSign : lastOutSign);
        lastOutSign = sign;
        cycleOutYawOffset = sign * yawMag;
        cycleOutStartPitch = MathHelper.clamp_float(pitchBase + (rng.nextFloat() - 0.5f) * 2.0f * pitchSpread, 55.0f, 69.5f);
    }

    // integrates gravity and drag forward up to 14 ticks, returning predicted landing tick or -1 if unsafe
    public int predictSafeLandingTicks(State state) {
        double initRad = Math.toRadians(state.initialYaw);
        double fwdX = -Math.sin(initRad);
        double fwdZ = Math.cos(initRad);
        double sy = mc.thePlayer.posY;
        double sx = mc.thePlayer.posX;
        double sz = mc.thePlayer.posZ;
        double svx = mc.thePlayer.motionX;
        double svy = mc.thePlayer.motionY;
        double svz = mc.thePlayer.motionZ;

        for (int t = 1; t <= 14; t++) {
            double nextY = sy + svy;
            double nextX = sx + svx;
            double nextZ = sz + svz;
            for (int ly = state.bridgeY + 1; ly >= state.bridgeY - 1; ly--) {
                double top = ly + 1.0;
                if (sy >= top - 0.15 && nextY <= top) {
                    boolean frontSolid = !(mc.theWorld.getBlockState(new BlockPos(nextX + fwdX * 0.30, ly, nextZ + fwdZ * 0.30)).getBlock() instanceof BlockAir);
                    boolean centerSolid = !(mc.theWorld.getBlockState(new BlockPos(nextX, ly, nextZ)).getBlock() instanceof BlockAir);
                    boolean backSolid = !(mc.theWorld.getBlockState(new BlockPos(nextX - fwdX * 0.25, ly, nextZ - fwdZ * 0.25)).getBlock() instanceof BlockAir);
                    if (frontSolid && centerSolid && backSolid) {
                        return t;
                    }
                }
            }
            sy = nextY;
            sx = nextX;
            sz = nextZ;
            svy = (svy - 0.08) * 0.98;
            svx = svx * 0.91 * 0.98 + fwdX * 0.022 * 0.98;
            svz = svz * 0.91 * 0.98 + fwdZ * 0.022 * 0.98;
            if (sy < state.bridgeY - 1.5) {
                return -1;
            }
        }
        return -1;
    }

    private Style pickStyle(ThreadLocalRandom rng) {
        for (int attempt = 0; attempt < 3; attempt++) {
            float r = rng.nextFloat();
            Style chosen;
            if (r < 0.34f) {
                chosen = Style.FLUID;
            } else if (r < 0.56f) {
                chosen = Style.DELAYED_TURN;
            } else if (r < 0.76f) {
                chosen = Style.OBLIQUE;
            } else if (r < 0.90f) {
                chosen = Style.CLIMB;
            } else {
                chosen = Style.QUICK_SNAP;
            }
            if (chosen != prevStyle || attempt == 2) {
                return chosen;
            }
        }
        return Style.FLUID;
    }
}
