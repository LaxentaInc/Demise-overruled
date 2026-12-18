package wtf.demise.features.modules.impl.misc;

import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.render.Render2DEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.utils.render.FrameProfiler;

@ModuleInfo(name = "Render Profiler", description = "Prints a 1s breakdown of render stage and module frame times.")
public class RenderProfiler extends Module {

    @Override
    public void onEnable() {
        FrameProfiler.setActive(true);
    }

    @Override
    public void onDisable() {
        FrameProfiler.setActive(false);
    }

    @EventTarget
    public void onRender2D(Render2DEvent e) {
        FrameProfiler.onFrameEnd();
    }
}
