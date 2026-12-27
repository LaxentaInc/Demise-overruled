package wtf.demise.utils.render.bedrock;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.client.Minecraft;
import net.minecraft.util.ResourceLocation;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;

// registry and lazy cache for all bundled 3d animated bedrock cosmetics
public final class BedrockCosmeticsManager {
    public enum Slot {
        HEAD("HEAD"),
        BODY("BODY"),
        AURA("AURA");

        public final String tag;

        Slot(String tag) {
            this.tag = tag;
        }
    }

    public static final class Entry {
        public final String id;
        public final String displayName;
        public final Slot slot;
        public final String fileBase;
        public final ResourceLocation texture;

        Entry(String id, String displayName, Slot slot, String fileBase) {
            this.id = id;
            this.displayName = displayName;
            this.slot = slot;
            this.fileBase = fileBase;
            this.texture = new ResourceLocation("demise/cosmetics/models/" + fileBase + ".png");
        }
    }

    public static final List<Entry> ENTRIES = Collections.unmodifiableList(Arrays.asList(
            new Entry("frost_comet_wings", "Frost Comet Wings", Slot.BODY, "frost_comet_wings_frost_comet_wings"),
            new Entry("midnight_santa_hat", "Midnight Santa Hat", Slot.HEAD, "midnight_santa_hat_midnight_santa_hat"),
            new Entry("polar_star_crown", "Polar Star Crown", Slot.HEAD, "polar_star_crown_polar_star_crown"),
            new Entry("reindeer_antlers", "Reindeer Antlers", Slot.HEAD, "reindeer_antlers_reindeer_antlers"),
            new Entry("frost_halo", "Frost Halo", Slot.HEAD, "frost_halo_frost_halo"),
            new Entry("cozy_scarf", "Cozy Scarf", Slot.BODY, "cozy_scarf_cozy_scarf"),
            new Entry("festive_fir_backpack", "Festive Fir Pack", Slot.BODY, "festive_fir_backpack_festive_fir_backpack"),
            new Entry("christmas_lights", "Christmas Lights", Slot.BODY, "christmas_lights_christmas_lights"),
            new Entry("gift_box", "Gift Box", Slot.BODY, "gift_box_gift_box"),
            new Entry("snowball_pet", "Snowball Pet", Slot.AURA, "snowball_pet_snowball_pet"),
            new Entry("snowfall_aura", "Snowfall Aura", Slot.AURA, "snowfall_aura_snowfall_aura"),
            new Entry("cyber_rings_aura", "Cyber Rings Aura", Slot.AURA, "cyber_rings_aura_cyber_rings_aura"),
            new Entry("galaxy_orbit_aura", "Galaxy Orbit Aura", Slot.AURA, "galaxy_orbit_aura_galaxy_orbit_aura"),
            new Entry("rune_circle_aura", "Rune Circle Aura", Slot.AURA, "rune_circle_aura_rune_circle_aura"),
            new Entry("sakura_whirlwind_aura", "Sakura Whirlwind", Slot.AURA, "sakura_whirlwind_aura_sakura_whirlwind_aura"),
            new Entry("phoenix_flame_aura", "Phoenix Flame Aura", Slot.AURA, "phoenix_flame_aura_phoenix_flame_aura"),
            new Entry("storm_lightning_aura", "Storm Lightning", Slot.AURA, "storm_lightning_aura_storm_lightning_aura"),
            new Entry("crystals_aura", "Crystal Aura", Slot.AURA, "crystals_063029"),
            new Entry("heart_particles", "Heart Particles", Slot.AURA, "heart_particles_c76bee"),
            new Entry("basic_particles", "Sparkle Particles", Slot.AURA, "basic_particles_1bd9bb"),
            new Entry("smoke_particles", "Smoke Particles", Slot.AURA, "smoke_particles_fecaa2")
    ));

    private static final Map<String, BedrockModel> MODELS = new HashMap<>();
    private static final Map<String, BedrockAnimation> ANIMS = new HashMap<>();
    private static final Set<String> FAILED = new HashSet<>();

    private BedrockCosmeticsManager() {
    }

    public static BedrockModel getModel(Entry entry) {
        if (FAILED.contains(entry.id)) return null;
        return MODELS.computeIfAbsent(entry.id, k -> {
            try (InputStreamReader reader = new InputStreamReader(
                    Minecraft.getMinecraft().getResourceManager()
                            .getResource(new ResourceLocation("demise/cosmetics/models/" + entry.fileBase + ".geo.json"))
                            .getInputStream(), StandardCharsets.UTF_8)) {
                JsonObject obj = new JsonParser().parse(reader).getAsJsonObject();
                return new BedrockModel(obj);
            } catch (Exception e) {
                FAILED.add(entry.id);
                return null;
            }
        });
    }

    public static BedrockAnimation getAnimation(Entry entry) {
        if (FAILED.contains(entry.id)) return null;
        return ANIMS.computeIfAbsent(entry.id, k -> {
            try (InputStreamReader reader = new InputStreamReader(
                    Minecraft.getMinecraft().getResourceManager()
                            .getResource(new ResourceLocation("demise/cosmetics/models/" + entry.fileBase + ".animation.json"))
                            .getInputStream(), StandardCharsets.UTF_8)) {
                JsonObject obj = new JsonParser().parse(reader).getAsJsonObject();
                return new BedrockAnimation(obj);
            } catch (Exception e) {
                return null;
            }
        });
    }
}
