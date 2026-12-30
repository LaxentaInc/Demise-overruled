package wtf.demise.features.modules.impl.misc;

import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityArmorStand;
import net.minecraft.entity.player.EntityPlayer;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.misc.TickEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.SliderValue;

@ModuleInfo(name = "FPSBoost", description = "Reduces iGPU load via entity/tile-entity distance culling and shadow skipping.")
public class FPSBoost extends Module {
    private final BoolValue cullEntities = new BoolValue("Cull distant entities", true, this);
    private final SliderValue entityMaxDist = new SliderValue("Entity max dist", 44.0f, 16.0f, 96.0f, 4.0f, this, cullEntities::get);
    private final SliderValue playerMaxDist = new SliderValue("Player max dist", 48.0f, 20.0f, 96.0f, 4.0f, this, cullEntities::get);
    private final SliderValue armorStandMaxDist = new SliderValue("ArmorStand max dist", 24.0f, 8.0f, 64.0f, 4.0f, this, cullEntities::get);
    private final BoolValue cullTileEntities = new BoolValue("Cull distant tile entities", true, this);
    private final SliderValue tileEntityMaxDist = new SliderValue("TileEntity max dist", 36.0f, 12.0f, 64.0f, 4.0f, this, cullTileEntities::get);
    private final BoolValue noEntityShadows = new BoolValue("Skip entity shadows", true, this);

    // primitive fast-path flags read directly by minecraft renderers without map lookups
    public static volatile boolean active = false;
    public static volatile boolean skipShadows = true;
    public static volatile boolean entityCullEnabled = true;
    public static volatile double entityMaxDistSq = 44.0 * 44.0;
    public static volatile double playerMaxDistSq = 48.0 * 48.0;
    public static volatile double armorStandMaxDistSq = 24.0 * 24.0;
    public static volatile boolean tileCullEnabled = true;
    public static volatile double tileMaxDistSq = 36.0 * 36.0;

    public FPSBoost() {
        setDefaultEnabled();
    }

    @Override
    public void onEnable() {
        syncFlags();
        active = true;
    }

    @Override
    public void onDisable() {
        active = false;
    }

    @EventTarget
    public void onTick(TickEvent e) {
        syncFlags();
    }

    private void syncFlags() {
        entityCullEnabled = cullEntities.get();
        double ed = entityMaxDist.get();
        entityMaxDistSq = ed * ed;
        double pd = playerMaxDist.get();
        playerMaxDistSq = pd * pd;
        double ad = armorStandMaxDist.get();
        armorStandMaxDistSq = ad * ad;
        tileCullEnabled = cullTileEntities.get();
        double td = tileEntityMaxDist.get();
        tileMaxDistSq = td * td;
        skipShadows = noEntityShadows.get();
    }

    public static boolean shouldCullEntity(Entity entity, Entity viewer) {
        if (!active || !entityCullEnabled || entity == null || viewer == null || entity == viewer) {
            return false;
        }
        double limitSq;
        if (entity instanceof EntityPlayer) {
            limitSq = playerMaxDistSq;
        } else if (entity instanceof EntityArmorStand) {
            limitSq = armorStandMaxDistSq;
        } else {
            limitSq = entityMaxDistSq;
        }
        return entity.getDistanceSqToEntity(viewer) > limitSq;
    }
}
