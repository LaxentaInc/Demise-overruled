package wtf.demise.utils.render.bedrock;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.util.ResourceLocation;
import org.lwjgl.opengl.GL11;

import java.util.*;

// lightweight bedrock 1.12.0 geometry parser and renderer for 1.8.9 entity space
public class BedrockModel {
    private static final float SCALE = 0.0625f;

    public final float textureWidth;
    public final float textureHeight;
    private final List<Bone> rootBones = new ArrayList<>();
    private final Map<String, Bone> boneMap = new LinkedHashMap<>();

    public static final class Bone {
        public final String name;
        public final String parent;
        public final float[] pivot;
        public final float[] rotation;
        public final List<Cube> cubes = new ArrayList<>();
        public final List<Bone> children = new ArrayList<>();

        Bone(String name, String parent, float[] pivot, float[] rotation) {
            this.name = name;
            this.parent = parent;
            this.pivot = pivot;
            this.rotation = rotation;
        }
    }

    public static final class FaceUv {
        public final float u1, v1, u2, v2;

        FaceUv(float u, float v, float uw, float vh, float tw, float th) {
            this.u1 = u / tw;
            this.v1 = v / th;
            this.u2 = (u + uw) / tw;
            this.v2 = (v + vh) / th;
        }
    }

    public static final class Cube {
        public final float[] origin;
        public final float[] size;
        public final float inflate;
        public final float[] pivot;
        public final float[] rotation;
        public final boolean mirror;
        public final Map<String, FaceUv> faceUvs;

        Cube(float[] origin, float[] size, float inflate, float[] pivot, float[] rotation, boolean mirror, Map<String, FaceUv> faceUvs) {
            this.origin = origin;
            this.size = size;
            this.inflate = inflate;
            this.pivot = pivot;
            this.rotation = rotation;
            this.mirror = mirror;
            this.faceUvs = faceUvs;
        }
    }

    public BedrockModel(JsonObject root) {
        JsonArray geos = root.getAsJsonArray("minecraft:geometry");
        if (geos == null || geos.size() == 0) {
            this.textureWidth = 64.0f;
            this.textureHeight = 64.0f;
            return;
        }
        JsonObject geo = geos.get(0).getAsJsonObject();
        JsonObject desc = geo.getAsJsonObject("description");
        this.textureWidth = desc != null && desc.has("texture_width") ? desc.get("texture_width").getAsFloat() : 64.0f;
        this.textureHeight = desc != null && desc.has("texture_height") ? desc.get("texture_height").getAsFloat() : 64.0f;

        JsonArray bonesArr = geo.getAsJsonArray("bones");
        if (bonesArr != null) {
            for (JsonElement el : bonesArr) {
                JsonObject bObj = el.getAsJsonObject();
                String name = bObj.get("name").getAsString();
                String parent = bObj.has("parent") ? bObj.get("parent").getAsString() : null;
                float[] pivot = readVec3(bObj, "pivot", 0.0f);
                float[] rot = readVec3(bObj, "rotation", 0.0f);
                Bone bone = new Bone(name, parent, pivot, rot);

                if (bObj.has("cubes")) {
                    for (JsonElement cEl : bObj.getAsJsonArray("cubes")) {
                        bone.cubes.add(parseCube(cEl.getAsJsonObject(), textureWidth, textureHeight));
                    }
                }
                boneMap.put(name, bone);
            }
        }

        for (Bone b : boneMap.values()) {
            if (b.parent != null && boneMap.containsKey(b.parent)) {
                boneMap.get(b.parent).children.add(b);
            } else {
                rootBones.add(b);
            }
        }
    }

