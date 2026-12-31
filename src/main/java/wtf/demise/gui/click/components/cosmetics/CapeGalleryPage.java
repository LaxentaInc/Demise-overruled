package wtf.demise.gui.click.components.cosmetics;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.util.MathHelper;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.GL11;
import org.lwjglx.input.Mouse;
import wtf.demise.features.modules.impl.visual.Cape;
import wtf.demise.gui.click.PanelGui;
import wtf.demise.gui.font.Fonts;
import wtf.demise.utils.math.MathUtils;
import wtf.demise.utils.misc.SoundUtil;
import wtf.demise.utils.render.MouseUtils;
import wtf.demise.utils.render.RenderUtils;
import wtf.demise.utils.render.RoundedUtils;

import java.awt.*;
import java.util.ArrayList;
import java.util.List;

// visual cape gallery page showing every cape as a selectable rendered cape card
public class CapeGalleryPage implements CosmeticPage {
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
    private static final float OPTIONS_H = 22.0f;

    private final Cape cape;
    private final List<CapeEntry> entries = new ArrayList<>();
    private float scrollOffset = 0.0f;
    private float targetScrollOffset = 0.0f;
    private float maxScroll = 0.0f;

    private static final class CapeEntry {
        final String label;
        final String capeMode;
        final String subMode;
        final ResourceLocation texture;

        CapeEntry(String label, String capeMode, String subMode, ResourceLocation texture) {
            this.label = label;
            this.capeMode = capeMode;
            this.subMode = subMode;
            this.texture = texture;
        }
    }

    public CapeGalleryPage(Cape cape) {
        this.cape = cape;
        entries.add(new CapeEntry("Default", "Default", null, null));
        entries.add(new CapeEntry("Normal", "Normal", null, new ResourceLocation("demise/texture/cape/cape.png")));

        String[] riseTextures = {"RiseCape", "RiseCapeRed", "RiseCapeGreen", "RiseCapeBlue", "RiseCapeGato"};
        String[] riseModes = cape.riseMode.getModes();
        for (int i = 0; i < riseModes.length; i++) {
            String tex = i < riseTextures.length ? riseTextures[i] : "RiseCape";
            entries.add(new CapeEntry("Rise " + riseModes[i], "Rise", riseModes[i],
                    new ResourceLocation("demise/texture/cape/rise/" + tex + ".png")));
        }

        for (String cosName : cape.cosmeticsMode.getModes()) {
            entries.add(new CapeEntry(formatCapeName(cosName), "Cosmetics", cosName,
                    new ResourceLocation("demise/cosmetics/textures/" + cosName + ".png")));
        }

        for (String mcName : cape.mcMode.getModes()) {
            entries.add(new CapeEntry(mcName, "Minecraft", mcName,
                    new ResourceLocation("demise/texture/cape/mc/" + mcName + ".png")));
        }
    }

    private String formatCapeName(String raw) {
        String[] parts = raw.replace("winterfest_", "").replace("cape_", "").split("_");
        StringBuilder sb = new StringBuilder();
        for (String p : parts) {
            if (p.isEmpty()) continue;
            if (sb.length() > 0) sb.append(' ');
            sb.append(Character.toUpperCase(p.charAt(0))).append(p.substring(1));
        }
        return sb.toString();
    }

    private boolean isSelected(CapeEntry entry) {
        if (!cape.capeMode.is(entry.capeMode)) return false;
        if ("Cosmetics".equals(entry.capeMode)) return cape.cosmeticsMode.is(entry.subMode);
        if ("Rise".equals(entry.capeMode)) return cape.riseMode.is(entry.subMode);
        if ("Minecraft".equals(entry.capeMode)) return cape.mcMode.is(entry.subMode);
        return true;
    }

    private void selectEntry(CapeEntry entry) {
        if (!cape.isEnabled()) {
            cape.toggle();
        }
        cape.capeMode.set(entry.capeMode);
        if ("Cosmetics".equals(entry.capeMode) && entry.subMode != null) {
            cape.cosmeticsMode.set(entry.subMode);
        } else if ("Rise".equals(entry.capeMode) && entry.subMode != null) {
            cape.riseMode.set(entry.subMode);
        } else if ("Minecraft".equals(entry.capeMode) && entry.subMode != null) {
            cape.mcMode.set(entry.subMode);
        }
        SoundUtil.playSound("demise.tick");
    }

    private float[] backRect(float x, float y) {
        return new float[]{x, y, 48.0f, 20.0f};
    }

