package dev.voidcraft.bootstrap.cascade;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.atmosphere.AtmosphereTickDriver;
import dev.voidcraft.application.component.ComponentTickDriver;
import dev.voidcraft.application.helm.FlightTickDriver;
import dev.voidcraft.application.sensor.SensorTickDriver;
import dev.voidcraft.application.shield.ShieldTickDriver;
import dev.voidcraft.domain.atmosphere.AtmosphereDiscoveryRules;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.CompartmentAtmosphereSystem;
import dev.voidcraft.domain.atmosphere.CompartmentTickResult;
import dev.voidcraft.domain.atmosphere.CompartmentTopologyBudgets;
import dev.voidcraft.domain.atmosphere.CompartmentTopologyScheduler;
import dev.voidcraft.domain.atmosphere.CompartmentTopologySystem;
import dev.voidcraft.domain.atmosphere.DecompressionSystem;
import dev.voidcraft.domain.atmosphere.DecompressionTuning;
import dev.voidcraft.domain.atmosphere.DoorExtension;
import dev.voidcraft.domain.atmosphere.DoorRequestResult;
import dev.voidcraft.domain.atmosphere.ProductionSealCatalog;
import dev.voidcraft.domain.atmosphere.RegionGraphEngine;
import dev.voidcraft.domain.bridge.BridgeAlertSystem;
import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.IncrementalComponentDiscovery;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.helm.HelmCommandOrigin;
import dev.voidcraft.domain.helm.HelmCommands;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.helm.PhysicsResultIngestor;
import dev.voidcraft.domain.launcher.LauncherCommandOrigin;
import dev.voidcraft.domain.launcher.LauncherSystem;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.lock.LockRecord;
import dev.voidcraft.domain.lock.LockQualityProvider;
import dev.voidcraft.domain.lock.LockRegistry;
import dev.voidcraft.domain.lock.LockSystem;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTickResult;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.projectile.ProjectileEffectHook;
import dev.voidcraft.domain.projectile.ProjectileImpactEvent;
import dev.voidcraft.domain.projectile.ProjectileMissEvent;
import dev.voidcraft.domain.projectile.ProjectileRegistry;
import dev.voidcraft.domain.projectile.ProjectileSystem;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.ComponentTruthContributor;
import dev.voidcraft.domain.sensor.DiscoveredSubsystems;
import dev.voidcraft.domain.sensor.HullExtentSource;
import dev.voidcraft.domain.sensor.KnowledgeLedger;
import dev.voidcraft.domain.sensor.ObserverContext;
import dev.voidcraft.domain.sensor.PhysicalTruthAssembler;
import dev.voidcraft.domain.sensor.SensorEnvironment;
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
import dev.voidcraft.domain.targeting.KnowledgeLockQualityProvider;
import dev.voidcraft.domain.targeting.TargetDesignation;
import dev.voidcraft.domain.targeting.TargetDesignationRegistry;
import dev.voidcraft.domain.targeting.TargetSelection;
import dev.voidcraft.domain.targeting.TargetSolutionService;
import dev.voidcraft.domain.targeting.TargetSolutionTuning;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldFailureEffectHook;
import dev.voidcraft.domain.shield.ShieldFailureEvent;
import dev.voidcraft.domain.shield.ShieldImpactEvent;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.ship.PhysicsDrainSummary;
import dev.voidcraft.domain.ship.PhysicsResultConsumer;
import dev.voidcraft.domain.ship.ShipPhysicsPort;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.atmosphere.AtmosphereShipView;
import dev.voidcraft.model.atmosphere.AtmosphereTuning;
import dev.voidcraft.model.atmosphere.BulkheadStatus;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphereStatus;
import dev.voidcraft.model.atmosphere.DecompressionEntityCategory;
import dev.voidcraft.model.atmosphere.DecompressionEntityKey;
import dev.voidcraft.model.atmosphere.DecompressionEntitySnapshot;
import dev.voidcraft.model.atmosphere.DoorControlCommand;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.domain.damage.ServerAutomationActors;
import dev.voidcraft.domain.hazard.CompartmentHazardEnvironment;
import dev.voidcraft.domain.hazard.HazardFuelCatalog;
import dev.voidcraft.domain.hazard.HazardSystem;
import dev.voidcraft.domain.hazard.ShipBlockHazardBlockDamagePort;
import dev.voidcraft.domain.hazard.ShipBlockHazardSpreadPort;
import dev.voidcraft.domain.iff.IffAssessor;
import dev.voidcraft.domain.iff.IffTuning;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.sensor.RelationSource;
import dev.voidcraft.domain.weapon.WeaponFireEvent;
import dev.voidcraft.domain.weapon.WeaponSystem;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.hazard.HazardTuning;
import dev.voidcraft.application.damage.DamageProtectionRuntime;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.AssistGains;
import dev.voidcraft.model.launcher.LauncherExtension;
import dev.voidcraft.model.launcher.LauncherResult;
import dev.voidcraft.model.launcher.LauncherState;
import dev.voidcraft.model.launcher.MagazineExtension;
import dev.voidcraft.model.launcher.MagazineState;
import dev.voidcraft.model.helm.ControlAuthoritySnapshot;
import dev.voidcraft.model.helm.ControlToken;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.helm.PhysicsIngestSummary;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.lock.LockTuning;
import dev.voidcraft.model.lock.LockQualityView;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.sensor.DecayPolicy;
import dev.voidcraft.model.sensor.EmissionTuning;
import dev.voidcraft.model.sensor.KnowledgeBudget;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.ScanThresholds;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.projectile.ProjectileTuning;
import dev.voidcraft.model.propulsion.ActuatorCommand;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.propulsion.ActuatorExclusionReason;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldRegionState;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.thread.TickPhase;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.function.Consumer;

/**
 * The production composition Issue #31's cascade runs inside: every system {@code
 * VoidcraftBootstrap} constructs for this chain, wired to the same collaborators, stepped in the
 * same ADR-0002 phase order, against the real Ship API fake.
 *
 * <p>Nothing here mocks a participating subsystem. Discovery authors the conduit, door, and
 * life-support components from real blocks; the compartment topology derives from the same blocks
 * damage mutates; the power graph is the real spanning forest; the shield, damage, launcher, and
 * projectile systems are the shipped ones. The only substituted collaborator is the entity port,
 * which is the external presentation/entity capture ADR-0035 D2 owns and which this test is
 * explicitly allowed to stand in for.
 */
final class CascadeHarness {

    /** Rated thrust per maneuvering thruster, newtons. */
    static final double THRUST_NEWTONS = 12_000.0;

    /** Per-link carrying capacity declared on every discovered conduit. */
    static final int LINK_CAPACITY = 64;

    /** Clearance between the hull and its shield field box, matching {@code DevFixtureRig}'s. */
    static final double FIELD_STANDOFF_METRES = 1.5;

    private static final ModelVector UP = new ModelVector(0, 1, 0);

    /** The pilot holding the stick for the duration of the run. */
    private static final ActorKey PILOT = new ActorKey(31L);
    private static final ActorKey TORPEDO_ACTOR = new ActorKey(71L);

    /** Forward on this hull is {@code +Z}, matching {@code ActuatorDescriptor}'s convention. */
    private static final ModelVector FORWARD = new ModelVector(0, 0, 1);

    /** The torpedo boat's firing bearing: straight at the target's starboard flank. */
    private static final ModelVector PORT = new ModelVector(1, 0, 0);

    /** The torpedo boat's launcher mount. */
    private static final BlockCell LAUNCHER_CELL = new BlockCell(0, 0, 0);

    /** The torpedo boat's magazine. */
    private static final BlockCell MAGAZINE_CELL = new BlockCell(0, -1, 0);

    /**
     * The torpedo boat's own sensor array, generator, and the conduit that joins them.
     *
     * <p>The boat carries a real search array on a real power network because the round it fires
     * steers by what this boat's own crew knows. An array nothing serves is silent — {@code
     * SensorPowerPort.ofAllocation} reads the watts the allocator actually delivered — so the
     * generator and the conduit are load-bearing rather than decoration: remove either and the
     * sweep returns nothing, the contact never exists, and guidance falls to {@link
     * LockQuality#NONE}.
     */
    private static final BlockCell BOAT_ARRAY_CELL = new BlockCell(0, 0, -1);

    /**
     * Six conduits, because `OverloadMath.networkRating` is a count and the array's draw is not.
     *
     * <p>A network's rating is `conduitCount * conduitRatingWatts + breakerCount *
     * breakerRatingWatts`, which under `ReactorTuning.defaults()` is 32 W per conduit. Three
     * conduits rate a run at 96 W, and a survey array draws 180, so the boat's own trunk was
     * permanently overloaded on every tick of every cascade run — a fact the harness could not see,
     * because it stepped the boat's reactor in P5 and then committed thermal for the target only,
     * so the unprotected-overload damage the step queued was discarded on the next call. Review
     * found it by adding the missing commit and watching a bounded-work assertion go red. Six
     * conduits rate the run at 192 W, which is the smallest count that carries the instrument the
     * boat is built around.
     */
    private static final List<BlockCell> BOAT_CONDUIT_CELLS = List.of(
            new BlockCell(0, -1, -1), new BlockCell(0, -2, -1), new BlockCell(0, -3, -1),
            new BlockCell(0, -4, -1), new BlockCell(0, -5, -1), new BlockCell(0, -6, -1));

    /**
     * One generator, rated to carry a survey array rather than to trip trying.
     *
     * <p>The array has to be the survey type rather than the cheap search type, and that is a
     * consequence of what guidance does with a belief rather than a preference. A search array
     * tops out at {@code ScanTier.BETTER}, which discloses at 700 permille confidence, which the
     * sweep turns into a 3.5 m position quantum — so a round guided by that solution arrives three
     * metres low and opens a different deck. An analysis discloses at 1000, the quantum falls to
     * 1.59 m, and the round lands inside the cell it was aimed at. A crew that wants a torpedo
     * through one frame scans the hull properly first; this is that, priced in watts.
     *
     * <p>A discovered generator block declares {@code PowerDiscoveryRules.DEFAULT_GENERATION_CAPACITY},
     * which puts it on ADR-0024's auxiliary profile: 50 heat per hundred watts against 24 cooled
     * plus 2 shed per tick, so it holds about 52 W sustained and climbs to its critical threshold
     * above that. A 180 W array is therefore not something an auxiliary plant runs, whatever the
     * block count — the allocator loads generators in order rather than sharing, so each loaded one
     * reaches `criticalHeat` and scrams in turn. {@link #upratePlant} declares this one at
     * warp-core class instead, which is the rating a hull carrying that instrument would be built
     * with. The arithmetic above is from `ReactorTuning.defaults()`; the scram cascade was observed
     * while building this fixture and no committed case reproduces it.
     */
    private static final List<BlockCell> BOAT_GENERATOR_CELLS = List.of(
            new BlockCell(1, -1, -1));

