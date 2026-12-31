package wtf.demise.gui.click.components.config;

import lombok.Getter;
import lombok.Setter;
import wtf.demise.Demise;
import wtf.demise.gui.click.IComponent;
import wtf.demise.gui.click.PanelGui;
import wtf.demise.gui.font.Fonts;
import wtf.demise.utils.math.MathUtils;
import wtf.demise.utils.misc.ChatUtils;
import wtf.demise.utils.render.ColorUtils;
import wtf.demise.utils.render.MouseUtils;
import wtf.demise.utils.render.RoundedUtils;

import java.awt.*;
import java.util.Objects;

@Getter
@Setter
public class ConfigComponent implements IComponent {
    private static final Color CARD_BG = new Color(250, 247, 241, 185);
    private static final Color CARD_BG_HOVER = new Color(241, 235, 223, 215);
    private static final Color CARD_BORDER = new Color(214, 204, 186, 175);
    private static final Color ACTIVE_BORDER = new Color(185, 56, 41, 180);
    private static final Color ACCENT_RED = new Color(185, 56, 41, 255);
    private static final Color TEXT_PRIMARY = new Color(28, 25, 23, 255);
    private static final Color TEXT_MUTED = new Color(120, 113, 108, 255);

    private float x, y;
    private boolean isHovered, loadHovered, saveHovered, deleteHovered;
    private Color interpolatedColor = CARD_BG;
    public boolean visible;
    private float slideProgress = 0f;
    private final String name;
    private final Runnable onListChanged;

    public ConfigComponent(String name, Runnable onListChanged) {
        this.name = name;
        this.onListChanged = onListChanged;
    }

    public void initCategory() {
        slideProgress = 0;
    }

    private float cardWidth() {
        return Math.max(120.0f, PanelGui.width - PanelGui.SIDEBAR_WIDTH - 20.0f);
    }

    private boolean isBuiltIn() {
        return Demise.INSTANCE.getConfigManager().isBuiltInPreset(name);
    }

    private boolean isProtectedFromDelete() {
        return "default".equalsIgnoreCase(name) || isBuiltIn();
    }

    public void render(boolean shader) {
        float width = cardWidth();
        slideProgress = MathUtils.interpolate(slideProgress, visible ? 1.0f : 0.0f, 0.20f);
        float slideOffset = (width / 10.0f) * (1.0f - slideProgress);

        if (!shader) {
            interpolatedColor = ColorUtils.interpolateColorC(interpolatedColor, isHovered ? CARD_BG_HOVER : CARD_BG, 0.2f);
            boolean isCurrent = Objects.equals(Demise.INSTANCE.getConfigManager().getCurrentConfig(), name);

            RoundedUtils.drawRoundOutline(x + slideOffset, y, width, 32.0f, 6.0f, 0.8f,
                    interpolatedColor, isCurrent ? ACTIVE_BORDER : CARD_BORDER);

            if (isCurrent) {
                RoundedUtils.drawRound(x + slideOffset + 4.0f, y + 7.0f, 2.5f, 18.0f, 1.2f, ACCENT_RED);
            }

            float labelX = x + slideOffset + (isCurrent ? 13.0f : 10.0f);
            Fonts.outfitRegular.get(14.5f).drawString(name, labelX, y + 7.5f, TEXT_PRIMARY.getRGB());

            String sub = isBuiltIn()
                    ? (isCurrent ? "Built-in preset (Active)" : "Built-in preset (Read-only)")
                    : (isCurrent ? "Active config" : "Saved config");
            Fonts.outfitThin.get(11.5f).drawString(sub, labelX, y + 19.0f, isCurrent ? ACCENT_RED.getRGB() : TEXT_MUTED.getRGB());

            boolean canSave = !isBuiltIn();
            boolean canDelete = !isProtectedFromDelete();

            float loadW = 40.0f;
            float saveW = canSave ? 40.0f : 0.0f;
            float deleteW = canDelete ? 46.0f : 0.0f;

            float rightEdge = x + width - 8.0f + slideOffset;
            float deleteX = rightEdge - deleteW;
            float saveX = canDelete ? (deleteX - 5.0f - saveW) : (rightEdge - saveW);
            float loadX = canSave ? (saveX - 5.0f - loadW) : (canDelete ? (deleteX - 5.0f - loadW) : (rightEdge - loadW));

            float btnFontH = Fonts.outfitRegular.get(12.5f).getHeight();
            float btnTextY = y + 7.0f + (18.0f - btnFontH) / 2.0f + 0.5f;

            Color loadBg = loadHovered ? ACCENT_RED : new Color(185, 56, 41, 210);
            RoundedUtils.drawRoundOutline(loadX, y + 7.0f, loadW, 18.0f, 4.0f, 0.8f, loadBg, ACCENT_RED);
            Fonts.outfitRegular.get(12.5f).drawCenteredString("Load", loadX + loadW / 2.0f, btnTextY, Color.white.getRGB());

            if (canSave) {
                Color saveBg = saveHovered ? new Color(185, 56, 41, 35) : new Color(237, 230, 216, 180);
                Color saveBorder = saveHovered ? ACTIVE_BORDER : CARD_BORDER;
                RoundedUtils.drawRoundOutline(saveX, y + 7.0f, saveW, 18.0f, 4.0f, 0.8f, saveBg, saveBorder);
                Fonts.outfitRegular.get(12.5f).drawCenteredString("Save", saveX + saveW / 2.0f, btnTextY,
                        saveHovered ? ACCENT_RED.getRGB() : TEXT_PRIMARY.getRGB());
            }

            if (canDelete) {
                Color delBg = deleteHovered ? new Color(185, 56, 41, 220) : new Color(237, 230, 216, 180);
                Color delBorder = deleteHovered ? ACCENT_RED : CARD_BORDER;
                RoundedUtils.drawRoundOutline(deleteX, y + 7.0f, deleteW, 18.0f, 4.0f, 0.8f, delBg, delBorder);
                Fonts.outfitRegular.get(12.5f).drawCenteredString("Delete", deleteX + deleteW / 2.0f, btnTextY,
                        deleteHovered ? Color.white.getRGB() : TEXT_MUTED.getRGB());
            }
        } else {
            RoundedUtils.drawShaderRound(x + slideOffset, y, width, 32.0f, 6.0f, Color.black);
        }
    }

