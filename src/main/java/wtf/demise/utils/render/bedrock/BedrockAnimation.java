package wtf.demise.utils.render.bedrock;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import java.util.*;

// bedrock 1.8.0 keyframe animation evaluator with smooth linear interpolation
public class BedrockAnimation {
    public final float length;
    public final boolean loop;
    private final Map<String, Map<String, TreeMap<Float, float[]>>> tracks = new HashMap<>();

    public BedrockAnimation(JsonObject root) {
        JsonObject anims = root.getAsJsonObject("animations");
        if (anims == null || anims.entrySet().isEmpty()) {
            this.length = 1.0f;
            this.loop = true;
            return;
        }
        JsonObject anim = anims.entrySet().iterator().next().getValue().getAsJsonObject();
        this.length = anim.has("animation_length") ? Math.max(0.01f, anim.get("animation_length").getAsFloat()) : 1.0f;
        this.loop = !anim.has("loop") || anim.get("loop").getAsBoolean();

        JsonObject bones = anim.getAsJsonObject("bones");
        if (bones == null) return;

        for (Map.Entry<String, JsonElement> boneEntry : bones.entrySet()) {
            String boneName = boneEntry.getKey();
            JsonObject boneObj = boneEntry.getValue().getAsJsonObject();
            Map<String, TreeMap<Float, float[]>> propMap = new HashMap<>();

            for (String prop : new String[]{"rotation", "position", "scale"}) {
                if (!boneObj.has(prop)) continue;
                TreeMap<Float, float[]> frames = new TreeMap<>();
                JsonElement propEl = boneObj.get(prop);

                if (propEl.isJsonArray()) {
                    frames.put(0.0f, readVec3(propEl.getAsJsonArray()));
                } else if (propEl.isJsonObject()) {
                    for (Map.Entry<String, JsonElement> kf : propEl.getAsJsonObject().entrySet()) {
                        try {
                            float t = Float.parseFloat(kf.getKey());
                            JsonElement valEl = kf.getValue();
                            if (valEl.isJsonArray()) {
                                frames.put(t, readVec3(valEl.getAsJsonArray()));
                            } else if (valEl.isJsonObject() && valEl.getAsJsonObject().has("post")) {
                                JsonElement post = valEl.getAsJsonObject().get("post");
                                if (post.isJsonArray()) {
                                    frames.put(t, readVec3(post.getAsJsonArray()));
                                }
                            }
                        } catch (NumberFormatException ignored) {
                        }
                    }
                }
                if (!frames.isEmpty()) {
                    propMap.put(prop, frames);
                }
            }
            if (!propMap.isEmpty()) {
                tracks.put(boneName, propMap);
            }
        }
    }

    private static float[] readVec3(JsonArray arr) {
        return new float[]{
                arr.size() > 0 ? arr.get(0).getAsFloat() : 0.0f,
                arr.size() > 1 ? arr.get(1).getAsFloat() : 0.0f,
                arr.size() > 2 ? arr.get(2).getAsFloat() : 0.0f
        };
    }

    public float[] sample(String boneName, String prop, float timeSec) {
        Map<String, TreeMap<Float, float[]>> propMap = tracks.get(boneName);
        if (propMap == null) return null;
        TreeMap<Float, float[]> frames = propMap.get(prop);
        if (frames == null || frames.isEmpty()) return null;

        float t = loop ? (timeSec % length) : Math.min(timeSec, length);
        Map.Entry<Float, float[]> floor = frames.floorEntry(t);
        Map.Entry<Float, float[]> ceil = frames.ceilingEntry(t);

        if (floor == null) return ceil.getValue();
        if (ceil == null || floor.getKey().equals(ceil.getKey())) return floor.getValue();

        float span = ceil.getKey() - floor.getKey();
        float alpha = span > 0.0f ? (t - floor.getKey()) / span : 0.0f;
        float[] a = floor.getValue();
        float[] b = ceil.getValue();
        return new float[]{
                a[0] + (b[0] - a[0]) * alpha,
                a[1] + (b[1] - a[1]) * alpha,
                a[2] + (b[2] - a[2]) * alpha
        };
    }
}
