package wtf.demise.gui.click.components.cosmetics;

import net.minecraft.util.MathHelper;
import org.lwjgl.opengl.GL11;
import org.lwjglx.input.Mouse;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleCategory;
import wtf.demise.features.values.Value;
import wtf.demise.features.values.impl.*;
import wtf.demise.gui.click.Component;
import wtf.demise.gui.click.ModuleIcons;
import wtf.demise.gui.click.PanelGui;
import wtf.demise.gui.click.components.impl.*;
import wtf.demise.gui.font.Fonts;
import wtf.demise.utils.math.MathUtils;
import wtf.demise.utils.misc.SoundUtil;
import wtf.demise.utils.render.MouseUtils;
import wtf.demise.utils.render.RenderUtils;
import wtf.demise.utils.render.RoundedUtils;

import java.awt.*;
import java.util.ArrayList;
import java.util.List;

// dedicated settings page for non-cape cosmetics inside the cosmetics render box
public class GenericCosmeticPage implements CosmeticPage {
    private static final Color CARD_BG = new Color(250, 247, 241, 175);
    private static final Color BORDER_DEFAULT = new Color(214, 204, 186, 170);
    private static final Color BORDER_ACCENT = new Color(185, 56, 41, 200);
    private static final Color PILL_BG = new Color(242, 236, 224, 195);
    private static final Color ACCENT = new Color(185, 56, 41, 255);
    private static final Color TEXT_PRIMARY = new Color(28, 25, 23, 255);
    private static final Color TEXT_MUTED = new Color(110, 102, 95, 255);
    private static final Color TRACK_OFF = new Color(200, 190, 174, 185);
    private static final Color KNOB = new Color(252, 250, 246, 245);

    private static final float HEADER_H = 44.0f;

    private final Module module;
    private final List<Component> settings = new ArrayList<>();
    private float scrollOffset = 0.0f;
    private float targetScrollOffset = 0.0f;
    private float maxScroll = 0.0f;

    public GenericCosmeticPage(Module module) {
        this.module = module;
        for (Value value : module.getValues()) {
            if (value instanceof BoolValue boolValue) {
                settings.add(new BooleanComponent(boolValue));
            } else if (value instanceof SliderValue sliderValue) {
                settings.add(new SliderComponent(sliderValue));
            } else if (value instanceof ModeValue modeValue) {
                settings.add(new ModeComponent(modeValue));
            } else if (value instanceof ColorValue colorValue) {
                settings.add(new ColorPickerComponent(colorValue));
            } else if (value instanceof MultiBoolValue multiBoolValue) {
                settings.add(new MultiBooleanComponent(multiBoolValue));
            } else if (value instanceof TextValue textValue) {
                settings.add(new StringComponent(textValue));
            }
        }
        settings.add(new KeybindComponent(module));
    }

    private float[] backRect(float x, float y) {
        return new float[]{x, y, 48.0f, 20.0f};
    }

    private float[] toggleRect(float x, float y, float w) {
        return new float[]{x + w - 24.0f, y + 4.5f, 20.0f, 11.0f};
    }

