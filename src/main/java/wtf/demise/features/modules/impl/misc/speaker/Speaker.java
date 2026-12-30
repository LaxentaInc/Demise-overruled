package wtf.demise.features.modules.impl.misc.speaker;

import net.minecraft.network.play.server.S02PacketChat;
import net.minecraft.network.play.server.S08PacketPlayerPosLook;
import net.minecraft.network.play.server.S1DPacketEntityEffect;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.misc.TickEvent;
import wtf.demise.events.impl.misc.WorldChangeEvent;
import wtf.demise.events.impl.packet.PacketEvent;
import wtf.demise.events.impl.player.AttackEvent;
import wtf.demise.events.impl.render.Render3DEvent;
import wtf.demise.features.modules.Module;
import wtf.demise.features.modules.ModuleInfo;
import wtf.demise.features.values.impl.BoolValue;
import wtf.demise.features.values.impl.SliderValue;

@ModuleInfo(name = "Speaker", description = "Clinical PA speaker announcements for boot, Bedwars, tactical threats, and kills.")
public class Speaker extends Module {
    private final SliderValue volume = new SliderValue("Volume (%)", 75.0f, 5.0f, 100.0f, 5.0f, this);
    private final BoolValue welcomeLine = new BoolValue("Welcome line", true, this);
    private final BoolValue bedwarsAlerts = new BoolValue("Bedwars alerts", true, this);
    private final BoolValue hiddenIntruderEsp = new BoolValue("Hidden intruder ESP", true, this, bedwarsAlerts::get);
    private final BoolValue tacticalAlerts = new BoolValue("Tactical alerts", true, this);
    private final BoolValue killCallouts = new BoolValue("Kill callouts", true, this);
    private final BoolValue flagAlerts = new BoolValue("Flag alerts", true, this);

    private final SpeakerAudioPlayer audioPlayer = new SpeakerAudioPlayer();
    private final BedwarsMonitor bedwarsMonitor = new BedwarsMonitor();
    private final TacticalMonitor tacticalMonitor = new TacticalMonitor();
    private final CombatTracker combatTracker = new CombatTracker();

    private boolean playedWelcome = false;
    private long lastFlagAlertAt = 0L;

    public Speaker() {
        setDefaultEnabled();
    }

    @Override
    public void onEnable() {
        audioPlayer.setVolumePercent(volume.get());
        audioPlayer.start();
    }

    @Override
    public void onDisable() {
        audioPlayer.clear();
        bedwarsMonitor.reset();
        tacticalMonitor.reset();
        combatTracker.reset();
    }

    @EventTarget
    public void onWorldChange(WorldChangeEvent e) {
        bedwarsMonitor.reset();
        tacticalMonitor.reset();
        combatTracker.reset();
    }

    @EventTarget
    public void onAttack(AttackEvent e) {
        combatTracker.onAttack(e.getTargetEntity());
    }

    @EventTarget
    public void onPacket(PacketEvent e) {
        if (e.getState() != PacketEvent.State.INCOMING) {
            return;
        }

        if (e.getPacket() instanceof S02PacketChat) {
            S02PacketChat chat = (S02PacketChat) e.getPacket();
            if (bedwarsAlerts.get()) {
                bedwarsMonitor.onChat(chat, audioPlayer);
            }
            combatTracker.onChat(chat, audioPlayer, killCallouts.get());
        } else if (tacticalAlerts.get() && e.getPacket() instanceof S1DPacketEntityEffect) {
            tacticalMonitor.onEntityEffect((S1DPacketEntityEffect) e.getPacket(), audioPlayer);
        } else if (flagAlerts.get() && e.getPacket() instanceof S08PacketPlayerPosLook) {
            long now = System.currentTimeMillis();
            if (now - lastFlagAlertAt >= 5000L && mc.thePlayer != null && mc.thePlayer.ticksExisted > 40) {
                lastFlagAlertAt = now;
                audioPlayer.enqueue("alerts/flag_s08.wav", false);
            }
        }
    }

    @EventTarget
    public void onTick(TickEvent e) {
        audioPlayer.setVolumePercent(volume.get());

        // play welcome once when the client is actually in-game or on a gui screen
        if (welcomeLine.get() && !playedWelcome && (mc.currentScreen != null || mc.thePlayer != null)) {
            playedWelcome = true;
            audioPlayer.enqueue("boot/welcome.wav", false);
        }

        if (bedwarsAlerts.get()) {
            bedwarsMonitor.onTick(audioPlayer);
        }

        if (tacticalAlerts.get()) {
            tacticalMonitor.onTick(audioPlayer);
        }

        combatTracker.onTick(audioPlayer, killCallouts.get());
    }

    @EventTarget
    public void onRender3D(Render3DEvent e) {
        if (bedwarsAlerts.get() && hiddenIntruderEsp.get()) {
            bedwarsMonitor.renderHiddenIntruderESP(e.partialTicks());
        }
        if (tacticalAlerts.get() && hiddenIntruderEsp.get()) {
            tacticalMonitor.renderHiddenHostilesESP(e.partialTicks());
        }
    }
}
