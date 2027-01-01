package wtf.demise.features.modules.impl.legit;

import net.minecraft.client.settings.KeyBinding;
import org.lwjglx.input.Keyboard;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.player.UpdateEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.modules.impl.movement.Scaffold;

@ModuleInfo(name = "ToggleSprint", description = "Automatically holds the sprint key for you.")
public class ToggleSprint extends Module {
    public ToggleSprint() {
        setDefaultEnabled();
    }

    @EventTarget
    public void onUpdate(UpdateEvent e) {
        if (mc.thePlayer == null || mc.gameSettings == null || mc.currentScreen != null) {
            return;
        }

        SprintReset sprintReset = getModule(SprintReset.class);
        if (sprintReset != null && sprintReset.isResetting()) {
            int sprintKey = mc.gameSettings.keyBindSprint.getKeyCode();
            KeyBinding.setKeyBindState(sprintKey, false);
            return;
        }

        if (!isEnabled(Scaffold.class)) {
            KeyBinding.setKeyBindState(mc.gameSettings.keyBindSprint.getKeyCode(), true);
        }
    }

    @Override
    public void onDisable() {
        if (mc.gameSettings != null) {
            int sprintKey = mc.gameSettings.keyBindSprint.getKeyCode();
            KeyBinding.setKeyBindState(sprintKey, Keyboard.isKeyDown(sprintKey));
        }
    }
}