    private float[] toggleRect(float x, float y, float w) {
        return new float[]{x + w - 24.0f, y + 4.5f, 20.0f, 11.0f};
    }

    private float[] optionRect(float x, float y, int index) {
        float optY = y + HEADER_H + 2.0f;
        float optW = 66.0f;
        return new float[]{x + index * (optW + 6.0f), optY, optW, 18.0f};
    }

    @Override
    public void drawPage(float x, float y, float w, float h, int mouseX, int mouseY) {
        // top header: back button, title, master toggle
        float[] backR = backRect(x, y);
        boolean backHover = MouseUtils.isHovered(backR[0], backR[1], backR[2], backR[3], mouseX, mouseY);
        RoundedUtils.drawRoundOutline(backR[0], backR[1], backR[2], backR[3], 4.0f, 0.7f, PILL_BG, backHover ? BORDER_ACCENT : BORDER_DEFAULT);
        var backFont = Fonts.outfitRegular.get(12.5f);
        backFont.drawCenteredString("< Back", backR[0] + backR[2] / 2.0f, backR[1] + (backR[3] - backFont.getHeight()) / 2.0f + 0.5f, TEXT_PRIMARY.getRGB());

        Fonts.outfitMedium.get(15.5f).drawString("Cape Gallery", x + 56.0f, y + 3.5f, TEXT_PRIMARY.getRGB());

        float[] togR = toggleRect(x, y, w);
        RoundedUtils.drawRound(togR[0], togR[1], togR[2], togR[3], 5.5f, cape.isEnabled() ? ACCENT : TRACK_OFF);
        float knobX = cape.isEnabled() ? togR[0] + togR[2] - 9.5f : togR[0] + 1.5f;
        RoundedUtils.drawRound(knobX, togR[1] + 1.5f, 8.0f, 8.0f, 4.0f, KNOB);

        // quick option pills
        drawOptionPill(optionRect(x, y, 0), "Cloth", cape.clothPhysics.get(), mouseX, mouseY);
        drawOptionPill(optionRect(x, y, 1), "Enchanted", cape.enchanted.get(), mouseX, mouseY);
        drawOptionPill(optionRect(x, y, 2), "Tint", cape.tint.get(), mouseX, mouseY);

        // scrollable grid of literal cape cards
        float gridY = y + HEADER_H + OPTIONS_H + 4.0f;
        float gridH = Math.max(40.0f, h - (gridY - y));
        int cols = w >= 250.0f ? 3 : 2;
        float gap = 7.0f;
        float cardW = (w - gap * (cols - 1)) / cols;
        float cardH = 74.0f;

        int rows = (int) Math.ceil(entries.size() / (double) cols);
        float totalGridH = rows * (cardH + gap);
        maxScroll = Math.max(0.0f, totalGridH - gridH);

        if (MouseUtils.isHovered(x, gridY, w, gridH, mouseX, mouseY)) {
            int wheel = Mouse.getDWheel();
            if (wheel != 0) {
                targetScrollOffset -= (wheel > 0 ? 28.0f : -28.0f);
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

            CapeEntry entry = entries.get(i);
            boolean selected = isSelected(entry);
            boolean hovered = MouseUtils.isHovered(cx, cy, cardW, cardH, mouseX, mouseY);

            Color bg = selected ? CARD_BG_ACTIVE : CARD_BG;
            Color border = selected ? BORDER_ACCENT : (hovered ? new Color(185, 56, 41, 140) : BORDER_DEFAULT);
            RoundedUtils.drawRoundOutline(cx, cy, cardW, cardH, 5.0f, selected ? 1.1f : 0.7f, bg, border);

            // render actual cape front face uv (1/64..11/64, 1/32..17/32)
            float capeDrawW = 30.0f;
            float capeDrawH = 48.0f;
            float capeDrawX = cx + (cardW - capeDrawW) / 2.0f;
            float capeDrawY = cy + 6.0f;

            ResourceLocation tex = entry.texture;
            if (tex == null && Minecraft.getMinecraft().thePlayer != null) {
                tex = Minecraft.getMinecraft().thePlayer.getLocationCape();
            }

            if (tex != null) {
                GlStateManager.pushMatrix();
                GlStateManager.enableBlend();
                GlStateManager.color(1.0f, 1.0f, 1.0f, 1.0f);
                Minecraft.getMinecraft().getTextureManager().bindTexture(tex);
                int[] grid = net.minecraft.client.renderer.entity.layers.LayerCape.detectBoundCapeGrid();
                int sheetCols = grid[0];
                int sheetRows = grid[1];
                if (sheetCols > 1 || sheetRows > 1) {
                    int totalFrames = sheetCols * sheetRows;
                    int frame = (int) ((System.currentTimeMillis() / 90L) % totalFrames);
                    int colIdx = frame % sheetCols;
                    int rowIdx = frame / sheetCols;
                    Gui.drawScaledCustomSizeModalRect((int) capeDrawX, (int) capeDrawY,
                            colIdx * 64.0f + 1.0f, rowIdx * 32.0f + 1.0f, 10, 16,
                            (int) capeDrawW, (int) capeDrawH, 64.0f * sheetCols, 32.0f * sheetRows);
                } else {
                    Gui.drawScaledCustomSizeModalRect((int) capeDrawX, (int) capeDrawY, 1.0f, 1.0f, 10, 16,
                            (int) capeDrawW, (int) capeDrawH, 64.0f, 32.0f);
                }
                GlStateManager.popMatrix();
            } else {
                RoundedUtils.drawRoundOutline(capeDrawX, capeDrawY, capeDrawW, capeDrawH, 3.0f, 0.7f, PILL_BG, BORDER_DEFAULT);
                Fonts.outfitRegular.get(10.5f).drawCenteredString("Skin", capeDrawX + capeDrawW / 2.0f, capeDrawY + 20.0f, TEXT_MUTED.getRGB());
            }

            String label = trimLabel(entry.label, cardW - 8.0f);
            Fonts.outfitRegular.get(11.5f).drawCenteredString(label, cx + cardW / 2.0f, cy + cardH - 14.0f,
                    selected ? ACCENT.getRGB() : TEXT_PRIMARY.getRGB());
        }

        GL11.glDisable(GL11.GL_SCISSOR_TEST);
    }

    private String trimLabel(String text, float maxW) {
        var font = Fonts.outfitRegular.get(11.5f);
        if (font.getStringWidth(text) <= maxW) return text;
        int end = text.length();
        while (end > 0 && font.getStringWidth(text.substring(0, end) + "..") > maxW) {
            end--;
        }
        return text.substring(0, end) + "..";
    }

    private void drawOptionPill(float[] r, String label, boolean active, int mouseX, int mouseY) {
        boolean hovered = MouseUtils.isHovered(r[0], r[1], r[2], r[3], mouseX, mouseY);
        RoundedUtils.drawRoundOutline(r[0], r[1], r[2], r[3], 4.0f, 0.7f, active ? PILL_ACTIVE : PILL_BG,
                (active || hovered) ? BORDER_ACCENT : BORDER_DEFAULT);
        var pillFont = Fonts.outfitRegular.get(12.0f);
        pillFont.drawCenteredString(label, r[0] + r[2] / 2.0f, r[1] + (r[3] - pillFont.getHeight()) / 2.0f + 0.5f,
                active ? ACCENT.getRGB() : TEXT_PRIMARY.getRGB());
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
            cape.toggle();
            SoundUtil.playSound("demise.tick");
            return false;
        }

        float[] p0 = optionRect(x, y, 0);
        if (MouseUtils.isHovered(p0[0], p0[1], p0[2], p0[3], mouseX, mouseY)) {
            cape.clothPhysics.toggle();
            SoundUtil.playSound("demise.tick");
            return false;
        }
        float[] p1 = optionRect(x, y, 1);
        if (MouseUtils.isHovered(p1[0], p1[1], p1[2], p1[3], mouseX, mouseY)) {
            cape.enchanted.toggle();
            SoundUtil.playSound("demise.tick");
            return false;
        }
        float[] p2 = optionRect(x, y, 2);
        if (MouseUtils.isHovered(p2[0], p2[1], p2[2], p2[3], mouseX, mouseY)) {
            cape.tint.toggle();
            SoundUtil.playSound("demise.tick");
            return false;
        }

        float gridY = y + HEADER_H + OPTIONS_H + 4.0f;
        float gridH = Math.max(40.0f, h - (gridY - y));
        if (!MouseUtils.isHovered(x, gridY, w, gridH, mouseX, mouseY)) return false;

        int cols = w >= 250.0f ? 3 : 2;
        float gap = 7.0f;
        float cardW = (w - gap * (cols - 1)) / cols;
        float cardH = 74.0f;

        for (int i = 0; i < entries.size(); i++) {
            int col = i % cols;
            int row = i / cols;
            float cx = x + col * (cardW + gap);
            float cy = gridY + row * (cardH + gap) - scrollOffset;
            if (MouseUtils.isHovered(cx, cy, cardW, cardH, mouseX, mouseY)) {
                selectEntry(entries.get(i));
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
