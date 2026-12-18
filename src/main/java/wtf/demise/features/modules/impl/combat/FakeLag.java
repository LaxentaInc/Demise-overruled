package wtf.demise.features.modules.impl.combat;

import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.network.Packet;
import net.minecraft.network.play.client.C00PacketKeepAlive;
import net.minecraft.network.play.client.C02PacketUseEntity;
import net.minecraft.network.play.client.C03PacketPlayer;
import net.minecraft.network.play.client.C0APacketAnimation;
import net.minecraft.network.play.client.C0FPacketConfirmTransaction;
import net.minecraft.network.play.server.S12PacketEntityVelocity;
import net.minecraft.util.BlockPos;
import net.minecraft.util.MathHelper;
import org.lwjgl.opengl.GL11;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.misc.WorldChangeEvent;
import wtf.demise.events.impl.packet.PacketEvent;
import wtf.demise.events.impl.player.UpdateEvent;
import wtf.demise.events.impl.render.Render3DEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.modules.impl.misc.CombatRecorder;
import wtf.demise.features.modules.impl.visual.Interface;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.SliderValue;
import wtf.demise.utils.math.MathUtils;
import wtf.demise.utils.math.TimerUtils;
import wtf.demise.utils.packet.PacketUtils;
import wtf.demise.utils.player.PlayerUtils;
import wtf.demise.utils.render.RenderUtils;

import java.awt.*;
import java.util.concurrent.ConcurrentLinkedQueue;

import static org.lwjgl.opengl.GL11.GL_ALL_ATTRIB_BITS;

@ModuleInfo(name = "FakeLag", description = "Holds outbound movement while enemy aim is off you and flushes when their aim closes in.")
public class FakeLag extends Module {
    private final SliderValue maxHoldMs = new SliderValue("Max hold (ms)", 240, 80, 400, 10, this);
    private final BoolValue realPos = new BoolValue("Display real pos", true, this);

    public static boolean blinking = false, picked = false;
    public EntityPlayer target;

    private final TimerUtils holdTimer = new TimerUtils();
    private final ConcurrentLinkedQueue<Packet<?>> movementQueue = new ConcurrentLinkedQueue<>();
    private static double x, y, z;
    private double lerpX, lerpY, lerpZ;

    // telemetry state exposed to CombatRecorder so every hold/flush transition is logged
    public static volatile int queueSize = 0;
    public static volatile long currentHeldMs = 0L;
    public static volatile float lastAimAtReal = 0.0f;
    public static volatile float lastAimAtGhost = 0.0f;
    public static volatile String lastFlushReason = "none";
    private long holdStartMs = 0L;
    private int qC03 = 0, qC02 = 0, qC0A = 0, qC0F = 0, qC00 = 0;

    @Override
    public void onEnable() {
        resetState();
    }

    @Override
    public void onDisable() {
        flushQueue("disabled");
        resetState();
    }

    @EventTarget
    public void onWorldChange(WorldChangeEvent e) {
        flushQueue("world_change");
        resetState();
    }

    private void resetState() {
        blinking = false;
        picked = false;
        target = null;
        movementQueue.clear();
        holdTimer.reset();
        queueSize = 0;
        currentHeldMs = 0L;
        holdStartMs = 0L;
        qC03 = qC02 = qC0A = qC0F = qC00 = 0;
        if (mc.thePlayer != null) {
            x = lerpX = mc.thePlayer.posX;
            y = lerpY = mc.thePlayer.posY;
            z = lerpZ = mc.thePlayer.posZ;
        }
    }

    public static double getGhostX() { return x; }
    public static double getGhostY() { return y; }
    public static double getGhostZ() { return z; }

