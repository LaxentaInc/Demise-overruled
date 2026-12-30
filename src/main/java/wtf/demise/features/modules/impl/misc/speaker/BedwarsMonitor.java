package wtf.demise.features.modules.impl.misc.speaker;

import net.minecraft.block.BlockBed;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.network.play.server.S02PacketChat;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.BlockPos;
import wtf.demise.utils.render.RenderUtils;

import java.awt.*;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

// tracks bedwars team, home bed perimeter, enemy intrusions, hidden intruder esp, and bed destruction events
public class BedwarsMonitor {
    private static final String[] GAME_START_CLIPS = new String[]{
            "bedwars/game_start.wav",
            "bedwars/game_start_2.wav",
            "bedwars/game_start_3.wav",
            "bedwars/game_start_4.wav",
            "bedwars/game_start_5.wav"
    };
    private static final double BASE_PERIMETER_RADIUS = 18.0;
    private static final long INTRUDER_COOLDOWN_MS = 20000L;
    private static final long INTRUDER_ESP_DURATION_MS = 15000L;
    private static final int INTRUDER_ESP_COLOR = new Color(255, 75, 75, 115).getRGB();

    private final Minecraft mc = Minecraft.getMinecraft();

    private BlockPos homeBasePos = null;
    private BlockPos homeBedPos = null;
    private boolean bedIntact = false;
    private boolean announcedGameStart = false;
    private boolean announcedBedBroken = false;
    private int bedMissingTicks = 0;
    private long lastIntruderAlertAt = 0L;
    private long worldEnteredAt = 0L;
    private EntityPlayer trackedIntruder = null;
    private long intruderEspUntil = 0L;

    public void reset() {
        homeBasePos = null;
        homeBedPos = null;
        bedIntact = false;
        announcedGameStart = false;
        announcedBedBroken = false;
        bedMissingTicks = 0;
        lastIntruderAlertAt = 0L;
        worldEnteredAt = System.currentTimeMillis();
        trackedIntruder = null;
        intruderEspUntil = 0L;
    }

    public void onChat(S02PacketChat chat, SpeakerAudioPlayer player) {
        if (chat.getChatComponent() == null || !SpeakerContext.isInBedwarsMatch()) {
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

        if (!SpeakerContext.isInBedwarsMatch()) {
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
                String startClip = GAME_START_CLIPS[ThreadLocalRandom.current().nextInt(GAME_START_CLIPS.length)];
                player.enqueue(startClip, false);
            }
        }

        if (homeBedPos != null && bedIntact) {
            // unloaded chunks return air from getBlockState, so only check bed destruction while loaded
            if (mc.theWorld.isBlockLoaded(homeBedPos, false)) {
                if (mc.theWorld.getBlockState(homeBedPos).getBlock() instanceof BlockBed) {
                    bedMissingTicks = 0;
                } else if (++bedMissingTicks >= 3) {
                    bedIntact = false;
                    if (!announcedBedBroken) {
                        announcedBedBroken = true;
                        player.enqueue("bedwars/bed_broken.wav", true);
                    }
                }
            } else {
                bedMissingTicks = 0;
            }
        }

        BlockPos anchor = homeBedPos != null ? homeBedPos : homeBasePos;
        if (anchor != null && now - lastIntruderAlertAt >= INTRUDER_COOLDOWN_MS) {
            EntityPlayer intruder = findEnemyNearBase(anchor);
            if (intruder != null) {
                lastIntruderAlertAt = now;
                boolean hidden = intruder.isInvisible() || !mc.thePlayer.canEntityBeSeen(intruder);
                if (hidden) {
                    trackedIntruder = intruder;
                    intruderEspUntil = now + INTRUDER_ESP_DURATION_MS;
                    player.enqueue("bedwars/base_hidden_intruder.wav", false);
                } else {
                    player.enqueue("bedwars/base_intruder.wav", false);
                }
            }
        }
    }

    public void renderHiddenIntruderESP(float partialTicks) {
        if (trackedIntruder == null || mc.thePlayer == null || mc.theWorld == null) {
            return;
        }
        if (trackedIntruder.isDead || System.currentTimeMillis() > intruderEspUntil) {
            trackedIntruder = null;
            return;
        }

        double ix = trackedIntruder.lastTickPosX + (trackedIntruder.posX - trackedIntruder.lastTickPosX) * partialTicks;
        double iy = trackedIntruder.lastTickPosY + (trackedIntruder.posY - trackedIntruder.lastTickPosY) * partialTicks;
        double iz = trackedIntruder.lastTickPosZ + (trackedIntruder.posZ - trackedIntruder.lastTickPosZ) * partialTicks;
        double hw = trackedIntruder.width * 0.5;
        double vx = mc.getRenderManager().viewerPosX;
        double vy = mc.getRenderManager().viewerPosY;
        double vz = mc.getRenderManager().viewerPosZ;

        AxisAlignedBB box = new AxisAlignedBB(
                ix - hw - vx, iy - vy, iz - hw - vz,
                ix + hw - vx, iy + trackedIntruder.height - vy, iz + hw - vz
        );
        RenderUtils.drawAxisAlignedBB(box, true, true, INTRUDER_ESP_COLOR);
    }

    private EntityPlayer findEnemyNearBase(BlockPos anchor) {
        double maxDistSq = BASE_PERIMETER_RADIUS * BASE_PERIMETER_RADIUS;
        for (EntityPlayer other : mc.theWorld.playerEntities) {
            if (!SpeakerContext.isValidHostile(other)) {
                continue;
            }
            if (other.getDistanceSq(anchor) <= maxDistSq) {
                return other;
            }
        }
        return null;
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
}
