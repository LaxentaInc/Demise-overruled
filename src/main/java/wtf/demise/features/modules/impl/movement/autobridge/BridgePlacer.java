package wtf.demise.features.modules.impl.movement.autobridge;

import net.minecraft.block.BlockAir;
import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MovingObjectPosition;
import wtf.demise.features.modules.impl.movement.tellybridge.TellyUtils;

// places blocks strictly inside the tick loop along the live raycast so c08 always matches c03
public final class BridgePlacer {
    private static final Minecraft mc = Minecraft.getMinecraft();

    public void tryPlace(BridgeState state) {
        if (mc.thePlayer == null || mc.theWorld == null || mc.playerController == null) {
            return;
        }

        int blockSlot = TellyUtils.findHotbarBlockSlot();
        if (blockSlot < 0) {
            return;
        }
        if (mc.thePlayer.inventory.currentItem != blockSlot) {
            mc.thePlayer.inventory.currentItem = blockSlot;
        }

        ItemStack held = mc.thePlayer.getHeldItem();
        if (held == null || !(held.getItem() instanceof ItemBlock)) {
            return;
        }

        // never place while walking across solid flat ground far from an air edge
        if (mc.thePlayer.onGround && state.isStandingOnSolid() && !state.isAirAhead(0.55)) {
            return;
        }

        if (mc.entityRenderer != null) {
            mc.entityRenderer.getMouseOver(1.0f);
        }
        MovingObjectPosition ray = mc.objectMouseOver;
        if (ray == null || ray.typeOfHit != MovingObjectPosition.MovingObjectType.BLOCK || ray.sideHit == EnumFacing.DOWN) {
            return;
        }

        BlockPos targetPos = ray.getBlockPos().offset(ray.sideHit);
        if (!(mc.theWorld.getBlockState(targetPos).getBlock() instanceof BlockAir)) {
            return;
        }

        if (!state.isInBridgeLane(targetPos)) {
            return;
        }

        int y = targetPos.getY();
        boolean validY = (y == state.bridgeY) || (!mc.thePlayer.onGround && y == state.bridgeY + 1);
        if (!validY) {
            return;
        }

        if (mc.playerController.onPlayerRightClick(mc.thePlayer, mc.theWorld, held, ray.getBlockPos(), ray.sideHit, ray.hitVec)) {
            mc.thePlayer.swingItem();
            state.lastPlaceMs = System.currentTimeMillis();
            if (y > state.bridgeY && mc.thePlayer.posY >= y + 0.5) {
                state.bridgeY = y;
            }
        }
    }
}
