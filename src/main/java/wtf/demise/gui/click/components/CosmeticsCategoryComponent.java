package wtf.demise.gui.click.components;

import lombok.Getter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.inventory.GuiInventory;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.util.MathHelper;
import org.lwjgl.opengl.GL11;
import org.lwjglx.input.Mouse;
import wtf.demise.Demise;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleCategory;
import wtf.demise.gui.click.IComponent;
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

// split-pane cosmetics view with live 3d player preview and spacious module cards
@Getter
public class CosmeticsCategoryComponent implements IComponent {
    private static final Color PREVIEW_BG = new Color(250, 247, 241, 165);
    private static final Color PREVIEW_BORDER = new Color(214, 204, 186, 170);
    private static final Color PILL_BG = new Color(242, 236, 224, 195);
    private static final Color PILL_ACTIVE = new Color(185, 56, 41, 30);
    private static final Color ACCENT = new Color(185, 56, 41, 255);
    private static final Color TEXT_PRIMARY = new Color(28, 25, 23, 255);
    private static final Color TEXT_MUTED = new Color(110, 102, 95, 255);

    private final List<ModuleComponent> moduleComponents = new ArrayList<>();
    private float scrollOffset = 0.0f;
    private float targetScrollOffset = 0.0f;
    private float maxScroll = 0.0f;
    private boolean showBack = false;
    private boolean autoSpin = false;
    private float spinYaw = 0.0f;

    public CosmeticsCategoryComponent() {
        for (Module module : Demise.INSTANCE.getModuleManager().getModulesByCategory(ModuleCategory.Cosmetics)) {
            moduleComponents.add(new ModuleComponent(module, ModuleCategory.Cosmetics));
        }
    }

    public void initCategory() {
        moduleComponents.forEach(ModuleComponent::initCategory);
    }

    private float[] layoutBounds() {
        float startX = PanelGui.posX + PanelGui.SIDEBAR_WIDTH + 10.0f;
        float startY = PanelGui.posY + PanelGui.TOP_BAR_HEIGHT + 10.0f;
        float totalW = Math.max(180.0f, PanelGui.width - PanelGui.SIDEBAR_WIDTH - 20.0f);
        float totalH = Math.max(80.0f, PanelGui.height - PanelGui.TOP_BAR_HEIGHT - 20.0f);
        float previewW = totalW >= 320.0f ? 132.0f : 0.0f;
        return new float[]{startX, startY, totalW, totalH, previewW};
    }

    private float[] backButtonRect(float px, float py, float pw, float ph) {
        return new float[]{px + 8.0f, py + ph - 26.0f, (pw - 22.0f) / 2.0f, 18.0f};
    }

    private float[] spinButtonRect(float px, float py, float pw, float ph) {
        float btnW = (pw - 22.0f) / 2.0f;
        return new float[]{px + 14.0f + btnW, py + ph - 26.0f, btnW, 18.0f};
    }

    @Override
    public void drawScreen(int mouseX, int mouseY) {
        float[] b = layoutBounds();
        float startX = b[0];
        float startY = b[1];
        float totalW = b[2];
        float totalH = b[3];
        float previewW = b[4];

        // left live 3d preview showcase
        if (previewW > 0.0f) {
            RoundedUtils.drawRoundOutline(startX, startY, previewW, totalH, 6.0f, 0.8f, PREVIEW_BG, PREVIEW_BORDER);

            int activeCount = 0;
            for (ModuleComponent mcComp : moduleComponents) {
                if (mcComp.getModule().isEnabled()) activeCount++;
            }

            Fonts.outfitMedium.get(14.5f).drawString("Preview", startX + 10.0f, startY + 9.0f, TEXT_PRIMARY.getRGB());
            String badge = activeCount + " on";
            float badgeW = Fonts.outfitRegular.get(11.5f).getStringWidth(badge) + 10.0f;
            RoundedUtils.drawRound(startX + previewW - badgeW - 8.0f, startY + 8.0f, badgeW, 14.0f, 4.0f, PILL_ACTIVE);
            Fonts.outfitMedium.get(11.5f).drawString(badge, startX + previewW - badgeW - 3.0f, startY + 10.5f, ACCENT.getRGB());

            Minecraft mc = Minecraft.getMinecraft();
            if (mc.thePlayer != null) {
                float entX = startX + previewW / 2.0f;
                float entY = startY + totalH * 0.66f;
                float scale = Math.min(54.0f, totalH * 0.20f);

                float savedYaw = mc.thePlayer.rotationYaw;
                float savedPrevYaw = mc.thePlayer.prevRotationYaw;
                float savedRenderYaw = mc.thePlayer.renderYawOffset;
                float savedHeadYaw = mc.thePlayer.rotationYawHead;

                if (autoSpin) {
                    spinYaw = (spinYaw + 1.4f) % 360.0f;
                }
                float yawOffset = (showBack ? 180.0f : 0.0f) + (autoSpin ? spinYaw : 0.0f);

                GlStateManager.pushMatrix();
                GlStateManager.color(1.0f, 1.0f, 1.0f, 1.0f);
                mc.thePlayer.renderYawOffset = 180.0f + yawOffset;
                mc.thePlayer.rotationYaw = 180.0f + yawOffset;
                mc.thePlayer.prevRotationYaw = 180.0f + yawOffset;
                mc.thePlayer.rotationYawHead = 180.0f + yawOffset;

                float lookX = autoSpin ? 0.0f : (entX - mouseX) * 0.35f;
                float lookY = autoSpin ? 0.0f : (entY - 50.0f - mouseY) * 0.35f;
                GuiInventory.drawEntityOnScreen(entX, entY, scale, lookX, lookY, mc.thePlayer);
                GlStateManager.popMatrix();

                mc.thePlayer.rotationYaw = savedYaw;
                mc.thePlayer.prevRotationYaw = savedPrevYaw;
                mc.thePlayer.renderYawOffset = savedRenderYaw;
                mc.thePlayer.rotationYawHead = savedHeadYaw;
            } else {
                Fonts.outfitRegular.get(12.0f).drawCenteredString("Join a world", startX + previewW / 2.0f, startY + totalH * 0.45f, TEXT_MUTED.getRGB());
                Fonts.outfitRegular.get(12.0f).drawCenteredString("for live preview", startX + previewW / 2.0f, startY + totalH * 0.51f, TEXT_MUTED.getRGB());
            }

            // front/back and spin toggle pills
            drawTogglePill(backButtonRect(startX, startY, previewW, totalH), showBack ? "Back" : "Front", showBack, mouseX, mouseY);
            drawTogglePill(spinButtonRect(startX, startY, previewW, totalH), "Spin", autoSpin, mouseX, mouseY);
        }

        // right scrollable cosmetics card stack
        float listX = previewW > 0.0f ? startX + previewW + 10.0f : startX;
        float listW = previewW > 0.0f ? totalW - previewW - 10.0f : totalW;

        handleScroll(listX, startY, listW, totalH, mouseX, mouseY);

        float contentH = 0.0f;
        float gap = 7.0f;
        for (ModuleComponent comp : moduleComponents) {
            contentH += comp.computeCardHeight() + gap;
        }
        maxScroll = Math.max(0.0f, contentH - totalH);
        targetScrollOffset = MathHelper.clamp_float(targetScrollOffset, 0.0f, maxScroll);
        scrollOffset = MathUtils.interpolate(scrollOffset, targetScrollOffset, 0.25f);

        RenderUtils.scissor(listX - 2.0f, startY, listW + 4.0f, totalH, PanelGui.interpolatedScale);
        GL11.glEnable(GL11.GL_SCISSOR_TEST);

        float curY = startY - scrollOffset;
        for (ModuleComponent comp : moduleComponents) {
            float cardH = comp.computeCardHeight();
            comp.setX(listX);
            comp.setY(curY);
            comp.setWidth(listW);
            comp.setHeight(cardH);
            if (curY + cardH >= startY - 4.0f && curY <= startY + totalH + 4.0f) {
                comp.drawCard(mouseX, mouseY, false);
            }
            curY += cardH + gap;
        }

        GL11.glDisable(GL11.GL_SCISSOR_TEST);
    }