    private static Cube parseCube(JsonObject obj, float tw, float th) {
        float[] origin = readVec3(obj, "origin", 0.0f);
        float[] size = readVec3(obj, "size", 0.0f);
        float inflate = obj.has("inflate") ? obj.get("inflate").getAsFloat() : 0.0f;
        float[] pivot = readVec3(obj, "pivot", 0.0f);
        float[] rotation = readVec3(obj, "rotation", 0.0f);
        boolean mirror = obj.has("mirror") && obj.get("mirror").getAsBoolean();

        Map<String, FaceUv> uvs = new HashMap<>();
        if (obj.has("uv")) {
            JsonElement uvEl = obj.get("uv");
            if (uvEl.isJsonObject()) {
                JsonObject uvObj = uvEl.getAsJsonObject();
                for (String face : new String[]{"north", "south", "east", "west", "up", "down"}) {
                    if (uvObj.has(face)) {
                        JsonObject fObj = uvObj.getAsJsonObject(face);
                        JsonArray uv = fObj.getAsJsonArray("uv");
                        JsonArray uvSize = fObj.getAsJsonArray("uv_size");
                        uvs.put(face, new FaceUv(
                                uv.get(0).getAsFloat(), uv.get(1).getAsFloat(),
                                uvSize.get(0).getAsFloat(), uvSize.get(1).getAsFloat(), tw, th));
                    }
                }
            } else if (uvEl.isJsonArray()) {
                JsonArray arr = uvEl.getAsJsonArray();
                float u = arr.get(0).getAsFloat();
                float v = arr.get(1).getAsFloat();
                float dx = Math.max(1.0f, size[0]);
                float dy = Math.max(1.0f, size[1]);
                float dz = Math.max(1.0f, size[2]);
                uvs.put("north", new FaceUv(u + dz, v + dz, dx, dy, tw, th));
                uvs.put("south", new FaceUv(u + dz + dx + dz, v + dz, dx, dy, tw, th));
                uvs.put("east", new FaceUv(u, v + dz, dz, dy, tw, th));
                uvs.put("west", new FaceUv(u + dz + dx, v + dz, dz, dy, tw, th));
                uvs.put("up", new FaceUv(u + dz, v, dx, dz, tw, th));
                uvs.put("down", new FaceUv(u + dz + dx, v, dx, dz, tw, th));
            }
        }
        return new Cube(origin, size, inflate, pivot, rotation, mirror, uvs);
    }

    private static float[] readVec3(JsonObject obj, String key, float def) {
        if (!obj.has(key) || !obj.get(key).isJsonArray()) {
            return new float[]{def, def, def};
        }
        JsonArray arr = obj.getAsJsonArray(key);
        return new float[]{arr.get(0).getAsFloat(), arr.get(1).getAsFloat(), arr.get(2).getAsFloat()};
    }

    public void render(ResourceLocation texture, BedrockAnimation anim, float timeSec) {
        Minecraft.getMinecraft().getTextureManager().bindTexture(texture);
        GlStateManager.pushMatrix();
        GlStateManager.enableBlend();
        GlStateManager.disableCull();
        GlStateManager.color(1.0f, 1.0f, 1.0f, 1.0f);

        for (Bone root : rootBones) {
            renderBone(root, anim, timeSec);
        }

        GlStateManager.enableCull();
        GlStateManager.popMatrix();
    }

    private void renderBone(Bone bone, BedrockAnimation anim, float timeSec) {
        GlStateManager.pushMatrix();

        // convert bedrock pivot (y-up from feet) to 1.8.9 entity space (y-down from shoulders)
        float px = bone.pivot[0] * SCALE;
        float py = (24.0f - bone.pivot[1]) * SCALE;
        float pz = bone.pivot[2] * SCALE;

        float[] animPos = anim != null ? anim.sample(bone.name, "position", timeSec) : null;
        float[] animRot = anim != null ? anim.sample(bone.name, "rotation", timeSec) : null;
        float[] animScale = anim != null ? anim.sample(bone.name, "scale", timeSec) : null;

        if (animPos != null) {
            GlStateManager.translate(animPos[0] * SCALE, -animPos[1] * SCALE, animPos[2] * SCALE);
        }

        GlStateManager.translate(px, py, pz);

        float rx = bone.rotation[0] + (animRot != null ? animRot[0] : 0.0f);
        float ry = bone.rotation[1] + (animRot != null ? animRot[1] : 0.0f);
        float rz = bone.rotation[2] + (animRot != null ? animRot[2] : 0.0f);

        if (rz != 0.0f) GlStateManager.rotate(rz, 0.0f, 0.0f, 1.0f);
        if (ry != 0.0f) GlStateManager.rotate(-ry, 0.0f, 1.0f, 0.0f);
        if (rx != 0.0f) GlStateManager.rotate(-rx, 1.0f, 0.0f, 0.0f);

        if (animScale != null) {
            GlStateManager.scale(animScale[0], animScale[1], animScale[2]);
        }

        GlStateManager.translate(-px, -py, -pz);

        for (Cube cube : bone.cubes) {
            renderCube(cube);
        }

        for (Bone child : bone.children) {
            renderBone(child, anim, timeSec);
        }

        GlStateManager.popMatrix();
    }

