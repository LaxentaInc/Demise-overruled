package net.minecraft.client.renderer.entity.layers;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.AbstractClientPlayer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.entity.RenderPlayer;
import net.minecraft.entity.player.EnumPlayerModelParts;
import net.minecraft.util.MathHelper;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.GL11;
import wtf.demise.Demise;
import wtf.demise.features.modules.impl.visual.Cape;
import wtf.demise.features.modules.impl.visual.Interface;
import wtf.demise.utils.render.ClothCapeRenderer;

import java.util.Iterator;

public class LayerCape implements LayerRenderer<AbstractClientPlayer> {
    private final RenderPlayer playerRenderer;

    public LayerCape(RenderPlayer playerRendererIn) {
        this.playerRenderer = playerRendererIn;
    }

    public void doRenderLayer(AbstractClientPlayer entitylivingbaseIn, float p_177141_2_, float p_177141_3_, float partialTicks, float p_177141_5_, float p_177141_6_, float p_177141_7_, float scale) {
        Cape visualTweaks = Demise.INSTANCE.getModuleManager().getModule(Cape.class);
        boolean isSelf = entitylivingbaseIn.getName().equals(Minecraft.getMinecraft().getSession().getUsername());
        wtf.demise.utils.network.DemiseSyncClient.SyncedPlayer synced = isSelf
                ? null
                : wtf.demise.utils.network.DemiseSyncClient.getSyncedPlayer(entitylivingbaseIn);
        boolean hasSyncedCape = synced != null && synced.cape != null && !synced.cape.isEmpty();

        if (!entitylivingbaseIn.isInvisible() && (entitylivingbaseIn.hasPlayerInfo() && entitylivingbaseIn.isWearing(EnumPlayerModelParts.CAPE) && entitylivingbaseIn.getLocationCape() != null || (isSelf && visualTweaks.isEnabled() && !visualTweaks.capeMode.is("Default")) || hasSyncedCape)) {
            if (isSelf && visualTweaks.tint.get()) {
                GlStateManager.color(visualTweaks.color.get().getRed() / 255f, visualTweaks.color.get().getGreen() / 255f, visualTweaks.color.get().getBlue() / 255f, visualTweaks.color.get().getAlpha() / 255f);
            } else {
                GlStateManager.color(1.0F, 1.0F, 1.0F, 1.0F);
            }

            if (isSelf && visualTweaks.isEnabled() && !visualTweaks.capeMode.is("Default")) {
                switch (visualTweaks.capeMode.get()) {
                    case "Normal" ->
                            this.playerRenderer.bindTexture(new ResourceLocation("demise/texture/cape/cape.png"));
                    case "Rise" -> {
                        switch (visualTweaks.riseMode.get()) {
                            case "Normal" ->
                                    this.playerRenderer.bindTexture(new ResourceLocation("demise/texture/cape/rise/RiseCape.png"));
                            case "Red" ->
                                    this.playerRenderer.bindTexture(new ResourceLocation("demise/texture/cape/rise/RiseCapeRed.png"));
                            case "Green" ->
                                    this.playerRenderer.bindTexture(new ResourceLocation("demise/texture/cape/rise/RiseCapeGreen.png"));
                            case "Blue" ->
                                    this.playerRenderer.bindTexture(new ResourceLocation("demise/texture/cape/rise/RiseCapeBlue.png"));
                            case "Dogshit" ->
                                    this.playerRenderer.bindTexture(new ResourceLocation("demise/texture/cape/rise/RiseCapeGato.png"));
                        }
                    }
                    case "Cosmetics" ->
                            this.playerRenderer.bindTexture(new ResourceLocation("demise/cosmetics/textures/" + visualTweaks.cosmeticsMode.get() + ".png"));
                    case "Minecraft" ->
                            this.playerRenderer.bindTexture(new ResourceLocation("demise/texture/cape/mc/" + visualTweaks.mcMode.get() + ".png"));
                }
            } else if (hasSyncedCape) {
                this.playerRenderer.bindTexture(new ResourceLocation("demise/cosmetics/textures/" + synced.cape + ".png"));
            } else {
                this.playerRenderer.bindTexture(entitylivingbaseIn.getLocationCape());
            }

            GlStateManager.pushMatrix();
            GlStateManager.translate(0.0F, 0.0F, 0.125F);
            double d0 = entitylivingbaseIn.prevChasingPosX + (entitylivingbaseIn.chasingPosX - entitylivingbaseIn.prevChasingPosX) * (double) partialTicks - (entitylivingbaseIn.prevPosX + (entitylivingbaseIn.posX - entitylivingbaseIn.prevPosX) * (double) partialTicks);
            double d1 = entitylivingbaseIn.prevChasingPosY + (entitylivingbaseIn.chasingPosY - entitylivingbaseIn.prevChasingPosY) * (double) partialTicks - (entitylivingbaseIn.prevPosY + (entitylivingbaseIn.posY - entitylivingbaseIn.prevPosY) * (double) partialTicks);
            double d2 = entitylivingbaseIn.prevChasingPosZ + (entitylivingbaseIn.chasingPosZ - entitylivingbaseIn.prevChasingPosZ) * (double) partialTicks - (entitylivingbaseIn.prevPosZ + (entitylivingbaseIn.posZ - entitylivingbaseIn.prevPosZ) * (double) partialTicks);

            float f;

            if (visualTweaks.alternativePhysics.get()) {
                f = entitylivingbaseIn.prevRotationYaw + (entitylivingbaseIn.rotationYaw - entitylivingbaseIn.prevRotationYaw) * partialTicks;
            } else {
                f = entitylivingbaseIn.prevRenderYawOffset + (entitylivingbaseIn.renderYawOffset - entitylivingbaseIn.prevRenderYawOffset) * partialTicks;
            }

            double d3 = MathHelper.sin(f * (float) Math.PI / 180.0F);
            double d4 = -MathHelper.cos(f * (float) Math.PI / 180.0F);
            float f1 = (float) d1 * 10.0F;
            f1 = MathHelper.clamp_float(f1, -6.0F, 32.0F);
            float f2 = (float) (d0 * d3 + d2 * d4) * 100.0F;
            float f3 = (float) (d0 * d4 - d2 * d3) * 100.0F;

            if (f2 < 0.0F) {
                f2 = 0.0F;
            }

            if (f2 > 165.0F) {
                f2 = 165.0F;
            }

            if (f1 < -5.0F) {
                f1 = -5.0F;
            }

            float f4 = entitylivingbaseIn.prevCameraYaw + (entitylivingbaseIn.cameraYaw - entitylivingbaseIn.prevCameraYaw) * partialTicks;
            f1 = f1 + MathHelper.sin((entitylivingbaseIn.prevDistanceWalkedModified + (entitylivingbaseIn.distanceWalkedModified - entitylivingbaseIn.prevDistanceWalkedModified) * partialTicks) * 6.0F) * 32.0F * f4;

            if (entitylivingbaseIn.isSneaking()) {
                f1 += 25.0F;
                GlStateManager.translate(0.0F, 0.142F, -0.0178F);
            }

            boolean useCloth = visualTweaks.isEnabled() && visualTweaks.clothPhysics.get();
            if (useCloth) {
                GlStateManager.rotate(6.0F + f2 * 0.14F, 1.0F, 0.0F, 0.0F);
                GlStateManager.rotate(180.0F, 0.0F, 1.0F, 0.0F);
            } else {
                GlStateManager.rotate(6.0F + f2 / 2.0F + f1, 1.0F, 0.0F, 0.0F);
                GlStateManager.rotate(f3 / 2.0F, 0.0F, 0.0F, 1.0F);
                GlStateManager.rotate(-f3 / 2.0F, 0.0F, 1.0F, 0.0F);
                GlStateManager.rotate(180.0F, 0.0F, 1.0F, 0.0F);
            }
            int[] grid = detectBoundCapeGrid();
            int cols = grid[0];
            int rows = grid[1];
            boolean animatedSheet = cols > 1 || rows > 1;
            if (animatedSheet) {
                int totalFrames = cols * rows;
                int frame = (int) ((System.currentTimeMillis() / 90L) % totalFrames);
                int colIdx = frame % cols;
                int rowIdx = frame / cols;
                GlStateManager.matrixMode(GL11.GL_TEXTURE);
                GlStateManager.pushMatrix();
                GlStateManager.translate(colIdx / (float) cols, rowIdx / (float) rows, 0.0F);
                GlStateManager.scale(1.0F / cols, 1.0F / rows, 1.0F);
                GlStateManager.matrixMode(GL11.GL_MODELVIEW);
            }

            if (useCloth) {
                ClothCapeRenderer.render(entitylivingbaseIn, f1, f2, f3);
            } else {
                this.playerRenderer.getMainModel().renderCape(0.0625F);
            }

            if (animatedSheet) {
                GlStateManager.matrixMode(GL11.GL_TEXTURE);
                GlStateManager.popMatrix();
                GlStateManager.matrixMode(GL11.GL_MODELVIEW);
            }

            if (entitylivingbaseIn.getName().equals(Minecraft.getMinecraft().getSession().getUsername()) && visualTweaks.isEnabled() && visualTweaks.capeMode.is("Normal")) {
                this.playerRenderer.bindTexture(new ResourceLocation("demise/texture/cape/overlay.png"));
                int rgb = Demise.INSTANCE.getModuleManager().getModule(Interface.class).color();
                float alpha = 0.3F;
                float red = (float) (rgb >> 16 & 255) / 255.0F;
                float green = (float) (rgb >> 8 & 255) / 255.0F;
                float blue = (float) (rgb & 255) / 255.0F;
                GL11.glColor4f(red, green, blue, alpha);
                this.playerRenderer.getMainModel().renderCape(0.0625F);
                GL11.glColor4f(1.0F, 1.0F, 1.0F, 1.0F);
                if (visualTweaks.enchanted.get()) {
                    for (Iterator<LayerRenderer<AbstractClientPlayer>> var32 = this.playerRenderer.getLayerRenderers().iterator(); var32.hasNext(); GlStateManager.resetColor()) {
                        LayerRenderer var31 = var32.next();
                        if (var31 instanceof LayerArmorBase) {
                            ((LayerArmorBase<?>) var31).renderGlintCape(entitylivingbaseIn, this.playerRenderer.mainModel, p_177141_2_, p_177141_3_, partialTicks, p_177141_5_, p_177141_6_, p_177141_7_, scale);
                        }
                    }
                }
            }

            GlStateManager.popMatrix();
        }
    }

    // auto-detects sprite-sheet grid (cols, rows) from the currently bound cape texture's pixel dimensions
    public static int[] detectBoundCapeGrid() {
        int texW = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_WIDTH);
        int texH = GL11.glGetTexLevelParameteri(GL11.GL_TEXTURE_2D, 0, GL11.GL_TEXTURE_HEIGHT);
        if (texW <= 0 || texH <= 0) {
            return new int[]{1, 1};
        }
        if (texW * 3 == texH * 4) {
            return new int[]{4, 6};
        }
        int tileH = texW / 2;
        if (tileH > 0 && texH > tileH && texH % tileH == 0) {
            return new int[]{1, texH / tileH};
        }
        return new int[]{1, 1};
    }

    public boolean shouldCombineTextures() {
        return false;
    }
}
