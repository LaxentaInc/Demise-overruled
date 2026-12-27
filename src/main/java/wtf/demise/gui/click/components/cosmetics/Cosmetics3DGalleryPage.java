package wtf.demise.gui.click.components.cosmetics;

import net.minecraft.util.MathHelper;
import org.lwjgl.opengl.GL11;
import org.lwjglx.input.Mouse;
import wtf.demise.features.modules.impl.visual.Cosmetics3D;
import wtf.demise.gui.click.PanelGui;
import wtf.demise.gui.font.Fonts;
import wtf.demise.utils.math.MathUtils;
import wtf.demise.utils.misc.SoundUtil;
import wtf.demise.utils.render.MouseUtils;
import wtf.demise.utils.render.RenderUtils;
import wtf.demise.utils.render.RoundedUtils;
import wtf.demise.utils.render.bedrock.BedrockCosmeticsManager;

import java.awt.*;
import java.util.List;

// gallery page for toggling animated 3d bedrock hats, wings, scarves, and pets
public class Cosmetics3DGalleryPage implements CosmeticPage {
    private static final Color CARD_BG = new Color(250, 247, 241, 175);
    private static final Color CARD_BG_ACTIVE = new Color(185, 56, 41, 24);
    private static final Color BORDER_DEFAULT = new Color(214, 204, 186, 170);
    private static final Color BORDER_ACCENT = new Color(185, 56, 41, 220);
    private static final Color PILL_BG = new Color(242, 236, 224, 195);
    private static final Color PILL_ACTIVE = new Color(185, 56, 41, 32);
    private static final Color ACCENT = new Color(185, 56, 41, 255);
    private static final Color TEXT_PRIMARY = new Color(28, 25, 23, 255);
    private static final Color TEXT_MUTED = new Color(110, 102, 95, 255);
    private static final Color TRACK_OFF = new Color(200, 190, 174, 185);
    private static final Color KNOB = new Color(252, 250, 246, 245);

    private static final float HEADER_H = 26.0f;

    private final Cosmetics3D module;
    private float scrollOffset = 0.0f;
    private float targetScrollOffset = 0.0f;
    private float maxScroll = 0.0f;

