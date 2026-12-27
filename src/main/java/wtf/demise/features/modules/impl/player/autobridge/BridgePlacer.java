package wtf.demise.features.modules.impl.player.autobridge;

import net.minecraft.block.BlockAir;
import net.minecraft.client.Minecraft;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MovingObjectPosition;
import wtf.demise.features.modules.impl.player.autobridge.BridgeState.Phase;
import wtf.demise.features.modules.impl.player.tellybridge.TellyUtils;

import java.util.concurrent.ThreadLocalRandom;

// places blocks strictly along the active client raycast so c08 packets always match server raytrace checks
public final class BridgePlacer {
    private static final Minecraft mc = Minecraft.getMinecraft();

    public void tryPlace(BridgeState state, String mode) {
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
        long minDelayMs = state.edgeClutchActive ? 35L : ThreadLocalRandom.current().nextLong(48L, 78L);
        if (now - state.lastPlaceMs < minDelayMs) {
            return;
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
        boolean validY = (y == state.bridgeY)
                || ((state.phase == Phase.JUMP_CLIMB || state.phase == Phase.OPENING_JUMP) && y == state.bridgeY + 1);
        if (!validY) {
            return;
        }

        if (mc.playerController.onPlayerRightClick(mc.thePlayer, mc.theWorld, held, ray.getBlockPos(), ray.sideHit, ray.hitVec)) {
            mc.thePlayer.swingItem();
            state.onBlockPlaced(targetPos, mode);
            state.edgeClutchActive = false;
        }
    }
}
