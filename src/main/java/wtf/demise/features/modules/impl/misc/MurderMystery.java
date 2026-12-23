package wtf.demise.features.modules.impl.misc;

import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.Tessellator;
import net.minecraft.client.renderer.WorldRenderer;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.entity.Entity;
import net.minecraft.entity.item.EntityArmorStand;
import net.minecraft.entity.item.EntityItem;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.Blocks;
import net.minecraft.init.Items;
import net.minecraft.item.*;
import net.minecraft.network.play.server.S02PacketChat;
import net.minecraft.network.play.server.S04PacketEntityEquipment;
import net.minecraft.util.AxisAlignedBB;
import net.minecraft.util.EnumChatFormatting;
import net.minecraft.util.MathHelper;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.Vec3;
import org.lwjgl.opengl.GL11;
import wtf.demise.Demise;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.misc.WorldChangeEvent;
import wtf.demise.events.impl.packet.PacketEvent;
import wtf.demise.events.impl.player.UpdateEvent;
import wtf.demise.events.impl.render.Render2DEvent;
import wtf.demise.events.impl.render.Render3DEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.SliderValue;
import wtf.demise.gui.font.Fonts;
import wtf.demise.gui.notification.NotificationType;
import wtf.demise.utils.misc.ChatUtils;
import wtf.demise.utils.render.RenderUtils;

import java.awt.*;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@ModuleInfo(name = "Murder Mystery", description = "Utilities for the MurderMystery gamemode.")
public class MurderMystery extends Module {

    private final BoolValue murdererFinder = new BoolValue("Murderer finder", true, this);
    private final BoolValue announceMurderer = new BoolValue("Announce murderer", false, this, murdererFinder::get);
    private final BoolValue detectiveFinder = new BoolValue("Detective finder", true, this);
    private final BoolValue esp = new BoolValue("ESP", true, this);
    private final BoolValue chams = new BoolValue("Wallhack skin", true, this);
    private final BoolValue headMarker = new BoolValue("Head marker", true, this);
    private final BoolValue tracers = new BoolValue("Tracers", true, this);
    public final BoolValue renderDroppedBow = new BoolValue("Render dropped bow", true, this);
    private final BoolValue goldESP = new BoolValue("Gold ESP", true, this);
    private final BoolValue bowAim = new BoolValue("Bow aim", true, this);
    private final SliderValue bowAimSpeed = new SliderValue("Bow aim speed", 720, 60, 900, 10, this, bowAim::get);
    private final BoolValue showNames = new BoolValue("Show names", true, this);
    private final BoolValue proximityAlert = new BoolValue("Proximity alert", true, this);
    private final BoolValue warnNearbyPlayers = new BoolValue("Warn nearby players", true, this, murdererFinder::get);
    private final BoolValue russianCallout = new BoolValue("Warn nearby players (Russian)", true, this, warnNearbyPlayers::get);
    private final BoolValue spanishCallout = new BoolValue("Warn nearby players (Spanish)", true, this, warnNearbyPlayers::get);
    private final BoolValue displayHUD = new BoolValue("Display HUD", true, this);

    private final SliderValue hudX = new SliderValue("HUD X", 78, 0, 850, 1, this, displayHUD::get);
    private final SliderValue hudY = new SliderValue("HUD Y", 98, 0, 525, 1, this, displayHUD::get);

    private EntityPlayer murderer;
    private UUID murdererUUID;
    private String murdererName;
    private EntityPlayer detective;
    private UUID detectiveUUID;
    private String detectiveName;
    private boolean detectiveDied = false;
    private long lastAimFrameMs = 0L;
    private int lastMurdererVelTick = -1;
    private int lastValidPingMs = 0;
    private double smoothMurdererVx = 0.0;
    private double smoothMurdererVy = 0.0;
    private double smoothMurdererVz = 0.0;
    private int murdererZeroTicks = 0;
    private static final int VEL_WINDOW = 6;
    private final double[] murdererHistX = new double[VEL_WINDOW];
    private final double[] murdererHistZ = new double[VEL_WINDOW];
    private int murdererHistCount = 0;
    private int murdererHistHead = 0;
    private long lastWarnChatMs = 0L;
    private String lastWarnTargetKey = "";
    private final Set<UUID> recentlyWarned = new HashSet<>();

    private ResourceLocation murdererMarkerTex;
    private ResourceLocation detectiveMarkerTex;

    // tactical color palette: subtle outline and ultra-light fill so distant player skins stay readable
    private static final Color COLOR_MURDERER = new Color(255, 59, 48, 135);
    private static final Color COLOR_MURDERER_FILL = new Color(255, 59, 48, 10);
    private static final Color COLOR_DETECTIVE = new Color(0, 122, 255, 135);
    private static final Color COLOR_DETECTIVE_FILL = new Color(0, 122, 255, 10);
    private static final Color COLOR_BOW = new Color(255, 204, 0, 240);
    private static final Color COLOR_BOW_FILL = new Color(255, 204, 0, 45);
    private static final Color COLOR_GOLD = new Color(255, 215, 0, 180);
    private static final Color COLOR_GOLD_FILL = new Color(255, 215, 0, 30);

    // set of non-standard cosmetic knife skins used on hypixel
    private final Set<Item> cosmeticKnives = new HashSet<>(Arrays.asList(
            Items.golden_carrot, Items.carrot, Items.carrot_on_a_stick, Items.bone,
            Items.fish, Items.cooked_fish, Items.blaze_rod, Items.pumpkin_pie,
            Items.name_tag, Items.apple, Items.feather, Items.cookie, Items.shears,
            Items.stick, Items.quartz, Items.cooked_beef, Items.netherbrick,
            Items.cooked_chicken, Items.boat, Items.book, Items.speckled_melon,
            Items.prismarine_shard, Items.prismarine_crystals, Items.coal, Items.flint,
            Items.bread, Items.leather, Items.lead, Item.getItemFromBlock(Blocks.sponge),
            Items.record_11, Items.record_13, Items.record_cat, Items.record_chirp,
            Items.record_far, Items.record_mall, Items.record_mellohi, Items.record_stal,
            Items.record_strad, Items.record_ward, Items.record_wait
    ));

