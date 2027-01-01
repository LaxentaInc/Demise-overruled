package wtf.demise.features.modules.impl.misc;

import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemSword;
import net.minecraft.network.Packet;
import net.minecraft.network.play.client.C02PacketUseEntity;
import net.minecraft.network.play.client.C03PacketPlayer;
import net.minecraft.network.play.client.C07PacketPlayerDigging;
import net.minecraft.network.play.client.C08PacketPlayerBlockPlacement;
import net.minecraft.network.play.client.C0APacketAnimation;
import net.minecraft.network.play.client.C0BPacketEntityAction;
import net.minecraft.network.play.client.C0FPacketConfirmTransaction;
import net.minecraft.network.play.server.S06PacketUpdateHealth;
import net.minecraft.network.play.server.S08PacketPlayerPosLook;
import net.minecraft.network.play.server.S0BPacketAnimation;
import net.minecraft.network.play.server.S12PacketEntityVelocity;
import net.minecraft.network.play.server.S19PacketEntityStatus;
import net.minecraft.util.MathHelper;
import org.lwjglx.input.Mouse;
import wtf.demise.Demise;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.misc.TickEvent;
import wtf.demise.events.impl.packet.PacketEvent;
import wtf.demise.events.impl.player.AttackEvent;
import wtf.demise.events.impl.render.Render2DEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.modules.impl.combat.AntiBot;
import wtf.demise.features.modules.impl.combat.FakeLag;
import wtf.demise.features.modules.impl.legit.AutoBlock;
import wtf.demise.features.modules.impl.legit.BackTrack;
import wtf.demise.utils.misc.ChatUtils;
import wtf.demise.utils.player.PlayerUtils;

import java.awt.Color;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.Locale;

@ModuleInfo(name = "CombatRecorder", description = "Records per-tick melee, AutoBlock, clicking, movement, desync, and opponent KB/blocking telemetry to JSONL.")
public class CombatRecorder extends Module {
    private static final double TRACK_RANGE = 12.0;

    private PrintWriter writer;
    private File logFile;
    private int tickIndex = 0;

    private EntityPlayer trackedOpponent = null;
    private float prevHp = -1.0f;
    private int prevOppId = -1;
    private float prevOppHp = -1.0f;

    // per-tick outgoing packet counters
    private int c02Tick = 0;
    private int c03Tick = 0;
    private int c03HoldTick = 0;
    private int c0fTick = 0;
    private int c0aTick = 0;
    private int c08BlockTick = 0;
    private int c07UnblockTick = 0;
    private int c0bTick = 0;

    // per-tick server feedback counters
    private int s08Tick = 0;
    private double s08DistTick = 0.0;
    private static volatile int flFlushC03Tick = 0;
    private boolean selfHurtTick = false;
    private float selfDmgTick = 0.0f;
    private double selfKbH = 0.0;
    private double selfKbY = 0.0;
    private boolean oppHurtTick = false;
    private double oppKbH = 0.0;
    private double oppKbY = 0.0;
    private boolean oppSwingTick = false;

    // session totals
    private int totalC02 = 0;
    private int totalC08Block = 0;
    private int totalS08 = 0;
    private int totalOppHitsConfirmed = 0;
    private int totalSelfDmgEvents = 0;

    // kept for FakeLag compatibility so existing callers compile without changes
    public static void logFakeLagEvent(String detail) {
    }

    public static void recordFakeLagFlushC03() {
        flFlushC03Tick++;
    }

    @Override
    public void onEnable() {
        closeWriter(false);
        resetCounters();
        File dir = new File(Demise.INSTANCE.getMainDir(), "telemetry");
        if (!dir.exists() && !dir.mkdirs()) {
            ChatUtils.sendMessageClient("CombatRecorder failed to create telemetry folder.");
            return;
        }
        logFile = new File(dir, "combat_melee_" + System.currentTimeMillis() + ".jsonl");
        try {
            writer = new PrintWriter(new BufferedWriter(new FileWriter(logFile, false)));
            if (mc.thePlayer != null) {
                prevHp = mc.thePlayer.getHealth();
            }
            ChatUtils.sendMessageClient("CombatRecorder armed -> " + logFile.getName());
        } catch (IOException ex) {
            ChatUtils.sendMessageClient("CombatRecorder failed to open log: " + ex.getMessage());
            ex.printStackTrace();
        }
    }

