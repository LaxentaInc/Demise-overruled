package wtf.demise.features.modules.impl.movement.tellybridge.smooth;

import net.minecraft.block.BlockAir;
import net.minecraft.client.Minecraft;
import net.minecraft.client.settings.KeyBinding;
import net.minecraft.item.ItemBlock;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;

// validates raycasted neighbor placements and triggers physical right-click ticks
public final class Placer {
    private static final Minecraft mc = Minecraft.getMinecraft();

    public void tryPlace(State state, JumpPlanner planner, boolean returning) {
        if (mc.thePlayer.onGround || returning || mc.thePlayer.ticksExisted == state.lastPlaceTick) {
            return;
        }
        long airMs = System.currentTimeMillis() - state.jumpStartMs;
        long minPlaceMs = planner.backStartThisJump ? 35L : 75L;
        if (airMs < minPlaceMs) {
            return;
        }

        // require crosshair within rear hemisphere and without a large single-tick snap before clicking
        float backErr = Math.abs(MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - (state.initialYaw + 180.0f)));
        if (backErr > 52.0f) {
            return;
        }
        float tickYawGap = Math.abs(MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - state.lastTickYaw));
        if (tickYawGap > 28.0f) {
            return;
        }

        if (mc.thePlayer.getHeldItem() == null || !(mc.thePlayer.getHeldItem().getItem() instanceof ItemBlock)) {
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

        double initRad = Math.toRadians(state.initialYaw);
        double rightX = -Math.cos(initRad);
        double rightZ = -Math.sin(initRad);
        double rightOffset = state.computeRightOffset();
        double nbRightOffset = ((nb.getX() + 0.5) - state.laneCenterX) * rightX + ((nb.getZ() + 0.5) - state.laneCenterZ) * rightZ;
        double maxLat = Math.abs(rightOffset) > 0.35 ? 1.05 : 0.55;
        if (Math.abs(nbRightOffset) > maxLat) {
            return;
        }

        if (nb.getY() < state.bridgeY - 1 || nb.getY() > state.bridgeY + 1) {
            return;
        }

        boolean safeUp = face != EnumFacing.UP
                || nb.getY() <= state.bridgeY
                || (nb.getY() == state.bridgeY + 1 && state.placedUpThisAir == 0 && mc.thePlayer.posY >= state.bridgeY + 1.02);
        if (!safeUp) {
            return;
        }

        KeyBinding.onTick(mc.gameSettings.keyBindUseItem.getKeyCode());
        state.lastPlaceTick = mc.thePlayer.ticksExisted;
        state.placedThisAir++;
        if (nb.getY() > state.bridgeY) {
            state.placedUpThisAir++;
        }
    }
}