    private void drawTogglePill(float[] r, String label, boolean active, int mouseX, int mouseY) {
        boolean hovered = MouseUtils.isHovered(r[0], r[1], r[2], r[3], mouseX, mouseY);
        Color bg = active ? PILL_ACTIVE : PILL_BG;
        Color border = (active || hovered) ? ACCENT : PREVIEW_BORDER;
        RoundedUtils.drawRoundOutline(r[0], r[1], r[2], r[3], 4.0f, 0.7f, bg, border);
        Fonts.outfitMedium.get(12.0f).drawCenteredString(label, r[0] + r[2] / 2.0f, r[1] + (r[3] - Fonts.outfitMedium.get(12.0f).getHeight()) / 2.0f + 0.5f, active ? ACCENT.getRGB() : TEXT_PRIMARY.getRGB());
    }

    private void handleScroll(float x, float y, float w, float h, int mouseX, int mouseY) {
        if (!MouseUtils.isHovered(x, y, w, h, mouseX, mouseY)) return;
        int wheel = Mouse.getDWheel();
        if (wheel != 0) {
            targetScrollOffset -= (wheel > 0 ? 22.0f : -22.0f);
            targetScrollOffset = MathHelper.clamp_float(targetScrollOffset, 0.0f, maxScroll);
        }
    }

    @Override
    public void mouseClicked(int mouseX, int mouseY, int mouseButton) {
        float[] b = layoutBounds();
        float startX = b[0];
        float startY = b[1];
        float totalW = b[2];
        float totalH = b[3];
        float previewW = b[4];

        if (previewW > 0.0f && mouseButton == 0) {
            float[] backR = backButtonRect(startX, startY, previewW, totalH);
            if (MouseUtils.isHovered(backR[0], backR[1], backR[2], backR[3], mouseX, mouseY)) {
                showBack = !showBack;
                SoundUtil.playSound("demise.tick");
                return;
            }
            float[] spinR = spinButtonRect(startX, startY, previewW, totalH);
            if (MouseUtils.isHovered(spinR[0], spinR[1], spinR[2], spinR[3], mouseX, mouseY)) {
                autoSpin = !autoSpin;
                SoundUtil.playSound("demise.tick");
                return;
            }
        }

        float listX = previewW > 0.0f ? startX + previewW + 10.0f : startX;
        float listW = previewW > 0.0f ? totalW - previewW - 10.0f : totalW;
        if (!MouseUtils.isHovered(listX, startY, listW, totalH, mouseX, mouseY)) return;

        for (ModuleComponent comp : moduleComponents) {
            if (MouseUtils.isHovered(comp.getX(), comp.getY(), comp.getWidth(), comp.getHeight(), mouseX, mouseY)) {
                comp.mouseClicked(mouseX, mouseY, mouseButton);
                return;
            }
        }
    }

    @Override
    public void mouseReleased(int mouseX, int mouseY, int state) {
        for (ModuleComponent comp : moduleComponents) {
            comp.mouseReleased(mouseX, mouseY, state);
        }
    }

    @Override
    public void keyTyped(char typedChar, int keyCode) {
        for (ModuleComponent comp : moduleComponents) {
            comp.keyTyped(typedChar, keyCode);
        }
    }
}