    @Override
    public void onDisable() {
        closeWriter(true);
        resetCounters();
    }

    private void closeWriter(boolean announce) {
        if (writer != null) {
            writer.flush();
            writer.close();
            writer = null;
        }
        if (announce && logFile != null) {
            ChatUtils.sendMessageClient(String.format(
                    Locale.US,
                    "CombatRecorder saved (%s): T=%d C02=%d C08Blk=%d OppHits=%d SelfDmg=%d S08=%d",
                    logFile.getName(), tickIndex, totalC02, totalC08Block, totalOppHitsConfirmed, totalSelfDmgEvents, totalS08
            ));
        }
    }

    private void resetCounters() {
        tickIndex = 0;
        trackedOpponent = null;
        prevHp = -1.0f;
        prevOppId = -1;
        prevOppHp = -1.0f;
        totalC02 = 0;
        totalC08Block = 0;
        totalS08 = 0;
        totalOppHitsConfirmed = 0;
        totalSelfDmgEvents = 0;
        clearTickCounters();
    }

    private void clearTickCounters() {
        c02Tick = 0;
        c03Tick = 0;
        c03HoldTick = 0;
        c0fTick = 0;
        c0aTick = 0;
        c08BlockTick = 0;
        c07UnblockTick = 0;
        c0bTick = 0;
        s08Tick = 0;
        s08DistTick = 0.0;
        flFlushC03Tick = 0;
        selfHurtTick = false;
        selfDmgTick = 0.0f;
        selfKbH = 0.0;
        selfKbY = 0.0;
        oppHurtTick = false;
        oppKbH = 0.0;
        oppKbY = 0.0;
        oppSwingTick = false;
    }

    @EventTarget
    public void onAttack(AttackEvent e) {
        if (isEnabled() && e.getTargetEntity() instanceof EntityPlayer) {
            trackedOpponent = (EntityPlayer) e.getTargetEntity();
        }
    }

