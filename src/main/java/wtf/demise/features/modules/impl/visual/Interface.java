package wtf.demise.features.modules.impl.visual;

import net.minecraft.block.material.Material;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.network.NetworkPlayerInfo;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.network.play.client.C08PacketPlayerBlockPlacement;
import net.minecraft.network.play.client.C0APacketAnimation;
import net.minecraft.util.MathHelper;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.GL11;
import wtf.demise.Demise;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.packet.PacketEvent;
import wtf.demise.events.impl.render.Render2DEvent;
import wtf.demise.events.impl.render.Render3DEvent;
import wtf.demise.events.impl.render.ShaderEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.values.impl.*;
import wtf.demise.gui.font.FontRenderer;
import wtf.demise.gui.font.Fonts;
import wtf.demise.utils.misc.SpoofSlotUtils;
import wtf.demise.utils.render.ColorUtils;
import wtf.demise.utils.render.RenderUtils;

import java.awt.*;
import java.util.ArrayList;
import java.util.Arrays;

@ModuleInfo(name = "Interface")
public class Interface extends Module {
    public final MultiBoolValue elements = new MultiBoolValue("Elements", Arrays.asList(
            new BoolValue("Watermark", true),
            new BoolValue("Stats pill", true),
            new BoolValue("Head badge", true),
            new BoolValue("Module list", true),
            new BoolValue("Armor", true),
            new BoolValue("Potion HUD", false),
            new BoolValue("Notification", true),
            new BoolValue("Keystrokes", false),
            new BoolValue("Info", false),
            new BoolValue("Motion graph", false),
            new BoolValue("Radar", false)
    ), this);

    public final ModeValue watermarkMode = new ModeValue("Watermark mode", new String[]{"Pill", "Text", "Blue archive", "Bivir"}, "Pill", this, () -> elements.isEnabled("Watermark"));
    public final BoolValue hideRender = new BoolValue("Hide render", true, this, () -> elements.isEnabled("Module list"));
    public final BoolValue notificationSounds = new BoolValue("Notification sounds", true, this, () -> elements.isEnabled("Notification"));
    private final ModeValue colorMode = new ModeValue("Color mode", new String[]{"Winter", "Blend", "Mango", "Snowy sky", "Miko", "Satin", "Gothic", "Cotton candy"}, "Winter", this);
    private final SliderValue fadeSpeed = new SliderValue("Fade speed", 1, 1, 10, 1, this);
    public final ModeValue bgStyle = new ModeValue("Background style", new String[]{"Transparent", "Opaque", "Custom"}, "Transparent", this, () -> elements.isEnabled("Module List"));
    public final ColorValue bgColor = new ColorValue("Background color", new Color(21, 21, 21), this, () -> bgStyle.is("Custom"));
    public final BoolValue chatCombine = new BoolValue("Chat combine", true, this);
    public final BoolValue funy = new BoolValue("funy", false, this);

    private ScaledResolution sr;
    private String cachedMode = "";
    private Color cachedColor1 = Color.white;
    private Color cachedColor2 = Color.white;
    private static final int BG_TRANSPARENT = new Color(0, 0, 0, 120).getRGB();
    private static final int BG_OPAQUE = new Color(21, 21, 21, 204).getRGB();
    private static final int WATERMARK_MAIN = new Color(255, 255, 255, 208).getRGB();
    private static final int WATERMARK_SUB = new Color(245, 245, 245, 208).getRGB();
    private static final int PILL_BG = new Color(18, 18, 22, 130).getRGB();
    private static final int PILL_BORDER = new Color(255, 255, 255, 32).getRGB();
    private static final int BADGE_ACCENT = new Color(214, 58, 58, 235).getRGB();

    private final ArrayList<Long> leftClicks = new ArrayList<>();
    private final ArrayList<Long> rightClicks = new ArrayList<>();
    private String cachedStatsText = "";
    private float cachedStatsWidth = 0.0f;
    private long lastStatsUpdateMs = 0L;

    @EventTarget
    public void onPacket(PacketEvent e) {
        if (e.getState() != PacketEvent.State.OUTGOING) {
            return;
        }
        if (e.getPacket() instanceof C0APacketAnimation) {
            leftClicks.add(System.currentTimeMillis());
        } else if (e.getPacket() instanceof C08PacketPlayerBlockPlacement) {
            rightClicks.add(System.currentTimeMillis());
        }
    }

