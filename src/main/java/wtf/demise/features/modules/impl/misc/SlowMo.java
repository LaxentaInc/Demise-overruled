package wtf.demise.features.modules.impl.misc;

import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.player.UpdateEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.SliderValue;

// slows down local game tick speed so human tellies can be practiced and recorded accurately in slow motion
@ModuleInfo(name = "SlowMo", description = "Slows down game time so you can record clean human tellies in slow motion.")
public class SlowMo extends Module {
    public final SliderValue speed = new SliderValue("Game speed", 0.35f, 0.15f, 1.00f, 0.05f, this);
    public final BoolValue singleplayerOnly = new BoolValue("Singleplayer only", true, this);

    @EventTarget
    public void onUpdate(UpdateEvent e) {
        if (mc.thePlayer == null || mc.theWorld == null || mc.timer == null) {
            return;
        }
        // keep timer at 1.0 on multiplayer when safety lock is enabled to avoid timer flags on polar/vulcan
        if (singleplayerOnly.get() && !mc.isSingleplayer()) {
            mc.timer.timerSpeed = 1.0f;
            setTag("MP Safe");
            return;
        }
        float val = speed.get();
        mc.timer.timerSpeed = val;
        setTag(String.format("%.2fx", val));
    }

    @Override
    public void onDisable() {
        if (mc.timer != null) {
            mc.timer.timerSpeed = 1.0f;
        }
    }
}
