package wtf.demise.gui.click.components;

import lombok.Getter;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.RenderHelper;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.MathHelper;
import org.lwjgl.opengl.GL11;
import org.lwjglx.input.Keyboard;
import org.lwjglx.input.Mouse;
import wtf.demise.Demise;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleCategory;
import wtf.demise.features.modules.impl.visual.Cape;
import wtf.demise.features.modules.impl.visual.Cosmetics3D;
import wtf.demise.gui.click.IComponent;
import wtf.demise.gui.click.ModuleIcons;
import wtf.demise.gui.click.PanelGui;
import wtf.demise.gui.click.components.cosmetics.CapeGalleryPage;
import wtf.demise.gui.click.components.cosmetics.CosmeticPage;
import wtf.demise.gui.click.components.cosmetics.Cosmetics3DGalleryPage;
import wtf.demise.gui.click.components.cosmetics.GenericCosmeticPage;
import wtf.demise.gui.font.Fonts;
import wtf.demise.utils.math.MathUtils;
import wtf.demise.utils.misc.SoundUtil;
import wtf.demise.utils.render.MouseUtils;
import wtf.demise.utils.render.RenderUtils;
import wtf.demise.utils.render.RoundedUtils;

import java.awt.*;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

// split-pane cosmetics view: live 3d preview on left, page-based browser on right
@Getter
public class CosmeticsCategoryComponent implements IComponent {
    private static final Color PREVIEW_BG = new Color(250, 247, 241, 165);
    private static final Color CARD_BG = new Color(250, 247, 241, 175);
    private static final Color PREVIEW_BORDER = new Color(214, 204, 186, 170);
    private static final Color BORDER_HOVER = new Color(185, 56, 41, 190);
    private static final Color PILL_BG = new Color(242, 236, 224, 195);
    private static final Color PILL_ACTIVE = new Color(185, 56, 41, 30);
    private static final Color ACCENT = new Color(185, 56, 41, 255);
    private static final Color TEXT_PRIMARY = new Color(28, 25, 23, 255);
    private static final Color TEXT_MUTED = new Color(110, 102, 95, 255);
    private static final Color TRACK_OFF = new Color(200, 190, 174, 185);
    private static final Color KNOB = new Color(252, 250, 246, 245);

    private static final float CARD_H = 38.0f;
    private static final float CARD_GAP = 7.0f;

    private final List<Module> cosmeticModules = new ArrayList<>();
    private final Map<Module, CosmeticPage> pageCache = new HashMap<>();
    private CosmeticPage activePage = null;

    private float scrollOffset = 0.0f;
    private float targetScrollOffset = 0.0f;
    private float maxScroll = 0.0f;
    private boolean showBack = false;
    private boolean autoSpin = false;
    private float spinYaw = 0.0f;
    private float dragYaw = 0.0f;
    private boolean draggingPreview = false;
    private int lastDragX = 0;

    public CosmeticsCategoryComponent() {
        cosmeticModules.addAll(Demise.INSTANCE.getModuleManager().getModulesByCategory(ModuleCategory.Cosmetics));
    }

    public void initCategory() {
        activePage = null;
    }

    private CosmeticPage getOrCreatePage(Module module) {
        return pageCache.computeIfAbsent(module, m -> {
            if (m instanceof Cape cape) {
                return new CapeGalleryPage(cape);
            }
            if (m instanceof Cosmetics3D c3d) {
                return new Cosmetics3DGalleryPage(c3d);
            }
            return new GenericCosmeticPage(m);
        });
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

        if (previewW > 0.0f) {
            drawPreviewPane(startX, startY, previewW, totalH, mouseX, mouseY);
        }

        float listX = previewW > 0.0f ? startX + previewW + 10.0f : startX;
        float listW = previewW > 0.0f ? totalW - previewW - 10.0f : totalW;

        if (activePage != null) {
            activePage.drawPage(listX, startY, listW, totalH, mouseX, mouseY);
            return;
        }

        // overview list of cosmetic items that open dedicated pages on click
        float contentH = cosmeticModules.size() * (CARD_H + CARD_GAP);
        maxScroll = Math.max(0.0f, contentH - totalH);

        if (MouseUtils.isHovered(listX, startY, listW, totalH, mouseX, mouseY)) {
            int wheel = Mouse.getDWheel();
            if (wheel != 0) {
                targetScrollOffset -= (wheel > 0 ? 22.0f : -22.0f);
                targetScrollOffset = MathHelper.clamp_float(targetScrollOffset, 0.0f, maxScroll);
            }
        }
        targetScrollOffset = MathHelper.clamp_float(targetScrollOffset, 0.0f, maxScroll);
        scrollOffset = MathUtils.interpolate(scrollOffset, targetScrollOffset, 0.25f);

        RenderUtils.scissor(listX - 2.0f, startY, listW + 4.0f, totalH, PanelGui.interpolatedScale);
        GL11.glEnable(GL11.GL_SCISSOR_TEST);

        float curY = startY - scrollOffset;
        for (Module mod : cosmeticModules) {
            if (curY + CARD_H >= startY - 4.0f && curY <= startY + totalH + 4.0f) {
                drawOverviewCard(mod, listX, curY, listW, mouseX, mouseY);
            }
            curY += CARD_H + CARD_GAP;
        }

        GL11.glDisable(GL11.GL_SCISSOR_TEST);
    }

