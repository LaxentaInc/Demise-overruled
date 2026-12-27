package wtf.demise.features.modules.impl.misc;

import net.minecraft.block.Block;
import net.minecraft.block.BlockAir;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.item.ItemBlock;
import net.minecraft.item.ItemStack;
import net.minecraft.network.Packet;
import net.minecraft.network.PacketBuffer;
import net.minecraft.network.play.client.C00PacketKeepAlive;
import net.minecraft.network.play.client.C03PacketPlayer;
import net.minecraft.network.play.client.C08PacketPlayerBlockPlacement;
import net.minecraft.network.play.client.C09PacketHeldItemChange;
import net.minecraft.network.play.client.C0BPacketEntityAction;
import net.minecraft.network.play.client.C0FPacketConfirmTransaction;
import net.minecraft.network.play.server.S00PacketKeepAlive;
import net.minecraft.network.play.server.S08PacketPlayerPosLook;
import net.minecraft.network.play.server.S12PacketEntityVelocity;
import net.minecraft.network.play.server.S23PacketBlockChange;
import net.minecraft.network.play.server.S32PacketConfirmTransaction;
import net.minecraft.network.play.server.S3FPacketCustomPayload;
import net.minecraft.util.BlockPos;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.MathHelper;
import net.minecraft.util.MovingObjectPosition;
import net.minecraft.util.Vec3;
import org.lwjglx.input.Keyboard;
import org.lwjglx.input.Mouse;
import wtf.demise.Demise;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.packet.PacketEvent;
import wtf.demise.events.impl.player.UpdateEvent;
import wtf.demise.events.impl.render.Render2DEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.modules.impl.movement.TellyBridge;
import wtf.demise.features.modules.impl.movement.tellybridge.TellySubmodule.TellyConfig;
import wtf.demise.gui.font.Fonts;
import wtf.demise.utils.misc.ChatUtils;

import java.awt.*;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

@ModuleInfo(name = "TellyRecorder", description = "Full simulation-grade JSONL + summary recorder for telly physics, latency, raycasts, packets, and mouse curves.")
public class TellyRecorder extends Module {
    private static final int PRE_JUMP_RING_SIZE = 6;
    private static final int POST_CYCLE_TRACE_TICKS = 8;
    private static final int MAX_PENDING_TIMESTAMPS = 512;

    private PrintWriter summaryWriter = null;
    private PrintWriter traceWriter = null;
    private boolean isRecording = false;

    private long startNs = 0L;
    private long lastFrameNs = 0L;
    private long lastTickNs = 0L;
    private long lastFrameEmitNs = 0L;
    private float prevFrameYaw = 0.0f;
    private float prevFramePitch = 0.0f;
    private float prevTickYaw = 0.0f;
    private float prevTickPitch = 0.0f;

    private float bridgeYaw = 0.0f;
    private int bridgeY = 0;
    private boolean wasOnGround = true;
    private long lastLandNs = 0L;
    private int postCycleTicks = 0;

    private int cycleCounter = 0;
    private int chainBlocks = 0;
    private int bestChainBlocks = 0;
    private int totalSetbacks = 0;
    private int totalGhostBlocks = 0;
    private int traceLinesWritten = 0;

    private int s32Count = 0;
    private long lastS32Ns = 0L;
    private double s32IntervalSumMs = 0.0;
    private double s32IntervalMinMs = Double.MAX_VALUE;
    private double s32IntervalMaxMs = 0.0;
    private int s32IntervalCount = 0;
    private double lastS32IntervalMs = -1.0;

    private double c0fDelaySumMs = 0.0;
    private int c0fDelayCount = 0;
    private double keepAliveDelaySumMs = 0.0;
    private int keepAliveDelayCount = 0;

