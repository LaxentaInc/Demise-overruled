package wtf.demise.features.modules.impl.combat;

import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemAxe;
import net.minecraft.item.ItemStack;
import net.minecraft.item.ItemSword;
import net.minecraft.util.MathHelper;
import net.minecraft.util.Vec3;
import org.lwjgl.opengl.GL11;
import org.lwjglx.input.Mouse;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.player.UpdateEvent;
import wtf.demise.events.impl.render.Render3DEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.modules.impl.legit.CornerTrap;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.SliderValue;
import wtf.demise.utils.math.TimerUtils;
import wtf.demise.utils.player.PlayerUtils;
import wtf.demise.utils.player.rotation.RotationUtils;

import java.util.concurrent.ThreadLocalRandom;

@ModuleInfo(name = "Aimbot", description = "Smoothly tracks into a body triangle zone with free reign inside.")
public class Aimbot extends Module {
    private final SliderValue range = new SliderValue("Range", 4.5f, 3.0f, 6.0f, 0.1f, this);
    private final SliderValue fov = new SliderValue("FOV", 110.0f, 30.0f, 180.0f, 5.0f, this);
    private final SliderValue speed = new SliderValue("Track speed", 0.45f, 0.15f, 1.0f, 0.05f, this);
    private final SliderValue zoneScale = new SliderValue("Triangle scale", 0.85f, 0.40f, 1.20f, 0.05f, this);
    private final BoolValue onlyOnClick = new BoolValue("Only on click", false, this);
    private final BoolValue weaponOnly = new BoolValue("Weapon only", true, this);
    private final BoolValue showTriangle = new BoolValue("Show triangle", true, this);

    private final TimerUtils clickTimer = new TimerUtils();
    private EntityLivingBase target = null;
    private boolean insideZone = false;

    @Override
    public void onDisable() {
        target = null;
        insideZone = false;
    }

    @EventTarget
    public void onUpdate(UpdateEvent e) {
        CornerTrap ct = getModule(CornerTrap.class);
        if (ct != null && ct.isTrapping()) {
            target = null;
            return;
        }

        if (mc.thePlayer == null || mc.theWorld == null || mc.currentScreen != null) {
            target = null;
            return;
        }

        if (weaponOnly.get() && !isHoldingWeapon()) {
            target = null;
            return;
        }

        if (Mouse.isButtonDown(0)) {
            clickTimer.reset();
        }
        if (onlyOnClick.get() && clickTimer.hasTimeElapsed(350L)) {
            target = null;
            return;
        }

        target = findTarget();
        if (target == null) {
            insideZone = false;
            setTag("Idle");
            return;
        }

        float pt = mc.timer.renderPartialTicks;
        Vec3[] tri = buildBodyTriangle(target, pt);

        // project all three triangle vertices into (yaw, pitch) relative to player's current yaw
        float curYaw = mc.thePlayer.rotationYaw;
        float curPitch = mc.thePlayer.rotationPitch;

        float[] rTop = RotationUtils.getRotations(tri[0].xCoord, tri[0].yCoord, tri[0].zCoord);
        float[] rLeft = RotationUtils.getRotations(tri[1].xCoord, tri[1].yCoord, tri[1].zCoord);
        float[] rRight = RotationUtils.getRotations(tri[2].xCoord, tri[2].yCoord, tri[2].zCoord);

        double ax = MathHelper.wrapAngleTo180_float(rTop[0] - curYaw);
        double ay = rTop[1] - curPitch;
        double bx = MathHelper.wrapAngleTo180_float(rLeft[0] - curYaw);
        double by = rLeft[1] - curPitch;
        double cx = MathHelper.wrapAngleTo180_float(rRight[0] - curYaw);
        double cy = rRight[1] - curPitch;

        // current crosshair is at (0, 0) in relative angular space
        if (pointInTriangle(0.0, 0.0, ax, ay, bx, by, cx, cy)) {
            insideZone = true;
            setTag("Free");
            return;
        }

        insideZone = false;
        setTag("Track");

        // find closest point on the triangle boundary so we enter smoothly without snapping to center
        double[] closest = closestPointOnTriangle(0.0, 0.0, ax, ay, bx, by, cx, cy);
        double dYaw = closest[0];
        double dPitch = closest[1];

        // decisive smooth tracking that scales with angular distance, plus tiny natural micro-variance
        double distDeg = Math.hypot(dYaw, dPitch);
        double factor = MathHelper.clamp_double(speed.get() * (distDeg > 18.0 ? 1.15 : 1.0), 0.12, 0.95);
        double jitter = ThreadLocalRandom.current().nextDouble(0.94, 1.06);

        float stepYaw = (float) (dYaw * factor * jitter);
        float stepPitch = (float) (dPitch * factor * jitter);

        applyGcdRotation(curYaw + stepYaw, curPitch + stepPitch);
    }

