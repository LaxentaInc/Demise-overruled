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
    private final BoolValue lookAtPlayer = new BoolValue("Look at player", true, this);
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
        // match realistic 1.8.9 knockback strength instead of launching across the room
        float yawRad = mc.thePlayer.rotationYaw * 0.017453292f;
        double hKb = mc.thePlayer.isSprinting() ? 0.36 : 0.28;
        dummy.motionX = -MathHelper.sin(yawRad) * hKb;
        dummy.motionY = dummy.onGround ? 0.34 : Math.max(dummy.motionY, 0.22);
        dummy.motionZ = MathHelper.cos(yawRad) * hKb;
        dummy.hurtTime = 10;
        dummy.maxHurtTime = 10;
        dummy.swingItem();
    }

    @EventTarget
    public void onTick(TickEvent e) {
        if (!isEnabled() || dummy == null || mc.theWorld == null || mc.thePlayer == null) {
            return;
        }

        // update lastTick and prev fields before moving so 144fps rendering interpolates smoothly
        dummy.prevPosX = dummy.lastTickPosX = dummy.posX;
        dummy.prevPosY = dummy.lastTickPosY = dummy.posY;
        dummy.prevPosZ = dummy.lastTickPosZ = dummy.posZ;
        dummy.prevRotationYaw = dummy.rotationYaw;
        dummy.prevRotationPitch = dummy.rotationPitch;
        dummy.prevRotationYawHead = dummy.rotationYawHead;

        if (dummy.hurtTime > 0) {
            dummy.hurtTime--;
        }

        if (lookAtPlayer.get()) {
            double dx = mc.thePlayer.posX - dummy.posX;
            double dy = (mc.thePlayer.posY + mc.thePlayer.getEyeHeight()) - (dummy.posY + dummy.getEyeHeight());
            double dz = mc.thePlayer.posZ - dummy.posZ;
            double horiz = Math.hypot(dx, dz);
            float targetYaw = (float) (Math.atan2(dz, dx) * 180.0 / Math.PI) - 90.0f;
            float targetPitch = (float) -(Math.atan2(dy, horiz) * 180.0 / Math.PI);

            float yawStep = MathHelper.clamp_float(MathHelper.wrapAngleTo180_float(targetYaw - dummy.rotationYaw), -20.0f, 20.0f);
            float pitchStep = MathHelper.clamp_float(targetPitch - dummy.rotationPitch, -15.0f, 15.0f);
            dummy.rotationYaw += yawStep;
            dummy.rotationYawHead = dummy.rotationYaw;
            dummy.renderYawOffset = dummy.rotationYaw;
            dummy.rotationPitch = MathHelper.clamp_float(dummy.rotationPitch + pitchStep, -90.0f, 90.0f);
        }

        dummy.moveEntity(dummy.motionX, dummy.motionY, dummy.motionZ);
        if (dummy.onGround) {
            dummy.motionX *= 0.55;
            dummy.motionZ *= 0.55;
            dummy.motionY = 0.0;
        } else {
            dummy.motionY = (dummy.motionY - 0.08) * 0.98;
            dummy.motionX *= 0.91;
            dummy.motionZ *= 0.91;
        }
        dummy.onUpdate();
    }

    private void spawnDummy() {
        removeDummy();
        GameProfile profile = new GameProfile(UUID.randomUUID(), "TestDummy");
        dummy = new EntityOtherPlayerMP(mc.theWorld, profile);
        dummy.copyLocationAndAnglesFrom(mc.thePlayer);
        dummy.prevPosX = dummy.lastTickPosX = dummy.posX;
        dummy.prevPosY = dummy.lastTickPosY = dummy.posY;
        dummy.prevPosZ = dummy.lastTickPosZ = dummy.posZ;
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