    public Cosmetics3DGalleryPage(Cosmetics3D module) {
        this.module = module;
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

        Fonts.outfitMedium.get(15.5f).drawString("3D Cosmetics", x + 56.0f, y + 3.5f, TEXT_PRIMARY.getRGB());

        float[] togR = toggleRect(x, y, w);
        RoundedUtils.drawRound(togR[0], togR[1], togR[2], togR[3], 5.5f, module.isEnabled() ? ACCENT : TRACK_OFF);
        float knobX = module.isEnabled() ? togR[0] + togR[2] - 9.5f : togR[0] + 1.5f;
        RoundedUtils.drawRound(knobX, togR[1] + 1.5f, 8.0f, 8.0f, 4.0f, KNOB);

        float gridY = y + HEADER_H + 4.0f;
        float gridH = Math.max(40.0f, h - HEADER_H - 4.0f);
        int cols = w >= 240.0f ? 2 : 1;
        float gap = 7.0f;
        float cardW = (w - gap * (cols - 1)) / cols;
        float cardH = 38.0f;

        List<BedrockCosmeticsManager.Entry> entries = BedrockCosmeticsManager.ENTRIES;
        int rows = (int) Math.ceil(entries.size() / (double) cols);
        float totalGridH = rows * (cardH + gap);
        maxScroll = Math.max(0.0f, totalGridH - gridH);

        if (MouseUtils.isHovered(x, gridY, w, gridH, mouseX, mouseY)) {
            int wheel = Mouse.getDWheel();
            if (wheel != 0) {
                targetScrollOffset -= (wheel > 0 ? 24.0f : -24.0f);
                targetScrollOffset = MathHelper.clamp_float(targetScrollOffset, 0.0f, maxScroll);
            }
        }
        scrollOffset = MathUtils.interpolate(scrollOffset, targetScrollOffset, 0.25f);

        RenderUtils.scissor(x - 2.0f, gridY, w + 4.0f, gridH, PanelGui.interpolatedScale);
        GL11.glEnable(GL11.GL_SCISSOR_TEST);

        for (int i = 0; i < entries.size(); i++) {
            int col = i % cols;
            int row = i / cols;
            float cx = x + col * (cardW + gap);
            float cy = gridY + row * (cardH + gap) - scrollOffset;

            if (cy + cardH < gridY - 4.0f || cy > gridY + gridH + 4.0f) continue;

            BedrockCosmeticsManager.Entry entry = entries.get(i);
            boolean active = module.isCosmeticEnabled(entry.id);
            boolean hovered = MouseUtils.isHovered(cx, cy, cardW, cardH, mouseX, mouseY);

            RoundedUtils.drawRoundOutline(cx, cy, cardW, cardH, 5.0f, active ? 1.0f : 0.7f,
                    active ? CARD_BG_ACTIVE : CARD_BG,
                    active ? BORDER_ACCENT : (hovered ? new Color(185, 56, 41, 140) : BORDER_DEFAULT));

            Fonts.outfitMedium.get(13.5f).drawString(entry.displayName, cx + 9.0f, cy + 7.5f,
                    active ? ACCENT.getRGB() : TEXT_PRIMARY.getRGB());

            var slotFont = Fonts.outfitRegular.get(10.5f);
            String slotTag = entry.slot.tag;
            float tagW = slotFont.getStringWidth(slotTag) + 10.0f;
            RoundedUtils.drawRound(cx + 9.0f, cy + 21.5f, tagW, 12.0f, 3.0f, active ? PILL_ACTIVE : PILL_BG);
            slotFont.drawCenteredString(slotTag, cx + 9.0f + tagW / 2.0f, cy + 21.5f + (12.0f - slotFont.getHeight()) / 2.0f + 0.5f,
                    active ? ACCENT.getRGB() : TEXT_MUTED.getRGB());

            float swX = cx + cardW - 28.0f;
            float swY = cy + (cardH - 11.0f) / 2.0f;
            RoundedUtils.drawRound(swX, swY, 20.0f, 11.0f, 5.5f, active ? ACCENT : TRACK_OFF);
            RoundedUtils.drawRound(active ? swX + 10.5f : swX + 1.5f, swY + 1.5f, 8.0f, 8.0f, 4.0f, KNOB);
        }

        GL11.glDisable(GL11.GL_SCISSOR_TEST);
    }

    @Override
    public boolean mouseClicked(float x, float y, float w, float h, int mouseX, int mouseY, int mouseButton) {
        if (mouseButton != 0) return false;

        float[] backR = backRect(x, y);
        if (MouseUtils.isHovered(backR[0], backR[1], backR[2], backR[3], mouseX, mouseY)) {
            SoundUtil.playSound("demise.tick");
            return true;
        }

        float[] togR = toggleRect(x, y, w);
        if (MouseUtils.isHovered(togR[0] - 2.0f, togR[1] - 2.0f, togR[2] + 4.0f, togR[3] + 4.0f, mouseX, mouseY)) {
            module.toggle();
            SoundUtil.playSound("demise.tick");
            return false;
        }

        float gridY = y + HEADER_H + 4.0f;
        float gridH = Math.max(40.0f, h - HEADER_H - 4.0f);
        if (!MouseUtils.isHovered(x, gridY, w, gridH, mouseX, mouseY)) return false;

        int cols = w >= 240.0f ? 2 : 1;
        float gap = 7.0f;
        float cardW = (w - gap * (cols - 1)) / cols;
        float cardH = 38.0f;

        List<BedrockCosmeticsManager.Entry> entries = BedrockCosmeticsManager.ENTRIES;
        for (int i = 0; i < entries.size(); i++) {
            int col = i % cols;
            int row = i / cols;
            float cx = x + col * (cardW + gap);
            float cy = gridY + row * (cardH + gap) - scrollOffset;
            if (MouseUtils.isHovered(cx, cy, cardW, cardH, mouseX, mouseY)) {
                if (!module.isEnabled()) {
                    module.toggle();
                }
                module.toggleCosmetic(entries.get(i).id);
                SoundUtil.playSound("demise.tick");
                return false;
            }
        }
        return false;
    }

    @Override
    public void mouseReleased(int mouseX, int mouseY, int state) {
    }

    @Override
    public void keyTyped(char typedChar, int keyCode) {
    }
}