    @Override
    public void onEnable() {
        resetGame();
    }

    @Override
    public void onDisable() {
        resetGame();
    }

    @EventTarget
    public void onWorldChange(WorldChangeEvent e) {
        resetGame();
    }

    private void resetGame() {
        murderer = null;
        murdererUUID = null;
        murdererName = null;
        detective = null;
        detectiveUUID = null;
        detectiveName = null;
        detectiveDied = false;
        lastMurdererVelTick = -1;
        smoothMurdererVx = 0.0;
        smoothMurdererVy = 0.0;
        smoothMurdererVz = 0.0;
        murdererZeroTicks = 0;
        murdererHistCount = 0;
        murdererHistHead = 0;
        lastWarnChatMs = 0L;
        lastWarnTargetKey = "";
        recentlyWarned.clear();
    }

    // exposes whether RendererLivingEntity should render this player's textured skin through walls
    public boolean shouldSeeThroughWalls(EntityPlayer player) {
        if (!isEnabled() || !chams.get() || player == null || player == mc.thePlayer) {
            return false;
        }
        return (murderer != null && player == murderer) || (detective != null && player == detective);
    }

    // exposes whether RendererLivingEntity should bypass scoreboard team nametag hiding
    public boolean shouldShowNames() {
        return isEnabled() && showNames.get();
    }

    // lazily rasterizes crisp vector role icons into dynamic textures so we don't need external png assets
    private ResourceLocation getRoleMarkerTexture(boolean isMurderer) {
        if (isMurderer) {
            if (murdererMarkerTex == null) {
                murdererMarkerTex = rasterizeMarkerTexture("demise_mm_murderer_mark", true);
            }
            return murdererMarkerTex;
        } else {
            if (detectiveMarkerTex == null) {
                detectiveMarkerTex = rasterizeMarkerTexture("demise_mm_detective_mark", false);
            }
            return detectiveMarkerTex;
        }
    }

    private ResourceLocation rasterizeMarkerTexture(String textureId, boolean isMurderer) {
        int size = 128;
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);