    @EventTarget
    public void onRender3D(Render3DEvent e) {
        if (!showTriangle.get() || target == null || mc.thePlayer == null || mc.theWorld == null) {
            return;
        }
        Vec3[] tri = buildBodyTriangle(target, e.partialTicks());
        double vx = mc.getRenderManager().viewerPosX;
        double vy = mc.getRenderManager().viewerPosY;
        double vz = mc.getRenderManager().viewerPosZ;

        GlStateManager.pushMatrix();
        GlStateManager.disableTexture2D();
        GlStateManager.enableBlend();
        GlStateManager.disableDepth();
        GlStateManager.disableLighting();
        GL11.glLineWidth(2.0f);

        if (insideZone) {
            GlStateManager.color(0.30f, 0.95f, 0.45f, 0.90f);
        } else {
            GlStateManager.color(0.95f, 0.35f, 0.35f, 0.90f);
        }

        GL11.glBegin(GL11.GL_LINE_LOOP);
        GL11.glVertex3d(tri[0].xCoord - vx, tri[0].yCoord - vy, tri[0].zCoord - vz);
        GL11.glVertex3d(tri[1].xCoord - vx, tri[1].yCoord - vy, tri[1].zCoord - vz);
        GL11.glVertex3d(tri[2].xCoord - vx, tri[2].yCoord - vy, tri[2].zCoord - vz);
        GL11.glEnd();

        GlStateManager.color(1.0f, 1.0f, 1.0f, 1.0f);
        GlStateManager.enableDepth();
        GlStateManager.disableBlend();
        GlStateManager.enableTexture2D();
        GlStateManager.popMatrix();
    }

    private Vec3[] buildBodyTriangle(EntityLivingBase entity, float pt) {
        double tx = entity.lastTickPosX + (entity.posX - entity.lastTickPosX) * pt;
        double ty = entity.lastTickPosY + (entity.posY - entity.lastTickPosY) * pt;
        double tz = entity.lastTickPosZ + (entity.posZ - entity.lastTickPosZ) * pt;

        // orient base of the triangle perpendicular to the line of sight from player to target
        double dx = tx - mc.thePlayer.posX;
        double dz = tz - mc.thePlayer.posZ;
        double horiz = Math.max(0.001, Math.hypot(dx, dz));
        double rightX = -dz / horiz;
        double rightZ = dx / horiz;

        double halfW = entity.width * 0.45 * zoneScale.get();
        double topY = ty + entity.height * 0.88;
        double baseY = ty + entity.height * (0.88 - 0.54 * zoneScale.get());

        Vec3 top = new Vec3(tx, topY, tz);
        Vec3 left = new Vec3(tx - rightX * halfW, baseY, tz - rightZ * halfW);
        Vec3 right = new Vec3(tx + rightX * halfW, baseY, tz + rightZ * halfW);
        return new Vec3[]{top, left, right};
    }

