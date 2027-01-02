package wtf.demise.features.modules.impl.visual;

import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.ModeValue;
import wtf.demise.features.values.impl.TextValue;

@ModuleInfo(name = "CustomSkin", description = "What do you think this does?")
public class CustomSkin extends Module {
    public final BoolValue slimSkin = new BoolValue("Slim", true, this);
    public final BoolValue customUrl = new BoolValue("Custom URL", false, this);
    public final ModeValue skinMode = new ModeValue("Skin", new String[] {"laxenta", "onlyfwns", "kittomi", "male", "kissmas", "idkadude"}, "laxenta", this, () -> !customUrl.get());
    public final TextValue customSkinUrl = new TextValue("URL", "https://s.namemc.com/i/afd98273bb9a8b69.png", this, customUrl::get);

    public String getURL() {
        if (!customUrl.get()) {
            return switch (skinMode.get()) {
                case "laxenta" -> "https://s.namemc.com/i/dc30b41fdeade5fb.png";
                case "onlyfwns" -> "https://s.namemc.com/i/0f9488c80add1569.png";
                case "kittomi" -> "https://s.namemc.com/i/e41a83f8c213e83f.png";
                case "male" -> "https://s.namemc.com/i/770067195e33576f.png";
                case "kissmas" -> "https://s.namemc.com/i/73581fba4a4cc438.png";
                case "idkadude" -> "https://s.namemc.com/i/e3765ef02a77110f.png";
                default -> "";
            };
        } else {
            return customSkinUrl.get();
        }
    }
}