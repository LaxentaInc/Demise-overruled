package wtf.demise.features.modules.impl.movement.tellybridge;

import net.minecraft.block.BlockAir;
import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MathHelper;
import org.lwjglx.input.Keyboard;
import org.lwjglx.input.Mouse;

// shared minecraft input, sensitivity gcd, hotbar block slot, and block-scan utilities for all telly submodules
public final class TellyUtils {
    private static final Minecraft mc = Minecraft.getMinecraft();

    private TellyUtils() {
    }

    // restores all synthetic movement and click bindings to real hardware input when disabling or switching submodules
    public static void restorePhysicalKeys() {
        if (mc.gameSettings == null) {
            return;
        }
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

    // applies yaw/pitch delta quantized to vanilla minecraft mouse sensitivity gcd steps
    public static void applyGcdMouseStep(float stepYaw, float stepPitch) {
        float sens = mc.gameSettings.mouseSensitivity * 0.6f + 0.2f;
        float gcd = sens * sens * sens * 8.0f * 0.15f;
        if (gcd > 0.0f) {
            stepYaw = Math.round(stepYaw / gcd) * gcd;
            stepPitch = Math.round(stepPitch / gcd) * gcd;
        }
        mc.thePlayer.rotationYaw += stepYaw;
        mc.thePlayer.rotationPitch = MathHelper.clamp_float(mc.thePlayer.rotationPitch + stepPitch, -90.0f, 90.0f);
    }

    // selects the first hotbar slot carrying a placeable block stack
    public static int findHotbarBlockSlot() {
        for (int i = 0; i < 9; i++) {
            ItemStack stack = mc.thePlayer.inventory.getStackInSlot(i);
            if (stack != null && stack.getItem() instanceof ItemBlock && stack.stackSize > 0) {
                return i;
            }
        }
        return -1;
    }

    // quantizes a desired camera-space movement vector onto legal discrete {-1, 0, 1} wasd axes
    public static float[] snapToDiscreteWasd(float forward, float strafe) {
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

    // scans front-to-back along initial yaw over the requested y-offset range for the leading exposed forward face
    public static BlockData findChainBlock(float initialYaw, int bridgeY, int topYOffset, int bottomYOffset, int scanBackLimit) {
        return findChainBlock(initialYaw, bridgeY, topYOffset, bottomYOffset, scanBackLimit, mc.thePlayer.posX, mc.thePlayer.posZ);
    }

    // scans the active player column first and falls back to the active lane column so lateral air drift never blinds target resolution
    public static BlockData findChainBlock(float initialYaw, int bridgeY, int topYOffset, int bottomYOffset, int scanBackLimit, double laneCenterX, double laneCenterZ) {
        EnumFacing moveFacing = EnumFacing.fromAngle(initialYaw);
        EnumFacing backFacing = moveFacing.getOpposite();
        BlockPos feetBase = new BlockPos(mc.thePlayer.posX, bridgeY, mc.thePlayer.posZ);
        BlockData found = scanChainColumn(feetBase, moveFacing, backFacing, topYOffset, bottomYOffset, scanBackLimit);
        if (found != null) {
            return found;
        }
        boolean alongZ = moveFacing == EnumFacing.SOUTH || moveFacing == EnumFacing.NORTH;
        double altX = alongZ ? laneCenterX : mc.thePlayer.posX;
        double altZ = alongZ ? mc.thePlayer.posZ : laneCenterZ;
        BlockPos laneBase = new BlockPos(altX, bridgeY, altZ);
        if (!laneBase.equals(feetBase)) {
            return scanChainColumn(laneBase, moveFacing, backFacing, topYOffset, bottomYOffset, scanBackLimit);
        }
        return null;
    }

    private static BlockData scanChainColumn(BlockPos base, EnumFacing moveFacing, EnumFacing backFacing, int topYOffset, int bottomYOffset, int scanBackLimit) {
        for (int yOff = topYOffset; yOff >= bottomYOffset; yOff--) {
            BlockPos plane = base.up(yOff);
            for (int i = -2; i <= scanBackLimit; i++) {
                BlockPos candidateAir = plane.offset(backFacing, i);
                BlockPos anchorSolid = candidateAir.offset(backFacing);
                if (mc.theWorld.getBlockState(candidateAir).getBlock() instanceof BlockAir
                        && !(mc.theWorld.getBlockState(anchorSolid).getBlock() instanceof BlockAir)) {
                    return new BlockData(anchorSolid, moveFacing);
                }
            }
        }
        return null;
    }

    public static final class BlockData {
        public final BlockPos pos;
        public final EnumFacing facing;

        public BlockData(BlockPos pos, EnumFacing facing) {
            this.pos = pos;
            this.facing = facing;
        }
    }
}
