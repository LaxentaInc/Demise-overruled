package wtf.demise.features.modules;

import lombok.Getter;
import wtf.demise.Demise;
import wtf.demise.events.annotations.EventTarget;
import wtf.demise.events.impl.misc.KeyPressEvent;
import wtf.demise.features.modules.impl.combat.*;
import wtf.demise.features.modules.impl.legit.*;
import wtf.demise.features.modules.impl.misc.*;
import wtf.demise.features.modules.impl.misc.Timer;
import wtf.demise.features.modules.impl.misc.bloxdphysics.BloxdPhysics;
import wtf.demise.features.modules.impl.misc.speaker.Speaker;
import wtf.demise.features.modules.impl.movement.*;
import wtf.demise.features.modules.impl.visual.*;
import wtf.demise.utils.animations.Animation;
import wtf.demise.utils.animations.Direction;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

@Getter
public class ModuleManager {
    private static final Set<Class<? extends Module>> COMBAT_MODULES = Set.of(
            Aimbot.class, AntiBot.class, Criticals.class, FakeLag.class, KeepSprint.class, KillAura.class,
            Velocity.class, TrapBlock.class);

    private static final Set<Class<? extends Module>> LEGIT_MODULES = Set.of(
            AimAssist.class, AutoBlock.class, AutoClicker.class, AutoClutch.class, AutoHeal.class, AutoKB.class,
            AutoRod.class, AutoTool.class, AutoWeapon.class, BackTrack.class, BowAssist.class, ClutchTimer.class,
            CornerTrap.class,
            FastBow.class, FastPlace.class, Freelook.class, HitBox.class, HitSelect.class, JumpReset.class,
            LegitScaffold.class, LegitStrafe.class, NoHitDelay.class, Reach.class, SprintReset.class,
            ToggleSprint.class);

    private static final Set<Class<? extends Module>> MOVEMENT_MODULES = Set.of(
            AntiVoid.class, AutoWalk.class, Fly.class, Freeze.class, InvMove.class,
            Jesus.class, JumpDelay.class, LongJump.class, MotionModifier.class, NoFall.class, NoSlow.class, NoWeb.class,
            Phase.class, SafeWalk.class, Scaffold.class, Sneak.class, Speed.class, Sprint.class, Step.class,
            Strafe.class,
            TargetStrafe.class, TellyBridge.class, WallClimb.class);

    private static final Set<Class<? extends Module>> MISC_MODULES = Set.of(
            AimRecorder.class, AnnoyUtils.class, AntiFlag.class, AutoBan.class, AutoMeow.class, AutoQueue.class,
            AutoRegister.class, BedBreaker.class, Blink.class, BloxdPhysics.class, BridgeRecorder.class,
            CheatDetector.class, ClientSpoofer.class, CombatRecorder.class, ComboOneHit.class, Crasher.class,
            Disabler.class, ExplosionBlock.class, FakePlayer.class, FastBreak.class, FastUse.class, FlagDetector.class, Gambling.class,
            InfAura.class, InputFix.class, InventorySync.class, JumpResetRecorder.class, KillInsults.class,
            Manager.class, MurderMystery.class, NoGuiClose.class, PingSpoof.class, RealLag.class, Regen.class,
            RenderProfiler.class, ResetVL.class, Spammer.class, Speaker.class, Stealer.class, TellyRecorder.class,
            Test.class,
            Timer.class, Translator.class, Twerk.class);

    private static final Set<Class<? extends Module>> COSMETICS_MODULES = Set.of(
            Animations.class, Breadcrumbs.class, Cape.class, ChinaHat.class, Cosmetics3D.class, CustomSkin.class,
            ForceDinnerbone.class, HeadBadge.class, ItemPhysics.class);

    private static final Set<Class<? extends Module>> VISUAL_MODULES = Set.of(
            Atmosphere.class, BlockOverlay.class, BreakProgress.class, ChestESP.class, ClickGUI.class,
            CustomWidgetsModule.class, NameTags.class, FullBright.class, Interface.class, ItemESP.class,
            PlayerESP.class, MainMenuOptions.class, MotionBlur.class, NoHurtCam.class, NoRenderOffsetReset.class,
            Rotation.class, Shaders.class, ThirdPersonDistance.class, Trajectories.class, ViewBobbing.class,
            VisualAimPoint.class, TargetHud.class, RealPos.class, FreeCam.class);

    private final Map<ModuleCategory, List<Module>> modulesByCategory;
    private final List<Module> allModules;

    public ModuleManager() {
        this.modulesByCategory = new ConcurrentHashMap<>();
        this.allModules = new ArrayList<>();

        initializeModules();
        sortModules();
        registerEventListener();
    }

    private void initializeModules() {
        Arrays.stream(ModuleCategory.values()).forEach(category -> modulesByCategory.put(category, new ArrayList<>()));

        initializeCategoryModules(COMBAT_MODULES, ModuleCategory.Combat);
        initializeCategoryModules(LEGIT_MODULES, ModuleCategory.Legit);
        initializeCategoryModules(MOVEMENT_MODULES, ModuleCategory.Movement);
        initializeCategoryModules(COSMETICS_MODULES, ModuleCategory.Cosmetics);
        initializeCategoryModules(MISC_MODULES, ModuleCategory.Misc);
        initializeCategoryModules(VISUAL_MODULES, ModuleCategory.Visual);
    }

    private void initializeCategoryModules(Set<Class<? extends Module>> moduleClasses, ModuleCategory category) {
        moduleClasses.stream()
                .map(this::instantiateModule)
                .filter(Objects::nonNull)
                .forEach(module -> {
                    modulesByCategory.get(category).add(module);
                    allModules.add(module);
                });
    }

    private Module instantiateModule(Class<? extends Module> moduleClass) {
        try {
            return moduleClass.getDeclaredConstructor().newInstance();
        } catch (Exception e) {
            Demise.LOGGER.error("Failed to instantiate module: {}", moduleClass.getSimpleName(), e);
            return null;
        }
    }

    private void sortModules() {
        allModules.sort(Comparator.comparing(Module::getName));
        modulesByCategory.values()
                .forEach(modules -> modules.sort(Comparator.comparing(Module::getName)));
    }

    private void registerEventListener() {
        Demise.INSTANCE.getEventManager().register(this);
    }

    public <T extends Module> T getModule(Class<T> moduleClass) {
        return allModules.stream()
                .filter(m -> m.getClass().equals(moduleClass))
                .map(moduleClass::cast)
                .findFirst()
                .orElse(null);
    }

    public Module getModule(String name) {
        return allModules.stream()
                .filter(m -> m.getName().equalsIgnoreCase(name))
                .findFirst()
                .orElse(null);
    }

    public List<Module> getModulesByCategory(ModuleCategory category) {
        return Collections.unmodifiableList(modulesByCategory.getOrDefault(category, Collections.emptyList()));
    }

    @EventTarget
    public void onKey(KeyPressEvent event) {
        allModules.stream()
                .filter(module -> module.getKeyBind() == event.getKey())
                .forEach(Module::toggle);
    }

    public List<Module> getModules() {
        return Collections.unmodifiableList(allModules);
    }

    public List<Module> getEnabledModules() {
        List<Module> enabledModules = new ArrayList<>();
        for (Module module : getModules()) {
            Animation moduleAnimation = module.getAnimation();
            moduleAnimation.setDirection(module.isEnabled() ? Direction.FORWARDS : Direction.BACKWARDS);
            if (!module.isEnabled() && moduleAnimation.finished(Direction.BACKWARDS))
                continue;
            enabledModules.add(module);
        }
        return enabledModules;
    }
}