    private String serverBrand = "unknown";
    private final Map<BlockPos, Long> recentPlaces = new HashMap<BlockPos, Long>();
    private final Map<Long, Long> pendingS32Ns = new LinkedHashMap<Long, Long>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Long> eldest) {
            return size() > MAX_PENDING_TIMESTAMPS;
        }
    };
    private final Map<Integer, Long> pendingS00Ns = new LinkedHashMap<Integer, Long>() {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Integer, Long> eldest) {
            return size() > MAX_PENDING_TIMESTAMPS;
        }
    };
    private final Deque<String> preJumpTickRing = new ArrayDeque<String>(PRE_JUMP_RING_SIZE);
    private final Map<String, ActorStats> profileStats = new LinkedHashMap<String, ActorStats>();
    private CycleData activeCycle = null;

    private final ActorStats botStats = new ActorStats("BOT");
    private final ActorStats humanStats = new ActorStats("HUMAN");

    @Override
    public void onEnable() {
        if (mc.thePlayer == null || mc.theWorld == null) {
            return;
        }
        resetState();
        long nowNs = System.nanoTime();
        startNs = nowNs;
        lastFrameNs = nowNs;
        lastTickNs = nowNs;
        lastFrameEmitNs = nowNs;
        lastLandNs = nowNs;
        bridgeYaw = computeCardinalYaw(mc.thePlayer.rotationYaw);
        bridgeY = (int) Math.floor(mc.thePlayer.posY - 1.0);
        prevFrameYaw = mc.thePlayer.rotationYaw;
        prevFramePitch = mc.thePlayer.rotationPitch;
        prevTickYaw = mc.thePlayer.rotationYaw;
        prevTickPitch = mc.thePlayer.rotationPitch;
        wasOnGround = mc.thePlayer.onGround;

        try {
            File dir = Demise.INSTANCE.getMainDir();
            if (dir != null && !dir.exists() && !dir.mkdirs()) {
                ChatUtils.sendMessageClient("Failed to create recording dir: " + dir.getAbsolutePath());
                return;
            }
            File summaryFile = new File(dir, "telly_recording.txt");
            File traceFile = new File(dir, "telly_trace.jsonl");
            // overwrite both files on enable so each run stays one self-contained simulation dataset
            summaryWriter = new PrintWriter(new BufferedWriter(new FileWriter(summaryFile, false)), true);
            traceWriter = new PrintWriter(new BufferedWriter(new FileWriter(traceFile, false)), false);

            float gcd = getGcdStep();
            summaryWriter.println("=== TELLY BRIDGE LOG (BOT vs HUMAN) ===");
            summaryWriter.printf(Locale.ROOT, "#CONFIG bridgeYaw=%.1f mouseSens=%.3f degPerCount=%.5f pingMs=%d trace=%s%n",
                    bridgeYaw, mc.gameSettings.mouseSensitivity, gcd, getTabPingMs(), traceFile.getName());

            StringBuilder sb = new StringBuilder(384);
            sb.append("{\"ev\":\"session\"");
            appendField(sb, "tNs", 0L);
            appendField(sb, "wallIso", Instant.now().toString());
            appendField(sb, "playerId", mc.thePlayer.getEntityId());
            appendField(sb, "mouseSens", round5(mc.gameSettings.mouseSensitivity));
            appendField(sb, "gcd", round5(gcd));
            appendField(sb, "fov", round3(mc.gameSettings.fovSetting));
            appendField(sb, "displayW", mc.displayWidth);
            appendField(sb, "displayH", mc.displayHeight);
            appendField(sb, "pingMs", getTabPingMs());
            appendField(sb, "timer", mc.timer != null ? round2(mc.timer.timerSpeed) : 1.0);
            appendField(sb, "brand", serverBrand);
            appendField(sb, "bridgeYaw", round2(bridgeYaw));
            appendField(sb, "bridgeY", bridgeY);
            appendVec3(sb, "pos", mc.thePlayer.posX, mc.thePlayer.posY, mc.thePlayer.posZ);
            appendRot(sb, "rot", mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch);
            appendBridgeConfig(sb);
            sb.append('}');
            emitTrace(sb.toString());
            flushTrace();

            isRecording = true;
            ChatUtils.sendMessageClient("TellyRecorder started -> " + summaryFile.getName() + " + " + traceFile.getName());
        } catch (IOException e) {
            closeWriters();
            isRecording = false;
            ChatUtils.sendMessageClient("Failed to open telemetry files: " + e.getMessage());
        }
    }

    @Override
    public void onDisable() {
        isRecording = false;
        if (activeCycle != null) {
            finishCycle(activeCycle, "STOPPED");
            activeCycle = null;
        }
        if (summaryWriter != null || traceWriter != null) {
            writeSummary();
        }
        closeWriters();
        ChatUtils.sendMessageClient(String.format(Locale.ROOT,
                "TellyRecorder stopped. Best=%d blk | BOT=%d cyc | HUMAN=%d cyc | S08=%d | Trace=%d lines",
                bestChainBlocks, botStats.cycles, humanStats.cycles, totalSetbacks, traceLinesWritten));
    }

    private void closeWriters() {
        if (summaryWriter != null) {
            summaryWriter.flush();
            summaryWriter.close();
            summaryWriter = null;
        }
        if (traceWriter != null) {
            traceWriter.flush();
            traceWriter.close();
            traceWriter = null;
        }
    }

    private void resetState() {
        cycleCounter = 0;
        chainBlocks = 0;
        bestChainBlocks = 0;
        totalSetbacks = 0;
        totalGhostBlocks = 0;
        traceLinesWritten = 0;
        postCycleTicks = 0;
        s32Count = 0;
        lastS32Ns = 0L;
        s32IntervalSumMs = 0.0;
        s32IntervalMinMs = Double.MAX_VALUE;
        s32IntervalMaxMs = 0.0;
        s32IntervalCount = 0;
        lastS32IntervalMs = -1.0;
        c0fDelaySumMs = 0.0;
        c0fDelayCount = 0;
        keepAliveDelaySumMs = 0.0;
        keepAliveDelayCount = 0;
        serverBrand = "unknown";
        recentPlaces.clear();
        pendingS32Ns.clear();
        pendingS00Ns.clear();
        preJumpTickRing.clear();
        profileStats.clear();
        activeCycle = null;
        botStats.reset();
        humanStats.reset();
    }

    private void emitTrace(String json) {
        if (traceWriter == null) {
            return;
        }
        traceWriter.println(json);
        traceLinesWritten++;
    }

    private void flushTrace() {
        if (traceWriter != null) {
            traceWriter.flush();
        }
    }

    private long elapsedNs(long nowNs) {
        return Math.max(0L, nowNs - startNs);
    }

    private int getTabPingMs() {
        if (mc.getNetHandler() == null || mc.thePlayer == null) {
            return -1;
        }
        NetworkPlayerInfo info = mc.getNetHandler().getPlayerInfo(mc.thePlayer.getUniqueID());
        return info != null ? info.getResponseTime() : -1;
    }

    private String getActiveProfile() {
        if (!isBotActive()) {
            return "HUMAN";
        }
        TellyBridge tb = getModule(TellyBridge.class);
        if (tb != null && tb.isActive()) {
            return tb.getActiveProfileName();
        }
        return "BOT";
    }

    // bot mode is active whenever tellybridge controls inputs or both mouse buttons are held
    private boolean isBotActive() {
        TellyBridge tb = getModule(TellyBridge.class);
        if (tb != null && tb.isActive()) {
            return true;
        }
        return Mouse.isButtonDown(0) && Mouse.isButtonDown(1);
    }

    private static float computeCardinalYaw(float yaw) {
        return Math.round(yaw / 90.0f) * 90.0f;
    }

    // derives cardinal travel direction from horizontal velocity when moving so off-axis jumps keep true bridge yaw
    private float computeTakeoffBridgeYaw() {
        double hSpd = Math.hypot(mc.thePlayer.motionX, mc.thePlayer.motionZ);
        if (hSpd > 0.08) {
            float velYaw = (float) Math.toDegrees(Math.atan2(-mc.thePlayer.motionX, mc.thePlayer.motionZ));
            return computeCardinalYaw(velYaw);
        }
        return computeCardinalYaw(mc.thePlayer.rotationYaw);
    }

    private int countHotbarBlocks() {
        int total = 0;
        for (int i = 0; i < 9; i++) {
            ItemStack stack = mc.thePlayer.inventory.getStackInSlot(i);
            if (stack != null && stack.getItem() instanceof ItemBlock) {
                total += stack.stackSize;
            }
        }
        return total;
    }

    // builds a compact string of active movement keys matching virtual keybind states read this tick
    private String formatVirtualKeys() {
        StringBuilder sb = new StringBuilder();
        if (mc.gameSettings.keyBindForward.isKeyDown()) sb.append('W');
        if (mc.gameSettings.keyBindBack.isKeyDown()) sb.append('S');
        if (mc.gameSettings.keyBindLeft.isKeyDown()) sb.append('A');
        if (mc.gameSettings.keyBindRight.isKeyDown()) sb.append('D');
        if (mc.gameSettings.keyBindJump.isKeyDown()) sb.append('J');
        if (mc.gameSettings.keyBindSprint.isKeyDown()) sb.append('+');
        if (mc.gameSettings.keyBindSneak.isKeyDown()) sb.append('_');
        return sb.length() == 0 ? "-" : sb.toString();
    }

    // captures physical hardware key states so simulations separate real player input from bot overrides
    private String formatPhysicalKeys() {
        StringBuilder sb = new StringBuilder();
        if (isPhysKeyDown(mc.gameSettings.keyBindForward.getKeyCode())) sb.append('W');
        if (isPhysKeyDown(mc.gameSettings.keyBindBack.getKeyCode())) sb.append('S');
        if (isPhysKeyDown(mc.gameSettings.keyBindLeft.getKeyCode())) sb.append('A');
        if (isPhysKeyDown(mc.gameSettings.keyBindRight.getKeyCode())) sb.append('D');
        if (isPhysKeyDown(mc.gameSettings.keyBindJump.getKeyCode())) sb.append('J');
        if (isPhysKeyDown(mc.gameSettings.keyBindSprint.getKeyCode())) sb.append('+');
        if (isPhysKeyDown(mc.gameSettings.keyBindSneak.getKeyCode())) sb.append('_');
        return sb.length() == 0 ? "-" : sb.toString();
    }

    private static boolean isPhysKeyDown(int keyCode) {
        return keyCode >= 0 && keyCode < Keyboard.KEYBOARD_SIZE && Keyboard.isKeyDown(keyCode);
    }

    private float getGcdStep() {
        float sens = mc.gameSettings.mouseSensitivity * 0.6f + 0.2f;
        return sens * sens * sens * 8.0f * 0.15f;
    }

    private boolean isSolidAt(double x, int y, double z) {
        Block block = mc.theWorld.getBlockState(new BlockPos(x, y, z)).getBlock();
        return !(block instanceof BlockAir);
    }

    private void appendBridgeConfig(StringBuilder sb) {
        TellyBridge tb = getModule(TellyBridge.class);
        if (tb == null) {
            sb.append(",\"cfg\":null");
            return;
        }
        TellyConfig cfg = tb.getConfigSnapshot();
        sb.append(",\"cfg\":{");
        sb.append("\"mode\":\"").append(escapeJson(tb.getSelectedModeName())).append('"');
        sb.append(",\"active\":").append(tb.isActive());
        sb.append(",\"bothMouse\":").append(tb.isRequireBothMouse());
        sb.append(",\"turnSpeed\":").append(round2(cfg.turnSpeed));
        sb.append(",\"edgeThreshold\":").append(round3(cfg.edgeThreshold));
        sb.append(",\"aimRelax\":").append(round3(cfg.aimRelax));
        sb.append(",\"landPauseMs\":").append(round2(cfg.landPauseMs));
        sb.append('}');
    }

    // snapshots local block geometry around feet without mutating any world or raycast state
    private void appendEnvironmentProbes(StringBuilder sb, float activeBridgeYaw, int activeBridgeY) {
        double initRad = Math.toRadians(activeBridgeYaw);
        double fwdX = -Math.sin(initRad);
        double fwdZ = Math.cos(initRad);
        double rightX = -Math.cos(initRad);
        double rightZ = -Math.sin(initRad);
        double px = mc.thePlayer.posX;
        double pz = mc.thePlayer.posZ;
        int baseX = MathHelper.floor_double(px);
        int baseZ = MathHelper.floor_double(pz);

        sb.append(",\"env\":{");
        sb.append("\"u\":").append(isSolidAt(px, activeBridgeY, pz) ? 1 : 0);
        sb.append(",\"uB\":").append(isSolidAt(px, activeBridgeY - 1, pz) ? 1 : 0);
        sb.append(",\"a06\":").append(isSolidAt(px + fwdX * 0.06, activeBridgeY, pz + fwdZ * 0.06) ? 1 : 0);
        sb.append(",\"a20\":").append(isSolidAt(px + fwdX * 0.20, activeBridgeY, pz + fwdZ * 0.20) ? 1 : 0);
        sb.append(",\"a34\":").append(isSolidAt(px + fwdX * 0.34, activeBridgeY, pz + fwdZ * 0.34) ? 1 : 0);
        sb.append(",\"a56\":").append(isSolidAt(px + fwdX * 0.56, activeBridgeY, pz + fwdZ * 0.56) ? 1 : 0);
        sb.append(",\"b06\":").append(isSolidAt(px + fwdX * 0.06, activeBridgeY - 1, pz + fwdZ * 0.06) ? 1 : 0);
        sb.append(",\"b20\":").append(isSolidAt(px + fwdX * 0.20, activeBridgeY - 1, pz + fwdZ * 0.20) ? 1 : 0);
        sb.append(",\"b34\":").append(isSolidAt(px + fwdX * 0.34, activeBridgeY - 1, pz + fwdZ * 0.34) ? 1 : 0);
        sb.append(",\"upU\":").append(isSolidAt(px, activeBridgeY + 1, pz) ? 1 : 0);
        sb.append(",\"upA20\":").append(isSolidAt(px + fwdX * 0.20, activeBridgeY + 1, pz + fwdZ * 0.20) ? 1 : 0);
        sb.append(",\"upB1\":").append(isSolidAt(px - fwdX * 1.0, activeBridgeY + 1, pz - fwdZ * 1.0) ? 1 : 0);
        sb.append(",\"sL\":").append(isSolidAt(px - rightX * 1.0, activeBridgeY, pz - rightZ * 1.0) ? 1 : 0);
        sb.append(",\"sR\":").append(isSolidAt(px + rightX * 1.0, activeBridgeY, pz + rightZ * 1.0) ? 1 : 0);
        sb.append(",\"base\":[").append(baseX).append(',').append(activeBridgeY).append(',').append(baseZ).append(']');
        // sparse solid offsets around feet let offline python replay rebuild exact collision and raycast voxels
        sb.append(",\"vox\":[");
        boolean first = true;
        for (int dy = -1; dy <= 1; dy++) {
            int wy = activeBridgeY + dy;
            for (int dx = -2; dx <= 2; dx++) {
                int wx = baseX + dx;
                for (int dz = -2; dz <= 2; dz++) {
                    int wz = baseZ + dz;
                    if (!(mc.theWorld.getBlockState(new BlockPos(wx, wy, wz)).getBlock() instanceof BlockAir)) {
                        if (!first) sb.append(',');
                        sb.append('[').append(dx).append(',').append(dy).append(',').append(dz).append(']');
                        first = false;
                    }
                }
            }
        }
        sb.append("]}");
    }

    private void appendRay(StringBuilder sb) {
        MovingObjectPosition mop = mc.objectMouseOver;
        if (mop == null || mop.typeOfHit == MovingObjectPosition.MovingObjectType.MISS) {
            sb.append(",\"ray\":{\"t\":\"MISS\"}");
            return;
        }
        if (mop.typeOfHit == MovingObjectPosition.MovingObjectType.ENTITY) {
            sb.append(",\"ray\":{\"t\":\"ENT\"}");
            return;
        }
        BlockPos bp = mop.getBlockPos();
        EnumFacing face = mop.sideHit;
        double u = 0.5;
        double v = 0.5;
        double hx = 0.0, hy = 0.0, hz = 0.0, dist = -1.0;
        if (mop.hitVec != null) {
            Vec3 hit = mop.hitVec;
            hx = hit.xCoord;
            hy = hit.yCoord;
            hz = hit.zCoord;
            double[] uv = computeFaceUv(bp, face, hit);
            u = uv[0];
            v = uv[1];
            double eyeY = mc.thePlayer.posY + mc.thePlayer.getEyeHeight();
            double ddx = hx - mc.thePlayer.posX;
            double ddy = hy - eyeY;
            double ddz = hz - mc.thePlayer.posZ;
            dist = Math.sqrt(ddx * ddx + ddy * ddy + ddz * ddz);
        }
        sb.append(",\"ray\":{\"t\":\"BLK\"");
        sb.append(",\"p\":[").append(bp.getX()).append(',').append(bp.getY()).append(',').append(bp.getZ()).append(']');
        sb.append(",\"f\":\"").append(face != null ? face.getName() : "none").append('"');
        appendVec3(sb, "h", hx, hy, hz);
        sb.append(",\"uv\":[").append(round3(u)).append(',').append(round3(v)).append(']');
        sb.append(",\"d\":").append(round3(dist));
        sb.append('}');
    }

    private static double[] computeFaceUv(BlockPos blockPos, EnumFacing dir, Vec3 hit) {
        double lx = MathHelper.clamp_double(hit.xCoord - blockPos.getX(), 0.0, 1.0);
        double ly = MathHelper.clamp_double(hit.yCoord - blockPos.getY(), 0.0, 1.0);
        double lz = MathHelper.clamp_double(hit.zCoord - blockPos.getZ(), 0.0, 1.0);
        if (dir == EnumFacing.UP || dir == EnumFacing.DOWN) {
            return new double[]{lx, lz};
        }
        if (dir == EnumFacing.NORTH || dir == EnumFacing.SOUTH) {
            return new double[]{lx, ly};
        }
        return new double[]{lz, ly};
    }

    private String buildTickJson(long nowNs, float tickDYaw, float tickDPit, boolean bot, String profile, int cycId) {
        double dtMs = lastTickNs > 0L ? (nowNs - lastTickNs) / 1_000_000.0 : -1.0;
        StringBuilder sb = new StringBuilder(512);
        sb.append("{\"ev\":\"tick\"");
        appendField(sb, "cyc", cycId);
        appendField(sb, "tNs", elapsedNs(nowNs));
        appendField(sb, "tick", mc.thePlayer.ticksExisted);
        appendField(sb, "dtMs", round2(dtMs));
        appendField(sb, "act", bot ? "BOT" : "HUMAN");
        appendField(sb, "prof", profile);
        appendField(sb, "pingMs", getTabPingMs());
        appendField(sb, "timer", mc.timer != null ? round2(mc.timer.timerSpeed) : 1.0);
        appendField(sb, "s32Ms", round2(lastS32IntervalMs));
        appendVec3(sb, "pos", mc.thePlayer.posX, mc.thePlayer.posY, mc.thePlayer.posZ);
        appendVec3(sb, "prevPos", mc.thePlayer.lastTickPosX, mc.thePlayer.lastTickPosY, mc.thePlayer.lastTickPosZ);
        appendVec3(sb, "v", mc.thePlayer.motionX, mc.thePlayer.motionY, mc.thePlayer.motionZ);
        appendRot(sb, "rot", mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch);
        appendRot(sb, "dRot", tickDYaw, tickDPit);
        appendField(sb, "gnd", mc.thePlayer.onGround ? 1 : 0);
        appendField(sb, "spr", mc.thePlayer.isSprinting() ? 1 : 0);
        appendField(sb, "snk", mc.thePlayer.isSneaking() ? 1 : 0);
        appendField(sb, "use", mc.thePlayer.isUsingItem() ? 1 : 0);
        appendField(sb, "fall", round3(mc.thePlayer.fallDistance));
        appendField(sb, "eyeH", round3(mc.thePlayer.getEyeHeight()));
        appendField(sb, "slot", mc.thePlayer.inventory.currentItem);
        appendField(sb, "keys", formatVirtualKeys());
        appendField(sb, "phys", formatPhysicalKeys());
        appendField(sb, "lmb", Mouse.isButtonDown(0) ? 1 : 0);
        appendField(sb, "rmb", Mouse.isButtonDown(1) ? 1 : 0);
        float mf = mc.thePlayer.movementInput != null ? mc.thePlayer.movementInput.moveForward : 0.0f;
        float ms = mc.thePlayer.movementInput != null ? mc.thePlayer.movementInput.moveStrafe : 0.0f;
        boolean mj = mc.thePlayer.movementInput != null && mc.thePlayer.movementInput.jump;
        boolean msn = mc.thePlayer.movementInput != null && mc.thePlayer.movementInput.sneak;
        sb.append(",\"in\":[").append(round3(mf)).append(',').append(round3(ms)).append(',').append(mj ? 1 : 0).append(',').append(msn ? 1 : 0).append(']');
        appendField(sb, "bYaw", round1(bridgeYaw));
        appendField(sb, "bY", bridgeY);
        appendRay(sb);
        appendEnvironmentProbes(sb, bridgeYaw, bridgeY);
        sb.append('}');
        return sb.toString();
    }

    @EventTarget
    public void onUpdate(UpdateEvent e) {
        if (!isRecording || mc.thePlayer == null || mc.theWorld == null) {
            return;
        }

        long nowNs = System.nanoTime();
        boolean onGround = mc.thePlayer.onGround;
        boolean bot = isBotActive();
        String profile = getActiveProfile();

        float tickDYaw = mc.thePlayer.rotationYaw - prevTickYaw;
        float tickDPit = mc.thePlayer.rotationPitch - prevTickPitch;
        prevTickYaw = mc.thePlayer.rotationYaw;
        prevTickPitch = mc.thePlayer.rotationPitch;

        if (wasOnGround && !onGround) {
            // finalize previous cycle return tracking right before starting the next takeoff cycle
            if (activeCycle != null) {
                finishCycle(activeCycle, "CHAIN");
                activeCycle = null;
            }
            if (Math.abs(mc.thePlayer.motionY) > 0.15 || mc.thePlayer.posY > bridgeY + 1.02) {
                // flush buffered pre-jump approach ticks so python sims see exact runway speed and edge approach
                while (!preJumpTickRing.isEmpty()) {
                    emitTrace(preJumpTickRing.pollFirst());
                }
                bridgeYaw = computeTakeoffBridgeYaw();
                long pauseMs = Math.round((nowNs - lastLandNs) / 1_000_000.0);
                float jumpYawErr = Math.abs(MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - bridgeYaw));
                activeCycle = new CycleData(++cycleCounter, bot ? "BOT" : "HUMAN", profile, nowNs, pauseMs, jumpYawErr, mc.thePlayer.rotationYaw, bridgeYaw, bridgeY);
                emitCycleStart(activeCycle, nowNs);
                if (summaryWriter != null) {
                    double hSpd = Math.hypot(mc.thePlayer.motionX, mc.thePlayer.motionZ);
                    summaryWriter.printf(Locale.ROOT,
                            "#JUMP cyc=%d act=%s prof=%s bYaw=%.0f pause=%dms yaw=%.1f pit=%.1f relYaw=%.1f keys=%s spd=%.3f v=(%.3f,%.3f,%.3f)%n",
                            activeCycle.id, activeCycle.actor, activeCycle.profile, activeCycle.bridgeYaw, pauseMs,
                            mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch,
                            MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - activeCycle.bridgeYaw),
                            formatVirtualKeys(), hSpd, mc.thePlayer.motionX, mc.thePlayer.motionY, mc.thePlayer.motionZ);
                }
            }
        }

        int traceCycId = activeCycle != null ? activeCycle.id : 0;
        String tickJson = buildTickJson(nowNs, tickDYaw, tickDPit, bot, profile, traceCycId);
        if (activeCycle != null || bot || postCycleTicks > 0) {
            emitTrace(tickJson);
            if (activeCycle == null && postCycleTicks > 0) {
                postCycleTicks--;
            }
        } else {
            if (preJumpTickRing.size() >= PRE_JUMP_RING_SIZE) {
                preJumpTickRing.pollFirst();
            }
            preJumpTickRing.addLast(tickJson);
        }
        lastTickNs = nowNs;

        if (activeCycle != null) {
            if (bot) {
                activeCycle.actor = "BOT";
                activeCycle.profile = profile;
            }
            activeCycle.recordTick(tickDYaw, tickDPit, mc.thePlayer.rotationYaw, activeCycle.bridgeYaw, onGround);

            if (!wasOnGround && onGround) {
                lastLandNs = nowNs;
                int newBridgeY = (int) Math.floor(mc.thePlayer.posY - 1.0);
                int yDelta = newBridgeY - activeCycle.startBridgeY;
                if (yDelta > activeCycle.maxYGain) {
                    activeCycle.maxYGain = yDelta;
                }
                bridgeY = newBridgeY;
                activeCycle.landed = true;
                activeCycle.landNs = nowNs;
                activeCycle.landYawErr = Math.abs(MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - activeCycle.bridgeYaw));
                long airMs = Math.round((nowNs - activeCycle.takeoffNs) / 1_000_000.0);
                emitLand(activeCycle, nowNs, airMs, newBridgeY, yDelta);
                if (summaryWriter != null) {
                    double hSpd = Math.hypot(mc.thePlayer.motionX, mc.thePlayer.motionZ);
                    summaryWriter.printf(Locale.ROOT,
                            "#LAND cyc=%d act=%s air=%dms dy=%d yaw=%.1f pit=%.1f relYaw=%.1f keys=%s spd=%.3f v=(%.3f,%.3f,%.3f)%n",
                            activeCycle.id, activeCycle.actor, airMs, yDelta,
                            mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch,
                            MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - activeCycle.bridgeYaw),
                            formatVirtualKeys(), hSpd, mc.thePlayer.motionX, mc.thePlayer.motionY, mc.thePlayer.motionZ);
                }
            } else if (!onGround && mc.thePlayer.posY < activeCycle.startBridgeY - 2.0) {
                finishCycle(activeCycle, "FELL");
                activeCycle = null;
                chainBlocks = 0;
                postCycleTicks = POST_CYCLE_TRACE_TICKS;
            } else if (activeCycle.landed && ((nowNs - activeCycle.landNs >= 450_000_000L) || activeCycle.returnComplete)) {
                finishCycle(activeCycle, "CHAIN");
                activeCycle = null;
                postCycleTicks = POST_CYCLE_TRACE_TICKS;
            }
        } else if (onGround) {
            bridgeY = (int) Math.floor(mc.thePlayer.posY - 1.0);
            if (!wasOnGround) {
                lastLandNs = nowNs;
            }
            // reset chain counter if the player stopped bridging on ground for over 1.8s
            if (nowNs - lastLandNs > 1_800_000_000L) {
                chainBlocks = 0;
            }
        }

        wasOnGround = onGround;
    }

    private void emitCycleStart(CycleData c, long nowNs) {
        StringBuilder sb = new StringBuilder(384);
        sb.append("{\"ev\":\"cycle_start\"");
        appendField(sb, "cyc", c.id);
        appendField(sb, "tNs", elapsedNs(nowNs));
        appendField(sb, "tick", mc.thePlayer.ticksExisted);
        appendField(sb, "act", c.actor);
        appendField(sb, "prof", c.profile);
        appendField(sb, "pingMs", getTabPingMs());
        appendField(sb, "s32AvgMs", round2(getAvgS32Ms()));
        appendField(sb, "s32LastMs", round2(lastS32IntervalMs));
        appendField(sb, "bYaw", round1(c.bridgeYaw));
        appendField(sb, "bY", c.startBridgeY);
        appendField(sb, "pauseMs", c.landPauseMs);
        appendField(sb, "jumpErr", round2(c.jumpYawErr));
        appendField(sb, "blocks", countHotbarBlocks());
        appendField(sb, "slot", mc.thePlayer.inventory.currentItem);
        appendVec3(sb, "pos", mc.thePlayer.posX, mc.thePlayer.posY, mc.thePlayer.posZ);
        appendVec3(sb, "v", mc.thePlayer.motionX, mc.thePlayer.motionY, mc.thePlayer.motionZ);
        appendRot(sb, "rot", mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch);
        appendField(sb, "keys", formatVirtualKeys());
        appendField(sb, "phys", formatPhysicalKeys());
        appendBridgeConfig(sb);
        sb.append('}');
        emitTrace(sb.toString());
    }

    private void emitLand(CycleData c, long nowNs, long airMs, int landBridgeY, int yDelta) {
        StringBuilder sb = new StringBuilder(256);
        sb.append("{\"ev\":\"land\"");
        appendField(sb, "cyc", c.id);
        appendField(sb, "tNs", elapsedNs(nowNs));
        appendField(sb, "tick", mc.thePlayer.ticksExisted);
        appendField(sb, "airMs", airMs);
        appendField(sb, "bY", landBridgeY);
        appendField(sb, "dy", yDelta);
        appendField(sb, "landErr", round2(c.landYawErr));
        appendVec3(sb, "pos", mc.thePlayer.posX, mc.thePlayer.posY, mc.thePlayer.posZ);
        appendVec3(sb, "v", mc.thePlayer.motionX, mc.thePlayer.motionY, mc.thePlayer.motionZ);
        appendRot(sb, "rot", mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch);
        appendField(sb, "keys", formatVirtualKeys());
        sb.append('}');
        emitTrace(sb.toString());
    }

    @EventTarget
    public void onRender2D(Render2DEvent e) {
        if (!isRecording || mc.thePlayer == null || mc.theWorld == null || mc.gameSettings == null) {
            return;
        }

        long nowNs = System.nanoTime();
        float dtSec = Math.max(0.0005f, (nowNs - lastFrameNs) / 1_000_000_000.0f);
        lastFrameNs = nowNs;

        float dYaw = mc.thePlayer.rotationYaw - prevFrameYaw;
        float dPit = mc.thePlayer.rotationPitch - prevFramePitch;
        prevFrameYaw = mc.thePlayer.rotationYaw;
        prevFramePitch = mc.thePlayer.rotationPitch;

        float degS = (float) Math.hypot(dYaw, dPit) / dtSec;
        float gcd = Math.max(0.0001f, getGcdStep());
        float countsS = ((float) Math.hypot(dYaw, dPit) / gcd) / dtSec;

        CycleData localCycle = activeCycle;
        if (localCycle != null) {
            localCycle.recordFrame(nowNs, dYaw, dPit, degS, countsS, mc.thePlayer.rotationYaw);
        }

        boolean bot = isBotActive();
        if (localCycle != null || bot) {
            boolean moved = Math.abs(dYaw) >= 0.001f || Math.abs(dPit) >= 0.001f;
            if (moved || (nowNs - lastFrameEmitNs >= 30_000_000L)) {
                lastFrameEmitNs = nowNs;
                StringBuilder sb = new StringBuilder(192);
                sb.append("{\"ev\":\"rot\"");
                appendField(sb, "cyc", localCycle != null ? localCycle.id : 0);
                appendField(sb, "tNs", elapsedNs(nowNs));
                appendField(sb, "tick", mc.thePlayer.ticksExisted);
                appendField(sb, "dtMs", round2(dtMsFromSec(dtSec)));
                appendField(sb, "yaw", round4(mc.thePlayer.rotationYaw));
                appendField(sb, "pit", round4(mc.thePlayer.rotationPitch));
                appendField(sb, "dy", round4(dYaw));
                appendField(sb, "dp", round4(dPit));
                appendField(sb, "gcdY", round2(dYaw / gcd));
                appendField(sb, "gcdP", round2(dPit / gcd));
                appendField(sb, "degS", round1(degS));
                appendField(sb, "cntS", round1(countsS));
                appendField(sb, "lmb", Mouse.isButtonDown(0) ? 1 : 0);
                appendField(sb, "rmb", Mouse.isButtonDown(1) ? 1 : 0);
                sb.append('}');
                emitTrace(sb.toString());
            }
        }

        ScaledResolution sr = new ScaledResolution(mc);
        String act = bot ? ("BOT:" + getActiveProfile()) : "HUMAN";
        int color = bot ? new Color(255, 170, 60).getRGB() : Color.GREEN.getRGB();
        float tSpd = mc.timer != null ? mc.timer.timerSpeed : 1.0f;
        String slowSuffix = Math.abs(tSpd - 1.0f) > 0.02f ? String.format(Locale.ROOT, " | Slow: %.2fx", tSpd) : "";
        String hud = String.format(Locale.ROOT, "TELLY REC [%s] Chain: %d | Best: %d | S08: %d | Ghost: %d | Ping: %dms%s",
                act, chainBlocks, bestChainBlocks, totalSetbacks, totalGhostBlocks, getTabPingMs(), slowSuffix);
        if (Fonts.interMedium != null && Fonts.interMedium.get(15) != null) {
            Fonts.interMedium.get(15).drawStringWithShadow(hud, sr.getScaledWidth() / 2.0f - 165, sr.getScaledHeight() - 62, color);
        }
    }

    private static double dtMsFromSec(float dtSec) {
        return dtSec * 1000.0;
    }

    @EventTarget
    public void onPacket(PacketEvent e) {
        if (!isRecording || mc.thePlayer == null || mc.theWorld == null) {
            return;
        }
        Packet<?> packet = e.getPacket();
        long nowNs = System.nanoTime();
        boolean tracingCycle = activeCycle != null || isBotActive() || postCycleTicks > 0;
        int cycId = activeCycle != null ? activeCycle.id : 0;

        if (e.getState() == PacketEvent.State.OUTGOING) {
            if (packet instanceof C03PacketPlayer && tracingCycle) {
                C03PacketPlayer c03 = (C03PacketPlayer) packet;
                String kind = c03.isMoving() ? (c03.getRotating() ? "C06" : "C04") : (c03.getRotating() ? "C05" : "C03");
                StringBuilder sb = new StringBuilder(192);
                sb.append("{\"ev\":\"pkt\",\"dir\":\"out\"");
                appendField(sb, "k", kind);
                appendField(sb, "cyc", cycId);
                appendField(sb, "tNs", elapsedNs(nowNs));
                appendField(sb, "tick", mc.thePlayer.ticksExisted);
                appendField(sb, "gnd", c03.isOnGround() ? 1 : 0);
                if (c03.isMoving()) {
                    appendVec3(sb, "pos", c03.getPositionX(), c03.getPositionY(), c03.getPositionZ());
                }
                if (c03.getRotating()) {
                    appendRot(sb, "rot", c03.getYaw(), c03.getPitch());
                }
                sb.append('}');
                emitTrace(sb.toString());
            } else if (packet instanceof C0BPacketEntityAction && tracingCycle) {
                C0BPacketEntityAction c0b = (C0BPacketEntityAction) packet;
                StringBuilder sb = new StringBuilder(128);
                sb.append("{\"ev\":\"pkt\",\"dir\":\"out\",\"k\":\"C0B\"");
                appendField(sb, "cyc", cycId);
                appendField(sb, "tNs", elapsedNs(nowNs));
                appendField(sb, "tick", mc.thePlayer.ticksExisted);
                appendField(sb, "act", c0b.getAction() != null ? c0b.getAction().name() : "NULL");
                sb.append('}');
                emitTrace(sb.toString());
            } else if (packet instanceof C09PacketHeldItemChange && tracingCycle) {
                C09PacketHeldItemChange c09 = (C09PacketHeldItemChange) packet;
                StringBuilder sb = new StringBuilder(96);
                sb.append("{\"ev\":\"pkt\",\"dir\":\"out\",\"k\":\"C09\"");
                appendField(sb, "cyc", cycId);
                appendField(sb, "tNs", elapsedNs(nowNs));
                appendField(sb, "tick", mc.thePlayer.ticksExisted);
                appendField(sb, "slot", c09.getSlotId());
                sb.append('}');
                emitTrace(sb.toString());
            } else if (packet instanceof C0FPacketConfirmTransaction) {
                C0FPacketConfirmTransaction c0f = (C0FPacketConfirmTransaction) packet;
                long key = txKey(c0f.getWindowId(), c0f.getUid());
                Long sentAt = pendingS32Ns.remove(key);
                double delayMs = sentAt != null ? (nowNs - sentAt) / 1_000_000.0 : -1.0;
                if (delayMs >= 0.0 && delayMs < 2000.0) {
                    c0fDelaySumMs += delayMs;
                    c0fDelayCount++;
                }
                if (tracingCycle) {
                    StringBuilder sb = new StringBuilder(128);
                    sb.append("{\"ev\":\"pkt\",\"dir\":\"out\",\"k\":\"C0F\"");
                    appendField(sb, "cyc", cycId);
                    appendField(sb, "tNs", elapsedNs(nowNs));
                    appendField(sb, "win", c0f.getWindowId());
                    appendField(sb, "uid", c0f.getUid());
                    appendField(sb, "delayMs", round2(delayMs));
                    sb.append('}');
                    emitTrace(sb.toString());
                }
            } else if (packet instanceof C00PacketKeepAlive) {
                C00PacketKeepAlive c00 = (C00PacketKeepAlive) packet;
                Long recvAt = pendingS00Ns.remove(c00.getKey());
                double delayMs = recvAt != null ? (nowNs - recvAt) / 1_000_000.0 : -1.0;
                if (delayMs >= 0.0 && delayMs < 5000.0) {
                    keepAliveDelaySumMs += delayMs;
                    keepAliveDelayCount++;
                }
            } else if (packet instanceof C08PacketPlayerBlockPlacement) {
                handleOutgoingPlacement((C08PacketPlayerBlockPlacement) packet, nowNs);
            }
            return;
        }

        if (packet instanceof S08PacketPlayerPosLook) {
            S08PacketPlayerPosLook s08 = (S08PacketPlayerPosLook) packet;
            totalSetbacks++;
            double dx = s08.getX() - mc.thePlayer.posX;
            double dy = s08.getY() - mc.thePlayer.posY;
            double dz = s08.getZ() - mc.thePlayer.posZ;
            double dist = Math.hypot(dx, dz);
            String prof = activeCycle != null ? activeCycle.profile : getActiveProfile();
            if (activeCycle != null) {
                activeCycle.s08Count++;
            }
            StringBuilder sb = new StringBuilder(288);
            sb.append("{\"ev\":\"pkt\",\"dir\":\"in\",\"k\":\"S08\"");
            appendField(sb, "cyc", cycId);
            appendField(sb, "tNs", elapsedNs(nowNs));
            appendField(sb, "tick", mc.thePlayer.ticksExisted);
            appendField(sb, "act", isBotActive() ? "BOT" : "HUMAN");
            appendField(sb, "prof", prof);
            appendVec3(sb, "srv", s08.getX(), s08.getY(), s08.getZ());
            appendRot(sb, "srvRot", s08.getYaw(), s08.getPitch());
            appendVec3(sb, "cli", mc.thePlayer.posX, mc.thePlayer.posY, mc.thePlayer.posZ);
            appendRot(sb, "cliRot", mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch);
            appendVec3(sb, "d", dx, dy, dz);
            appendField(sb, "dist", round3(dist));
            appendField(sb, "flags", s08.func_179834_f().toString());
            appendField(sb, "gnd", mc.thePlayer.onGround ? 1 : 0);
            sb.append('}');
            emitTrace(sb.toString());
            flushTrace();

            if (summaryWriter != null) {
                summaryWriter.printf(Locale.ROOT,
                        "#WARN cyc=%d act=%s prof=%s S08_SETBACK dist=%.2f d=(%.2f,%.2f,%.2f) srv=(%.2f,%.2f,%.2f) srvRot=(%.1f,%.1f) cliRot=(%.1f,%.1f) flags=%s gnd=%s%n",
                        cycId, isBotActive() ? "BOT" : "HUMAN", prof,
                        dist, dx, dy, dz, s08.getX(), s08.getY(), s08.getZ(),
                        s08.getYaw(), s08.getPitch(), mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch,
                        s08.func_179834_f().toString(), mc.thePlayer.onGround);
            }
        } else if (packet instanceof S23PacketBlockChange) {
            S23PacketBlockChange s23 = (S23PacketBlockChange) packet;
            BlockPos bp = s23.getBlockPosition();
            boolean isAir = s23.getBlockState().getBlock() instanceof BlockAir;
            Long placedAtNs = recentPlaces.get(bp);
            boolean wasRecent = placedAtNs != null;
            long ageMs = wasRecent ? Math.round((nowNs - placedAtNs) / 1_000_000.0) : -1L;
            if (wasRecent && isAir && ageMs <= 2500L) {
                recentPlaces.remove(bp);
                totalGhostBlocks++;
                if (activeCycle != null) {
                    activeCycle.ghostCount++;
                }
                String prof = activeCycle != null ? activeCycle.profile : getActiveProfile();
                if (summaryWriter != null) {
                    summaryWriter.printf(Locale.ROOT, "#AC_GHOST cyc=%d act=%s prof=%s pos=(%d,%d,%d) after=%dms%n",
                            cycId, isBotActive() ? "BOT" : "HUMAN", prof, bp.getX(), bp.getY(), bp.getZ(), ageMs);
                }
            }
            if (wasRecent || tracingCycle) {
                StringBuilder sb = new StringBuilder(192);
                sb.append("{\"ev\":\"pkt\",\"dir\":\"in\",\"k\":\"S23\"");
                appendField(sb, "cyc", cycId);
                appendField(sb, "tNs", elapsedNs(nowNs));
                appendField(sb, "tick", mc.thePlayer.ticksExisted);
                sb.append(",\"pos\":[").append(bp.getX()).append(',').append(bp.getY()).append(',').append(bp.getZ()).append(']');
                appendField(sb, "air", isAir ? 1 : 0);
                appendField(sb, "recent", wasRecent ? 1 : 0);
                appendField(sb, "ageMs", ageMs);
                sb.append('}');
                emitTrace(sb.toString());
            }
        } else if (packet instanceof S12PacketEntityVelocity) {
            S12PacketEntityVelocity s12 = (S12PacketEntityVelocity) packet;
            if (s12.getEntityID() == mc.thePlayer.getEntityId()) {
                StringBuilder sb = new StringBuilder(160);
                sb.append("{\"ev\":\"pkt\",\"dir\":\"in\",\"k\":\"S12\"");
                appendField(sb, "cyc", cycId);
                appendField(sb, "tNs", elapsedNs(nowNs));
                appendField(sb, "tick", mc.thePlayer.ticksExisted);
                appendVec3(sb, "v", s12.getMotionX() / 8000.0, s12.getMotionY() / 8000.0, s12.getMotionZ() / 8000.0);
                sb.append('}');
                emitTrace(sb.toString());
            }
        } else if (packet instanceof S32PacketConfirmTransaction) {
            S32PacketConfirmTransaction s32 = (S32PacketConfirmTransaction) packet;
            pendingS32Ns.put(txKey(s32.getWindowId(), s32.getActionNumber()), nowNs);
            s32Count++;
            if (lastS32Ns > 0L) {
                double ivMs = (nowNs - lastS32Ns) / 1_000_000.0;
                if (ivMs > 0.0 && ivMs < 2000.0) {
                    lastS32IntervalMs = ivMs;
                    s32IntervalSumMs += ivMs;
                    if (ivMs < s32IntervalMinMs) s32IntervalMinMs = ivMs;
                    if (ivMs > s32IntervalMaxMs) s32IntervalMaxMs = ivMs;
                    s32IntervalCount++;
                }
            }
            lastS32Ns = nowNs;
        } else if (packet instanceof S00PacketKeepAlive) {
            S00PacketKeepAlive s00 = (S00PacketKeepAlive) packet;
            pendingS00Ns.put(s00.func_149134_c(), nowNs);
        } else if (packet instanceof S3FPacketCustomPayload) {
            S3FPacketCustomPayload payload = (S3FPacketCustomPayload) packet;
            if ("MC|Brand".equals(payload.getChannelName()) && payload.getBufferData() != null) {
                try {
                    // wrap a duplicated buffer so downstream brand listeners still receive untouched bytes
                    serverBrand = new PacketBuffer(payload.getBufferData().duplicate()).readStringFromBuffer(64);
                } catch (Exception ex) {
                    if (summaryWriter != null) {
                        summaryWriter.printf(Locale.ROOT, "#WARN BRAND_READ_ERROR msg=%s%n", ex.getMessage());
                    }
                    StringBuilder sb = new StringBuilder(128);
                    sb.append("{\"ev\":\"warn\",\"k\":\"BRAND_READ_ERROR\"");
                    appendField(sb, "msg", String.valueOf(ex.getMessage()));
                    sb.append('}');
                    emitTrace(sb.toString());
                }
            }
        }
    }

    private void handleOutgoingPlacement(C08PacketPlayerBlockPlacement p, long nowNs) {
        if (p.getPosition() == null || p.getPlacedBlockDirection() == 255 || p.getStack() == null) {
            return;
        }
        EnumFacing dir = EnumFacing.getFront(p.getPlacedBlockDirection());
        BlockPos anchor = p.getPosition();
        BlockPos placed = anchor.offset(dir);
        boolean targetWasAir = mc.theWorld.getBlockState(placed).getBlock() instanceof BlockAir;
        double u = p.getPlacedBlockOffsetX();
        double v = p.getPlacedBlockOffsetY();
        double offZ = p.getPlacedBlockOffsetZ();
        MovingObjectPosition mop = mc.objectMouseOver;
        if (mop != null && mop.hitVec != null) {
            double[] uv = computeFaceUv(anchor, dir, mop.hitVec);
            u = uv[0];
            v = uv[1];
        }

        if (targetWasAir) {
            chainBlocks++;
            if (chainBlocks > bestChainBlocks) {
                bestChainBlocks = chainBlocks;
            }
            recentPlaces.put(placed, nowNs);
            if (activeCycle != null) {
                activeCycle.recordPlace(u, v, mc.thePlayer.rotationPitch, placed.getY() - activeCycle.startBridgeY, dir);
            }
        }

        int cycId = activeCycle != null ? activeCycle.id : 0;
        long airMs = activeCycle != null ? Math.round((nowNs - activeCycle.takeoffNs) / 1_000_000.0) : -1L;
        StringBuilder sb = new StringBuilder(320);
        sb.append("{\"ev\":\"pkt\",\"dir\":\"out\",\"k\":\"C08\"");
        appendField(sb, "cyc", cycId);
        appendField(sb, "tNs", elapsedNs(nowNs));
        appendField(sb, "tick", mc.thePlayer.ticksExisted);
        appendField(sb, "airMs", airMs);
        appendField(sb, "act", activeCycle != null ? activeCycle.actor : (isBotActive() ? "BOT" : "HUMAN"));
        sb.append(",\"anchor\":[").append(anchor.getX()).append(',').append(anchor.getY()).append(',').append(anchor.getZ()).append(']');
        sb.append(",\"placed\":[").append(placed.getX()).append(',').append(placed.getY()).append(',').append(placed.getZ()).append(']');
        appendField(sb, "face", dir.getName());
        appendField(sb, "dirIdx", p.getPlacedBlockDirection());
        appendField(sb, "wasAir", targetWasAir ? 1 : 0);
        sb.append(",\"off\":[").append(round3(p.getPlacedBlockOffsetX())).append(',').append(round3(p.getPlacedBlockOffsetY())).append(',').append(round3(offZ)).append(']');
        sb.append(",\"uv\":[").append(round3(u)).append(',').append(round3(v)).append(']');
        appendRot(sb, "rot", mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch);
        appendVec3(sb, "pos", mc.thePlayer.posX, mc.thePlayer.posY, mc.thePlayer.posZ);
        appendVec3(sb, "v", mc.thePlayer.motionX, mc.thePlayer.motionY, mc.thePlayer.motionZ);
        appendField(sb, "gnd", mc.thePlayer.onGround ? 1 : 0);
        appendField(sb, "slot", mc.thePlayer.inventory.currentItem);
        sb.append('}');
        emitTrace(sb.toString());

        if (targetWasAir && activeCycle != null && summaryWriter != null) {
            double hSpd = Math.hypot(mc.thePlayer.motionX, mc.thePlayer.motionZ);
            summaryWriter.printf(Locale.ROOT,
                    "#PLACE cyc=%d act=%s air=%dms pos=(%d,%d,%d) dy=%d yaw=%.1f pit=%.1f relYaw=%.1f keys=%s spd=%.3f v=(%.3f,%.3f,%.3f) face=%s uv=(%.2f,%.2f) gnd=%s%n",
                    activeCycle.id, activeCycle.actor, airMs,
                    placed.getX(), placed.getY(), placed.getZ(), placed.getY() - activeCycle.startBridgeY,
                    mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch,
                    MathHelper.wrapAngleTo180_float(mc.thePlayer.rotationYaw - activeCycle.bridgeYaw),
                    formatVirtualKeys(), hSpd, mc.thePlayer.motionX, mc.thePlayer.motionY, mc.thePlayer.motionZ,
                    dir.getName(), u, v, mc.thePlayer.onGround);
        }
    }

    private void finishCycle(CycleData c, String outcome) {
        ActorStats stats = "BOT".equals(c.actor) ? botStats : humanStats;
        stats.absorb(c, outcome);
        ActorStats pStats = profileStats.computeIfAbsent(c.profile, ActorStats::new);
        pStats.absorb(c, outcome);

        String outDirStr = c.turnOutSign > 0 ? "R" : (c.turnOutSign < 0 ? "L" : "-");
        String backDirStr = c.turnBackSign > 0 ? "R" : (c.turnBackSign < 0 ? "L" : "-");
        long outDur = c.turnOutEndNs > c.turnOutStartNs ? Math.round((c.turnOutEndNs - c.turnOutStartNs) / 1_000_000.0) : 0L;
        long backDur = c.turnBackEndNs > c.turnBackStartNs ? Math.round((c.turnBackEndNs - c.turnBackStartNs) / 1_000_000.0) : 0L;
        long outDelay = c.turnOutStartNs > 0L ? Math.round((c.turnOutStartNs - c.takeoffNs) / 1_000_000.0) : -1L;

        StringBuilder sb = new StringBuilder(384);
        sb.append("{\"ev\":\"cycle_end\"");
        appendField(sb, "cyc", c.id);
        appendField(sb, "tNs", elapsedNs(System.nanoTime()));
        appendField(sb, "act", c.actor);
        appendField(sb, "prof", c.profile);
        appendField(sb, "out", outcome);
        appendField(sb, "blk", c.places);
        appendField(sb, "upBlk", c.upFacePlaces);
        appendField(sb, "maxDy", c.maxYGain);
        appendField(sb, "chain", chainBlocks);
        appendField(sb, "bYaw", round1(c.bridgeYaw));
        appendField(sb, "outDir", outDirStr);
        appendField(sb, "outDelayMs", outDelay);
        appendField(sb, "outDurMs", outDur);
        appendField(sb, "outPeak", round1(c.outPeakDegS));
        appendField(sb, "outCntS", round1(c.outPeakCountsS));
        sb.append(",\"outMaxTick\":[").append(round2(c.outMaxTickYaw)).append(',').append(round2(c.outMaxTickPit)).append(']');
        appendField(sb, "backDir", backDirStr);
        appendField(sb, "backDurMs", backDur);
        appendField(sb, "backPeak", round1(c.backPeakDegS));
        sb.append(",\"backMaxTick\":[").append(round2(c.backMaxTickYaw)).append(',').append(round2(c.backMaxTickPit)).append(']');
        sb.append(",\"relYaw\":[").append(round1(c.minRelYaw)).append(',').append(round1(c.maxRelYaw)).append(']');
        appendField(sb, "wrap360", c.wrapped360 ? 1 : 0);
        appendField(sb, "flips", c.dirFlips);
        appendField(sb, "pauseMs", c.landPauseMs);
        appendField(sb, "jumpErr", round2(c.jumpYawErr));
        appendField(sb, "landErr", round2(c.landYawErr));
        appendField(sb, "s08", c.s08Count);
        appendField(sb, "ghost", c.ghostCount);
        appendField(sb, "pingMs", getTabPingMs());
        sb.append('}');
        emitTrace(sb.toString());
        flushTrace();

        if (summaryWriter == null) {
            return;
        }
        summaryWriter.printf(Locale.ROOT,
                "#CYCLE id=%d act=%s prof=%s out=%s blk=%d up=%d dy=%d chain=%d | outDir=%s delay=%dms dur=%dms peak=%.0fdeg/s cnt/s=%.0f maxTick=(%.1f,%.1f) | backDir=%s dur=%dms peak=%.0fdeg/s maxTick=(%.1f,%.1f) | relYaw=[%.1f..%.1f] wrap360=%s flips=%d | landPause=%dms jumpErr=%.1f landErr=%.1f s08=%d ghost=%d%n",
                c.id, c.actor, c.profile, outcome, c.places, c.upFacePlaces, c.maxYGain, chainBlocks,
                outDirStr, outDelay, outDur, c.outPeakDegS, c.outPeakCountsS, c.outMaxTickYaw, c.outMaxTickPit,
                backDirStr, backDur, c.backPeakDegS, c.backMaxTickYaw, c.backMaxTickPit,
                c.minRelYaw, c.maxRelYaw, c.wrapped360, c.dirFlips,
                c.landPauseMs, c.jumpYawErr, c.landYawErr, c.s08Count, c.ghostCount);

        if (c.wrapped360) {
            summaryWriter.printf(Locale.ROOT, "#WARN cyc=%d act=%s 360_WRAP relYaw=[%.1f..%.1f] outDir=%s backDir=%s%n",
                    c.id, c.actor, c.minRelYaw, c.maxRelYaw, outDirStr, backDirStr);
        }
        if (c.dirFlips > 0) {
            summaryWriter.printf(Locale.ROOT, "#WARN cyc=%d act=%s DIR_FLIP count=%d%n", c.id, c.actor, c.dirFlips);
        }
        if (c.outPeakDegS >= 1400.0f || c.backPeakDegS >= 1400.0f) {
            summaryWriter.printf(Locale.ROOT, "#WARN cyc=%d act=%s HIGH_SNAP outPeak=%.0fdeg/s backPeak=%.0fdeg/s%n",
                    c.id, c.actor, c.outPeakDegS, c.backPeakDegS);
        }
        if ("CHAIN".equals(outcome) && c.id > 1 && c.landPauseMs >= 0 && c.landPauseMs <= 55L) {
            summaryWriter.printf(Locale.ROOT, "#WARN cyc=%d act=%s INSTANT_JUMP landPause=%dms jumpYawErr=%.1f%n",
                    c.id, c.actor, c.landPauseMs, c.jumpYawErr);
        }
    }

    private double getAvgS32Ms() {
        return s32IntervalCount > 0 ? s32IntervalSumMs / s32IntervalCount : -1.0;
    }

    private void writeSummary() {
        double avgS32 = getAvgS32Ms();
        double minS32 = s32IntervalCount > 0 ? s32IntervalMinMs : -1.0;
        double maxS32 = s32IntervalCount > 0 ? s32IntervalMaxMs : -1.0;
        double avgC0f = c0fDelayCount > 0 ? c0fDelaySumMs / c0fDelayCount : -1.0;
        double avgKa = keepAliveDelayCount > 0 ? keepAliveDelaySumMs / keepAliveDelayCount : -1.0;

        StringBuilder sb = new StringBuilder(256);
        sb.append("{\"ev\":\"summary\"");
        appendField(sb, "brand", serverBrand);
        appendField(sb, "s32Count", s32Count);
        appendField(sb, "s32AvgMs", round2(avgS32));
        appendField(sb, "s32MinMs", round2(minS32));
        appendField(sb, "s32MaxMs", round2(maxS32));
        appendField(sb, "c0fDelayAvgMs", round2(avgC0f));
        appendField(sb, "kaDelayAvgMs", round2(avgKa));
        appendField(sb, "pingMs", getTabPingMs());
        appendField(sb, "ghostBlocks", totalGhostBlocks);
        appendField(sb, "totalS08", totalSetbacks);
        appendField(sb, "bestChain", bestChainBlocks);
        appendField(sb, "botCycles", botStats.cycles);
        appendField(sb, "humanCycles", humanStats.cycles);
        sb.append('}');
        emitTrace(sb.toString());

        if (summaryWriter == null) {
            return;
        }
        summaryWriter.printf(Locale.ROOT,
                "#AC_PROFILE brand=%s pingMs=%d s32Count=%d s32Ms=[%.1f..%.1f avg=%.1f] c0fDelayAvg=%.1fms kaDelayAvg=%.1fms ghostBlocks=%d totalS08=%d%n",
                serverBrand, getTabPingMs(), s32Count, minS32, maxS32, avgS32, avgC0f, avgKa, totalGhostBlocks, totalSetbacks);
        summaryWriter.println("=== SESSION SUMMARY (BOT vs HUMAN) ===");
        botStats.write(summaryWriter);
        humanStats.write(summaryWriter);
        summaryWriter.println("=== PER-PROFILE BREAKDOWN ===");
        for (ActorStats ps : profileStats.values()) {
            ps.write(summaryWriter);
        }
        summaryWriter.println("=== END ===");
    }

    private static long txKey(int windowId, short uid) {
        return (((long) windowId) << 32) | (uid & 0xFFFFL);
    }

    private static void appendField(StringBuilder sb, String key, String value) {
        sb.append(",\"").append(key).append("\":\"").append(escapeJson(value)).append('"');
    }

    private static void appendField(StringBuilder sb, String key, long value) {
        sb.append(",\"").append(key).append("\":").append(value);
    }

    private static void appendField(StringBuilder sb, String key, double value) {
        sb.append(",\"").append(key).append("\":").append(value);
    }

    private static void appendVec3(StringBuilder sb, String key, double x, double y, double z) {
        sb.append(",\"").append(key).append("\":[").append(round5(x)).append(',').append(round5(y)).append(',').append(round5(z)).append(']');
    }

    private static void appendRot(StringBuilder sb, String key, float yaw, float pitch) {
        sb.append(",\"").append(key).append("\":[").append(round4(yaw)).append(',').append(round4(pitch)).append(']');
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    private static double round2(double v) {
        return Math.round(v * 100.0) / 100.0;
    }

    private static double round3(double v) {
        return Math.round(v * 1000.0) / 1000.0;
    }

    private static double round4(double v) {
        return Math.round(v * 10000.0) / 10000.0;
    }

    private static double round5(double v) {
        return Math.round(v * 100000.0) / 100000.0;
    }

    private static String escapeJson(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch == '\\') out.append("\\\\");
            else if (ch == '"') out.append("\\\"");
            else if (ch == '\n') out.append("\\n");
            else if (ch == '\r') out.append("\\r");
            else if (ch == '\t') out.append("\\t");
            else out.append(ch);
        }
        return out.toString();
    }

    private static final class CycleData {
        final int id;
        String actor;
        String profile;
        final long takeoffNs;
        final long landPauseMs;
        final float jumpYawErr;
        final float takeoffYaw;
        final float bridgeYaw;
        final int startBridgeY;

        boolean landed = false;
        boolean returnComplete = false;
        long landNs = 0L;
        float landYawErr = -1.0f;

        int turnOutSign = 0;
        int turnBackSign = 0;
        long turnOutStartNs = 0L;
        long turnOutEndNs = 0L;
        long turnBackStartNs = 0L;
        long turnBackEndNs = 0L;
        float outYawAccum = 0.0f;
        float backYawAccum = 0.0f;
        float outPeakDegS = 0.0f;
        float outPeakCountsS = 0.0f;
        float outMaxTickYaw = 0.0f;
        float outMaxTickPit = 0.0f;
        float backPeakDegS = 0.0f;
        float backMaxTickYaw = 0.0f;
        float backMaxTickPit = 0.0f;

        float minRelYaw = 0.0f;
        float maxRelYaw = 0.0f;
        int lastMoveSign = 0;
        float accumRunYaw = 0.0f;
        int dirFlips = 0;
        boolean wrapped360 = false;

        int places = 0;
        int upFacePlaces = 0;
        int maxYGain = 0;
        int s08Count = 0;
        int ghostCount = 0;
        double minU = 1.0, maxU = 0.0, minV = 1.0, maxV = 0.0;
        float minPit = 90.0f, maxPit = -90.0f;

        CycleData(int id, String actor, String profile, long takeoffNs, long landPauseMs, float jumpYawErr, float takeoffYaw, float bridgeYaw, int startBridgeY) {
            this.id = id;
            this.actor = actor;
            this.profile = profile;
            this.takeoffNs = takeoffNs;
            this.landPauseMs = landPauseMs;
            this.jumpYawErr = jumpYawErr;
            this.takeoffYaw = takeoffYaw;
            this.bridgeYaw = bridgeYaw;
            this.startBridgeY = startBridgeY;
        }

        void recordFrame(long nowNs, float dYaw, float dPit, float degS, float countsS, float curYaw) {
            float rel = curYaw - takeoffYaw;
            if (rel < minRelYaw) minRelYaw = rel;
            if (rel > maxRelYaw) maxRelYaw = rel;
            if (Math.abs(rel) > 225.0f) {
                wrapped360 = true;
            }
            if (Math.abs(dYaw) < 0.05f && Math.abs(dPit) < 0.05f) {
                return;
            }

            if (!landed) {
                if (turnOutStartNs == 0L && Math.abs(dYaw) >= 0.4f) {
                    turnOutStartNs = nowNs;
                    turnOutSign = dYaw > 0 ? 1 : -1;
                }
                if (turnOutStartNs > 0L) {
                    turnOutEndNs = nowNs;
                    outYawAccum += Math.abs(dYaw);
                    if (degS > outPeakDegS) outPeakDegS = degS;
                    if (countsS > outPeakCountsS) outPeakCountsS = countsS;
                }
            } else {
                if (turnBackStartNs == 0L && Math.abs(dYaw) >= 0.4f) {
                    turnBackStartNs = nowNs;
                    turnBackSign = dYaw > 0 ? 1 : -1;
                }
                if (turnBackStartNs > 0L) {
                    turnBackEndNs = nowNs;
                    backYawAccum += Math.abs(dYaw);
                    if (degS > backPeakDegS) backPeakDegS = degS;
                    // ignore tiny post-land corrections so only genuine full-turn same-sign spins flag 360 wrap
                    if (turnOutSign != 0 && turnBackSign == turnOutSign && outYawAccum >= 45.0f && backYawAccum >= 20.0f) {
                        wrapped360 = true;
                    }
                }
            }

            // count repeated mid-air reversals beyond the single natural outbound-to-return turnaround
            int sign = dYaw > 0 ? 1 : (dYaw < 0 ? -1 : 0);
            if (sign != 0) {
                if (sign == lastMoveSign) {
                    accumRunYaw += Math.abs(dYaw);
                } else {
                    if (lastMoveSign != 0 && accumRunYaw >= 10.0f && !landed) {
                        dirFlips++;
                    }
                    lastMoveSign = sign;
                    accumRunYaw = Math.abs(dYaw);
                }
            }
        }

        void recordTick(float tickDYaw, float tickDPit, float curYaw, float activeBridgeYaw, boolean onGround) {
            if (!landed) {
                if (Math.abs(tickDYaw) > outMaxTickYaw) outMaxTickYaw = Math.abs(tickDYaw);
                if (Math.abs(tickDPit) > outMaxTickPit) outMaxTickPit = Math.abs(tickDPit);
            } else {
                if (Math.abs(tickDYaw) > backMaxTickYaw) backMaxTickYaw = Math.abs(tickDYaw);
                if (Math.abs(tickDPit) > backMaxTickPit) backMaxTickPit = Math.abs(tickDPit);
                float err = Math.abs(MathHelper.wrapAngleTo180_float(curYaw - activeBridgeYaw));
                if (onGround && err < 15.0f && turnBackStartNs > 0L) {
                    returnComplete = true;
                }
            }
        }

        void recordPlace(double u, double v, float pitch, int yDelta, EnumFacing face) {
            places++;
            if (face == EnumFacing.UP) {
                upFacePlaces++;
            }
            if (yDelta > maxYGain) {
                maxYGain = yDelta;
            }
            if (u < minU) minU = u;
            if (u > maxU) maxU = u;
            if (v < minV) minV = v;
            if (v > maxV) maxV = v;
            if (pitch < minPit) minPit = pitch;
            if (pitch > maxPit) maxPit = pitch;
        }
    }

    private static final class ActorStats {
        final String name;
        int cycles = 0, falls = 0, blocks = 0, upPlaces = 0, setbacks = 0, ghosts = 0;
        int wrapped360 = 0, dirFlips = 0, highSnaps = 0, instantJumps = 0;
        long outDelaySum = 0, outDelayMin = Long.MAX_VALUE, outDelayMax = 0;
        int outDelayCount = 0;
        long pauseSum = 0, pauseMin = Long.MAX_VALUE, pauseMax = 0;
        int pauseCount = 0;
        double outPeakSum = 0, outPeakMax = 0, backPeakSum = 0, backPeakMax = 0;
        double jumpErrSum = 0;
        double minU = 1.0, maxU = 0.0, minV = 1.0, maxV = 0.0;
        float minPit = 90.0f, maxPit = -90.0f;

        ActorStats(String name) {
            this.name = name;
        }

        void reset() {
            cycles = falls = blocks = upPlaces = setbacks = ghosts = 0;
            wrapped360 = dirFlips = highSnaps = instantJumps = 0;
            outDelaySum = outDelayMax = 0;
            outDelayMin = Long.MAX_VALUE;
            outDelayCount = 0;
            pauseSum = pauseMax = 0;
            pauseMin = Long.MAX_VALUE;
            pauseCount = 0;
            outPeakSum = outPeakMax = backPeakSum = backPeakMax = jumpErrSum = 0;
            minU = minV = 1.0;
            maxU = maxV = 0.0;
            minPit = 90.0f;
            maxPit = -90.0f;
        }

        void absorb(CycleData c, String outcome) {
            cycles++;
            if ("FELL".equals(outcome)) falls++;
            blocks += c.places;
            upPlaces += c.upFacePlaces;
            setbacks += c.s08Count;
            ghosts += c.ghostCount;
            if (c.wrapped360) wrapped360++;
            dirFlips += c.dirFlips;
            if (c.outPeakDegS >= 1400.0f || c.backPeakDegS >= 1400.0f) highSnaps++;
            if ("CHAIN".equals(outcome) && c.id > 1 && c.landPauseMs <= 55L) instantJumps++;

            if (c.turnOutStartNs > 0L) {
                long d = Math.round((c.turnOutStartNs - c.takeoffNs) / 1_000_000.0);
                outDelaySum += d;
                if (d < outDelayMin) outDelayMin = d;
                if (d > outDelayMax) outDelayMax = d;
                outDelayCount++;
            }
            if (c.id > 1 && c.landPauseMs >= 0L && c.landPauseMs < 1500L) {
                pauseSum += c.landPauseMs;
                if (c.landPauseMs < pauseMin) pauseMin = c.landPauseMs;
                if (c.landPauseMs > pauseMax) pauseMax = c.landPauseMs;
                pauseCount++;
            }
            outPeakSum += c.outPeakDegS;
            if (c.outPeakDegS > outPeakMax) outPeakMax = c.outPeakDegS;
            backPeakSum += c.backPeakDegS;
            if (c.backPeakDegS > backPeakMax) backPeakMax = c.backPeakDegS;
            jumpErrSum += c.jumpYawErr;

            if (c.places > 0) {
                if (c.minU < minU) minU = c.minU;
                if (c.maxU > maxU) maxU = c.maxU;
                if (c.minV < minV) minV = c.minV;
                if (c.maxV > maxV) maxV = c.maxV;
                if (c.minPit < minPit) minPit = c.minPit;
                if (c.maxPit > maxPit) maxPit = c.maxPit;
            }
        }

        void write(PrintWriter w) {
            if (cycles == 0) {
                w.printf(Locale.ROOT, "#SUMMARY %-5s cycles=0%n", name);
                return;
            }
            String dMin = outDelayCount > 0 ? String.valueOf(outDelayMin) : "-";
            String dMax = outDelayCount > 0 ? String.valueOf(outDelayMax) : "-";
            long dAvg = outDelayCount > 0 ? Math.round((double) outDelaySum / outDelayCount) : -1;
            String pMin = pauseCount > 0 ? String.valueOf(pauseMin) : "-";
            String pMax = pauseCount > 0 ? String.valueOf(pauseMax) : "-";
            long pAvg = pauseCount > 0 ? Math.round((double) pauseSum / pauseCount) : -1;

            w.printf(Locale.ROOT,
                    "#SUMMARY %-5s cycles=%d blk=%d up=%d falls=%d s08=%d ghost=%d | outDelay=%s..%s(avg=%d)ms outPeakAvg=%.0f(max=%.0f)deg/s | backPeakAvg=%.0f(max=%.0f)deg/s | landPause=%s..%s(avg=%d)ms jumpErrAvg=%.1f | wrap360=%d flips=%d highSnaps=%d instantJumps=%d | placeUV=[%.2f..%.2f,%.2f..%.2f] pit=[%.1f..%.1f]%n",
                    name, cycles, blocks, upPlaces, falls, setbacks, ghosts,
                    dMin, dMax, dAvg, outPeakSum / cycles, outPeakMax,
                    backPeakSum / cycles, backPeakMax,
                    pMin, pMax, pAvg, jumpErrSum / cycles,
                    wrapped360, dirFlips, highSnaps, instantJumps,
                    minU <= maxU ? minU : 0.0, minU <= maxU ? maxU : 0.0,
                    minV <= maxV ? minV : 0.0, minV <= maxV ? maxV : 0.0,
                    minPit <= maxPit ? minPit : 0.0f, minPit <= maxPit ? maxPit : 0.0f);
        }
    }
}
