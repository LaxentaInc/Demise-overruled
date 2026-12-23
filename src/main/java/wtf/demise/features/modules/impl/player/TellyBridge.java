package wtf.demise.features.modules.impl.player;

import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.block.BlockAir;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import org.lwjglx.input.Keyboard;
import org.lwjglx.input.Mouse;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.misc.TickEvent;
import wtf.demise.events.impl.player.MoveInputEvent;
import wtf.demise.events.impl.player.UpdateEvent;
import wtf.demise.events.impl.render.Render3DEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.SliderValue;

@ModuleInfo(name = "TellyBridge", description = "100% physical screen/input Telly bridging activated by holding LMB + RMB.")
public class TellyBridge extends Module {
    private final BoolValue requireBothMouse = new BoolValue("Hold LMB+RMB", true, this);
    private final SliderValue turnSpeed = new SliderValue("Turn speed", 1650, 400, 2200, 25, this);
    private final SliderValue edgeThreshold = new SliderValue("Jump edge", 0.20f, 0.08f, 0.35f, 0.01f, this);
    private final SliderValue aimRelax = new SliderValue("Aim relax", 0.45f, 0.0f, 0.85f, 0.05f, this);
    private final SliderValue landPauseMs = new SliderValue("Land pause ms", 95, 0, 220, 5, this);

    private boolean active = false;
    private boolean wasOnGround = true;
    private float initialYaw = 0.0f;
    private float targetYaw = 0.0f;
    private float targetPitch = 22.0f;
    private int turnSign = 1;
    private boolean returningForward = false;
    private float velYaw = 0.0f;
    private float velPitch = 0.0f;
    private float remYaw = 0.0f;
    private float remPitch = 0.0f;
    private int bridgeY = 0;
    private long jumpStartMs = 0L;
    private long landStartMs = 0L;
    private long lastFrameMs = 0L;
    private int lastPlaceTick = -1;
    private long lastMouseActiveMs = 0L;

    // per-cycle and per-block humanization state
    private long cycleTurnDelayMs = 55L;
    private long cycleLandPauseMs = 60L;
    private float cycleBackDeltaBias = 14.0f;
    private float cycleLandYawOffset = 0.0f;
    private float cycleLandPitch = 22.0f;
    private double faceTriU = 0.5;
    private double faceTriV = 0.6;
    private BlockPos lastAimPos = null;
    private boolean cycleStepUp = false;
    private int airBlocksPlaced = 0;

    public boolean isActive() {
        return isEnabled() && active;
    }

    @Override
    public void onEnable() {
        active = false;
        lastFrameMs = System.currentTimeMillis();
        if (!requireBothMouse.get() && mc.thePlayer != null) {
            activateBridge();
        }
    }

    @Override
    public void onDisable() {
        deactivateBridge();
    }

    private void activateBridge() {
        if (mc.thePlayer == null) {
            return;
        }
        active = true;
        wasOnGround = mc.thePlayer.onGround;
        long now = System.currentTimeMillis();
        jumpStartMs = now;
        landStartMs = now;
        // preserve the player's actual starting yaw instead of snapping to a 90-degree cardinal rail
        initialYaw = mc.thePlayer.rotationYaw;
        // lock one turn side per bridge session so outbound and return swings never wrap 360
        turnSign = 1;
        returningForward = true;
        velYaw = 0.0f;
        velPitch = 0.0f;
        remYaw = 0.0f;
        remPitch = 0.0f;
        bridgeY = (int) Math.floor(mc.thePlayer.posY - 1.0);
        rollLandingVariance();
        rollJumpVariance();
        targetYaw = initialYaw + cycleLandYawOffset;
        targetPitch = cycleLandPitch;
        lastAimPos = null;
        lastFrameMs = now;
    }

