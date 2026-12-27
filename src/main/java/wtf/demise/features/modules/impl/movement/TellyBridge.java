package wtf.demise.features.modules.impl.movement;

import net.minecraft.client.settings.KeyBinding;
import org.lwjglx.input.Mouse;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.misc.TickEvent;
import wtf.demise.events.impl.player.MoveInputEvent;
import wtf.demise.events.impl.player.UpdateEvent;
import wtf.demise.events.impl.render.Render3DEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.modules.impl.movement.tellybridge.BlatantTelly;
import wtf.demise.features.modules.impl.movement.tellybridge.SmoothTelly;
import wtf.demise.features.modules.impl.movement.tellybridge.TellySubmodule;
import wtf.demise.features.modules.impl.movement.tellybridge.TellySubmodule.TellyConfig;
import wtf.demise.features.modules.impl.movement.tellybridge.TellyUtils;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.ModeValue;
import wtf.demise.features.values.impl.SliderValue;

@ModuleInfo(name = "TellyBridge", description = "100% physical screen/input Telly bridging with Smooth and Blatant submodules.")
public class TellyBridge extends Module {
    private final ModeValue mode = new ModeValue("Mode", new String[]{"Smooth", "Blatant"}, "Smooth", this);
    private final BoolValue requireBothMouse = new BoolValue("Hold LMB+RMB", true, this);
    private final SliderValue turnSpeed = new SliderValue("Turn speed", 1650, 400, 2200, 25, this);
    private final SliderValue edgeThreshold = new SliderValue("Jump edge", 0.20f, 0.08f, 0.35f, 0.01f, this);
    private final SliderValue aimRelax = new SliderValue("Aim relax", 0.45f, 0.0f, 0.85f, 0.05f, this);
    private final SliderValue landPauseMs = new SliderValue("Land pause ms", 95, 0, 220, 5, this);

    private final SmoothTelly smoothTelly = new SmoothTelly();
    private final BlatantTelly blatantTelly = new BlatantTelly();
    private TellySubmodule activeEngine = smoothTelly;

    private boolean active = false;
    private long lastFrameMs = 0L;
    private long lastMouseActiveMs = 0L;

    public boolean isActive() {
        return isEnabled() && active;
    }

    // returns the active submodule profile name for tellyrecorder telemetry tagging
    public String getActiveProfileName() {
        return getSelectedEngine().getProfileName();
    }

    // exposes live slider config so tellyrecorder can snapshot exact simulation parameters
    public TellyConfig getConfigSnapshot() {
        return buildConfig();
    }

    // exposes whether both mouse buttons are required for bot activation
    public boolean isRequireBothMouse() {
        return requireBothMouse.get();
    }

    // exposes the selected mode string even while inactive
    public String getSelectedModeName() {
        return mode.get();
    }

    @Override
    public void onEnable() {
        active = false;
        activeEngine = getSelectedEngine();
        lastFrameMs = System.currentTimeMillis();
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

        // seamlessly deactivate and reactivate when switching between smooth and blatant modes mid-run
        TellySubmodule selected = getSelectedEngine();
        if (active && selected != activeEngine) {
            deactivateBridge();
            if (bothHeld) {
                activateBridge();
            }
            return;
        }

        if (bothHeld && !active) {
            activateBridge();
        } else if (active && requireBothMouse.get() && !lmb && !rmb && (now - lastMouseActiveMs >= 140L)) {
            // 140ms debounce prevents autoclicker pulses from resetting takeoff state mid-air
            deactivateBridge();
            return;
        }

        if (!active) {
            return;
        }

        float dtSec = Math.min(0.05f, Math.max(0.001f, (now - lastFrameMs) / 1000.0f));
        lastFrameMs = now;
        activeEngine.onRender3D(dtSec, buildConfig());
    }

    @EventTarget
    public void onTick(TickEvent e) {
        if (!active || mc.thePlayer == null || mc.theWorld == null || mc.currentScreen != null) {
            return;
        }
        activeEngine.onTick(buildConfig());
    }

    @EventTarget
    public void onUpdate(UpdateEvent e) {
        if (!active || mc.thePlayer == null || mc.theWorld == null || mc.currentScreen != null) {
            return;
        }

        KeyBinding.setKeyBindState(mc.gameSettings.keyBindAttack.getKeyCode(), false);
        KeyBinding.setKeyBindState(mc.gameSettings.keyBindUseItem.getKeyCode(), false);

        int blockSlot = TellyUtils.findHotbarBlockSlot();
        if (blockSlot != -1) {
            mc.thePlayer.inventory.currentItem = blockSlot;
        }

        activeEngine.onUpdate(buildConfig());
    }

    @EventTarget
    public void onMoveInput(MoveInputEvent e) {
        if (!active || mc.thePlayer == null) {
            return;
        }
        activeEngine.onMoveInput(e);
    }

    private void activateBridge() {
        if (mc.thePlayer == null) {
            return;
        }
        activeEngine = getSelectedEngine();
        active = true;
        lastFrameMs = System.currentTimeMillis();
        activeEngine.activate(buildConfig());
    }

    private void deactivateBridge() {
        active = false;
        activeEngine.deactivate();
    }

    private TellySubmodule getSelectedEngine() {
        return mode.is("Blatant") ? blatantTelly : smoothTelly;
    }

    private TellyConfig buildConfig() {
        return new TellyConfig(turnSpeed.get(), edgeThreshold.get(), aimRelax.get(), landPauseMs.get());
    }
}
