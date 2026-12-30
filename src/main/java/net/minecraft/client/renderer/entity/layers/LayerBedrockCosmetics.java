package net.minecraft.client.renderer.entity.layers;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.AbstractClientPlayer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.entity.RenderPlayer;
import wtf.demise.Demise;
import wtf.demise.features.modules.impl.visual.Cosmetics3D;
import wtf.demise.utils.render.bedrock.BedrockAnimation;
import wtf.demise.utils.render.bedrock.BedrockCosmeticsManager;
import wtf.demise.utils.render.bedrock.BedrockModel;

// renders enabled animated 3d bedrock cosmetics on the local player
public class LayerBedrockCosmetics implements LayerRenderer<AbstractClientPlayer> {
    private final RenderPlayer playerRenderer;

    public LayerBedrockCosmetics(RenderPlayer playerRenderer) {
        this.playerRenderer = playerRenderer;
    }

    @Override
    public void doRenderLayer(AbstractClientPlayer entity, float limbSwing, float limbSwingAmount, float partialTicks,
                              float ageInTicks, float netHeadYaw, float headPitch, float scale) {
        if (entity.isInvisible()) return;

        boolean isSelf = entity.getName().equals(Minecraft.getMinecraft().getSession().getUsername());
        Cosmetics3D mod = isSelf ? Demise.INSTANCE.getModuleManager().getModule(Cosmetics3D.class) : null;
        wtf.demise.utils.network.DemiseSyncClient.SyncedPlayer synced = isSelf
                ? null
                : wtf.demise.utils.network.DemiseSyncClient.getSyncedPlayer(entity);

        if (isSelf && (mod == null || !mod.isEnabled())) return;
        if (!isSelf && (synced == null || synced.cosmetics3d.isEmpty())) return;

        float timeSec = (System.currentTimeMillis() % 600000L) / 1000.0f;

        for (BedrockCosmeticsManager.Entry entry : BedrockCosmeticsManager.ENTRIES) {
            boolean enabled = isSelf ? mod.isCosmeticEnabled(entry.id) : synced.cosmetics3d.contains(entry.id);
            if (!enabled) continue;

            BedrockModel model = BedrockCosmeticsManager.getModel(entry);
            if (model == null) continue;
            BedrockAnimation anim = BedrockCosmeticsManager.getAnimation(entry);

            GlStateManager.pushMatrix();
            if (entry.slot == BedrockCosmeticsManager.Slot.HEAD) {
                this.playerRenderer.getMainModel().bipedHead.postRender(0.0625F);
            } else if (entry.slot == BedrockCosmeticsManager.Slot.BODY) {
                this.playerRenderer.getMainModel().bipedBody.postRender(0.0625F);
            }
            model.render(entry.texture, anim, timeSec);
            GlStateManager.popMatrix();
        }
    }

    @Override
    public boolean shouldCombineTextures() {
        return false;
    }
}
