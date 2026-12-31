package wtf.demise.gui.click.components.config;

import lombok.Getter;
import lombok.Setter;
import net.minecraft.util.ChatAllowedCharacters;
import net.minecraft.util.MathHelper;
import org.lwjgl.opengl.GL11;
import org.lwjglx.input.Keyboard;
import org.lwjglx.input.Mouse;
import wtf.demise.Demise;
import wtf.demise.gui.click.IComponent;
import wtf.demise.gui.click.PanelGui;
import wtf.demise.gui.font.Fonts;
import wtf.demise.utils.math.MathUtils;
import wtf.demise.utils.misc.ChatUtils;
import wtf.demise.utils.render.MouseUtils;
import wtf.demise.utils.render.RenderUtils;
import wtf.demise.utils.render.RoundedUtils;

import java.awt.*;
import java.util.ArrayList;
import java.util.List;

@Getter
@Setter
public class ConfigCategoryComponent implements IComponent {
    private static final Color INPUT_BG = new Color(250, 247, 241, 200);
    private static final Color INPUT_BORDER = new Color(214, 204, 186, 175);
    private static final Color ACTIVE_BORDER = new Color(185, 56, 41, 185);
    private static final Color ACCENT_RED = new Color(185, 56, 41, 255);
    private static final Color TEXT_PRIMARY = new Color(28, 25, 23, 255);
    private static final Color TEXT_MUTED = new Color(120, 113, 108, 255);

    private float x, y;
    private boolean isHovered, isSelected;
    private float interpolatedX;
    private float interpolatedLineWidth;
    private float scrollOffset = 0;
    private float targetScrollOffset = 0;
    private float maxScroll = 0;
    private String name = "Configs";
    private final List<ConfigComponent> configs = new ArrayList<>();

    private String newConfigName = "";
    private boolean inputFocused = false;
    private boolean createHovered = false;
    private boolean inputHovered = false;

    public ConfigCategoryComponent(float x, float y) {
        this.x = x;
        this.y = y;
        this.isSelected = false;
        this.isHovered = false;
        this.interpolatedX = x;
        initGui();
    }

    public void initCategory() {
        initGui();
        configs.forEach(ConfigComponent::initCategory);
    }

    public void initGui() {
        configs.clear();
        for (String config : Demise.INSTANCE.getConfigManager().getConfigList()) {
            configs.add(new ConfigComponent(config, this::initGui));
        }
    }

    public void render(boolean shader) {
        drawScreen(0, 0);
    }

    private float[] inputBoxRect(float startX, float topY, float contentWidth) {
        float createW = 58.0f;
        float inputW = Math.max(80.0f, contentWidth - createW - 6.0f);
        return new float[]{startX, topY, inputW, 24.0f};
    }

    private float[] createBtnRect(float startX, float topY, float contentWidth) {
        float createW = 58.0f;
        return new float[]{startX + contentWidth - createW, topY, createW, 24.0f};
    }

