package dev.voidcraft.bootstrap.cascade;

import dev.voidcraft.adapter.fabric.bridge.HelmManeuvers;
import dev.voidcraft.adapter.fabric.bridge.TacticalFirePresets;
import dev.voidcraft.application.repair.RepairLocationGateway;
import dev.voidcraft.application.repair.RepairTickDriver;
import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.application.station.StationTickDriver;
import dev.voidcraft.bootstrap.bridge.BridgeStatusSourceImpl;
import dev.voidcraft.domain.alert.ShipAlertConditions;
import dev.voidcraft.domain.alert.ShipAlertFeed;
import dev.voidcraft.domain.alert.ShipAlertSystem;
import dev.voidcraft.domain.atmosphere.AirlockSystem;
import dev.voidcraft.domain.atmosphere.AirlockTuning;
import dev.voidcraft.domain.atmosphere.DecompressionTuning;
import dev.voidcraft.domain.component.ComponentCommands;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseSystem;
import dev.voidcraft.domain.power.PowerAllocationCommands;
import dev.voidcraft.domain.power.PowerCommands;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.ReactorCommands;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.repair.RepairInventoryPort;
import dev.voidcraft.domain.repair.RepairSystem;
import dev.voidcraft.domain.repair.RepairTuning;
import dev.voidcraft.domain.sensor.ObserverDirectory;
import dev.voidcraft.domain.sensor.SensorObserverSync;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldFailureEffectHook;
import dev.voidcraft.domain.shield.ShieldFailureEvent;
import dev.voidcraft.domain.shield.ShieldImpactEvent;
import dev.voidcraft.domain.station.AirlockCycleHandler;
import dev.voidcraft.domain.station.AirlockOverrideHandler;
import dev.voidcraft.domain.station.AtmosphereDoorHandler;
import dev.voidcraft.domain.station.EwarModeHandler;
import dev.voidcraft.domain.station.HelmIntentHandler;
import dev.voidcraft.domain.station.HelmLeaseBridge;
import dev.voidcraft.domain.station.LauncherFireHandler;
import dev.voidcraft.domain.station.PointDefenseModeHandler;
import dev.voidcraft.domain.station.PowerBreakerHandler;
import dev.voidcraft.domain.station.PowerPriorityHandler;
import dev.voidcraft.domain.station.ReactorFlushCoolantHandler;
import dev.voidcraft.domain.station.ReactorRestartHandler;
import dev.voidcraft.domain.station.ReactorScramHandler;
import dev.voidcraft.domain.station.ReactorSetTargetHandler;
import dev.voidcraft.domain.station.ReactorShutdownHandler;
import dev.voidcraft.domain.station.SensorModeHandler;
import dev.voidcraft.domain.station.ShieldAllocationHandler;
import dev.voidcraft.domain.station.ShieldColourHandler;
import dev.voidcraft.domain.station.ShieldEnabledHandler;
import dev.voidcraft.domain.station.ShieldFrequencyHandler;
import dev.voidcraft.domain.station.ShieldOverchargeHandler;
import dev.voidcraft.domain.station.ShieldReinforcementHandler;
import dev.voidcraft.domain.station.StationCommandBus;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.domain.station.StationSwitchAuthority;
import dev.voidcraft.domain.station.TargetReleaseHandler;
import dev.voidcraft.domain.navigation.NavTargetRegistry;
import dev.voidcraft.domain.navigation.NavigableContacts;
import dev.voidcraft.domain.station.AutopilotHandler;
import dev.voidcraft.domain.station.HelmPowerDistributionHandler;
import dev.voidcraft.domain.station.HelmThrottleHandler;
import dev.voidcraft.domain.station.NavTargetHandler;
import dev.voidcraft.domain.station.TargetSelectionHandler;
import dev.voidcraft.domain.station.WeaponFireHandler;
import dev.voidcraft.domain.viewscreen.HullCameraPowerPort;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.bridge.BridgeReadoutCadence;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherState;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.launcher.MagazineState;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.repair.RepairReservation;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationCommandKind;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.weapon.WeaponExtension;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponState;
import dev.voidcraft.model.projectile.ProjectileTuning;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Issue #171's engagement: the crews, the station pipeline they command through, the enemy they
 * fight, and the systems {@code VoidcraftBootstrap} composes that Issue #31's cascade never needed.
 *
 * <p>Composed into {@link CascadeHarness} rather than beside it, because the issue is explicit:
 * extend the cascade harness, do not invent a new one. The harness calls into this class at the
 * phase each system belongs to in the production tick; nothing here steps a system itself.
 *
 * <p>What is production here, in {@code VoidcraftBootstrap}'s own order and with its own tunings:
 * the station registry, protocol, command bus with every shipped handler, tick driver and gateway;
 * the Helm lease bridge; sensor-observer reconciliation from open sessions; point defense; the
 * airlock system; Issue #161's ship alert system, feed and condition reader; physical repair; and
 * the bridge status source a physical console reads. What is substituted is named in {@link
 * CrewKit} and in the verification record.
 */
final class CascadeCombat {

    /** The {@code Resolute}'s crew and the raider's gunner. */
    static final ActorKey PILOT = new ActorKey(201L);
    static final ActorKey GUNNER = new ActorKey(202L);
    static final ActorKey ENGINEER = new ActorKey(203L);
    static final ActorKey DAMAGE_CONTROLLER = new ActorKey(204L);
    static final ActorKey RAIDER_GUNNER = new ActorKey(301L);

    /** The {@code Resolute}'s four consoles, on Deck 1. */
    static final BlockCell HELM_CONSOLE = new BlockCell(4, 1, 6);
    static final BlockCell TACTICAL_CONSOLE = new BlockCell(5, 1, 6);
    static final BlockCell ENGINEERING_CONSOLE = new BlockCell(6, 1, 6);
    static final BlockCell DAMAGE_CONTROL_CONSOLE = new BlockCell(7, 1, 6);

