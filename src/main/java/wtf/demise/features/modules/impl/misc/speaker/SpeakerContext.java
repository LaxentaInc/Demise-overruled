package wtf.demise.features.modules.impl.misc.speaker;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Items;
import net.minecraft.item.ItemArmor;
import net.minecraft.item.ItemStack;
import net.minecraft.scoreboard.Score;
import net.minecraft.scoreboard.ScoreObjective;
import net.minecraft.scoreboard.ScorePlayerTeam;
import net.minecraft.scoreboard.Scoreboard;
import wtf.demise.utils.player.PlayerUtils;

import java.util.Collection;
import java.util.Locale;

// shared match, lobby, npc, and team filtering for speaker monitors
public final class SpeakerContext {
    private static final Minecraft mc = Minecraft.getMinecraft();

    private SpeakerContext() {
    }

    public static boolean isInLobby() {
        if (mc.thePlayer == null || mc.theWorld == null) {
            return true;
        }

        // check hotbar for typical hub/lobby items (compass / nether star)
        for (int i = 0; i < 9; i++) {
            ItemStack stack = mc.thePlayer.inventory.getStackInSlot(i);
            if (stack != null && (stack.getItem() == Items.compass || stack.getItem() == Items.nether_star)) {
                return true;
            }
        }

        Scoreboard sb = mc.theWorld.getScoreboard();
        if (sb == null) {
            return false;
        }
        ScoreObjective obj = sb.getObjectiveInDisplaySlot(1);
        if (obj == null) {
            return false;
        }

        Collection<Score> scores = sb.getSortedScores(obj);
        for (Score s : scores) {
            ScorePlayerTeam team = sb.getPlayersTeam(s.getPlayerName());
            String line = ScorePlayerTeam.formatPlayerName(team, s.getPlayerName())
                    .replaceAll("§.", "")
                    .toLowerCase(Locale.US);
            if (line.contains("rank:") || line.contains("coins:") || line.contains("total kills:")
                    || line.contains("lobby") || line.contains("waiting")) {
                return true;
            }
        }
        return false;
    }

    public static boolean isInBedwarsMatch() {
        if (mc.theWorld == null || isInLobby()) {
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
        String title = obj.getDisplayName().replaceAll("§.", "").toLowerCase(Locale.US);
        if (!title.contains("bedwars") && !title.contains("bed wars")) {
            return false;
        }

        // confirm active match scoreboard has team bed status rows
        int teamRows = 0;
        for (Score s : sb.getSortedScores(obj)) {
            ScorePlayerTeam team = sb.getPlayersTeam(s.getPlayerName());
            String line = ScorePlayerTeam.formatPlayerName(team, s.getPlayerName())
                    .replaceAll("§.", "")
                    .toLowerCase(Locale.US);
            if (line.contains("red:") || line.contains("blue:") || line.contains("green:")
                    || line.contains("yellow:") || line.contains("aqua:") || line.contains("white:")
                    || line.contains("pink:") || line.contains("gray:") || line.contains("you")) {
                teamRows++;
            }
        }
        return teamRows >= 2;
    }

    public static boolean isValidHostile(EntityPlayer other) {
        if (other == null || other == mc.thePlayer || other.isDead) {
            return false;
        }
        // ignore shopkeepers, upgrade npcs, and bots not in the server tab list
        if (mc.getNetHandler() == null || mc.getNetHandler().getPlayerInfo(other.getUniqueID()) == null) {
            return false;
        }
        if (mc.thePlayer.isOnSameTeam(other) || PlayerUtils.isInTeam(other)) {
            return false;
        }
        if (hasSameLeatherChestColor(other)) {
            return false;
        }
        return true;
    }

    private static boolean hasSameLeatherChestColor(EntityPlayer other) {
        ItemStack selfChest = mc.thePlayer.inventory.armorInventory[2];
        ItemStack otherChest = other.inventory.armorInventory[2];
        if (selfChest == null || otherChest == null) {
            return false;
        }
        if (!(selfChest.getItem() instanceof ItemArmor) || !(otherChest.getItem() instanceof ItemArmor)) {
            return false;
        }
        ItemArmor selfArmor = (ItemArmor) selfChest.getItem();
        ItemArmor otherArmor = (ItemArmor) otherChest.getItem();
        if (selfArmor.getArmorMaterial() != ItemArmor.ArmorMaterial.LEATHER
                || otherArmor.getArmorMaterial() != ItemArmor.ArmorMaterial.LEATHER) {
            return false;
        }
        return selfArmor.getColor(selfChest) == otherArmor.getColor(otherChest);
    }
}