    private void drawOverviewCard(Module mod, float x, float y, float w, int mouseX, int mouseY) {
        boolean hovered = MouseUtils.isHovered(x, y, w, CARD_H, mouseX, mouseY);
        RoundedUtils.drawRoundOutline(x, y, w, CARD_H, 5.0f, 0.8f, CARD_BG, hovered ? BORDER_HOVER : PREVIEW_BORDER);

        RenderUtils.drawImage(ModuleIcons.get(mod, ModuleCategory.Cosmetics), x + 9.0f, y + (CARD_H - 15.0f) / 2.0f,
                15, 15, mod.isEnabled() ? ACCENT.getRGB() : TEXT_MUTED.getRGB());

        float textX = x + 31.0f;
        Fonts.outfitMedium.get(15.5f).drawString(mod.getName(), textX, y + 6.5f, TEXT_PRIMARY.getRGB());
        String sub = mod instanceof Cape c ? "Active: " + c.capeMode.get() + (c.capeMode.is("Minecraft") ? " / " + c.mcMode.get() : "") : mod.getDescription();
        Fonts.outfitRegular.get(11.5f).drawString(sub, textX, y + 21.0f, TEXT_MUTED.getRGB());

        // open page hint + master toggle switch
        var arrowFont = Fonts.outfitRegular.get(12.5f);
        arrowFont.drawString(">", x + w - 42.0f, y + (CARD_H - arrowFont.getHeight()) / 2.0f + 0.5f, ACCENT.getRGB());

        float switchX = x + w - 28.0f;
        float switchY = y + (CARD_H - 11.0f) / 2.0f;
        RoundedUtils.drawRound(switchX, switchY, 20.0f, 11.0f, 5.5f, mod.isEnabled() ? ACCENT : TRACK_OFF);
        float knobX = mod.isEnabled() ? switchX + 10.5f : switchX + 1.5f;
        RoundedUtils.drawRound(knobX, switchY + 1.5f, 8.0f, 8.0f, 4.0f, KNOB);
    }

    private void drawPreviewPane(float startX, float startY, float previewW, float totalH, int mouseX, int mouseY) {
        RoundedUtils.drawRoundOutline(startX, startY, previewW, totalH, 6.0f, 0.8f, PREVIEW_BG, PREVIEW_BORDER);

        int activeCount = 0;
        for (Module mod : cosmeticModules) {
            if (mod.isEnabled()) activeCount++;
        }

        Fonts.outfitMedium.get(14.5f).drawString("Preview", startX + 10.0f, startY + 9.0f, TEXT_PRIMARY.getRGB());
        var badgeFont = Fonts.outfitMedium.get(11.5f);
        String badge = activeCount + " on";
        float badgeW = badgeFont.getStringWidth(badge) + 12.0f;
        float badgeH = 14.0f;
        float badgeX = startX + previewW - badgeW - 8.0f;
        float badgeY = startY + 8.0f;
        RoundedUtils.drawRound(badgeX, badgeY, badgeW, badgeH, 4.0f, PILL_ACTIVE);
        badgeFont.drawCenteredString(badge, badgeX + badgeW / 2.0f, badgeY + (badgeH - badgeFont.getHeight()) / 2.0f + 0.5f, ACCENT.getRGB());

        Minecraft mc = Minecraft.getMinecraft();
        if (mc.thePlayer != null) {
            float entX = startX + previewW / 2.0f;
            float entY = startY + totalH * 0.68f;
            float scale = Math.min(54.0f, totalH * 0.20f);

            if (draggingPreview) {
                dragYaw += (mouseX - lastDragX) * 1.6f;
                lastDragX = mouseX;
            } else if (autoSpin) {
                spinYaw = (spinYaw + 1.4f) % 360.0f;
            }
            float totalYaw = (showBack ? 180.0f : 0.0f) + dragYaw + (autoSpin ? spinYaw : 0.0f);
            float lookPitch = MathHelper.clamp_float((entY - 50.0f - mouseY) * 0.15f, -20.0f, 20.0f);
            drawPreviewPlayer(entX, entY, scale, totalYaw, lookPitch, mc.thePlayer);
        } else {
            Fonts.outfitRegular.get(12.0f).drawCenteredString("Join a world", startX + previewW / 2.0f, startY + totalH * 0.45f, TEXT_MUTED.getRGB());
            Fonts.outfitRegular.get(12.0f).drawCenteredString("for live preview", startX + previewW / 2.0f, startY + totalH * 0.51f, TEXT_MUTED.getRGB());
        }

        drawTogglePill(backButtonRect(startX, startY, previewW, totalH), showBack ? "Back" : "Front", showBack, mouseX, mouseY);
        drawTogglePill(spinButtonRect(startX, startY, previewW, totalH), "Spin", autoSpin, mouseX, mouseY);
    }