    /**
     * The starboard weapons pod: outside the starboard armour so the hull never stands in its line of fire,
     * and high enough on the flank that its nearest cell is more than a torpedo's four-cell blast
     * radius from the Deck 6 impact cell, so the hit that opens Deck 6 does not also take the guns.
     *
     * <p><b>Two generators, and why.</b> A torpedo tube draws its 400 W launch power for as long as it
     * stands ready ({@code LauncherPowerHeatMath.demand}), a survey array draws 180 W, and a spinal
     * mount charging draws 400 more. One warp-core-class generator carrying 580 W makes 439 heat a
     * tick against 408 removed and scrams inside two hundred ticks — which the first run of this
     * fixture did, and which the Issue #31 boat never showed because its tube touched no conduit. The
     * allocator loads generators in order, so each plant is two generators declared at 512 W, the
     * lowest warp-core rating, each of which sheds its full load.
     *
     * <p><b>A plate of conduits, and why.</b> A network's carrying capacity is a count: 32 W per
     * conduit under {@code ReactorTuning.defaults()}. Thirty-three conduits rate the pod at 1056 W,
     * above the 980 W it draws with the array, the tube, and the spinal mount all charging at once.
     *
     * <p><b>A spinal mount, not a beam turret, and the reason is range.</b> A torpedo arms only after
     * {@link CascadeHarness#armingRunMetres} — about 153 m under the shipped tuning — so two ships
     * that can torpedo each other stand at least that far apart, and a beam turret's 128-cell reach
     * ({@code WeaponTuning.beamDefaults}) falls short of the other hull. The spinal mount reaches 256
     * cells and is the same ray weapon through the same pipeline. The verification record carries
     * the turret's shortfall as a finding.
     */
    static final List<BlockCell> POD_GENERATORS = List.of(new BlockCell(-1, 16, 0), new BlockCell(-1, 16, 1));
    static final List<BlockCell> POD_CONDUITS = podConduits();
    static final BlockCell POD_BEAM = new BlockCell(-2, 17, 1);
    static final BlockCell POD_LAUNCHER = new BlockCell(-2, 17, 2);
    static final BlockCell POD_MAGAZINE = new BlockCell(-2, 16, 2);
    static final BlockCell POD_ARRAY = new BlockCell(-2, 16, 1);

    /** Two braking thrusters facing aft, each beside a trunk. */
    static final BlockCell STARBOARD_BRAKE = new BlockCell(2, 5, 1);
    static final BlockCell PORT_BRAKE = new BlockCell(10, 5, 1);

    /** Starboard, which is where the raider stands. */
    static final ModelVector STARBOARD = new ModelVector(-1, 0, 0);

    /** The declared capacity of each weapons-plant generator: the lowest warp-core rating. */
    static final int WEAPONS_PLANT_WATTS = 512;

    private static List<BlockCell> podConduits() {
        List<BlockCell> cells = new ArrayList<>();
        for (int y = 15; y <= 21; y++) {
            for (int z = -2; z <= 2; z++) {
                BlockCell cell = new BlockCell(-1, y, z);
                if (!POD_GENERATORS.contains(cell)) {
                    cells.add(cell);
                }
            }
        }
        return List.copyOf(cells);
    }

    private final CascadeHarness harness;
    final StationRegistry stations = new StationRegistry();
    final StationProtocol protocol;
    final StationCommandBus bus;
    final StationTickDriver stationDriver;
    final StationGateway gateway;
    final HelmLeaseBridge helmLeases;
    final SensorObserverSync observers;
    final PointDefenseSystem pointDefense;
    final AirlockSystem airlocks;
    final ShipAlertSystem shipAlerts = new ShipAlertSystem();
    final ShipAlertFeed alertFeed;
    final ShipAlertConditions alertConditions;
    final RepairLocationGateway repairLocations;
    final CrewKit kit = new CrewKit();
    final RepairSystem repairs;
    final RepairTickDriver repairDriver;
    final BridgeStatusSourceImpl bridge;

    /** Every drain outcome, in order: stages 5 to 10 and the handler, which is where a press is decided. */
    final List<CommandAcknowledgement> drained = new ArrayList<>();

    /** Every committed shield consequence, on every ship, as the shipped broadcast hook sees them. */
    final List<ShieldImpactEvent> shieldImpacts = new ArrayList<>();
    final List<ShieldFailureEvent> shieldFailures = new ArrayList<>();

    final Map<ActorKey, Seat> seats = new LinkedHashMap<>();
    private long lastAlertRefresh = Long.MIN_VALUE;
    private Map<Long, ShipKey> aboard = Map.of();

    /** Further subscribers to launches, beside the alert feed. */
    final List<dev.voidcraft.domain.projectile.ProjectileEffectHook> launchHooks = new ArrayList<>();

    ComponentKey resoluteBeam;
    ComponentKey resoluteLauncher;
    ComponentKey resoluteMagazine;
    ComponentKey resoluteArray;
    ComponentKey starboardBrake;
    ComponentKey portBrake;

    ComponentKey raiderLauncher;
    ComponentKey raiderMagazine;
    ComponentKey raiderArray;
    ComponentKey raiderEmitter;

    private boolean integratingMotion;
    private long nextSequence = 1L;
    private long nextRepairAction = 1L;