    @EventTarget
    public void onPacket(PacketEvent e) {
        if (!isEnabled() || mc.thePlayer == null || mc.theWorld == null) {
            return;
        }
        Packet<?> pkt = e.getPacket();
        if (e.getState() == PacketEvent.State.OUTGOING) {
            if (pkt instanceof C03PacketPlayer) {
                if (e.isCancelled()) {
                    c03HoldTick++;
                } else {
                    c03Tick++;
                }
            } else if (pkt instanceof C0FPacketConfirmTransaction) {
                c0fTick++;
            } else if (pkt instanceof C02PacketUseEntity use && use.getAction() == C02PacketUseEntity.Action.ATTACK) {
                c02Tick++;
                totalC02++;
                Entity target = use.getEntityFromWorld(mc.theWorld);
                if (target instanceof EntityPlayer) {
                    trackedOpponent = (EntityPlayer) target;
                }
            } else if (pkt instanceof C0APacketAnimation) {
                c0aTick++;
            } else if (pkt instanceof C08PacketPlayerBlockPlacement place) {
                boolean holdingSword = mc.thePlayer.getHeldItem() != null && mc.thePlayer.getHeldItem().getItem() instanceof ItemSword;
                if (place.getPlacedBlockDirection() == 255 && holdingSword) {
                    c08BlockTick++;
                    totalC08Block++;
                }
            } else if (pkt instanceof C07PacketPlayerDigging dig
                    && dig.getStatus() == C07PacketPlayerDigging.Action.RELEASE_USE_ITEM) {
                c07UnblockTick++;
            } else if (pkt instanceof C0BPacketEntityAction) {
                c0bTick++;
            }
            return;
        }

        // incoming server acceptance, kb, damage, and setback packets
        if (pkt instanceof S08PacketPlayerPosLook s08) {
            s08Tick++;
            totalS08++;
            double d = mc.thePlayer.getDistance(s08.getX(), s08.getY(), s08.getZ());
            if (d > s08DistTick) {
                s08DistTick = d;
            }
        } else if (pkt instanceof S06PacketUpdateHealth hpPkt) {
            float nextHp = hpPkt.getHealth();
            if (prevHp >= 0.0f && nextHp < prevHp) {
                selfDmgTick += (prevHp - nextHp);
                totalSelfDmgEvents++;
            }
            prevHp = nextHp;
        } else if (pkt instanceof S12PacketEntityVelocity vel) {
            double kx = vel.getMotionX() / 8000.0;
            double ky = vel.getMotionY() / 8000.0;
            double kz = vel.getMotionZ() / 8000.0;
            double kh = Math.hypot(kx, kz);
            if (vel.getEntityID() == mc.thePlayer.getEntityId()) {
                selfKbH = kh;
                selfKbY = ky;
            } else if (trackedOpponent != null && vel.getEntityID() == trackedOpponent.getEntityId()) {
                oppKbH = kh;
                oppKbY = ky;
            }
        } else if (pkt instanceof S19PacketEntityStatus status && status.getOpCode() == 2) {
            Entity ent = status.getEntity(mc.theWorld);
            if (ent == mc.thePlayer) {
                selfHurtTick = true;
            } else if (trackedOpponent != null && ent == trackedOpponent) {
                oppHurtTick = true;
                totalOppHitsConfirmed++;
            }
        } else if (pkt instanceof S0BPacketAnimation anim && trackedOpponent != null
                && anim.getEntityID() == trackedOpponent.getEntityId()) {
            oppSwingTick = true;
        }
    }

