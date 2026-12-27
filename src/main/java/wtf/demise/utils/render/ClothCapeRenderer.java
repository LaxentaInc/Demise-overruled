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

// segmented 10-strip cloth cape simulation with traveling wind ripples and turn sway
public final class ClothCapeRenderer {
    private static final int SEGMENTS = 10;
    private static final float SCALE = 0.0625f;
    private static final float HALF_W = 5.0f * SCALE;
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

        float targetLift = MathHelper.clamp_float(f2 / 140.0f, 0.0f, 1.0f);
        float targetSway = MathHelper.clamp_float(f3 / 90.0f, -1.0f, 1.0f);
        float targetFall = MathHelper.clamp_float(f1 / 32.0f, -0.25f, 1.0f);

        float lerpRate = Math.min(1.0f, dt * 10.0f);
        st.smoothLift += (targetLift - st.smoothLift) * lerpRate;
        st.smoothSway += (targetSway - st.smoothSway) * lerpRate;
        st.smoothFall += (targetFall - st.smoothFall) * lerpRate;

        // wind wave speeds up while sprinting/moving and settles into a gentle idle breeze
        float speed = 3.2f + st.smoothLift * 7.5f + Math.abs(st.smoothFall) * 3.0f;
        st.phase = (st.phase + dt * speed) % ((float) Math.PI * 200.0f);

        float[] px = new float[SEGMENTS + 1];
        float[] py = new float[SEGMENTS + 1];
        float[] pz = new float[SEGMENTS + 1];

        for (int i = 1; i <= SEGMENTS; i++) {
            float t = (float) i / SEGMENTS;
            float slack = (float) Math.pow(t, 1.45);
            float wave = MathHelper.sin(st.phase - i * 0.58f);
            float wave2 = MathHelper.cos(st.phase * 0.7f - i * 0.42f);

            // curve backward (-z in rotated cape space) and ripple naturally at the hem
            float backAngle = 0.08f + st.smoothLift * 0.68f * slack + Math.max(0.0f, st.smoothFall) * 0.45f * slack;
            float rippleZ = (0.018f + st.smoothLift * 0.055f) * slack * wave;
            float sideX = st.smoothSway * 0.18f * slack + (0.008f + st.smoothLift * 0.018f) * slack * wave2;

            px[i] = px[i - 1] + (sideX - (i > 1 ? sideX * 0.65f : 0.0f));
            py[i] = py[i - 1] + MathHelper.cos(backAngle) * SEG_LEN;
            pz[i] = pz[i - 1] - MathHelper.sin(backAngle) * SEG_LEN + rippleZ * 0.25f;
        }

        GlStateManager.pushMatrix();
        GlStateManager.disableCull();

        Tessellator tess = Tessellator.getInstance();
        WorldRenderer wr = tess.getWorldRenderer();
        wr.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX_NORMAL);

        for (int i = 0; i < SEGMENTS; i++) {
            float v1 = (1.0f + i * (16.0f / SEGMENTS)) / 32.0f;
            float v2 = (1.0f + (i + 1) * (16.0f / SEGMENTS)) / 32.0f;

            float x1L = px[i] - HALF_W, x1R = px[i] + HALF_W;
            float x2L = px[i + 1] - HALF_W, x2R = px[i + 1] + HALF_W;
            float y1 = py[i], y2 = py[i + 1];
            float z1 = pz[i], z2 = pz[i + 1];

            // outer cape face (uv 1..11 / 64)
            float u1 = 1.0f / 64.0f, u2 = 11.0f / 64.0f;
            wr.pos(x1L, y1, z1).tex(u1, v1).normal(0, 0, -1).endVertex();
            wr.pos(x1R, y1, z1).tex(u2, v1).normal(0, 0, -1).endVertex();
            wr.pos(x2R, y2, z2).tex(u2, v2).normal(0, 0, -1).endVertex();
            wr.pos(x2L, y2, z2).tex(u1, v2).normal(0, 0, -1).endVertex();

            // inner cape face (uv 12..22 / 64) offset slightly forward so faces never z-fight
            float bu1 = 12.0f / 64.0f, bu2 = 22.0f / 64.0f;
            float iz1 = z1 + 0.004f, iz2 = z2 + 0.004f;
            wr.pos(x1R, y1, iz1).tex(bu1, v1).normal(0, 0, 1).endVertex();
            wr.pos(x1L, y1, iz1).tex(bu2, v1).normal(0, 0, 1).endVertex();
            wr.pos(x2L, y2, iz2).tex(bu2, v2).normal(0, 0, 1).endVertex();
            wr.pos(x2R, y2, iz2).tex(bu1, v2).normal(0, 0, 1).endVertex();
        }

        tess.draw();
        GlStateManager.enableCull();
        GlStateManager.popMatrix();
    }
}