    CascadeCombat(CascadeHarness harness) {
        this.harness = Objects.requireNonNull(harness, "harness");
        // Seat reach is the Ship API's answer, not a stand-in: the fake adapter measures where each
        // crew member was placed against the console's cell, exactly as the live adapter measures a
        // player. Issue #31's CascadeClients waived this; the engagement does not.
        protocol = new StationProtocol(
                stations, StationPolicy.standard(), StationPermissions.standard(), harness.world.proximity());
        helmLeases = new HelmLeaseBridge(harness.helmCommands, HelmLeaseBridge.PILOT_ROLES);
        protocol.addLeaseListener(helmLeases);
        pointDefense = new PointDefenseSystem(
                harness.registry, harness.allocation, harness.projectiles, harness.world.state());
        airlocks = new AirlockSystem(
                harness.registry, harness.atmosphere, harness.gas, harness.allocation,
                harness.decompression, harness.decompression, AirlockTuning.defaults(),
                DecompressionTuning.defaults().pressureInterlockThresholdPascals());
        harness.world.lifecycle().addLifecycleListener(airlocks);

        PowerAllocationCommands allocationCommands =
                new PowerAllocationCommands(harness.allocation, new StationSwitchAuthority(protocol));
        PowerCommands powerCommands = new PowerCommands(harness.power, new StationSwitchAuthority(protocol));
        ReactorCommands reactorCommands =
                new ReactorCommands(harness.reactors, new StationSwitchAuthority(protocol));
        bus = new StationCommandBus(protocol, StationCommandKinds.registered());
        bus.register(new dev.voidcraft.domain.station.PlanetTransitionHandler(java.util.Optional::empty));
        dev.voidcraft.domain.station.WarpCommandHandler.all(java.util.Optional::empty).forEach(bus::register);
        bus.register(new dev.voidcraft.domain.station.InterceptCommandHandler(java.util.Optional::empty));
        bus.register(new dev.voidcraft.domain.station.SlipstreamCommandHandler(java.util.Optional::empty));
        // This harness fits no repair drones, so every DRONES tab order meets an unknown drone.
        dev.voidcraft.domain.station.DroneCommandHandler.all((ship, order) -> java.util.Optional.of(
                dev.voidcraft.model.drone.DroneFaultCode.UNKNOWN_DRONE)).forEach(bus::register);
        bus.register(new HelmIntentHandler(harness.helmCommands));
        bus.register(new PowerPriorityHandler(harness.registry, allocationCommands));
        bus.register(new PowerBreakerHandler(harness.registry, powerCommands));
        bus.register(new dev.voidcraft.domain.station.EmergencyPowerModeHandler(harness.power));
        bus.register(new dev.voidcraft.domain.station.LifeSupportLockHandler(harness.allocation));
        bus.register(new AtmosphereDoorHandler(harness.registry, harness.decompression));
        bus.register(new AirlockCycleHandler(harness.registry, airlocks));
        bus.register(new AirlockOverrideHandler(harness.registry, harness.decompression));
        bus.register(new ReactorScramHandler(harness.registry, reactorCommands));
        bus.register(new ReactorShutdownHandler(harness.registry, reactorCommands));
        bus.register(new ReactorRestartHandler(harness.registry, reactorCommands));
        bus.register(new ReactorFlushCoolantHandler(harness.registry, reactorCommands));
        bus.register(new ReactorSetTargetHandler(harness.registry, reactorCommands));
        bus.register(new ShieldAllocationHandler(harness.shieldPower));
        bus.register(new ShieldOverchargeHandler(stations, harness.shieldPower));
        bus.register(new ShieldFrequencyHandler(harness.shieldPower));
        bus.register(new ShieldReinforcementHandler(harness.shieldPower));
        bus.register(new ShieldColourHandler(harness.shieldPower));
        bus.register(new ShieldEnabledHandler(harness.shieldPower));
        bus.register(new WeaponFireHandler(harness.registry, harness.weapons));
        // Issue #716: the Capital Barrage is its own declared command, through the same seat and permission path.
        bus.register(new dev.voidcraft.domain.station.FlakBarrageHandler(harness.registry, harness.weapons,
                dev.voidcraft.domain.station.FireCommandObserver.NONE, dev.voidcraft.domain.firecontrol.SeatAim.NONE));
        bus.register(new LauncherFireHandler(harness.registry, harness.launchers));
        bus.register(new PointDefenseModeHandler(harness.registry, pointDefense));
        var scans = new dev.voidcraft.domain.station.ScanTargetHandler(
                harness.sensorSuites, harness.sensorSweep.runtime(), harness.knowledge, harness.targetDesignations);
        protocol.addLeaseListener(scans);
        bus.register(scans);
        var scanFocus = new dev.voidcraft.domain.station.ScanFocusHandler(harness.knowledge, harness.sensorSweep);
        protocol.addLeaseListener(scanFocus);
        bus.register(scanFocus);
        bus.register(new SensorModeHandler(harness.registry, new ComponentCommands(harness.registry),
                harness.sensorSweep.runtime().surveyLoans()::reclaim));
        bus.register(new dev.voidcraft.domain.station.FireControlModeHandler(
                harness.registry, new ComponentCommands(harness.registry)));
        bus.register(new dev.voidcraft.domain.station.ScienceMarkHandler(
                ObserverDirectory.ofLedger(harness.knowledge), harness.targetSolutions));
        bus.register(new TargetSelectionHandler(
                ObserverDirectory.ofLedger(harness.knowledge), harness.targetSolutions, harness.targetDesignations));
        bus.register(new EwarModeHandler(harness.registry, new ComponentCommands(harness.registry)));
        bus.register(new TargetReleaseHandler(
                ObserverDirectory.ofLedger(harness.knowledge), harness.targetDesignations));
        // ADR-0119: Operations has its own TRACTOR-domain designation kinds.
        // Register the same production handlers for this test composition as well.
        bus.register(new TargetSelectionHandler(
                ObserverDirectory.ofLedger(harness.knowledge), harness.targetSolutions,
                harness.targetDesignations, StationCommandKinds.TRACTOR_SELECT_TARGET));
        bus.register(new TargetReleaseHandler(
                ObserverDirectory.ofLedger(harness.knowledge), harness.targetDesignations,
                StationCommandKinds.TRACTOR_RELEASE_TARGET));
        bus.register(new dev.voidcraft.domain.station.TargetTracksHandler(
                ObserverDirectory.ofLedger(harness.knowledge), harness.targetDesignations));
        // ADR-0071's two whole-armament kinds, composed as the live server composes them; the cascade
        // itself fires single mounts, as it always has.
        dev.voidcraft.domain.firecontrol.WeaponBankIndex weaponBanks =
                new dev.voidcraft.domain.firecontrol.WeaponBankIndex(harness.registry);
        harness.registry.addCommitListener(weaponBanks);
        bus.register(new dev.voidcraft.domain.station.WeaponBankFireHandler(harness.registry, weaponBanks,
                harness.weapons, harness.launchers,
                dev.voidcraft.domain.firecontrol.SeatAim.of(ObserverDirectory.ofLedger(harness.knowledge),
                        harness.targetDesignations, harness.targetSolutions, harness.world.state()),
                harness.world.state(), harness.world.blocks(), dev.voidcraft.domain.station.BankFireObserver.NONE));
        bus.register(new dev.voidcraft.domain.station.PointDefenseModeAllHandler(harness.registry, pointDefense));
        // ADR-0072's two handlers, over a tractor system this cascade never engages: the hull carries no
        // emitter, so every tractor command would be refused at stage 9 exactly as it is live.
        dev.voidcraft.domain.tractor.TractorSystem tractors = new dev.voidcraft.domain.tractor.TractorSystem(
                harness.registry, dev.voidcraft.domain.tractor.TractorPowerPort.SHED);
        bus.register(new dev.voidcraft.domain.station.TractorModeHandler(
                harness.registry, tractors, ObserverDirectory.ofLedger(harness.knowledge)));
        bus.register(new dev.voidcraft.domain.station.TractorStrengthHandler(harness.registry, tractors));
        bus.register(new dev.voidcraft.domain.station.TractorLengthHandler(harness.registry, tractors));
        bus.register(new dev.voidcraft.domain.station.TractorSwitchHandler(harness.registry, tractors));
        bus.register(new dev.voidcraft.domain.station.TractorAutoLevelHandler(tractors));
        bus.register(new dev.voidcraft.domain.station.TractorModeAllHandler(
                tractors, ObserverDirectory.ofLedger(harness.knowledge)));
        bus.register(new dev.voidcraft.domain.station.TractorGroupHandler(
                tractors, ObserverDirectory.ofLedger(harness.knowledge)));
        bus.register(new dev.voidcraft.domain.station.TractorAutoCatchHandler(
                tractors, ObserverDirectory.ofLedger(harness.knowledge),
                dev.voidcraft.domain.station.TractorAutoCatchHandler.CatchTargets.NONE));
        bus.register(new dev.voidcraft.domain.station.ViewerRequestHandler(
                new dev.voidcraft.domain.viewscreen.ViewerSelectionBook()));
        // Issue #283's Helm kinds: real handlers, though this engagement never flies by autopilot.
        NavigableContacts navigable = new NavigableContacts(harness.knowledge, new NavTargetRegistry());
        bus.register(new HelmThrottleHandler(harness.helmCommands));
        bus.register(new HelmPowerDistributionHandler(harness.helmCommands));
        bus.register(new dev.voidcraft.domain.station.HelmVerticalModeHandler(harness.helmCommands));
        bus.register(new AutopilotHandler(
                harness.helmCommands, ObserverDirectory.ofLedger(harness.knowledge), navigable));
        bus.register(new NavTargetHandler(ObserverDirectory.ofLedger(harness.knowledge), navigable));
        // Issue #42: the route handler over no charts; the cascade confirms no route.
        bus.register(new dev.voidcraft.domain.station.RouteHandler(
                new dev.voidcraft.domain.navigation.NavigationService(
                        dev.voidcraft.domain.navigation.NavigationSpace.NONE,
                        dev.voidcraft.domain.navigation.RouteCostModel.standard(),
                        (ship, tick) -> java.util.Optional.empty(), () -> 0L)));
        // ADR-0087's ENGAGE ALL key: a real handler, though nobody here orders it.
        bus.register(new dev.voidcraft.domain.station.EngageAllHandler(
                new dev.voidcraft.domain.automation.EngagementOrders()));
        // ADR-0147: the Automation Console's edit command, so the bus starts with every declared kind handled.
        bus.register(new dev.voidcraft.domain.station.AutomationEditHandler(
                new dev.voidcraft.domain.automation.ShipAutomationBook()));
        // ADR-0148: the Defense console's four kinds, over hull fields this cascade's hull has no emitter for, so
        // every one is refused at stage 9 as it would be live.
        dev.voidcraft.domain.hullfield.ExteriorShellService hullShells =
                new dev.voidcraft.domain.hullfield.ExteriorShellService(harness.world.directory(),
                        harness.world.blocks());
        dev.voidcraft.domain.station.DefenseCommandHandler.all(dev.voidcraft.bootstrap.defense.HullFieldWiring.compose(
                harness.world.directory(), harness.world.blocks(), harness.registry, hullShells, harness.allocation,
                harness.helm, harness.shields, harness.shieldPower, harness.propulsion, harness.atmosphere))
                .forEach(bus::register);
        // ADR-0152: the transporter console's five kinds, over the harness's transport operations (this hull has no
        // transporter, so every one is refused as it would be live).
        dev.voidcraft.domain.transporter.TransportOperations rigTransporters =
                dev.voidcraft.bootstrap.transporter.HarnessTransporters.of(harness.registry, harness.allocation,
                        harness.world.state(), harness.world.blocks());
        dev.voidcraft.domain.station.TransporterCommandHandler.all(rigTransporters).forEach(bus::register);
        dev.voidcraft.bootstrap.transporter.HarnessTransporters.recallHandlers(rigTransporters,
                harness.world.directory()).forEach(bus::register);
        dev.voidcraft.bootstrap.transporter.HarnessTransporters.sensingHandlers(rigTransporters,
                harness.world.directory(), harness.world.state(), harness.world.blocks()).forEach(bus::register);
        dev.voidcraft.bootstrap.transporter.HarnessTransporters.involuntaryHandlers(rigTransporters,
                harness.world.blocks()).forEach(bus::register);
        dev.voidcraft.domain.station.InhibitorModeHandler.all(rigTransporters.installations().inhibitors())
                .forEach(bus::register);
        bus.register(dev.voidcraft.bootstrap.transporter.HarnessTransporters.windowHandler(harness.shieldPower,
                ship -> false, harness.world.directory()));
        dev.voidcraft.bootstrap.transporter.HarnessTransporters.windowRequestHandlers(rigTransporters,
                harness.shieldPower, ship -> false, harness.world.directory()).forEach(bus::register);
        dev.voidcraft.domain.station.ConsoleClaims.composeOn(protocol, bus, helmLeases,
                dev.voidcraft.domain.match.MatchSides.NONE);
        bus.start();
        stationDriver = new StationTickDriver(protocol, bus);
        harness.world.lifecycle().addLifecycleListener(stationDriver);
        gateway = new StationGateway(stations, protocol, bus, harness.world.locator(), harness.world.state());

        // Observers are reconciled against the open sessions, as SensorTickDriver does, and their
        // retirement clears every store keyed by them.
        observers = new SensorObserverSync(harness.knowledge, protocol, harness.world.directory(), SharePolicy.CREW);
        observers.addRetirementHook(harness.discoveredSubsystems::forgetObserver);
        observers.addRetirementHook(harness.targetDesignations::clear);
        observers.addRetirementHook(observer -> harness.locks.retire(observer, harness.world.tick()));

        // Issue #161's alerts, fed from the same commit hooks VoidcraftBootstrap feeds them from.
        alertFeed = new ShipAlertFeed(
                shipAlerts,
                ShipAlertFeed.detectedTargets(key -> harness.projectiles.get(key).value(), harness.knowledge),
                observer -> harness.knowledge.knowledgeOf(observer).map(held -> held.context().ship()));
        harness.addShieldEffectHook(alertFeed);
        harness.addShieldEffectHook(new ShieldFailureEffectHook() {
            @Override
            public void onShieldImpact(ShieldImpactEvent event) {
                shieldImpacts.add(event);
            }

            @Override
            public void onShieldFailure(ShieldFailureEvent event) {
                shieldFailures.add(event);
            }
        });
        harness.damage.addCommitObserver(alertFeed);
        harness.locks.useEventHook(alertFeed);
        // The launcher holds one hook, so the alert feed and any further subscriber share it, as
        // VoidcraftBootstrap's HookFanout shares it between the feed and the broadcast.
        harness.launchers.addEffectHook(new dev.voidcraft.domain.projectile.ProjectileEffectHook() {
            @Override
            public void onLaunch(dev.voidcraft.domain.projectile.ProjectileLaunchEvent event) {
                alertFeed.onLaunch(event);
                launchHooks.forEach(hook -> hook.onLaunch(event));
            }
        });
        pointDefense.addFireHook(alertFeed);
        // No electronic-warfare emitter is fitted to either ship, so the field against every suite
        // is empty. That is exact for this fixture rather than a stand-in for a composed system.
        alertConditions = new ShipAlertConditions(
                harness.alerts, harness.propulsion::solutionOf, harness.registry, ship -> InterferenceBand.NONE);

        // Physical repair. Access is the Ship API's proximity verdict, the same RepairLocationGateway
        // call FabricRepairAccess makes last; what that class checks first — the player's held tool,
        // build permission, and claim protection — are Fabric's and are CrewKit's stand-in.
        repairLocations = new RepairLocationGateway(
                harness.world.locator(), harness.world.proximity(), harness.world.state());
        repairs = new RepairSystem(
                RepairTuning.defaults(),
                harness.world.blocks(),
                harness.registry,
                repairLocations::validateProximity,
                kit,
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                harness.damage::nextBlockPlanId);
        harness.damage.addCommitObserver(repairs);
        harness.world.lifecycle().addLifecycleListener(repairs);
        repairDriver = new RepairTickDriver(repairs);

        bridge = new BridgeStatusSourceImpl(
                harness.reactors, harness.helm, harness.registry, harness.alerts,
                HullCameraPowerPort.ofAllocation(harness.allocation),
                harness.knowledge, harness.targetDesignations);
    }

