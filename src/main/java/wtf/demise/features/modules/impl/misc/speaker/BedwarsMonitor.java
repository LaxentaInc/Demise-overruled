package wtf.demise.features.modules.impl.misc.speaker;

import net.minecraft.block.BlockBed;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.network.play.server.S02PacketChat;
import net.minecraft.scoreboard.ScoreObjective;
import net.minecraft.scoreboard.Scoreboard;
import net.minecraft.util.BlockPos;
import wtf.demise.utils.player.PlayerUtils;

import java.util.Locale;

// tracks bedwars team, home bed perimeter, enemy intrusions, and bed destruction events
public class BedwarsMonitor {
    private static final double BASE_PERIMETER_RADIUS = 18.0;
    private static final long INTRUDER_COOLDOWN_MS = 20000L;

    private final Minecraft mc = Minecraft.getMinecraft();

    private BlockPos homeBasePos = null;
    private BlockPos homeBedPos = null;
    private boolean bedIntact = false;
    private boolean announcedGameStart = false;
    private boolean announcedBedBroken = false;
    private long lastIntruderAlertAt = 0L;
    private long worldEnteredAt = 0L;

    public void reset() {
        homeBasePos = null;
        homeBedPos = null;
        bedIntact = false;
        announcedGameStart = false;
        announcedBedBroken = false;
        lastIntruderAlertAt = 0L;
        worldEnteredAt = System.currentTimeMillis();
    }

    public void onChat(S02PacketChat chat, SpeakerAudioPlayer player) {
        if (chat.getChatComponent() == null || !isInBedwarsMatch()) {
            return;
        }
        String text = chat.getChatComponent().getUnformattedText().toLowerCase(Locale.US);

        if (!announcedBedBroken && (text.contains("your bed was destroyed")
                || text.contains("your bed was broken")
                || text.contains("bed destruction") && text.contains("your bed"))) {
            announcedBedBroken = true;
            bedIntact = false;
            player.enqueue("bedwars/bed_broken.wav", true);
        }
    }

    public void onTick(SpeakerAudioPlayer player) {
        if (mc.thePlayer == null || mc.theWorld == null) {
            return;
        }

        if (!isInBedwarsMatch()) {
            return;
        }

        long now = System.currentTimeMillis();
        // wait briefly after world join for spawn position and blocks to settle
        if (now - worldEnteredAt < 1500L) {
            return;
        }

        if (homeBasePos == null && mc.thePlayer.onGround) {
            homeBasePos = new BlockPos(mc.thePlayer.posX, mc.thePlayer.posY, mc.thePlayer.posZ);
            homeBedPos = findNearestBed(homeBasePos, 20);
            bedIntact = homeBedPos != null;
            if (!announcedGameStart) {
                announcedGameStart = true;
                player.enqueue("bedwars/game_start.wav", false);
            }
        }

        if (homeBedPos != null && bedIntact) {
            if (!(mc.theWorld.getBlockState(homeBedPos).getBlock() instanceof BlockBed)) {
                bedIntact = false;
                if (!announcedBedBroken) {
                    announcedBedBroken = true;
                    player.enqueue("bedwars/bed_broken.wav", true);
                }
            }
        }

        BlockPos anchor = homeBedPos != null ? homeBedPos : homeBasePos;
        if (anchor != null && now - lastIntruderAlertAt >= INTRUDER_COOLDOWN_MS) {
            if (isEnemyNearBase(anchor)) {
                lastIntruderAlertAt = now;
                player.enqueue("bedwars/base_intruder.wav", false);
            }
        }
    }

    private boolean isEnemyNearBase(BlockPos anchor) {
        double maxDistSq = BASE_PERIMETER_RADIUS * BASE_PERIMETER_RADIUS;
        for (EntityPlayer other : mc.theWorld.playerEntities) {
            if (other == null || other == mc.thePlayer || other.isDead || other.isInvisible()) {
                continue;
            }
            if (PlayerUtils.isInTeam(other)) {
                continue;
            }
            if (other.getDistanceSq(anchor) <= maxDistSq) {
                return true;
            }
        }
        return false;
    }

    private BlockPos findNearestBed(BlockPos center, int radius) {
        BlockPos best = null;
        double bestDistSq = Double.MAX_VALUE;
        for (int dx = -radius; dx <= radius; dx++) {
            for (int dy = -6; dy <= 6; dy++) {
                for (int dz = -radius; dz <= radius; dz++) {
                    BlockPos pos = center.add(dx, dy, dz);
                    if (mc.theWorld.getBlockState(pos).getBlock() instanceof BlockBed) {
                        double d2 = pos.distanceSq(center);
                        if (d2 < bestDistSq) {
                            bestDistSq = d2;
                            best = pos;
                        }
                    }
                }
            }
        }
        return best;
    }

    private boolean isInBedwarsMatch() {
        if (mc.theWorld == null) {
            return false;
        }
        Scoreboard sb = mc.theWorld.getScoreboard();
        if (sb == null) {
            return false;
        }
        ScoreObjective obj = sb.getObjectiveInDisplaySlot(1);
        if (obj == null || obj.getDisplayName() == null) {
            return false;
        }
        String title = obj.getDisplayName().toLowerCase(Locale.US);
        return title.contains("bedwars") || title.contains("bed wars");
    }
}
