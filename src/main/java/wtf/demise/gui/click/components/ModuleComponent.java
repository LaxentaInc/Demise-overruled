package wtf.demise.gui.click.components;

import lombok.Getter;
import lombok.Setter;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleCategory;
import wtf.demise.features.modules.impl.visual.Freelook;
import wtf.demise.features.values.Value;
import wtf.demise.features.values.impl.*;
import wtf.demise.gui.click.CategoryIcons;
import wtf.demise.gui.click.Component;
import wtf.demise.gui.click.IComponent;
import wtf.demise.gui.click.ModuleIcons;
import wtf.demise.gui.click.PanelGui;
import wtf.demise.gui.click.components.impl.*;
import wtf.demise.gui.font.Fonts;
import wtf.demise.utils.animations.Direction;
import wtf.demise.utils.animations.impl.SmoothStepAnimation;
import wtf.demise.utils.misc.SoundUtil;
import wtf.demise.utils.render.ColorUtils;
import wtf.demise.utils.render.MouseUtils;
import wtf.demise.utils.render.RenderUtils;
import wtf.demise.utils.render.RoundedUtils;

import java.awt.*;
import java.util.concurrent.CopyOnWriteArrayList;

@Getter
@Setter
public class ModuleComponent implements IComponent {
    private Module module;
    private ModuleCategory category;
    private float x, y, width = 180.0f, height = 34.0f;
    private boolean isHovered;
    public boolean visible = true;
    private boolean expanded = false;
    private final CopyOnWriteArrayList<Component> settings = new CopyOnWriteArrayList<>();

    // smooth animation for the master toggle switch
    private final SmoothStepAnimation toggleAnimation = new SmoothStepAnimation(180, 1);

    // translucent warm editorial vellum card palette matching PanelGui paper theme
    private static final Color COLOR_CARD_BG = new Color(250, 247, 241, 170);
    private static final Color COLOR_CARD_HEADER = new Color(242, 236, 224, 185);
    private static final Color COLOR_CARD_BORDER = new Color(214, 204, 186, 165);
    private static final Color COLOR_CARD_BORDER_HOVER = new Color(185, 56, 41, 190);
    private static final Color COLOR_TRACK_OFF = new Color(200, 190, 174, 180);
    private static final Color COLOR_TRACK_ON = new Color(185, 56, 41, 240);
    private static final Color COLOR_KNOB = new Color(252, 250, 246, 245);
    private static final Color COLOR_TITLE = new Color(28, 25, 23, 255);
    private static final Color COLOR_DESC = new Color(96, 89, 82, 225);
    private static final Color COLOR_ICON_MUTED = new Color(120, 113, 108, 220);
    private static final float HEADER_HEIGHT = 34.0f;

    public ModuleComponent(Module module, ModuleCategory category) {
        this.category = category;
        this.module = module;
        this.toggleAnimation.setDirection(module.isEnabled() ? Direction.FORWARDS : Direction.BACKWARDS);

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

        // append interactive keybind component to module card settings
        settings.add(new KeybindComponent(module));
    }

    public ModuleComponent(Module module) {
        this(module, ModuleCategory.Misc);
    }

    public void initCategory() {
    }

    // calculates total card height from header strip plus settings if expanded
    public float computeCardHeight() {
        if (!expanded || settings.isEmpty()) {
            return HEADER_HEIGHT;
        }

        float h = HEADER_HEIGHT;
        for (Component setting : settings) {
            if (setting.isVisible()) {
                h += setting.getHeight();
            }
        }
        return h + 4.0f;
    }

    public void render(boolean shader) {
        drawCard(0, 0, shader);
    }