    // -----------------------------------------------------------------
    // Phase hooks, called by CascadeHarness.step in VoidcraftBootstrap's order
    // -----------------------------------------------------------------

    /**
     * P3, first: every seated crew member's console renews their seat, the loaded set is bound, and
     * the bus drains what the crews pressed; then repair work advances.
     *
     * <p>The renewal is {@code PhysicalStationHost.holdSeats}' rule, which a console block runs every
     * tick while its operator is seated: a session still in the station's required context is
     * touched, one that is not is left for the protocol's own timeout. Without it a gunner who sat
     * waiting for a lock would be timed out of the seat they were sitting in.
     */
    void ingestCommands(TickStamp tick) {
        for (Seat seat : seats.values()) {
            if (gateway.sessionInContext(seat.session())) {
                gateway.touch(seat.session(), tick);
            }
        }
        stationDriver.bind(harness.world.directory());
        drained.addAll(stationDriver.ingest(tick));
        repairDriver.advance(tick);
    }

    /** P3: the demands CascadeHarness does not already declare. */
    void declareDemand(TickStamp tick) {
        airlocks.declareDemand(harness.handle(), tick);
        pointDefense.declareDemand(harness.handle(), tick);
        if (harness.attacker != null) {
            harness.shieldDriver.declareDemand(harness.attackerHandle(), tick);
            pointDefense.declareDemand(harness.attackerHandle(), tick);
        }
    }