    @Override
    public void drawScreen(int mouseX, int mouseY) {
        float width = cardWidth();
        float slideOffset = (width / 10.0f) * (1.0f - slideProgress);

        boolean canSave = !isBuiltIn();
        boolean canDelete = !isProtectedFromDelete();
        float loadW = 40.0f;
        float saveW = canSave ? 40.0f : 0.0f;
        float deleteW = canDelete ? 46.0f : 0.0f;

        float rightEdge = x + width - 8.0f + slideOffset;
        float deleteX = rightEdge - deleteW;
        float saveX = canDelete ? (deleteX - 5.0f - saveW) : (rightEdge - saveW);
        float loadX = canSave ? (saveX - 5.0f - loadW) : (canDelete ? (deleteX - 5.0f - loadW) : (rightEdge - loadW));

        this.isHovered = MouseUtils.isHovered(x + slideOffset, y, loadX - (x + slideOffset) - 4.0f, 32.0f, mouseX, mouseY);
        this.loadHovered = MouseUtils.isHovered(loadX, y + 7.0f, loadW, 18.0f, mouseX, mouseY);
        this.saveHovered = canSave && MouseUtils.isHovered(saveX, y + 7.0f, saveW, 18.0f, mouseX, mouseY);
        this.deleteHovered = canDelete && MouseUtils.isHovered(deleteX, y + 7.0f, deleteW, 18.0f, mouseX, mouseY);
    }

    @Override
    public void mouseClicked(int mouseX, int mouseY, int mouseButton) {
        if (!visible || mouseButton != 0) {
            return;
        }
        if (loadHovered || isHovered) {
            if (Demise.INSTANCE.getConfigManager().loadConfigByName(name)) {
                ChatUtils.sendMessageClient("Loaded config: " + name);
                if (onListChanged != null) onListChanged.run();
            } else {
                ChatUtils.sendMessageClient("Failed to load config: " + name);
            }
        } else if (saveHovered && !isBuiltIn()) {
            if (Demise.INSTANCE.getConfigManager().saveConfigByName(name)) {
                ChatUtils.sendMessageClient("Saved config: " + name);
                if (onListChanged != null) onListChanged.run();
            } else {
                ChatUtils.sendMessageClient("Failed to save config: " + name);
            }
        } else if (deleteHovered && !isProtectedFromDelete()) {
            if (Demise.INSTANCE.getConfigManager().deleteConfigByName(name)) {
                ChatUtils.sendMessageClient("Deleted config: " + name);
                if (onListChanged != null) onListChanged.run();
            } else {
                ChatUtils.sendMessageClient("Failed to delete config: " + name);
            }
        }
    }
}
