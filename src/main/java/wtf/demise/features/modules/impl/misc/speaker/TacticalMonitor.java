package wtf.demise.features.modules.impl.misc.speaker;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.network.play.server.S1DPacketEntityEffect;
import net.minecraft.potion.Potion;
import net.minecraft.util.MathHelper;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;

// throttled tactical callouts with strict deferring for invisibility, strength, and fireballs
public class TacticalMonitor {
    private static final long PLAYER_ALERT_COOLDOWN_MS = 45000L;
    private static final long GROUP_ALERT_COOLDOWN_MS = 25000L;
    private static final long GLOBAL_ALERT_GAP_MS = 10000L;
    private static final int HIDDEN_ESP_COLOR = new java.awt.Color(255, 75, 75, 115).getRGB();

    private final Minecraft mc = Minecraft.getMinecraft();
    private final Map<Integer, ThreatMemory> memory = new HashMap<>();
    private final java.util.List<EntityPlayer> hiddenHostiles = new java.util.ArrayList<>();

    private int scanTickCounter = 0;
    private long lastGlobalAlertAt = 0L;
    private long lastGroupAlertAt = 0L;

    public void reset() {
        memory.clear();
        hiddenHostiles.clear();
        scanTickCounter = 0;
        lastGlobalAlertAt = 0L;
        lastGroupAlertAt = 0L;
    }

    public void onEntityEffect(S1DPacketEntityEffect pkt, SpeakerAudioPlayer player) {
        if (mc.thePlayer == null || mc.theWorld == null || SpeakerContext.isInLobby() || player.isBusy()) {
            return;
        }
        int id = pkt.getEntityId();
        if (id == mc.thePlayer.getEntityId()) {
            return;
        }
        if (!(mc.theWorld.getEntityByID(id) instanceof EntityPlayer)) {
            return;
        }
        EntityPlayer target = (EntityPlayer) mc.theWorld.getEntityByID(id);
        if (!SpeakerContext.isValidHostile(target) || mc.thePlayer.getDistanceSqToEntity(target) > 26.0 * 26.0) {
            return;
        }

        long now = System.currentTimeMillis();
        ThreatMemory mem = memory.computeIfAbsent(id, k -> new ThreatMemory());
        byte effectId = pkt.getEffectId();

        if (effectId == Potion.damageBoost.id && canAnnounce(mem.lastStrengthAt, now)) {
            mem.lastStrengthAt = now;
            lastGlobalAlertAt = now;
            player.enqueue("alerts/strength.wav", false);
        } else if (effectId == Potion.invisibility.id && canAnnounce(mem.lastInvisAt, now)) {
            mem.lastInvisAt = now;
            lastGlobalAlertAt = now;
            player.enqueue("alerts/invis.wav", false);
        }
    }

    public void onTick(SpeakerAudioPlayer player) {
        if (mc.thePlayer == null || mc.theWorld == null || SpeakerContext.isInLobby() || player.isBusy()) {
            return;
        }

        // scan once every 5 ticks (250ms) to keep cpu overhead near zero
        if (++scanTickCounter < 5) {
            return;
        }
        scanTickCounter = 0;

        long now = System.currentTimeMillis();

        Iterator<Map.Entry<Integer, ThreatMemory>> it = memory.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Integer, ThreatMemory> entry = it.next();
            if (mc.theWorld.getEntityByID(entry.getKey()) == null) {
                it.remove();
            }
        }

        hiddenHostiles.clear();
        int nearbyCount = 0;

        for (EntityPlayer other : mc.theWorld.playerEntities) {
            if (!SpeakerContext.isValidHostile(other)) {
                continue;
            }

            double distSq = mc.thePlayer.getDistanceSqToEntity(other);
            if (distSq > 26.0 * 26.0) {
                continue;
            }

            if (distSq <= 16.0 * 16.0) {
                nearbyCount++;
            }

            if (distSq <= 24.0 * 24.0 && (other.isInvisible() || !mc.thePlayer.canEntityBeSeen(other))) {
                hiddenHostiles.add(other);
            }
        }