    /** P6: airlocks, fires, and point defense, after P5 settled the watts they received. */
    void solveSystems(TickStamp tick) {
        airlocks.solve(harness.handle(), tick);
        harness.hazards.solve(harness.ship, tick);
        pointDefense.solve(harness.handle(), tick);
        if (harness.attacker != null) {
            harness.hazards.solve(harness.attacker, tick);
            pointDefense.solve(harness.attackerHandle(), tick);
        }
    }

    /** P7, before the sweep: the observer set follows the seated crews. */
    void syncObservers(TickStamp tick) {
        observers.sync(tick);
    }

    /** P7, after the projectile tick, as point defense's own javadoc requires. */
    void engagePointDefense(TickStamp tick) {
        pointDefense.engage(harness.handle(), tick);
        if (harness.attacker != null) {
            pointDefense.engage(harness.attackerHandle(), tick);
        }
    }

    /** P8, after the damage commit: airlocks, fire damage, then repair commits. */
    void commit(TickStamp tick) {
        airlocks.commit(harness.handle(), tick);
        harness.hazards.commitComponentDamage(harness.ship, tick);
        harness.hazards.commitBlockDamage(harness.ship);
        if (harness.attacker != null) {
            harness.hazards.commitComponentDamage(harness.attacker, tick);
            harness.hazards.commitBlockDamage(harness.attacker);
        }
        repairDriver.commit(tick);
    }

