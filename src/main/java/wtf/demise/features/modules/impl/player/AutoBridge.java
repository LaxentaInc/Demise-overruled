package wtf.demise.features.modules.impl.player;

import org.lwjglx.input.Mouse;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.misc.TickEvent;
import wtf.demise.events.impl.player.MoveInputEvent;
import wtf.demise.events.impl.player.UpdateEvent;
import wtf.demise.events.impl.render.Render3DEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.modules.impl.player.autobridge.BridgeMover;
import wtf.demise.features.modules.impl.player.autobridge.BridgePlacer;
import wtf.demise.features.modules.impl.player.autobridge.BridgeRotator;
import wtf.demise.features.modules.impl.player.autobridge.BridgeState;
import wtf.demise.features.modules.impl.player.tellybridge.TellyUtils;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.ModeValue;

// humanized mixed-style autobridger rotating ninja, moonwalk, opening jump, and climb phases with edge-clutch safety
@ModuleInfo(name = "AutoBridge", description = "Humanized ground and user-jump bridging (Auto-Mix, Ninja, Moonwalk, Diagonal) with edge-clutch safety.")
public class AutoBridge extends Module {
    private final ModeValue mode = new ModeValue("Mode", new String[]{"Auto-Mix", "Ninja", "Moonwalk"}, "Auto-Mix", this);
    private final BoolValue requireBothMouse = new BoolValue("Hold LMB+RMB", true, this);
    private final BoolValue autoDiagonal = new BoolValue("Diagonal support", true, this);

    private final BridgeState state = new BridgeState();
    private final BridgeRotator rotator = new BridgeRotator();
    private final BridgeMover mover = new BridgeMover();
    private final BridgePlacer placer = new BridgePlacer();

    private boolean active = false;
    private long lastFrameMs = 0L;
    private long lastMouseActiveMs = 0L;
    private String lastMode = "Auto-Mix";

    public boolean isActive() {
        return isEnabled() && active;
    }

    public String getActivePhaseName() {
        if (!isActive()) {
            return "HUMAN";
        }
        return state.edgeClutchActive ? "CLUTCH" : state.phase.name();
    }

    public String getSelectedModeName() {
        return mode.get();
    }

    public boolean isDiagonalActive() {
        return state.isDiagonal;
    }

    public int getPlacedCount() {
        return state.placedCount;
    }

    @Override
    public void onEnable() {
        active = false;
        lastFrameMs = System.currentTimeMillis();
        lastMode = mode.get();
        if (!requireBothMouse.get() && mc.thePlayer != null) {
            activateBridge();
        }
    }

    @Override
    public void onDisable() {
        deactivateBridge();
    }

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

        String currentMode = mode.get();
        if (active && !currentMode.equals(lastMode)) {
            deactivateBridge();
            lastMode = currentMode;
            if (bothHeld) {
                activateBridge();
            }
            return;
        }
        lastMode = currentMode;

        if (bothHeld && !active) {
            activateBridge();
        } else if (active && requireBothMouse.get() && !lmb && !rmb && (now - lastMouseActiveMs >= 140L)) {
            deactivateBridge();
            return;
        }

        if (!active) {
            return;
        }

        // suppress physical lmb/rmb bindings while active so holding lmb+rmb never breaks blocks or double-clicks
        net.minecraft.client.settings.KeyBinding.setKeyBindState(mc.gameSettings.keyBindAttack.getKeyCode(), false);
        net.minecraft.client.settings.KeyBinding.setKeyBindState(mc.gameSettings.keyBindUseItem.getKeyCode(), false);

        float dtSec = (now - lastFrameMs) / 1000.0f;
        lastFrameMs = now;
        if (dtSec <= 0.0f || dtSec > 0.1f) {
            dtSec = 0.016f;
        }

        rotator.applyRenderRotation(dtSec, state);
    }

    @EventTarget
    public void onTick(TickEvent e) {
        if (!active || mc.thePlayer == null || mc.theWorld == null || mc.currentScreen != null) {
            return;
        }
        net.minecraft.client.settings.KeyBinding.setKeyBindState(mc.gameSettings.keyBindAttack.getKeyCode(), false);
        net.minecraft.client.settings.KeyBinding.setKeyBindState(mc.gameSettings.keyBindUseItem.getKeyCode(), false);
        mover.updateTickMovement(state);
        placer.tryPlace(state, mode.get());
    }

    @EventTarget
    public void onUpdate(UpdateEvent e) {
        if (!isEnabled()) {
            return;
        }
        if (!active) {
            setTag(mode.get() + " Idle");
            return;
        }
        String diag = state.isDiagonal ? " Diag" : "";
        setTag(mode.get() + " [" + getActivePhaseName() + diag + "]");
    }

    @EventTarget
    public void onMoveInput(MoveInputEvent e) {
        if (!active || mc.thePlayer == null || mc.currentScreen != null) {
            return;
        }
        mover.applyMoveInput(e, state);
    }

    private void activateBridge() {
        active = true;
        lastFrameMs = System.currentTimeMillis();
        state.resetOnActivate(mode.get(), autoDiagonal.get());
    }

    private void deactivateBridge() {
        active = false;
        TellyUtils.restorePhysicalKeys();
    }
}
