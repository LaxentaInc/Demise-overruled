package wtf.demise.features.modules.impl.combat;

import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.network.play.client.C03PacketPlayer;
import net.minecraft.network.play.server.S12PacketEntityVelocity;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.BlockPos;
import net.minecraft.util.Vec3;
import org.lwjgl.opengl.GL11;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.misc.WorldChangeEvent;
import wtf.demise.events.impl.packet.PacketEvent;
import wtf.demise.events.impl.packet.PacketReleaseEvent;
import wtf.demise.events.impl.player.AttackEvent;
import wtf.demise.events.impl.player.MotionEvent;
import wtf.demise.events.impl.player.UpdateEvent;
import wtf.demise.events.impl.render.Render3DEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.modules.impl.legit.BackTrack;
import wtf.demise.features.modules.impl.visual.Interface;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.ModeValue;
import wtf.demise.features.values.impl.SliderValue;
import wtf.demise.utils.math.MathUtils;
import wtf.demise.utils.math.TimedVec3;
import wtf.demise.utils.math.TimerUtils;
import wtf.demise.utils.packet.LagUtils;
import wtf.demise.utils.player.PlayerUtils;
import wtf.demise.utils.render.RenderUtils;

import java.awt.*;
import java.util.ArrayList;
import java.util.List;

import static org.lwjgl.opengl.GL11.GL_ALL_ATTRIB_BITS;

@ModuleInfo(name = "FakeLag", description = "Vulcan-safe rhythmic outbound latency manipulation (flashstep) without touching keepalives.")
public class FakeLag extends Module {
    private final ModeValue mode = new ModeValue("Mode", new String[]{"Flashstep", "Spoof"}, "Flashstep", this);
    private final SliderValue holdMinMs = new SliderValue("Hold min (ms)", 90, 20, 400, 5, this);
    private final SliderValue holdMaxMs = new SliderValue("Hold max (ms)", 190, 20, 400, 5, this);
    private final SliderValue cooldownMinMs = new SliderValue("Cooldown min (ms)", 60, 0, 300, 5, this, () -> mode.is("Flashstep"));
    private final SliderValue cooldownMaxMs = new SliderValue("Cooldown max (ms)", 110, 0, 300, 5, this, () -> mode.is("Flashstep"));
    private final BoolValue alwaysActive = new BoolValue("Always active", false, this);
    private final SliderValue searchRange = new SliderValue("Search range", 6.0f, 1.0f, 12.0f, 0.1f, this, () -> !alwaysActive.get());
    private final BoolValue flushOnAttack = new BoolValue("Flush on attack", true, this);
    private final BoolValue flushOnDamage = new BoolValue("Flush on damage", true, this);
    private final BoolValue pauseOnBacktrack = new BoolValue("Pause on backtrack", false, this);
    private final BoolValue onlyOnGround = new BoolValue("Only onGround", false, this);
    private final BoolValue teamCheck = new BoolValue("Team check", false, this);
    private final BoolValue realPos = new BoolValue("Display real pos", true, this);
    private final ModeValue renderMode = new ModeValue("Render mode", new String[]{"Box", "FakePlayer", "Line"}, "FakePlayer", this, realPos::get);

    public static boolean blinking = false, picked = false;
    public EntityPlayer target;

    private final TimerUtils phaseTimer = new TimerUtils();
    private boolean inCooldown = false;
    private int currentHoldMs = 140;
    private int currentCooldownMs = 80;

    private static double x, y, z;
    private double lerpX, lerpY, lerpZ;
    private final List<TimedVec3> path = new ArrayList<>();

    @Override
    public void onEnable() {
        resetState();
    }

    @Override
    public void onDisable() {
        flushAndStop(false);
        resetState();
    }

    @EventTarget
    public void onWorldChange(WorldChangeEvent e) {
        flushAndStop(false);
        resetState();
    }

    private void resetState() {
        blinking = false;
        picked = false;
        inCooldown = false;
        target = null;
        rollTimers();
        phaseTimer.reset();
        path.clear();
        if (mc.thePlayer != null) {
            x = lerpX = mc.thePlayer.posX;
            y = lerpY = mc.thePlayer.posY;
            z = lerpZ = mc.thePlayer.posZ;
        }
    }

