package wtf.demise.features.modules.impl.misc.speaker;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.network.play.server.S02PacketChat;

import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

// tracks kills and player deaths without mid-fight combo spam
public class CombatTracker {
    private static final String[] KILL_CLIPS = new String[]{
            "combat/kill_1.wav",
            "combat/kill_2.wav",
            "combat/kill_3.wav",
            "combat/kill_4.wav",
            "combat/kill_5.wav",
            "combat/kill_6.wav",
            "combat/kill_7.wav",
            "combat/kill_8.wav"
    };

    private final Minecraft mc = Minecraft.getMinecraft();

    private EntityLivingBase lastTarget = null;
    private long lastAttackAt = 0L;
    private boolean deathAnnounced = false;
    private long lastKillAnnouncedAt = 0L;

    public void reset() {
        lastTarget = null;
        lastAttackAt = 0L;
        deathAnnounced = false;
    }

    public void onAttack(Entity targetEntity) {
        if (!(targetEntity instanceof EntityLivingBase)) {
            return;
        }
        lastTarget = (EntityLivingBase) targetEntity;
        lastAttackAt = System.currentTimeMillis();
    }

    public void onChat(S02PacketChat chat, SpeakerAudioPlayer player, boolean killCallouts) {
        if (!killCallouts || mc.thePlayer == null || chat.getChatComponent() == null) {
            return;
        }
        String text = chat.getChatComponent().getUnformattedText().toLowerCase(Locale.US);
        String self = mc.thePlayer.getName().toLowerCase(Locale.US);

        if (text.contains(self) && (text.contains("by " + self) || text.contains("killed by " + self)
                || text.contains("void by " + self) || text.contains("slain by " + self))) {
            announceKill(player);
        }
    }

    public void onTick(SpeakerAudioPlayer player, boolean killCallouts) {
        if (mc.thePlayer == null || mc.theWorld == null) {
            return;
        }

        if (mc.thePlayer.isDead || mc.thePlayer.getHealth() <= 0.0f) {
            if (!deathAnnounced && killCallouts) {
                deathAnnounced = true;
                player.enqueue("combat/death.wav", true);
            }
            return;
        }
        deathAnnounced = false;

        if (killCallouts && !SpeakerContext.isInLobby() && mc.thePlayer.isEntityAlive()
                && lastTarget instanceof EntityPlayer && System.currentTimeMillis() - lastAttackAt <= 5000L) {
            // check health <= 0 specifically; entity despawn on respawn/teleport sets isDead while health > 0
            if (lastTarget.getHealth() <= 0.0f) {
                announceKill(player);
                lastTarget = null;
            }
        }
    }

    private void announceKill(SpeakerAudioPlayer player) {
        long now = System.currentTimeMillis();
        if (now - lastKillAnnouncedAt < 1500L) {
            return;
        }
        lastKillAnnouncedAt = now;
        String clip = KILL_CLIPS[ThreadLocalRandom.current().nextInt(KILL_CLIPS.length)];
        player.enqueue(clip, false);
    }
}
