package wtf.demise.features.modules.impl.misc;

import com.mojang.authlib.GameProfile;
import net.minecraft.client.entity.EntityOtherPlayerMP;
import net.minecraft.util.MathHelper;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.misc.TickEvent;
import wtf.demise.events.impl.misc.WorldChangeEvent;
import wtf.demise.events.impl.player.AttackEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.values.impl.BoolValue;

import java.util.UUID;

@ModuleInfo(name = "FakePlayer", description = "Spawns a client-side dummy player for safe offline testing.")
public class FakePlayer extends Module {
    private static final int ENTITY_ID = -4242;

    private final BoolValue takeKnockback = new BoolValue("Take knockback", true, this);
    private EntityOtherPlayerMP dummy = null;

    @Override
    public void onEnable() {
        if (mc.thePlayer == null || mc.theWorld == null) {
            toggle();
            return;
        }
        spawnDummy();
    }

    @Override
    public void onDisable() {
        removeDummy();
    }

    @EventTarget
    public void onWorldChange(WorldChangeEvent e) {
        removeDummy();
        if (isEnabled()) {
            setEnabled(false);
        }
    }

    @EventTarget
    public void onAttack(AttackEvent e) {
        if (!isEnabled() || dummy == null || e.getTargetEntity() != dummy || !takeKnockback.get()) {
            return;
        }
        // simulate simple 1.8 knockback on the local dummy so wall/corner trapping can be tested offline
        float yawRad = mc.thePlayer.rotationYaw * 0.017453292f;
        dummy.motionX = -MathHelper.sin(yawRad) * 0.42;
        dummy.motionY = 0.36;
        dummy.motionZ = MathHelper.cos(yawRad) * 0.42;
        dummy.hurtTime = 10;
        dummy.maxHurtTime = 10;
    }

    @EventTarget
    public void onTick(TickEvent e) {
        if (!isEnabled() || dummy == null || mc.theWorld == null) {
            return;
        }
        if (dummy.hurtTime > 0) {
            dummy.hurtTime--;
        }
        // apply gravity, friction, and world collision so the dummy actually hits walls and lands on ground
        dummy.moveEntity(dummy.motionX, dummy.motionY, dummy.motionZ);
        if (dummy.onGround) {
            dummy.motionX *= 0.6;
            dummy.motionZ *= 0.6;
            dummy.motionY = 0.0;
        } else {
            dummy.motionY = (dummy.motionY - 0.08) * 0.98;
            dummy.motionX *= 0.91;
            dummy.motionZ *= 0.91;
        }
    }

    private void spawnDummy() {
        removeDummy();
        GameProfile profile = new GameProfile(UUID.randomUUID(), "TestDummy");
        dummy = new EntityOtherPlayerMP(mc.theWorld, profile);
        dummy.copyLocationAndAnglesFrom(mc.thePlayer);
        dummy.rotationYawHead = mc.thePlayer.rotationYawHead;
        dummy.inventory.copyInventory(mc.thePlayer.inventory);
        mc.theWorld.addEntityToWorld(ENTITY_ID, dummy);
    }

    private void removeDummy() {
        if (dummy != null && mc.theWorld != null) {
            mc.theWorld.removeEntityFromWorld(ENTITY_ID);
        }
        dummy = null;
    }
}