    /**
     * The tube's own plant (Issue #239): a generator face-adjacent to the launcher on the side away
     * from its {@link #PORT} bearing, so the round leaves clear of it.
     *
     * <p>Before #239 a tube launched whether or not anything served it, and this boat's tube touched no
     * conduit at all. It is now served its launch power by a plant of its own. A separate plant, not a
     * conduit spur off the array's trunk, because that trunk's six conduits are rated for the array's
     * draw (see {@link #BOAT_CONDUIT_CELLS}) and the tube's would overload it; a lone generator is a
     * trunkless network, which ADR-0017 D5 exempts from overload. {@link #killBoatGenerator} leaves it
     * alone: it blinds the boat's array, which is what those tests take away.
     */
    private static final BlockCell TUBE_GENERATOR_CELL = new BlockCell(-1, 0, 0);

    /** Declared generation capacity for the boat's plant, above {@code warpCoreThresholdWatts}. */
    private static final int BOAT_PLANT_CAPACITY_WATTS = 1_024;

    /** The boat's tactical officer: the seat whose knowledge the torpedo is guided by. */
    private static final ObserverId TORPEDO_OBSERVER = new ObserverId(71L);

    /** The knowledge budget {@code VoidcraftBootstrap} composes the ledger with. */
    private static final KnowledgeBudget SENSOR_BUDGET = KnowledgeBudget.PATROL;

    /** The nominal hull size {@code VoidcraftBootstrap} hands the hull extent source. */
    private static final double NOMINAL_HULL_SIZE_METRES = 32.0;


    final FakeShipWorld world = new FakeShipWorld();
    final ShipKey ship;
    final ComponentRegistry registry;
    final IncrementalComponentDiscovery discovery;
    final CompartmentTopologySystem atmosphere;
    final CompartmentAtmosphereSystem gas;
    final PowerNetworkSystem power;
    final PowerAllocationSystem allocation;
    final ReactorThermalSystem reactors;
    final ShieldSystem shields;
    final ShieldPowerSystem shieldPower;
    final DamageState damageState = new DamageState(DamageRuntimeConfig.defaults());
    final DamageEngine damage;
    final DecompressionSystem decompression;
    final PropulsionSystem propulsion;
    final HelmSystem helm;
    final HelmCommands helmCommands;
    final FlightTickDriver flight;
    final BridgeAlertSystem alerts;
    final ProjectileRegistry projectiles;
    final LauncherSystem launchers;
    final ServerAutomationActors automationActors;
    final DamageProtectionRuntime protection;

    /**
     * Every resolved shot, off the same {@code WeaponFireEffectHook} production hands its broadcast
     * hook: the tracer a client draws is built from exactly these.
     */
    final List<WeaponFireEvent> weaponFireEvents = new ArrayList<>();

    /**
     * Issue #25's beam and spinal mounts, composed exactly as {@code VoidcraftBootstrap} composes
     * them. Issue #31's cascade fits no mount, so every call below is a no-op there; Issue #171's
     * engagement fits one on each ship, and since Issue #226 a shot walks every hull on its path.
     */
    final WeaponSystem weapons;

    /**
     * Whether this harness runs Issue #171's two-ship engagement: a crewed station pipeline, both
     * ships' shields and weapons, fires, repair, and typed ship alerts. Issue #31's cascade runs
     * without it, exactly as before.
     */
    final boolean engagement;

    /** Issue #224's IFF, fed by the damage engine and read by the sweep. Engagement only. */
    final IffAssessor iff;

    /** Issue #32's fires and secondary hazards. Engagement only. */
    final HazardSystem hazards;

    /** Everything else Issue #171's engagement composes; null outside it. */
    final CascadeCombat combat;

    /**
     * Issue #35 and #36's sensor, solution, and lock chain, composed exactly as {@code
     * VoidcraftBootstrap} composes it.
     *
     * <p>These are here because of what {@link #projectileSystem} is constructed with. Until Issue
     * #121 this harness handed {@code ProjectileSystem} a lambda that answered {@link
     * LockQuality#FULL} for every query, which is an outcome-deciding stand-in: a round guided by
     * a constant cannot tell a crew that has earned a firing solution from one that has not, so
     * the acceptance gate would have passed a build in which knowledge, designation, and locks did
     * nothing at all. The production provider is composed instead, and {@link
     * CascadeCompositionTest} fails if a lookalike is ever put back.
     */
    final KnowledgeLedger knowledge;

    final DiscoveredSubsystems discoveredSubsystems;

    final SpoofOverlay spoofOverlay = new SpoofOverlay();

    final SensorSuiteIndex sensorSuites;

    final SensorSweep sensorSweep;

    final TargetDesignationRegistry targetDesignations = new TargetDesignationRegistry();

    final TargetSolutionService targetSolutions;

    final LockRegistry lockRegistry = new LockRegistry(LockTuning.DEFAULT);

    final LockSystem locks;

    /**
     * The provider {@link #projectileSystem} was actually constructed with.
     *
     * <p>Separate from {@link #lockQuality} on purpose, and read by {@link #torpedoGuidance}. An
     * earlier revision of this harness queried the concrete field instead, which made every case
     * in {@link CascadeCompositionTest} a statement about a provider the round need not be using:
     * the constructor argument is a free variable, and reinstating the removed stand-in there left
     * four of the five cases green. Review caught it by putting the stand-in back and watching the
     * gate pass. This field is the argument, so a case that reads it is reading what the round is
     * steered by.
     */
    final LockQualityProvider guidanceProvider;

    final KnowledgeLockQualityProvider lockQuality;

    final ProjectileSystem projectileSystem;
    final ComponentTickDriver components;
    final AtmosphereTickDriver driver;
    final ShieldTickDriver shieldDriver;
    final BoundedCausalJournal journal = new BoundedCausalJournal(CausalJournalLimits.patrol());
    final RecordingEntityPort entities = new RecordingEntityPort();

    /**
     * P9 publishers, run once per tick after every commit and before the physics frame.
     *
     * <p>Replication is a phase of the production tick, not an afterthought a test bolts on at the
     * end of a run: a projection built from whatever state survived to tick 240 would say nothing
     * about what a client was actually told while the ship was venting. {@link CascadeClients}
     * registers here so its packets are produced on the same ticks the server would produce them.
     */
    private final List<Consumer<TickStamp>> replicationHooks = new ArrayList<>();

    /**
     * The presentation hooks {@code ShieldPowerSystem} calls in P8, after the consequence committed.
     *
     * <p>Production registers exactly one — {@code ShieldImpactBroadcastHook}, which needs a running
     * {@code MinecraftServer}. The list exists because the hook has to be handed to the constructor
     * while the thing that wants to subscribe ({@link CascadeClients}) needs a built harness first.
     * What rides it is the real {@link ShieldFailureEffectHook} interface at the real phase, so a
     * subscriber sees exactly the events, in exactly the order, the shipped hook sees.
     */
    private final List<ShieldFailureEffectHook> shieldEffectHooks = new ArrayList<>();
    private final ProfiledPhysicsPort profiledPhysics = new ProfiledPhysicsPort();

    /**
     * What the round itself did, off the production hook rather than inferred from its wake.
     *
     * <p>Review found two cases asserting that a round "flew past" and that a refused hit still
     * "arrived", and neither was witnessed: both were reading {@code committedPlans}, which says
     * only that nothing committed — a miss and a hit the server refused are the same absence.
     * {@link ProjectileEffectHook} is the interface production registers its client effects on,
     * and it separates them: {@code onImpact} fires where the round reached a hull, {@code onMiss}
     * where it ran out of range without reaching one.
     */
    private final ProjectileEventRecorder projectileEvents = new ProjectileEventRecorder();

    private boolean flying;
    private long intentSequence = 1L;

    /**
     * Issue #31 §9's instrumentation, all of it off unless a benchmark turns it on.
     *
     * <p>Every field below is written by {@link #step} and read by {@link
     * CascadeProfileBenchmarkTest}. None of them decides anything: the phase profiler is null until
     * a case attaches one, the graph-work counters accumulate what the two schedulers already
     * return from their own pumps, and the atmosphere view is the one the solve produced.
     *
     * <p><b>A tick allocates nothing for any of it.</b> The counters are primitive fields and a
     * {@link GraphWork} is built only when an accessor is called, which happens once per measured
     * window rather than once per tick; the profiler and the observer are null while detached. An
     * earlier revision accumulated through immutable records instead, and an A/B against {@code
     * origin/main} measured that at 223 bytes a tick — small against a tick {@link
     * CascadeAllocationBenchmarkTest} measures in the tens of thousands, and cleanly separable in
     * its deterministic early window, so it is removed rather than documented.
     */
    private CascadePhaseProfiler profiler;

    private Consumer<TickStamp> tickObserver;

    private Consumer<CascadeTickProfile> everyTickProfile;

    private long compartmentPumps;
    private long compartmentSyncVisits;
    private long compartmentPublished;
    private long lastCompartmentSyncVisits;
    private long lastCompartmentPublished;
    private long powerPumps;
    private long powerSyncVisits;
    private long powerPublished;
    private long lastPowerSyncVisits;
    private long lastPowerPublished;
    private AtmosphereShipView lastAtmosphereView;
    private long intentSubmittedNanos = -1L;
    private long commandToFrameNanos = -1L;

    ComponentKey starboardThruster;
    ComponentKey portThruster;
    ComponentKey lowerStarboardThruster;
    ComponentKey lowerPortThruster;
    ComponentKey starboardEmitter;

    ShipKey attacker;
    ComponentKey torpedoLauncher;
    ComponentKey torpedoMagazine;
    ComponentKey boatArray;

    /**
     * Whether the boat sails with a tactical officer aboard.
     *
     * <p>False leaves the hull, the array, and the power exactly as they are and takes away only
     * the seat, which is what makes the resulting refusal a fact about entitlement rather than
     * about hardware: an array with nobody to read it produces no contact for anybody, so there is
     * no solution to designate and no lock to hold.
     */
    private boolean crewTorpedoBoat = true;

    /**
     * The shield balance Issue #31's canonical ship was designed against: the Issue #21 reference,
     * 96 watt-ticks per emitter, named rather than inherited from whatever the default is.
     *
     * <p>The fixture is a lightly shielded hull — one emitter on its starboard face — and its whole causal
     * chain (armour, plating, the critical conduit, Deck 6 to vacuum) is sized for one torpedo that
     * defeats that face and carries about 1900 of its 2000 onward. Under the standard balance a
     * one-emitter face holds 1000, a torpedo leaves 1000, and the chain stops at the armour, which is
     * the rebalance working rather than this fixture breaking. A live server reproduces it with
     * {@code -Dvoidcraft.shieldTuning=issue21}, as {@code scripts/torpedo-cascade-smoke.sh} does.
     */
    static final ShieldTuning CANONICAL_SHIELDS = ShieldTuning.issue21Reference();

    CascadeHarness() {
        this(CascadeShip.FRAME_ANCHOR, CANONICAL_SHIELDS);
    }

    /**
     * @param frameAnchor the model point the ship's frame is anchored at, and therefore the bearing
     *     a guided round runs in on
     * @param shieldTuning the shield tuning this ship's emitters are built to
     */
    CascadeHarness(ModelPoint frameAnchor, ShieldTuning shieldTuning) {
        this(frameAnchor, shieldTuning, false);
    }