    private void renderCube(Cube c) {
        boolean hasRot = c.rotation[0] != 0.0f || c.rotation[1] != 0.0f || c.rotation[2] != 0.0f;
        if (hasRot) {
            GlStateManager.pushMatrix();
            float px = c.pivot[0] * SCALE;
            float py = (24.0f - c.pivot[1]) * SCALE;
            float pz = c.pivot[2] * SCALE;
            GlStateManager.translate(px, py, pz);
            if (c.rotation[2] != 0.0f) GlStateManager.rotate(c.rotation[2], 0.0f, 0.0f, 1.0f);
            if (c.rotation[1] != 0.0f) GlStateManager.rotate(-c.rotation[1], 0.0f, 1.0f, 0.0f);
            if (c.rotation[0] != 0.0f) GlStateManager.rotate(-c.rotation[0], 1.0f, 0.0f, 0.0f);
            GlStateManager.translate(-px, -py, -pz);
        }

        float x1 = (c.origin[0] - c.inflate) * SCALE;
        float x2 = (c.origin[0] + c.size[0] + c.inflate) * SCALE;
        float y2 = (24.0f - (c.origin[1] - c.inflate)) * SCALE;
        float y1 = (24.0f - (c.origin[1] + c.size[1] + c.inflate)) * SCALE;
        float z1 = (c.origin[2] - c.inflate) * SCALE;
        float z2 = (c.origin[2] + c.size[2] + c.inflate) * SCALE;

        Tessellator tess = Tessellator.getInstance();
        WorldRenderer wr = tess.getWorldRenderer();
        wr.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX_NORMAL);

        drawFace(wr, c.faceUvs.get("north"), x1, y1, z1, x2, y1, z1, x2, y2, z1, x1, y2, z1, 0, 0, -1);
        drawFace(wr, c.faceUvs.get("south"), x2, y1, z2, x1, y1, z2, x1, y2, z2, x2, y2, z2, 0, 0, 1);
        drawFace(wr, c.faceUvs.get("west"), x1, y1, z2, x1, y1, z1, x1, y2, z1, x1, y2, z2, -1, 0, 0);
        drawFace(wr, c.faceUvs.get("east"), x2, y1, z1, x2, y1, z2, x2, y2, z2, x2, y2, z1, 1, 0, 0);
        drawFace(wr, c.faceUvs.get("up"), x1, y1, z2, x2, y1, z2, x2, y1, z1, x1, y1, z1, 0, -1, 0);
        drawFace(wr, c.faceUvs.get("down"), x1, y2, z1, x2, y2, z1, x2, y2, z2, x1, y2, z2, 0, 1, 0);

        tess.draw();

        if (hasRot) {
            GlStateManager.popMatrix();
        }
    }

    private static void drawFace(WorldRenderer wr, FaceUv uv,
                                 float x1, float y1, float z1,
                                 float x2, float y2, float z2,
                                 float x3, float y3, float z3,
                                 float x4, float y4, float z4,
                                 float nx, float ny, float nz) {
        if (uv == null) return;
        wr.pos(x1, y1, z1).tex(uv.u1, uv.v1).normal(nx, ny, nz).endVertex();
        wr.pos(x2, y2, z2).tex(uv.u2, uv.v1).normal(nx, ny, nz).endVertex();
        wr.pos(x3, y3, z3).tex(uv.u2, uv.v2).normal(nx, ny, nz).endVertex();
        wr.pos(x4, y4, z4).tex(uv.u1, uv.v2).normal(nx, ny, nz).endVertex();
    }
}
