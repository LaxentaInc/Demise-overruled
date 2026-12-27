package wtf.demise.features.modules.impl.misc;

import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.network.Packet;
import net.minecraft.network.play.client.C08PacketPlayerBlockPlacement;
import net.minecraft.network.play.server.S08PacketPlayerPosLook;
import net.minecraft.util.MathHelper;
import wtf.demise.Demise;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.misc.TickEvent;
import wtf.demise.events.impl.packet.PacketEvent;
import wtf.demise.events.impl.render.Render2DEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.modules.impl.movement.AutoBridge;
import wtf.demise.utils.misc.ChatUtils;

import java.awt.Color;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.Locale;

// lightweight jsonl telemetry recorder for autobridge and manual speed-bridging runs
@ModuleInfo(name = "BridgeRecorder", description = "Records per-tick AutoBridge and manual bridging telemetry (phase, velocity, rotations, inputs, C08, S08) to JSONL.")
public class BridgeRecorder extends Module {
    private PrintWriter writer;
    private File logFile;
    private int tickIndex = 0;
    private int c08ThisTick = 0;
    private int totalC08 = 0;
    private int totalS08 = 0;
    private float prevYaw = 0.0f;
    private float prevPitch = 0.0f;
    private boolean hasPrevRot = false;

    @Override
    public void onEnable() {
        tickIndex = 0;
        c08ThisTick = 0;
        totalC08 = 0;
        totalS08 = 0;
        hasPrevRot = false;

        try {
            File dir = new File(mc.mcDataDir, "demise/bridge_recordings");
            if (!dir.exists() && !dir.mkdirs()) {
                ChatUtils.sendMessageClient("BridgeRecorder failed to create directory: " + dir.getAbsolutePath());
                setEnabled(false);
                return;
            }
            logFile = new File(dir, "bridge_" + System.currentTimeMillis() + ".jsonl");
            writer = new PrintWriter(new BufferedWriter(new FileWriter(logFile, false)));
            ChatUtils.sendMessageClient("BridgeRecorder started -> " + logFile.getName());
        } catch (IOException ex) {
            ChatUtils.sendMessageClient("BridgeRecorder init error: " + ex.getMessage());
            setEnabled(false);
        }
    }

    @Override
    public void onDisable() {
        if (writer != null) {
            writer.flush();
            writer.close();
            writer = null;
        }
        if (logFile != null) {
            ChatUtils.sendMessageClient(String.format(
                    Locale.US,
                    "BridgeRecorder stopped (%s). Ticks=%d | C08=%d | S08=%d",
                    logFile.getName(), tickIndex, totalC08, totalS08
            ));
        }
    }

    @EventTarget
    public void onPacket(PacketEvent e) {
        if (!isEnabled() || mc.thePlayer == null) {
            return;
        }
        Packet<?> packet = e.getPacket();
        if (packet instanceof C08PacketPlayerBlockPlacement) {
            C08PacketPlayerBlockPlacement place = (C08PacketPlayerBlockPlacement) packet;
            if (place.getPlacedBlockDirection() != 255) {
                c08ThisTick++;
                totalC08++;
            }
        } else if (packet instanceof S08PacketPlayerPosLook) {
            totalS08++;
        }
    }

    @EventTarget
    public void onTick(TickEvent e) {
        if (!isEnabled() || writer == null || mc.thePlayer == null || mc.theWorld == null) {
            return;
        }

        AutoBridge bridge = getAutoBridge();
        String phase = bridge != null ? bridge.getActivePhaseName() : "HUMAN";
        String mode = bridge != null ? bridge.getSelectedModeName() : "NONE";
        boolean diag = bridge != null && bridge.isDiagonalActive();

        float yaw = mc.thePlayer.rotationYaw;
        float pitch = mc.thePlayer.rotationPitch;
        float dYaw = hasPrevRot ? MathHelper.wrapAngleTo180_float(yaw - prevYaw) : 0.0f;
        float dPitch = hasPrevRot ? (pitch - prevPitch) : 0.0f;
        prevYaw = yaw;
        prevPitch = pitch;
        hasPrevRot = true;

        float fwd = mc.thePlayer.movementInput != null ? mc.thePlayer.movementInput.moveForward : 0.0f;
        float str = mc.thePlayer.movementInput != null ? mc.thePlayer.movementInput.moveStrafe : 0.0f;
        boolean sneak = mc.thePlayer.movementInput != null && mc.thePlayer.movementInput.sneak;
        boolean jump = mc.thePlayer.movementInput != null && mc.thePlayer.movementInput.jump;

        String line = String.format(
                Locale.US,
                "{\"t\":%d,\"ms\":%d,\"phase\":\"%s\",\"mode\":\"%s\",\"diag\":%b,\"x\":%.4f,\"y\":%.4f,\"z\":%.4f,"
                        + "\"vx\":%.4f,\"vy\":%.4f,\"vz\":%.4f,\"yaw\":%.3f,\"pitch\":%.3f,\"dyaw\":%.3f,\"dpitch\":%.3f,"
                        + "\"onGround\":%b,\"sprint\":%b,\"sneak\":%b,\"jump\":%b,\"fwd\":%.1f,\"str\":%.1f,\"c08\":%d,\"s08\":%d}",
                tickIndex++,
                System.currentTimeMillis(),
                phase,
                mode,
                diag,
                mc.thePlayer.posX,
                mc.thePlayer.posY,
                mc.thePlayer.posZ,
                mc.thePlayer.motionX,
                mc.thePlayer.motionY,
                mc.thePlayer.motionZ,
                yaw,
                pitch,
                dYaw,
                dPitch,
                mc.thePlayer.onGround,
                mc.thePlayer.isSprinting(),
                sneak,
                jump,
                fwd,
                str,
                c08ThisTick,
                totalS08
        );

        writer.println(line);
        if (tickIndex % 20 == 0) {
            writer.flush();
        }
        c08ThisTick = 0;
    }

    @EventTarget
    public void onRender2D(Render2DEvent e) {
        if (!isEnabled() || mc.thePlayer == null || mc.fontRendererObj == null) {
            return;
        }
        AutoBridge bridge = getAutoBridge();
        String phase = bridge != null ? bridge.getActivePhaseName() : "HUMAN";
        String hud = String.format(Locale.US, "BRIDGE REC [%s] C08: %d | S08: %d", phase, totalC08, totalS08);
        ScaledResolution sr = new ScaledResolution(mc);
        int width = mc.fontRendererObj.getStringWidth(hud);
        mc.fontRendererObj.drawStringWithShadow(hud, (sr.getScaledWidth() - width) / 2.0f, sr.getScaledHeight() - 58.0f, Color.GREEN.getRGB());
    }

    private AutoBridge getAutoBridge() {
        return Demise.INSTANCE.getModuleManager().getModule(AutoBridge.class);
    }
}