    /** P9: Issue #161's conditions are re-read from committed state, as the replication hook does. */
    void publishAlerts(TickStamp tick) {
        List<ShipKey> active = new ArrayList<>();
        harness.world.directory().activeShips().forEach(handle -> active.add(handle.ship()));
        shipAlerts.retainOnly(java.util.Set.copyOf(active));
        // ShipAlertReplicationHook's cadence: conditions, and who is aboard which ship, are re-read
        // once per BridgeReadoutCadence interval rather than every tick, so an alert raised and
        // cleared between two refreshes is one production would never have sent either.
        if (lastAlertRefresh == Long.MIN_VALUE
                || BridgeReadoutCadence.pastInterval(lastAlertRefresh, tick.tick())) {
            lastAlertRefresh = tick.tick();
            for (ShipKey ship : active) {
                shipAlerts.replaceConditions(ship, alertConditions.of(ship), tick);
            }
            Map<Long, ShipKey> standing = new LinkedHashMap<>();
            for (Seat seat : seats.values()) {
                standing.put(seat.actor().value(), seat.ship());
            }
            aboard = Map.copyOf(standing);
        }
    }

    /**
     * Who stands aboard which ship, as of the last alert refresh: {@code ShipAlertReplicationHook}'s
     * {@code aboard} map, read from where the crews were placed rather than from a player entity.
     */
    Map<Long, ShipKey> aboard() {
        return aboard;
    }

    boolean integratingMotion() {
        return integratingMotion;
    }

    /**
     * Whether the fake adapter integrates the published wrench into the hull's motion.
     *
     * <p>Valkyrien Skies does this on its own thread on a live server. The fake adapter does it on
     * request, with explicit Euler and no damping (Issue #12), so the engagement turns it on for the
     * maneuver beat and off again once the pilot has braked. The fight after it is fought at the
     * geometry the ships stopped in; see the verification record for why that is honest and what it
     * leaves the live run to prove.
     */
    void integrateMotion(boolean enabled) {
        integratingMotion = enabled;
        harness.world.integratePublishedWrenches(enabled);
        if (!enabled) {
            for (ShipHandle active : harness.world.directory().activeShips()) {
                harness.world.setVelocities(active.ship(), WorldVector.ZERO, WorldVector.ZERO);
            }
        }
    }

    // -----------------------------------------------------------------
    // Fitting the ships
    // -----------------------------------------------------------------

    /**
     * Fits the {@code Resolute}'s starboard weapons pod and braking thrusters.
     *
     * <p>The pod's generator and conduits are placed as blocks, so discovery authors them and the
     * power graph builds their network; the mounts, the magazine, the array, and the brakes are
     * registered by hand exactly as {@link CascadeHarness#installMounts} registers the thrusters,
     * because the cascade composes only the atmosphere and power discovery rules.
     */
    void fitResolute() {
        ShipKey ship = harness.ship;
        for (BlockCell generator : POD_GENERATORS) {
            harness.world.authorBlockChange(ship, new BlockMutation.SetBlock(generator, PowerTypes.GENERATOR_BLOCK));
        }
        for (BlockCell conduit : POD_CONDUITS) {
            harness.world.authorBlockChange(ship, new BlockMutation.SetBlock(conduit, PowerTypes.CONDUIT_BLOCK));
        }
        harness.run(2);
        harness.widenDiscoveredConduits(ship);
        POD_GENERATORS.forEach(generator -> uprateGeneratorAt(ship, generator));
        resoluteArray = register(ship, SensorTypes.SURVEY_ARRAY, POD_ARRAY, STARBOARD,
                Optional.of(new SensorExtension(SensorTypes.SURVEY_ARRAY, SensorMode.FOCUSED)));
        resoluteBeam = register(ship, WeaponTypes.SPINAL_MOUNT, POD_BEAM, STARBOARD,
                Optional.of(new WeaponExtension(WeaponTypes.SPINAL_MOUNT, WeaponKind.SPINAL,
                        CascadeHarness.neutralFrequencyDeciGhz(), WeaponState.initial())));
        resoluteLauncher = register(ship, LauncherTypes.LAUNCHER_MOUNT, POD_LAUNCHER, STARBOARD,
                Optional.of(new LauncherExtension(LauncherTypes.LAUNCHER_MOUNT, MunitionKind.TORPEDO,
                        new LauncherState(0, 0, ThermalAlarmLevel.NOMINAL))));
        resoluteMagazine = register(ship, LauncherTypes.MAGAZINE, POD_MAGAZINE, STARBOARD,
                Optional.of(new MagazineExtension(LauncherTypes.MAGAZINE, Optional.of(resoluteLauncher),
                        MunitionKind.TORPEDO, new MagazineState(4, 0, MunitionKind.TORPEDO))));
        ModelVector aft = new ModelVector(0, 0, -1);
        starboardBrake = register(ship, ThrusterTypes.MANEUVERING_THRUSTER, STARBOARD_BRAKE, aft, thruster());
        portBrake = register(ship, ThrusterTypes.MANEUVERING_THRUSTER, PORT_BRAKE, aft, thruster());
    }