    private void flushQueue(String reason) {
        boolean wasBlinking = blinking;
        long heldMs = holdStartMs > 0L ? (System.currentTimeMillis() - holdStartMs) : 0L;
        double ghostDist = mc.thePlayer != null
                ? Math.sqrt(Math.pow(mc.thePlayer.posX - x, 2) + Math.pow(mc.thePlayer.posY - y, 2) + Math.pow(mc.thePlayer.posZ - z, 2))
                : 0.0;
        int totalQ = movementQueue.size();

        if (wasBlinking) {
            lastFlushReason = reason;
            CombatRecorder.logFakeLagEvent(String.format(
                    "FLUSH reason=%s held=%dms ghostDist=%.3f q=%d(c03=%d,c02=%d,c0a=%d,c0f=%d,c00=%d) aimReal=%.1f aimGhost=%.1f",
                    reason, heldMs, ghostDist, totalQ, qC03, qC02, qC0A, qC0F, qC00, lastAimAtReal, lastAimAtGhost
            ));
        }

        blinking = false;
        picked = false;
        queueSize = 0;
        currentHeldMs = 0L;
        holdStartMs = 0L;
        qC03 = qC02 = qC0A = qC0F = qC00 = 0;

        while (!movementQueue.isEmpty()) {
            Packet<?> pkt = movementQueue.poll();
            if (pkt != null && mc.getNetHandler() != null) {
                if (pkt instanceof C03PacketPlayer c03 && c03.isMoving()) {
                    x = c03.getPositionX();
                    y = c03.getPositionY();
                    z = c03.getPositionZ();
                }
                PacketUtils.sendPacketNoEvent(pkt);
            }
        }
    }

    // computes how many degrees off target's crosshair is from a given world position
    private float getAimErrorDeg(EntityPlayer viewer, double px, double py, double pz) {
        double dx = px - viewer.posX;
        double dy = (py + mc.thePlayer.getEyeHeight() * 0.65) - (viewer.posY + viewer.getEyeHeight());
        double dz = pz - viewer.posZ;
        double horiz = Math.sqrt(dx * dx + dz * dz);
        float idealYaw = (float) (Math.atan2(dz, dx) * 180.0 / Math.PI) - 90.0f;
        float idealPitch = (float) -(Math.atan2(dy, horiz) * 180.0 / Math.PI);
        float dYaw = Math.abs(MathHelper.wrapAngleTo180_float(idealYaw - viewer.rotationYawHead));
        float dPitch = Math.abs(idealPitch - viewer.rotationPitch);
        return (float) Math.sqrt(dYaw * dYaw + dPitch * dPitch);
    }

    @EventTarget
    public void onUpdate(UpdateEvent e) {
        if (mc.thePlayer == null || mc.theWorld == null) {
            return;
        }

        target = PlayerUtils.getTarget(6.5f, false);
        boolean isMoving = mc.thePlayer.moveForward != 0.0f || mc.thePlayer.moveStrafing != 0.0f;

        if (target == null || mc.thePlayer.isDead || !isMoving || mc.thePlayer.hurtTime > 0) {
            flushQueue(mc.thePlayer.hurtTime > 0 ? "self_hurt" : (!isMoving ? "not_moving" : "no_target"));
            x = lerpX = mc.thePlayer.posX;
            y = lerpY = mc.thePlayer.posY;
            z = lerpZ = mc.thePlayer.posZ;
            this.setTag("Idle");
            return;
        }

        float aimAtReal = getAimErrorDeg(target, mc.thePlayer.posX, mc.thePlayer.posY, mc.thePlayer.posZ);
        float aimAtGhost = getAimErrorDeg(target, x, y, z);
        lastAimAtReal = aimAtReal;
        lastAimAtGhost = aimAtGhost;
        if (blinking && holdStartMs > 0L) {
            currentHeldMs = System.currentTimeMillis() - holdStartMs;
        }
        double dist = PlayerUtils.getDistanceToEntityBox(target);
        this.setTag(String.format("%.0f°", aimAtReal));

        // flush immediately when enemy aims at our ghost (teleport away + land bundled hits), aims at real body, or hits max hold fallback
        boolean aimedAtGhost = blinking && aimAtGhost <= 18.0f;
        boolean aimLockedOnReal = aimAtReal <= 15.0f;
        boolean swingingAtGhost = target.isSwingInProgress && aimAtGhost <= 28.0f && dist <= 4.2;
        boolean capReached = blinking && holdTimer.hasTimeElapsed((long) maxHoldMs.get());

        if (aimedAtGhost || aimLockedOnReal || swingingAtGhost || capReached) {
            String reason = aimedAtGhost ? "aim_ghost" : (aimLockedOnReal ? "aim_real" : (swingingAtGhost ? "swing_ghost" : "max_hold"));
            flushQueue(reason);
            x = lerpX = mc.thePlayer.posX;
            y = lerpY = mc.thePlayer.posY;
            z = lerpZ = mc.thePlayer.posZ;
            return;
        }

        // only hold C03 + C02 + C0A while enemy aim is off us
        if (!blinking && aimAtReal > 18.0f) {
            x = lerpX = mc.thePlayer.posX;
            y = lerpY = mc.thePlayer.posY;
            z = lerpZ = mc.thePlayer.posZ;
            picked = true;
            blinking = true;
            holdStartMs = System.currentTimeMillis();
            currentHeldMs = 0L;
            holdTimer.reset();
            CombatRecorder.logFakeLagEvent(String.format("HOLD_START aimReal=%.1f dist=%.2f", aimAtReal, dist));
        }
    }

