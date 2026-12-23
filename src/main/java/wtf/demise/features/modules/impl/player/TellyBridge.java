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
    private int bridgeY = 0;
    private long jumpStartMs = 0L;
    private long landStartMs = 0L;
    private long lastFrameMs = 0L;
    private int lastPlaceTick = -1;
    private long lastMouseActiveMs = 0L;

    // per-cycle and per-block humanization state
    private long cycleTurnDelayMs = 55L;
    private long cycleLandPauseMs = 60L;
    private float cycleBackDeltaBias = -18.0f;
    private float cycleLandYawOffset = 0.0f;
    private float cycleLandPitch = 22.0f;
    private double faceTriU = 0.5;
    private double faceTriV = 0.6;
    private BlockPos lastAimPos = null;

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

        // update targetYaw/targetPitch at frame rate so fast air motion never aims at a 50ms-stale pitch
        long airMs = mc.thePlayer.onGround ? 0L : (now - jumpStartMs);
        boolean landingSolid = !(mc.theWorld.getBlockState(new BlockPos(mc.thePlayer.posX, bridgeY, mc.thePlayer.posZ)).getBlock() instanceof BlockAir);
        updateTargetAngles(airMs, landingSolid);

        // eased proportional mouse curve avoids constant 45deg/tick staircase snaps while keeping fast initial flicks
        float groundMult = mc.thePlayer.onGround ? 2.8f : 1.0f;
        float yawDiff = MathHelper.wrapAngleTo180_float(targetYaw - mc.thePlayer.rotationYaw);
        float pitchDiff = targetPitch - mc.thePlayer.rotationPitch;
        float totalDiff = (float) Math.hypot(yawDiff, pitchDiff);
        float easeScale = MathHelper.clamp_float(totalDiff / 45.0f, 0.30f, 1.45f);
        float jitter = totalDiff > 6.0f ? (1.0f + (ThreadLocalRandom.current().nextFloat() - 0.5f) * 0.16f) : 1.0f;
        float maxStep = (float) turnSpeed.get() * groundMult * easeScale * jitter * dtSec;

        float stepYaw = MathHelper.clamp_float(yawDiff, -maxStep, maxStep);
        float stepPitch = MathHelper.clamp_float(pitchDiff, -maxStep, maxStep);

        float sens = mc.gameSettings.mouseSensitivity * 0.6f + 0.2f;
        float gcd = sens * sens * sens * 8.0f * 0.15f;
        if (gcd > 0.0f) {
            stepYaw = Math.round(stepYaw / gcd) * gcd;
            stepPitch = Math.round(stepPitch / gcd) * gcd;
        }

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
                // emergency edge jump so we never walk off un-jumped like cycle 19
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

        // project movement vector along initialYaw without any centerline rail pull so lateral drift stays natural
        double relYawRad = Math.toRadians(MathHelper.wrapAngleTo180_float(initialYaw - mc.thePlayer.rotationYaw));
        float projForward = (float) Math.cos(relYawRad);
        float projStrafe = (float) -Math.sin(relYawRad);
        float peak = Math.max(Math.abs(projForward), Math.abs(projStrafe));
        if (peak > 0.001f) {
            projForward /= peak;
            projStrafe /= peak;
        }

        // if still turning sharply on ground at the edge, apply counter-brake so residual momentum never walks off
        float yawErr = Math.abs(MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - initialYaw));
        float outFwd = projForward;
        float outStr = projStrafe;
        if (mc.thePlayer.onGround && yawErr >= 20.0f) {
            outFwd = -projForward;
            outStr = -projStrafe;
        }

        // quantize movement inputs to legal discrete {-1, 0, 1} wasd vectors so simulation anticheats never freeze us
        float[] discrete = snapToDiscreteWasd(outFwd, outStr);
        e.setForward(discrete[0]);
        e.setStrafe(discrete[1]);
    }

    // picks the legal keyboard direction in {-1, 0, 1} x {-1, 0, 1} closest in angle to the desired movement vector
    private float[] snapToDiscreteWasd(float forward, float strafe) {
        double mag = Math.hypot(forward, strafe);
        if (mag < 0.05) {
            return new float[]{0.0f, 0.0f};
        }
        double dirX = forward / mag;
        double dirZ = strafe / mag;
        float bestF = 0.0f;
        float bestS = 0.0f;
        double bestDot = -2.0;
        for (int f = -1; f <= 1; f++) {
            for (int s = -1; s <= 1; s++) {
                if (f == 0 && s == 0) {
                    continue;
                }
                double cm = Math.hypot(f, s);
                double dot = (f / cm) * dirX + (s / cm) * dirZ;
                if (dot > bestDot) {
                    bestDot = dot;
                    bestF = f;
                    bestS = s;
                }
            }
        }
        return new float[]{bestF, bestS};
    }

    // finds the next solid block face at bridgeY along initialYaw so placed blocks chain through the 4th block
    private BlockData findChainBlock() {
        EnumFacing moveFacing = EnumFacing.fromAngle(initialYaw);
        EnumFacing backFacing = moveFacing.getOpposite();
        BlockPos playerFootPlane = new BlockPos(mc.thePlayer.posX, bridgeY, mc.thePlayer.posZ);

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
            // pick a fresh spot inside the triangular zone for the next block
            pickTrianglePoint();
        }
    }

    // updates targetYaw/targetPitch using per-cycle random delays and a triangular face comfort zone
    private void updateTargetAngles(long airMs, boolean landingSolid) {
        if (mc.thePlayer.onGround || (airMs >= 460L && landingSolid) || airMs >= 620L) {
            targetYaw = initialYaw + cycleLandYawOffset;
            targetPitch = cycleLandPitch;
            return;
        }

        if (airMs < cycleTurnDelayMs) {
            // human takeoff dwell before snapping back toward the bridge
            targetYaw = mc.thePlayer.rotationYaw;
            targetPitch = mc.thePlayer.rotationPitch;
            return;
        }

        if (airMs < cycleTurnDelayMs + 55L) {
            targetYaw = initialYaw + 135.0f + cycleBackDeltaBias * 0.35f;
            targetPitch = 66.0f;
            return;
        }

        BlockData aimBlock = findChainBlock();
        if (aimBlock != null) {
            if (lastAimPos == null || !lastAimPos.equals(aimBlock.pos)) {
                lastAimPos = aimBlock.pos;
                pickTrianglePoint();
            }
            Vec3 hitVec = getTriangleFacePoint(aimBlock.pos, aimBlock.facing);
            float[] rots = getRotationsTo(hitVec);
            float backYaw = initialYaw + 180.0f;
            float backDelta = MathHelper.wrapAngleTo180_float(rots[0] - backYaw);
            // allow natural off-axis yaw bias within a safe [-42, +22] cone instead of always hugging -1.5deg
            float desired = MathHelper.clamp_float(backDelta + cycleBackDeltaBias * 0.25f, -42.0f, 22.0f);
            targetYaw = backYaw + desired;
            targetPitch = MathHelper.clamp_float(rots[1], 45.0f, 82.0f);
        } else {
            targetYaw = initialYaw + 160.0f + cycleBackDeltaBias * 0.4f;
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
        cycleLandYawOffset = (rng.nextFloat() - 0.5f) * 9.0f;
        cycleLandPitch = 18.5f + rng.nextFloat() * 9.5f;
    }

    private void rollJumpVariance() {
        ThreadLocalRandom rng = ThreadLocalRandom.current();
        cycleTurnDelayMs = rng.nextLong(35L, 95L);
        float mag = 8.0f + rng.nextFloat() * 22.0f;
        cycleBackDeltaBias = rng.nextBoolean() ? -mag : mag;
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

    public String getActiveProfileName() {
        // TODO Auto-generated method stub
        throw new UnsupportedOperationException("Unimplemented method 'getActiveProfileName'");
    }
}