    /**
     * Brings the raider in off the {@code Resolute}'s starboard beam, crewed and armed.
     *
     * <p>It stands where Issue #31's torpedo boat stood — at the torpedo's arming run, on the bearing
     * of the Deck 6 starboard armour cell — so both crews' rounds arm on the tick their paths reach the
     * other hull, and both beams, which run along their mounts' axes, cross the other hull's face.
     * Measured from wherever the {@code Resolute} actually stopped, not from where it was built.
     */
    void sailRaider() {
        ShipFrame resolute = harness.world.frameOf(harness.ship);
        WorldPoint aim = resolute.toWorld(CascadeShip.IMPACT_ARMOUR_CELL.centreInModel());
        // The raider's launcher, not its anchor, stands at the arming run: the round has to be armed
        // by the time its path reaches the Resolute, however far the anchor sits behind the tube.
        double tubeAhead = CascadeRaider.LAUNCHER_CELL.centreInModel().x() - CascadeRaider.ANCHOR.x();
        WorldPoint at = new WorldPoint(
                aim.x() - CascadeHarness.armingRunMetres(ProjectileTuning.torpedoDefaults()) - tubeAhead,
                aim.y(), aim.z());
        ShipKey raider = harness.world.addShip(
                new ShipFrame(resolute.dimension(), CascadeRaider.ANCHOR, at, Rotation.IDENTITY, 1.0),
                new MassProperties(20_000.0, new ModelPoint(-2.0, 0.5, 0.5)),
                CascadeRaider.blocks());
        harness.attacker = raider;
        harness.world.suspend(raider);
        harness.world.reload(raider);
        harness.run(2);
        harness.widenDiscoveredConduits(raider);
        CascadeRaider.GENERATOR_CELLS.forEach(generator -> uprateGeneratorAt(raider, generator));
        raiderArray = register(raider, SensorTypes.SURVEY_ARRAY, CascadeRaider.ARRAY_CELL, CascadeRaider.FORWARD,
                Optional.of(new SensorExtension(SensorTypes.SURVEY_ARRAY, SensorMode.FOCUSED)));
        raiderLauncher = register(raider, LauncherTypes.LAUNCHER_MOUNT, CascadeRaider.LAUNCHER_CELL,
                CascadeRaider.FORWARD,
                Optional.of(new LauncherExtension(LauncherTypes.LAUNCHER_MOUNT, MunitionKind.TORPEDO,
                        new LauncherState(0, 0, ThermalAlarmLevel.NOMINAL))));
        raiderMagazine = register(raider, LauncherTypes.MAGAZINE, CascadeRaider.MAGAZINE_CELL, CascadeRaider.FORWARD,
                Optional.of(new MagazineExtension(LauncherTypes.MAGAZINE, Optional.of(raiderLauncher),
                        MunitionKind.TORPEDO, new MagazineState(4, 0, MunitionKind.TORPEDO))));
        raiderEmitter = register(raider, ShieldEmitterTypes.EMITTER, CascadeRaider.EMITTER_CELL,
                new ModelVector(0, 1, 0), Optional.empty());
        long revision = harness.shields.snapshot(raider).orElseThrow().revision();
        harness.shields.setEmitters(raider, revision, ShieldRegion.PORT, List.of(raiderEmitter)).orElseThrow();
        claimForTheFight();
    }

    /**
     * Rewrites the server's claim file so each side is entitled to hit the other, and nobody else.
     *
     * <p>The same file {@code DamageProtectionRuntime} reads on a live server, reloaded through the
     * same entry point an operator's {@code /voidcraft protection reload} uses.
     */
    private void claimForTheFight() {
        try {
            Files.writeString(harness.protection.file(),
                    "ship." + harness.ship.value() + "=actor:" + RAIDER_GUNNER.value() + "\n"
                            + "ship." + harness.attacker.value() + "=actor:" + GUNNER.value() + "\n");
        } catch (IOException failed) {
            throw new AssertionError("could not write the engagement's claim file", failed);
        }
        if (!harness.protection.reload()) {
            throw new IllegalStateException("the engagement's claim file did not reload");
        }
    }

    private void uprateGeneratorAt(ShipKey hull, BlockCell cell) {
        for (ComponentRecord record : List.copyOf(harness.registry.recordsOf(hull))) {
            if (!record.typeId().equals(PowerTypes.GENERATOR)
                    || !record.placement().cell().equals(cell)
                    || !(record.extension().orElse(null) instanceof PowerLinkExtension link)) {
                continue;
            }
            harness.registry.update(
                    record.key(), hull, record.revision(), record.health(), record.operatingState(),
                    Optional.of(new PowerLinkExtension(
                            link.typeId(), WEAPONS_PLANT_WATTS, CascadeHarness.LINK_CAPACITY, link.closed())),
                    ComponentCause.EXPLICIT_MUTATION, harness.world.tick()).orElseThrow();
            return;
        }
        throw new IllegalStateException("no discovered generator at " + cell + " on " + hull);
    }

    private ComponentKey register(
            ShipKey hull, dev.voidcraft.model.component.ComponentTypeId type, BlockCell cell, ModelVector forward,
            Optional<? extends dev.voidcraft.model.component.ComponentExtension> extension) {
        return harness.registry.register(
                hull, type, new ComponentPlacement(cell, forward), new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL, extension.map(value -> value),
                ComponentCause.EXPLICIT_MUTATION, harness.world.tick()).orElseThrow().key();
    }

    private static Optional<ThrusterExtension> thruster() {
        return Optional.of(new ThrusterExtension(
                ThrusterTypes.MANEUVERING_THRUSTER, CascadeHarness.THRUST_NEWTONS,
                ActuatorControlState.ENABLED, 0.0, 0.0, Optional.empty()));
    }

    // -----------------------------------------------------------------
    // Crews
    // -----------------------------------------------------------------

    /**
     * One crew member at one console: a real station, a real session, and the ship they crew.
     *
     * @param actor who is seated
     * @param session their session
     * @param station the console's station
     * @param ship the ship the console is on
     */
    record Seat(ActorKey actor, SessionKey session, StationDescriptor station, ShipKey ship) {

        StationRole role() {
            return station.role();
        }
    }

    /**
     * Stands a crew member at a console and seats them there.
     *
     * <p>The station is bound, the actor is placed at the console's cell through the Ship API, and
     * the session is opened {@code PHYSICAL} through the gateway a console block calls, so the
     * protocol asks the proximity port whether they are really there.
     *
     * @return the seat, or throws with the protocol's own refusal
     */
    Seat board(ActorKey actor, ShipKey ship, StationRole role, BlockCell console) {
        StationDescriptor station = stations.bind(ship, role, console, ControlSharing.EXCLUSIVE, harness.world.tick());
        harness.world.placeActor(ship, actor, console);
        SessionKey session = new SessionKey(10_000L + actor.value(), 1L);
        gateway.openSession(session, actor, harness.world.handleOf(ship), station.id(),
                StationAccessMode.PHYSICAL, harness.world.tick()).orElseThrow();
        Seat seat = new Seat(actor, session, station, ship);
        seats.put(actor, seat);
        return seat;
    }

