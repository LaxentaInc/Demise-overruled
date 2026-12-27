package wtf.demise.features.modules.impl.player.autobridge;

import net.minecraft.block.BlockAir;
import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MovingObjectPosition;
import wtf.demise.features.modules.impl.player.tellybridge.TellyUtils;

import java.util.concurrent.ThreadLocalRandom;

// places blocks strictly along the active client raycast for moonwalk and user-jump climbing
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

        long now = System.currentTimeMillis();
        long minDelayMs = ThreadLocalRandom.current().nextLong(25L, 45L);
        if (now - state.lastPlaceMs < minDelayMs) {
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

        int y = targetPos.getY();
        boolean validY = (y == state.bridgeY) || (!mc.thePlayer.onGround && y == state.bridgeY + 1);
        if (!validY) {
            return;
        }

        if (mc.playerController.onPlayerRightClick(mc.thePlayer, mc.theWorld, held, ray.getBlockPos(), ray.sideHit, ray.hitVec)) {
            mc.thePlayer.swingItem();
            state.lastPlaceMs = now;
            if (y > state.bridgeY && mc.thePlayer.posY >= y + 0.5) {
                state.bridgeY = y;
            }
        }
    }
}
