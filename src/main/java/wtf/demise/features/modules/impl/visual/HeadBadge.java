package wtf.demise.features.modules.impl.visual;

import net.minecraft.client.gui.Gui;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.GL11;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.render.Render3DEvent;
import wtf.demise.events.impl.render.RenderNameTagEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.values.impl.BoolValue;

import java.awt.*;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;

@ModuleInfo(name = "HeadBadge", description = "Renders an animated Demise crest and name badge above your head in third-person.")
public class HeadBadge extends Module {
    private final BoolValue animate = new BoolValue("Animate float & glow", true, this);
    private final BoolValue showInFirstPerson = new BoolValue("Show in first person", false, this);

    private static ResourceLocation crestLocation;

    public HeadBadge() {
        setDefaultEnabled();
    }

    public static ResourceLocation getCrestTexture(net.minecraft.client.Minecraft mc) {
        if (crestLocation != null) {
            return crestLocation;
        }
        if (mc == null || mc.getTextureManager() == null) {
            return null;
        }

        // rasterize crisp 64x64 demise crest emblem (winged obsidian-crimson diamond)
        BufferedImage img = new BufferedImage(64, 64, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);

        // outer crimson diamond frame
        Path2D outer = new Path2D.Float();
        outer.moveTo(32, 4);
        outer.lineTo(58, 32);
        outer.lineTo(32, 60);
        outer.lineTo(6, 32);
        outer.closePath();
        g.setColor(new Color(28, 22, 24, 235));
        g.fill(outer);
        g.setStroke(new BasicStroke(3.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(new Color(220, 56, 56, 255));
        g.draw(outer);

        // inner sharp wings / crown chevron
        Path2D crest = new Path2D.Float();
        crest.moveTo(18, 36);
        crest.lineTo(32, 16);
        crest.lineTo(46, 36);
        crest.lineTo(38, 36);
        crest.lineTo(32, 26);
        crest.lineTo(26, 36);
        crest.closePath();
        g.setColor(new Color(245, 242, 238, 255));
        g.fill(crest);

        // bottom crimson core pip
        Path2D core = new Path2D.Float();
        core.moveTo(32, 36);
        core.lineTo(39, 44);
        core.lineTo(32, 51);
        core.lineTo(25, 44);
        core.closePath();
        g.setColor(new Color(220, 56, 56, 255));
        g.fill(core);

        g.dispose();
        crestLocation = mc.getTextureManager().getDynamicTextureLocation("demise_head_crest", new DynamicTexture(img));
        return crestLocation;
    }

    @EventTarget
    public void onRenderNameTag(RenderNameTagEvent e) {
        if (e.getEntity() instanceof EntityPlayer) {
            EntityPlayer p = (EntityPlayer) e.getEntity();
            wtf.demise.utils.network.DemiseSyncClient.SyncedPlayer sp = wtf.demise.utils.network.DemiseSyncClient.getSyncedPlayer(p);
            if (p == mc.thePlayer || (sp != null && sp.headBadge)) {
                e.setCancelled(true);
            }
        }
    }

    @EventTarget
    public void onRender3D(Render3DEvent e) {
        if (mc.thePlayer == null || mc.theWorld == null) {
            return;
        }

        wtf.demise.utils.network.DemiseSyncClient.startIfNeeded();

        Freelook freelook = getModule(Freelook.class);
        boolean inThirdPerson = mc.gameSettings.thirdPersonView != 0 || (freelook != null && freelook.isActive());
        if (inThirdPerson || showInFirstPerson.get()) {
            renderBadge(mc.thePlayer, e.partialTicks());
        }

        // render badges on any other synced demise users in the same world
        for (EntityPlayer other : mc.theWorld.playerEntities) {
            if (other == null || other == mc.thePlayer || other.isDead || other.isInvisible()) {
                continue;
            }
            wtf.demise.utils.network.DemiseSyncClient.SyncedPlayer sp = wtf.demise.utils.network.DemiseSyncClient.getSyncedPlayer(other);
            if (sp != null && sp.headBadge) {
                renderBadge(other, e.partialTicks());
            }
        }
    }

    private void renderBadge(EntityPlayer player, float partialTicks) {
        double timeSec = (System.currentTimeMillis() % 100000L) / 1000.0;
        double floatOffset = animate.get() ? Math.sin(timeSec * 2.6) * 0.04 : 0.0;

        double ix = player.lastTickPosX + (player.posX - player.lastTickPosX) * partialTicks - mc.getRenderManager().viewerPosX;
        double iy = player.lastTickPosY + (player.posY - player.lastTickPosY) * partialTicks - mc.getRenderManager().viewerPosY + player.height + 0.56 + floatOffset;
        double iz = player.lastTickPosZ + (player.posZ - player.lastTickPosZ) * partialTicks - mc.getRenderManager().viewerPosZ;

        String label = player.getName();
        int textW = mc.fontRendererObj.getStringWidth(label);
        int iconSize = 11;
        int padX = 5;
        int totalW = padX + iconSize + 4 + textW + padX;
        int halfH = 7;

        GlStateManager.pushMatrix();
        GlStateManager.translate(ix, iy, iz);
        GL11.glNormal3f(0.0f, 1.0f, 0.0f);

        // negate pitch in front-facing third-person (view == 2) and disable culling so badge is visible from all angles
        float viewX = mc.gameSettings.thirdPersonView == 2 ? -mc.getRenderManager().playerViewX : mc.getRenderManager().playerViewX;
        GlStateManager.rotate(-mc.getRenderManager().playerViewY, 0.0f, 1.0f, 0.0f);
        GlStateManager.rotate(viewX, 1.0f, 0.0f, 0.0f);
        GlStateManager.scale(-0.022f, -0.022f, 0.022f);

        GlStateManager.disableCull();
        GlStateManager.disableLighting();
        GlStateManager.depthMask(false);
        GlStateManager.disableDepth();
        GlStateManager.enableBlend();
        GlStateManager.enableTexture2D();
        GlStateManager.tryBlendFuncSeparate(770, 771, 1, 0);

        int left = -totalW / 2;
        int right = left + totalW;

        int bg = new Color(20, 18, 20, 155).getRGB();
        float pulse = animate.get() ? (float) (0.65 + 0.35 * Math.sin(timeSec * 3.5)) : 0.85f;
        int accent = new Color(220, 56, 56, Math.round(230 * pulse)).getRGB();

        Gui.drawRect(left, -halfH, right, halfH, bg);
        Gui.drawRect(left, halfH - 1, right, halfH, accent);

        ResourceLocation crest = getCrestTexture(mc);
        if (crest != null) {
            mc.getTextureManager().bindTexture(crest);
            GlStateManager.color(1.0f, 1.0f, 1.0f, 1.0f);
            drawTexturedQuad(left + padX - 1, -halfH + 1.5f, iconSize, iconSize);
        }

        mc.fontRendererObj.drawStringWithShadow(label, left + padX + iconSize + 3, -4.0f, -1);

        // keep lighting disabled and texture/blend/color clean so 2d hud and chat text render normally
        GlStateManager.disableLighting();
        GlStateManager.enableDepth();
        GlStateManager.depthMask(true);
        GlStateManager.enableTexture2D();
        GlStateManager.enableBlend();
        GlStateManager.enableCull();
        GlStateManager.color(1.0f, 1.0f, 1.0f, 1.0f);
        GlStateManager.popMatrix();
    }

    private void drawTexturedQuad(float x, float y, float w, float h) {
        Tessellator tess = Tessellator.getInstance();
        WorldRenderer wr = tess.getWorldRenderer();
        wr.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX);
        wr.pos(x, y + h, 0.0).tex(0.0, 1.0).endVertex();
        wr.pos(x + w, y + h, 0.0).tex(1.0, 1.0).endVertex();
        wr.pos(x + w, y, 0.0).tex(1.0, 0.0).endVertex();
        wr.pos(x, y, 0.0).tex(0.0, 0.0).endVertex();
        tess.draw();
    }
}