    private void drawPreviewPlayer(float posX, float posY, float scale, float yawDeg, float pitchDeg, EntityLivingBase ent) {
        GlStateManager.enableColorMaterial();
        GlStateManager.pushMatrix();
        GlStateManager.translate(posX, posY, 50.0F);
        GlStateManager.scale(-scale, scale, scale);
        GlStateManager.rotate(180.0F, 0.0F, 0.0F, 1.0F);

        float savedRenderYaw = ent.renderYawOffset;
        float savedYaw = ent.rotationYaw;
        float savedPitch = ent.rotationPitch;
        float savedPrevHead = ent.prevRotationYawHead;
        float savedHead = ent.rotationYawHead;

        GlStateManager.rotate(135.0F, 0.0F, 1.0F, 0.0F);
        RenderHelper.enableStandardItemLighting();
        GlStateManager.rotate(-135.0F, 0.0F, 1.0F, 0.0F);
        GlStateManager.rotate(yawDeg, 0.0F, 1.0F, 0.0F);
        GlStateManager.rotate(-pitchDeg * 0.4F, 1.0F, 0.0F, 0.0F);

        ent.renderYawOffset = 0.0F;
        ent.rotationYaw = 0.0F;
        ent.rotationPitch = -pitchDeg;
        ent.rotationYawHead = 0.0F;
        ent.prevRotationYawHead = 0.0F;

        GlStateManager.translate(0.0F, 0.0F, 0.0F);
        RenderManager rm = Minecraft.getMinecraft().getRenderManager();
        rm.setPlayerViewY(180.0F);
        rm.setRenderShadow(false);
        rm.renderEntityWithPosYaw(ent, 0.0D, 0.0D, 0.0D, 0.0F, 1.0F);
        rm.setRenderShadow(true);

        ent.renderYawOffset = savedRenderYaw;
        ent.rotationYaw = savedYaw;
        ent.rotationPitch = savedPitch;
        ent.prevRotationYawHead = savedPrevHead;
        ent.rotationYawHead = savedHead;

        GlStateManager.popMatrix();
        RenderHelper.disableStandardItemLighting();
        GlStateManager.disableRescaleNormal();
        GlStateManager.setActiveTexture(OpenGlHelper.lightmapTexUnit);
        GlStateManager.disableTexture2D();
        GlStateManager.setActiveTexture(OpenGlHelper.defaultTexUnit);
    }

    private void drawTogglePill(float[] r, String label, boolean active, int mouseX, int mouseY) {
        boolean hovered = MouseUtils.isHovered(r[0], r[1], r[2], r[3], mouseX, mouseY);
        Color bg = active ? PILL_ACTIVE : PILL_BG;
        Color border = (active || hovered) ? ACCENT : PREVIEW_BORDER;
        RoundedUtils.drawRoundOutline(r[0], r[1], r[2], r[3], 4.0f, 0.7f, bg, border);
        Fonts.outfitMedium.get(12.0f).drawCenteredString(label, r[0] + r[2] / 2.0f, r[1] + (r[3] - Fonts.outfitMedium.get(12.0f).getHeight()) / 2.0f + 0.5f, active ? ACCENT.getRGB() : TEXT_PRIMARY.getRGB());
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
            if (MouseUtils.isHovered(startX, startY, previewW, totalH, mouseX, mouseY)) {
                draggingPreview = true;
                lastDragX = mouseX;
                return;
            }
        }

        float listX = previewW > 0.0f ? startX + previewW + 10.0f : startX;
        float listW = previewW > 0.0f ? totalW - previewW - 10.0f : totalW;
        if (!MouseUtils.isHovered(listX, startY, listW, totalH, mouseX, mouseY)) return;

        if (activePage != null) {
            if (activePage.mouseClicked(listX, startY, listW, totalH, mouseX, mouseY, mouseButton)) {
                activePage = null;
            }
            return;
        }

        float curY = startY - scrollOffset;
        for (Module mod : cosmeticModules) {
            if (MouseUtils.isHovered(listX, curY, listW, CARD_H, mouseX, mouseY)) {
                float switchX = listX + listW - 30.0f;
                if (mouseButton == 0 && mouseX >= switchX) {
                    mod.toggle();
                    SoundUtil.playSound("demise.tick");
                } else {
                    activePage = getOrCreatePage(mod);
                    SoundUtil.playSound("demise.tick");
                }
                return;
            }
            curY += CARD_H + CARD_GAP;
        }
    }

    @Override
    public void mouseReleased(int mouseX, int mouseY, int state) {
        draggingPreview = false;
        if (activePage != null) {
            activePage.mouseReleased(mouseX, mouseY, state);
        }
    }

    @Override
    public void keyTyped(char typedChar, int keyCode) {
        if (activePage != null) {
            if (keyCode == Keyboard.KEY_BACK && !PanelGui.bindingListening) {
                activePage = null;
                return;
            }
            activePage.keyTyped(typedChar, keyCode);
        }
    }
}