    @EventTarget
    public void onRender2D(Render2DEvent event) {
        sr = event.scaledResolution();

        if (elements.isEnabled("Watermark")) {
            switch (watermarkMode.get()) {
                case "Pill":
                    drawFastPillWatermark();
                    break;
                case "Text":
                    FontRenderer titleFont = Fonts.urbanist.get(38);
                    FontRenderer verFont = Fonts.urbanist.get(27);
                    String clientName = Demise.INSTANCE.getClientName();
                    titleFont.drawString(clientName, 10, 10, WATERMARK_MAIN);
                    verFont.drawString(Demise.INSTANCE.getVersion(), titleFont.getStringWidth(clientName) + 11.5f, titleFont.getHeight() + 10 - verFont.getHeight() * 1.1f, WATERMARK_SUB);
                    break;
                case "Blue archive":
                    RenderUtils.drawImage(new ResourceLocation("demise/img/BAlogo/BA-base.png"), 0, 0, (int) (424 * 0.3f), (int) (250 * 0.3f));
                    RenderUtils.drawImage(new ResourceLocation("demise/img/BAlogo/BA-colored.png"), 0, 0, (int) (424 * 0.3f), (int) (250 * 0.3f), color());
                    break;
                case "Bivir":
                    RenderUtils.drawImage(new ResourceLocation("demise/img/bivir.png"), 10, 0, (int) (240 * 0.35f), (int) (240 * 0.35f));
                    break;
            }
        }

        if (elements.isEnabled("Armor")) {
            ArrayList<ItemStack> stuff = new ArrayList<>();
            boolean onWater = mc.thePlayer.isEntityAlive() && mc.thePlayer.isInsideOfMaterial(Material.water);
            int split = -3;
            for (int index = 3; index >= 0; --index) {
                ItemStack armor = mc.thePlayer.inventory.armorInventory[index];
                if (armor == null) continue;
                stuff.add(armor);
            }

            if (SpoofSlotUtils.getSpoofedStack() != null) {
                stuff.add(SpoofSlotUtils.getSpoofedStack());
            }

            for (ItemStack everything : stuff) {
                split += 16;

                RenderUtils.renderItemStack(everything, split + (double) event.scaledResolution().getScaledWidth() / 2 - 4, event.scaledResolution().getScaledHeight() - (onWater ? 67 : 57) + (mc.thePlayer.capabilities.isCreativeMode ? 10 : 0), 1, true, 0.5f);
            }
        }

        if (elements.isEnabled("Notification")) {
            Demise.INSTANCE.getNotificationManager().publish(false, false);
        }
    }

    @EventTarget
    public void onRender3D(Render3DEvent e) {
        if (!elements.isEnabled("Head badge") || mc.thePlayer == null || mc.theWorld == null) {
            return;
        }
        // render over self in third-person (other synced client users will plug in here)
        if (mc.gameSettings.thirdPersonView != 0) {
            renderHeadBadge(mc.thePlayer, e.partialTicks());
        }
    }

    private void drawFastPillWatermark() {
        long now = System.currentTimeMillis();
        if (now - lastStatsUpdateMs >= 100L || cachedStatsText.isEmpty()) {
            lastStatsUpdateMs = now;
            leftClicks.removeIf(t -> t + 1000L < now);
            rightClicks.removeIf(t -> t + 1000L < now);

            int ping = 0;
            if (mc.getNetHandler() != null && mc.thePlayer != null) {
                NetworkPlayerInfo info = mc.getNetHandler().getPlayerInfo(mc.thePlayer.getUniqueID());
                if (info != null) {
                    ping = MathHelper.clamp_int(info.getResponseTime(), 0, 999);
                }
            }

            if (elements.isEnabled("Stats pill")) {
                cachedStatsText = "DEMISE  |  " + Minecraft.getDebugFPS() + " FPS  |  "
                        + leftClicks.size() + "|" + rightClicks.size() + " CPS  |  " + ping + "ms";
            } else {
                cachedStatsText = "DEMISE";
            }
            cachedStatsWidth = Fonts.interRegular.get(15).getStringWidth(cachedStatsText);
        }

        float x = 8.0f;
        float y = 8.0f;
        float w = cachedStatsWidth + 14.0f;
        float h = 16.0f;

        RenderUtils.drawRect(x, y, w, h, PILL_BG);
        RenderUtils.drawRect(x, y, 2.0f, h, BADGE_ACCENT);
        RenderUtils.drawRect(x, y, w, 0.7f, PILL_BORDER);
        RenderUtils.drawRect(x, y + h - 0.7f, w, 0.7f, PILL_BORDER);
        Fonts.interRegular.get(15).drawString(cachedStatsText, x + 7.0f, y + 4.5f, WATERMARK_MAIN);
    }