    /**
     * Issue #171's engagement: the same hull, the same composition, and a crewed second ship.
     *
     * @return a harness in engagement mode, before either crew has boarded
     */
    static CascadeHarness engagement() {
        return new CascadeHarness(CascadeShip.FRAME_ANCHOR, CANONICAL_SHIELDS, true);
    }

    /**
     * @param frameAnchor the model point the ship's frame is anchored at
     * @param shieldTuning the shield tuning this ship's emitters are built to
     * @param engagement whether to compose Issue #171's engagement
     */
    CascadeHarness(ModelPoint frameAnchor, ShieldTuning shieldTuning, boolean engagement) {
        this.engagement = engagement;
        ship = world.addShip(
                new ShipFrame(FakeShipWorld.OVERWORLD, frameAnchor,
                        new WorldPoint(2000, 80, 2000), Rotation.IDENTITY, 1.0),
                new MassProperties(60_000.0, CascadeShip.CENTRE_OF_MASS),
                CascadeShip.blocks());

        ComponentTypeCatalog types = new ComponentTypeCatalog();
        AtmosphereTypes.registerInto(types);
        PowerTypes.registerInto(types);
        ThrusterTypes.registerInto(types);
        LauncherTypes.registerInto(types);
        SensorTypes.registerInto(types);
        WeaponTypes.registerInto(types);
        PointDefenseTypes.registerInto(types);
        types.register(ShieldEmitterTypes.emitterDescriptor());
        registry = new ComponentRegistry(types);

        ComponentDiscoveryCatalog rules = new ComponentDiscoveryCatalog();
        AtmosphereDiscoveryRules.registerInto(rules);
        PowerDiscoveryRules.registerInto(rules);
        discovery = new IncrementalComponentDiscovery(registry, rules, world.blocks(), world.lifecycle());

        atmosphere = new CompartmentTopologySystem(
                new CompartmentTopologyScheduler(CompartmentTopologyBudgets.tierS(), RegionGraphEngine::new),
                ProductionSealCatalog.create(), world.blocks(), registry, Optional.of(journal),
                CompartmentTopologySystem.DEFAULT_LOOSE_CELL_CAPACITY,
                CompartmentTopologySystem.DEFAULT_PENDING_REGION_CAPACITY);
        power = new PowerNetworkSystem(
                registry, new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        allocation = new PowerAllocationSystem(registry, power, Optional.of(journal));
        reactors = new ReactorThermalSystem(
                registry, power, allocation, ReactorTuning.defaults(), Optional.of(journal));
        allocation.governGeneration(reactors);
        gas = new CompartmentAtmosphereSystem(
                atmosphere, registry, allocation, AtmosphereTuning.defaults(), Optional.of(journal));
        shields = new ShieldSystem(registry, Optional.of(journal), Optional.of(world.blocks()));
        shieldPower = new ShieldPowerSystem(
                registry, shields, allocation, power, shieldTuning,
                ShieldFrequencyTuning.defaults(), Optional.of(journal),
                Optional.of(new ShieldEffectFanout()));
        try {
            java.nio.file.Path claims = java.nio.file.Files.createTempFile(
                    "voidcraft-cascade-claims-", ".txt");
            claims.toFile().deleteOnExit();
            java.nio.file.Files.writeString(claims,
                    "ship." + ship.value() + "=actor:" + TORPEDO_ACTOR.value() + "\n");
            protection = new DamageProtectionRuntime(claims);
            protection.reload();
        } catch (java.io.IOException failed) {
            throw new AssertionError("could not prepare server claim fixture", failed);
        }
        damage = new DamageEngine(
                world.directory(), world.state(), world.blocks(), registry, shields, shieldPower,
                ProductionMaterialCatalog.create(), DamageConfig.defaults(DamageTier.S),
                protection.policy(),
                damageState,
                new BoundedInvalidationQueue(256), Optional.of(journal));
        decompression = new DecompressionSystem(
                registry, atmosphere, atmosphere, gas, allocation, world.state(), entities,
                DecompressionTuning.defaults());
        propulsion = new PropulsionSystem(registry, Optional.of(journal));
        helm = new HelmSystem(propulsion, new PropulsionCommands(propulsion, registry));
        helmCommands = new HelmCommands(helm);
        flight = new FlightTickDriver(helm, propulsion, new PhysicsResultIngestor(propulsion));
        if (engagement) {
            // VoidcraftBootstrap's own composition: the environment reads the compartments and
            // their gas, spread and burn go through the Ship API block port, and a fire's block
            // damage is minted as an ordinary damage plan.
            hazards = new HazardSystem(
                    HazardTuning.defaults(),
                    new CompartmentHazardEnvironment(atmosphere, gas),
                    new ShipBlockHazardSpreadPort(world.blocks(), HazardFuelCatalog.defaults()),
                    Optional.of(registry),
                    Optional.of(new ShipBlockHazardBlockDamagePort(
                            world.blocks(), HazardFuelCatalog.defaults(), damage::nextBlockPlanId)));
            world.lifecycle().addLifecycleListener(hazards);
            damage.addCommitObserver(hazards);
            registry.addListener(hazards);
            alerts = new BridgeAlertSystem(
                    reactors, Optional.of(shieldPower), Optional.of(decompression), Optional.of(hazards));
        } else {
            hazards = null;
            alerts = new BridgeAlertSystem(reactors, Optional.of(shieldPower), Optional.of(decompression));
        }
        projectiles = new ProjectileRegistry();
        automationActors = new ServerAutomationActors(world.directory());
        world.lifecycle().addLifecycleListener(automationActors);
        launchers = new LauncherSystem(
                registry, allocation, projectiles, world.state(), automationActors);
        weapons = new WeaponSystem(
                registry, allocation, damage, world.state(), world.blocks(), world.locator(),
                Optional.of(weaponFireEvents::add), automationActors, shields.fieldLookup());
        // Issue #35 and #36's chain, in VoidcraftBootstrap's own order and with its own tunings.
        // Nothing here is a fixture value: the budget, the decay policy, the sweep budget, the
        // scan thresholds, the emission tuning, and the lock tuning are the ones the dedicated
        // server composes.
        ShieldSnapshotSource shieldSnapshots = ShieldSnapshotSource.of(shields);
        knowledge = new KnowledgeLedger(SENSOR_BUDGET, DecayPolicy.DEFAULT);
        // Issue #224's IFF, built before the sweep because the sweep asks it per observation. Nobody
        // in the engagement is on a scoreboard team, so allegiance is empty and every relation is
        // earned by conduct: a hit, a lock, a designation.
        iff = engagement
                ? new IffAssessor(knowledge, lockRegistry, targetDesignations, Map::of, IffTuning.DEFAULTS)
                : null;
        if (iff != null) {
            damage.addSubmitObserver(iff);
        }
        discoveredSubsystems =
                new DiscoveredSubsystems(SensorSweepBudget.DEFAULT.analysedTargetsPerObserver());
        ComponentTruthContributor componentTruth =
                new ComponentTruthContributor(registry, SubsystemCatalog.builtIn());
        sensorSuites = new SensorSuiteIndex(registry, SensorPowerPort.ofAllocation(allocation));
        sensorSweep = new SensorSweep(
                knowledge,
                sensorSuites,
                new ShipDirectorySensorWorldView(
                        world.directory(),
                        world.state(),
                        new ShipEmissionSource(registry, shieldSnapshots),
                        HullExtentSource.ofShields(shieldSnapshots, NOMINAL_HULL_SIZE_METRES)),
                PhysicalTruthAssembler.of(
                        componentTruth, new ShieldTruthContributor(shieldSnapshots)),
                componentTruth,
                discoveredSubsystems,
                spoofOverlay,
                SensorEnvironment.CLEAR,
                SensorSweepBudget.DEFAULT,
                ScanThresholds.DEFAULT,
                EmissionTuning.DEFAULT,
                iff == null ? RelationSource.NONE : iff);
        targetSolutions = new TargetSolutionService(
                knowledge, discoveredSubsystems, TargetSolutionTuning.DEFAULT);
        locks = new LockSystem(
                knowledge, targetDesignations, targetSolutions, lockRegistry, LockTuning.DEFAULT);
        lockQuality = new KnowledgeLockQualityProvider(
                knowledge, targetSolutions, targetDesignations, lockRegistry, LockTuning.DEFAULT);
        guidanceProvider = lockQuality;
        // The game's own field lookup (VoidcraftBootstrap): a round meets a charged face on the bubble, not on the
        // hull, and since ADR-0108 Amendment 2 carries what is left through a face it collapses.
        projectileSystem = new ProjectileSystem(
                projectiles, guidanceProvider, world.state(), world.locator(),
                world.blocks(), damage, world.directory(), shields.fieldLookup());
        projectileSystem.addEffectHook(projectileEvents);

        components = new ComponentTickDriver(discovery, 8_192, 512);
        driver = new AtmosphereTickDriver(atmosphere, gas, 8_192);
        shieldDriver = new ShieldTickDriver(shieldPower);

        // The listener graph VoidcraftBootstrap builds, in its order. A committed damage plan is
        // the only thing that tells atmosphere a hull opened, because damage mutates blocks
        // without publishing a structure event.
        world.blocks().addStructureListener(atmosphere);
        registry.addListener(atmosphere);
        registry.addListener(power);
        registry.addListener(allocation);
        registry.addListener(reactors);
        registry.addListener(propulsion);
        damage.addCommitObserver(atmosphere);
        world.lifecycle().addLifecycleListener(atmosphere);
        world.lifecycle().addLifecycleListener(power);
        world.lifecycle().addLifecycleListener(allocation);
        world.lifecycle().addLifecycleListener(reactors);
        world.lifecycle().addLifecycleListener(gas);
        world.lifecycle().addLifecycleListener(shields);
        world.blocks().addStructureListener(shields);
        world.lifecycle().addLifecycleListener(shieldPower);
        world.lifecycle().addLifecycleListener(damage);
        world.lifecycle().addLifecycleListener(decompression);
        world.lifecycle().addLifecycleListener(propulsion);
        world.lifecycle().addLifecycleListener(helm);
        world.lifecycle().addLifecycleListener(flight);
        world.lifecycle().addLifecycleListener(projectileSystem);

        helm.setGains(ship, new AssistGains(0.05, 0.4, 0.0, 0.0, 0.0, 0.0, 0.0));

        // The same epoch every production listener sees: the ship leaves the loaded set and comes
        // back, so nothing is admitted by a test reaching past the lifecycle.
        world.suspend(ship);
        world.reload(ship);
        combat = engagement ? new CascadeCombat(this) : null;
    }

    ShipHandle handle() {
        return world.handleOf(ship);
    }

    /**
     * Registers a P9 publisher.
     *
     * @param hook run once per tick, after every commit and before the physics frame
     */
    void addReplicationHook(Consumer<TickStamp> hook) {
        replicationHooks.add(hook);
    }

    /**
     * Subscribes to committed shield consequences, at the phase the shipped broadcast hook runs.
     *
     * @param hook called in P8 once per committed impact or failure
     */
    void addShieldEffectHook(ShieldFailureEffectHook hook) {
        shieldEffectHooks.add(hook);
    }

    ShipHandle attackerHandle() {
        return world.handleOf(attacker);
    }

    /**
     * Holds a forward stick every tick, so the allocator is answering a real demand when the port
     * thruster stops being served.
     *
     * <p>Without a standing demand the propulsion solve has nothing to reduce and "the envelope
     * changed" would be unobservable — not because the ship is undamaged but because nobody asked
     * it to move. The grant and the intent both go through {@code HelmCommands}, the same path a
     * seated pilot's console uses.
     */
    private void submitFlightIntent(TickStamp tick) {
        if (!flying) {
            return;
        }
        ControlToken token = helm.tokenOf(ship).orElseGet(() -> helmCommands
                .grant(HelmCommandOrigin.SERVER, handle(), PILOT, 1L, tick).orElseThrow());
        boolean accepted = helmCommands.submitIntent(
                HelmCommandOrigin.CLIENT, handle(), PILOT, token.id(), intentSequence++,
                new HelmIntent(FORWARD, ModelVector.ZERO, Optional.empty(), Optional.empty(),
                        1.0, AssistFlags.NONE, false),
                tick).isAvailable();
        // Stamped after the intent is accepted rather than before the call, so the span measured is
        // command-to-frame and not command-plus-its-own-validation-to-frame -- and only when it was
        // accepted, so a refused command cannot contribute a latency for a frame it never reached.
        if (accepted) {
            intentSubmittedNanos = System.nanoTime();
        }
    }

    /** Starts holding a forward stick from the next tick on. */
    void flyForward() {
        flying = true;
    }

    /** This tick's committed propulsion solution, when the solve produced one. */
    Optional<PropulsionSolution> solution() {
        return propulsion.solutionOf(ship);
    }

    /** What Helm currently reports about the ship's control authority. */
    Optional<ControlAuthoritySnapshot> authority() {
        return helm.authorityOf(ship);
    }

    /** The throttle the allocator commanded for one actuator this tick, or zero if it commanded none. */
    double throttleOf(ComponentKey actuator) {
        return solution().stream()
                .flatMap(current -> current.allocation().commands().stream())
                .filter(command -> command.key().equals(actuator))
                .mapToDouble(ActuatorCommand::throttle)
                .findFirst()
                .orElse(0.0);
    }

    /** Why the allocator left an actuator out of this tick's solution, if it did. */
    Optional<ActuatorExclusionReason> exclusionOf(ComponentKey actuator) {
        return solution().map(current -> current.feasibility().exclusions().get(actuator));
    }

    /** Opens the Deck 6 blast door and arms it, through the production door-command path. */
    void armBulkhead() {
        ComponentKey door = componentAt(AtmosphereTypes.DOOR, CascadeShip.BULKHEAD_CELL).orElseThrow();
        DoorRequestResult opened =
                decompression.requestDoor(handle(), door, DoorControlCommand.OPEN, world.tick());
        if (!opened.isAccepted()) {
            throw new IllegalStateException("the blast door refused to open: " + opened.fault());
        }
        settle();
        DoorRequestResult armed =
                decompression.requestDoor(handle(), door, DoorControlCommand.AUTOMATIC, world.tick());
        if (!armed.isAccepted()) {
            throw new IllegalStateException("the blast door refused to arm: " + armed.fault());
        }
        settle();
    }

    /**
     * Replaces the port region's committed state with a given charge and frequency.
     *
     * <p>This is {@code ShieldSystem.replaceRegion}, the same P8 entry point {@code
     * ShieldPowerSystem} commits its own recharge through — the variants below need a region at a
     * known charge and a known frequency on the tick the round lands, and waiting for a recharge
     * curve to arrive there would make the scenario depend on how long the run happened to be.
     *
     * @param charge stored energy the region holds
     * @param frequencyDeciGhz the frequency the region is currently modulated to
     */
    void setStarboardShield(double charge, int frequencyDeciGhz) {
        ShieldBankSnapshot bank = shields.snapshot(ship).orElseThrow();
        ShieldRegionState current = bank.region(ShieldRegion.STARBOARD);
        shields.replaceRegion(ship, bank.revision(), new ShieldRegionState(
                ShieldRegion.STARBOARD, Math.max(current.capacity(), charge), charge, true, false,
                frequencyDeciGhz, current.emitters(), current.heat(), current.overcharge(),
                current.overchargeStress(), 0, 0, current.overchargeTargetPermille(),
                frequencyDeciGhz, current.modulationPhaseTicks(), current.reinforcementPermille()))
                .orElseThrow();
    }

    /** The frequency a round from {@code ProjectileSystem} carries; the midpoint of the legal band. */
    static int neutralFrequencyDeciGhz() {
        return (ShieldFrequencyTuning.MIN_FREQUENCY_DECI_GHZ
                + ShieldFrequencyTuning.MAX_FREQUENCY_DECI_GHZ) / 2;
    }

    /** Marks one component inoperative through the registry, as a prior hit would have left it. */
    void disable(ComponentKey component) {
        ComponentRecord record = registry.get(component, ship).orElseThrow();
        registry.update(component, ship, record.revision(), new ComponentHealth(0, 100),
                ComponentOperatingState.INOPERATIVE, record.extension(),
                ComponentCause.EXPLICIT_MUTATION, world.tick()).orElseThrow();
    }

    /** Cuts one block out of the world the way a prior repair or hit would have left it. */
    void removeBlock(BlockCell cell) {
        world.authorBlockChange(ship, new BlockMutation.RemoveBlock(cell));
    }

    /**
     * Takes the torpedo boat's generator out of the world.
     *
     * <p>Not a switch on the array: the block goes, discovery retires the generator component, the
     * boat's power graph loses its only source, and the allocator stops serving the array — which
     * is the chain {@code SensorPowerPort.ofAllocation} actually reads. Disabling the array
     * directly would prove the sweep skips a disabled array and say nothing about power.
     */
    void killBoatGenerator() {
        for (BlockCell cell : BOAT_GENERATOR_CELLS) {
            world.authorBlockChange(attacker, new BlockMutation.RemoveBlock(cell));
        }
    }

    /** The torpedo boat's hull: its magazine, its array's mount, and the power that feeds it. */
    private static Map<BlockCell, BlockTypeId> boatBlocks() {
        Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
        blocks.put(MAGAZINE_CELL, CascadeShip.PLATING);
        blocks.put(BOAT_ARRAY_CELL, CascadeShip.PLATING);
        for (BlockCell cell : BOAT_CONDUIT_CELLS) {
            blocks.put(cell, PowerTypes.CONDUIT_BLOCK);
        }
        for (BlockCell cell : BOAT_GENERATOR_CELLS) {
            blocks.put(cell, PowerTypes.GENERATOR_BLOCK);
        }
        blocks.put(TUBE_GENERATOR_CELL, PowerTypes.GENERATOR_BLOCK);
        return blocks;
    }

    /** Demanded watts for one component on the torpedo boat. */
    int boatDemandedWatts(ComponentKey component) {
        return allocation.last(attacker)
                .map(view -> view.attached().get(component))
                .map(PowerConsumerShare::demand)
                .orElse(0);
    }

    /** Delivered watts for one component on the torpedo boat, or zero when it is served none. */
    int boatDeliveredWatts(ComponentKey component) {
        return allocation.last(attacker)
                .map(view -> view.attached().get(component))
                .map(PowerConsumerShare::served)
                .orElse(0);
    }

    /** Adds a block, so a variant can build the alternate route the baseline deliberately lacks. */
    void placeBlock(BlockCell cell, BlockTypeId type) {
        world.authorBlockChange(ship, new BlockMutation.SetBlock(cell, type));
    }

    /** The blast door's own committed extension, which is where its position and policy live. */
    DoorExtension door() {
        ComponentKey key = componentAt(AtmosphereTypes.DOOR, CascadeShip.BULKHEAD_CELL).orElseThrow();
        return (DoorExtension) registry.get(key, ship).orElseThrow().extension().orElseThrow();
    }

    /**
     * Puts one crewman in a cell, for the decompression adapter to report as a candidate.
     *
     * @param cell the ship-local cell to stand them in
     * @param id a distinct id, so several crew can be told apart in the applied effects
     * @return the key the effects will be recorded under
     */
    DecompressionEntityKey stageCrewman(BlockCell cell, long id) {
        DecompressionEntityKey key = new DecompressionEntityKey(0xC5EEL, id);
        entities.stage(new DecompressionEntitySnapshot(
                key, DecompressionEntityCategory.PLAYER, cell.centreInModel(), 80.0, false));
        return key;
    }

    /** The authoritative status of the Deck 6 blast door in this tick's decompression view. */
    Optional<BulkheadStatus> bulkhead() {
        return decompression.last(ship).stream()
                .flatMap(view -> view.bulkheads().stream())
                .filter(status -> status.cell().equals(CascadeShip.BULKHEAD_CELL))
                .findFirst();
    }

    /**
     * Stands a torpedo boat off the target's starboard beam, on the exact bearing of one hull cell.
     *
     * <p>The launcher's mount is the projectile's spawn point and the requested aim is its heading
     * ({@code LauncherSystem.resolveLaunches}), so aligning the boat's own frame with the world
     * position of {@code aimCell}'s centre is what puts the round on the intended bearing from the
     * first tick. Guidance then holds it there rather than fighting it: both shipped munition
     * presets are {@code LOCK_FOLLOWING} and steer at the target's {@code ShipFrame.worldAnchor},
     * which {@link CascadeShip#FRAME_ANCHOR} places at the centre of Deck 6 on this same bearing.
     * The round therefore flies a straight line down the deck and meets the starboard flank first, which
     * is what a real guided torpedo aimed at a hull does. Everything about the shot is the
     * production path — a real magazine round, a real launcher's heat and cooldown, a real lock, and
     * a real spawn into the real registry.
     *
     * <p>Note that this advances the world two ticks before returning: the boat's conduits and
     * generator do not exist as components until discovery runs in P2, and they have to be rated
     * before anything draws through them.
     *
     * @param aimCell the hull cell the torpedo is aimed at
     */
    void positionTorpedoBoat(BlockCell aimCell) {
        positionTorpedoBoat(aimCell, 0.0);
    }

    /**
     * The same stand-off, displaced along the target's {@code z} axis.
     *
     * <p>A round fired from here flies a heading parallel to the bearing rather than down it, so
     * it arrives {@code lateralOffsetMetres} off the aim cell and only guidance can put it back.
     * That is what makes the lock load-bearing in a scenario where the boat is otherwise aimed so
     * exactly that a round with no guidance at all coasts into the hull anyway — the shape the
     * cascade had before Issue #121, and the reason a constant-quality stand-in could sit in it
     * undetected.
     *
     * @param aimCell the hull cell the bearing is taken from
     * @param lateralOffsetMetres metres to displace the boat along {@code +z}
     */
    void positionTorpedoBoat(BlockCell aimCell, double lateralOffsetMetres) {
        ShipFrame targetFrame = world.frameOf(ship);
        WorldPoint aimPoint = targetFrame.toWorld(aimCell.centreInModel());
        WorldPoint boatAt = new WorldPoint(
                aimPoint.x() - armingRunMetres(ProjectileTuning.torpedoDefaults()),
                aimPoint.y(),
                aimPoint.z() + lateralOffsetMetres);
        // The boat's own frame is anchored on its launcher's cell centre, so the mount — and
        // therefore the round's spawn point — is exactly on the bearing rather than half a cell off
        // it on all three axes. An earlier draft anchored at the model origin, and the resulting
        // half-metre offset in y was enough for guidance to walk the round a whole deck down over
        // the twenty ticks its fuse takes to arm.
        attacker = world.addShip(
                new ShipFrame(FakeShipWorld.OVERWORLD, LAUNCHER_CELL.centreInModel(), boatAt,
                        Rotation.IDENTITY, 1.0),
                new MassProperties(500.0, ModelPoint.ORIGIN),
                boatBlocks());
        world.suspend(attacker);
        world.reload(attacker);
        automationActors.register(attackerHandle(), TORPEDO_ACTOR);
        boatArray = registry.register(
                attacker, SensorTypes.SURVEY_ARRAY,
                new ComponentPlacement(BOAT_ARRAY_CELL, PORT),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                Optional.of(new SensorExtension(SensorTypes.SURVEY_ARRAY, SensorMode.FOCUSED)),
                ComponentCause.EXPLICIT_MUTATION, world.tick()).orElseThrow().key();
        // The seat. An automation ship has no console to sit at, so the observer is registered
        // into the ledger directly rather than reconciled out of a station session by
        // SensorObserverSync. That is the one substitution in this chain and it is an identity,
        // not an outcome: what this seat is told is decided by the sweep against
        // StationPermissions.standard(), and every number the round is guided by is computed
        // downstream of it by production code.
        if (crewTorpedoBoat) {
            knowledge.register(ObserverContext.seated(
                    TORPEDO_OBSERVER, TORPEDO_ACTOR, attacker, StationRoles.TACTICAL, 0L,
                    StationPermissions.standard(), SharePolicy.CREW));
        }
        // Discovery authors the boat's conduits on the next P2, and they arrive at the default
        // link rating. Rate them before anything draws through them, for the reason
        // widenDiscoveredConduits(ShipKey) gives.
        run(2);
        widenDiscoveredConduits(attacker);
        upratePlant(attacker);
        torpedoLauncher = registry.register(
                attacker, LauncherTypes.LAUNCHER_MOUNT,
                new ComponentPlacement(LAUNCHER_CELL, PORT),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                Optional.of(new LauncherExtension(
                        LauncherTypes.LAUNCHER_MOUNT, MunitionKind.TORPEDO,
                        new LauncherState(0, 0, ThermalAlarmLevel.NOMINAL))),
                ComponentCause.EXPLICIT_MUTATION, world.tick()).orElseThrow().key();
        torpedoMagazine = registry.register(
                attacker, LauncherTypes.MAGAZINE,
                new ComponentPlacement(MAGAZINE_CELL, PORT),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                Optional.of(new MagazineExtension(
                        LauncherTypes.MAGAZINE, Optional.of(torpedoLauncher), MunitionKind.TORPEDO,
                        new MagazineState(4, 0, MunitionKind.TORPEDO))),
                ComponentCause.EXPLICIT_MUTATION, world.tick()).orElseThrow().key();
    }

    /**
     * The smallest displacement that puts an unguided round outside the target's shield field.
     *
     * <p>Derived from the hull the fixture actually built and the standoff {@code ShieldSystem}
     * actually fitted (Issue #109), rather than chosen: a hard-coded number would be a
     * fixture value tuned around whatever the ship happens to be, and would stop meaning "misses"
     * the first time a deck is added. The extra metre is clearance, so the answer does not sit on
     * the boundary the classifier is deciding.
     *
     * @param aimCell the cell the bearing is taken from
     * @return metres along {@code +z} at which a straight round passes the whole field
     */
    double clearOfFieldOffsetMetres(BlockCell aimCell) {
        BlockRegion extent = world.blocks().extentOf(handle()).orElseThrow();
        return (extent.max().z() + 1 - aimCell.z()) + FIELD_STANDOFF_METRES + 1.0;
    }

    /**
     * Runs until the boat's tube has been served its launch power (Issue #239), as a crew waits for the
     * console to read ARMED; bounded, so a tube nothing can serve fails the launch that follows by name.
     */
    void armTorpedoTube() {
        for (int i = 0; i < 40 && !torpedoTubePowered(); i++) {
            run(1);
        }
    }

    private boolean torpedoTubePowered() {
        return registry.get(torpedoLauncher, attacker).value()
                .flatMap(ComponentRecord::extension)
                .filter(LauncherExtension.class::isInstance)
                .map(extension -> ((LauncherExtension) extension).state().powered())
                .orElse(false);
    }

    /**
     * Queues one torpedo down the boat's bearing through the production command path.
     *
     * @param sequence the launch command's sequence number
     * @return the launcher's own verdict, so a refusal is visible rather than silent
     */
    LauncherResult<Void> fireTorpedo(long sequence) {
        return launchers.requestLaunchAutomation(
                LauncherCommandOrigin.SERVER, attackerHandle(), torpedoLauncher,
                Optional.of(new TargetRef(ship)), PORT, sequence, world.tick());
    }

    TickStamp tick() {
        return world.tick();
    }

    /** Installs the components no discovery rule authors: thrusters and the starboard shield emitter. */
    void installMounts() {
        starboardThruster = registerThruster(CascadeShip.STARBOARD_THRUSTER_CELL);
        portThruster = registerThruster(CascadeShip.PORT_THRUSTER_CELL);
        lowerStarboardThruster = registerThruster(CascadeShip.LOWER_STARBOARD_THRUSTER_CELL);
        lowerPortThruster = registerThruster(CascadeShip.LOWER_PORT_THRUSTER_CELL);
        starboardEmitter = register(
                ShieldEmitterTypes.EMITTER, CascadeShip.STARBOARD_EMITTER_CELL, UP, Optional.empty());
        // Issue #109: ShieldSystem fits this hull's field box to CascadeShip.blocks() itself, the
        // moment world.reload(ship) first gives it a bank in the constructor — no explicit fit
        // needed here any more.
        long revision = shields.snapshot(ship).orElseThrow().revision();
        shields.setEmitters(ship, revision, ShieldRegion.STARBOARD, List.of(starboardEmitter)).orElseThrow();
    }

    ComponentKey registerThruster(BlockCell cell) {
        return register(
                ThrusterTypes.MANEUVERING_THRUSTER,
                cell,
                new ModelVector(0, 0, 1),
                Optional.of(new ThrusterExtension(
                        ThrusterTypes.MANEUVERING_THRUSTER, THRUST_NEWTONS,
                        ActuatorControlState.ENABLED, 0.0, 0.0, Optional.empty())));
    }

    ComponentKey register(
            ComponentTypeId typeId,
            BlockCell cell,
            ModelVector forward,
            Optional<ComponentExtension> extension) {
        return registry.register(
                ship, typeId, new ComponentPlacement(cell, forward), new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL, extension, ComponentCause.EXPLICIT_MUTATION,
                world.tick()).orElseThrow().key();
    }

    /**
     * One whole server tick, in {@code VoidcraftBootstrap}'s phase order.
     *
     * @param tick the stamp this tick runs under
     */
    void step(TickStamp tick) {
        if (everyTickProfile != null) {
            everyTickProfile.accept(step(tick, true));
        } else {
            step(tick, false);
        }
    }

    /**
     * Profiles every tick from now on, whichever caller steps it, or stops when {@code sink} is null.
     *
     * <p>Issue #171's engagement is stepped from a dozen places — the crews' waits, the settle loops,
     * the flights — and its tick-time budget is a statement about all of them. Routing every
     * {@link #step} through {@link #profileStep} while a sink is attached measures the whole fight
     * rather than whichever loops a case remembered to instrument. Profiled ticks run the production
     * path {@code VoidcraftBootstrap} runs — P0 reconciliation, P1 physics ingest, and the flight
     * driver's solve — which the unprofiled path shortcuts.
     *
     * @param sink receives each tick's profile, or null to stop
     */
    void profileEveryTick(Consumer<CascadeTickProfile> sink) {
        this.everyTickProfile = sink;
    }

    /**
     * One whole server tick with the work and timing evidence Issue #31 section 9 names.
     *
     * @param tick the stamp this tick runs under
     * @return per-phase timing and bounded-work counters from this exact pass
     */
    CascadeTickProfile profileStep(TickStamp tick) {
        return step(tick, true);
    }

    private CascadeTickProfile step(TickStamp tick, boolean profiled) {
        EnumMap<TickPhase, Long> phaseNanos = profiled
                ? new EnumMap<>(TickPhase.class)
                : null;
        intentSubmittedNanos = -1L;
        commandToFrameNanos = -1L;
        if (profiler != null) {
            profiler.startTick();
        }

        long phaseStart = phaseStart(profiled);
        // P0: reconcile the loaded set before any system reads it.
        if (profiled) {
            world.reconcileLifecycle();
        }
        recordPhase(phaseNanos, TickPhase.P0_RECONCILE_LIFECYCLE, phaseStart);

        phaseStart = phaseStart(profiled);
        // P1: consume the physics result produced after the previous tick's P10 publication.
        if (profiled) {
            profiledPhysics.expectTarget(propulsion.lastPublishedFrame(ship));
        }
        PhysicsIngestSummary physicsIngest = profiled
                ? flight.ingestPhysics(world.directory(), profiledPhysics)
                : PhysicsIngestSummary.EMPTY;
        recordPhase(phaseNanos, TickPhase.P1_INGEST_PHYSICS_RESULTS, phaseStart);

        phaseStart = phaseStart(profiled);
        // P2: block notifications reach discovery and the compartment mirror.
        enterPhase(CascadePhase.P2_STRUCTURE);
        components.applyStructureEvents(tick);
        driver.applyStructureEvents(tick);
        if (profiled) {
            flight.bind(world.directory(), world.state());
        }
        recordPhase(phaseNanos, TickPhase.P2_APPLY_STRUCTURE_EVENTS, phaseStart);

        phaseStart = phaseStart(profiled);
        // P3: transient reservations, declared before the solve decides whether they arrive.
        enterPhase(CascadePhase.P3_DEMAND);
        long commandStart = profiled && flying ? System.nanoTime() : 0L;
        if (!profiled) {
            helm.bindActiveShips(world.directory(), world.state());
            propulsion.bindActiveShips(world.directory(), world.state());
        }
        if (combat != null) {
            // P3, first: the station bus drains what the crews pressed last tick, through stages 5
            // to 10 and the shipped handler, exactly where VoidcraftBootstrap drains it.
            combat.ingestCommands(tick);
        }
        submitFlightIntent(tick);
        shieldDriver.declareDemand(handle(), tick);
        weapons.declareDemand(handle(), tick);
        driver.declareLifeSupportDemand(handle(), tick);
        decompression.declareBulkheadDemand(handle(), tick);
        launchers.declareDemand(handle(), tick);
        if (attacker != null) {
            launchers.declareDemand(attackerHandle(), tick);
            weapons.declareDemand(attackerHandle(), tick);
        }
        if (combat != null) {
            combat.declareDemand(tick);
        }
        recordPhase(phaseNanos, TickPhase.P3_INGEST_COMMANDS, phaseStart);

        phaseStart = phaseStart(profiled);
        // P4: publish completed bounded topology jobs.
        enterPhase(CascadePhase.P4_TOPOLOGY);
        CompartmentTickResult compartmentGraph = driver.publishTopology();
        recordCompartmentPump(compartmentGraph);
        PowerTickResult powerGraph = power.pumpTopology();
        recordPowerPump(powerGraph);
        recordPhase(phaseNanos, TickPhase.P4_PUBLISH_TOPOLOGY, phaseStart);

        phaseStart = phaseStart(profiled);
        // P5: generation, routing, allocation, heat.
        enterPhase(CascadePhase.P5_POWER);
        allocation.solve(handle(), tick);
        reactors.step(handle(), tick);
        // Production's P5 loop runs over every active ship, and the boat is one. Without its own
        // solve the allocator never publishes a view for it, SensorPowerPort reports its array
        // unpowered, and the sweep below is silent — which is the correct behaviour for an array
        // nothing is serving, and would be the wrong reason for this scenario to see nothing.
        if (attacker != null) {
            allocation.solve(attackerHandle(), tick);
            reactors.step(attackerHandle(), tick);
        }
        shieldDriver.step(handle(), tick);
        // P5, right after the shield step, exactly where VoidcraftBootstrap.endTick solves weapons:
        // capacitors charge against this tick's allocation before anything in P6 runs.
        weapons.solve(handle(), tick);
        if (combat != null && attacker != null) {
            shieldDriver.step(attackerHandle(), tick);
        }
        if (attacker != null) {
            weapons.solve(attackerHandle(), tick);
        }
        recordPhase(phaseNanos, TickPhase.P5_SOLVE_POWER, phaseStart);

        phaseStart = phaseStart(profiled);
        // P6: systems, against the watts they actually received.
        enterPhase(CascadePhase.P6_SYSTEMS);
        shields.bindActiveFrames(world.directory(), world.state(), tick);
        lastAtmosphereView = driver.solveAtmosphere(handle(), tick).orElse(null);
        decompression.solve(handle(), tick);
        launchers.solve(handle(), tick);
        if (attacker != null) {
            launchers.solve(attackerHandle(), tick);
        }
        if (combat != null) {
            combat.solveSystems(tick);
        }
        if (profiled) {
            flight.solve(world.directory(), tick);
        } else {
            helm.solve(world.directory(), tick);
            propulsion.solve(world.directory(), tick);
        }
        recordPhase(phaseNanos, TickPhase.P6_SOLVE_SYSTEMS, phaseStart);

        phaseStart = phaseStart(profiled);
        // P7: resolve interactions into plans, committing nothing.
        enterPhase(CascadePhase.P7_RESOLVE);
        damage.beginTick(tick);
        // P7, in VoidcraftBootstrap's order: the sweep runs after P5 has settled every array's
        // power and P6 every shield bank, then locks advance on the knowledge this tick produced,
        // and only then does anything resolve a launch or steer a round. Both of the systems
        // production interleaves here — the electronic-warfare field and the decoy merge — are
        // Issue #36's and are absent from this ship, so their effect on the sweep is the identity;
        // SpoofOverlay is still expired on the real schedule so that absence is a fact about the
        // fixture rather than about the order.
        if (combat != null) {
            // P7, before the sweep, in VoidcraftBootstrap's order: IFF is rebuilt from this tick's
            // locks, designations and crews, and the observer set is reconciled against the open
            // station sessions (SensorTickDriver's first step), so a seat that sat down this tick
            // is swept this tick.
            iff.refresh(tick);
            combat.syncObservers(tick);
        }
        spoofOverlay.expire(tick);
        sensorSweep.tick(tick);
        knowledge.share(tick, SensorTickDriver.DEFAULT_SHARE_BUDGET);
        knowledge.tick(tick);
        locks.tick(tick);
        weapons.resolveFire(handle(), tick);
        launchers.resolveLaunches(handle(), tick);
        if (attacker != null) {
            weapons.resolveFire(attackerHandle(), tick);
            launchers.resolveLaunches(attackerHandle(), tick);
        }
        projectileSystem.tick(FakeShipWorld.OVERWORLD, tick);
        if (combat != null) {
            combat.engagePointDefense(tick);
        }
        damage.resolveQueued();
        recordPhase(phaseNanos, TickPhase.P7_RESOLVE_INTERACTIONS, phaseStart);

        phaseStart = phaseStart(profiled);
        // P8: commit.
        enterPhase(CascadePhase.P8_COMMIT);
        damage.commitResolved();
        decompression.commit(handle(), tick);
        if (combat != null) {
            combat.commit(tick);
        }
        shieldDriver.commit(handle(), tick);
        if (combat != null && attacker != null) {
            shieldDriver.commit(attackerHandle(), tick);
        }
        reactors.commitQueued(handle(), tick);
        // Production's P8 loop commits thermal for every active ship, and the boat is one. Without
        // this its queued trips and overload damage were cleared unexecuted at the top of the next
        // P5 step, which is what hid the undersized trunk BOAT_CONDUIT_CELLS describes.
        if (attacker != null) {
            reactors.commitQueued(attackerHandle(), tick);
        }
        if (profiled) {
            flight.commit(world.directory(), tick);
        } else {
            propulsion.commitDemands(tick);
            helm.commitAuthority(world.directory(), tick);
        }
        // P8 again: classify cells the commits above dirtied, so a breach reaches the same tick's
        // topology rather than waiting a tick for the next P2.
        driver.applyCommittedMutations(tick);
        recordPhase(phaseNanos, TickPhase.P8_COMMIT, phaseStart);

        phaseStart = phaseStart(profiled);
        // P9: replicate the committed frame to whoever is entitled to it this tick.
        enterPhase(CascadePhase.P9_REPLICATE);
        if (combat != null) {
            combat.publishAlerts(tick);
        }
        for (Consumer<TickStamp> hook : replicationHooks) {
            hook.accept(tick);
        }
        recordPhase(phaseNanos, TickPhase.P9_DERIVE_REPLICATION, phaseStart);

        phaseStart = phaseStart(profiled);
        // P10: publish the physics command frame.
        enterPhase(CascadePhase.P10_PUBLISH);
        if (profiled) {
            flight.publish(profiledPhysics, world.directory(), tick);
        } else {
            propulsion.publish(world.physics(), world.directory(), tick);
        }
        recordPhase(phaseNanos, TickPhase.P10_PERSIST_AND_PUBLISH, phaseStart);
        if (intentSubmittedNanos >= 0L) {
            commandToFrameNanos = System.nanoTime() - intentSubmittedNanos;
        }

        long frameAgeTicks = 0L;
        if (profiled && flying) {
            TickStamp sourceTick = propulsion.lastPublishedFrame(ship).orElseThrow().sourceTick();
            frameAgeTicks = Math.subtractExact(tick.tick(), sourceTick.tick());
        }
        // This is the fake adapter's deterministic counterpart of the independently-running VS
        // physics step. It reads the P10 mailbox now and leaves a result for the next tick's P1.
        if (profiled || (combat != null && combat.integratingMotion())) {
            for (ShipHandle active : world.directory().activeShips()) {
                world.simulatePhysicsTick(active.ship());
            }
        }
        long commandToPhysicsNanos = profiled && flying
                ? System.nanoTime() - commandStart
                : 0L;
        world.advanceTick();
        // Outside the last phase's span on purpose: an observer's own cost belongs to the case
        // that attached it, not to P10.
        if (profiler != null) {
            profiler.endTick();
        }
        if (tickObserver != null) {
            tickObserver.accept(tick);
        }

        if (!profiled) {
            return null;
        }
        AtmosphereShipView atmosphereView = lastAtmosphereView().orElseThrow();
        return new CascadeTickProfile(
                tick,
                phaseNanos,
                compartmentGraph.syncVisits(),
                powerGraph.syncVisits(),
                atmosphereView.activeCompartments(),
                atmosphereView.activeConnections(),
                physicsIngest.delivered(),
                profiledPhysics.targetRoundTrips(),
                commandToPhysicsNanos,
                frameAgeTicks);
    }

    private static long phaseStart(boolean profiled) {
        return profiled ? System.nanoTime() : 0L;
    }

    private static void recordPhase(
            EnumMap<TickPhase, Long> phaseNanos, TickPhase phase, long phaseStart) {
        if (phaseNanos != null) {
            phaseNanos.put(phase, System.nanoTime() - phaseStart);
        }
    }

    private void enterPhase(CascadePhase phase) {
        if (profiler != null) {
            profiler.enter(phase);
        }
    }

    private void recordCompartmentPump(CompartmentTickResult result) {
        lastCompartmentSyncVisits = result.syncVisits();
        lastCompartmentPublished = result.published();
        compartmentPumps++;
        compartmentSyncVisits += lastCompartmentSyncVisits;
        compartmentPublished += lastCompartmentPublished;
    }

    private void recordPowerPump(PowerTickResult result) {
        lastPowerSyncVisits = result.syncVisits();
        lastPowerPublished = result.published();
        powerPumps++;
        powerSyncVisits += lastPowerSyncVisits;
        powerPublished += lastPowerPublished;
    }

    /** Steps until the compartment topology and the power graph have both converged. */
    CompartmentPublishedView settle() {
        for (int pass = 0; pass < 1_024; pass++) {
            step(world.tick());
            PowerPublishedView powerView = power.published(ship).orElse(null);
            if (!atmosphere.dirty(ship)
                    && driver.published(ship).isPresent()
                    && powerView != null
                    && !powerView.dirty()
                    && !power.dirty(ship)) {
                return driver.published(ship).orElseThrow();
            }
        }
        throw new IllegalStateException("cascade fixture did not settle");
    }

    /** Steps a fixed number of ticks, whatever the convergence state. */
    void run(int ticks) {
        for (int i = 0; i < ticks; i++) {
            step(world.tick());
        }
    }

    // -----------------------------------------------------------------
    // Issue #31 §9 instrumentation
    // -----------------------------------------------------------------

    /**
     * Attaches a phase profiler, or detaches the current one when {@code next} is null.
     *
     * @param next the profiler to charge each phase to
     * @throws IllegalStateException when one is already attached, because a silent replacement
     *     would leave the displaced profiler reporting a tick count that looks like a short run
     */
    void profile(CascadePhaseProfiler next) {
        if (next != null && profiler != null) {
            throw new IllegalStateException("a phase profiler is already attached");
        }
        this.profiler = next;
    }

    /**
     * Attaches an end-of-tick observer, or detaches the current one when {@code next} is null.
     *
     * <p>Runs after the tick is complete and outside every phase span, so a case can read whatever
     * the tick produced without charging its own cost to a phase. One observer at a time: a case
     * that wants two should compose them, so the order they run in is written down where it is
     * decided rather than implied by registration order — and attaching a second is refused rather
     * than silently dropping the first.
     *
     * @param next the observer, called with the stamp of the tick that just finished
     * @throws IllegalStateException when one is already attached
     */
    void observeEachTick(Consumer<TickStamp> next) {
        if (next != null && tickObserver != null) {
            throw new IllegalStateException("a tick observer is already attached");
        }
        this.tickObserver = next;
    }

    /** Compartment topology graph work since this harness was constructed. */
    GraphWork compartmentGraphWork() {
        return new GraphWork(compartmentPumps, compartmentSyncVisits, compartmentPublished);
    }

    /** Power graph work since this harness was constructed. */
    GraphWork powerGraphWork() {
        return new GraphWork(powerPumps, powerSyncVisits, powerPublished);
    }

    /** Compartment topology graph visits on the most recent tick's P4 pump. */
    long lastCompartmentSyncVisits() {
        return lastCompartmentSyncVisits;
    }

    /** Compartment views published by the most recent tick's P4 pump. */
    long lastCompartmentPublished() {
        return lastCompartmentPublished;
    }

    /** Power graph visits on the most recent tick's P4 pump. */
    long lastPowerSyncVisits() {
        return lastPowerSyncVisits;
    }

    /** Power views published by the most recent tick's P4 pump. */
    long lastPowerPublished() {
        return lastPowerPublished;
    }

    /**
     * The most recent tick's atmosphere solve, which may be one that refused to run.
     *
     * <p>Assigned every tick, including the ticks where the solve degraded, so this is <i>this</i>
     * tick's result rather than the last one that did any work. That distinction matters and is
     * easy to miss: with a gas system attached the solve never returns empty — a refusal comes back
     * as {@code AtmosphereShipView.degraded}, which reports {@code activeCompartments} and {@code
     * activeConnections} of zero and is indistinguishable from a quiet ship on those two fields
     * alone. A caller reading the active set must filter on {@link AtmosphereShipView#solvable()},
     * or it will read refusals as calm.
     *
     * @return the view, empty only when no solve ran at all
     */
    Optional<AtmosphereShipView> lastAtmosphereView() {
        return Optional.ofNullable(lastAtmosphereView);
    }

    /** The actuator frame P10 last published for this ship. */
    Optional<ActuatorFrame> lastPublishedFrame() {
        return propulsion.lastPublishedFrame(ship);
    }

    /**
     * Nanoseconds from the accepted P3 helm intent to the published P10 frame, on the tick that
     * just ran.
     *
     * <p>Accepted is meant literally: the stamp is taken only when {@code submitIntent} returns an
     * available result, so a refused intent leaves the tick unsampled rather than contributing a
     * span from a command that never entered the pipeline.
     *
     * <p>This is the game thread's half of ADR-0002's physics bridge and all a single-process
     * harness can honestly answer. What happens after {@code port.publish} — Valkyrien Skies
     * reading the command slot on its own thread and integrating the wrench — is on the far side of
     * a boundary this composition does not have, and is not included in the figure.
     *
     * @return the span, empty when the tick submitted no intent or the intent was refused
     */
    OptionalLong lastCommandToFrameNanos() {
        return commandToFrameNanos < 0L ? OptionalLong.empty() : OptionalLong.of(commandToFrameNanos);
    }

    /**
     * P4 pump work, summed over however many pumps the figure covers.
     *
     * <p>{@code syncVisits} is the one that answers Issue #31 §9's "graph work": it is the count of
     * game-thread graph visits the scheduler's own budget metered out, so a settled ship reporting
     * anything but zero would mean a connectivity walk is running against a graph nothing dirtied.
     * {@code pumps} is carried so a visit count can be read per pump rather than only per window.
     *
     * <p>Built on demand from the harness's primitive counters. The other fields {@code
     * CompartmentTickResult} and {@code PowerTickResult} carry — examined, submitted, stale,
     * cancelled — are deliberately not mirrored here: nothing reads them, and a record component
     * documented as evidence that no case ever looks at is the kind of thing this repository's
     * verification records are supposed to be free of.
     *
     * @param pumps how many P4 pumps this covers
     * @param syncVisits game-thread graph visits the pumps consumed
     * @param published views committed to readers
     */
    record GraphWork(long pumps, long syncVisits, long published) {

        /**
         * This total less an earlier one, which is how a window is measured from two snapshots.
         *
         * @param earlier a snapshot taken before the window opened
         * @return the work done inside the window
         * @throws IllegalArgumentException when any component would go negative, which means the
         *     two snapshots were passed the wrong way round — a mistake that would otherwise print
         *     a negative graph-visit count into the verification record
         */
        GraphWork since(GraphWork earlier) {
            GraphWork window = new GraphWork(
                    pumps - earlier.pumps,
                    syncVisits - earlier.syncVisits,
                    published - earlier.published);
            if (window.pumps < 0L || window.syncVisits < 0L || window.published < 0L) {
                throw new IllegalArgumentException(
                        "graph work went backwards from " + earlier + " to " + this
                                + "; the snapshots are the wrong way round");
            }
            return window;
        }
    }

    Optional<CompartmentId> compartmentAt(BlockCell cell) {
        return driver.published(ship).flatMap(view -> view.lookup().compartmentAt(cell));
    }

    /** Pressure in the compartment containing {@code cell}, or zero when it has none. */
    double pressureAt(BlockCell cell) {
        Map<CompartmentId, CompartmentAtmosphereStatus> statuses = gas.statuses(ship);
        return compartmentAt(cell)
                .map(statuses::get)
                .map(CompartmentAtmosphereStatus::pressurePascals)
                .orElse(0.0);
    }

    /** Delivered watts for one component this tick, or zero when it was served nothing. */
    int deliveredWatts(ComponentKey component) {
        return allocation.last(ship)
                .map(view -> view.attached().get(component))
                .map(PowerConsumerShare::served)
                .orElse(0);
    }

    /** Demanded watts for one component this tick, or zero when it declared none. */
    int demandedWatts(ComponentKey component) {
        return allocation.last(ship)
                .map(view -> view.attached().get(component))
                .map(PowerConsumerShare::demand)
                .orElse(0);
    }

    /** The power node discovered at {@code cell}, when one still exists. */
    Optional<ComponentRecord> powerComponentAt(BlockCell cell) {
        for (ComponentRecord record : registry.recordsOf(ship)) {
            if (PowerTypes.isPowerType(record.typeId()) && cell.equals(record.placement().cell())) {
                return Optional.of(record);
            }
        }
        return Optional.empty();
    }

    /** The published network the power node at {@code cell} currently belongs to. */
    Optional<PowerNetworkId> networkOf(BlockCell cell) {
        return powerComponentAt(cell)
                .map(record -> PowerNodeId.ofComponent(record.key()))
                .flatMap(node -> power.published(ship).map(view -> view.networkOf().get(node)));
    }

    /** Total generation available to whichever network the node at {@code cell} sits in. */
    int generationServing(BlockCell cell) {
        return networkOf(cell)
                .flatMap(network -> allocation.last(ship)
                        .map(view -> view.flows().get(network)))
                .map(flow -> flow.generation())
                .orElse(0);
    }

    /** The component key of the discovered component at {@code cell} of the given type. */
    Optional<ComponentKey> componentAt(ComponentTypeId typeId, BlockCell cell) {
        for (ComponentRecord record : registry.recordsOf(ship)) {
            if (record.typeId().equals(typeId) && cell.equals(record.placement().cell())) {
                return Optional.of(record.key());
            }
        }
        return Optional.empty();
    }

    /**
     * Widens every discovered conduit to {@link #LINK_CAPACITY}, so the trunk physically carries
     * what the Deck 1 plant generates. A discovered conduit's default link capacity is deliberately
     * small; leaving it there would overload the trunk on the first solve and trip a breaker, which
     * is a real behaviour with its own tests but not the one this cascade is about.
     */
    void widenDiscoveredConduits() {
        widenDiscoveredConduits(ship);
    }

    /**
     * Declares one hull's discovered generators at warp-core class.
     *
     * <p>Configuration, not a stand-in: it changes how many watts the boat's plant can hold, and
     * nothing about what its sensors conclude or what its round is guided by. See
     * {@link #BOAT_GENERATOR_CELLS} for why an auxiliary-class plant cannot run a survey array.
     *
     * @param hull the ship whose generators to uprate
     */
    void upratePlant(ShipKey hull) {
        for (ComponentRecord record : List.copyOf(registry.recordsOf(hull))) {
            if (!record.typeId().equals(PowerTypes.GENERATOR)
                    || record.extension().isEmpty()
                    || !(record.extension().orElseThrow() instanceof PowerLinkExtension link)) {
                continue;
            }
            registry.update(
                    record.key(), hull, record.revision(), record.health(), record.operatingState(),
                    Optional.of(new PowerLinkExtension(
                            link.typeId(), BOAT_PLANT_CAPACITY_WATTS, LINK_CAPACITY, link.closed())),
                    ComponentCause.EXPLICIT_MUTATION, world.tick()).orElseThrow();
        }
    }

    /**
     * The same on any hull, because the torpedo boat's own run carries a survey array's draw.
     *
     * <p>A discovered conduit's default link rating is below what an array asks for, and an
     * overloaded run trips its breakers rather than serving the load — which on the boat presents
     * as generation collapsing to zero a few sweeps in and the contact decaying to LOST. That is
     * the shipped behaviour of an underrated run, not a fixture defect, so the boat's cabling is
     * rated for its own plant exactly as the target's is.
     *
     * @param hull the ship whose discovered links to rate
     */
    void widenDiscoveredConduits(ShipKey hull) {
        for (ComponentRecord record : List.copyOf(registry.recordsOf(hull))) {
            if (record.extension().isEmpty()
                    || !(record.extension().orElseThrow() instanceof PowerLinkExtension link)
                    || link.linkCapacity() >= LINK_CAPACITY) {
                continue;
            }
            registry.update(
                    record.key(), hull, record.revision(), record.health(), record.operatingState(),
                    Optional.of(new PowerLinkExtension(
                            link.typeId(), link.declaredCapacity(), LINK_CAPACITY, link.closed())),
                    ComponentCause.EXPLICIT_MUTATION, world.tick()).orElseThrow();
        }
    }

    /**
     * How far a round of this tuning travels between leaving the tube and its fuse arming.
     *
     * <p>This is the stand-off, and it is derived rather than picked. It was first derived to work
     * around a limitation of the shipped collision check: {@code ProjectileSystem} used to test the
     * contact fuse against the round's end-of-tick position only, so a round at its 8 m/tick cruise
     * stepped clean over a hull three metres thick. Issue #108 replaced that with a swept test over
     * each armed tick's whole path, and the limitation is gone — a round now detonates on the first
     * solid cell its path enters, from any stand-off beyond the arming run. The derivation is kept
     * because it still says something true and useful: at this range the round's fuse becomes legal
     * on the tick its path reaches the aimed-at cell, so the canonical run stays the shortest shot
     * the shipped tuning allows, and it still moves with the tuning if the tuning ever changes.
     *
     * <p>The step count is {@code armDelayTicks + 1}, not {@code armDelayTicks}. The fuse compares
     * {@code tick - spawnedAt}, and the tick a round is spawned on is not one it moves on, so after
     * n integration steps its elapsed age is {@code n - 1}. Deriving the run over
     * {@code armDelayTicks} steps instead puts the round on the aimed-at cell exactly one tick
     * before its fuse is legal — it samples the armour, is refused for being unarmed, and flies on
     * through the ship. That is not a hypothetical: it is what the first run of this scenario did.
     *
     * @param tuning the round's tuning
     * @return metres travelled over the steps a round takes before its fuse may trigger
     */
    static double armingRunMetres(ProjectileTuning tuning) {
        double maxSpeed = tuning.propulsion().maxSpeedMetresPerTick();
        double speed = maxSpeed / 4.0;
        double travelled = 0.0;
        for (int step = 0; step <= tuning.warhead().armDelayTicks(); step++) {
            speed = Math.min(speed + tuning.propulsion().accelerationMetresPerTick2(), maxSpeed);
            travelled += speed;
        }
        return travelled;
    }

    /**
     * A constant-quality provider, kept only so {@link CascadeCompositionTest} has the exact
     * lookalike to reject.
     *
     * <p>This is what this harness used to hand {@code ProjectileSystem}, and it is what Issue
     * #121 exists to remove: it answers {@link LockQuality#FULL} for a target nobody has detected,
     * on a ship with no crew, no array, and no power. Two cases stand between it and the fixture:
     * {@code aConstantQualityLookalikeCannotPassThisGate} asks {@link #guidanceProvider} — the
     * instance {@code ProjectileSystem} actually holds — for a hull nobody has detected, and
     * {@code entitlementIsTheDifferenceBetweenAHitAndAMiss} fires a round that only a real lock
     * can land.
     *
     * @param observer ignored
     * @param target the target it answers about regardless
     * @param tick the tick
     * @return a full lock, always
     */
    private static LockQualityView fullLock(ShipHandle observer, TargetRef target, TickStamp tick) {
        return LockQualityView.of(target, LockQuality.FULL, tick);
    }

    /**
     * Reassigns the target's claim to an actor the torpedo boat is not.
     *
     * <p>The same server-owned claim file {@code DamageProtectionRuntime} reads on a live server,
     * rewritten and reloaded through the same entry point a server operator's reload uses. Nothing
     * about the shot changes: the same boat fires the same round down the same bearing with the
     * same lock. What changes is whether the server authorises the hit, and {@code
     * DamageProtectionPolicies.configured} is the only thing that decides that.
     */
    void claimForSomebodyElse() {
        try {
            java.nio.file.Files.writeString(protection.file(),
                    "ship." + ship.value() + "=actor:" + (TORPEDO_ACTOR.value() + 1) + "\n");
        } catch (java.io.IOException failed) {
            throw new AssertionError("could not rewrite the server claim fixture", failed);
        }
        if (!protection.reload()) {
            throw new IllegalStateException("the server claim file did not reload");
        }
    }

    /**
     * Sails the boat with nobody at its tactical console.
     *
     * <p>Refuses once the boat exists, rather than quietly doing nothing: the flag is read inside
     * {@link #positionTorpedoBoat}, so a caller that set it afterwards would get a crewed run and a
     * green test asserting the opposite.
     *
     * @throws IllegalStateException if the boat has already been positioned
     */
    void leaveTorpedoBoatUncrewed() {
        if (attacker != null) {
            throw new IllegalStateException(
                    "the torpedo boat is already crewed and positioned; call this before it sails");
        }
        crewTorpedoBoat = false;
    }

    /**
     * The contact the boat's tactical seat currently holds on the target, if any.
     *
     * @return the contact record, empty while nobody aboard the boat has detected the target
     */
    Optional<ContactRecord> torpedoContact() {
        return knowledge.knowledgeOf(TORPEDO_OBSERVER).flatMap(held -> held.of(ship));
    }

    /**
     * What the boat's fire control would deliver to a round right now.
     *
     * <p>This is the same call {@code ProjectileSystem.queryGuidance} makes on every tick of
     * flight, against the same provider instance, so a case that reads it is reading the number
     * the round is actually steered by rather than a restatement of it.
     *
     * @return the guidance view, whose quality is {@link LockQuality#NONE} with no knowledge
     */
    LockQualityView torpedoGuidance() {
        return guidanceProvider.query(attackerHandle(), new TargetRef(ship), world.tick());
    }

    /** How many rounds reached a hull, as the production effect hook saw it. */
    int projectileImpacts() {
        return projectileEvents.impacts();
    }

    /** How many rounds ran out of range without reaching one. */
    int projectileMisses() {
        return projectileEvents.misses();
    }

    /** Rounds still flying: neither arrived at a hull nor spent their range budget. */
    int roundsStillInFlight() {
        return projectiles.size();
    }

    /** The lock the boat's tactical seat holds on the target, if any. */
    Optional<LockRecord> torpedoLock() {
        return lockRegistry.of(TORPEDO_OBSERVER, ship);
    }

    /**
     * Runs the boat's crew through the production acquisition path until they hold a lock.
     *
     * <p>Every stage is the shipped one: the sweep puts a contact in the ledger, {@link
     * TargetSolutionService} decides whether that contact is good enough to designate — the same
     * check {@code TargetSelectionHandler} stage 9 makes before it writes anything — the
     * designation goes into the same registry that handler writes to, and {@link LockSystem}
     * accumulates progress against {@code LockTuning.DEFAULT.acquireTicks()} exactly as it does
     * for a seat on a real bridge.
     *
     * <p>Deliberately not a shortcut past any of that. Writing a {@code LockRecord} straight into
     * the registry would leave the acceptance gate unable to tell an acquisition that converged
     * from one that never ran, which is the class of defect Issue #121 was filed for.
     *
     * @throws IllegalStateException if the boat never detects the target, the solution is refused,
     *     or the lock does not reach {@link LockState#LOCKED}
     */
    void acquireTorpedoLock() {
        // Scanned to an analysis, not merely to a contact. A survey array's deep scan takes
        // SURVEY_TUNING.deepScanTicks() to complete, and what it buys is the confidence the
        // estimate's position quantum is derived from: see BOAT_GENERATOR_CELLS for why a round
        // guided by a mere classification arrives on the wrong deck.
        int scanBudget = 4 * SensorTypes.SURVEY_TUNING.deepScanTicks();
        for (int pass = 0; pass < scanBudget && !analysed(torpedoContact()); pass++) {
            step(world.tick());
        }
        ContactRecord contact = torpedoContact().orElseThrow(() -> new IllegalStateException(
                "the torpedo boat's survey array never detected the target"));
        if (!analysed(Optional.of(contact))) {
            throw new IllegalStateException(
                    "the boat's scan never reached an analysis, stalled at " + contact.tier());
        }
        ObserverContext seat =
                knowledge.knowledgeOf(TORPEDO_OBSERVER).orElseThrow().context();
        TargetDesignation designation = TargetDesignation.ofHull(contact.token(), world.tick());
        TargetSelection selection = targetSolutions.solve(seat, designation, world.tick());
        if (!selection.resolved()) {
            throw new IllegalStateException(
                    "the boat's firing solution was refused: " + selection.refusal().orElseThrow());
        }
        targetDesignations.designate(TORPEDO_OBSERVER, designation);
        for (int pass = 0; pass < 256; pass++) {
            step(world.tick());
            if (torpedoLock().map(held -> held.cycle().state() == LockState.LOCKED).orElse(false)) {
                return;
            }
        }
        throw new IllegalStateException(
                "the boat's lock never reached LOCKED, last state "
                        + torpedoLock().map(held -> held.cycle().state().name()).orElse("UNLOCKED"));
    }

    private static boolean analysed(Optional<ContactRecord> contact) {
        return contact.map(held -> held.tier() == ScanTier.DEEP).orElse(false);
    }

    HelmCommandOrigin serverOrigin() {
        return HelmCommandOrigin.SERVER;
    }

    static LockQualityProvider fullLockProvider() {
        return CascadeHarness::fullLock;
    }

    /**
     * Subscribes to what the round itself did, at the hook production registers its broadcast on.
     *
     * <p>{@code ProjectileSystem} holds one hook, which the harness already uses to count impacts
     * and misses, so a further subscriber rides that one rather than replacing it.
     *
     * @param hook called with every snapshot, impact, miss, and interception, in order
     */
    void addProjectileEffectHook(ProjectileEffectHook hook) {
        projectileEvents.forwardTo.add(hook);
    }

    /** Impacts and misses as the production effect hook sees them, forwarded to any subscribers. */
    static final class ProjectileEventRecorder implements ProjectileEffectHook {

        private final List<ProjectileEffectHook> forwardTo = new ArrayList<>();
        private int impacts;
        private int misses;

        @Override
        public void onImpact(ProjectileImpactEvent event) {
            impacts++;
            forwardTo.forEach(hook -> hook.onImpact(event));
        }

        @Override
        public void onMiss(ProjectileMissEvent event) {
            misses++;
            forwardTo.forEach(hook -> hook.onMiss(event));
        }

        @Override
        public void onSnapshot(dev.voidcraft.domain.projectile.ProjectileSnapshotEvent event) {
            forwardTo.forEach(hook -> hook.onSnapshot(event));
        }

        @Override
        public void onIntercept(dev.voidcraft.domain.projectile.ProjectileInterceptEvent event) {
            forwardTo.forEach(hook -> hook.onIntercept(event));
        }

        int impacts() {
            return impacts;
        }

        int misses() {
            return misses;
        }
    }

    /** Records whether P1 returned the exact target frame P10 published on the previous tick. */
    private final class ProfiledPhysicsPort implements ShipPhysicsPort {

        private long expectedTargetVersion = -1L;
        private int targetRoundTrips;

        void expectTarget(Optional<ActuatorFrame> expected) {
            expectedTargetVersion = expected.map(ActuatorFrame::frameVersion).orElse(-1L);
            targetRoundTrips = 0;
        }

        int targetRoundTrips() {
            return targetRoundTrips;
        }

        @Override
        public void publish(ActuatorFrame frame) {
            world.physics().publish(frame);
        }

        @Override
        public PhysicsDrainSummary drainResults(
                ShipHandle handle, PhysicsResultConsumer consumer) {
            return world.physics().drainResults(handle, frame -> {
                if (handle.ship().equals(ship)
                        && frame.frameVersion() == expectedTargetVersion) {
                    targetRoundTrips++;
                }
                consumer.accept(frame);
            });
        }
    }

    /** Delivers each committed shield consequence to every registered hook, in registration order. */
    private final class ShieldEffectFanout implements ShieldFailureEffectHook {

        @Override
        public void onShieldImpact(ShieldImpactEvent event) {
            for (ShieldFailureEffectHook hook : shieldEffectHooks) {
                hook.onShieldImpact(event);
            }
        }

        @Override
        public void onShieldFailure(ShieldFailureEvent event) {
            for (ShieldFailureEffectHook hook : shieldEffectHooks) {
                hook.onShieldFailure(event);
            }
        }
    }
}