    public void drawCard(int mouseX, int mouseY, boolean shader) {
        if (!visible) return;

        this.height = computeCardHeight();
        this.isHovered = MouseUtils.isHovered(x, y, width, height, mouseX, mouseY);
        this.toggleAnimation.setDirection(module.isEnabled() ? Direction.FORWARDS : Direction.BACKWARDS);

        // draw translucent card body container with crisp visible border
        RoundedUtils.drawRoundOutline(x, y, width, height, 5.0f, 0.8f, COLOR_CARD_BG, isHovered ? COLOR_CARD_BORDER_HOVER : COLOR_CARD_BORDER);

        // draw header bar
        RoundedUtils.drawRound(x + 1.0f, y + 1.0f, width - 2.0f, HEADER_HEIGHT - 2.0f, 4.0f, COLOR_CARD_HEADER);
        if (expanded && !settings.isEmpty()) {
            RenderUtils.drawRect(x + 1.0f, y + HEADER_HEIGHT - 1.0f, width - 2.0f, 1.0f, COLOR_CARD_BORDER.getRGB());
        }

        // module vector icon on left
        float modIconSize = 14.0f;
        float modIconX = x + 8.0f;
        float modIconY = y + (HEADER_HEIGHT - modIconSize) / 2.0f;
        int modIconColor = module.isEnabled() ? COLOR_TRACK_ON.getRGB() : COLOR_ICON_MUTED.getRGB();
        RenderUtils.drawImage(ModuleIcons.get(module, category), modIconX, modIconY, (int) modIconSize, (int) modIconSize, modIconColor);

        // module title + compact description stacked cleanly
        float textX = modIconX + modIconSize + 7.0f;
        var titleFont = Fonts.outfitMedium.get(15.5f);
        float titleY = y + 5.5f;
        titleFont.drawString(module.getName(), textX, titleY, COLOR_TITLE.getRGB());

        // downward vector chevron next to title for configurable modules
        if (!settings.isEmpty()) {
            float iconSize = 8.5f;
            float chevronX = textX + titleFont.getStringWidth(module.getName()) + 4.5f;
            float chevronY = titleY + (titleFont.getHeight() - iconSize) / 2.0f;
            int chevronColor = new Color(185, 56, 41, expanded ? 255 : 210).getRGB();
            RenderUtils.drawImage(CategoryIcons.get(expanded ? "chevron_up" : "chevron_down"), chevronX, chevronY, (int) iconSize, (int) iconSize, chevronColor);
        }

        // module description subtitle trimmed to fit before the toggle switch
        var descFont = Fonts.outfitRegular.get(11.5f);
        String desc = module.getDescription();
        if (desc == null || desc.trim().isEmpty()) {
            desc = "No description.";
        }
        float maxDescW = Math.max(40.0f, width - (textX - x) - 34.0f);
        desc = trimToWidth(desc, descFont, maxDescW);
        descFont.drawString(desc, textX, y + 19.0f, COLOR_DESC.getRGB());

        // master toggle switch on right of the card header (omitted for freelook)
        if (!(module instanceof Freelook)) {
            float switchW = 20.0f;
            float switchH = 11.0f;
            float switchX = x + width - switchW - 8.0f;
            float switchY = y + (HEADER_HEIGHT - switchH) / 2.0f;

            float anim = (float) toggleAnimation.getOutput();
            Color trackBg = ColorUtils.interpolateColorC(COLOR_TRACK_OFF, COLOR_TRACK_ON, anim);

            // draw switch track
            RoundedUtils.drawRound(switchX, switchY, switchW, switchH, 5.5f, trackBg);

            // draw switch knob
            float knobDiameter = 8.0f;
            float knobX = switchX + 1.5f + (switchW - knobDiameter - 3.0f) * anim;
            float knobY = switchY + (switchH - knobDiameter) / 2.0f;
            RoundedUtils.drawRound(knobX, knobY, knobDiameter, knobDiameter, knobDiameter / 2.0f, COLOR_KNOB);
        }

        // only draw settings if card is expanded
        if (expanded && !settings.isEmpty()) {
            float settingY = y + HEADER_HEIGHT + 2.0f;
            for (Component setting : settings) {
                if (setting.isVisible()) {
                    setting.setX(x + 4.0f);
                    setting.setY(settingY);
                    setting.setWidth(width - 8.0f);
                    setting.drawScreen(mouseX, mouseY);
                    settingY += setting.getHeight();
                }
            }
        }
    }

    private String trimToWidth(String text, wtf.demise.gui.font.FontRenderer font, float maxWidth) {
        if (font.getStringWidth(text) <= maxWidth) {
            return text;
        }
        String suffix = "...";
        int end = text.length();
        while (end > 0 && font.getStringWidth(text.substring(0, end) + suffix) > maxWidth) {
            end--;
        }
        return text.substring(0, end).trim() + suffix;
    }

    @Override
    public void drawScreen(int mouseX, int mouseY) {
        this.isHovered = MouseUtils.isHovered(x, y, width, height, mouseX, mouseY);
    }

    @Override
    public void mouseClicked(int mouseX, int mouseY, int mouseButton) {
        if (!visible) return;

        // master switch zone
        float switchW = 22.0f;
        float switchH = 14.0f;
        float switchX = x + width - switchW - 5.0f;
        float switchY = y + (HEADER_HEIGHT - switchH) / 2.0f;
        boolean switchClicked = MouseUtils.isHovered(switchX, switchY, switchW, switchH, mouseX, mouseY);

        // header click zone
        boolean headerClicked = MouseUtils.isHovered(x, y, width, HEADER_HEIGHT, mouseX, mouseY);

        if (module instanceof Freelook) {
            // freelook is always active; clicking header folds or unfolds settings
            if (headerClicked) {
                expanded = !expanded;
                SoundUtil.playSound("demise.tick");
                return;
            }
        } else {
            if (switchClicked && mouseButton == 0) {
                // click on switch toggles module state
                module.toggle();
                SoundUtil.playSound("demise.tick");
                return;
            }

            if (headerClicked) {
                if (mouseButton == 1 || (mouseButton == 0 && !switchClicked && !settings.isEmpty())) {
                    // right-click anywhere on header or click on title folds/unfolds settings
                    expanded = !expanded;
                    SoundUtil.playSound("demise.tick");
                    return;
                } else if (mouseButton == 0 && settings.isEmpty()) {
                    module.toggle();
                    SoundUtil.playSound("demise.tick");
                    return;
                }
            }
        }

        // forward clicks to child settings only when expanded
        if (expanded) {
            for (Component setting : settings) {
                if (setting.isVisible() && MouseUtils.isHovered(setting.getX(), setting.getY(), setting.getWidth(), setting.getHeight(), mouseX, mouseY)) {
                    setting.mouseClicked(mouseX, mouseY, mouseButton);
                    return;
                }
            }
        }
    }

    @Override
    public void mouseReleased(int mouseX, int mouseY, int state) {
        if (expanded) {
            for (Component setting : settings) {
                if (setting.isVisible()) {
                    setting.mouseReleased(mouseX, mouseY, state);
                }
            }
        }
    }

    @Override
    public void keyTyped(char typedChar, int keyCode) {
        if (expanded) {
            for (Component setting : settings) {
                if (setting.isVisible()) {
                    setting.keyTyped(typedChar, keyCode);
                }
            }
        }
    }
}
