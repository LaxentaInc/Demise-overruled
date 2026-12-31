package wtf.demise.features.modules.impl.legit;

import net.minecraft.block.BlockAir;
import net.minecraft.item.ItemBlock;
import net.minecraft.util.BlockPos;
import org.lwjglx.input.Keyboard;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.player.MoveInputEvent;
import wtf.demise.events.impl.player.SafeWalkEvent;
import wtf.demise.events.impl.player.UpdateEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.SliderValue;
import wtf.demise.utils.math.TimerUtils;

@ModuleInfo(name = "LegitScaffold", description = "Automatically sneaks at the edge of blocks with optional SafeWalk.")
public class LegitScaffold extends Module {
    private final SliderValue delay = new SliderValue("Delay", 50, 0, 200, 10, this);
    private final BoolValue blockCheck = new BoolValue("Blocks Only", true, this);
    private final BoolValue directionCheck = new BoolValue("Directional Check", true, this);
    private final BoolValue safeWalk = new BoolValue("SafeWalk", true, this);
    private final TimerUtils timer = new TimerUtils();
    private boolean wasOverBlock = false;
    private boolean autoSneaking = false;

    @EventTarget
    public void onUpdate(UpdateEvent e) {
        this.setTag(String.valueOf(delay.get()));
    }

    @EventTarget
    public void onSafeWalk(SafeWalkEvent e) {
        if (!safeWalk.get() || mc.thePlayer == null || mc.theWorld == null || mc.currentScreen != null) {
            return;
        }
        float forward = mc.thePlayer.movementInput != null ? mc.thePlayer.movementInput.moveForward : 0.0f;
        if (mc.thePlayer.onGround && isBridgeConditionMet(forward)) {
            e.setCancelled(true);
        }
    }

    @EventTarget
    public void onMoveInput(MoveInputEvent e) {
        if (mc.thePlayer == null || mc.theWorld == null || mc.currentScreen != null) {
            releaseSneakIfNeeded();
            return;
        }

        if (isBridgeConditionMet(e.getForward())) {
            if (mc.thePlayer.onGround && isAtBlockEdge()) {
                autoSneaking = true;
                wasOverBlock = true;
                e.setSneaking(true);
                mc.gameSettings.keyBindSneak.setPressed(true);
                return;
            }

            if (mc.thePlayer.onGround) {
                if (wasOverBlock) {
                    timer.reset();
                    wasOverBlock = false;
                }

                if (autoSneaking && timer.hasTimeElapsed((long) (delay.get() * (Math.random() * 0.1 + 0.95)))) {
                    releaseSneakIfNeeded();
                } else if (autoSneaking) {
                    e.setSneaking(true);
                    mc.gameSettings.keyBindSneak.setPressed(true);
                }
            }
        } else {
            wasOverBlock = false;
            releaseSneakIfNeeded();
        }
    }

    // with safewalk on, wait until center crosses the edge; without safewalk, use velocity lookahead so we don't slip off
    private boolean isAtBlockEdge() {
        double y = mc.thePlayer.posY - 1.0;
        if (isAirAt(mc.thePlayer.posX, y, mc.thePlayer.posZ)) {
            return true;
        }
        if (safeWalk.get()) {
            return false;
        }
        double nextX = mc.thePlayer.posX + mc.thePlayer.motionX * 0.45;
        double nextZ = mc.thePlayer.posZ + mc.thePlayer.motionZ * 0.45;
        return isAirAt(nextX, y, nextZ);
    }

    private boolean isAirAt(double x, double y, double z) {
        return mc.theWorld.getBlockState(new BlockPos(x, y, z)).getBlock() instanceof BlockAir;
    }

    private boolean isBridgeConditionMet(float forward) {
        boolean holdingBlock = !blockCheck.get()
                || (mc.thePlayer.getHeldItem() != null && mc.thePlayer.getHeldItem().getItem() instanceof ItemBlock);
        boolean directionOk = !directionCheck.get() || forward < 0.0f;
        return holdingBlock && directionOk;
    }

    private void releaseSneakIfNeeded() {
        if (!autoSneaking) {
            return;
        }
        autoSneaking = false;
        mc.gameSettings.keyBindSneak.setPressed(Keyboard.isKeyDown(mc.gameSettings.keyBindSneak.getKeyCode()));
    }

    @Override
    public void onDisable() {
        wasOverBlock = false;
        autoSneaking = false;
        if (mc.gameSettings != null) {
            mc.gameSettings.keyBindSneak.setPressed(Keyboard.isKeyDown(mc.gameSettings.keyBindSneak.getKeyCode()));
        }
    }
}