    @EventTarget
    public void onTick(TickEvent e) {
        if (!isEnabled() || writer == null || mc.thePlayer == null || mc.theWorld == null) {
            clearTickCounters();
            return;
        }

        EntityPlayer opp = resolveOpponent();
        boolean hasPacketActivity = c02Tick > 0 || c08BlockTick > 0 || c07UnblockTick > 0
                || s08Tick > 0 || selfHurtTick || selfDmgTick > 0.0f || oppHurtTick
                || selfKbH > 0.0 || oppKbH > 0.0;

        if (opp == null && !hasPacketActivity) {
            clearTickCounters();
            return;
        }

        AutoBlock ab = getModule(AutoBlock.class);
        boolean abEnabled = ab != null && ab.isEnabled();
        boolean abBlocking = ab != null && ab.isBlockingNow();
        boolean abQuickTap = ab != null && ab.isQuickTapMode();
        int abStreak = ab != null ? ab.getTapStreak() : 0;

        BackTrack bt = getModule(BackTrack.class);
        boolean btOn = bt != null && bt.isEnabled();
        boolean btLag = btOn && BackTrack.shouldLag;
        double btRealDist = (btOn && opp != null && BackTrack.realPosition != null)
                ? PlayerUtils.getCustomDistanceToEntityBox(BackTrack.realPosition.add(0, opp.getEyeHeight(), 0), mc.thePlayer)
                : -1.0;

        FakeLag fl = getModule(FakeLag.class);
        boolean flOn = fl != null && fl.isEnabled();
        boolean flBlk = flOn && FakeLag.blinking;
        int flQ = flOn ? FakeLag.queueSize : 0;
        long flMs = flOn ? FakeLag.lastDelayMs : 0L;
        String flAct = flOn && FakeLag.lastAction != null ? FakeLag.lastAction.replace("\"", "") : "off";
        int flFlush = flFlushC03Tick;
        float timerSpd = mc.timer != null ? mc.timer.timerSpeed : 1.0f;

        double vx = mc.thePlayer.motionX;
        double vy = mc.thePlayer.motionY;
        double vz = mc.thePlayer.motionZ;
        double spd = Math.hypot(vx, vz);

        String oppName = opp != null ? opp.getName().replace("\"", "") : "";
        double oppDist = opp != null ? mc.thePlayer.getDistanceToEntity(opp) : -1.0;
        double oppBoxDist = opp != null ? PlayerUtils.getDistanceToEntityBox(opp) : -1.0;
        int oppHurt = opp != null ? opp.hurtTime : 0;
        boolean oppBlocking = opp != null && opp.isBlocking();
        boolean oppUsing = opp != null && opp.isUsingItem();
        boolean oppSprint = opp != null && opp.isSprinting();
        boolean oppGround = opp != null && opp.onGround;
        double oppVx = opp != null ? (opp.posX - opp.lastTickPosX) : 0.0;
        double oppVy = opp != null ? (opp.posY - opp.lastTickPosY) : 0.0;
        double oppVz = opp != null ? (opp.posZ - opp.lastTickPosZ) : 0.0;
        double oppSpd = Math.hypot(oppVx, oppVz);
        float oppYaw = opp != null ? opp.rotationYaw : 0.0f;
        float oppPitch = opp != null ? opp.rotationPitch : 0.0f;
        float oppHp = opp != null ? (opp.getHealth() + opp.getAbsorptionAmount()) : -1.0f;
        float oppDmg = 0.0f;
        if (opp != null) {
            if (opp.getEntityId() == prevOppId && prevOppHp >= 0.0f && oppHp < prevOppHp) {
                oppDmg = prevOppHp - oppHp;
            }
            prevOppId = opp.getEntityId();
            prevOppHp = oppHp;
        } else {
            prevOppId = -1;
            prevOppHp = -1.0f;
        }

        int heldSlot = mc.thePlayer.inventory.currentItem;
        ItemStack heldStack = mc.thePlayer.getHeldItem();
        String heldName = (heldStack != null && heldStack.getItem() != null)
                ? heldStack.getItem().getUnlocalizedName().replace("item.", "").replace("tile.", "").replace("\"", "")
                : "fist";

        String line = String.format(
                Locale.US,
                "{\"t\":%d,\"ms\":%d,\"x\":%.3f,\"y\":%.3f,\"z\":%.3f,\"vx\":%.4f,\"vy\":%.4f,\"vz\":%.4f,\"spd\":%.4f,"
                        + "\"yaw\":%.2f,\"pitch\":%.2f,\"onGround\":%b,\"sprint\":%b,\"sneak\":%b,\"hurt\":%d,\"hp\":%.2f,\"ping\":%d,"
                        + "\"mouseL\":%b,\"mouseR\":%b,\"using\":%b,\"blk\":%b,\"slot\":%d,\"held\":\"%s\",\"abOn\":%b,\"abBlk\":%b,\"abQt\":%b,\"abStk\":%d,"
                        + "\"btOn\":%b,\"btLag\":%b,\"btReal\":%.2f,"
                        + "\"flOn\":%b,\"flBlk\":%b,\"flQ\":%d,\"flMs\":%d,\"flAct\":\"%s\",\"flFlush\":%d,"
                        + "\"c02\":%d,\"c03\":%d,\"c03Hold\":%d,\"c0f\":%d,\"c0a\":%d,\"c08b\":%d,\"c07u\":%d,\"c0b\":%d,\"timer\":%.2f,\"s08\":%d,\"s08Dist\":%.2f,"
                        + "\"selfHurt\":%b,\"selfDmg\":%.2f,\"selfKbH\":%.4f,\"selfKbY\":%.4f,"
                        + "\"opp\":\"%s\",\"oppDist\":%.2f,\"oppBox\":%.2f,\"oppHurt\":%d,\"oppBlk\":%b,\"oppUse\":%b,\"oppSpr\":%b,"
                        + "\"oppGnd\":%b,\"oppVx\":%.4f,\"oppVy\":%.4f,\"oppVz\":%.4f,\"oppSpd\":%.4f,\"oppYaw\":%.1f,\"oppPitch\":%.1f,"
                        + "\"oppHit\":%b,\"oppHp\":%.2f,\"oppDmg\":%.2f,\"oppKbH\":%.4f,\"oppKbY\":%.4f,\"oppSwg\":%b}",
                tickIndex++, System.currentTimeMillis(),
                mc.thePlayer.posX, mc.thePlayer.posY, mc.thePlayer.posZ, vx, vy, vz, spd,
                mc.thePlayer.rotationYaw, mc.thePlayer.rotationPitch,
                mc.thePlayer.onGround, mc.thePlayer.isSprinting(), mc.thePlayer.isSneaking(),
                mc.thePlayer.hurtTime, mc.thePlayer.getHealth(), getPingMs(),
                Mouse.isButtonDown(0), Mouse.isButtonDown(1), mc.thePlayer.isUsingItem(), mc.thePlayer.isBlocking(),
                heldSlot, heldName,
                abEnabled, abBlocking, abQuickTap, abStreak,
                btOn, btLag, btRealDist,
                flOn, flBlk, flQ, flMs, flAct, flFlush,
                c02Tick, c03Tick, c03HoldTick, c0fTick, c0aTick, c08BlockTick, c07UnblockTick, c0bTick, timerSpd, s08Tick, s08DistTick,
                selfHurtTick, selfDmgTick, selfKbH, selfKbY,
                oppName, oppDist, oppBoxDist, oppHurt, oppBlocking, oppUsing, oppSprint,
                oppGround, oppVx, oppVy, oppVz, oppSpd, oppYaw, oppPitch,
                oppHurtTick, oppHp, oppDmg, oppKbH, oppKbY, oppSwingTick
        );

        writer.println(line);
        if (tickIndex % 20 == 0) {
            writer.flush();
        }
        clearTickCounters();
    }