    @Override
    public void drawScreen(int mouseX, int mouseY) {
        handleScroll();

        float startX = PanelGui.posX + PanelGui.SIDEBAR_WIDTH + 10.0f;
        float topPadding = 10.0f;
        float topBarY = PanelGui.posY + PanelGui.TOP_BAR_HEIGHT + topPadding;
        float contentWidth = Math.max(120.0f, PanelGui.width - PanelGui.SIDEBAR_WIDTH - 20.0f);

        // create new config bar at top of configs tab
        float[] box = inputBoxRect(startX, topBarY, contentWidth);
        float[] btn = createBtnRect(startX, topBarY, contentWidth);
        inputHovered = MouseUtils.isHovered(box[0], box[1], box[2], box[3], mouseX, mouseY);
        createHovered = MouseUtils.isHovered(btn[0], btn[1], btn[2], btn[3], mouseX, mouseY);

        RoundedUtils.drawRoundOutline(box[0], box[1], box[2], box[3], 5.0f, 0.8f,
                INPUT_BG, inputFocused ? ACTIVE_BORDER : INPUT_BORDER);

        float barTextY = box[1] + (box[3] - Fonts.outfitRegular.get(13.0f).getHeight()) / 2.0f + 0.5f;
        String display = newConfigName.isEmpty()
                ? (inputFocused ? "|" : "New config name...")
                : (newConfigName + (inputFocused && (System.currentTimeMillis() / 500L) % 2 == 0 ? "|" : ""));
        Fonts.outfitRegular.get(13.0f).drawString(display, box[0] + 8.0f, barTextY,
                newConfigName.isEmpty() ? TEXT_MUTED.getRGB() : TEXT_PRIMARY.getRGB());

        Color btnBg = createHovered ? ACCENT_RED : new Color(185, 56, 41, 220);
        RoundedUtils.drawRoundOutline(btn[0], btn[1], btn[2], btn[3], 5.0f, 0.8f, btnBg, ACCENT_RED);
        Fonts.outfitRegular.get(13.0f).drawCenteredString("Create", btn[0] + btn[2] / 2.0f, barTextY, Color.white.getRGB());

        float listStartY = topBarY + 30.0f;
        float viewHeight = Math.max(50.0f, PanelGui.height - PanelGui.TOP_BAR_HEIGHT - topPadding - 40.0f);

        float totalHeight = configs.size() * 36.0f;
        maxScroll = Math.max(0, totalHeight - viewHeight);
        scrollOffset = MathUtils.interpolate(scrollOffset, targetScrollOffset, 0.25f);

        RenderUtils.scissor(startX - 2.0f, listStartY, contentWidth + 4.0f, viewHeight, PanelGui.interpolatedScale);
        GL11.glEnable(GL11.GL_SCISSOR_TEST);

        float componentOffsetY = listStartY + 2.0f;
        for (ConfigComponent config : new ArrayList<>(configs)) {
            float moduleY = componentOffsetY - scrollOffset;
            config.setX(startX);
            config.setY(moduleY);
            config.setVisible(moduleY + 32.0f >= listStartY && moduleY <= listStartY + viewHeight);

            if (config.isVisible()) {
                config.render(false);
                config.drawScreen(mouseX, mouseY);
            }

            componentOffsetY += 36.0f;
        }

        GL11.glDisable(GL11.GL_SCISSOR_TEST);
    }

    private void createCurrentConfig() {
        String cleaned = Demise.INSTANCE.getConfigManager().sanitizeConfigName(newConfigName);
        if (cleaned.isEmpty()) {
            ChatUtils.sendMessageClient("Enter a valid config name first.");
            return;
        }
        if (Demise.INSTANCE.getConfigManager().saveConfigByName(cleaned)) {
            ChatUtils.sendMessageClient("Created & saved config: " + cleaned);
            newConfigName = "";
            inputFocused = false;
            initGui();
        } else {
            ChatUtils.sendMessageClient("Failed to create config: " + cleaned);
        }
    }

    @Override
    public void mouseClicked(int mouseX, int mouseY, int mouseButton) {
        if (mouseButton == 0) {
            if (inputHovered) {
                inputFocused = true;
                return;
            }
            inputFocused = false;
            if (createHovered) {
                createCurrentConfig();
                return;
            }
        }
        // iterate over a snapshot so loading/deleting inside mouseClicked never throws ConcurrentModificationException
        for (ConfigComponent config : new ArrayList<>(configs)) {
            config.mouseClicked(mouseX, mouseY, mouseButton);
        }
    }

    @Override
    public void keyTyped(char typedChar, int keyCode) {
        if (inputFocused) {
            if (keyCode == Keyboard.KEY_RETURN) {
                createCurrentConfig();
            } else if (keyCode == Keyboard.KEY_BACK) {
                if (!newConfigName.isEmpty()) {
                    newConfigName = newConfigName.substring(0, newConfigName.length() - 1);
                }
            } else if (keyCode == Keyboard.KEY_ESCAPE) {
                inputFocused = false;
            } else if (ChatAllowedCharacters.isAllowedCharacter(typedChar) && newConfigName.length() < 24) {
                newConfigName += typedChar;
            }
            return;
        }
        for (ConfigComponent config : new ArrayList<>(configs)) {
            config.keyTyped(typedChar, keyCode);
        }
    }

    @Override
    public void mouseReleased(int mouseX, int mouseY, int state) {
        for (ConfigComponent config : new ArrayList<>(configs)) {
            config.mouseReleased(mouseX, mouseY, state);
        }
    }

    public void handleScroll() {
        int wheel = Mouse.getDWheel();
        if (wheel != 0) {
            float scrollAmount = wheel > 0 ? -25 : 25;
            targetScrollOffset = MathHelper.clamp_float(targetScrollOffset + scrollAmount, 0, maxScroll);
        }
    }
}
