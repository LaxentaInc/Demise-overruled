package wtf.demise.features.modules.impl.visual;

import net.minecraft.block.material.Material;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import wtf.demise.Demise;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.render.Render2DEvent;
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
            new BoolValue("Module list", true),
            new BoolValue("Armor", true),
            new BoolValue("Potion HUD", true),
            new BoolValue("Notification", true),
            new BoolValue("Keystrokes", true),
            new BoolValue("Info", true),
            new BoolValue("Motion graph", false),
            new BoolValue("Radar", false)
    ), this);

    public final ModeValue watermarkMode = new ModeValue("Watermark mode", new String[]{"Text", "Blue archive", "Bivir"}, "Text", this, () -> elements.isEnabled("Watermark"));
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

    @EventTarget
    public void onRender2D(Render2DEvent event) {
        sr = event.scaledResolution();

        if (elements.isEnabled("Watermark")) {
            switch (watermarkMode.get()) {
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