    @EventTarget
    public void onRender2D(Render2DEvent e) {
        if (!isEnabled() || mc.thePlayer == null || mc.fontRendererObj == null) {
            return;
        }
        String oppLabel = trackedOpponent != null ? trackedOpponent.getName() : "None";
        String hud = String.format(
                Locale.US,
                "COMBAT REC [%s] C02:%d C08B:%d Hit:%d S08:%d",
                oppLabel, totalC02, totalC08Block, totalOppHitsConfirmed, totalS08
        );
        ScaledResolution sr = new ScaledResolution(mc);
        int width = mc.fontRendererObj.getStringWidth(hud);
        mc.fontRendererObj.drawStringWithShadow(hud, (sr.getScaledWidth() - width) / 2.0f, sr.getScaledHeight() - 70.0f, Color.CYAN.getRGB());
    }

    private EntityPlayer resolveOpponent() {
        if (trackedOpponent != null && !trackedOpponent.isDead && trackedOpponent.getEntityWorld() == mc.theWorld
                && mc.thePlayer.getDistanceToEntity(trackedOpponent) <= TRACK_RANGE) {
            return trackedOpponent;
        }
        AntiBot antiBot = getModule(AntiBot.class);
        EntityPlayer best = null;
        double bestDistSq = TRACK_RANGE * TRACK_RANGE;
        for (EntityPlayer p : mc.theWorld.playerEntities) {
            if (p == null || p == mc.thePlayer || p.isDead) {
                continue;
            }
            if (antiBot != null && antiBot.isEnabled() && antiBot.isBot(p)) {
                continue;
            }
            double d2 = mc.thePlayer.getDistanceSqToEntity(p);
            if (d2 < bestDistSq) {
                bestDistSq = d2;
                best = p;
            }
        }
        trackedOpponent = best;
        return best;
    }

    private int getPingMs() {
        if (mc.getNetHandler() == null || mc.thePlayer == null) {
            return 0;
        }
        NetworkPlayerInfo info = mc.getNetHandler().getPlayerInfo(mc.thePlayer.getUniqueID());
        return info == null ? 0 : MathHelper.clamp_int(info.getResponseTime(), 0, 1000);
    }
}