    @EventTarget
    public void onPacket(PacketEvent e) {
        if (!isEnabled() || mc.thePlayer == null) {
            return;
        }

        if (e.getState() == PacketEvent.State.OUTGOING) {
            // bundle C03 + C02 + C0A + C0F + C00 in one strict FIFO queue so C0F transactions stay in exact order with movement like real ISP lag
            if (blinking && !e.isCancelled() && (e.getPacket() instanceof C03PacketPlayer
                    || e.getPacket() instanceof C02PacketUseEntity
                    || e.getPacket() instanceof C0APacketAnimation
                    || e.getPacket() instanceof C0FPacketConfirmTransaction
                    || e.getPacket() instanceof C00PacketKeepAlive)) {
                e.setCancelled(true);
                movementQueue.add(e.getPacket());
                queueSize = movementQueue.size();
                if (e.getPacket() instanceof C03PacketPlayer) qC03++;
                else if (e.getPacket() instanceof C02PacketUseEntity) qC02++;
                else if (e.getPacket() instanceof C0APacketAnimation) qC0A++;
                else if (e.getPacket() instanceof C0FPacketConfirmTransaction) qC0F++;
                else if (e.getPacket() instanceof C00PacketKeepAlive) qC00++;
            }
            return;
        }

        if (blinking && e.getState() == PacketEvent.State.INCOMING) {
            if (e.getPacket() instanceof S12PacketEntityVelocity vel && vel.getEntityID() == mc.thePlayer.getEntityId()) {
                flushQueue("incoming_kb");
            }
        }
    }

    @EventTarget
    public void onRender3D(Render3DEvent e) {
        if (!realPos.get() || mc.gameSettings.thirdPersonView == 0 || !blinking) {
            return;
        }

        lerpX = MathUtils.interpolate(lerpX, x);
        lerpY = MathUtils.interpolate(lerpY, y);
        lerpZ = MathUtils.interpolate(lerpZ, z);

        double rx = lerpX - mc.getRenderManager().viewerPosX;
        double ry = lerpY - mc.getRenderManager().viewerPosY;
        double rz = lerpZ - mc.getRenderManager().viewerPosZ;

        GlStateManager.pushMatrix();
        GL11.glPushAttrib(GL_ALL_ATTRIB_BITS);
        float lightLevel = mc.theWorld.getLight(new BlockPos(mc.thePlayer.getPositionVector()));
        GlStateManager.color(lightLevel, lightLevel, lightLevel);
        mc.getRenderManager().doRenderEntity(mc.thePlayer, rx, ry, rz, mc.thePlayer.rotationYawHead, e.partialTicks(), true, true);
        GlStateManager.popAttrib();
        GlStateManager.popMatrix();
    }
}