    private void renderHeadBadge(EntityPlayer player, float partialTicks) {
        double ix = player.lastTickPosX + (player.posX - player.lastTickPosX) * partialTicks - mc.getRenderManager().viewerPosX;
        double iy = player.lastTickPosY + (player.posY - player.lastTickPosY) * partialTicks - mc.getRenderManager().viewerPosY + player.height + 0.58;
        double iz = player.lastTickPosZ + (player.posZ - player.lastTickPosZ) * partialTicks - mc.getRenderManager().viewerPosZ;

        String label = player.getName();
        int textW = mc.fontRendererObj.getStringWidth(label);
        int logoW = 11;
        int totalW = logoW + textW + 8;

        GlStateManager.pushMatrix();
        GlStateManager.translate(ix, iy, iz);
        GL11.glNormal3f(0.0f, 1.0f, 0.0f);
        GlStateManager.rotate(-mc.getRenderManager().playerViewY, 0.0f, 1.0f, 0.0f);
        GlStateManager.rotate(mc.getRenderManager().playerViewX, 1.0f, 0.0f, 0.0f);
        GlStateManager.scale(-0.022f, -0.022f, 0.022f);

        GlStateManager.disableLighting();
        GlStateManager.depthMask(false);
        GlStateManager.disableDepth();
        GlStateManager.enableBlend();
        GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);

        int left = -totalW / 2;
        Gui.drawRect(left, -6, left + totalW, 6, PILL_BG);
        Gui.drawRect(left, -6, left + logoW, 6, BADGE_ACCENT);
        mc.fontRendererObj.drawString("D", left + 3, -4, -1);
        mc.fontRendererObj.drawStringWithShadow(label, left + logoW + 4, -4, -1);

        GlStateManager.enableDepth();
        GlStateManager.depthMask(true);
        GlStateManager.enableLighting();
        GlStateManager.disableBlend();
        GlStateManager.popMatrix();
    }

    @EventTarget
    public void onShader2D(ShaderEvent e) {
        if (elements.isEnabled("Watermark")) {
            switch (watermarkMode.get()) {
                case "Text":
                    Fonts.urbanist.get(38).drawString(Demise.INSTANCE.getClientName(), 10, 10, Color.black.getRGB());
                    Fonts.urbanist.get(27).drawString(Demise.INSTANCE.getVersion(), Fonts.urbanist.get(38).getStringWidth(Demise.INSTANCE.getClientName()) + 11.5f, Fonts.urbanist.get(38).getHeight() + 10 - Fonts.urbanist.get(27).getHeight() * 1.1f, Color.black.getRGB());
                    break;
                case "Blue archive":
                    RenderUtils.drawImage(new ResourceLocation("demise/img/BAlogo/BA-base.png"), 0, 0, (int) (424 * 0.3f), (int) (250 * 0.3f), Color.black.getRGB());
                    RenderUtils.drawImage(new ResourceLocation("demise/img/BAlogo/BA-colored.png"), 0, 0, (int) (424 * 0.3f), (int) (250 * 0.3f), Color.black.getRGB());
                    break;
            }
        }

        // skip heavy 3d armor item rendering inside 2d shader passes to save gpu fillrate
        if (elements.isEnabled("Notification")) {
            Demise.INSTANCE.getNotificationManager().publish(true, e.getShaderType() == ShaderEvent.ShaderType.GLOW);
        }
    }

    public FontRenderer getFr() {
        return Fonts.interRegular.get(15);
    }

    public int color() {
        return color(0);
    }

    public int color(int counter, int alpha) {
        String mode = colorMode.get();
        if (!mode.equals(cachedMode)) {
            cachedMode = mode;
            switch (mode) {
                case "Blend":
                    cachedColor1 = new Color(71, 148, 253);
                    cachedColor2 = new Color(71, 253, 160);
                    break;
                case "Mango":
                    cachedColor1 = new Color(255, 200, 75);
                    cachedColor2 = new Color(255, 83, 73);
                    break;
                case "Snowy sky":
                    cachedColor1 = new Color(1, 171, 179);
                    cachedColor2 = new Color(234, 234, 234);
                    break;
                case "Miko":
                    cachedColor1 = new Color(255, 100, 100);
                    cachedColor2 = new Color(255, 255, 255);
                    break;
                case "Satin":
                    cachedColor1 = new Color(215, 60, 67);
                    cachedColor2 = new Color(140, 23, 39);
                    break;
                case "Gothic":
                    cachedColor1 = new Color(31, 30, 30);
                    cachedColor2 = new Color(196, 190, 190);
                    break;
                case "Cotton candy":
                    cachedColor1 = new Color(202, 153, 221);
                    cachedColor2 = new Color(103, 244, 253);
                    break;
                default:
                    cachedColor1 = Color.white;
                    cachedColor2 = Color.white;
                    break;
            }
        }

        int rgb = ColorUtils.colorSwitch(cachedColor1, cachedColor2, 2000.0F, counter, 75L, fadeSpeed.get()).getRGB();
        return (rgb & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    public int color(int counter) {
        return color(counter, 255);
    }

    public int bgColor() {
        return switch (bgStyle.get()) {
            case "Transparent" -> BG_TRANSPARENT;
            case "Opaque" -> BG_OPAQUE;
            case "Custom" -> bgColor.get().getRGB();
            default -> -1;
        };
    }
}