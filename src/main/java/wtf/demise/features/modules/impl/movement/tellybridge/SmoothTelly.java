package wtf.demise.features.modules.impl.movement.tellybridge;

import net.minecraft.block.BlockAir;
import net.minecraft.client.Minecraft;
import net.minecraft.util.BlockPos;
import wtf.demise.events.impl.player.MoveInputEvent;
import wtf.demise.features.modules.impl.movement.tellybridge.smooth.JumpPlanner;
import wtf.demise.features.modules.impl.movement.tellybridge.smooth.Mover;
import wtf.demise.features.modules.impl.movement.tellybridge.smooth.Placer;
import wtf.demise.features.modules.impl.movement.tellybridge.smooth.Rotator;
import wtf.demise.features.modules.impl.movement.tellybridge.smooth.State;

// coordinator for humanized smooth telly bridging, delegating state, jump planning, rotation, movement, and placement
public class SmoothTelly implements TellySubmodule {
    private static final Minecraft mc = Minecraft.getMinecraft();

    private final State state = new State();
    private final JumpPlanner planner = new JumpPlanner();
    private final Rotator rotator = new Rotator();
    private final Mover mover = new Mover();
    private final Placer placer = new Placer();

    @Override
    public String getProfileName() {
        return "SMOOTH";
    }

    @Override
    public void activate(TellyConfig config) {
        state.resetOnActivate();
        planner.resetDirection();
        planner.rollLandingVariance(config);
        planner.rollJumpVariance(state, config);
        rotator.resetOnActivate(state, planner);
    }

    @Override
    public void deactivate() {
        TellyUtils.restorePhysicalKeys();
    }

    @Override
    public void onRender3D(float dtSec, TellyConfig config) {
        long now = System.currentTimeMillis();
        long airMs = mc.thePlayer.onGround ? 0L : (now - state.jumpStartMs);
        rotator.applyRenderRotation(now, airMs, dtSec, state, planner, config);
    }

    @Override
    public void onTick(TellyConfig config) {
        placer.tryPlace(state, planner, rotator.returning);
    }

    @Override
    public void onUpdate(TellyConfig config) {
        boolean onGround = mc.thePlayer.onGround;
        long now = System.currentTimeMillis();
        if (state.wasOnGround && !onGround) {
            state.jumpStartMs = now;
            state.placedThisAir = 0;
            state.placedUpThisAir = 0;
            planner.rollJumpVariance(state, config);
            rotator.freezeOnTakeoff();
        } else if (!state.wasOnGround && onGround) {
            state.landStartMs = now;
            planner.rollLandingVariance(config);
        }
        state.wasOnGround = onGround;

        if (onGround) {
            int fy = (int) Math.floor(mc.thePlayer.posY - 0.1);
            if (!(mc.theWorld.getBlockState(new BlockPos(mc.thePlayer.posX, fy, mc.thePlayer.posZ)).getBlock() instanceof BlockAir)) {
                state.bridgeY = fy;
            }
            state.snapIsolatedLaneCenter();
        }

        state.resyncCanonicalYawIfNeeded();
        mover.updateGroundControls(now, state, planner, config);

        long airMs = onGround ? 0L : (now - state.jumpStartMs);
        rotator.updatePhase(now, airMs, state, planner, config);
        state.lastTickYaw = mc.thePlayer.rotationYaw;
    }

    @Override
    public void onMoveInput(MoveInputEvent e) {
        mover.applyMoveInput(e, state);
    }
}