        // warn once for a group of nearby hostiles instead of repeating per player
        if (nearbyCount >= 2 && canAnnounce(lastGroupAlertAt, now) && (now - lastGroupAlertAt >= GROUP_ALERT_COOLDOWN_MS)) {
            lastGroupAlertAt = now;
            lastGlobalAlertAt = now;
            player.enqueue("alerts/multiple_hostiles.wav", false);
            return;
        }

        for (EntityPlayer other : mc.theWorld.playerEntities) {
            if (!SpeakerContext.isValidHostile(other)) {
                continue;
            }

            double distSq = mc.thePlayer.getDistanceSqToEntity(other);
            if (distSq > 26.0 * 26.0) {
                continue;
            }

            ThreatMemory mem = memory.computeIfAbsent(other.getEntityId(), k -> new ThreatMemory());

            if (other.isInvisible() && distSq <= 22.0 * 22.0 && canAnnounce(mem.lastInvisAt, now)) {
                mem.lastInvisAt = now;
                lastGlobalAlertAt = now;
                player.enqueue("alerts/invis.wav", false);
                return;
            }

            if (other.isPotionActive(Potion.damageBoost) && distSq <= 24.0 * 24.0 && canAnnounce(mem.lastStrengthAt, now)) {
                mem.lastStrengthAt = now;
                lastGlobalAlertAt = now;
                player.enqueue("alerts/strength.wav", false);
                return;
            }

            ItemStack held = other.getHeldItem();
            if (held != null && held.getItem() == Items.fire_charge && distSq <= 26.0 * 26.0
                    && isFacingPlayer(other) && canAnnounce(mem.lastFireballAt, now)) {
                mem.lastFireballAt = now;
                lastGlobalAlertAt = now;
                player.enqueue("alerts/fireball.wav", false);
                return;
            }
        }
    }

    public void renderHiddenHostilesESP(float partialTicks) {
        if (hiddenHostiles.isEmpty() || mc.thePlayer == null || mc.theWorld == null) {
            return;
        }
        double vx = mc.getRenderManager().viewerPosX;
        double vy = mc.getRenderManager().viewerPosY;
        double vz = mc.getRenderManager().viewerPosZ;

        for (int i = 0; i < hiddenHostiles.size(); i++) {
            EntityPlayer p = hiddenHostiles.get(i);
            if (p == null || p.isDead) {
                continue;
            }
            double ix = p.lastTickPosX + (p.posX - p.lastTickPosX) * partialTicks;
            double iy = p.lastTickPosY + (p.posY - p.lastTickPosY) * partialTicks;
            double iz = p.lastTickPosZ + (p.posZ - p.lastTickPosZ) * partialTicks;
            double hw = p.width * 0.5;
            net.minecraft.util.AxisAlignedBB box = new net.minecraft.util.AxisAlignedBB(
                    ix - hw - vx, iy - vy, iz - hw - vz,
                    ix + hw - vx, iy + p.height - vy, iz + hw - vz
            );
            wtf.demise.utils.render.RenderUtils.drawAxisAlignedBB(box, true, true, HIDDEN_ESP_COLOR);
        }
    }

    private boolean canAnnounce(long lastPlayerAlertAt, long now) {
        return (now - lastGlobalAlertAt >= GLOBAL_ALERT_GAP_MS)
                && (now - lastPlayerAlertAt >= PLAYER_ALERT_COOLDOWN_MS);
    }

    private boolean isFacingPlayer(EntityPlayer other) {
        float angleToUs = (float) (MathHelper.atan2(mc.thePlayer.posZ - other.posZ, mc.thePlayer.posX - other.posX) * 180.0 / Math.PI - 90.0);
        float diff = Math.abs(MathHelper.wrapAngleTo180_float(angleToUs - other.rotationYawHead));
        return diff < 45.0f;
    }

    private static final class ThreatMemory {
        private long lastInvisAt = 0L;
        private long lastStrengthAt = 0L;
        private long lastFireballAt = 0L;
    }
}