        if (isMurderer) {
            // red danger diamond + sharp exclamation/blade mark
            Path2D diamond = new Path2D.Double();
            diamond.moveTo(64, 8);
            diamond.lineTo(118, 64);
            diamond.lineTo(64, 120);
            diamond.lineTo(10, 64);
            diamond.closePath();

            g.setColor(new Color(20, 10, 12, 220));
            g.setStroke(new BasicStroke(10f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(diamond);

            g.setColor(new Color(255, 59, 48, 245));
            g.fill(diamond);

            g.setColor(new Color(255, 255, 255, 245));
            Path2D blade = new Path2D.Double();
            blade.moveTo(64, 30);
            blade.lineTo(72, 74);
            blade.lineTo(64, 80);
            blade.lineTo(56, 74);
            blade.closePath();
            g.fill(blade);
            g.fillOval(57, 86, 14, 14);
        } else {
            // blue shield badge mark for detective
            Path2D shield = new Path2D.Double();
            shield.moveTo(64, 10);
            shield.lineTo(112, 28);
            shield.lineTo(104, 78);
            shield.lineTo(64, 118);
            shield.lineTo(24, 78);
            shield.lineTo(16, 28);
            shield.closePath();

            g.setColor(new Color(10, 14, 24, 220));
            g.setStroke(new BasicStroke(10f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.draw(shield);

            g.setColor(new Color(0, 122, 255, 245));
            g.fill(shield);

            g.setColor(new Color(255, 255, 255, 245));
            g.setStroke(new BasicStroke(9f, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.drawLine(45, 64, 59, 78);
            g.drawLine(59, 78, 85, 48);
        }

        g.dispose();
        return mc.getTextureManager().getDynamicTextureLocation(textureId, new DynamicTexture(img));
    }

    private boolean isKnifeItem(ItemStack stack) {
        if (stack == null || stack.getItem() == null) {
            return false;
        }

        Item item = stack.getItem();

        // check standard weapons and tools: innocents can never carry any tools or melee weapons
        if (item instanceof ItemSword || item instanceof ItemAxe || item instanceof ItemPickaxe ||
            item instanceof ItemSpade || item instanceof ItemHoe) {
            return true;
        }

        // check known hypixel reskinned knife items
        return cosmeticKnives.contains(item);
    }

    private boolean isBowItem(ItemStack stack) {
        return stack != null && stack.getItem() instanceof ItemBow;
    }

    @EventTarget
    public void onPacket(PacketEvent e) {
        if (mc.theWorld == null || mc.thePlayer == null || e.getState() != PacketEvent.State.INCOMING) {
            return;
        }

        // intercept equipment packets over the network to identify roles regardless of visual render distance
        if (e.getPacket() instanceof S04PacketEntityEquipment equipment) {
            if (equipment.getEquipmentSlot() == 0 && equipment.getItemStack() != null) {
                Entity entity = mc.theWorld.getEntityByID(equipment.getEntityID());
                if (entity instanceof EntityPlayer player) {
                    processPlayerEquipment(player, equipment.getItemStack());
                }
            }
        }

        // listen for game event chat triggers to maintain accurate state when detectives drop bows or rounds end
        if (e.getPacket() instanceof S02PacketChat chatPacket) {
            String unformattedText = chatPacket.getChatComponent().getUnformattedText();

            if (unformattedText.contains("The Detective has been killed!")) {
                detective = null;
                detectiveUUID = null;
                detectiveDied = true;
                Demise.INSTANCE.getNotificationManager().post(NotificationType.INFO, "MurderMystery", "Detective killed! Dropped bow available!", 4);
            } else if (unformattedText.contains("The Murderer has been killed!") ||
                       unformattedText.contains("INNOCENTS WIN") ||
                       unformattedText.contains("MURDERER WINS") ||
                       unformattedText.contains("Game Over")) {
                resetGame();
            }
        }
    }

    @EventTarget
    public void onUpdate(UpdateEvent e) {
        if (mc.theWorld == null || mc.thePlayer == null) {
            return;
        }

        // re-bind or clear entity references when players leave and re-enter tracking range
        if (murderer != null && (murderer.isDead || !mc.theWorld.playerEntities.contains(murderer))) {
            murderer = null;
        }
        if (detective != null && (detective.isDead || !mc.theWorld.playerEntities.contains(detective))) {
            detective = null;
        }

        if (murderer == null && (murdererUUID != null || murdererName != null)) {
            for (EntityPlayer player : mc.theWorld.playerEntities) {
                if (player.isDead) {
                    continue;
                }
                boolean uuidMatch = murdererUUID != null && murdererUUID.equals(player.getUniqueID());
                boolean nameMatch = murdererName != null && murdererName.equalsIgnoreCase(cleanUsername(player.getName()));
                if (uuidMatch || nameMatch) {
                    murderer = player;
                    murdererUUID = player.getUniqueID();
                    break;
                }
            }
        }
        if (detective == null && (detectiveUUID != null || detectiveName != null)) {
            for (EntityPlayer player : mc.theWorld.playerEntities) {
                if (player.isDead) {
                    continue;
                }
                boolean uuidMatch = detectiveUUID != null && detectiveUUID.equals(player.getUniqueID());
                boolean nameMatch = detectiveName != null && detectiveName.equalsIgnoreCase(cleanUsername(player.getName()));
                if (uuidMatch || nameMatch) {
                    detective = player;
                    detectiveUUID = player.getUniqueID();
                    break;
                }
            }
        }

        // fallback per-tick inspection of visible entities in loaded world
        for (EntityPlayer player : mc.theWorld.playerEntities) {
            if (player.getHeldItem() != null) {
                processPlayerEquipment(player, player.getHeldItem());
            }
        }

        // warn other players in public chat when the murderer closes within 15m of them
        updateNearbyPlayerWarnings();
    }

    private void updateNearbyPlayerWarnings() {
        if (!warnNearbyPlayers.get() || murderer == null || murderer == mc.thePlayer
                || murderer.isDead || !mc.theWorld.playerEntities.contains(murderer)) {
            return;
        }

        // allow re-warning players once they escape >24m horizontally or move to another floor
        recentlyWarned.removeIf(uuid -> {
            for (EntityPlayer p : mc.theWorld.playerEntities) {
                if (uuid.equals(p.getUniqueID())) {
                    return p.isDead || p.getDistanceToEntity(murderer) > 24.0 || Math.abs(p.posY - murderer.posY) > 3.5;
                }
            }
            return true;
        });

        long now = System.currentTimeMillis();
        if (now - lastWarnChatMs < 6000L) {
            return;
        }

        // warn earlier at 18m with direct line of sight, keep wall-blocked warnings tighter at 10m
        EntityPlayer bestTarget = null;
        boolean bestHasLos = false;
        double bestDist = Double.MAX_VALUE;
        for (EntityPlayer p : mc.theWorld.playerEntities) {
            if (p == murderer || !isRealPlayer(p) || p.isInvisible()) {
                continue;
            }
            if (recentlyWarned.contains(p.getUniqueID())) {
                continue;
            }
            if (Math.abs(p.posY - murderer.posY) > 2.5) {
                continue;
            }
            double dist = p.getDistanceToEntity(murderer);
            if (dist > 18.0) {
                continue;
            }
            boolean hasLos = p.canEntityBeSeen(murderer);
            double maxRange = hasLos ? 18.0 : 10.0;
            if (dist > maxRange) {
                continue;
            }
            if (bestTarget == null || (hasLos && !bestHasLos) || (hasLos == bestHasLos && dist < bestDist)) {
                bestTarget = p;
                bestHasLos = hasLos;
                bestDist = dist;
            }
        }

        if (bestTarget == null) {
            return;
        }

        int meters = Math.max(1, (int) Math.round(bestDist));
        String callout;
        String ruCallout;
        String esCallout;
        if (!bestHasLos) {
            callout = "murderer is " + meters + " blocks from you(across a wall <3)";
            ruCallout = "ubiytsa RYADOM";
            esCallout = "asesino CERCA";
        } else {
            double dx = murderer.posX - bestTarget.posX;
            double dz = murderer.posZ - bestTarget.posZ;
            float yawToMurderer = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
            float rel = MathHelper.wrapAngleTo180_float(yawToMurderer - bestTarget.rotationYaw);
            // split victim fov strictly in half (front vs behind) so callouts are instant to read
            if (Math.abs(rel) >= 90.0f) {
                callout = "murderer is " + meters + " blocks BEHIND you ;c";
                ruCallout = "ubiytsa SZADI";
                esCallout = "asesino DETRAS";
            } else {
                callout = "murderer is " + meters + " blocks in front of you ;p.";
                ruCallout = "ubiytsa PERED TOBOY";
                esCallout = "asesino ENFRENTE";
            }
        }

        // ascii transliterated russian and spanish with no punctuation and caps directions for fast reading
        List<String> extras = new ArrayList<>();
        if (russianCallout.get()) {
            extras.add(ruCallout);
        }
        if (spanishCallout.get()) {
            extras.add(esCallout);
        }
        String suffix = extras.isEmpty() ? callout : (callout + " (" + String.join(" / ", extras) + ")");

        // group any other unwarned victims who share the exact same callout into one message
        List<String> names = new ArrayList<>();
        List<String> rawKeys = new ArrayList<>();
        List<UUID> warnedIds = new ArrayList<>();
        // clean username helper so embedded color codes on disguised/nicked players never leak into chat
        String cleanName = cleanUsername(bestTarget.getName());
        names.add(formatWarnName(bestTarget, cleanName));
        rawKeys.add(cleanName);
        warnedIds.add(bestTarget.getUniqueID());

        if (!bestHasLos) {
            for (EntityPlayer p : mc.theWorld.playerEntities) {
                if (p == bestTarget || p == murderer || !isRealPlayer(p) || p.isInvisible()) {
                    continue;
                }
                if (!recentlyWarned.contains(p.getUniqueID()) && Math.abs(p.posY - murderer.posY) <= 2.5
                        && p.getDistanceToEntity(murderer) <= 10.0 && !p.canEntityBeSeen(murderer)) {
                    String otherClean = cleanUsername(p.getName());
                    String otherLabel = formatWarnName(p, otherClean);
                    String candidate = String.join(" ", names) + " " + otherLabel + " " + suffix;
                    if (!otherClean.isEmpty() && candidate.length() <= 100) {
                        names.add(otherLabel);
                        rawKeys.add(otherClean);
                        warnedIds.add(p.getUniqueID());
                    }
                }
            }
            // omit single-target distance when multiple wall-blocked players are grouped together
            if (names.size() > 1) {
                callout = "murderer is NEAR you";
                suffix = extras.isEmpty() ? callout : (callout + " (" + String.join(" / ", extras) + ")");
            }
        }

        // never warn the exact same username(s) twice in a row so hiding players do not trigger mute spam
        String targetKey = String.join(" ", rawKeys);
        if (targetKey.isEmpty() || targetKey.equalsIgnoreCase(lastWarnTargetKey)) {
            return;
        }

        String prefix = String.join(" ", names) + " ";
        String message = prefix + suffix;
        if (message.length() > 100 && russianCallout.get()) {
            message = prefix + callout + " (" + ruCallout + ")";
        }
        if (message.length() > 100 && spanishCallout.get()) {
            message = prefix + callout + " (" + esCallout + ")";
        }
        if (message.length() > 100) {
            // fall back to english only if long usernames exceed minecraft 1.8.9's 100-char chat cap
            message = prefix + callout;
        }
        ChatUtils.sendMessageServer(message);
        lastWarnChatMs = now;
        lastWarnTargetKey = targetKey;
        recentlyWarned.addAll(warnedIds);
    }

    // prefixes [Detective] before the detective's clean username when issuing a warning to them
    private String formatWarnName(EntityPlayer player, String cleanName) {
        if (cleanName == null || cleanName.isEmpty()) {
            return "";
        }
        boolean isDet = (detective != null && player == detective)
                || (detectiveUUID != null && detectiveUUID.equals(player.getUniqueID()))
                || (detectiveName != null && detectiveName.equalsIgnoreCase(cleanName));
        return isDet ? ("[Detective] " + cleanName) : cleanName;
    }

    // strips section signs and color codes from a player name
    private String cleanUsername(String raw) {
        if (raw == null) {
            return "";
        }
        String stripped = EnumChatFormatting.getTextWithoutFormattingCodes(raw);
        return stripped != null ? stripped.replace("\u00A7", "").trim() : "";
    }

    // filters out server npcs, dead dummies, and fake profiles like "NPC [218444]" for chat warnings
    private boolean isRealPlayer(EntityPlayer player) {
        if (!hasValidUsername(player)) {
            return false;
        }
        return mc.getNetHandler() == null || mc.getNetHandler().getPlayerInfo(player.getUniqueID()) != null;
    }

    // checks basic username format without requiring tab-list presence (so disguised/off-tab murderers still detect)
    private boolean hasValidUsername(EntityPlayer player) {
        if (player == null || player == mc.thePlayer || !player.isEntityAlive()) {
            return false;
        }
        String name = cleanUsername(player.getName());
        if (name.length() < 3 || name.length() > 16 || !name.matches("[A-Za-z0-9_]+")) {
            return false;
        }
        return !name.toUpperCase().startsWith("NPC");
    }

    private void processPlayerEquipment(EntityPlayer player, ItemStack heldStack) {
        if (heldStack == null) {
            return;
        }

        // ignore fake npc profiles while still detecting off-tab real players holding knives or bows
        if (!hasValidUsername(player) && player != mc.thePlayer) {
            return;
        }
        if (murderer == null && murdererFinder.get() && isKnifeItem(heldStack)) {
            murderer = player;
            murdererUUID = player.getUniqueID();
            murdererName = cleanUsername(player.getName());
            if (player != mc.thePlayer) {
                Demise.INSTANCE.getNotificationManager().post(NotificationType.ERROR, "MurderMystery", murdererName + " is the murderer!", 5);
                if (announceMurderer.get()) {
                    ChatUtils.sendMessageServer(murdererName + " is the murderer!");
                }
            } else {
                Demise.INSTANCE.getNotificationManager().post(NotificationType.INFO, "MurderMystery", "You are the murderer!", 5);
            }
        }

        // check for detective detection or innocent bow pickup
        if (detectiveFinder.get() && isBowItem(heldStack)) {
            if (murderer != null && player == murderer) {
                return;
            }
            if (detective != player) {
                detective = player;
                detectiveUUID = player.getUniqueID();
                detectiveName = cleanUsername(player.getName());
                detectiveDied = false;
                if (player != mc.thePlayer) {
                    Demise.INSTANCE.getNotificationManager().post(NotificationType.INFO, "MurderMystery", player.getName() + " has the bow!", 4);
                } else {
                    Demise.INSTANCE.getNotificationManager().post(NotificationType.INFO, "MurderMystery", "You have the bow!", 4);
                }
            }
        }
    }

    @EventTarget
    public void onRender3D(Render3DEvent event) {
        if (mc.theWorld == null || mc.thePlayer == null) {
            return;
        }

        float partialTicks = event.partialTicks();

        // single-pass scan for dropped bows and gold ingots to avoid iterating loadedEntityList twice per frame
        boolean checkBow = renderDroppedBow.get();
        boolean checkGold = goldESP.get();
        if (checkBow || checkGold) {
            for (Entity entity : mc.theWorld.loadedEntityList) {
                if (checkBow && entity instanceof EntityArmorStand stand) {
                    if (stand.getHeldItem() != null && isBowItem(stand.getHeldItem())) {
                        renderEntityTarget(entity, partialTicks, COLOR_BOW, COLOR_BOW_FILL, "DROPPED BOW", true, tracers.get());
                    }
                } else if (entity instanceof EntityItem item && item.getEntityItem() != null) {
                    ItemStack stack = item.getEntityItem();
                    if (checkBow && isBowItem(stack)) {
                        renderEntityTarget(entity, partialTicks, COLOR_BOW, COLOR_BOW_FILL, "DROPPED BOW", true, tracers.get());
                    } else if (checkGold && stack.getItem() == Items.gold_ingot) {
                        renderEntityTarget(entity, partialTicks, COLOR_GOLD, COLOR_GOLD_FILL, "Gold", false, false);
                    }
                }
            }
        }

        // render murderer esp, tracers, and distance nametag
        if (murderer != null && murderer != mc.thePlayer && !murderer.isDead && mc.theWorld.playerEntities.contains(murderer)) {
            if (esp.get()) {
                renderEntityTarget(murderer, partialTicks, COLOR_MURDERER, COLOR_MURDERER_FILL, "MURDERER", true, tracers.get(), getRoleMarkerTexture(true));
            }
        }

        // render detective esp, tracers, and distance nametag
        if (detective != null && detective != mc.thePlayer && !detective.isDead && mc.theWorld.playerEntities.contains(detective)) {
            if (esp.get()) {
                renderEntityTarget(detective, partialTicks, COLOR_DETECTIVE, COLOR_DETECTIVE_FILL, "DETECTIVE", true, tracers.get(), getRoleMarkerTexture(false));
            }
        }

        // smoothly guide physical camera onto the murderer with ballistic lead while drawing a bow
        updateBowAim(partialTicks);
    }

    private void updateBowAim(float partialTicks) {
        long now = System.currentTimeMillis();
        if (!bowAim.get() || mc.currentScreen != null
                || murderer == null || murderer == mc.thePlayer || murderer.isDead
                || !mc.theWorld.playerEntities.contains(murderer)
                || !mc.thePlayer.isUsingItem()
                || mc.thePlayer.getItemInUse() == null
                || !(mc.thePlayer.getItemInUse().getItem() instanceof ItemBow)) {
            lastAimFrameMs = now;
            lastMurdererVelTick = -1;
            smoothMurdererVx = 0.0;
            smoothMurdererVy = 0.0;
            smoothMurdererVz = 0.0;
            murdererZeroTicks = 0;
            murdererHistCount = 0;
            murdererHistHead = 0;
            return;
        }

        float dtSec = Math.min(0.05f, Math.max(0.001f, (now - lastAimFrameMs) / 1000.0f));
        lastAimFrameMs = now;

        // update target velocity using a sliding position window so 1-2 tick packet gaps never collapse lead
        if (murderer.ticksExisted != lastMurdererVelTick) {
            double rawVx = MathHelper.clamp_double(murderer.posX - murderer.lastTickPosX, -0.5, 0.5);
            double rawVy = murderer.onGround ? 0.0 : MathHelper.clamp_double(murderer.posY - murderer.lastTickPosY, -0.5, 0.5);
            double rawVz = MathHelper.clamp_double(murderer.posZ - murderer.lastTickPosZ, -0.5, 0.5);

            boolean flipX = (rawVx * smoothMurdererVx < 0.0) && Math.abs(rawVx) > 0.04;
            boolean flipZ = (rawVz * smoothMurdererVz < 0.0) && Math.abs(rawVz) > 0.04;
            if (flipX || flipZ) {
                // clear stale history immediately on genuine strafe reversal
                murdererHistCount = 0;
                murdererHistHead = 0;
                murdererZeroTicks = 0;
                smoothMurdererVx = flipX ? rawVx : smoothMurdererVx;
                smoothMurdererVz = flipZ ? rawVz : smoothMurdererVz;
            }

            murdererHistX[murdererHistHead] = murderer.posX;
            murdererHistZ[murdererHistHead] = murderer.posZ;
            murdererHistHead = (murdererHistHead + 1) % VEL_WINDOW;
            if (murdererHistCount < VEL_WINDOW) {
                murdererHistCount++;
            }

            if (Math.hypot(rawVx, rawVz) < 0.008) {
                murdererZeroTicks++;
            } else {
                murdererZeroTicks = 0;
            }

            if (murdererHistCount >= 2) {
                int oldestIdx = (murdererHistHead - murdererHistCount + VEL_WINDOW) % VEL_WINDOW;
                int span = murdererHistCount - 1;
                double winVx = MathHelper.clamp_double((murderer.posX - murdererHistX[oldestIdx]) / span, -0.45, 0.45);
                double winVz = MathHelper.clamp_double((murderer.posZ - murdererHistZ[oldestIdx]) / span, -0.45, 0.45);
                // only decay to zero after 4+ consecutive stationary ticks (real stop vs packet gap)
                if (murdererZeroTicks >= 4) {
                    smoothMurdererVx *= 0.45;
                    smoothMurdererVz *= 0.45;
                } else {
                    smoothMurdererVx = smoothMurdererVx * 0.25 + winVx * 0.75;
                    smoothMurdererVz = smoothMurdererVz * 0.25 + winVz * 0.75;
                }
            } else {
                smoothMurdererVx = rawVx;
                smoothMurdererVz = rawVz;
            }

            smoothMurdererVy = smoothMurdererVy * 0.50 + rawVy * 0.50;
            lastMurdererVelTick = murderer.ticksExisted;
        }

        // account for full round-trip latency plus 1 tick server arrow-spawn processing delay
        int pingMs = 0;
        if (mc.getNetHandler() != null && mc.getNetHandler().getPlayerInfo(mc.thePlayer.getUniqueID()) != null) {
            pingMs = MathHelper.clamp_int(mc.getNetHandler().getPlayerInfo(mc.thePlayer.getUniqueID()).getResponseTime(), 0, 500);
        }
        if (pingMs > 0) {
            lastValidPingMs = pingMs;
        } else if (!mc.isSingleplayer()) {
            pingMs = lastValidPingMs > 0 ? lastValidPingMs : 150;
        }
        double latencyTicks = (pingMs > 0 || !mc.isSingleplayer()) ? (pingMs / 50.0 + 1.0) : 0.0;

        // compute exact minecraft 1.8.9 arrow launch speed from current bow draw duration
        ItemStack bow = mc.thePlayer.getItemInUse();
        int chargeTicks = bow.getMaxItemUseDuration() - mc.thePlayer.getItemInUseCount();
        float power = chargeTicks / 20.0f;
        power = (power * power + power * 2.0f) / 3.0f;
        power = MathHelper.clamp_float(power, 0.15f, 1.0f);
        double speed = power * 3.0;

        double eyeX = mc.thePlayer.lastTickPosX + (mc.thePlayer.posX - mc.thePlayer.lastTickPosX) * partialTicks;
        double eyeY = mc.thePlayer.lastTickPosY + (mc.thePlayer.posY - mc.thePlayer.lastTickPosY) * partialTicks + mc.thePlayer.getEyeHeight();
        double eyeZ = mc.thePlayer.lastTickPosZ + (mc.thePlayer.posZ - mc.thePlayer.lastTickPosZ) * partialTicks;

        double tx = murderer.lastTickPosX + (murderer.posX - murderer.lastTickPosX) * partialTicks;
        double ty = murderer.lastTickPosY + (murderer.posY - murderer.lastTickPosY) * partialTicks + murderer.height * 0.50;
        double tz = murderer.lastTickPosZ + (murderer.posZ - murderer.lastTickPosZ) * partialTicks;

        // iteratively solve target lead + exact 1.8.9 arrow drag (0.99) and gravity (0.05) flight time
        double flightTicks = Math.hypot(tx - eyeX, tz - eyeZ) / Math.max(0.25, speed);
        float targetYaw = mc.thePlayer.rotationYaw;
        float targetPitch = mc.thePlayer.rotationPitch;

        for (int iter = 0; iter < 5; iter++) {
            double totalTicks = latencyTicks + flightTicks;
            // gently damp long-horizon horizontal projection so settling or turning targets are not over-led
            double damp = totalTicks > 8.0 ? (1.0 - 0.18 * MathHelper.clamp_double((totalTicks - 8.0) / 14.0, 0.0, 1.0)) : 1.0;
            double horizLeadTicks = totalTicks * damp;
            double leadX = tx + smoothMurdererVx * horizLeadTicks;
            double leadZ = tz + smoothMurdererVz * horizLeadTicks;
            // simulate gravity on vertical motion (never project linear knockback upward into the sky)
            double leadY = predictVerticalY(ty, murderer.onGround, smoothMurdererVy, murderer.hurtTime, totalTicks);

            double dx = leadX - eyeX;
            double dy = leadY - eyeY;
            double dz = leadZ - eyeZ;
            double horiz = Math.hypot(dx, dz);

            targetYaw = (float) (Math.toDegrees(Math.atan2(dz, dx)) - 90.0);
            double[] solved = solveArrowPitchAndFlightTicks(horiz, dy, speed);
            targetPitch = (float) solved[0];
            flightTicks = solved[1];
        }

        targetPitch = MathHelper.clamp_float(targetPitch, -90.0f, 90.0f);

        float yawDiff = MathHelper.wrapAngleTo180_float(targetYaw - mc.thePlayer.rotationYaw);
        float pitchDiff = targetPitch - mc.thePlayer.rotationPitch;
        float angDist = (float) Math.hypot(yawDiff, pitchDiff);

        // gentle ease-out near the target so physical tracking feels smooth and human
        float ease = angDist < 3.5f ? Math.max(0.60f, angDist / 3.5f) : 1.0f;
        float maxStep = (float) bowAimSpeed.get() * ease * dtSec;

        float stepYaw = MathHelper.clamp_float(yawDiff, -maxStep, maxStep);
        float stepPitch = MathHelper.clamp_float(pitchDiff, -maxStep, maxStep);

        // quantize rotation delta to minecraft mouse sensitivity gcd so camera movement stays legitimate
        float sens = mc.gameSettings.mouseSensitivity * 0.6f + 0.2f;
        float gcd = sens * sens * sens * 8.0f * 0.15f;
        if (gcd > 0.0f) {
            stepYaw = Math.round(stepYaw / gcd) * gcd;
            stepPitch = Math.round(stepPitch / gcd) * gcd;
        }

        mc.thePlayer.rotationYaw += stepYaw;
        mc.thePlayer.rotationPitch = MathHelper.clamp_float(mc.thePlayer.rotationPitch + stepPitch, -90.0f, 90.0f);
    }

    // simulates minecraft 1.8.9 vertical gravity (vy = (vy - 0.08) * 0.98) so knockback hits never aim into the sky
    private double predictVerticalY(double startY, boolean onGround, double vy, int hurtTime, double ticks) {
        if (onGround || hurtTime > 0) {
            return startY;
        }
        double simY = startY;
        double simVy = MathHelper.clamp_double(vy, -0.6, 0.35);
        int steps = Math.min(18, (int) Math.ceil(ticks));
        for (int i = 0; i < steps; i++) {
            simY += simVy;
            simVy = (simVy - 0.08) * 0.98;
            if (simY < startY - 0.5) {
                simY = startY - 0.5;
                break;
            }
        }
        return MathHelper.clamp_double(simY, startY - 0.5, startY + 1.0);
    }

    // binary-searches pitch using minecraft 1.8.9 arrow tick physics (0.99 drag, 0.05 gravity) and returns [pitchDeg, flightTicks]
    private double[] solveArrowPitchAndFlightTicks(double horizDist, double deltaY, double speed) {
        if (horizDist < 0.05) {
            return new double[]{deltaY >= 0.0 ? -90.0 : 90.0, 0.0};
        }

        double low = -45.0;
        double high = 80.0;
        double bestPitch = -Math.toDegrees(Math.atan2(deltaY, horizDist));
        double bestFlight = horizDist / Math.max(0.25, speed);

        for (int b = 0; b < 14; b++) {
            double mid = (low + high) * 0.5;
            double rad = Math.toRadians(-mid);
            double vx = Math.cos(rad) * speed;
            double vy = Math.sin(rad) * speed;

            double px = 0.0;
            double py = 0.0;
            double hitY = -9999.0;
            double hitTick = 60.0;

            for (int tick = 1; tick <= 60; tick++) {
                double prevX = px;
                double prevY = py;
                px += vx;
                py += vy;
                vx *= 0.99;
                vy = vy * 0.99 - 0.05;

                if (px >= horizDist) {
                    double frac = (horizDist - prevX) / Math.max(1e-6, px - prevX);
                    hitY = prevY + (py - prevY) * frac;
                    hitTick = (tick - 1) + frac;
                    break;
                }
                if (py < deltaY - 25.0 && vy < 0.0) {
                    break;
                }
            }

            if (hitY == -9999.0) {
                // shot fell short or never reached horizDist; aim higher (more negative pitch)
                high = mid;
            } else if (hitY < deltaY) {
                // shot passed below target; aim higher (more negative pitch)
                high = mid;
                bestPitch = mid;
                bestFlight = hitTick;
            } else {
                // shot passed above target; aim lower (more positive pitch)
                low = mid;
                bestPitch = mid;
                bestFlight = hitTick;
            }
        }

        return new double[]{bestPitch, bestFlight};
    }

    private void renderEntityTarget(Entity entity, float partialTicks, Color outlineColor, Color fillColor, String label, boolean showText, boolean showTracer) {
        renderEntityTarget(entity, partialTicks, outlineColor, fillColor, label, showText, showTracer, null);
    }

    private void renderEntityTarget(Entity entity, float partialTicks, Color outlineColor, Color fillColor, String label, boolean showText, boolean showTracer, ResourceLocation markerTex) {
        double interpX = entity.lastTickPosX + (entity.posX - entity.lastTickPosX) * partialTicks;
        double interpY = entity.lastTickPosY + (entity.posY - entity.lastTickPosY) * partialTicks;
        double interpZ = entity.lastTickPosZ + (entity.posZ - entity.lastTickPosZ) * partialTicks;

        double renderX = interpX - mc.getRenderManager().viewerPosX;
        double renderY = interpY - mc.getRenderManager().viewerPosY;
        double renderZ = interpZ - mc.getRenderManager().viewerPosZ;

        // widen player boxes slightly so the outline never hugs or obscures the player's skin at range
        float width = entity.width / 2.0f;
        float height = entity.height;
        double padX = (entity instanceof EntityPlayer) ? 0.22 : 0.05;
        double padTop = (entity instanceof EntityPlayer) ? 0.16 : 0.05;
        double padBot = (entity instanceof EntityPlayer) ? 0.06 : 0.0;
        AxisAlignedBB bb = new AxisAlignedBB(
                renderX - width - padX, renderY - padBot, renderZ - width - padX,
                renderX + width + padX, renderY + height + padTop, renderZ + width + padX
        );

        // draw clean subtle 3d bounding box with culling, lighting, and alpha test disabled so all faces render reliably
        GlStateManager.pushMatrix();
        GlStateManager.enableBlend();
        GlStateManager.blendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glLineWidth(1.2F);
        GlStateManager.disableTexture2D();
        GlStateManager.disableLighting();
        GlStateManager.disableAlpha();
        GlStateManager.disableCull();
        GlStateManager.disableDepth();
        GlStateManager.depthMask(false);

        RenderUtils.drawFilledBoundingBox(bb, fillColor);
        RenderUtils.drawOutlineBoundingBox(bb, outlineColor);

        GlStateManager.depthMask(true);
        GlStateManager.enableDepth();
        GlStateManager.enableCull();
        GlStateManager.enableAlpha();
        GlStateManager.enableTexture2D();
        GlStateManager.disableBlend();
        RenderUtils.resetColor();
        GlStateManager.popMatrix();

        double dist = mc.thePlayer.getDistanceToEntity(entity);

        // draw discreet tracer line from player eye level to target base
        if (showTracer) {
            drawTracerLine(renderX, renderY + height / 2.0, renderZ, outlineColor);
        }

        // draw tactical waypoint tag and rasterized vector marker above entity
        if (showText) {
            String tag = String.format("%s [%.0fm]", label, dist);
            drawTextTag(tag, interpX, interpY + height + 0.35, interpZ, dist, outlineColor);
        }
        if (markerTex != null && headMarker.get()) {
            drawHeadMarker(markerTex, interpX, interpY + height + 0.95, interpZ, dist);
        }
    }

    private void drawHeadMarker(ResourceLocation texture, double posX, double posY, double posZ, double dist) {
        posX -= mc.getRenderManager().viewerPosX;
        posY -= mc.getRenderManager().viewerPosY;
        posZ -= mc.getRenderManager().viewerPosZ;

        GlStateManager.pushMatrix();
        GlStateManager.translate((float) posX, (float) posY, (float) posZ);
        GlStateManager.rotate(-mc.getRenderManager().playerViewY, 0.0f, 1.0f, 0.0f);
        GlStateManager.rotate((mc.gameSettings.thirdPersonView == 2 ? -1 : 1) * mc.getRenderManager().playerViewX, 1.0f, 0.0f, 0.0f);

        float scale = Math.min(Math.max(0.016f, (float) (0.0018 * dist)), 0.045f);
        GlStateManager.scale(-scale, -scale, -scale);
        GlStateManager.disableLighting();
        GlStateManager.disableCull();
        GlStateManager.enableBlend();
        GlStateManager.blendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GlStateManager.depthMask(false);
        GlStateManager.disableDepth();
        GlStateManager.enableTexture2D();
        GlStateManager.color(1.0f, 1.0f, 1.0f, 1.0f);

        mc.getTextureManager().bindTexture(texture);
        float half = 12.0f;
        Tessellator tessellator = Tessellator.getInstance();
        WorldRenderer wr = tessellator.getWorldRenderer();
        wr.begin(GL11.GL_QUADS, DefaultVertexFormats.POSITION_TEX);
        wr.pos(-half, -half, 0.0).tex(0.0, 0.0).endVertex();
        wr.pos(-half, half, 0.0).tex(0.0, 1.0).endVertex();
        wr.pos(half, half, 0.0).tex(1.0, 1.0).endVertex();
        wr.pos(half, -half, 0.0).tex(1.0, 0.0).endVertex();
        tessellator.draw();

        GlStateManager.enableDepth();
        GlStateManager.depthMask(true);
        GlStateManager.enableCull();
        GlStateManager.disableBlend();
        GlStateManager.color(1.0f, 1.0f, 1.0f, 1.0f);
        GlStateManager.popMatrix();
    }

    private void drawTracerLine(double x, double y, double z, Color color) {
        GlStateManager.pushMatrix();
        GlStateManager.disableDepth();
        GlStateManager.enableBlend();
        GlStateManager.disableTexture2D();
        GlStateManager.blendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GL11.glEnable(GL11.GL_LINE_SMOOTH);
        GL11.glLineWidth(1.6f);

        GL11.glColor4f(color.getRed() / 255.0f, color.getGreen() / 255.0f, color.getBlue() / 255.0f, color.getAlpha() / 255.0f);

        // calculate forward sight vector from player eye position
        Vec3 forward = new Vec3(0, 0, 1)
                .rotatePitch(-(float) Math.toRadians(mc.thePlayer.rotationPitch))
                .rotateYaw(-(float) Math.toRadians(mc.thePlayer.rotationYaw));

        GL11.glBegin(GL11.GL_LINES);
        GL11.glVertex3d(forward.xCoord, mc.thePlayer.getEyeHeight() + forward.yCoord, forward.zCoord);
        GL11.glVertex3d(x, y, z);
        GL11.glEnd();

        GL11.glDisable(GL11.GL_LINE_SMOOTH);
        GlStateManager.enableTexture2D();
        GlStateManager.disableBlend();
        GlStateManager.enableDepth();
        GlStateManager.popMatrix();
    }

    private void drawTextTag(String value, double posX, double posY, double posZ, double dist, Color color) {
        posX -= mc.getRenderManager().viewerPosX;
        posY -= mc.getRenderManager().viewerPosY;
        posZ -= mc.getRenderManager().viewerPosZ;

        GlStateManager.pushMatrix();
        GlStateManager.translate((float) posX, (float) posY, (float) posZ);
        GlStateManager.rotate(-mc.getRenderManager().playerViewY, 0.0f, 1.0f, 0.0f);
        GlStateManager.rotate((mc.gameSettings.thirdPersonView == 2 ? -1 : 1) * mc.getRenderManager().playerViewX, 1.0f, 0.0f, 0.0f);

        float scale = Math.min(Math.max(0.016f, (float) (0.0018 * dist)), 0.045f);
        GlStateManager.scale(-scale, -scale, -scale);
        GlStateManager.disableLighting();
        GlStateManager.disableCull();
        GlStateManager.depthMask(false);
        GlStateManager.disableDepth();

        int textWidth = Fonts.interSemiBold.get(20).getStringWidth(value);
        int halfWidth = textWidth / 2;

        // render subtle dark backdrop for maximum legibility through complex map geometry
        RenderUtils.drawRoundedRect(-halfWidth - 4, -2, textWidth + 8, 14, 3, new Color(15, 15, 15, 180).getRGB());
        Fonts.interSemiBold.get(20).drawStringWithShadow(value, -halfWidth, 1, color.getRGB());

        GlStateManager.enableDepth();
        GlStateManager.depthMask(true);
        GlStateManager.enableCull();
        GlStateManager.color(1.0f, 1.0f, 1.0f, 1.0f);
        GlStateManager.popMatrix();
    }

    @EventTarget
    public void onRender2D(Render2DEvent e) {
        ScaledResolution sr = new ScaledResolution(mc);

        // proximity murderer warning banner at screen top
        if (proximityAlert.get() && murderer != null && murderer != mc.thePlayer && !murderer.isDead && mc.theWorld.playerEntities.contains(murderer)) {
            double distance = mc.thePlayer.getDistanceToEntity(murderer);
            if (distance <= 18.0) {
                String warningText = String.format("! MURDERER NEARBY: %.1fm !", distance);
                int bannerWidth = Fonts.interBold.get(22).getStringWidth(warningText);
                int bannerX = (sr.getScaledWidth() - bannerWidth) / 2;
                int bannerY = 45;

                RenderUtils.drawRoundedRect(bannerX - 8, bannerY - 4, bannerWidth + 16, 20, 4, new Color(25, 0, 0, 210).getRGB());
                Fonts.interBold.get(22).drawStringWithShadow(warningText, bannerX, bannerY, COLOR_MURDERER.getRGB());
            }
        }

        // clean compact role hud
        if (displayHUD.get()) {
            float startX = hudX.get();
            float startY = hudY.get();

            String mName = (murderer != null) ? murderer.getName() : "Unknown";
            int mColor = (murderer != null) ? COLOR_MURDERER.getRGB() : new Color(160, 160, 160).getRGB();

            String dName;
            int dColor;
            if (detective != null) {
                dName = detective.getName();
                dColor = COLOR_DETECTIVE.getRGB();
            } else if (detectiveDied) {
                dName = "Bow Dropped!";
                dColor = COLOR_BOW.getRGB();
            } else {
                dName = "Unknown";
                dColor = new Color(160, 160, 160).getRGB();
            }

            RenderUtils.drawRoundedRect(startX - 6, startY - 6, 175, 40, 5, new Color(18, 18, 22, 190).getRGB());

            Fonts.interRegular.get(16).drawStringWithShadow("Murderer: ", startX, startY, new Color(200, 200, 200).getRGB());
            Fonts.interSemiBold.get(16).drawStringWithShadow(mName, startX + Fonts.interRegular.get(16).getStringWidth("Murderer: "), startY, mColor);

            Fonts.interRegular.get(16).drawStringWithShadow("Detective: ", startX, startY + 16, new Color(200, 200, 200).getRGB());
            Fonts.interSemiBold.get(16).drawStringWithShadow(dName, startX + Fonts.interRegular.get(16).getStringWidth("Detective: "), startY + 16, dColor);
        }
    }
}
