package wtf.demise.gui.click;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.util.ResourceLocation;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleCategory;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.HashMap;
import java.util.Map;

// lazily loads matching rift icons or rasterizes crisp vector icons per module
public final class ModuleIcons {
    private static final String RIFT_ICON_DIR = "C:/Users/MY-PC/Documents/Rift/assets/icons";
    private static final Map<String, ResourceLocation> CACHE = new HashMap<>();
    private static final Map<String, String> RIFT_MAP = new HashMap<>();

    static {
        RIFT_MAP.put("animations", "old-animations-48.png");
        RIFT_MAP.put("atmosphere", "custom-sky-48.png");
        RIFT_MAP.put("blockoverlay", "block-outline-48.png");
        RIFT_MAP.put("freelook", "freelook-48.png");
        RIFT_MAP.put("fullbright", "fullbright-48.png");
        RIFT_MAP.put("hitbox", "hitbox-48.png");
        RIFT_MAP.put("itemphysics", "item-physics-48.png");
        RIFT_MAP.put("motionblur", "motion-blur-48.png");
        RIFT_MAP.put("nametags", "nametag-48.png");
        RIFT_MAP.put("nohurtcam", "hurt-cam-48.png");
        RIFT_MAP.put("pingspoof", "ping-48.png");
        RIFT_MAP.put("playeresp", "paper-doll-48.png");
        RIFT_MAP.put("renderprofiler", "fps-48.png");
        RIFT_MAP.put("sneak", "toggle-sneak-48.png");
        RIFT_MAP.put("speed", "speedometer-48.png");
        RIFT_MAP.put("sprint", "toggle-sprint-48.png");
        RIFT_MAP.put("targethud", "health-indicator-48.png");
        RIFT_MAP.put("timer", "stopwatch-48.png");
    }

    private ModuleIcons() {
    }

    public static ResourceLocation get(Module module, ModuleCategory category) {
        String key = module.getName().toLowerCase().replace(" ", "");
        return CACHE.computeIfAbsent(key, k -> createIcon(k, category));
    }

    private static ResourceLocation createIcon(String key, ModuleCategory category) {
        BufferedImage riftImg = tryLoadRiftIcon(key);
        if (riftImg != null) {
            return Minecraft.getMinecraft().getTextureManager()
                    .getDynamicTextureLocation("demise_mod_" + key, new DynamicTexture(riftImg));
        }
        return rasterizeVector(key, category);
    }

