package wtf.demise.features.modules.impl.misc.speaker;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.network.play.server.S02PacketChat;

import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

// tracks melee combos, kills, and player deaths for pa speaker callouts
public class CombatTracker {
    private static final String[] KILL_CLIPS = new String[]{
            "combat/kill_1.wav",
            "combat/kill_2.wav",
            "combat/kill_3.wav"
    };

    private final Minecraft mc = Minecraft.getMinecraft();

    private EntityLivingBase lastTarget = null;
    private long lastAttackAt = 0L;
    private int comboCount = 0;
    private int lastComboMilestone = 0;
    private int lastPlayerHurtTime = 0;
    private boolean deathAnnounced = false;
    private long lastKillAnnouncedAt = 0L;

    public void reset() {
        lastTarget = null;
        lastAttackAt = 0L;
        comboCount = 0;
        lastComboMilestone = 0;
        lastPlayerHurtTime = 0;
        deathAnnounced = false;
    }

    public void onAttack(Entity targetEntity) {
        if (!(targetEntity instanceof EntityLivingBase)) {
            return;
        }
        EntityLivingBase target = (EntityLivingBase) targetEntity;
        long now = System.currentTimeMillis();

        if (target != lastTarget || now - lastAttackAt > 2500L) {
            comboCount = 0;
            lastComboMilestone = 0;
        }

        lastTarget = target;
        lastAttackAt = now;

        // count only valid hits outside full i-frames
        if (target.hurtTime <= 3) {
            comboCount++;
        }
    }

    public void onChat(S02PacketChat chat, SpeakerAudioPlayer player, boolean killCallouts) {
        if (!killCallouts || mc.thePlayer == null || chat.getChatComponent() == null) {
            return;
        }
        String text = chat.getChatComponent().getUnformattedText().toLowerCase(Locale.US);
        String self = mc.thePlayer.getName().toLowerCase(Locale.US);

        // catch server kill messages mentioning our username as the killer
        if (text.contains(self) && (text.contains("by " + self) || text.contains("killed by " + self)
                || text.contains("void by " + self) || text.contains("slain by " + self))) {
            announceKill(player);
        }
    }

    public void onTick(SpeakerAudioPlayer player, boolean killCallouts, boolean comboCallouts) {
        if (mc.thePlayer == null || mc.theWorld == null) {
            return;
        }

        long now = System.currentTimeMillis();

        // reset combo chain if the player gets hit back or target times out
        if (mc.thePlayer.hurtTime > lastPlayerHurtTime) {
            comboCount = 0;
            lastComboMilestone = 0;
        }
        lastPlayerHurtTime = mc.thePlayer.hurtTime;

        if (mc.thePlayer.isDead || mc.thePlayer.getHealth() <= 0.0f) {
            if (!deathAnnounced && killCallouts) {
                deathAnnounced = true;
                player.enqueue("combat/death.wav", true);
            }
            comboCount = 0;
            lastComboMilestone = 0;
            return;
        } else {
            deathAnnounced = false;
        }

        if (comboCallouts && comboCount > 0 && now - lastAttackAt <= 2500L) {
            if (comboCount >= 8 && lastComboMilestone < 8) {
                lastComboMilestone = 8;
                player.enqueue("combat/combo_8.wav", false);
            } else if (comboCount >= 5 && lastComboMilestone < 5) {
                lastComboMilestone = 5;
                player.enqueue("combat/combo_5.wav", false);
            } else if (comboCount >= 3 && lastComboMilestone < 3) {
                lastComboMilestone = 3;
                player.enqueue("combat/combo_3.wav", false);
            }
        }

        if (killCallouts && lastTarget instanceof EntityPlayer && now - lastAttackAt <= 5000L) {
            if (lastTarget.isDead || lastTarget.getHealth() <= 0.0f) {
                announceKill(player);
                lastTarget = null;
                comboCount = 0;
                lastComboMilestone = 0;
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
