package wtf.demise.utils.render;

import net.minecraft.client.entity.AbstractClientPlayer;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.MathHelper;
import org.lwjgl.opengl.GL11;

import java.util.Map;
import java.util.WeakHashMap;

// segmented 10-strip cloth cape with thick flag-like billowing and arm clearance
public final class ClothCapeRenderer {
    private static final int SEGMENTS = 10;
    private static final float SCALE = 0.0625f;
    private static final float HALF_W = 5.2f * SCALE;
    private static final float THICK = 0.042f;
    private static final float SEG_LEN = (16.0f / SEGMENTS) * SCALE;

    private static final Map<AbstractClientPlayer, ClothState> STATES = new WeakHashMap<>();

    private static final class ClothState {
        float phase;
        float smoothLift;
        float smoothSway;
        float smoothFall;
        long lastMs = System.currentTimeMillis();
    }

    private ClothCapeRenderer() {
    }

    public static void render(AbstractClientPlayer entity, float f1, float f2, float f3) {
        ClothState st = STATES.computeIfAbsent(entity, e -> new ClothState());
        long now = System.currentTimeMillis();
        float dt = MathHelper.clamp_float((now - st.lastMs) / 1000.0f, 0.001f, 0.05f);
        st.lastMs = now;

        float targetLift = MathHelper.clamp_float(f2 / 115.0f, 0.0f, 1.15f);
        float targetSway = MathHelper.clamp_float(f3 / 80.0f, -1.0f, 1.0f);
        float targetFall = MathHelper.clamp_float(f1 / 28.0f, -0.25f, 1.1f);

        float lerpRate = Math.min(1.0f, dt * 12.0f);
        st.smoothLift += (targetLift - st.smoothLift) * lerpRate;
        st.smoothSway += (targetSway - st.smoothSway) * lerpRate;
        st.smoothFall += (targetFall - st.smoothFall) * lerpRate;

        // strong flag flutter when sprinting/falling, steady breeze when idle
        float speed = 4.2f + st.smoothLift * 11.5f + Math.abs(st.smoothFall) * 4.5f;
        st.phase = (st.phase + dt * speed) % ((float) Math.PI * 200.0f);

        float[] px = new float[SEGMENTS + 1];
        float[] py = new float[SEGMENTS + 1];
        float[] pz = new float[SEGMENTS + 1];

        // slight initial offset behind shoulders so upper cape clears swinging arms
        pz[0] = -0.025f;

        for (int i = 1; i <= SEGMENTS; i++) {
            float t = (float) i / SEGMENTS;
            float slack = (float) Math.pow(t, 1.15);
            float wave = MathHelper.sin(st.phase - i * 0.65f);
            float wave2 = MathHelper.cos(st.phase * 0.85f - i * 0.48f);

            // kick out hard behind the arms when running and billow like a flag
            float baseAngle = 0.14f + st.smoothLift * 0.45f * (float) Math.pow(t, 0.7)
                    + st.smoothLift * 0.78f * slack
                    + Math.max(0.0f, st.smoothFall) * 0.55f * slack;
            baseAngle = MathHelper.clamp_float(baseAngle, 0.08f, 1.42f);

            float flagWaveY = (0.012f + st.smoothLift * 0.052f) * slack * wave;
            float flagWaveZ = (0.022f + st.smoothLift * 0.085f) * slack * wave2;
            float sideX = st.smoothSway * 0.24f * slack + (0.010f + st.smoothLift * 0.026f) * slack * wave2;

            px[i] = px[i - 1] + (sideX - (i > 1 ? sideX * 0.68f : 0.0f));
            py[i] = py[i - 1] + MathHelper.cos(baseAngle) * SEG_LEN + flagWaveY * 0.35f;
            pz[i] = pz[i - 1] - MathHelper.sin(baseAngle) * SEG_LEN + flagWaveZ * 0.30f;
        }

        GlStateManager.pushMatrix();
        GlStateManager.disableCull();

        Tessellator tess = Tessellator.getInstance();
        WorldRenderer wr = tess.getWorldRenderer();
        wr.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX_NORMAL);

