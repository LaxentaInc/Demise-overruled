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
    private static final long GLOBAL_ALERT_GAP_MS = 10000L;

    private final Minecraft mc = Minecraft.getMinecraft();
    private final Map<Integer, ThreatMemory> memory = new HashMap<>();

    private int scanTickCounter = 0;
    private long lastGlobalAlertAt = 0L;

    public void reset() {
        memory.clear();
        scanTickCounter = 0;
        lastGlobalAlertAt = 0L;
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
