package wtf.demise.features.modules.impl.player.tellybridge;

import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.block.BlockAir;
import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.item.ItemBlock;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import org.lwjglx.input.Keyboard;
import wtf.demise.events.impl.player.MoveInputEvent;
import wtf.demise.features.modules.impl.player.tellybridge.TellyUtils.BlockData;

// humanized s-curve telly submodule: multi-archetype jump variance, continuous yaw unwinding, and pd lane control
public class SmoothTelly implements TellySubmodule {
    private static final Minecraft mc = Minecraft.getMinecraft();

    private enum JumpStyle {
        FLUID,
        DELAYED_TURN,
        OBLIQUE,
        CLIMB,
        QUICK_SNAP
    }

    private boolean wasOnGround = true;
    private float initialYaw = 0.0f;
    // canonical forward angle congruent to initialyaw mod 360 so return arcs never wrap 360
    private float canonicalForwardYaw = 0.0f;
    private double laneCenterX = 0.0;
    private double laneCenterZ = 0.0;
    private boolean latCorrecting = false;
    private boolean groundCorrecting = false;
    private boolean pauseBraking = false;
    private int bridgeY = 0;
    private long jumpStartMs = 0L;
    private long landStartMs = 0L;
    private int lastPlaceTick = -1;
    private float lastTickYaw = 0.0f;
    private int placedThisAir = 0;
    private int placedUpThisAir = 0;

    private boolean returning = true;
    private boolean outStartedThisJump = false;
    private boolean backStartThisJump = false;
    private long arcStartMs = 0L;
    private long arcDurationMs = 190L;
    private float arcStartYaw = 0.0f;
    private float arcStartPitch = 22.0f;
    private float arcTargetYaw = 0.0f;
    private float arcTargetPitch = 22.0f;

    private JumpStyle jumpStyle = JumpStyle.FLUID;
    private JumpStyle prevJumpStyle = JumpStyle.FLUID;
    private float lastOutSign = 1.0f;
    private long cycleTurnDelayMs = 15L;
    private long cycleOutDurMs = 185L;
    private long cycleBackDurMs = 210L;
    private long cycleLandPauseMs = 30L;
    private float cycleOutYawOffset = 172.0f;
    private float cycleHoldYawDrift = 6.0f;
    private float cycleOutStartPitch = 62.0f;
    private float cycleLandYawOffset = 0.0f;
    private float cycleLandPitch = 22.0f;
    private float followPitch = 62.0f;

    @Override
    public String getProfileName() {
        return "SMOOTH";
    }

    @Override
    public void activate(TellyConfig config) {
        long now = System.currentTimeMillis();
        wasOnGround = mc.thePlayer.onGround;
        jumpStartMs = now;
        landStartMs = now;
        lastPlaceTick = -1;
        lastTickYaw = mc.thePlayer.rotationYaw;
        placedThisAir = 0;
        placedUpThisAir = 0;

        // snap initial yaw to nearest cardinal rail so off-angle starts stay aligned to the 1-block lane
        initialYaw = Math.round(mc.thePlayer.rotationYaw / 90.0f) * 90.0f;
        canonicalForwardYaw = mc.thePlayer.rotationYaw + MathHelper.wrapAngleTo180_float(initialYaw - mc.thePlayer.rotationYaw);
        laneCenterX = Math.floor(mc.thePlayer.posX) + 0.5;
        laneCenterZ = Math.floor(mc.thePlayer.posZ) + 0.5;
        latCorrecting = false;
        groundCorrecting = false;
        pauseBraking = false;
        bridgeY = (int) Math.floor(mc.thePlayer.posY - 1.0);
        lastOutSign = ThreadLocalRandom.current().nextBoolean() ? 1.0f : -1.0f;

        rollLandingVariance(config);
        rollJumpVariance(config);
        returning = true;
        outStartedThisJump = false;
        arcStartMs = now;
        arcDurationMs = 140L;
        arcStartYaw = mc.thePlayer.rotationYaw;
        arcStartPitch = mc.thePlayer.rotationPitch;
        arcTargetYaw = canonicalForwardYaw + cycleLandYawOffset;
        arcTargetPitch = cycleLandPitch;
        followPitch = cycleOutStartPitch;
    }