    private static BufferedImage tryLoadRiftIcon(String key) {
        String filename = RIFT_MAP.get(key);
        if (filename == null) {
            return null;
        }
        File file = new File(RIFT_ICON_DIR, filename);
        if (!file.exists()) {
            return null;
        }
        try {
            BufferedImage src = ImageIO.read(file);
            if (src == null) {
                return null;
            }
            // normalize rgb to pure white while keeping alpha so drawImage tinting works cleanly
            int w = src.getWidth();
            int h = src.getHeight();
            BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int argb = src.getRGB(x, y);
                    int alpha = (argb >>> 24) & 0xFF;
                    out.setRGB(x, y, (alpha << 24) | 0x00FFFFFF);
                }
            }
            return out;
        } catch (Exception ignored) {
            return null;
        }
    }

    private static ResourceLocation rasterizeVector(String key, ModuleCategory category) {
        int size = 64;
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);

        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(4.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));

        int style = pickStyle(key, category);
        switch (style) {
            case 0 -> {
                // crossed sword blade
                g.drawLine(14, 50, 50, 14);
                g.drawLine(40, 14, 50, 14);
                g.drawLine(50, 14, 50, 24);
                g.drawLine(18, 36, 28, 46);
            }
            case 1 -> {
                // target crosshair
                g.draw(new Ellipse2D.Double(14, 14, 36, 36));
                g.drawLine(32, 8, 32, 20);
                g.drawLine(32, 44, 32, 56);
                g.drawLine(8, 32, 20, 32);
                g.drawLine(44, 32, 56, 32);
            }
            case 2 -> {
                // shield crest
                Path2D p = new Path2D.Double();
                p.moveTo(32, 10);
                p.lineTo(50, 18);
                p.lineTo(46, 38);
                p.lineTo(32, 54);
                p.lineTo(18, 38);
                p.lineTo(14, 18);
                p.closePath();
                g.draw(p);
            }
            case 3 -> {
                // fast forward chevron
                Path2D p = new Path2D.Double();
                p.moveTo(14, 18);
                p.lineTo(30, 32);
                p.lineTo(14, 46);
                p.moveTo(34, 18);
                p.lineTo(50, 32);
                p.lineTo(34, 46);
                g.draw(p);
            }
            case 4 -> {
                // upward wing / jump arc
                Path2D p = new Path2D.Double();
                p.moveTo(12, 46);
                p.quadTo(26, 12, 52, 22);
                p.moveTo(18, 50);
                p.quadTo(32, 26, 50, 34);
                g.draw(p);
            }
            case 5 -> {
                // isometric block / scaffold cube
                Path2D p = new Path2D.Double();
                p.moveTo(32, 10);
                p.lineTo(52, 21);
                p.lineTo(52, 43);
                p.lineTo(32, 54);
                p.lineTo(12, 43);
                p.lineTo(12, 21);
                p.closePath();
                g.draw(p);
                g.drawLine(32, 32, 32, 54);
                g.drawLine(32, 32, 52, 21);
                g.drawLine(32, 32, 12, 21);
            }
            case 6 -> {
                // eye / visual outline
                Path2D p = new Path2D.Double();
                p.moveTo(10, 32);
                p.curveTo(20, 16, 44, 16, 54, 32);
                p.curveTo(44, 48, 20, 48, 10, 32);
                p.closePath();
                g.draw(p);
                g.drawOval(26, 26, 12, 12);
            }
            case 7 -> {
                // lightning bolt
                Path2D p = new Path2D.Double();
                p.moveTo(36, 10);
                p.lineTo(18, 34);
                p.lineTo(32, 34);
                p.lineTo(28, 54);
                p.lineTo(46, 28);
                p.lineTo(32, 28);
                p.closePath();
                g.draw(p);
            }
            case 8 -> {
                // compass diamond
                g.draw(new Ellipse2D.Double(12, 12, 40, 40));
                Path2D p = new Path2D.Double();
                p.moveTo(38, 22);
                p.lineTo(28, 28);
                p.lineTo(26, 42);
                p.lineTo(36, 36);
                p.closePath();
                g.draw(p);
            }
            case 9 -> {
                // waveform pulse
                Path2D p = new Path2D.Double();
                p.moveTo(10, 34);
                p.lineTo(20, 34);
                p.lineTo(27, 16);
                p.lineTo(37, 48);
                p.lineTo(44, 34);
                p.lineTo(54, 34);
                g.draw(p);
            }
            case 10 -> {
                // sparkle star
                Path2D p = new Path2D.Double();
                p.moveTo(32, 10);
                p.quadTo(32, 32, 54, 32);
                p.quadTo(32, 32, 32, 54);
                p.quadTo(32, 32, 10, 32);
                p.quadTo(32, 32, 32, 10);
                p.closePath();
                g.draw(p);
            }
            default -> {
                // minimal slider / utility badge
                g.drawRoundRect(12, 14, 40, 36, 10, 10);
                g.drawLine(22, 26, 42, 26);
                g.drawLine(22, 38, 36, 38);
            }
        }

        g.dispose();
        return Minecraft.getMinecraft().getTextureManager()
                .getDynamicTextureLocation("demise_mod_" + key, new DynamicTexture(img));
    }

    private static int pickStyle(String key, ModuleCategory category) {
        if (key.contains("scaffold") || key.contains("bridge") || key.contains("block") || key.contains("bed")) return 5;
        if (key.contains("aim") || key.contains("reach") || key.contains("bow") || key.contains("aura")) return 1;
        if (key.contains("esp") || key.contains("visual") || key.contains("hud") || key.contains("cam")) return 6;
        if (key.contains("fly") || key.contains("jump") || key.contains("step") || key.contains("void")) return 4;
        if (key.contains("speed") || key.contains("strafe") || key.contains("sprint") || key.contains("walk")) return 3;
        if (key.contains("lag") || key.contains("blink") || key.contains("ping") || key.contains("recorder")) return 9;
        if (key.contains("disabler") || key.contains("flag") || key.contains("crash") || key.contains("regen")) return 7;
        if (key.contains("anti") || key.contains("velocity") || key.contains("safe") || key.contains("heal")) return 2;

        int hash = Math.abs(key.hashCode());
        if (category == ModuleCategory.Combat) return hash % 3;
        if (category == ModuleCategory.Legit) return (hash % 3) + 1;
        if (category == ModuleCategory.Movement) return (hash % 3) + 3;
        if (category == ModuleCategory.Visual) return (hash % 3) + 6;
        return 7 + (hash % 5);
    }
}