    @Override
    public void drawPage(float x, float y, float w, float h, int mouseX, int mouseY) {
        float[] backR = backRect(x, y);
        boolean backHover = MouseUtils.isHovered(backR[0], backR[1], backR[2], backR[3], mouseX, mouseY);
        RoundedUtils.drawRoundOutline(backR[0], backR[1], backR[2], backR[3], 4.0f, 0.7f, PILL_BG, backHover ? BORDER_ACCENT : BORDER_DEFAULT);
        var backFont = Fonts.outfitRegular.get(12.5f);
        backFont.drawCenteredString("< Back", backR[0] + backR[2] / 2.0f, backR[1] + (backR[3] - backFont.getHeight()) / 2.0f + 0.5f, TEXT_PRIMARY.getRGB());

        RenderUtils.drawImage(ModuleIcons.get(module, ModuleCategory.Cosmetics), x + 56.0f, y + 3.0f, 14, 14,
                module.isEnabled() ? ACCENT.getRGB() : TEXT_MUTED.getRGB());
        Fonts.outfitMedium.get(15.5f).drawString(module.getName(), x + 75.0f, y + 3.5f, TEXT_PRIMARY.getRGB());
        Fonts.outfitRegular.get(11.5f).drawString(module.getDescription(), x, y + 26.0f, TEXT_MUTED.getRGB());

        float[] togR = toggleRect(x, y, w);
        RoundedUtils.drawRound(togR[0], togR[1], togR[2], togR[3], 5.5f, module.isEnabled() ? ACCENT : TRACK_OFF);
        float knobX = module.isEnabled() ? togR[0] + togR[2] - 9.5f : togR[0] + 1.5f;
        RoundedUtils.drawRound(knobX, togR[1] + 1.5f, 8.0f, 8.0f, 4.0f, KNOB);

        float bodyY = y + HEADER_H;
        float bodyH = Math.max(40.0f, h - HEADER_H);
        RoundedUtils.drawRoundOutline(x, bodyY, w, bodyH, 5.0f, 0.8f, CARD_BG, BORDER_DEFAULT);

        float contentH = 8.0f;
        for (Component setting : settings) {
            if (setting.isVisible()) contentH += setting.getHeight();
        }
        maxScroll = Math.max(0.0f, contentH - bodyH);

        if (MouseUtils.isHovered(x, bodyY, w, bodyH, mouseX, mouseY)) {
            int wheel = Mouse.getDWheel();
            if (wheel != 0) {
                targetScrollOffset -= (wheel > 0 ? 22.0f : -22.0f);
                targetScrollOffset = MathHelper.clamp_float(targetScrollOffset, 0.0f, maxScroll);
            }
        }
        scrollOffset = MathUtils.interpolate(scrollOffset, targetScrollOffset, 0.25f);

        RenderUtils.scissor(x + 1.0f, bodyY + 1.0f, w - 2.0f, bodyH - 2.0f, PanelGui.interpolatedScale);
        GL11.glEnable(GL11.GL_SCISSOR_TEST);

        float curY = bodyY + 6.0f - scrollOffset;
        for (Component setting : settings) {
            if (!setting.isVisible()) continue;
            setting.setX(x + 6.0f);
            setting.setY(curY);
            setting.setWidth(w - 12.0f);
            setting.drawScreen(mouseX, mouseY);
            curY += setting.getHeight();
        }

        GL11.glDisable(GL11.GL_SCISSOR_TEST);
    }

    @Override
    public boolean mouseClicked(float x, float y, float w, float h, int mouseX, int mouseY, int mouseButton) {
        float[] backR = backRect(x, y);
        if (mouseButton == 0 && MouseUtils.isHovered(backR[0], backR[1], backR[2], backR[3], mouseX, mouseY)) {
            SoundUtil.playSound("demise.tick");
            return true;
        }

        float[] togR = toggleRect(x, y, w);
        if (mouseButton == 0 && MouseUtils.isHovered(togR[0] - 2.0f, togR[1] - 2.0f, togR[2] + 4.0f, togR[3] + 4.0f, mouseX, mouseY)) {
            module.toggle();
            SoundUtil.playSound("demise.tick");
            return false;
        }

        float bodyY = y + HEADER_H;
        float bodyH = Math.max(40.0f, h - HEADER_H);
        if (!MouseUtils.isHovered(x, bodyY, w, bodyH, mouseX, mouseY)) return false;

        for (Component setting : settings) {
            if (setting.isVisible() && MouseUtils.isHovered(setting.getX(), setting.getY(), setting.getWidth(), setting.getHeight(), mouseX, mouseY)) {
                setting.mouseClicked(mouseX, mouseY, mouseButton);
                return false;
            }
        }
        return false;
    }

    @Override
    public void mouseReleased(int mouseX, int mouseY, int state) {
        for (Component setting : settings) {
            if (setting.isVisible()) setting.mouseReleased(mouseX, mouseY, state);
        }
    }

    @Override
    public void keyTyped(char typedChar, int keyCode) {
        for (Component setting : settings) {
            if (setting.isVisible()) setting.keyTyped(typedChar, keyCode);
        }
    }
}