    @Override
    public void deactivate() {
        TellyUtils.restorePhysicalKeys();
    }

    @Override
    public void onRender3D(float dtSec, TellyConfig config) {
        long now = System.currentTimeMillis();
        long airMs = mc.thePlayer.onGround ? 0L : (now - jumpStartMs);
        updateRotationPhase(now, airMs, config);

        long elapsed = Math.max(0L, now - arcStartMs);
        float rawT = MathHelper.clamp_float((float) elapsed / (float) Math.max(95L, arcDurationMs), 0.0f, 1.0f);
        // c1 trapezoid easing caps peak angular velocity at 4/3 average rate
        float easedT = trapezoidEase(rawT);

        float desiredYaw = arcStartYaw + (arcTargetYaw - arcStartYaw) * easedT;
        float desiredPitch;
        if (returning) {
            desiredPitch = arcStartPitch + (arcTargetPitch - arcStartPitch) * easedT;
        } else if (rawT < 1.0f) {
            desiredPitch = arcStartPitch + (arcTargetPitch - arcStartPitch) * easedT;
            followPitch = desiredPitch;
        } else {
            // keep a gentle monotonic sweep during placement hold so yaw never freezes flat across placements
            long holdElapsed = Math.max(0L, elapsed - arcDurationMs);
            float holdT = MathHelper.clamp_float((float) holdElapsed / 300.0f, 0.0f, 1.0f);
            desiredYaw = arcTargetYaw + cycleHoldYawDrift * holdT;
            updateFollowPitch(now - jumpStartMs, dtSec);
            desiredPitch = followPitch;
        }

        TellyUtils.applyGcdMouseStep(desiredYaw - mc.thePlayer.rotationYaw, desiredPitch - mc.thePlayer.rotationPitch);
    }

    private static float trapezoidEase(float t) {
        if (t <= 0.0f) {
            return 0.0f;
        }
        if (t >= 1.0f) {
            return 1.0f;
        }
        if (t < 0.25f) {
            return (8.0f / 3.0f) * t * t;
        }
        if (t <= 0.75f) {
            return (1.0f / 6.0f) + (4.0f / 3.0f) * (t - 0.25f);
        }
        float u = 1.0f - t;
        return 1.0f - (8.0f / 3.0f) * u * u;
    }

