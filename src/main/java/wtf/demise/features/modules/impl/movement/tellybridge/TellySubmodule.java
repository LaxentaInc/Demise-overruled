package wtf.demise.features.modules.impl.movement.tellybridge;

import wtf.demise.events.impl.player.MoveInputEvent;

// contract implemented by each telly bridging engine so telly bridge can hot-swap submodules cleanly
public interface TellySubmodule {
    String getProfileName();

    void activate(TellyConfig config);

    void deactivate();

    void onRender3D(float dtSec, TellyConfig config);

    void onTick(TellyConfig config);

    void onUpdate(TellyConfig config);

    void onMoveInput(MoveInputEvent e);

    // immutable snapshot of live gui slider settings passed from telly bridge each tick/frame
    final class TellyConfig {
        public final float turnSpeed;
        public final float edgeThreshold;
        public final float aimRelax;
        public final float landPauseMs;

        public TellyConfig(float turnSpeed, float edgeThreshold, float aimRelax, float landPauseMs) {
            this.turnSpeed = turnSpeed;
            this.edgeThreshold = edgeThreshold;
            this.aimRelax = aimRelax;
            this.landPauseMs = landPauseMs;
        }
    }
}
