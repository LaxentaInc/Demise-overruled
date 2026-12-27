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
            new Entry("smoke_particles", "Smoke Particles", Slot.AURA, "smoke_particles_fecaa2"),
            new Entry("angel_halo", "Angel Halo", Slot.HEAD, "angel_halo_7c4e9b"),
            new Entry("angel_wings", "Angel Wings", Slot.BODY, "angel_wings_4090ac"),
            new Entry("dark_matter_wings", "Dark Matter Wings", Slot.BODY, "dark_matter_wings_b1908d"),
            new Entry("demon_wings", "Demon Wings", Slot.BODY, "demon_wings_aeeeae"),
            new Entry("bone_wings", "Bone Wings", Slot.BODY, "bone_wings_e1fe03"),
            new Entry("clockwork_wings", "Clockwork Wings", Slot.BODY, "clockwork_wings_1db43e"),
            new Entry("thermal_wings", "Thermal Wings", Slot.BODY, "thermal_wings_7cead1"),
            new Entry("feathered_wings_1", "Feathered Wings I", Slot.BODY, "feathered_wings_2581c7"),
            new Entry("feathered_wings_2", "Feathered Wings II", Slot.BODY, "feathered_wings_21698d"),
            new Entry("feathered_wings_3", "Feathered Wings III", Slot.BODY, "feathered_wings_81b451"),
            new Entry("feathered_wings_4", "Feathered Wings IV", Slot.BODY, "feathered_wings_1cf300"),
            new Entry("feathered_wings_5", "Feathered Wings V", Slot.BODY, "feathered_wings_a32a98"),
            new Entry("axolotl_bucket_hat", "Axolotl Bucket Hat", Slot.HEAD, "axolotl_bucket_hat_779f92"),
            new Entry("crown", "Royal Crown", Slot.HEAD, "crown_0044e8"),
            new Entry("baby_crown", "Baby Crown", Slot.HEAD, "baby_crown_f6dd99"),
            new Entry("clockwork_hat", "Clockwork Hat", Slot.HEAD, "clockwork_hat_008e71"),
            new Entry("demon_horns", "Demon Horns", Slot.HEAD, "demon_horns_624085"),
            new Entry("daytn_headband", "Headband", Slot.HEAD, "daytn_headband_c4a6b9"),
            new Entry("cat_ears", "Cat Ears", Slot.HEAD, "cat_ears_a65b31"),
            new Entry("dog_ears", "Dog Ears", Slot.HEAD, "dog_ears_3361d8"),
            new Entry("bunny_ears_1", "Bunny Ears I", Slot.HEAD, "bunny_ears_0cb401"),
            new Entry("bunny_ears_2", "Bunny Ears II", Slot.HEAD, "bunny_ears_2e9248"),
            new Entry("bunny_ears_3", "Bunny Ears III", Slot.HEAD, "bunny_ears_690bb9"),
            new Entry("hair_bow_1", "Hair Bow I", Slot.HEAD, "small_hair_bow_fe9259"),
            new Entry("hair_bow_2", "Hair Bow II", Slot.HEAD, "small_hair_bow_16df1a"),
            new Entry("hair_bow_3", "Hair Bow III", Slot.HEAD, "small_hair_bow_9934c0"),
            new Entry("fox_tail", "Fox Tail", Slot.BODY, "fox_tail_ddd44e"),
            new Entry("cat_tail", "Cat Tail", Slot.BODY, "cat_tail_337e51"),
            new Entry("dog_tail", "Dog Tail", Slot.BODY, "dog_tail_a1077b"),
            new Entry("bunny_tail", "Bunny Tail", Slot.BODY, "bunny_tail_2a7b49"),
            new Entry("basic_backpack", "Backpack", Slot.BODY, "basic_backpack_ba5b60"),
            new Entry("basic_jetpack", "Jetpack", Slot.BODY, "basic_jetpack_6862da"),
            new Entry("basic_sword", "Back Sword", Slot.BODY, "basic_sword_f97ccd"),
            new Entry("light_sword", "Light Sword", Slot.BODY, "light_sword_820433"),
            new Entry("bone_shoulder", "Bone Shoulder", Slot.BODY, "bone_shoulder_armor_left_slim_04d0ff"),
            new Entry("basic_boots", "Boots", Slot.BODY, "basic_boots_b558fe"),
            new Entry("glove_1", "Glove I", Slot.BODY, "glove_7a4c69"),
            new Entry("glove_2", "Glove II", Slot.BODY, "glove_67317a"),
            new Entry("cloud_kitten_pet", "Cloud Kitten Pet", Slot.AURA, "cloud_kitten_pet_cloud_kitten_pet")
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
