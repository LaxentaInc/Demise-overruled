package wtf.demise.gui.click;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.util.ResourceLocation;

import java.awt.*;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.util.HashMap;
import java.util.Map;

// lazily rasterizes anti-aliased vector category icons into dynamic textures for editorial sidebar rendering
public final class CategoryIcons {
    private static final Map<String, ResourceLocation> CACHE = new HashMap<>();

    private CategoryIcons() {
    }

    public static ResourceLocation get(String categoryName) {
        String key = categoryName.toLowerCase();
        return CACHE.computeIfAbsent(key, CategoryIcons::rasterize);
    }

    private static ResourceLocation rasterize(String key) {
        int size = 64;
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);

        // render in pure white so RenderUtils.drawImage can tint dynamically per hover/active state
        g.setColor(Color.WHITE);
        g.setStroke(new BasicStroke(4.2f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));

        switch (key) {
            case "combat" -> {
                // diagonal sword blade + crossguard
                g.drawLine(14, 50, 50, 14);
                g.drawLine(40, 14, 50, 14);
                g.drawLine(50, 14, 50, 24);
                g.drawLine(16, 36, 28, 48);
                g.drawLine(12, 52, 18, 46);
            }
            case "legit" -> {
                // shield outline + inner check
                Path2D shield = new Path2D.Double();
                shield.moveTo(32, 10);
                shield.lineTo(52, 18);
                shield.lineTo(48, 38);
                shield.lineTo(32, 54);
                shield.lineTo(16, 38);
                shield.lineTo(12, 18);
                shield.closePath();
                g.draw(shield);
                g.drawLine(24, 32, 30, 38);
                g.drawLine(30, 38, 41, 26);
            }
            case "movement" -> {
                // sweeping wind/motion lines
                Path2D p = new Path2D.Double();
                p.moveTo(10, 24);
                p.curveTo(26, 24, 34, 14, 48, 18);
                p.moveTo(10, 34);
                p.lineTo(52, 34);
                p.moveTo(16, 44);
                p.curveTo(28, 44, 34, 50, 44, 46);
                g.draw(p);
            }
            case "player" -> {
                // minimalist head and shoulders silhouette
                g.drawOval(23, 12, 18, 18);
                Path2D shoulders = new Path2D.Double();
                shoulders.moveTo(14, 52);
                shoulders.curveTo(14, 38, 50, 38, 50, 52);
                g.draw(shoulders);
            }
            case "render" -> {
                // aperture eye outline + pupil
                Path2D eye = new Path2D.Double();
                eye.moveTo(10, 32);
                eye.curveTo(20, 16, 44, 16, 54, 32);
                eye.curveTo(44, 48, 20, 48, 10, 32);
                eye.closePath();
                g.draw(eye);
                g.drawOval(26, 26, 12, 12);
            }
            case "exploit" -> {
                // sharp lightning bolt
                Path2D bolt = new Path2D.Double();
                bolt.moveTo(36, 10);
                bolt.lineTo(16, 35);
                bolt.lineTo(31, 35);
                bolt.lineTo(27, 54);
                bolt.lineTo(48, 28);
                bolt.lineTo(33, 28);
                bolt.closePath();
                g.draw(bolt);
            }
            case "cosmetics" -> {
                // faceted gem / crown outline
                Path2D gem = new Path2D.Double();
                gem.moveTo(20, 14);
                gem.lineTo(44, 14);
                gem.lineTo(54, 28);
                gem.lineTo(32, 52);
                gem.lineTo(10, 28);
                gem.closePath();
                g.draw(gem);
                g.drawLine(10, 28, 54, 28);
            }
            case "misc" -> {
                // four-point editorial sparkle star
                Path2D star = new Path2D.Double();
                star.moveTo(32, 10);
                star.quadTo(32, 32, 54, 32);
                star.quadTo(32, 32, 32, 54);
                star.quadTo(32, 32, 10, 32);
                star.quadTo(32, 32, 32, 10);
                star.closePath();
                g.draw(star);
            }
            case "config" -> {
                // minimal horizontal slider controls
                g.drawLine(12, 22, 52, 22);
                g.drawOval(20, 17, 10, 10);
                g.drawLine(12, 42, 52, 42);
                g.drawOval(36, 37, 10, 10);
            }
            case "chevron_down" -> {
                // downward-pointing chevron indicating expandable module settings
                g.setStroke(new BasicStroke(6.0f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                Path2D chevron = new Path2D.Double();
                chevron.moveTo(14, 24);
                chevron.lineTo(32, 42);
                chevron.lineTo(50, 24);
                g.draw(chevron);
            }
            case "chevron_up" -> {
                // upward-pointing chevron when module settings are expanded
                g.setStroke(new BasicStroke(6.0f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
                Path2D chevron = new Path2D.Double();
                chevron.moveTo(14, 40);
                chevron.lineTo(32, 22);
                chevron.lineTo(50, 40);
                g.draw(chevron);
            }
            default -> g.drawOval(18, 18, 28, 28);
        }

        g.dispose();
        return Minecraft.getMinecraft().getTextureManager()
                .getDynamicTextureLocation("demise_cat_" + key, new DynamicTexture(img));
    }
}