    private void rollTimers() {
        int hMin = (int) Math.min(holdMinMs.get(), holdMaxMs.get());
        int hMax = (int) Math.max(holdMinMs.get(), holdMaxMs.get());
        currentHoldMs = MathUtils.randomizeInt(hMin, hMax);

        int cMin = (int) Math.min(cooldownMinMs.get(), cooldownMaxMs.get());
        int cMax = (int) Math.max(cooldownMinMs.get(), cooldownMaxMs.get());
        currentCooldownMs = MathUtils.randomizeInt(cMin, cMax);
    }

    private void flushAndStop(boolean enterCooldown) {
        if (blinking) {
            LagUtils.disable();
            LagUtils.dispatch();
            blinking = false;
        }
        picked = false;
        if (enterCooldown) {
            inCooldown = true;
            rollTimers();
            phaseTimer.reset();
        }
    }

    @EventTarget
    public void onUpdate(UpdateEvent e) {
        if (mc.thePlayer == null || mc.theWorld == null) {
            return;
        }

        this.setTag(currentHoldMs + "ms");
        target = PlayerUtils.getTarget(alwaysActive.get() ? Float.MAX_VALUE : searchRange.get(), teamCheck.get());

        boolean blocked = mc.thePlayer.isDead
                || (!alwaysActive.get() && target == null)
                || (onlyOnGround.get() && !mc.thePlayer.onGround)
                || (pauseOnBacktrack.get() && getModule(BackTrack.class).isEnabled() && BackTrack.shouldLag)
                || (flushOnDamage.get() && mc.thePlayer.hurtTime > 0);

        if (blocked) {
            flushAndStop(false);
            inCooldown = false;
            x = lerpX = mc.thePlayer.posX;
            y = lerpY = mc.thePlayer.posY;
            z = lerpZ = mc.thePlayer.posZ;
            return;
        }

        if (mode.is("Spoof")) {
            // sliding latency spoof: never delays REGULAR (C00/C0F) so vulcan ping/transaction checks stay clean
            if (!blinking) {
                rollTimers();
                x = lerpX = mc.thePlayer.posX;
                y = lerpY = mc.thePlayer.posY;
                z = lerpZ = mc.thePlayer.posZ;
            }
            LagUtils.spoof(currentHoldMs, false, false, false, false, true, true, false);
            blinking = true;
            return;
        }

        // flashstep mode: rhythmic outbound burst -> clean ordered flush -> short cooldown so vulcan timer/balance never overflows
        if (inCooldown) {
            if (phaseTimer.hasTimeElapsed(currentCooldownMs)) {
                inCooldown = false;
                rollTimers();
                phaseTimer.reset();
            } else {
                x = lerpX = mc.thePlayer.posX;
                y = lerpY = mc.thePlayer.posY;
                z = lerpZ = mc.thePlayer.posZ;
                return;
            }
        }

        if (!blinking) {
            x = lerpX = mc.thePlayer.posX;
            y = lerpY = mc.thePlayer.posY;
            z = lerpZ = mc.thePlayer.posZ;
            picked = true;
            blinking = true;
            phaseTimer.reset();
        }

        // hold only outbound BLINK + MOVEMENT (never REGULAR C00/C0F) for currentHoldMs
        LagUtils.spoof(currentHoldMs, false, false, false, false, true, true, false);

        if (phaseTimer.hasTimeElapsed(currentHoldMs)) {
            flushAndStop(true);
        }
    }

    @EventTarget
    public void onAttack(AttackEvent e) {
        if (isEnabled() && flushOnAttack.get() && blinking && e.getTargetEntity() != null) {
            // flush queued c03 movement right as we attack so our hit registers from our updated position
            flushAndStop(mode.is("Flashstep"));
        }
    }

    @EventTarget
    public void onPacket(PacketEvent e) {
        if (isEnabled() && flushOnDamage.get() && blinking && e.getState() == PacketEvent.State.INCOMING) {
            if (e.getPacket() instanceof S12PacketEntityVelocity vel && mc.thePlayer != null && vel.getEntityID() == mc.thePlayer.getEntityId()) {
                flushAndStop(mode.is("Flashstep"));
            }
        }
    }

    @EventTarget
    public void onPacketRelease(PacketReleaseEvent e) {
        if (e.getTimedPacket().getPacket() instanceof C03PacketPlayer c03 && c03.isMoving()) {
            x = c03.getPositionX();
            y = c03.getPositionY();
            z = c03.getPositionZ();
        }
    }