    @Override
    public void onTick(TellyConfig config) {
        if (mc.thePlayer.onGround || returning || mc.thePlayer.ticksExisted == lastPlaceTick) {
            return;
        }
        long airMs = System.currentTimeMillis() - jumpStartMs;
        long minPlaceMs = backStartThisJump ? 35L : 75L;
        if (airMs < minPlaceMs) {
            return;
        }
        // require crosshair within rear hemisphere and without a large single-tick snap before clicking
        float backErr = Math.abs(MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - (initialYaw + 180.0f)));
        if (backErr > 52.0f) {
            return;
        }
        float tickYawGap = Math.abs(MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - lastTickYaw));
        if (tickYawGap > 28.0f) {
            return;
        }
        tryPlace();
    }

    @Override
    public void onUpdate(TellyConfig config) {
        boolean onGround = mc.thePlayer.onGround;
        long now = System.currentTimeMillis();
        if (wasOnGround && !onGround) {
            jumpStartMs = now;
            placedThisAir = 0;
            placedUpThisAir = 0;
            rollJumpVariance(config);
        } else if (!wasOnGround && onGround) {
            landStartMs = now;
            rollLandingVariance(config);
        }
        wasOnGround = onGround;

        if (onGround) {
            int fy = (int) Math.floor(mc.thePlayer.posY - 0.1);
            if (!(mc.theWorld.getBlockState(new BlockPos(mc.thePlayer.posX, fy, mc.thePlayer.posZ)).getBlock() instanceof BlockAir)) {
                bridgeY = fy;
            }
            snapIsolatedLaneCenter();
        }

        // resync canonical forward yaw only if external mouse movement spun > 240 deg away
        if (Math.abs(mc.thePlayer.rotationYaw - canonicalForwardYaw) > 240.0f) {
            canonicalForwardYaw = mc.thePlayer.rotationYaw + MathHelper.wrapAngleTo180_float(initialYaw - mc.thePlayer.rotationYaw);
        }

        float yawErr = Math.abs(MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - initialYaw));
        double rightOffset = computeRightOffset();
        boolean jumpNow = false;
        boolean pauseAtEdge = false;
        if (onGround) {
            double sinYaw = Math.sin(Math.toRadians(initialYaw));
            double cosYaw = Math.cos(Math.toRadians(initialYaw));
            double aheadX = mc.thePlayer.posX - sinYaw * config.edgeThreshold;
            double aheadZ = mc.thePlayer.posZ + cosYaw * config.edgeThreshold;
            double turnGuardX = mc.thePlayer.posX - sinYaw * 0.54;
            double turnGuardZ = mc.thePlayer.posZ + cosYaw * 0.54;
            double tightX = mc.thePlayer.posX - sinYaw * 0.06;
            double tightZ = mc.thePlayer.posZ + cosYaw * 0.06;
            boolean edgeAir = mc.theWorld.getBlockState(new BlockPos(aheadX, bridgeY, aheadZ)).getBlock() instanceof BlockAir;
            boolean turnEdgeAir = yawErr >= 24.0f && mc.theWorld.getBlockState(new BlockPos(turnGuardX, bridgeY, turnGuardZ)).getBlock() instanceof BlockAir;
            boolean tightEdgeAir = mc.theWorld.getBlockState(new BlockPos(tightX, bridgeY, tightZ)).getBlock() instanceof BlockAir;
            boolean pauseDone = (now - landStartMs) >= cycleLandPauseMs;

            if (!edgeAir && !turnEdgeAir && !tightEdgeAir && yawErr < 32.0f) {
                if (groundCorrecting) {
                    if (Math.abs(rightOffset) < 0.05) {
                        groundCorrecting = false;
                    }
                } else if (Math.abs(rightOffset) > 0.10) {
                    groundCorrecting = true;
                }
            } else {
                groundCorrecting = false;
            }

            if (tightEdgeAir) {
                if (yawErr < 24.0f) {
                    jumpNow = true;
                } else {
                    pauseAtEdge = true;
                }
            } else if (edgeAir || turnEdgeAir) {
                boolean centeredOrClose = Math.abs(rightOffset) <= 0.25;
                if (edgeAir && pauseDone && yawErr < 22.0f && centeredOrClose) {
                    jumpNow = true;
                } else {
                    pauseAtEdge = true;
                }
            }
        } else {
            groundCorrecting = false;
        }
        pauseBraking = onGround && pauseAtEdge;

        boolean moveForwardKey = yawErr < 75.0f;
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindSprint.getKeyCode(), yawErr < 28.0f && !pauseAtEdge);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindSneak.getKeyCode(), pauseAtEdge || Keyboard.isKeyDown(mc.gameSettings.keyBindSneak.getKeyCode()));
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindForward.getKeyCode(), moveForwardKey);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindBack.getKeyCode(), !moveForwardKey);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindJump.getKeyCode(), jumpNow || Keyboard.isKeyDown(mc.gameSettings.keyBindJump.getKeyCode()));

        long airMs = onGround ? 0L : (now - jumpStartMs);
        updateRotationPhase(now, airMs, config);
        lastTickYaw = mc.thePlayer.rotationYaw;
    }

    @Override
    public void onMoveInput(MoveInputEvent e) {
        float relYawDeg = MathHelper.wrapAngleTo180_float(initialYaw - mc.thePlayer.rotationYaw);
        double initRad = Math.toRadians(initialYaw);
        double rightX = -Math.cos(initRad);
        double rightZ = -Math.sin(initRad);
        double rightOffset = computeRightOffset();
        double rightVel = mc.thePlayer.motionX * rightX + mc.thePlayer.motionZ * rightZ;

        // smooth pd lateral correction in world lane space, projected into active camera yaw frame
        double leftInit = 0.0;
        if (!mc.thePlayer.onGround) {
            double predRight = rightOffset + rightVel * 5.0;
            if (latCorrecting) {
                if (Math.abs(predRight) < 0.035) {
                    latCorrecting = false;
                }
            } else if (Math.abs(predRight) > 0.065) {
                latCorrecting = true;
            }
            if (latCorrecting) {
                leftInit = MathHelper.clamp_double(rightOffset * 2.8 + rightVel * 4.8, -0.95, 0.95);
            }
        } else {
            latCorrecting = false;
            if (Math.abs(relYawDeg) < 42.0f && (groundCorrecting || Math.abs(rightOffset) > 0.045 || Math.abs(rightVel) > 0.02)) {
                leftInit = MathHelper.clamp_double(rightOffset * 3.0 + rightVel * 3.5, -0.82, 0.82);
            }
        }

        double relYawRad = Math.toRadians(relYawDeg);
        double cosRel = Math.cos(relYawRad);
        double sinRel = Math.sin(relYawRad);
        float projForward = (float) (cosRel + leftInit * sinRel);
        float projStrafe = (float) (-sinRel + leftInit * cosRel);
        float peak = Math.max(Math.abs(projForward), Math.abs(projStrafe));
        if (peak > 0.001f) {
            projForward /= peak;
            projStrafe /= peak;
        }

        // release directional keys while braking at a pause edge so residual backward input cannot push past the lip
        if (mc.thePlayer.onGround && pauseBraking) {
            double fwdX = -Math.sin(initRad);
            double fwdZ = Math.cos(initRad);
            double alongFwd = mc.thePlayer.motionX * fwdX + mc.thePlayer.motionZ * fwdZ;
            if (Math.abs(relYawDeg) >= 35.0f || alongFwd > 0.03) {
                projForward = 0.0f;
                projStrafe = 0.0f;
            }
        }

        float[] discrete = TellyUtils.snapToDiscreteWasd(projForward, projStrafe);
        e.setForward(discrete[0]);
        e.setStrafe(discrete[1]);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindForward.getKeyCode(), discrete[0] > 0.0f);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindBack.getKeyCode(), discrete[0] < 0.0f);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindLeft.getKeyCode(), discrete[1] > 0.0f);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindRight.getKeyCode(), discrete[1] < 0.0f);
    }

    private double computeRightOffset() {
        double initRad = Math.toRadians(initialYaw);
        double rightX = -Math.cos(initRad);
        double rightZ = -Math.sin(initRad);
        return (mc.thePlayer.posX - laneCenterX) * rightX + (mc.thePlayer.posZ - laneCenterZ) * rightZ;
    }

    // locks lane center onto isolated 1-wide bridge blocks without letting stray side placements hijack the lane
    private void snapIsolatedLaneCenter() {
        BlockPos under = new BlockPos(mc.thePlayer.posX, bridgeY, mc.thePlayer.posZ);
        if (mc.theWorld.getBlockState(under).getBlock() instanceof BlockAir) {
            return;
        }
        EnumFacing rightFace = EnumFacing.fromAngle(initialYaw).rotateY();
        boolean leftAir = mc.theWorld.getBlockState(under.offset(rightFace.getOpposite())).getBlock() instanceof BlockAir;
        boolean rightAir = mc.theWorld.getBlockState(under.offset(rightFace)).getBlock() instanceof BlockAir;
        if (leftAir && rightAir) {
            double initRad = Math.toRadians(initialYaw);
            double rightX = -Math.cos(initRad);
            double rightZ = -Math.sin(initRad);
            double shift = Math.abs(((under.getX() + 0.5) - laneCenterX) * rightX + ((under.getZ() + 0.5) - laneCenterZ) * rightZ);
            if (shift < 0.6) {
                laneCenterX = under.getX() + 0.5;
                laneCenterZ = under.getZ() + 0.5;
            }
        }
    }

    private ChainTarget resolveChainTarget() {
        BlockData tgt1 = TellyUtils.findChainBlock(initialYaw, bridgeY, 1, 1, 5, laneCenterX, laneCenterZ);
        BlockData tgt0 = TellyUtils.findChainBlock(initialYaw, bridgeY, 0, 0, 5, laneCenterX, laneCenterZ);
        boolean floorOnly = false;
        if (mc.thePlayer.motionY < -0.05 && mc.thePlayer.posY < bridgeY + 1.85 && tgt0 != null) {
            if (tgt1 == null || mc.thePlayer.posY + 0.55 < tgt1.pos.getY()) {
                floorOnly = true;
            } else {
                double initRad = Math.toRadians(initialYaw);
                double fwdX = -Math.sin(initRad);
                double fwdZ = Math.cos(initRad);
                double leadDelta = (tgt0.pos.getX() - tgt1.pos.getX()) * fwdX + (tgt0.pos.getZ() - tgt1.pos.getZ()) * fwdZ;
                if (leadDelta >= -0.05) {
                    floorOnly = true;
                }
            }
        }
        BlockData chosen = (floorOnly || tgt1 == null) ? tgt0 : tgt1;
        return new ChainTarget(chosen, floorOnly);
    }

    private void updateFollowPitch(long airMsNow, float dtSec) {
        ChainTarget target = resolveChainTarget();
        float frac = MathHelper.clamp_float((float) (airMsNow - 170L) / 240.0f, 0.0f, 1.0f);
        float sched = cycleOutStartPitch + (jumpStyle == JumpStyle.CLIMB ? 14.0f : 11.5f) * frac;
        float anchorP = sched;
        double behindDist = 0.0;
        double predBehind = 0.0;
        boolean allowUp = false;

        if (target.anchor != null) {
            double initRad = Math.toRadians(initialYaw);
            double fwdX = -Math.sin(initRad);
            double fwdZ = Math.cos(initRad);
            double backOffDeg = Math.abs(MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - (initialYaw + 180.0f)));
            double cosBack = Math.max(0.35, Math.cos(Math.toRadians(backOffDeg)));
            EnumFacing face = target.anchor.facing;
            double edgeX = target.anchor.pos.getX() + 0.5 + face.getFrontOffsetX() * 0.5;
            double edgeZ = target.anchor.pos.getZ() + 0.5 + face.getFrontOffsetZ() * 0.5;
            behindDist = (mc.thePlayer.posX - edgeX) * fwdX + (mc.thePlayer.posZ - edgeZ) * fwdZ;
            double predX = mc.thePlayer.posX + mc.thePlayer.motionX * 1.35;
            double predZ = mc.thePlayer.posZ + mc.thePlayer.motionZ * 1.35;
            predBehind = (predX - edgeX) * fwdX + (predZ - edgeZ) * fwdZ;
            double eyeY = mc.thePlayer.posY + mc.thePlayer.getEyeHeight();
            double predEyeY = eyeY + mc.thePlayer.motionY;

            // project horizontal distance along camera azimuth and keep aim inside [0.12..0.90] y of the side face
            if (behindDist > 0.025) {
                double effDist = behindDist / cosBack;
                double rawAim = Math.toDegrees(Math.atan2(eyeY - (target.anchor.pos.getY() + 0.56), effDist));
                double pitTop = Math.toDegrees(Math.atan2(Math.max(0.0, eyeY - (target.anchor.pos.getY() + 0.90)), effDist));
                double pitBot = Math.toDegrees(Math.atan2(Math.max(0.0, eyeY - (target.anchor.pos.getY() + 0.12)), effDist));
                float safeLo = Math.min(89.0f, (float) pitTop);
                float safeHi = Math.max(safeLo, Math.min(89.2f, (float) pitBot));
                anchorP = MathHelper.clamp_float((float) rawAim, safeLo, safeHi);
                if (followPitch > safeHi || mc.thePlayer.posY < target.anchor.pos.getY() + 1.65) {
                    allowUp = true;
                }
            } else if (predBehind > 0.025) {
                double effPredDist = predBehind / cosBack;
                double rawAim = Math.toDegrees(Math.atan2(predEyeY - (target.anchor.pos.getY() + 0.56), effPredDist));
                double pitTop = Math.toDegrees(Math.atan2(Math.max(0.0, predEyeY - (target.anchor.pos.getY() + 0.90)), effPredDist));
                double pitBot = Math.toDegrees(Math.atan2(Math.max(0.0, predEyeY - (target.anchor.pos.getY() + 0.12)), effPredDist));
                float safeLo = Math.min(89.0f, (float) pitTop);
                float safeHi = Math.max(safeLo, Math.min(89.2f, (float) pitBot));
                anchorP = MathHelper.clamp_float((float) rawAim, safeLo, safeHi);
                if (followPitch > safeHi || mc.thePlayer.posY < target.anchor.pos.getY() + 1.65) {
                    allowUp = true;
                }
            } else if (target.anchor.pos.getY() > bridgeY && airMsNow >= 210L) {
                anchorP = 79.0f;
            } else {
                anchorP = Math.max(sched, airMsNow >= 240L ? 73.5f : sched);
                if (airMsNow >= 240L && followPitch > anchorP + 1.5f) {
                    allowUp = true;
                }
            }
        }

        float targetP = MathHelper.clamp_float(anchorP, 54.0f, 89.2f);
        if (targetP > followPitch) {
            float maxRate = (target.anchor != null && (predBehind > 0.025 || behindDist > 0.025)) ? 340.0f : 200.0f;
            followPitch = Math.min(targetP, followPitch + maxRate * dtSec);
        } else if (allowUp) {
            float upRate = (behindDist > 0.025 && followPitch > targetP + 3.0f) ? 440.0f : 240.0f;
            followPitch = Math.max(targetP, followPitch - upRate * dtSec);
        }
    }

    private record ChainTarget(BlockData anchor, boolean floorOnly) {
    }

    // integrates gravity and drag forward up to 14 ticks, returning predicted landing tick or -1 if unsafe
    private int predictSafeLandingTicks() {
        double initRad = Math.toRadians(initialYaw);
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
            for (int ly = bridgeY + 1; ly >= bridgeY - 1; ly--) {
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
            if (sy < bridgeY - 1.5) {
                return -1;
            }
        }
        return -1;
    }

    private void tryPlace() {
        if (mc.thePlayer.getHeldItem() == null || !(mc.thePlayer.getHeldItem().getItem() instanceof ItemBlock)) {
            return;
        }
        if (mc.thePlayer.ticksExisted == lastPlaceTick) {
            return;
        }
        if (mc.entityRenderer != null) {
            mc.entityRenderer.getMouseOver(1.0f);
        }
        MovingObjectPosition mop = mc.objectMouseOver;
        if (mop == null || mop.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK || mop.hitVec == null) {
            return;
        }

        Vec3 eyes = mc.thePlayer.getPositionEyes(1.0f);
        if (eyes.distanceTo(mop.hitVec) > 4.25) {
            return;
        }

        BlockPos hitPos = mop.getBlockPos();
        EnumFacing face = mop.sideHit;
        if (face == EnumFacing.DOWN) {
            return;
        }

        BlockPos nb = hitPos.offset(face);
        if (!(mc.theWorld.getBlockState(nb).getBlock() instanceof BlockAir)) {
            return;
        }

        // guard against phantom clicks inside player hitbox so tick cooldown is never wasted
        boolean inBody = Math.abs((nb.getX() + 0.5) - mc.thePlayer.posX) < 0.78
                && Math.abs((nb.getZ() + 0.5) - mc.thePlayer.posZ) < 0.78
                && nb.getY() >= Math.floor(mc.thePlayer.posY)
                && nb.getY() <= Math.floor(mc.thePlayer.posY + 1.8);
        if (inBody) {
            return;
        }

        double initRad = Math.toRadians(initialYaw);
        double rightX = -Math.cos(initRad);
        double rightZ = -Math.sin(initRad);
        double rightOffset = computeRightOffset();
        double nbRightOffset = ((nb.getX() + 0.5) - laneCenterX) * rightX + ((nb.getZ() + 0.5) - laneCenterZ) * rightZ;
        double maxLat = Math.abs(rightOffset) > 0.35 ? 1.05 : 0.55;
        if (Math.abs(nbRightOffset) > maxLat) {
            return;
        }

        if (nb.getY() < bridgeY - 1 || nb.getY() > bridgeY + 1) {
            return;
        }

        boolean safeUp = face != EnumFacing.UP
                || nb.getY() <= bridgeY
                || (nb.getY() == bridgeY + 1 && placedUpThisAir == 0 && mc.thePlayer.posY >= bridgeY + 1.02);
        if (!safeUp) {
            return;
        }

        KeyBinding.onTick(mc.gameSettings.keyBindUseItem.getKeyCode());
        lastPlaceTick = mc.thePlayer.ticksExisted;
        placedThisAir++;
        if (nb.getY() > bridgeY) {
            placedUpThisAir++;
        }
    }

    private void updateRotationPhase(long now, long airMs, TellyConfig config) {
        int safeLandTicks = predictSafeLandingTicks();
        long returnMinMs = backStartThisJump ? 290L : 340L;
        long maxHoldMs = safeLandTicks > 0 ? 520L : 610L;
        boolean earlySafeReturn = safeLandTicks > 0 && ((safeLandTicks <= 4 && placedThisAir >= 1) || (safeLandTicks <= 5 && placedThisAir >= 2));
        boolean shouldReturn = mc.thePlayer.onGround || airMs >= maxHoldMs || (airMs >= returnMinMs && earlySafeReturn);
        if (shouldReturn) {
            if (outStartedThisJump) {
                startReturnArc(now);
            }
            return;
        }
        if (airMs < cycleTurnDelayMs) {
            return;
        }

        if (!outStartedThisJump) {
            returning = false;
            outStartedThisJump = true;
            arcStartMs = now;
            arcStartYaw = mc.thePlayer.rotationYaw;
            arcStartPitch = mc.thePlayer.rotationPitch;

            double initRad = Math.toRadians(initialYaw);
            double rightX = -Math.cos(initRad);
            double rightZ = -Math.sin(initRad);
            double rightOffset = (mc.thePlayer.posX - laneCenterX) * rightX + (mc.thePlayer.posZ - laneCenterZ) * rightZ;
            float centerBias = MathHelper.clamp_float((float) (rightOffset * 12.0), -4.5f, 4.5f);

            // choose turn sign from current excursion when already rotated so we never wrap across front
            float relFromCanonical = arcStartYaw - canonicalForwardYaw;
            float outSign = Math.abs(relFromCanonical) > 12.0f
                    ? (relFromCanonical >= 0.0f ? 1.0f : -1.0f)
                    : (cycleOutYawOffset >= 0.0f ? 1.0f : -1.0f);
            float aimYaw = canonicalForwardYaw + outSign * Math.abs(cycleOutYawOffset) + centerBias;

            arcTargetYaw = aimYaw;
            float deltaOut = aimYaw - arcStartYaw;
            float driftMag = Math.abs(cycleHoldYawDrift);
            cycleHoldYawDrift = deltaOut >= 0.0f ? driftMag : -driftMag;

            float effectiveSpeed = Math.max(1020.0f, Math.min(1340.0f, config.turnSpeed));
            long scaledOut = Math.round((1.334f * Math.abs(deltaOut) / effectiveSpeed) * 1000.0f);
            arcDurationMs = backStartThisJump
                    ? Math.max(110L, Math.min(170L, scaledOut))
                    : Math.max(135L, Math.min(cycleOutDurMs, Math.max(scaledOut, 135L)));

            arcTargetPitch = backStartThisJump
                    ? MathHelper.clamp_float(Math.max(arcStartPitch, 70.0f), 66.0f, 76.0f)
                    : cycleOutStartPitch;
            followPitch = arcTargetPitch;
        }
    }

    private void startReturnArc(long now) {
        if (returning) {
            return;
        }
        returning = true;
        arcStartMs = now;
        arcDurationMs = cycleBackDurMs;
        arcStartYaw = mc.thePlayer.rotationYaw;
        arcStartPitch = mc.thePlayer.rotationPitch;
        arcTargetYaw = canonicalForwardYaw + cycleLandYawOffset;
        arcTargetPitch = cycleLandPitch;
    }

    private void rollLandingVariance(TellyConfig config) {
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

    private void rollJumpVariance(TellyConfig config) {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        jumpStyle = pickJumpStyle(rng);
        prevJumpStyle = jumpStyle;

        float relSigned = MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - initialYaw);
        float yawErr = Math.abs(relSigned);
        backStartThisJump = yawErr > 115.0f;

        // freeze residual return arc targets on takeoff so delay frames never nudge opposite
        arcTargetYaw = mc.thePlayer.rotationYaw;
        arcTargetPitch = mc.thePlayer.rotationPitch;
        arcStartYaw = mc.thePlayer.rotationYaw;
        arcStartPitch = mc.thePlayer.rotationPitch;

        float effectiveSpeed = Math.max(1020.0f, Math.min(1320.0f, config.turnSpeed));
        float yawMag;
        long outDurMin;
        long outDurMax;
        float pitchBase;
        float pitchSpread = 2.5f * (0.35f + config.aimRelax);

        switch (jumpStyle) {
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

        // alternate turn direction ~72% of cycles when aligned, otherwise preserve current side
        float sign = yawErr > 12.0f
                ? (relSigned >= 0.0f ? 1.0f : -1.0f)
                : (rng.nextFloat() < 0.72f ? -lastOutSign : lastOutSign);
        lastOutSign = sign;
        cycleOutYawOffset = sign * yawMag;
        cycleOutStartPitch = MathHelper.clamp_float(pitchBase + (rng.nextFloat() - 0.5f) * 2.0f * pitchSpread, 55.0f, 69.5f);
        outStartedThisJump = false;
    }

    private JumpStyle pickJumpStyle(ThreadLocalRandom rng) {
        for (int attempt = 0; attempt < 3; attempt++) {
            float r = rng.nextFloat();
            JumpStyle chosen;
            if (r < 0.34f) {
                chosen = JumpStyle.FLUID;
            } else if (r < 0.56f) {
                chosen = JumpStyle.DELAYED_TURN;
            } else if (r < 0.76f) {
                chosen = JumpStyle.OBLIQUE;
            } else if (r < 0.90f) {
                chosen = JumpStyle.CLIMB;
            } else {
                chosen = JumpStyle.QUICK_SNAP;
            }
            if (chosen != prevJumpStyle || attempt == 2) {
                return chosen;
            }
        }
        return JumpStyle.FLUID;
    }
}
