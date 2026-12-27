package wtf.demise.features.modules.impl.visual;

import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.utils.render.bedrock.BedrockCosmeticsManager;

import java.util.LinkedHashMap;
import java.util.Map;

@ModuleInfo(name = "3D Cosmetics", description = "Animated 3D Bedrock hats, wings, scarves, and pets.")
public class Cosmetics3D extends Module {
    public final Map<String, BoolValue> toggles = new LinkedHashMap<>();

    public Cosmetics3D() {
        for (BedrockCosmeticsManager.Entry entry : BedrockCosmeticsManager.ENTRIES) {
            toggles.put(entry.id, new BoolValue(entry.displayName, false, this));
        }
        setDefaultEnabled();
    }

    public boolean isCosmeticEnabled(String id) {
        BoolValue val = toggles.get(id);
        return val != null && val.get();
    }

    public void toggleCosmetic(String id) {
        BoolValue val = toggles.get(id);
        if (val != null) {
            val.toggle();
        }
    }
}