    private EntityLivingBase findTarget() {
        AntiBot antiBot = getModule(AntiBot.class);
        EntityLivingBase best = null;
        double bestScore = Double.MAX_VALUE;

        for (EntityPlayer p : mc.theWorld.playerEntities) {
            if (p == null || p == mc.thePlayer || p.isDead || p.getHealth() <= 0.0f) {
                continue;
            }
            if (antiBot != null && antiBot.isEnabled() && antiBot.isBot(p)) {
                continue;
            }
            double dist = PlayerUtils.getDistanceToEntityBox(p);
            if (dist > range.get()) {
                continue;
            }
            float[] rot = RotationUtils.getRotations(p.posX, p.posY + p.height * 0.65, p.posZ);
            double fovDiff = Math.abs(MathHelper.wrapAngleTo180_float(rot[0] - mc.thePlayer.rotationYaw));
            if (fovDiff > fov.get() * 0.5) {
                continue;
            }
            double score = fovDiff + dist * 6.0;
            if (score < bestScore) {
                bestScore = score;
                best = p;
            }
        }
        return best;
    }

    private boolean isHoldingWeapon() {
        ItemStack held = mc.thePlayer.getHeldItem();
        return held != null && (held.getItem() instanceof ItemSword || held.getItem() instanceof ItemAxe);
    }

    // quantize rotation deltas to valid minecraft mouse gcd steps
    private void applyGcdRotation(float targetYaw, float targetPitch) {
        float f = mc.gameSettings.mouseSensitivity * 0.6f + 0.2f;
        float gcd = f * f * f * 1.2f;

        float dYaw = MathHelper.wrapAngleTo180_float(targetYaw - mc.thePlayer.rotationYaw);
        float dPitch = targetPitch - mc.thePlayer.rotationPitch;

        float fixedYaw = mc.thePlayer.rotationYaw + Math.round(dYaw / gcd) * gcd;
        float fixedPitch = MathHelper.clamp_float(mc.thePlayer.rotationPitch + Math.round(dPitch / gcd) * gcd, -90.0f, 90.0f);

        mc.thePlayer.rotationYaw = fixedYaw;
        mc.thePlayer.rotationPitch = fixedPitch;
    }

    private static boolean pointInTriangle(double px, double py,
                                           double ax, double ay,
                                           double bx, double by,
                                           double cx, double cy) {
        double d1 = cross(px, py, ax, ay, bx, by);
        double d2 = cross(px, py, bx, by, cx, cy);
        double d3 = cross(px, py, cx, cy, ax, ay);
        boolean hasNeg = (d1 < 0) || (d2 < 0) || (d3 < 0);
        boolean hasPos = (d1 > 0) || (d2 > 0) || (d3 > 0);
        return !(hasNeg && hasPos);
    }

    private static double cross(double px, double py, double x1, double y1, double x2, double y2) {
        return (px - x2) * (y1 - y2) - (x1 - x2) * (py - y2);
    }

    private static double[] closestPointOnTriangle(double px, double py,
                                                   double ax, double ay,
                                                   double bx, double by,
                                                   double cx, double cy) {
        double[] p1 = closestPointOnSegment(px, py, ax, ay, bx, by);
        double[] p2 = closestPointOnSegment(px, py, bx, by, cx, cy);
        double[] p3 = closestPointOnSegment(px, py, cx, cy, ax, ay);

        double d1 = p1[0] * p1[0] + p1[1] * p1[1];
        double d2 = p2[0] * p2[0] + p2[1] * p2[1];
        double d3 = p3[0] * p3[0] + p3[1] * p3[1];

        if (d1 <= d2 && d1 <= d3) return p1;
        return d2 <= d3 ? p2 : p3;
    }

    private static double[] closestPointOnSegment(double px, double py,
                                                  double x1, double y1,
                                                  double x2, double y2) {
        double vx = x2 - x1;
        double vy = y2 - y1;
        double lenSq = vx * vx + vy * vy;
        if (lenSq < 1e-8) {
            return new double[]{x1, y1};
        }
        double t = MathHelper.clamp_double(((px - x1) * vx + (py - y1) * vy) / lenSq, 0.0, 1.0);
        return new double[]{x1 + t * vx, y1 + t * vy};
    }
}