    @EventTarget
    public void onPreMotion(MotionEvent e) {
        if (blinking) {
            if (realPos.get() && renderMode.is("Line")) {
                if (mc.thePlayer.lastTickPosX != mc.thePlayer.posX || mc.thePlayer.lastTickPosY != mc.thePlayer.posY || mc.thePlayer.lastTickPosZ != mc.thePlayer.posZ) {
                    path.add(new TimedVec3(new Vec3(mc.thePlayer.posX, mc.thePlayer.posY, mc.thePlayer.posZ), System.currentTimeMillis()));
                }
            }
            long currentTime = System.currentTimeMillis();
            path.removeIf(timedVec -> currentTime - timedVec.time > currentHoldMs);
        } else {
            path.clear();
        }
    }

    @EventTarget
    public void onRender3D(Render3DEvent e) {
        if (!realPos.get() || mc.gameSettings.thirdPersonView == 0 || !blinking) {
            return;
        }

        if (!renderMode.is("Line")) {
            lerpX = MathUtils.interpolate(lerpX, x);
            lerpY = MathUtils.interpolate(lerpY, y);
            lerpZ = MathUtils.interpolate(lerpZ, z);

            double rx = lerpX - mc.getRenderManager().viewerPosX;
            double ry = lerpY - mc.getRenderManager().viewerPosY;
            double rz = lerpZ - mc.getRenderManager().viewerPosZ;

            switch (renderMode.get()) {
                case "Box" -> {
                    AxisAlignedBB box = mc.thePlayer.getEntityBoundingBox().expand(0.1D, 0.1D, 0.1D);
                    AxisAlignedBB axis = new AxisAlignedBB(
                            box.minX - mc.thePlayer.posX + rx, box.minY - mc.thePlayer.posY + ry, box.minZ - mc.thePlayer.posZ + rz,
                            box.maxX - mc.thePlayer.posX + rx, box.maxY - mc.thePlayer.posY + ry, box.maxZ - mc.thePlayer.posZ + rz
                    );
                    RenderUtils.drawAxisAlignedBB(axis, true, false, new Color(getModule(Interface.class).color(1, 150), true).getRGB());
                }
                case "FakePlayer" -> {
                    GlStateManager.pushMatrix();
                    GL11.glPushAttrib(GL_ALL_ATTRIB_BITS);
                    float lightLevel = mc.theWorld.getLight(new BlockPos(mc.thePlayer.getPositionVector()));
                    GlStateManager.color(lightLevel, lightLevel, lightLevel);
                    mc.getRenderManager().doRenderEntity(mc.thePlayer, rx, ry, rz, mc.thePlayer.rotationYawHead, e.partialTicks(), true, true);
                    GlStateManager.popAttrib();
                    GlStateManager.popMatrix();
                }
            }
        } else {
            GlStateManager.pushMatrix();
            GlStateManager.disableDepth();
            GlStateManager.enableBlend();
            GlStateManager.disableTexture2D();
            GlStateManager.blendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
            GL11.glEnable(GL11.GL_LINE_SMOOTH);
            GL11.glLineWidth(2.0f);

            long currentTime = System.currentTimeMillis();
            GL11.glBegin(GL11.GL_LINE_STRIP);
            for (int i = 0; i < path.size(); i++) {
                TimedVec3 timedVec = path.get(i);
                Vec3 v = timedVec.vec;
                double px = v.xCoord - mc.getRenderManager().viewerPosX;
                double py = v.yCoord - mc.getRenderManager().viewerPosY;
                double pz = v.zCoord - mc.getRenderManager().viewerPosZ;

                float alpha = Math.max(0.0f, Math.min(1.0f, 1.0f - (float) (currentTime - timedVec.time) / Math.max(1, currentHoldMs)));
                Color color = new Color(getModule(Interface.class).color(i));
                GL11.glColor4f(color.getRed() / 255.0f, color.getGreen() / 255.0f, color.getBlue() / 255.0f, alpha);
                GL11.glVertex3d(px, py, pz);
            }
            GL11.glEnd();

            GL11.glDisable(GL11.GL_LINE_SMOOTH);
            GlStateManager.enableTexture2D();
            GlStateManager.disableBlend();
            GlStateManager.enableDepth();
            GlStateManager.popMatrix();
        }
    }
}