        float uFront1 = 1.0f / 64.0f, uFront2 = 11.0f / 64.0f;
        float uBack1 = 12.0f / 64.0f, uBack2 = 22.0f / 64.0f;
        float uSideL1 = 0.0f, uSideL2 = 1.0f / 64.0f;
        float uSideR1 = 11.0f / 64.0f, uSideR2 = 12.0f / 64.0f;

        for (int i = 0; i < SEGMENTS; i++) {
            float v1 = (1.0f + i * (16.0f / SEGMENTS)) / 32.0f;
            float v2 = (1.0f + (i + 1) * (16.0f / SEGMENTS)) / 32.0f;

            float x1L = px[i] - HALF_W, x1R = px[i] + HALF_W;
            float x2L = px[i + 1] - HALF_W, x2R = px[i + 1] + HALF_W;
            float y1 = py[i], y2 = py[i + 1];
            float z1F = pz[i], z2F = pz[i + 1];
            float z1B = pz[i] + THICK, z2B = pz[i + 1] + THICK;

            // outer cape face
            wr.pos(x1L, y1, z1F).tex(uFront1, v1).normal(0, 0, -1).endVertex();
            wr.pos(x1R, y1, z1F).tex(uFront2, v1).normal(0, 0, -1).endVertex();
            wr.pos(x2R, y2, z2F).tex(uFront2, v2).normal(0, 0, -1).endVertex();
            wr.pos(x2L, y2, z2F).tex(uFront1, v2).normal(0, 0, -1).endVertex();

            // inner cape face
            wr.pos(x1R, y1, z1B).tex(uBack1, v1).normal(0, 0, 1).endVertex();
            wr.pos(x1L, y1, z1B).tex(uBack2, v1).normal(0, 0, 1).endVertex();
            wr.pos(x2L, y2, z2B).tex(uBack2, v2).normal(0, 0, 1).endVertex();
            wr.pos(x2R, y2, z2B).tex(uBack1, v2).normal(0, 0, 1).endVertex();

            // left side edge
            wr.pos(x1L, y1, z1B).tex(uSideL1, v1).normal(-1, 0, 0).endVertex();
            wr.pos(x1L, y1, z1F).tex(uSideL2, v1).normal(-1, 0, 0).endVertex();
            wr.pos(x2L, y2, z2F).tex(uSideL2, v2).normal(-1, 0, 0).endVertex();
            wr.pos(x2L, y2, z2B).tex(uSideL1, v2).normal(-1, 0, 0).endVertex();

            // right side edge
            wr.pos(x1R, y1, z1F).tex(uSideR1, v1).normal(1, 0, 0).endVertex();
            wr.pos(x1R, y1, z1B).tex(uSideR2, v1).normal(1, 0, 0).endVertex();
            wr.pos(x2R, y2, z2B).tex(uSideR2, v2).normal(1, 0, 0).endVertex();
            wr.pos(x2R, y2, z2F).tex(uSideR1, v2).normal(1, 0, 0).endVertex();
        }

        // bottom hem edge so the cape looks solid from below
        float vBot1 = 16.0f / 32.0f, vBot2 = 17.0f / 32.0f;
        float xBL = px[SEGMENTS] - HALF_W, xBR = px[SEGMENTS] + HALF_W;
        float yB = py[SEGMENTS];
        float zBF = pz[SEGMENTS], zBB = pz[SEGMENTS] + THICK;
        wr.pos(xBL, yB, zBF).tex(uFront1, vBot1).normal(0, 1, 0).endVertex();
        wr.pos(xBR, yB, zBF).tex(uFront2, vBot1).normal(0, 1, 0).endVertex();
        wr.pos(xBR, yB, zBB).tex(uFront2, vBot2).normal(0, 1, 0).endVertex();
        wr.pos(xBL, yB, zBB).tex(uFront1, vBot2).normal(0, 1, 0).endVertex();

        tess.draw();
        GlStateManager.enableCull();
        GlStateManager.popMatrix();
    }
}
