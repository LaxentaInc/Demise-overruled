package wtf.demise.features.modules.impl.visual;

import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.ColorValue;
import wtf.demise.features.values.impl.ModeValue;

import java.awt.*;

@ModuleInfo(name = "Cape", description = "Renders a cape on your player.")
public class Cape extends Module {
    public final ModeValue capeMode = new ModeValue("Cape mode", new String[]{"Default", "Normal", "Cosmetics", "Minecraft", "Rise", "What the fuck."}, "Normal", this);
    public final ModeValue cosmeticsMode = new ModeValue("Cosmetics cape",
            new String[]{
                    "winterfest_aurora",
                    "winterfest_christmas_spirit",
                    "winterfest_frozen_grizzly",
                    "aurora",
                    "common",
                    "copper",
                    "grizzly",
                    "hero",
                    "home",
                    "menace",
                    "mojang_office",
                    "pan",
                    "snow_golem",
                    "twisted",
                    "yearn",
                    "db",
                    "snowman",
                    "spade",
                    "oxeye",
                    "christmas_2010",
                    "millionth",
                    "new_years_2011",
                    "cape_abyssal_void",
                    "cape_azure_mascot",
                    "cape_blossom_crystal",
                    "cape_blue_axolotl",
                    "cape_charcoal_emblem",
                    "cape_cloud_crest",
                    "cape_clownfish",
                    "cape_cosmic_nebula",
                    "cape_cream_bunny",
                    "cape_crimson_hoodie",
                    "cape_crimson_ribbon",
                    "cape_frost_crystal",
                    "cape_glacier_ice",
                    "cape_cyber_pulse",
                    "cape_molten_core",
                    "cape_monochrome_tulip",
                    "cape_notebook_paper",
                    "cape_peach_fox",
                    "cape_pink_visor",
                    "cape_rainbow_stripes",
                    "cape_secret_agent",
                    "cape_rose_kitty",
                    "cape_sapphire_crest",
                    "cape_shadow_kitty",
                    "cape_solar_crystal",
                    "cape_solar_flame",
                    "cape_starry_night"
            }, "winterfest_aurora", this, () -> capeMode.is("Cosmetics"));
    public final ModeValue riseMode = new ModeValue("Rise cape mode", new String[]{"Normal", "Red", "Green", "Blue", "Dogshit"}, "Normal", this, () -> capeMode.is("Rise"));
    public final ModeValue mcMode = new ModeValue("Minecraft cape mode",
            new String[]{
                    "15thAnniversary",
                    "Birthday",
                    "CherryBlossom",
                    "Cobalt",
                    "dB",
                    "Followers",
                    "MCC15Year",
                    "MillionthCustomer",
                    "MineCon2011",
                    "MineCon2012",
                    "MineCon2013",
                    "MineCon2015",
                    "MineCon2016",
                    "MinecraftExperience",
                    "Mojang",
                    "MojangClassic",
                    "MojangOffice",
                    "MojangStudios",
                    "MojiraMod",
                    "Prismarine",
                    "RealmsMapMaker",
                    "Scrolls",
                    "Snowman",
                    "Spade",
                    "test",
                    "Translator",
                    "TranslatorCN",
                    "TranslatorJP",
                    "Turtle",
                    "Valentine",
                    "Vanilla"
            }, "Mojang", this, () -> capeMode.is("Minecraft"));

    public final BoolValue enchanted = new BoolValue("Enchanted", false, this, () -> capeMode.is("Normal"));
    public final BoolValue clothPhysics = new BoolValue("Cloth physics", true, this);
    public final BoolValue alternativePhysics = new BoolValue("Alternative cape physics", false, this);
    public final BoolValue tint = new BoolValue("Cape tint", false, this);
    public final ColorValue color = new ColorValue("Tint color", Color.white, this, tint::get);
}