    private void deactivateBridge() {
        active = false;
        if (mc.gameSettings == null) {
            return;
        }
        // restore all physical keybinds to real keyboard/mouse state
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindForward.getKeyCode(), Keyboard.isKeyDown(mc.gameSettings.keyBindForward.getKeyCode()));
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindBack.getKeyCode(), Keyboard.isKeyDown(mc.gameSettings.keyBindBack.getKeyCode()));
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindLeft.getKeyCode(), Keyboard.isKeyDown(mc.gameSettings.keyBindLeft.getKeyCode()));
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindRight.getKeyCode(), Keyboard.isKeyDown(mc.gameSettings.keyBindRight.getKeyCode()));
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindJump.getKeyCode(), Keyboard.isKeyDown(mc.gameSettings.keyBindJump.getKeyCode()));
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindSprint.getKeyCode(), Keyboard.isKeyDown(mc.gameSettings.keyBindSprint.getKeyCode()));
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindSneak.getKeyCode(), Keyboard.isKeyDown(mc.gameSettings.keyBindSneak.getKeyCode()));
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindUseItem.getKeyCode(), Mouse.isButtonDown(1));
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindAttack.getKeyCode(), Mouse.isButtonDown(0));
    }

    // moves the physical screen camera toward targetYaw/targetPitch quantized to minecraft mouse sensitivity gcd
    @EventTarget
    public void onRender3D(Render3DEvent e) {
        if (mc.thePlayer == null || mc.theWorld == null || mc.currentScreen != null) {
            return;
        }

        long now = System.currentTimeMillis();
        boolean lmb = Mouse.isButtonDown(0);
        boolean rmb = Mouse.isButtonDown(1);
        boolean bothHeld = !requireBothMouse.get() || (lmb && rmb);
        if (lmb || rmb) {
            lastMouseActiveMs = now;
        }

        if (bothHeld && !active) {
            activateBridge();
        } else if (active && requireBothMouse.get() && !lmb && !rmb && (now - lastMouseActiveMs >= 140L)) {
            // 140ms debounce prevents autoclicker pulses from resetting initialYaw mid-air
            deactivateBridge();
            return;
        }

        if (!active) {
            return;
        }

        float dtSec = Math.min(0.05f, Math.max(0.001f, (now - lastFrameMs) / 1000.0f));
        lastFrameMs = now;

        // sync jumpStartMs on the first airborne frame so render3d never treats takeoff as a 500ms-old landing return
        if (wasOnGround && !mc.thePlayer.onGround) {
            jumpStartMs = now;
            rollJumpVariance();
            wasOnGround = false;
        }

        // update targetYaw/targetPitch at frame rate so fast air motion never aims at a 50ms-stale pitch
        long airMs = mc.thePlayer.onGround ? 0L : (now - jumpStartMs);
        boolean landingSolid = !(mc.theWorld.getBlockState(new BlockPos(mc.thePlayer.posX, bridgeY, mc.thePlayer.posZ)).getBlock() instanceof BlockAir);
        updateTargetAngles(airMs, landingSolid);

        // use continuous unwrapped yaw difference from initialYaw so 180+ deg aims never clamp to the right corner or wrap 360
        float yawDiff = targetYaw - mc.thePlayer.rotationYaw;
        if (Math.abs(yawDiff) > 260.0f) {
            yawDiff = MathHelper.wrapAngleTo180_float(yawDiff);
        }
        float pitchDiff = targetPitch - mc.thePlayer.rotationPitch;

        // smooth angular velocity interpolation produces an s-curve acceleration and ease-out without jagged frame jitter
        boolean airOutbound = !mc.thePlayer.onGround && !returningForward;
        float speedScale = (float) turnSpeed.get() / 1650.0f;
        float maxVelYaw = (airOutbound ? 2100.0f : 4200.0f) * speedScale;
        float maxVelPitch = (airOutbound ? 1050.0f : 2400.0f) * speedScale;
        float accelRate = airOutbound ? 28.0f : 45.0f;
        float decelWindow = airOutbound ? 0.045f : 0.032f;

        float desiredVelYaw = MathHelper.clamp_float(yawDiff / decelWindow, -maxVelYaw, maxVelYaw);
        float desiredVelPitch = MathHelper.clamp_float(pitchDiff / decelWindow, -maxVelPitch, maxVelPitch);
        float alpha = 1.0f - (float) Math.exp(-dtSec * accelRate);
        velYaw += (desiredVelYaw - velYaw) * alpha;
        velPitch += (desiredVelPitch - velPitch) * alpha;

        remYaw += velYaw * dtSec;
        remPitch += velPitch * dtSec;
        float stepYaw = remYaw;
        float stepPitch = remPitch;

        // quantize rotation steps to minecraft's mouse sensitivity gcd while carrying sub-gcd remainder smoothly
        float sens = mc.gameSettings.mouseSensitivity * 0.6f + 0.2f;
        float gcd = sens * sens * sens * 8.0f * 0.15f;
        if (gcd > 0.0f) {
            stepYaw = Math.round(remYaw / gcd) * gcd;
            stepPitch = Math.round(remPitch / gcd) * gcd;
        }
        remYaw -= stepYaw;
        remPitch -= stepPitch;

        mc.thePlayer.rotationYaw += stepYaw;
        mc.thePlayer.rotationPitch = MathHelper.clamp_float(mc.thePlayer.rotationPitch + stepPitch, -90.0f, 90.0f);
    }

    // queue block placement in TickEvent so it runs through vanilla runTick input handling just like a real mouse click
    @EventTarget
    public void onTick(TickEvent e) {
        if (!active || mc.thePlayer == null || mc.theWorld == null || mc.currentScreen != null) {
            return;
        }
        if (mc.thePlayer.onGround || mc.thePlayer.ticksExisted == lastPlaceTick) {
            return;
        }
        long airMs = System.currentTimeMillis() - jumpStartMs;
        if (airMs < 100L || airMs >= 620L) {
            return;
        }
        BlockData targetBlock = findChainBlock();
        if (targetBlock != null) {
            tryPhysicalPlace(targetBlock);
        }
    }

    @EventTarget
    public void onUpdate(UpdateEvent e) {
        if (mc.thePlayer == null || mc.theWorld == null || mc.currentScreen != null) {
            return;
        }
        if (!active) {
            return;
        }

        KeyBinding.setKeyBindState(mc.gameSettings.keyBindAttack.getKeyCode(), false);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindUseItem.getKeyCode(), false);

        int blockSlot = getBlockSlot();
        if (blockSlot != -1) {
            mc.thePlayer.inventory.currentItem = blockSlot;
        }

        boolean onGround = mc.thePlayer.onGround;
        long now = System.currentTimeMillis();
        if (wasOnGround && !onGround) {
            jumpStartMs = now;
            rollJumpVariance();
        } else if (!wasOnGround && onGround) {
            landStartMs = now;
            rollLandingVariance();
        }
        wasOnGround = onGround;
        long airMs = onGround ? 0L : (now - jumpStartMs);

        if (onGround) {
            bridgeY = (int) Math.floor(mc.thePlayer.posY - 1.0);
        }

        float yawErr = Math.abs(MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - initialYaw));
        boolean jumpNow = false;
        boolean pauseAtEdge = false;
        if (onGround) {
            double sinYaw = Math.sin(Math.toRadians(initialYaw));
            double cosYaw = Math.cos(Math.toRadians(initialYaw));
            double aheadX = mc.thePlayer.posX - sinYaw * edgeThreshold.get();
            double aheadZ = mc.thePlayer.posZ + cosYaw * edgeThreshold.get();
            double tightX = mc.thePlayer.posX - sinYaw * 0.10;
            double tightZ = mc.thePlayer.posZ + cosYaw * 0.10;
            boolean edgeAir = mc.theWorld.getBlockState(new BlockPos(aheadX, bridgeY, aheadZ)).getBlock() instanceof BlockAir;
            boolean tightEdgeAir = mc.theWorld.getBlockState(new BlockPos(tightX, bridgeY, tightZ)).getBlock() instanceof BlockAir;
            boolean pauseDone = (now - landStartMs) >= cycleLandPauseMs;

            if (tightEdgeAir && yawErr < 55.0f) {
                // emergency edge jump so we never walk off un-jumped
                jumpNow = true;
            } else if (edgeAir) {
                if (pauseDone && yawErr < 20.0f) {
                    jumpNow = true;
                } else {
                    pauseAtEdge = true;
                }
            }
        }

        boolean moveForwardKey = yawErr < 75.0f;
        boolean holdLeftStrafe = !onGround;
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindSprint.getKeyCode(), yawErr < 25.0f && !pauseAtEdge);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindSneak.getKeyCode(), pauseAtEdge || Keyboard.isKeyDown(mc.gameSettings.keyBindSneak.getKeyCode()));
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindForward.getKeyCode(), moveForwardKey);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindBack.getKeyCode(), !moveForwardKey);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindLeft.getKeyCode(), holdLeftStrafe);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindJump.getKeyCode(), jumpNow);

        boolean landingSolid = !(mc.theWorld.getBlockState(new BlockPos(mc.thePlayer.posX, bridgeY, mc.thePlayer.posZ)).getBlock() instanceof BlockAir);
        updateTargetAngles(airMs, landingSolid);
    }

    @EventTarget
    public void onMoveInput(MoveInputEvent e) {
        if (!active || mc.thePlayer == null) {
            return;
        }

        // project movement vector along initialYaw and gently center onto the parent block on ground to counter air strafe drift
        double yawRad = Math.toRadians(initialYaw);
        double fwdX = -Math.sin(yawRad);
        double fwdZ = Math.cos(yawRad);
        double rightX = -fwdZ;
        double rightZ = fwdX;

        double relYawRad = Math.toRadians(MathHelper.wrapAngleTo180_float(initialYaw - mc.thePlayer.rotationYaw));
        float projForward = (float) Math.cos(relYawRad);
        float projStrafe = (float) -Math.sin(relYawRad);

        // gently pull lateral drift back toward the parent block centerline on ground without slowing mid-air jumps
        if (mc.thePlayer.onGround) {
            double cx = Math.floor(mc.thePlayer.posX) + 0.5;
            double cz = Math.floor(mc.thePlayer.posZ) + 0.5;
            double latErr = (mc.thePlayer.posX - cx) * rightX + (mc.thePlayer.posZ - cz) * rightZ;
            if (Math.abs(latErr) > 0.06) {
                float centerPull = MathHelper.clamp_float((float) (-latErr * 1.5), -0.45f, 0.45f);
                double rotRad = Math.toRadians(mc.thePlayer.rotationYaw);
                double lookFwdX = -Math.sin(rotRad);
                double lookFwdZ = Math.cos(rotRad);
                double lookRightX = -lookFwdZ;
                double lookRightZ = lookFwdX;
                projForward += (float) ((rightX * lookFwdX + rightZ * lookFwdZ) * centerPull);
                projStrafe -= (float) ((rightX * lookRightX + rightZ * lookRightZ) * centerPull);
            }
        }

        float peak = Math.max(Math.abs(projForward), Math.abs(projStrafe));
        if (peak > 0.001f) {
            projForward /= peak;
            projStrafe /= peak;
        }

        // if still turning sharply on ground at the edge, apply counter-brake so residual momentum never walks off
        float yawErr = Math.abs(MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - initialYaw));
        if (mc.thePlayer.onGround && yawErr >= 20.0f) {
            e.setForward(MathHelper.clamp_float(-projForward, -1.0f, 1.0f));
            e.setStrafe(MathHelper.clamp_float(-projStrafe, -1.0f, 1.0f));
            return;
        }

        e.setForward(MathHelper.clamp_float(projForward, -1.0f, 1.0f));
        e.setStrafe(MathHelper.clamp_float(projStrafe, -1.0f, 1.0f));
    }

    // finds the next solid block face at bridgeY, or steps up 1 block on step-up cycles for vertical variance
    private BlockData findChainBlock() {
        EnumFacing moveFacing = EnumFacing.fromAngle(initialYaw);
        EnumFacing backFacing = moveFacing.getOpposite();
        BlockPos playerFootPlane = new BlockPos(mc.thePlayer.posX, bridgeY, mc.thePlayer.posZ);

        // on step-up cycles, finish horizontal landing blocks first (3+) then place on top at or ahead of feet
        if (cycleStepUp && airBlocksPlaced >= 3 && mc.thePlayer.posY >= bridgeY + 1.08) {
            for (int i = -1; i <= 0; i++) {
                BlockPos topTarget = playerFootPlane.offset(backFacing, i);
                BlockPos aboveTop = topTarget.up();
                if (!(mc.theWorld.getBlockState(topTarget).getBlock() instanceof BlockAir)
                        && mc.theWorld.getBlockState(aboveTop).getBlock() instanceof BlockAir) {
                    return new BlockData(topTarget, EnumFacing.UP);
                }
            }
        }

        // scan from 2 blocks ahead back to 3 blocks behind at bridgeY so we never lose the 3rd/4th block
        for (int i = -2; i <= 3; i++) {
            BlockPos candidateAir = playerFootPlane.offset(backFacing, i);
            BlockPos anchorSolid = candidateAir.offset(backFacing);
            if (mc.theWorld.getBlockState(candidateAir).getBlock() instanceof BlockAir
                    && !(mc.theWorld.getBlockState(anchorSolid).getBlock() instanceof BlockAir)) {
                return new BlockData(anchorSolid, moveFacing);
            }
        }
        return null;
    }

    private void tryPhysicalPlace(BlockData targetBlock) {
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
        if (mop == null || mop.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK) {
            return;
        }
        BlockPos hitPos = mop.getBlockPos();
        // accept the primary chain face or any safe side/top face that cannot wall-block our feet
        boolean matchesTarget = hitPos.equals(targetBlock.pos) && mop.sideHit == targetBlock.facing;
        boolean safeUp = mop.sideHit != EnumFacing.UP || hitPos.getY() < bridgeY || mc.thePlayer.posY >= bridgeY + 1.05;
        boolean safeExtraFace = hitPos.getY() <= bridgeY && mop.sideHit != EnumFacing.DOWN && safeUp && hitPos.distanceSq(targetBlock.pos) <= 2.5;
        if (matchesTarget || safeExtraFace) {
            // queue a real pressTime click into vanilla runTick instead of calling rightClickMouse outside the tick input phase
            KeyBinding.onTick(mc.gameSettings.keyBindUseItem.getKeyCode());
            lastPlaceTick = mc.thePlayer.ticksExisted;
            airBlocksPlaced++;
            // apply tiny micro-drift inside the triangle instead of jumping across the face between every block
            ThreadLocalRandom rng = ThreadLocalRandom.current();
            faceTriU = MathHelper.clamp_double(faceTriU + (rng.nextDouble() - 0.5) * 0.06, 0.14, 0.86);
            faceTriV = MathHelper.clamp_double(faceTriV + (rng.nextDouble() - 0.5) * 0.06, 0.28, 0.88);
        }
    }

    // updates targetYaw/targetPitch using per-cycle random delays and a triangular face comfort zone
    private void updateTargetAngles(long airMs, boolean landingSolid) {
        long returnThreshold = (cycleStepUp && airBlocksPlaced < 3) ? 510L : 460L;
        if (mc.thePlayer.onGround || (airMs >= returnThreshold && landingSolid) || airMs >= 620L) {
            returningForward = true;
            targetYaw = initialYaw + cycleLandYawOffset;
            targetPitch = cycleLandPitch;
            return;
        }

        returningForward = false;
        if (airMs < cycleTurnDelayMs) {
            // human takeoff dwell before snapping back toward the bridge
            targetYaw = mc.thePlayer.rotationYaw;
            targetPitch = mc.thePlayer.rotationPitch;
            return;
        }

        if (airMs < cycleTurnDelayMs + 55L) {
            targetYaw = initialYaw + turnSign * (132.0f + cycleBackDeltaBias * 0.45f);
            targetPitch = 66.0f;
            return;
        }

        BlockData aimBlock = findChainBlock();
        if (aimBlock != null) {
            lastAimPos = aimBlock.pos;
            Vec3 hitVec = getTriangleFacePoint(aimBlock.pos, aimBlock.facing);
            float[] rots = getRotationsTo(hitVec);
            // keep outbound yaw on the turnSign side up to 205deg so left-strafe drift can aim past 180 without hitting the right corner
            float rawOffset = MathHelper.wrapAngleTo180_float(rots[0] - initialYaw);
            float signedOffset = rawOffset * turnSign;
            if (signedOffset < -90.0f) {
                signedOffset += 360.0f;
            }
            float clampedOffset = MathHelper.clamp_float(signedOffset, 122.0f, 205.0f);
            targetYaw = initialYaw + turnSign * clampedOffset;
            float maxPitch = aimBlock.facing == EnumFacing.UP ? 86.5f : 82.0f;
            targetPitch = MathHelper.clamp_float(rots[1], 45.0f, maxPitch);
        } else {
            targetYaw = initialYaw + turnSign * (158.0f - cycleBackDeltaBias * 0.35f);
            targetPitch = 72.0f;
        }
    }

    private void rollLandingVariance() {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        int maxPause = Math.round(landPauseMs.get());
        if (maxPause <= 0) {
            cycleLandPauseMs = 0L;
        } else {
            int minPause = Math.max(20, maxPause / 4);
            cycleLandPauseMs = rng.nextInt(minPause, maxPause + 1);
        }
        cycleLandYawOffset = (rng.nextFloat() - 0.5f) * 6.0f;
        cycleLandPitch = 18.5f + rng.nextFloat() * 9.5f;
    }

    private void rollJumpVariance() {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        cycleTurnDelayMs = rng.nextLong(35L, 95L);
        cycleBackDeltaBias = 6.0f + rng.nextFloat() * 18.0f;
        cycleStepUp = rng.nextFloat() < 0.10f;
        airBlocksPlaced = 0;
        pickTrianglePoint();
    }

    // samples (u, v) inside a safe upside-down triangle on the block face: wider near top edge, narrower near bottom
    private void pickTrianglePoint() {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        float relax = aimRelax.get();
        if (relax <= 0.01f) {
            faceTriU = 0.5;
            faceTriV = 0.55;
            return;
        }
        double v = 0.34 + rng.nextDouble() * 0.52;
        double normHeight = (v - 0.34) / 0.52;
        double halfWidth = relax * (0.14 + 0.34 * normHeight);
        double u = 0.5 + (rng.nextDouble() * 2.0 - 1.0) * halfWidth;
        faceTriU = MathHelper.clamp_double(u, 0.14, 0.86);
        faceTriV = MathHelper.clamp_double(v, 0.28, 0.88);
    }

    private Vec3 getTriangleFacePoint(BlockPos pos, EnumFacing face) {
        double x = pos.getX() + 0.5;
        double y = pos.getY() + 0.5;
        double z = pos.getZ() + 0.5;
        switch (face) {
            case NORTH:
                return new Vec3(pos.getX() + faceTriU, pos.getY() + faceTriV, pos.getZ());
            case SOUTH:
                return new Vec3(pos.getX() + faceTriU, pos.getY() + faceTriV, pos.getZ() + 1.0);
            case WEST:
                return new Vec3(pos.getX(), pos.getY() + faceTriV, pos.getZ() + faceTriU);
            case EAST:
                return new Vec3(pos.getX() + 1.0, pos.getY() + faceTriV, pos.getZ() + faceTriU);
            case UP:
                return new Vec3(pos.getX() + faceTriU, pos.getY() + 1.0, pos.getZ() + faceTriV);
            default:
                return new Vec3(x + face.getFrontOffsetX() * 0.5, y + face.getFrontOffsetY() * 0.5, z + face.getFrontOffsetZ() * 0.5);
        }
    }

    private float[] getRotationsTo(Vec3 target) {
        double dx = target.xCoord - mc.thePlayer.posX;
        double dy = target.yCoord - (mc.thePlayer.posY + mc.thePlayer.getEyeHeight());
        double dz = target.zCoord - mc.thePlayer.posZ;
        double horiz = Math.hypot(dx, dz);
        float yaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
        float pitch = (float) -Math.toDegrees(Math.atan2(dy, horiz));
        return new float[]{yaw, MathHelper.clamp_float(pitch, -90.0f, 90.0f)};
    }

    private int getBlockSlot() {
        for (int i = 0; i < 9; i++) {
            ItemStack stack = mc.thePlayer.inventory.getStackInSlot(i);
            if (stack != null && stack.getItem() instanceof ItemBlock && stack.stackSize > 0) {
                return i;
            }
        }
        return -1;
    }

    private static final class BlockData {
        final BlockPos pos;
        final EnumFacing facing;

        BlockData(BlockPos pos, EnumFacing facing) {
            this.pos = pos;
            this.facing = facing;
        }
    }
}
