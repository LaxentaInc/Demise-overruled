package wtf.demise.features.modules.impl.visual;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.player.EntityPlayer;
import wtf.demise.Demise;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.ColorValue;
import wtf.demise.features.values.impl.ModeValue;

import java.awt.*;

@ModuleInfo(name = "PlayerESP", description = "Highlights player models through walls.")
public class PlayerESP extends Module {
    public final ModeValue mode = new ModeValue("Mode", new String[]{"Chams", "Wallhack"}, "Chams", this);
    public final BoolValue colorVisible = new BoolValue("Color Visible", false, this, () -> mode.is("Chams"));
    public final BoolValue syncColor = new BoolValue("Sync Color", true, this, () -> mode.is("Chams"));
    public final ColorValue color = new ColorValue("Color", new Color(255, 80, 120, 170), this, () -> mode.is("Chams") && !syncColor.get());
    public final BoolValue friendColor = new BoolValue("Friend Color", true, this, () -> mode.is("Chams"));
    public final BoolValue showSelf = new BoolValue("Show Self", false, this);
    public final BoolValue showInvisibles = new BoolValue("Show Invisibles", true, this);

    // returns true when RendererLivingEntity should highlight this player model
    public boolean shouldHighlight(EntityPlayer player) {
        if (!isEnabled() || player == null || !player.isEntityAlive()) {
            return false;
        }
        if (player == Minecraft.getMinecraft().thePlayer && (!showSelf.get() || Minecraft.getMinecraft().gameSettings.thirdPersonView == 0)) {
            return false;
        }
        return showInvisibles.get() || !player.isInvisible();
    }

    public int getHighlightColor(EntityPlayer player) {
        if (friendColor.get() && Demise.INSTANCE.getFriendManager().isFriend(player)) {
            return new Color(85, 255, 85, 180).getRGB();
        }
        if (syncColor.get()) {
            int synced = getModule(Interface.class).color(0);
            int rgb = synced & 0x00FFFFFF;
            return (175 << 24) | rgb;
        }
        return color.get().getRGB();
    }
}
