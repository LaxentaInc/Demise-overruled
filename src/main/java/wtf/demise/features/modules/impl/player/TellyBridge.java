package wtf.demise.features.modules.impl.player;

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

    private boolean active = false;
    private boolean wasOnGround = true;
    private float initialYaw = 0.0f;
    private float targetYaw = 0.0f;
    private float targetPitch = 22.0f;
    private double anchorX = 0.0;
    private double anchorZ = 0.0;
    private int bridgeY = 0;
    private long jumpStartMs = 0L;
    private long lastFrameMs = 0L;
    private int lastPlaceTick = -1;
    private long lastMouseActiveMs = 0L;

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
        jumpStartMs = System.currentTimeMillis();
        // lock onto nearest 90-degree cardinal direction and centerline of the starting block
        initialYaw = Math.round(mc.thePlayer.rotationYaw / 90.0f) * 90.0f;
        anchorX = Math.floor(mc.thePlayer.posX) + 0.5;
        anchorZ = Math.floor(mc.thePlayer.posZ) + 0.5;
        bridgeY = (int) Math.floor(mc.thePlayer.posY - 1.0);
        targetYaw = initialYaw;
        targetPitch = 22.0f;
        lastFrameMs = System.currentTimeMillis();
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
        if (mc.thePlayer.onGround || (airMs >= 460L && landingSolid) || airMs >= 620L) {
            targetYaw = initialYaw;
            targetPitch = 22.0f;
        } else if (airMs < 75L) {
            targetYaw = initialYaw + 135.0f;
            targetPitch = 70.0f;
        } else {
            BlockData aimBlock = findChainBlock();
            if (aimBlock != null) {
                Vec3 hitVec = getFaceCenter(aimBlock.pos, aimBlock.facing);
                float[] rots = getRotationsTo(hitVec);
                float backYaw = initialYaw + 180.0f;
                float backDelta = MathHelper.wrapAngleTo180_float(rots[0] - backYaw);
                targetYaw = backYaw + MathHelper.clamp_float(backDelta, -45.0f, -1.5f);
                targetPitch = MathHelper.clamp_float(rots[1], 45.0f, 84.0f);
            } else {
                targetYaw = initialYaw + 160.0f;
                targetPitch = 76.0f;
            }
        }

        // turnSpeed is in degrees/sec (~1650 deg/s in air, 3.4x on ground so camera aligns to initialYaw in <1 tick)
        float groundMult = mc.thePlayer.onGround ? 3.4f : 1.0f;
        float maxStep = (float) turnSpeed.get() * groundMult * dtSec;
        float yawDiff = MathHelper.wrapAngleTo180_float(targetYaw - mc.thePlayer.rotationYaw);
        float pitchDiff = targetPitch - mc.thePlayer.rotationPitch;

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
        }
        wasOnGround = onGround;
        long airMs = onGround ? 0L : (now - jumpStartMs);

        if (onGround) {
            bridgeY = (int) Math.floor(mc.thePlayer.posY - 1.0);
        }

        // gate sprint-jump on yawErr < 12deg so EntityPlayerSP.jump() never fires its 0.2 boost sideways at -47deg
        float yawErr = Math.abs(MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - initialYaw));
        boolean jumpNow = false;
        if (onGround && yawErr < 12.0f) {
            double aheadX = mc.thePlayer.posX - Math.sin(Math.toRadians(initialYaw)) * edgeThreshold.get();
            double aheadZ = mc.thePlayer.posZ + Math.cos(Math.toRadians(initialYaw)) * edgeThreshold.get();
            BlockPos edgePos = new BlockPos(aheadX, bridgeY, aheadZ);
            if (mc.theWorld.getBlockState(edgePos).getBlock() instanceof BlockAir) {
                jumpNow = true;
            }
        }

        boolean moveForwardKey = yawErr < 75.0f;
        boolean holdLeftStrafe = !onGround;
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindSprint.getKeyCode(), yawErr < 25.0f);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindForward.getKeyCode(), moveForwardKey);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindBack.getKeyCode(), !moveForwardKey);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindLeft.getKeyCode(), holdLeftStrafe);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindJump.getKeyCode(), jumpNow);

        // only flick forward once a solid block is under our feet (or 620ms safety cap) so block 4 never gets aborted
        boolean landingSolid = !(mc.theWorld.getBlockState(new BlockPos(mc.thePlayer.posX, bridgeY, mc.thePlayer.posZ)).getBlock() instanceof BlockAir);
        if (onGround || (airMs >= 460L && landingSolid) || airMs >= 620L) {
            targetYaw = initialYaw;
            targetPitch = 22.0f;
            return;
        }

        // mid-air: brief 75ms clockwise lead to +135deg, then track findChainBlock() in the +60..+76deg window
        BlockData targetBlock = findChainBlock();
        if (airMs < 75L) {
            targetYaw = initialYaw + 135.0f;
            targetPitch = 70.0f;
        } else if (targetBlock != null) {
            Vec3 hitVec = getFaceCenter(targetBlock.pos, targetBlock.facing);
            float[] rots = getRotationsTo(hitVec);
            float backYaw = initialYaw + 180.0f;
            float backDelta = MathHelper.wrapAngleTo180_float(rots[0] - backYaw);
            // keep backDelta in [-45, -1.5] so crosshair centers on the block face without crossing 180deg spin boundary
            targetYaw = backYaw + MathHelper.clamp_float(backDelta, -45.0f, -1.5f);
            // direct pitch tracking (onRender3D already rate-limits via maxStep) with 45deg floor so far blocks never miss underneath
            targetPitch = MathHelper.clamp_float(rots[1], 45.0f, 84.0f);
        } else {
            targetYaw = initialYaw + 160.0f;
            targetPitch = 76.0f;
        }
    }

    @EventTarget
    public void onMoveInput(MoveInputEvent e) {
        if (!active || mc.thePlayer == null) {
            return;
        }

        // project movement vector along initialYaw and normalize to full 1.0 key strength
        double relYawRad = Math.toRadians(MathHelper.wrapAngleTo180_float(initialYaw - mc.thePlayer.rotationYaw));
        float projForward = (float) Math.cos(relYawRad);
        float projStrafe = (float) -Math.sin(relYawRad);
        float peak = Math.max(Math.abs(projForward), Math.abs(projStrafe));
        if (peak > 0.001f) {
            projForward /= peak;
            projStrafe /= peak;
        }

        // if still turning on ground, apply full counter-brake so residual landing momentum never walks off the edge before yawErr < 12deg
        float yawErr = Math.abs(MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - initialYaw));
        if (mc.thePlayer.onGround && yawErr >= 12.0f) {
            e.setForward(MathHelper.clamp_float(-projForward, -1.0f, 1.0f));
            e.setStrafe(MathHelper.clamp_float(-projStrafe, -1.0f, 1.0f));
            return;
        }

        // gentle centerline correction perpendicular to initialYaw
        int absYaw = Math.abs(Math.round(initialYaw)) % 360;
        double offset = (absYaw == 0 || absYaw == 180) ? (mc.thePlayer.posX - anchorX) : (mc.thePlayer.posZ - anchorZ);
        float centerCorr = (float) MathHelper.clamp_double(offset * 1.6, -0.30, 0.30);
        float corrStrafe = (absYaw == 0 || absYaw == 180) ? -centerCorr : centerCorr;

        // rotate centerline correction into camera frame
        float finalStrafe = projStrafe + corrStrafe * (float) Math.cos(relYawRad);
        float finalForward = projForward + corrStrafe * (float) Math.sin(relYawRad);

        e.setForward(MathHelper.clamp_float(finalForward, -1.0f, 1.0f));
        e.setStrafe(MathHelper.clamp_float(finalStrafe, -1.0f, 1.0f));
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
        if (mop.getBlockPos().equals(targetBlock.pos) && mop.sideHit == targetBlock.facing) {
            // queue a real pressTime click into vanilla runTick instead of calling rightClickMouse outside the tick input phase
            KeyBinding.onTick(mc.gameSettings.keyBindUseItem.getKeyCode());
            lastPlaceTick = mc.thePlayer.ticksExisted;
        }
    }

    private Vec3 getFaceCenter(BlockPos pos, EnumFacing face) {
        double cx = pos.getX() + 0.5 + face.getFrontOffsetX() * 0.5;
        double cy = pos.getY() + 0.5 + face.getFrontOffsetY() * 0.5;
        double cz = pos.getZ() + 0.5 + face.getFrontOffsetZ() * 0.5;
        return new Vec3(cx, cy, cz);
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