    /** Takes the seat's exclusive control lease, or throws with the protocol's refusal. */
    void takeLease(Seat seat) {
        gateway.acquire(seat.session(), harness.world.tick()).orElseThrow();
    }

    /**
     * Submits one envelope from a seat through the gateway, exactly as a console block does.
     *
     * @return the submission's acknowledgement; the drain's answer lands in {@link #drained}
     */
    CommandAcknowledgement press(Seat seat, StationCommandKind kind, CommandTarget target, CommandPayload payload) {
        return gateway.submit(new CommandEnvelope(
                seat.session(), nextSequence++, kind, harness.world.handleOf(seat.ship()),
                seat.station().id(), target, payload), harness.world.tick());
    }

    /** A Helm console key: {@link HelmManeuvers#forButton} is what the console block calls. */
    CommandAcknowledgement helm(Seat pilot, HelmManeuvers.Key key) {
        HelmIntent intent = HelmManeuvers.forButton(key.buttonId()).orElseThrow();
        return press(pilot, StationCommandKinds.HELM_SET_INTENT, CommandTarget.NONE,
                new CommandPayload.HelmIntentPayload(intent));
    }

    /**
     * Tactical's Next Target key: the server picks the seat's next designatable contact, as {@code
     * BridgeStationBlockEntity} asks it to.
     *
     * @return the acknowledgement, empty when the seat holds nothing it may designate
     */
    Optional<CommandAcknowledgement> designateNext(Seat gunner) {
        return bridge.nextDesignationToken(gunner.session(), gunner.ship(), gunner.role())
                .map(token -> press(gunner, StationCommandKinds.TARGETING_SELECT, CommandTarget.NONE,
                        new CommandPayload.TargetSelectionPayload(token, java.util.OptionalInt.empty())));
    }

    /** Tactical's Fire key, through {@link TacticalFirePresets} exactly as the console block calls it. */
    TacticalFirePresets.Press fireBeam(Seat gunner) {
        return submit(gunner, TacticalFirePresets.weaponFire(bridge, gunner.ship()));
    }

    /** Tactical's Launch key: Issue #235's guided launch at the seat's own designation. */
    TacticalFirePresets.Press launch(Seat gunner) {
        return submit(gunner, TacticalFirePresets.launch(bridge, gunner.session(), gunner.ship(), gunner.role()));
    }

    private TacticalFirePresets.Press submit(Seat gunner, TacticalFirePresets.Press press) {
        if (press instanceof TacticalFirePresets.Submit submit) {
            lastSubmission = Optional.of(press(gunner, submit.kind(), submit.target(), submit.payload()));
        } else {
            lastSubmission = Optional.empty();
        }
        return press;
    }

    Optional<CommandAcknowledgement> lastSubmission = Optional.empty();

    /** The ship behind a seat's designation, as the console's Launch key reads it. */
    Optional<ShipKey> designatedTargetOf(Seat seat) {
        return bridge.designatedTarget(seat.session(), seat.ship(), seat.role());
    }

    /** The drain answers for one kind, oldest first. */
    List<CommandAcknowledgement> drainedOf(StationCommandKind kind) {
        return drained.stream().filter(ack -> ack.kind().equals(kind)).toList();
    }

    /**
     * Starts a repair on one task with a crew member's hands and the kit's material.
     *
     * @return the repair system's own verdict
     */
    dev.voidcraft.model.repair.RepairResult startRepair(ActorKey actor, dev.voidcraft.model.repair.RepairTask task) {
        return repairs.start(new dev.voidcraft.model.repair.RepairRequest(
                new RepairActionKey(actor, nextRepairAction++), task.id(), task.target()), harness.world.tick());
    }

    /** Moves a crew member aboard a ship to a cell, as a player walking there would. */
    void walk(ActorKey actor, ShipKey ship, BlockCell cell) {
        harness.world.placeActor(ship, actor, cell);
    }

    /**
     * The damage-control locker: the tools and materials a crew carries.
     *
     * <p>The one substitution physical repair needs, and the counterpart of {@code
     * RecordingEntityPort}: {@code FabricRepairInventory} reads a real player's inventory, and a
     * headless harness has no player. It holds real escrow — a reservation removes material, a
     * refund returns it, a consumption keeps it removed — so {@code RepairSystem}'s exactly-once
     * accounting is exercised rather than assumed. It decides nothing about whether a repair is
     * allowed: access is {@link RepairLocationGateway#validateProximity}, the Ship API's verdict.
     */
    static final class CrewKit implements RepairInventoryPort {

        private final Map<BlockTypeId, Integer> stock = new HashMap<>();
        private final Map<RepairActionKey, RepairMaterial> escrow = new HashMap<>();
        private int consumed;
        private int refunded;

        void stock(BlockTypeId type, int count) {
            stock.merge(type, count, Integer::sum);
        }

        int held(BlockTypeId type) {
            return stock.getOrDefault(type, 0);
        }

        int consumed() {
            return consumed;
        }

        int refunded() {
            return refunded;
        }

        @Override
        public Optional<RepairReservation> reserve(RepairActionKey action, RepairToolId tool, RepairMaterial material) {
            int held = stock.getOrDefault(material.type(), 0);
            if (held < material.count()) {
                return Optional.empty();
            }
            stock.put(material.type(), held - material.count());
            escrow.put(action, material);
            return Optional.of(new RepairReservation(action));
        }

        @Override
        public void consume(RepairReservation reservation) {
            if (escrow.remove(reservation.action()) != null) {
                consumed++;
            }
        }

        @Override
        public void refund(RepairReservation reservation) {
            RepairMaterial material = escrow.remove(reservation.action());
            if (material != null) {
                stock.merge(material.type(), material.count(), Integer::sum);
                refunded++;
            }
        }
    }
}
