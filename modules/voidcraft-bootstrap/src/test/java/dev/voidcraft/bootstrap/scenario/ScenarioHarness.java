package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.atmosphere.AtmosphereTickDriver;
import dev.voidcraft.application.component.ComponentTickDriver;
import dev.voidcraft.application.damage.DamageProtectionRuntime;
import dev.voidcraft.application.damage.DamageTickDriver;
import dev.voidcraft.application.helm.FlightTickDriver;
import dev.voidcraft.application.power.PowerTickDriver;
import dev.voidcraft.application.repair.RepairTickDriver;
import dev.voidcraft.application.sensor.SensorTickDriver;
import dev.voidcraft.application.shield.ShieldTickDriver;
import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.application.station.StationTickDriver;
import dev.voidcraft.bootstrap.bridge.BridgeStatusSourceImpl;
import dev.voidcraft.domain.alert.ShipAlertConditions;
import dev.voidcraft.domain.alert.ShipAlertFeed;
import dev.voidcraft.domain.alert.ShipAlertSystem;
import dev.voidcraft.domain.atmosphere.AirlockSystem;
import dev.voidcraft.domain.atmosphere.AirlockTuning;
import dev.voidcraft.domain.atmosphere.AtmosphereDiscoveryRules;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.CompartmentAtmosphereSystem;
import dev.voidcraft.domain.atmosphere.CompartmentTopologyBudgets;
import dev.voidcraft.domain.atmosphere.CompartmentTopologyScheduler;
import dev.voidcraft.domain.atmosphere.CompartmentTopologySystem;
import dev.voidcraft.domain.atmosphere.DecompressionSystem;
import dev.voidcraft.domain.atmosphere.DecompressionTuning;
import dev.voidcraft.domain.atmosphere.ProductionSealCatalog;
import dev.voidcraft.domain.atmosphere.RegionGraphEngine;
import dev.voidcraft.domain.bridge.BridgeAlertSystem;
import dev.voidcraft.domain.combat.ShipCombatStatusSystem;
import dev.voidcraft.domain.condition.ComponentConditionLedger;
import dev.voidcraft.domain.condition.ShipConditionSystem;
import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.domain.component.ComponentCommands;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.damage.ServerAutomationActors;
import dev.voidcraft.domain.ewar.EwarTypes;
import dev.voidcraft.domain.hazard.CompartmentHazardEnvironment;
import dev.voidcraft.domain.hazard.HazardFuelCatalog;
import dev.voidcraft.domain.hazard.HazardSystem;
import dev.voidcraft.domain.hazard.ShipBlockHazardBlockDamagePort;
import dev.voidcraft.domain.hazard.ShipBlockHazardSpreadPort;
import dev.voidcraft.domain.helm.HelmCommands;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.helm.PhysicsResultIngestor;
import dev.voidcraft.domain.iff.IffAssessor;
import dev.voidcraft.domain.iff.IffTuning;
import dev.voidcraft.domain.launcher.LauncherDiscoveryRules;
import dev.voidcraft.domain.launcher.LauncherMagazineAssociationSystem;
import dev.voidcraft.domain.launcher.LauncherSystem;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.lock.LockRegistry;
import dev.voidcraft.domain.lock.LockSystem;
import dev.voidcraft.domain.pointdefense.PointDefenseDiscoveryRules;
import dev.voidcraft.domain.pointdefense.PointDefenseSystem;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerAllocationCommands;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerCommands;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.ReactorCommands;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.projectile.ProjectileRegistry;
import dev.voidcraft.domain.projectile.ProjectileSystem;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.propulsion.ThrusterDiscoveryRules;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.repair.RepairInventoryPort;
import dev.voidcraft.domain.repair.RepairSystem;
import dev.voidcraft.domain.repair.RepairTuning;
import dev.voidcraft.domain.sensor.CombatStatusTruthContributor;
import dev.voidcraft.domain.sensor.ComponentTruthContributor;
import dev.voidcraft.domain.sensor.DiscoveredSubsystems;
import dev.voidcraft.domain.sensor.HullExtentSource;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverDirectory;
import dev.voidcraft.domain.sensor.PhysicalTruthAssembler;
import dev.voidcraft.domain.sensor.SensorDiscoveryRules;
import dev.voidcraft.domain.sensor.SensorEnvironment;
import dev.voidcraft.domain.sensor.SensorObserverSync;
import dev.voidcraft.domain.sensor.SensorPowerPort;
import dev.voidcraft.domain.sensor.SensorSuiteIndex;
import dev.voidcraft.domain.sensor.SensorSweep;
import dev.voidcraft.domain.sensor.SensorSweepBudget;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.sensor.ShieldSnapshotSource;
import dev.voidcraft.domain.sensor.ShieldTruthContributor;
import dev.voidcraft.domain.sensor.ShipDirectorySensorWorldView;
import dev.voidcraft.domain.sensor.ShipEmissionSource;
import dev.voidcraft.domain.sensor.SpoofOverlay;
import dev.voidcraft.domain.sensor.SubsystemCatalog;
import dev.voidcraft.domain.shield.ShieldDiscoveryRules;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.station.AirlockCycleHandler;
import dev.voidcraft.domain.station.AirlockOverrideHandler;
import dev.voidcraft.domain.station.AtmosphereDoorHandler;
import dev.voidcraft.domain.station.EwarModeHandler;
import dev.voidcraft.domain.navigation.NavTargetRegistry;
import dev.voidcraft.domain.navigation.NavigableContacts;
import dev.voidcraft.domain.station.AutopilotHandler;
import dev.voidcraft.domain.station.HelmIntentHandler;
import dev.voidcraft.domain.station.HelmPowerDistributionHandler;
import dev.voidcraft.domain.station.HelmThrottleHandler;
import dev.voidcraft.domain.station.NavTargetHandler;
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
import dev.voidcraft.domain.station.FireControlModeHandler;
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
import dev.voidcraft.domain.station.TargetSelectionHandler;
import dev.voidcraft.domain.station.WeaponFireHandler;
import dev.voidcraft.domain.targeting.KnowledgeLockQualityProvider;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.domain.targeting.TargetSolutionService;
import dev.voidcraft.domain.targeting.TargetSolutionTuning;
import dev.voidcraft.domain.viewscreen.HullCameraPowerPort;
import dev.voidcraft.domain.viewscreen.HullCameraTypes;
import dev.voidcraft.domain.weapon.WeaponDiscoveryRules;
import dev.voidcraft.domain.weapon.WeaponSystem;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.atmosphere.AtmosphereTuning;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.hazard.HazardTuning;
import dev.voidcraft.model.lock.LockTuning;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.EmissionTuning;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.ScanThresholds;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * The production systems a scenario acts through, composed in-process over the fake adapter in
 * {@code VoidcraftBootstrap}'s order, and stepped in its phase order over every active ship.
 *
 * <p>Built for ADR-0058's in-process integration test, beside Issue #31's {@code CascadeHarness},
 * which is fixed to its own two ships. This one composes every discovery rule the live server
 * registers, so every component a scenario fights with is authored from a placed block exactly as
 * on a live server, and loops every phase over every active ship exactly as
 * {@code VoidcraftBootstrap.startTick}/{@code endTick} do.
 *
 * <p><b>What it substitutes, and nothing else.</b>
 * <ul>
 *   <li>The Valkyrien Skies ship is the fake adapter's: a plate becomes a fake ship on the next
 *       tick, its frame is re-anchored at its blocks' centre of mass after every structural change
 *       (as the engine keeps its transform at the centre of mass), and it does not move unless a
 *       test asks the fake to integrate its wrench.
 *   <li>A console block has no block entity here, so {@link #bindConsoles} does what
 *       {@code BridgeStationBlockEntity} does each tick: it asks the same
 *       {@link StationGateway#bindPlacedStation} to bind a station at each console block's cell.
 *   <li>Players do not exist, so the player repair port refuses everyone and the player inventory
 *       holds nothing; only the scenario's own enlisted crew can repair, through the roster.
 *   <li>Persistence and replication to clients are not composed. Ship alerts are refreshed at the
 *       replication hook's cadence from {@code ShipAlertConditions}, as production does.
 * </ul>
 */
final class ScenarioHarness {

    /**
     * The blocks a console authors a station from, with the role and sharing the block declares. The Computer
     * Station is {@code BridgeRegistrations}' {@code COMPUTER_STATION_BLOCK}: role {@code voidcraft:computer},
     * shared (ADR-0136 D3).
     */
    static final Map<BlockTypeId, StationRole> CONSOLES = Map.ofEntries(
            Map.entry(ScenarioHulls.HELM_CONSOLE, StationRoles.HELM),
            Map.entry(ScenarioHulls.TACTICAL_CONSOLE, StationRoles.TACTICAL),
            Map.entry(ScenarioHulls.ENGINEERING_CONSOLE, StationRoles.ENGINEERING),
            Map.entry(ScenarioHulls.DAMAGE_CONTROL_CONSOLE, StationRoles.DAMAGE_CONTROL),
            Map.entry(EndeavourHull.SCIENCE_CONSOLE, StationRoles.SCIENCE),
            Map.entry(EndeavourHull.CAPTAIN_CONSOLE, StationRoles.CAPTAIN),
            Map.entry(EndeavourHull.VIEWSCREEN_CONSOLE, StationRoles.VIEWSCREEN),
            Map.entry(EndeavourHull.OPERATIONS_CONSOLE, StationRoles.OPERATIONS),
            Map.entry(HalcyonHull.CONN_SEAT, StationRoles.CONN),
            Map.entry(ScenarioHulls.COMPUTER_STATION, StationRoles.COMPUTER),
            Map.entry(ScenarioHulls.AUTOMATION_CONSOLE, StationRoles.AUTOMATION),
            Map.entry(ScenarioHulls.DEFENSE_CONSOLE, StationRoles.DEFENSE),
            Map.entry(ScenarioHulls.TRANSPORTER_CONSOLE, StationRoles.TRANSPORTER));

    static final Map<StationRole, ControlSharing> SHARING = Map.ofEntries(
            Map.entry(StationRoles.HELM, ControlSharing.EXCLUSIVE),
            Map.entry(StationRoles.TACTICAL, ControlSharing.EXCLUSIVE),
            Map.entry(StationRoles.ENGINEERING, ControlSharing.SHARED),
            Map.entry(StationRoles.DAMAGE_CONTROL, ControlSharing.SHARED),
            Map.entry(StationRoles.SCIENCE, ControlSharing.SHARED),
            Map.entry(StationRoles.CAPTAIN, ControlSharing.EXCLUSIVE),
            Map.entry(StationRoles.VIEWSCREEN, ControlSharing.SHARED),
            Map.entry(StationRoles.OPERATIONS, ControlSharing.SHARED),
            Map.entry(StationRoles.CONN, ControlSharing.EXCLUSIVE),
            Map.entry(StationRoles.COMPUTER, ControlSharing.SHARED),
            Map.entry(StationRoles.AUTOMATION, ControlSharing.SHARED),
            Map.entry(StationRoles.DEFENSE, ControlSharing.EXCLUSIVE),
            Map.entry(StationRoles.TRANSPORTER, ControlSharing.EXCLUSIVE));

    /**
     * Nobody stands in a scenario's ships: the crews hold server seats and have no bodies, so there
     * is nothing for decompression to push. A live server's entity index would answer the same.
     */
    static final dev.voidcraft.domain.atmosphere.DecompressionEntityPort NO_ENTITIES =
            new dev.voidcraft.domain.atmosphere.DecompressionEntityPort() {
                @Override
                public dev.voidcraft.domain.atmosphere.DecompressionCandidateBatch candidates(
                        ShipHandle ship, dev.voidcraft.model.space.ShipFrame frame,
                        dev.voidcraft.model.space.ModelPoint source, double radiusMetres, int limit) {
                    return new dev.voidcraft.domain.atmosphere.DecompressionCandidateBatch(List.of(), false);
                }

                @Override
                public boolean bulkheadObstructed(ShipHandle ship, dev.voidcraft.model.space.ShipFrame frame,
                        BlockCell cell) {
                    return false;
                }

                @Override
                public boolean applyVelocityChange(ShipHandle ship, dev.voidcraft.model.space.ShipFrame frame,
                        dev.voidcraft.model.atmosphere.DecompressionEntityKey entity,
                        dev.voidcraft.model.space.ModelVector velocityChangeModel) {
                    return false;
                }
            };

    final FakeShipWorld world = new FakeShipWorld();
    /** Issue #314: the side of every match ship, read by IFF, protection, stations and ENGAGE ALL alike. */
    final dev.voidcraft.domain.match.MatchSideRegistry sides = new dev.voidcraft.domain.match.MatchSideRegistry();
    /** The main viewer's per-ship selections, as the live server composes them (ADR-0078). */
    final dev.voidcraft.domain.viewscreen.ViewerSelectionBook viewerSelections =
            new dev.voidcraft.domain.viewscreen.ViewerSelectionBook();
    final BoundedCausalJournal journal = new BoundedCausalJournal(CausalJournalLimits.patrol());
    final ComponentRegistry registry;
    final IncrementalComponentDiscovery discovery;
    final ComponentTickDriver components;
    final PropulsionSystem propulsion;
    final HelmSystem helm;
    final HelmCommands helmCommands;
    final FlightTickDriver flight;
    final ShieldSystem shields;
    final PowerNetworkSystem power;
    final PowerAllocationSystem allocation;
    /**
     * Whether each ship's computer works (ADR-0136 D2), composed as {@code LumenRuntime} composes it: from the
     * component index and the last allocation, with Lumen switched on.
     */
    final dev.voidcraft.domain.computer.ShipComputers computers;
    final ReactorThermalSystem reactors;
    final PowerTickDriver powerDriver;
    final ProjectileRegistry projectileRegistry = new ProjectileRegistry();
    final KnowledgeLedger knowledge = new KnowledgeLedger(KnowledgeBudget.PATROL, DecayPolicy.DEFAULT);
    final ShipAlertSystem shipAlerts = new ShipAlertSystem();
    final ShipAlertFeed alertFeed;
    final ShieldPowerSystem shieldPower;
    final ShieldTickDriver shieldDriver;
    final DamageProtectionRuntime protection;
    final DamageState damageState = new DamageState(DamageRuntimeConfig.defaults());
    final DamageEngine damage;
    /** ADR-0148, composed exactly as VoidcraftBootstrap composes it. */
    final dev.voidcraft.domain.hullfield.HullFieldSystem hullFields;
    /**
     * ADR-0152: the transporter installations and operations, powered as production powers them. The harness has no
     * players, so its passenger port names nobody and nothing is ever moved here; the same-ship transport itself is
     * {@code TransporterSameShipIntegrationTest}'s.
     */
    final dev.voidcraft.domain.transporter.TransportOperations transporters;
    final dev.voidcraft.domain.hullfield.ExteriorShellService hullShells;
    /** ADR-0134's silhouettes, which ADR-0095 Amendment 1's circles are drawn round, as the server wires them. */
    final dev.voidcraft.domain.sensor.silhouette.HullSilhouetteService hullSilhouettes;
    final DamageTickDriver damageDriver;
    final CompartmentTopologySystem atmosphere;
    final CompartmentAtmosphereSystem gas;
    final AtmosphereTickDriver atmosphereDriver;
    final DecompressionSystem decompression;
    final AirlockSystem airlocks;
    /** ADR-0049 D8: doors for people, observed where production observes them, in P3. */
    final dev.voidcraft.domain.atmosphere.CrewDoorSystem crewDoors;
    /**
     * Who a test has standing aboard each ship, feet in her own frame: the harness's stand-in for the
     * players {@code CrewDoorHook} finds aboard with {@code shipCarrying}.
     */
    final java.util.Map<ShipKey, List<dev.voidcraft.domain.atmosphere.CrewDoorSystem.Crew>> crewAboard =
            new java.util.HashMap<>();
    /** Everything the crew door path told anyone, oldest first. */
    final List<dev.voidcraft.domain.atmosphere.CrewDoorSystem.Notice> doorNotices = new ArrayList<>();
    /** How many door entries the crew door path looked at for each ship on the last tick. */
    final java.util.Map<ShipKey, Integer> crewDoorsExamined = new java.util.HashMap<>();
    final HazardSystem hazards;
    final ScenarioCrewRoster roster = new ScenarioCrewRoster();
    final RepairSystem repairs;
    final RepairTickDriver repairDriver;
    final dev.voidcraft.domain.drone.RepairDroneSystem drones;
    final dev.voidcraft.domain.surface.HullSurfaceIndex droneSurface;
    final ScenarioDroneCargo droneCargo = new ScenarioDroneCargo();
    /**
     * The players' repair access port (FabricRepairAccess on a server): refuses everyone unless a test installs the
     * rule it exercises, such as Issue #316's match crew rule.
     */
    dev.voidcraft.domain.repair.RepairAccessPort playerRepairAccess =
            (action, task) -> Optional.of(RepairFaultCode.INTERRUPTED);
    /** The players' inventories (FabricRepairInventory on a server): hold nothing unless a test installs some. */
    RepairInventoryPort playerRepairInventory;
    /** ADR-0112: the shared crew framework, and its tick in P3 after every automation. */
    final dev.voidcraft.domain.crew.CrewSystem crew;
    final dev.voidcraft.application.crew.CrewTickDriver crewDriver;
    final ServerAutomationActors automationActors;
    final WeaponSystem weapons;
    final dev.voidcraft.domain.tractor.TractorSystem tractors;
    final TargetDesignationRegistry targetDesignations = new TargetDesignationRegistry();
    final NavTargetRegistry navTargets = new NavTargetRegistry();
    final NavigableContacts navigableContacts = new NavigableContacts(knowledge, navTargets);
    /** ADR-0095: every ship's hull box, the shield field box placed by its frame. */
    dev.voidcraft.domain.navigation.HullBoxes hullBoxes = dev.voidcraft.domain.navigation.HullBoxes.NONE;
    final LockRegistry lockRegistry = new LockRegistry(LockTuning.DEFAULT);
    final IffAssessor iff;
    final DiscoveredSubsystems discoveredSubsystems =
            new DiscoveredSubsystems(SensorSweepBudget.DEFAULT.analysedTargetsPerObserver());
    final SpoofOverlay spoofOverlay = new SpoofOverlay();
    final SensorSweep sensorSweep;
    final TargetSolutionService targetSolutions;
    final LockSystem locks;
    final LauncherSystem launchers;
    final LauncherMagazineAssociationSystem magazineAssociation;
    final ProjectileSystem projectiles;
    /** ADR-0151, composed as VoidcraftBootstrap composes it; the world beyond the hulls is unloaded. */
    final dev.voidcraft.domain.weapon.NullstarDetonationSystem nullstar;
    final dev.voidcraft.application.weapon.NullstarWaveScheduler nullstarWaves;
    final PointDefenseSystem pointDefense;
    final StationRegistry stations = new StationRegistry();
    final StationProtocol stationProtocol;
    final StationCommandBus stationBus;
    /** The Flight token's bridge, and the Captain's console claims composed on it (ADR-0132). */
    final HelmLeaseBridge helmLeases;
    final dev.voidcraft.domain.station.ConsoleClaims consoleClaims;
    final StationTickDriver stationDriver;
    final StationGateway stationGateway;
    final SensorTickDriver sensorDriver;
    final BridgeAlertSystem bridgeAlerts;
    final ComponentConditionLedger conditionLedger;
    final ShipConditionSystem shipConditions;
    /** ADR-0180: the environmental engine and the stars it samples, off until a test installs them. */
    dev.voidcraft.bootstrap.environment.EnvironmentHost environment;
    dev.voidcraft.domain.space.CelestialRegistry environmentStars;
    final ShipCombatStatusSystem combatStatus;
    final ShipConditionSystem.BreachCells breachCells;
    private final java.util.Map<ShipKey, dev.voidcraft.model.condition.ShipCondition> handedConditions =
            new java.util.LinkedHashMap<>();
    final BridgeStatusSourceImpl bridgeStatus;
    final ShipAlertConditions alertConditions;
    final ScenarioDamageLedger scenarioDamage = new ScenarioDamageLedger();
    final ScenarioSystems systems;
    /** Plan section 7.3, step 4: the rooms each hull's generator named, as a build registers them. */
    final dev.voidcraft.domain.transporter.ShipRoomNames roomNames =
            new dev.voidcraft.domain.transporter.ShipRoomNames();
    /** ADR-0067: what became of each seat's presses, wired exactly as VoidcraftBootstrap wires it. */
    final dev.voidcraft.domain.firecontrol.FireResultLedger fireResults;
    final dev.voidcraft.domain.firecontrol.WeaponBankIndex weaponBanks;
    /** ADR-0087's ENGAGE ALL orders, and the automation that acts on them, wired as VoidcraftBootstrap wires them. */
    final dev.voidcraft.domain.automation.EngagementOrders engagementOrders =
            new dev.voidcraft.domain.automation.EngagementOrders();
    final dev.voidcraft.application.automation.EngageAllAutomation engageAll;
    /**
     * ADR-0187 D18: the warp runtime the Helm's warp, SLIPSTREAM and INTERCEPT handlers order, and what ENGAGE ALL's
     * follow through warp reads; none (as before) until a test sets them.
     */
    dev.voidcraft.domain.warp.WarpCommands warpCommands;
    dev.voidcraft.application.automation.WarpFollowing warpFollowing =
            dev.voidcraft.application.automation.WarpFollowing.NONE;
    final dev.voidcraft.application.automation.CourseKeeper courseKeeper;
    final dev.voidcraft.application.automation.ReturnFireAutomation returnFire;
    /** ADR-0147, composed as VoidcraftBootstrap composes it. */
    final dev.voidcraft.domain.automation.ShipAutomationBook automationBook =
            new dev.voidcraft.domain.automation.ShipAutomationBook();
    final dev.voidcraft.application.automation.ShipAutomationRules automationRules;

    /**
     * The hangar service ADR-0076's tests compose over these systems, ticked where production ticks
     * it: after the scenario manager, in P3.
     */
    HangarService hangars;
    /** Ticked after the scenario and the hangars, as the composition root ticks it. */
    ShipSpawnService spawns;
    /** Issue #313: the match runtime, ticked after the scenario manager, as the composition root ticks it. */
    dev.voidcraft.bootstrap.match.MatchRuntime match;

    /** Every drain answer, oldest first. */
    final List<CommandAcknowledgement> drained = new ArrayList<>();

    private final Map<ShipKey, Integer> blockCounts = new LinkedHashMap<>();

    /**
     * Whether a re-anchored ship also takes its blocks' inertia tensor
     * ({@link FakeShipWorld#inertiaFromBlocks}) instead of the fake's one-metre-cube default. Off
     * unless a test asks: the scenarios' own tests were tuned against the default, and a tractor
     * beam's effective mass is the first thing here that a hull's length changes.
     */
    boolean blockInertia;

    /**
     * How each block type is weighed when a ship is re-anchored, or null for the uniform 500 kg every
     * scenario test was tuned against. {@link #ENGINE_MASSES} weighs them as Valkyrien Skies does, which
     * a test needs when a fixed thrust rating or a friction force must mean what it means live.
     */
    java.util.function.ToDoubleFunction<BlockTypeId> blockMass;

    /**
     * Physics steps per server tick. One by default, which every earlier test was tuned against; the
     * engine takes three (ADR-0011: 1/60 s steps under a 1/20 s tick), so a hull covers three times the
     * ground per tick live that it covers here by default.
     */
    int physicsStepsPerTick = 1;

    /**
     * Valkyrien Skies' own block masses ({@code vs_mass}): stone 2,500 kg, and 1,000 kg for a block it
     * does not list, which every Voidcraft block is. The masses {@code EnemyHullDressingTest} uses.
     */
    static final java.util.function.ToDoubleFunction<BlockTypeId> ENGINE_MASSES =
            type -> type.equals(ScenarioHulls.STONE) ? 2_500.0 : 1_000.0;

    ScenarioHarness() {
        this(dev.voidcraft.application.damage.UnclaimedShips.PROTECTED);
    }

    /**
     * @param unclaimed what a ship no claim names answers: production's default is {@code OPEN}
     *     (ADR-0067 D6); the scenarios' own tests keep Issue #23's {@code PROTECTED}, since every
     *     ship they fight is scoped-claimed anyway
     */
    ScenarioHarness(dev.voidcraft.application.damage.UnclaimedShips unclaimed) {
        // Published thrust moves the hull, so a Helm burn is a maneuver here as it is live.
        world.integratePublishedWrenches(true);
        // Standing in for the packed-ice pad's friction: live, All Stop leaves a hull with no
        // reverse thrust to friction, and it comes to rest within a couple of seconds.
        world.linearDamping(1.5);
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        types.register(ShieldEmitterTypes.emitterDescriptor());
        ThrusterTypes.registerInto(types);
        PowerTypes.registerInto(types);
        WeaponTypes.registerInto(types);
        AtmosphereTypes.registerInto(types);
        LauncherTypes.registerInto(types);
        PointDefenseTypes.registerInto(types);
        SensorTypes.registerInto(types);
        EwarTypes.registerInto(types);
        HullCameraTypes.registerInto(types);
        // Turbolift pads, registered as VoidcraftBootstrap registers them: until the USS Cosco (Issue #279)
        // waited for hers, no in-process scenario noticed they were missing.
        dev.voidcraft.domain.transit.TurboliftTypes.registerInto(types);
        dev.voidcraft.domain.gravity.GravityGeneratorTypes.registerInto(types);
        dev.voidcraft.domain.warp.WarpCoilTypes.registerInto(types);
        dev.voidcraft.domain.warp.WarpDriveCoreTypes.registerInto(types);
        dev.voidcraft.domain.sensor.WarpScannerTypes.registerInto(types);
        // ADR-0136 D2: the ship computer's core, registered beside gravity as VoidcraftBootstrap registers it.
        dev.voidcraft.domain.computer.ComputerCoreTypes.registerInto(types);
        dev.voidcraft.domain.hangar.HangarConsoleTypes.registerInto(types);
        dev.voidcraft.domain.tractor.TractorTypes.registerInto(types);
        dev.voidcraft.domain.hullfield.HullFieldTypes.registerInto(types);
        dev.voidcraft.domain.transporter.TransporterTypes.registerInto(types);
        dev.voidcraft.domain.hullfield.CloakingDeviceTypes.registerInto(types);
        registry = new ComponentRegistry(types);
        propulsion = new PropulsionSystem(registry, Optional.of(journal));
        helm = new HelmSystem(propulsion, new PropulsionCommands(propulsion, registry), Optional.empty(),
                navigableContacts);
        flight = new FlightTickDriver(helm, propulsion, new PhysicsResultIngestor(propulsion));
        registry.addListener(propulsion);
        world.lifecycle().addLifecycleListener(propulsion);
        world.lifecycle().addLifecycleListener(helm);
        world.lifecycle().addLifecycleListener(flight);

        ComponentDiscoveryCatalog rules = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(rules);
        AtmosphereDiscoveryRules.registerInto(rules);
        dev.voidcraft.domain.ewar.EwarDiscoveryRules.registerInto(rules);
        dev.voidcraft.domain.viewscreen.HullCameraDiscoveryRules.registerInto(rules);
        dev.voidcraft.domain.transit.TurboliftDiscoveryRules.registerInto(rules);
        dev.voidcraft.domain.gravity.GravityGeneratorDiscoveryRules.registerInto(rules);
        dev.voidcraft.domain.warp.WarpCoilTypes.registerDiscoveryInto(rules);
        dev.voidcraft.domain.warp.WarpDriveCoreTypes.registerDiscoveryInto(rules);
        dev.voidcraft.domain.sensor.WarpScannerTypes.registerDiscoveryInto(rules);
        dev.voidcraft.domain.computer.ComputerCoreDiscoveryRules.registerInto(rules);
        dev.voidcraft.domain.hangar.HangarConsoleDiscoveryRules.registerInto(rules);
        ThrusterDiscoveryRules.registerInto(rules);
        ShieldDiscoveryRules.registerInto(rules);
        SensorDiscoveryRules.registerInto(rules);
        WeaponDiscoveryRules.registerInto(rules);
        LauncherDiscoveryRules.registerInto(rules);
        PointDefenseDiscoveryRules.registerInto(rules);
        dev.voidcraft.domain.tractor.TractorDiscoveryRules.registerInto(rules);
        dev.voidcraft.domain.hullfield.HullFieldDiscoveryRules.registerInto(rules);
        dev.voidcraft.domain.transporter.TransporterDiscoveryRules.registerInto(rules);
        // The live block port reads whole sections (ADR-0069); the in-process stand-in does too.
        world.sectionReads(true);
        discovery = new IncrementalComponentDiscovery(registry, rules, world.blocks(), world.lifecycle());
        discovery.useVacantFillers(dev.voidcraft.domain.hullfield.HullFieldTypes.BREACH_FIELD_BLOCK::equals);
        components = new ComponentTickDriver(discovery, 8_192, 512);

        shields = new ShieldSystem(registry, Optional.of(journal), Optional.of(world.blocks()));
        registry.addListener(shields);
        world.lifecycle().addLifecycleListener(shields);
        world.blocks().addStructureListener(shields);
        power = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(java.util.List.of(PowerTopologyBudgets.tierS(),
                        PowerTopologyBudgets.tierL(), PowerTopologyBudgets.tierM()), SpanningForestEngine::new),
                Optional.of(journal));
        allocation = new PowerAllocationSystem(registry, power, Optional.of(journal));
        computers = new dev.voidcraft.domain.computer.ShipComputers(registry,
                dev.voidcraft.domain.computer.ComputerPowerPort.ofAllocation(allocation), () -> true);
        reactors = new ReactorThermalSystem(registry, power, allocation, ReactorTuning.defaults(),
                Optional.of(journal));
        allocation.governGeneration(reactors);
        // ADR-0098, wired as VoidcraftBootstrap wires it.
        allocation.useDistribution(helm);
        propulsion.useDistribution(helm);

        alertFeed = new ShipAlertFeed(
                shipAlerts,
                ShipAlertFeed.detectedTargets(key -> projectileRegistry.get(key).value(), knowledge),
                observer -> knowledge.knowledgeOf(observer).map(held -> held.context().ship()));
        shieldPower = new ShieldPowerSystem(
                registry, shields, allocation, power, ShieldTuning.defaults(),
                ShieldFrequencyTuning.defaults(), Optional.of(journal),
                Optional.of(dev.voidcraft.bootstrap.alert.HookFanout.shields(alertFeed, scenarioDamage)));
        world.lifecycle().addLifecycleListener(shieldPower);
        shieldDriver = new ShieldTickDriver(shieldPower);
        try {
            Path claims = Files.createTempFile("voidcraft-scenario-claims-", ".txt");
            Files.deleteIfExists(claims);
            protection = new DamageProtectionRuntime(claims, unclaimed, sides);
            protection.reload();
        } catch (IOException failed) {
            throw new AssertionError("could not prepare the claim file location", failed);
        }
        damage = new DamageEngine(
                world.directory(), world.state(), world.blocks(), registry, shields, shieldPower,
                ProductionMaterialCatalog.create(), DamageConfig.defaults(DamageTier.S), protection.policy(),
                damageState,
                new dev.voidcraft.domain.component.BoundedInvalidationQueue(256), Optional.of(journal));
        damageDriver = new DamageTickDriver(damage);
        world.lifecycle().addLifecycleListener(damage);
        damage.addCommitObserver(scenarioDamage);

        atmosphere = new CompartmentTopologySystem(
                new CompartmentTopologyScheduler(java.util.List.of(CompartmentTopologyBudgets.tierS(),
                        CompartmentTopologyBudgets.tierL(), CompartmentTopologyBudgets.tierM()),
                        RegionGraphEngine::new),
                ProductionSealCatalog.create(), world.blocks(), registry, Optional.of(journal),
                CompartmentTopologySystem.DEFAULT_LOOSE_CELL_CAPACITY,
                CompartmentTopologySystem.DEFAULT_PENDING_REGION_CAPACITY);
        world.blocks().addStructureListener(atmosphere);
        world.lifecycle().addLifecycleListener(atmosphere);
        registry.addListener(atmosphere);
        damage.addCommitObserver(atmosphere);
        damage.addCommitObserver(alertFeed);
        hullShells = new dev.voidcraft.domain.hullfield.ExteriorShellService(world.directory(), world.blocks());
        world.blocks().addStructureListener(hullShells);
        hullSilhouettes = new dev.voidcraft.domain.sensor.silhouette.HullSilhouetteService(world.directory(),
                world.blocks());
        world.blocks().addStructureListener(hullSilhouettes);
        hullFields = dev.voidcraft.bootstrap.defense.HullFieldWiring.compose(world.directory(), world.blocks(),
                registry, hullShells, allocation, helm, shields, shieldPower, propulsion, atmosphere);
        world.blocks().addStructureListener(hullFields);
        world.lifecycle().addLifecycleListener(hullFields);
        damage.addCommitObserver(hullFields);
        damage.useHullFields(hullFields);
        discovery.useVacantCells(hullFields::ownsHole);
        hullFields.forbidStealthWhere(ship -> sides.sideOf(ship).isPresent());
        transporters = dev.voidcraft.bootstrap.transporter.HarnessTransporters.of(registry, allocation,
                world.state(), world.blocks(), Optional.of(world.directory()));
        gas = new CompartmentAtmosphereSystem(atmosphere, registry, allocation, AtmosphereTuning.defaults(),
                Optional.of(journal));
        world.lifecycle().addLifecycleListener(gas);
        allocation.rateLifeSupport(grade -> dev.voidcraft.model.atmosphere.LifeSupportMath.wattsFor(gas.tuning(),
                grade));
        atmosphereDriver = new AtmosphereTickDriver(atmosphere, gas, 4_096);
        decompression = new DecompressionSystem(registry, atmosphere, atmosphere, gas, allocation, world.state(),
                NO_ENTITIES, DecompressionTuning.defaults());
        world.lifecycle().addLifecycleListener(decompression);
        airlocks = new AirlockSystem(registry, atmosphere, gas, allocation, decompression, decompression,
                AirlockTuning.defaults(), DecompressionTuning.defaults().pressureInterlockThresholdPascals());
        world.lifecycle().addLifecycleListener(airlocks);
        crewDoors = new dev.voidcraft.domain.atmosphere.CrewDoorSystem(registry, decompression);
        registry.addListener(crewDoors);
        world.lifecycle().addLifecycleListener(crewDoors);
        RepairSystem[] burnRepairs = new RepairSystem[1];
        hazards = new HazardSystem(
                HazardTuning.defaults(),
                new CompartmentHazardEnvironment(atmosphere, gas),
                new ShipBlockHazardSpreadPort(world.blocks(), HazardFuelCatalog.defaults()),
                Optional.of(registry),
                Optional.of(new ShipBlockHazardBlockDamagePort(
                        world.blocks(), HazardFuelCatalog.defaults(), damage::nextBlockPlanId,
                        Optional.of((ship, burned) -> {
                            if (burnRepairs[0] != null) {
                                burnRepairs[0].reportDestroyedBlocks(ship, burned, "hazard:fire", world.tick());
                            }
                        }))));
        world.lifecycle().addLifecycleListener(hazards);
        damage.addCommitObserver(hazards);
        registry.addListener(hazards);

        // Nobody here is a player: the player port refuses everyone and holds nothing, so only the
        // roster's enlisted crew can repair, exactly as on a live server with no player nearby.
        playerRepairInventory = new RepairInventoryPort() {
            @Override
            public Optional<dev.voidcraft.model.repair.RepairReservation> reserve(
                    dev.voidcraft.model.repair.RepairActionKey action,
                    dev.voidcraft.model.repair.RepairToolId tool,
                    dev.voidcraft.model.repair.RepairMaterial material) {
                return Optional.empty();
            }

            @Override
            public void consume(dev.voidcraft.model.repair.RepairReservation reservation) {
            }

            @Override
            public void refund(dev.voidcraft.model.repair.RepairReservation reservation) {
            }
        };
        var lateRepairBoard = new RepairSystem[1];
        droneSurface = new dev.voidcraft.domain.surface.HullSurfaceIndex(world.directory(), world.blocks());
        world.blocks().addStructureListener(droneSurface);
        damage.addCommitObserver(droneSurface);
        drones = new dev.voidcraft.domain.drone.RepairDroneSystem(
                dev.voidcraft.domain.drone.RepairDroneTuning.defaults(),
                dev.voidcraft.domain.drone.DroneRepairBoard.late(() -> lateRepairBoard[0]),
                new dev.voidcraft.domain.drone.DroneTaskTiers(key -> registry.get(key).value()
                        .map(dev.voidcraft.model.component.ComponentRecord::typeId)),
                new dev.voidcraft.domain.drone.DroneNavigator(new dev.voidcraft.domain.drone.HullSurfaceAirspace(
                        droneSurface)), (ship, bay, watts, tick) -> bay.powerConsumer().flatMap(consumer ->
                        allocation.last(ship).flatMap(view -> view.attachedFraction(consumer)))
                        .filter(fraction -> fraction >= 0.5).isPresent(), droneCargo,
                dev.voidcraft.domain.drone.DroneThreatPort.NONE, dev.voidcraft.domain.drone.DroneBayDoorPort.APERTURE,
                new dev.voidcraft.domain.drone.DroneFleetBattleLock(sides));
        drones.watchBayFeeds(registry, world.blocks());
        sides.addListener(drones);
        world.lifecycle().addLifecycleListener(drones);
        damage.addCommitObserver(drones);
        repairs = new RepairSystem(
                RepairTuning.defaults(), world.blocks(), registry,
                new dev.voidcraft.domain.drone.DroneActorRoster(drones).accessBefore(
                        dev.voidcraft.bootstrap.match.MatchRepairAccess.of(sides, (a, t) -> Optional.empty(),
                                (a, t) -> Optional.empty()),
                        roster.accessBefore((action, task) -> playerRepairAccess.validate(action, task))),
                new dev.voidcraft.domain.drone.DroneRepairInventory(drones).inventoryBefore(
                        roster.inventoryBefore(new RepairInventoryPort() {
                    @Override
                    public Optional<dev.voidcraft.model.repair.RepairReservation> reserve(
                            dev.voidcraft.model.repair.RepairActionKey action,
                            dev.voidcraft.model.repair.RepairToolId tool,
                            dev.voidcraft.model.repair.RepairMaterial material) {
                        return playerRepairInventory.reserve(action, tool, material);
                    }

                    @Override
                    public void consume(dev.voidcraft.model.repair.RepairReservation reservation) {
                        playerRepairInventory.consume(reservation);
                    }

                    @Override
                    public void refund(dev.voidcraft.model.repair.RepairReservation reservation) {
                        playerRepairInventory.refund(reservation);
                    }
                })),
                Optional.empty(), Optional.empty(), Optional.empty(), damage::nextBlockPlanId);
        lateRepairBoard[0] = repairs;
        repairDriver = new RepairTickDriver(repairs, Optional.of(drones));
        damage.addCommitObserver(repairs);
        world.lifecycle().addLifecycleListener(repairs);
        registry.addCommitListener(repairs);
        world.blocks().addStructureListener(repairs);
        burnRepairs[0] = repairs;

        automationActors = new ServerAutomationActors(world.directory());
        world.lifecycle().addLifecycleListener(automationActors);
        weapons = new WeaponSystem(registry, allocation, damage, world.state(), world.blocks(), world.locator(),
                Optional.empty(), automationActors, shields.fieldLookup());
        weapons.useDistribution(helm);
        weapons.useFireGate(hullFields);
        // Issue #716: a flak cannon's shell rides the shared projectile registry, as VoidcraftBootstrap wires it; with
        // no fuse designation a shell is fused at its class's maximum.
        weapons.useFlakLaunch(new dev.voidcraft.domain.weapon.FlakLaunch(
                projectileRegistry, dev.voidcraft.domain.weapon.FlakLaunch.FuseRange.NONE, Optional.empty()));
        shieldPower.useDistribution(helm);
        // ADR-0072, composed exactly as VoidcraftBootstrap composes it.
        tractors = new dev.voidcraft.domain.tractor.TractorSystem(
                registry, dev.voidcraft.domain.tractor.TractorPowerPort.ofAllocation(allocation));
        tractors.useLineOfFire(new dev.voidcraft.domain.tractor.TractorLineOfFire(
                world.blocks(), world.locator(), world.state(), shields.fieldLookup()));
        tractors.useProtection(
                dev.voidcraft.application.damage.TractorProtectionPolicies.nonDamaging(protection.policy()));
        tractors.useJournal(journal);
        tractors.useResistance(hullFields);
        propulsion.useExternalWrenches(tractors.ledger());
        registry.addListener(tractors);
        world.lifecycle().addLifecycleListener(tractors);
        damage.addCommitObserver(tractors);
        tractors.addLinkHook(alertFeed);

        ShieldSnapshotSource shieldSnapshots = ShieldSnapshotSource.of(shields);
        ComponentTruthContributor componentTruth =
                new ComponentTruthContributor(registry, SubsystemCatalog.builtIn(), power);
        // ADR-0068's ledger and Issue #312's combat status, composed as VoidcraftBootstrap composes them:
        // before the sweep, whose classification scans disclose whether a contact is still in the fight.
        conditionLedger = new ComponentConditionLedger(registry);
        registry.addCommitListener(conditionLedger);
        world.lifecycle().addLifecycleListener(conditionLedger);
        combatStatus = new ShipCombatStatusSystem(new ShipCombatStatusSystem.Sources(registry, conditionLedger,
                allocation::last, allocation::networkAt,
                ship -> world.directory().resolve(ship).isAvailable()
                        ? world.blocks().occupiedBlockCountOf(world.directory().resolve(ship).orElseThrow())
                        : java.util.OptionalInt.empty(),
                (ship, node) -> power.published(ship).flatMap(published -> published.networkOf(node))));
        registry.addCommitListener(combatStatus);
        world.lifecycle().addLifecycleListener(combatStatus);
        world.blocks().addStructureListener(combatStatus);
        damage.addOutcomeObserver(combatStatus);
        SensorSuiteIndex sensorSuites = new SensorSuiteIndex(registry, SensorPowerPort.ofAllocation(allocation));
        iff = new IffAssessor(knowledge, lockRegistry, targetDesignations, Map::of, sides, IffTuning.DEFAULTS);
        damage.addSubmitObserver(iff);
        ShipDirectorySensorWorldView sensorWorld = new ShipDirectorySensorWorldView(world.directory(), world.state(),
                new ShipEmissionSource(registry, shieldSnapshots), HullExtentSource.ofShields(shieldSnapshots, 32.0));
        // ADR-0095, as the server wires it: standoffs are flown from box to box, and mounts laid on them.
        hullBoxes = dev.voidcraft.domain.navigation.HullBoxes.ofShields(shieldSnapshots, sensorWorld::frameOf);
        navigableContacts.useHulls(hullBoxes);
        if (dev.voidcraft.bootstrap.navigation.SilhouetteStandoffSwitch.enabled()) {
            navigableContacts.useOutlines(new dev.voidcraft.domain.sensor.silhouette.SilhouetteOutlines(
                    hullSilhouettes, (observer, ship) -> java.util.Optional.of(ship)));
        }
        sensorSweep = new SensorSweep(
                knowledge,
                sensorSuites,
                sensorWorld,
                new PhysicalTruthAssembler(List.of(componentTruth, new ShieldTruthContributor(shieldSnapshots),
                        new CombatStatusTruthContributor(combatStatus::status),
                        new dev.voidcraft.domain.sensor.silhouette.HullSilhouetteTruthContributor())),
                componentTruth, discoveredSubsystems, spoofOverlay, SensorEnvironment.CLEAR,
                SensorSweepBudget.DEFAULT, ScanThresholds.DEFAULT, EmissionTuning.DEFAULT, iff);
        // Match the production firing transform so Tactical salvos start on the nearest eligible part.
        targetSolutions = new TargetSolutionService(knowledge, discoveredSubsystems, TargetSolutionTuning.DEFAULT,
                new dev.voidcraft.domain.targeting.ScienceMarks(),
                ship -> world.directory().resolve(ship).value()
                        .flatMap(handle -> world.state().frameOf(handle).value()));
        locks = new LockSystem(knowledge, targetDesignations, targetSolutions, lockRegistry, LockTuning.DEFAULT);
        locks.useEventHook(alertFeed);
        KnowledgeLockQualityProvider lockQuality = new KnowledgeLockQualityProvider(
                knowledge, targetSolutions, targetDesignations, lockRegistry, LockTuning.DEFAULT);
        launchers = new LauncherSystem(registry, allocation, projectileRegistry, world.state(), automationActors);
        launchers.useFireGate(hullFields);
        launchers.addEffectHook(alertFeed);
        magazineAssociation = new LauncherMagazineAssociationSystem(registry);
        registry.addListener(magazineAssociation);
        // A round meets a charged face at its bubble and detonates there (ADR-0108), as VoidcraftBootstrap wires
        // it. Without the bank's field lookup every round flew through every bubble to the hull, so a scenario
        // tuned here fought a battle the game does not (the owner's 28 Dec ambush).
        projectiles = new ProjectileSystem(projectileRegistry, lockQuality, world.state(), world.locator(),
                world.blocks(), damage, world.directory(), shields.fieldLookup());
        world.lifecycle().addLifecycleListener(projectiles);
        pointDefense = new PointDefenseSystem(registry, allocation, projectileRegistry, world.state());
        pointDefense.useFireGate(hullFields);
        pointDefense.addFireHook(alertFeed);
        world.lifecycle().addLifecycleListener(transition -> {
            if (transition.to() == dev.voidcraft.model.ship.ShipLifecycleState.RETIRED) {
                locks.targetGone(transition.after().ship(), world.tick());
            }
        });
        powerDriver = new PowerTickDriver(power, allocation, reactors);
        registry.addListener(power);
        registry.addListener(allocation);
        registry.addListener(reactors);
        world.lifecycle().addLifecycleListener(power);
        world.lifecycle().addLifecycleListener(allocation);
        world.lifecycle().addLifecycleListener(reactors);

        stationProtocol = new StationProtocol(stations, StationPolicy.standard(), StationPermissions.standard(),
                world.proximity(), Optional.empty(), sides);
        helmCommands = new HelmCommands(helm);
        helmLeases = new HelmLeaseBridge(helmCommands, HelmLeaseBridge.PILOT_ROLES);
        stationProtocol.addLeaseListener(helmLeases);
        PowerCommands powerCommands = new PowerCommands(power, new StationSwitchAuthority(stationProtocol));
        PowerAllocationCommands allocationCommands =
                new PowerAllocationCommands(allocation, new StationSwitchAuthority(stationProtocol));
        ReactorCommands reactorCommands = new ReactorCommands(reactors, new StationSwitchAuthority(stationProtocol));
        stationBus = new StationCommandBus(stationProtocol, StationCommandKinds.registered());
        stationBus.register(new dev.voidcraft.domain.station.PlanetTransitionHandler(java.util.Optional::empty));
        java.util.function.Supplier<java.util.Optional<dev.voidcraft.domain.warp.WarpCommands>> warp =
                () -> java.util.Optional.ofNullable(warpCommands);
        dev.voidcraft.domain.station.WarpCommandHandler.all(warp).forEach(stationBus::register);
        stationBus.register(new dev.voidcraft.domain.station.InterceptCommandHandler(warp));
        stationBus.register(new dev.voidcraft.domain.station.SlipstreamCommandHandler(warp));
        dev.voidcraft.domain.station.DroneCommandHandler.all(drones).forEach(stationBus::register);
        stationBus.register(new HelmIntentHandler(helmCommands));
        stationBus.register(new PowerPriorityHandler(registry, allocationCommands));
        stationBus.register(new PowerBreakerHandler(registry, powerCommands));
        stationBus.register(new dev.voidcraft.domain.station.EmergencyPowerModeHandler(power));
        stationBus.register(new dev.voidcraft.domain.station.LifeSupportLockHandler(allocation));
        stationBus.register(new AtmosphereDoorHandler(registry, decompression));
        stationBus.register(new AirlockCycleHandler(registry, airlocks));
        stationBus.register(new AirlockOverrideHandler(registry, decompression));
        stationBus.register(new ReactorScramHandler(registry, reactorCommands));
        stationBus.register(new ReactorShutdownHandler(registry, reactorCommands));
        stationBus.register(new ReactorRestartHandler(registry, reactorCommands));
        stationBus.register(new ReactorFlushCoolantHandler(registry, reactorCommands));
        stationBus.register(new ReactorSetTargetHandler(registry, reactorCommands));
        stationBus.register(new ShieldAllocationHandler(shieldPower));
        stationBus.register(new ShieldOverchargeHandler(stations, shieldPower));
        stationBus.register(new ShieldFrequencyHandler(shieldPower));
        stationBus.register(new ShieldReinforcementHandler(shieldPower));
        stationBus.register(new ShieldColourHandler(shieldPower));
        stationBus.register(new ShieldEnabledHandler(shieldPower, hullFields));
        dev.voidcraft.domain.station.DefenseCommandHandler.all(hullFields).forEach(stationBus::register);
        dev.voidcraft.domain.station.TransporterCommandHandler.all(transporters).forEach(stationBus::register);
        dev.voidcraft.bootstrap.transporter.HarnessTransporters.recallHandlers(transporters,
                world.directory()).forEach(stationBus::register);
        dev.voidcraft.bootstrap.transporter.HarnessTransporters.sensingHandlers(transporters, world.directory(),
                world.state(), world.blocks()).forEach(stationBus::register);
        dev.voidcraft.bootstrap.transporter.HarnessTransporters.involuntaryHandlers(transporters, world.blocks())
                .forEach(stationBus::register);
        dev.voidcraft.domain.station.InhibitorModeHandler.all(transporters.installations().inhibitors())
                .forEach(stationBus::register);
        stationBus.register(dev.voidcraft.bootstrap.transporter.HarnessTransporters.windowHandler(shieldPower,
                hullFields, world.directory()));
        dev.voidcraft.bootstrap.transporter.HarnessTransporters.windowRequestHandlers(transporters, shieldPower,
                hullFields, world.directory()).forEach(stationBus::register);
        fireResults = new dev.voidcraft.domain.firecontrol.FireResultLedger(
                registry, dev.voidcraft.domain.firecontrol.SeatContacts.of(knowledge, targetDesignations),
                (ship, mount) -> allocation.last(ship)
                        .map(view -> view.attached().get(mount))
                        .map(share -> share.served() == 0)
                        .orElse(true));
        weapons.addShotObserver(fireResults);
        damage.addSubmitObserver(fireResults);
        damage.addOutcomeObserver(fireResults);
        projectiles.addEffectHook(fireResults);
        pointDefense.addEffectHook(fireResults);
        nullstar = new dev.voidcraft.domain.weapon.NullstarDetonationSystem(
                dev.voidcraft.domain.weapon.NullstarDamagePort.of(damage), damage.config());
        damage.addOutcomeObserver(nullstar);
        projectiles.useNullstarHook(nullstar);
        nullstar.useShieldFields(shields.fieldLookup());
        nullstarWaves = new dev.voidcraft.application.weapon.NullstarWaveScheduler(
                dev.voidcraft.model.weapon.WorldBlockImpactPort.none(),
                dev.voidcraft.model.weapon.EntityImpactPort.none(),
                dev.voidcraft.domain.damage.ProductionMaterialCatalog.create(),
                dev.voidcraft.application.weapon.TickHealthPort.constant(10.0),
                (key, shipKey, cell, eu) -> {
                    var handle = world.directory().resolve(shipKey);
                    return handle.isAvailable() && nullstar.submitSplash(key, handle.orElseThrow(), cell, eu);
                });
        nullstarWaves.useEndHook(nullstar::waveEnded);
        nullstar.useWaves(nullstarWaves);
        // As VoidcraftBootstrap composes them (ADR-0071): a phaser array and a bank fire are aimed at the
        // pressing seat's own designation, and the banks are kept by the registry's commit events.
        dev.voidcraft.domain.firecontrol.SeatAim seatAim = dev.voidcraft.domain.firecontrol.SeatAim.of(
                ObserverDirectory.ofLedger(knowledge), targetDesignations, targetSolutions, world.state(),
                hullBoxes, java.util.Optional.of(lockRegistry));
        stationBus.register(new WeaponFireHandler(registry, weapons, fireResults, seatAim));
        stationBus.register(
                new dev.voidcraft.domain.station.FlakBarrageHandler(registry, weapons, fireResults, seatAim));
        stationBus.register(new LauncherFireHandler(registry, launchers, fireResults));
        stationBus.register(new PointDefenseModeHandler(registry, pointDefense));
        weaponBanks = new dev.voidcraft.domain.firecontrol.WeaponBankIndex(registry);
        registry.addCommitListener(weaponBanks);
        world.lifecycle().addLifecycleListener(weaponBanks);
        stationBus.register(new dev.voidcraft.domain.station.WeaponBankFireHandler(registry, weaponBanks, weapons,
                launchers, seatAim, world.state(), world.blocks(), fireResults));
        stationBus.register(new dev.voidcraft.domain.station.PointDefenseModeAllHandler(registry, pointDefense));
        var scans = new dev.voidcraft.domain.station.ScanTargetHandler(
                sensorSuites, sensorSweep.runtime(), knowledge, targetDesignations);
        stationProtocol.addLeaseListener(scans);
        stationBus.register(scans);
        var scanFocus = new dev.voidcraft.domain.station.ScanFocusHandler(knowledge, sensorSweep);
        stationProtocol.addLeaseListener(scanFocus);
        stationBus.register(scanFocus);
        stationBus.register(new SensorModeHandler(registry, new ComponentCommands(registry),
                sensorSweep.runtime().surveyLoans()::reclaim));
        stationBus.register(new FireControlModeHandler(registry, new ComponentCommands(registry)));
        stationBus.register(new TargetSelectionHandler(
                ObserverDirectory.ofLedger(knowledge), targetSolutions, targetDesignations));
        stationBus.register(new dev.voidcraft.domain.station.ScienceMarkHandler(
                ObserverDirectory.ofLedger(knowledge), targetSolutions));
        stationBus.register(new EwarModeHandler(registry, new ComponentCommands(registry)));
        stationBus.register(new TargetReleaseHandler(ObserverDirectory.ofLedger(knowledge), targetDesignations));
        stationBus.register(new TargetSelectionHandler(ObserverDirectory.ofLedger(knowledge), targetSolutions,
                targetDesignations, StationCommandKinds.TRACTOR_SELECT_TARGET));
        stationBus.register(new TargetReleaseHandler(ObserverDirectory.ofLedger(knowledge), targetDesignations,
                StationCommandKinds.TRACTOR_RELEASE_TARGET));
        stationBus.register(new dev.voidcraft.domain.station.TargetTracksHandler(
                ObserverDirectory.ofLedger(knowledge), targetDesignations));
        tractors.useDesignations(dev.voidcraft.domain.tractor.TractorDesignations.of(
                knowledge, targetDesignations, targetSolutions, lockRegistry));
        stationBus.register(new dev.voidcraft.domain.station.TractorModeHandler(
                registry, tractors, ObserverDirectory.ofLedger(knowledge)));
        stationBus.register(new dev.voidcraft.domain.station.TractorStrengthHandler(registry, tractors));
        stationBus.register(new dev.voidcraft.domain.station.TractorLengthHandler(registry, tractors));
        stationBus.register(new dev.voidcraft.domain.station.TractorModeAllHandler(
                tractors, ObserverDirectory.ofLedger(knowledge)));
        stationBus.register(new dev.voidcraft.domain.station.ViewerRequestHandler(viewerSelections));
        stationBus.register(new HelmThrottleHandler(helmCommands));
        stationBus.register(new dev.voidcraft.domain.station.HelmVerticalModeHandler(helmCommands));
        stationBus.register(new HelmPowerDistributionHandler(helmCommands));
        stationBus.register(new AutopilotHandler(
                helmCommands, ObserverDirectory.ofLedger(knowledge), navigableContacts));
        stationBus.register(new NavTargetHandler(ObserverDirectory.ofLedger(knowledge), navigableContacts));
        // Issue #42: the route handler over no charts; no scenario confirms a route.
        stationBus.register(new dev.voidcraft.domain.station.RouteHandler(
                new dev.voidcraft.domain.navigation.NavigationService(
                        dev.voidcraft.domain.navigation.NavigationSpace.NONE,
                        dev.voidcraft.domain.navigation.RouteCostModel.standard(),
                        (ship, tick) -> java.util.Optional.empty(), () -> 0L)));
        stationBus.register(new dev.voidcraft.domain.station.EngageAllHandler(engagementOrders));
        world.lifecycle().addLifecycleListener(automationBook);
        stationBus.register(new dev.voidcraft.domain.station.AutomationEditHandler(automationBook));
        consoleClaims = dev.voidcraft.domain.station.ConsoleClaims.composeOn(
                stationProtocol, stationBus, helmLeases, sides);
        stationBus.start();
        SensorObserverSync observers = new SensorObserverSync(
                knowledge, stationProtocol, world.directory(), SharePolicy.CREW);
        observers.addRetirementHook(discoveredSubsystems::forgetObserver);
        observers.addRetirementHook(targetDesignations::clear);
        observers.addRetirementHook(navTargets::clear);
        observers.addRetirementHook(observer -> locks.retire(observer, world.tick()));
        sensorDriver = new SensorTickDriver(observers, spoofOverlay, sensorSweep, knowledge);
        stationDriver = new StationTickDriver(stationProtocol, stationBus);
        world.lifecycle().addLifecycleListener(stationDriver);
        stationGateway = new StationGateway(stations, stationProtocol, stationBus, world.locator(), world.state());
        stationGateway.useClaims(consoleClaims);
        engageAll = new dev.voidcraft.application.automation.EngageAllAutomation(
                new dev.voidcraft.application.automation.EngageAllAutomation.Ports(stationGateway, stations,
                        world.directory(), world.state(), knowledge, lockRegistry, targetDesignations,
                        navigableContacts, helm, weaponBanks, registry, engagementOrders, fireResults, sides,
                        new dev.voidcraft.application.automation.WarpFollowing() {
                            @Override
                            public boolean available() {
                                return warpFollowing.available();
                            }

                            @Override
                            public dev.voidcraft.application.automation.WarpPursuit.Sight sight(ShipKey ship,
                                    ShipKey target, long answeredSince) {
                                return warpFollowing.sight(ship, target, answeredSince);
                            }

                            @Override
                            public boolean switchedOn(ShipKey ship, boolean pursuit) {
                                return warpFollowing.switchedOn(ship, pursuit);
                            }

                            @Override
                            public void told(ShipKey ship, String words) {
                                warpFollowing.told(ship, words);
                            }
                        }),
                discoveredSubsystems, targetSolutions);
        courseKeeper = new dev.voidcraft.application.automation.CourseKeeper(
                new dev.voidcraft.application.automation.CourseKeeper.Ports(
                        stationGateway, world.directory(), knowledge, navigableContacts, helm,
                        ship -> automationBook.on(ship,
                                dev.voidcraft.model.automation.AutomationSwitch.COURSE_KEEPER)));
        returnFire = new dev.voidcraft.application.automation.ReturnFireAutomation(
                new dev.voidcraft.application.automation.ReturnFireAutomation.Ports(stationGateway, stations,
                        world.directory(), world.state(), knowledge, lockRegistry, targetDesignations, weaponBanks,
                        iff, engageAll, ship -> sides.owns(ship) ? Optional.of("a Fleet Battle holds the ship")
                                : automationBook.on(ship, dev.voidcraft.model.automation.AutomationSwitch.RETURN_FIRE)
                                        ? Optional.empty() : Optional.of("her crew switched return fire off")));
        // ADR-0112, composed as VoidcraftBootstrap composes it.
        dev.voidcraft.application.crew.StationCrewActions crewActions =
                new dev.voidcraft.application.crew.StationCrewActions(stationGateway,
                        new dev.voidcraft.application.repair.RepairActionGateway(repairs,
                                new dev.voidcraft.application.repair.RepairLocationGateway(
                                        world.locator(), world.proximity(), world.state())),
                        world.directory());
        dev.voidcraft.replication.sensor.ContactProjector crewDisclosure =
                new dev.voidcraft.replication.sensor.ContactProjector(DecayPolicy.DEFAULT);
        crew = new dev.voidcraft.domain.crew.CrewSystem(
                dev.voidcraft.model.crew.CrewPolicy.standard(), dev.voidcraft.domain.crew.CrewRolePolicies.standard(),
                crewActions, new dev.voidcraft.application.crew.CrewViews(
                        stationGateway, world.directory(), knowledge, crewDisclosure::projectContact));
        crewDriver = new dev.voidcraft.application.crew.CrewTickDriver(
                crew, crewActions, new dev.voidcraft.application.crew.DamageControlCrewFeed(
                        decompression::last, hazards::last, repairs), world.directory());
        world.lifecycle().addLifecycleListener(crewDriver);
        stations.addListener(crewDriver);

        BridgeAlertSystem bridgeAlertEntries = new BridgeAlertSystem(
                reactors, Optional.of(shieldPower), Optional.of(decompression), Optional.of(hazards));
        // ADR-0068, composed as VoidcraftBootstrap composes it: one ship condition and the bridge view's
        // level taken from it.
        breachCells = new ShipConditionSystem.BreachCells() {
            @Override
            public List<BlockCell> first(ShipKey ship, int limit) {
                return atmosphere.breachCells(ship, limit);
            }

            @Override
            public int count(ShipKey ship) {
                return atmosphere.breachCount(ship);
            }
        };
        // No electronic-warfare emitter is fitted to any scenario ship, so the field is empty.
        shipConditions = new ShipConditionSystem(new ShipConditionSystem.Sources(
                bridgeAlertEntries, propulsion::solutionOf, registry, Optional.of(conditionLedger),
                allocation::last, breachCells, shieldPower::last, reactors::last, repairs::destroyedBlockCells,
                ship -> InterferenceBand.NONE, tractors::heldStrain).withCombat(combatStatus::record)
                        .withEnvironment(ship -> environment == null ? Optional.empty() : environment.readout(ship)),
                () -> world.tick().tick());
        allocation.attachLockInputs(combatStatus::status, shipConditions::level);
        shipConditions.attachLifeSupportLock(ship -> allocation.lifeSupportStatus(ship).active());
        bridgeAlerts = bridgeAlertEntries.withConditionLevel(shipConditions::level);
        bridgeStatus = new BridgeStatusSourceImpl(reactors, helm, registry, bridgeAlerts,
                HullCameraPowerPort.ofAllocation(allocation), knowledge, targetDesignations, viewerSelections,
                Optional.of(navigableContacts));
        alertConditions = new ShipAlertConditions(shipConditions);
        bridgeStatus.attachEngagements(engageAll);
        bridgeStatus.attachTargeting(targetSolutions);
        automationRules = new dev.voidcraft.application.automation.ShipAutomationRules(
                new dev.voidcraft.application.automation.ShipAutomationRules.Ports(stationGateway, stations,
                        world.directory(), automationBook,
                        new dev.voidcraft.bootstrap.automation.ShipAutomationReadings(
                                new dev.voidcraft.bootstrap.automation.ShipAutomationReadings.Sources(shipAlerts,
                                        shipConditions, combatStatus, shields, gas, reactors, helm, engageAll,
                                        returnFire, iff, registry, bridgeStatus)), sides, courseKeeper));
        stationGateway.useLeaseYield(crewActions.over(dev.voidcraft.application.station.LeaseYield.first(
                engageAll, courseKeeper, returnFire, automationRules)));

        systems = new ScenarioSystems(
                stationGateway, stations, bridgeStatus, registry, power, allocation, reactors, shields, propulsion,
                projectileRegistry, knowledge, lockRegistry, repairs, shipAlerts, world.directory(), world.state(),
                world.blocks(), protection, roster, scenarioDamage, airlocks, world::tick,
                new ShipBuildProgress(discovery, atmosphere, power), tractors, gas, combatStatus, sides,
                roomNames, new PresetDroneCommissioner(drones, registry, droneCargo::stock));
    }

    TickStamp tick() {
        return world.tick();
    }

    /**
     * Per-stage wall time of {@link #step}, when a test asks for it: stage name to the nanoseconds each
     * tick spent in it (summed over ships for a per-ship stage). Null, and free, otherwise.
     */
    private java.util.Map<String, long[]> stageTimes;
    private int timedTicks;

    /**
     * Starts timing every stage of {@link #step} for the next {@code ticks} ticks.
     *
     * @param ticks how many ticks to keep
     */
    void timeStages(int ticks) {
        stageTimes = new java.util.LinkedHashMap<>();
        stageTicks = ticks;
        timedTicks = 0;
    }

    private int stageTicks;

    /** @return each stage's nanoseconds per timed tick, in {@link #step}'s order */
    java.util.Map<String, long[]> stageTimes() {
        return stageTimes;
    }

    /** @return how many ticks were timed */
    int timedTicks() {
        return timedTicks;
    }

    private void time(String stage, Runnable work) {
        if (stageTimes == null || timedTicks >= stageTicks) {
            work.run();
            return;
        }
        long started = System.nanoTime();
        work.run();
        stageTimes.computeIfAbsent(stage, k -> new long[stageTicks])[timedTicks] += System.nanoTime() - started;
    }

    private <T> T timeValue(String stage, java.util.function.Supplier<T> work) {
        Object[] out = new Object[1];
        Runnable run = () -> out[0] = work.get();
        time(stage, run);
        @SuppressWarnings("unchecked")
        T result = (T) out[0];
        return result;
    }

    /**
     * One whole server tick in {@code VoidcraftBootstrap}'s order, with a scenario manager advanced
     * where production advances it.
     *
     * @param scenarios the manager, or null
     */
    void step(ScenarioManager scenarios) {
        TickStamp tick = world.tick();
        // startTick
        time("P0 reconcileLifecycle", () -> world.reconcileLifecycle());
        time("P0 flight.ingestPhysics", () -> flight.ingestPhysics(world.directory(), world.physics()));
        time("P1 components.applyStructureEvents", () -> components.applyStructureEvents(tick));
        time("P1 atmosphere.applyStructureEvents", () -> atmosphereDriver.applyStructureEvents(tick));
        time("P2 bindConsoles", () -> bindConsoles());
        time("P2 station.bind", () -> stationDriver.bind(world.directory()));
        List<CommandAcknowledgement> answers = timeValue("P3 station.ingest", () -> stationDriver.ingest(tick));
        drained.addAll(answers);
        time("P3 fireResults.observeDrain", () -> fireResults.observeDrain(answers, tick));
        if (scenarios != null) {
            time("P3 scenarios.tick", () -> scenarios.tick(answers));
        }
        if (match != null) {
            time("P3 match.tick", () -> match.tick(answers));
        }
        if (hangars != null) {
            time("P3 hangars.tick", () -> hangars.tick());
        }
        if (spawns != null) {
            time("P3 spawns.tick", () -> spawns.tick(answers));
        }
        time("P3 engageAll.tick", () -> engageAll.tick(answers, tick));
        time("P3 courseKeeper.tick", () -> courseKeeper.tick(tick));
        time("P3 returnFire.tick", () -> returnFire.tick(tick));
        time("P3 automationRules.tick", () -> automationRules.tick(answers, tick));
        time("P3 crew.tick", () -> crewDriver.tick(answers, tick));
        for (ShipHandle ship : world.directory().activeShips()) {
            time("P3 crewDoors.observe", () -> {
                doorNotices.addAll(crewDoors.observe(ship, crewAboard.getOrDefault(ship.ship(), List.of()), tick));
                crewDoorsExamined.put(ship.ship(), crewDoors.lastExamined());
            });
        }
        droneSurface.tick(tick);
        time("P3 repair.advance", () -> repairDriver.advance(tick));
        time("P3 shields.bindActiveFrames", () -> shields.bindActiveFrames(world.directory(), world.state(), tick));
        time("P3 damage.begin", () -> damageDriver.begin(tick));
        time("P3 hullShells.tick", () -> hullShells.tick(tick));
        for (ShipHandle ship : world.directory().activeShips()) {
            time("P4 shield.declareDemand", () -> shieldDriver.declareDemand(ship, tick));
            if (environment != null) {
                environment.reserve(ship, shields, allocation, registry);
            }
            time("P4 hullFields.declareDemand", () -> hullFields.declareDemand(ship, tick));
            time("P4 transporters.declareDemand", () -> transporters.declareDemand(ship));
            time("P4 weapons.declareDemand", () -> weapons.declareDemand(ship, tick));
            time("P4 atmosphere.declareLifeSupportDemand", () -> atmosphereDriver.declareLifeSupportDemand(ship, tick));
            time("P4 decompression.declareBulkheadDemand", () -> decompression.declareBulkheadDemand(ship, tick));
            time("P4 airlocks.declareDemand", () -> airlocks.declareDemand(ship, tick));
            time("P4 launchers.declareDemand", () -> launchers.declareDemand(ship, tick));
            time("P4 pointDefense.declareDemand", () -> pointDefense.declareDemand(ship, tick));
        }
        time("P4 tractors.declareDemand", () -> tractors.declareDemand(tick));
        time("P4 flight.bind", () -> flight.bind(world.directory(), world.state()));
        time("P4 tractors.bind", () -> tractors.bind(world.directory(), flight.pinned(world.state())));
        // endTick
        time("P4 power.publishTopology", () -> powerDriver.publishTopology());
        time("P4 atmosphere.publishTopology", () -> atmosphereDriver.publishTopology());
        List<dev.voidcraft.domain.environment.EnvironmentRuntime.ShipPose> environmentPoses = new ArrayList<>();
        for (ShipHandle ship : world.directory().activeShips()) {
            Optional<dev.voidcraft.model.power.PowerAllocationView> solved =
                    timeValue("P5 power.solvePower", () -> powerDriver.solvePower(ship, tick));
            solved.ifPresent(repairs::observePowerOverload);
            if (environment != null) {
                powerDriver.setExternalHeat(ship.ship(), environment.ambientHeat(ship.ship()));
            }
            time("P5 power.solveThermal", () -> powerDriver.solveThermal(ship, tick));
            time("P6 shield.step", () -> shieldDriver.step(ship, tick));
            if (environment != null) {
                environment.measure(ship, solved, world.state())
                        .map(pose -> dev.voidcraft.bootstrap.environment.EnvironmentHost.cooled(
                                pose, reactors.last(ship.ship())))
                        .ifPresent(environmentPoses::add);
            }
            time("P6 hullFields.step", () -> hullFields.step(ship, tick));
            time("P6 transporters.step", () -> transporters.step(ship, tick.tick()));
            time("P6 weapons.solve", () -> weapons.solve(ship, tick));
            time("P6 atmosphere.solveAtmosphere", () -> atmosphereDriver.solveAtmosphere(ship, tick));
            time("P6 decompression.solve", () -> decompression.solve(ship, tick));
            time("P6 airlocks.solve", () -> airlocks.solve(ship, tick));
            time("P6 hazards.solve", () -> hazards.solve(ship.ship(), tick));
            time("P6 magazineAssociation.reconcile", () -> magazineAssociation.reconcile(ship, tick));
            time("P6 launchers.solve", () -> launchers.solve(ship, tick));
            time("P6 pointDefense.solve", () -> pointDefense.solve(ship, tick));
        }
        if (environment != null) {
            environment.sample(environmentPoses, environmentStars, tick.tick(), tick.tick(),
                    dev.voidcraft.model.space.SectorLayout.standard());
            environment.conduct(environmentPoses, tick.tick(), ship -> atmosphereDriver.published(ship));
        }
        time("P6 tractors.solve", () -> tractors.solve(tick));
        time("P6 flight.solve", () -> flight.solve(world.directory(), tick));
        time("P7 iff.refresh", () -> iff.refresh(tick));
        time("P7 sensors.tick", () -> sensorDriver.tick(tick));
        time("P7 hullSilhouettes.tick", () -> hullSilhouettes.tick(tick));
        time("P7 locks.tick", () -> locks.tick(tick));
        for (ShipHandle ship : world.directory().activeShips()) {
            time("P8 weapons.resolveFire", () -> weapons.resolveFire(ship, tick));
            time("P8 launchers.resolveLaunches",
                    () -> fireResults.launched(launchers.resolveLaunches(ship, tick), tick));
        }
        time("P8 tractors.resolve", () -> tractors.resolve(world.directory(), tick));
        for (ShipHandle ship : world.directory().activeShips()) {
            time("P8 transporters.resolve", () -> transporters.resolve(ship, tick.tick()));
        }
        time("P8 projectiles.tick", () -> projectiles.tick(FakeShipWorld.OVERWORLD, tick));
        time("P8 nullstar.tick", () -> nullstar.tick(tick));
        for (ShipHandle ship : world.directory().activeShips()) {
            time("P8 pointDefense.engage", () -> pointDefense.engage(ship, tick));
        }
        if (environment != null) {
            for (ShipHandle ship : world.directory().activeShips()) {
                environment.submitHull(ship, world.state(), damageDriver, tick);
            }
        }
        time("P9 damage.resolve", () -> damageDriver.resolve());
        time("P9 damage.commit", () -> damageDriver.commit());
        time("P9 fireResults.endTick", () -> fireResults.endTick(tick));
        for (ShipHandle ship : world.directory().activeShips()) {
            time("P9 decompression.commit", () -> decompression.commit(ship, tick));
            time("P9 airlocks.commit", () -> airlocks.commit(ship, tick));
            time("P9 hazards.commitComponentDamage", () -> hazards.commitComponentDamage(ship.ship(), tick));
            time("P9 hazards.commitBlockDamage", () -> hazards.commitBlockDamage(ship.ship()));
            drones.commitHeatDamage(ship.ship(), cell -> hazards.damagesMachineryAt(ship.ship(), cell));
        }
        time("P9 repair.commit", () -> repairDriver.commit(tick));
        time("P9 atmosphere.applyCommittedMutations", () -> atmosphereDriver.applyCommittedMutations(tick));
        time("P9 hullFields.commit", () -> hullFields.commit(tick));
        for (ShipHandle ship : world.directory().activeShips()) {
            time("P9 transporters.commit", () -> transporters.commit(ship, tick.tick()));
        }
        for (ShipHandle ship : world.directory().activeShips()) {
            time("P9 power.commitThermal", () -> powerDriver.commitThermal(ship, tick));
            time("P9 shield.commit", () -> shieldDriver.commit(ship, tick));
            if (environment != null) {
                environment.harm(ship, registry, tick);
            }
        }
        time("P9 tractors.commit", () -> tractors.commit(tick));
        time("P9 flight.commit", () -> flight.commit(world.directory(), tick));
        time("P9 combatStatus.tick", () -> {
            List<ShipKey> active = new ArrayList<>();
            for (ShipHandle ship : world.directory().activeShips()) {
                active.add(ship.ship());
            }
            combatStatus.tick(tick.tick(), active);
        });
        time("P10 refreshAlerts", () -> refreshAlerts(tick));
        time("P10 flight.publish", () -> flight.publish(world.physics(), world.directory(), tick));
        time("fake physics", () -> simulatePhysics());
        time("fake recentre", () -> recentreChangedShips());
        world.advanceTick();
        if (stageTimes != null && timedTicks < stageTicks) {
            timedTicks++;
        }
    }

    /**
     * One server tick under ADR-0059's developer timescale, in {@code VoidcraftBootstrap}'s order:
     * the clock decides whether the whole Voidcraft pipeline runs this tick.
     *
     * @param scenarios the manager, or null
     * @param clock the simulation clock
     * @param hullMotionInRealTime true to integrate the held actuator frame on a skipped tick too,
     *     as the Valkyrien Skies physics thread does; false to hold hull motion to the step, which
     *     isolates every Voidcraft system from the one thing the timescale cannot slow
     * @return true when this server tick was a simulation step
     */
    boolean serverTick(ScenarioManager scenarios, dev.voidcraft.application.time.SimulationClock clock,
            boolean hullMotionInRealTime) {
        if (clock.advance()) {
            step(scenarios);
            return true;
        }
        if (hullMotionInRealTime) {
            simulatePhysics();
        }
        return false;
    }

    /** One server tick's physics steps for every active ship: {@link #physicsStepsPerTick} of them. */
    private void simulatePhysics() {
        for (int substep = 0; substep < physicsStepsPerTick; substep++) {
            for (ShipHandle active : world.directory().activeShips()) {
                world.simulatePhysicsTick(active.ship());
            }
        }
    }

    /**
     * Steps until a predicate holds or a bound is reached.
     *
     * @param scenarios the manager
     * @param ticks the bound
     * @param done the predicate
     * @return ticks taken
     */
    int runUntil(ScenarioManager scenarios, int ticks, java.util.function.BooleanSupplier done) {
        for (int i = 0; i < ticks; i++) {
            if (done.getAsBoolean()) {
                return i;
            }
            step(scenarios);
        }
        return ticks;
    }

    /**
     * What each console block's block entity does every tick on a live server: bind a station at
     * its cell, through the same gateway call.
     */
    private void bindConsoles() {
        for (ShipHandle ship : world.directory().activeShips()) {
            var extent = world.blocks().extentOf(ship);
            if (!extent.isAvailable()) {
                continue;
            }
            int count = blockCountOf(ship.ship());
            if (Integer.valueOf(count).equals(boundAtCount.get(ship.ship()))) {
                continue;
            }
            boundAtCount.put(ship.ship(), count);
            // Every console block, in the order a scan of the extent visits them (x, then y, then z),
            // read from the ship's own blocks: a capital hull's extent is far larger than one
            // sampleRegion may cover, and a live server's block entities each bind themselves anyway.
            List<BlockCell> consoles = new ArrayList<>();
            world.placedBlocks(ship.ship()).forEach((cell, type) -> {
                if (CONSOLES.containsKey(type)) {
                    consoles.add(cell);
                }
            });
            consoles.sort(java.util.Comparator.comparingInt(BlockCell::x).thenComparingInt(BlockCell::y)
                    .thenComparingInt(BlockCell::z));
            for (BlockCell cell : consoles) {
                StationRole role = CONSOLES.get(world.placedBlocks(ship.ship()).get(cell));
                stationGateway.bindPlacedStation(
                        world.frameOf(ship.ship()).dimension(), cell, role, SHARING.get(role), world.tick());
            }
        }
    }

    private final Map<ShipKey, Integer> boundAtCount = new LinkedHashMap<>();

    /** Re-anchors each ship whose blocks changed at their new centre of mass, as the engine does. */
    private void recentreChangedShips() {
        for (ShipHandle ship : world.directory().activeShips()) {
            int count = blockCountOf(ship.ship());
            Integer before = blockCounts.put(ship.ship(), count);
            if (before == null || before != count) {
                if (blockMass != null) {
                    world.recentreOnBlocks(ship.ship(), blockMass);
                    if (blockInertia) {
                        world.inertiaFromBlocks(ship.ship(), blockMass);
                    }
                    continue;
                }
                world.recentreOnBlocks(ship.ship(), 500.0);
                if (blockInertia) {
                    world.inertiaFromBlocks(ship.ship(), 500.0);
                }
            }
        }
    }

    /**
     * How many blocks a ship holds, as the port answers it: a capital hull's extent is far larger
     * than one sampleRegion may cover, so counting by sampling it answered zero for any ship over
     * {@code 32,768} cells of extent and neither recentred it nor bound its consoles.
     */
    private int blockCountOf(ShipKey ship) {
        if (!world.blocks().extentOf(world.handleOf(ship)).isAvailable()) {
            return 0;
        }
        return world.blocks().occupiedBlockCountOf(world.handleOf(ship)).orElse(0);
    }

    /** Issue #161's condition refresh, at the replication hook's own cadence. */
    private void refreshAlerts(TickStamp tick) {
        Set<ShipKey> active = new HashSet<>();
        world.directory().activeShips().forEach(handle -> active.add(handle.ship()));
        shipAlerts.retainOnly(active);
        alertConditions.retainOnly(active);
        // As ShipAlertReplicationHook does: the book's held conditions are the shared condition's
        // causes, handed over whenever that condition is re-derived.
        for (ShipKey ship : active) {
            dev.voidcraft.model.condition.ShipCondition condition = alertConditions.condition(ship);
            if (handedConditions.get(ship) != condition) {
                handedConditions.put(ship, condition);
                shipAlerts.replaceConditions(ship, condition.causes(), tick);
            }
        }
        handedConditions.keySet().removeIf(ship -> !active.contains(ship));
    }

    /**
     * @param ship a ship
     * @param cell a ship-local cell
     * @return the block there, if any
     */
    Optional<BlockTypeId> blockAt(ShipKey ship, BlockCell cell) {
        var sample = world.blocks().sample(world.handleOf(ship), cell);
        return sample.isAvailable() && sample.orElseThrow().solid()
                ? Optional.of(sample.orElseThrow().type()) : Optional.empty();
    }
}
