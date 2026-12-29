package dev.voidcraft.bootstrap.devcommand;

import dev.voidcraft.application.station.StationGateway;
import dev.voidcraft.application.station.StationTickDriver;
import dev.voidcraft.domain.launcher.LauncherSystem;
import dev.voidcraft.domain.damage.ServerAutomationActors;
import dev.voidcraft.domain.projectile.ProjectileRegistry;
import dev.voidcraft.domain.station.AtmosphereDoorHandler;
import dev.voidcraft.domain.station.LauncherFireHandler;
import dev.voidcraft.domain.station.StationCommandBus;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.damage.DamageTickDriver;
import dev.voidcraft.diagnostics.atmosphere.AirlockInspector;
import dev.voidcraft.diagnostics.atmosphere.CompartmentInspector;
import dev.voidcraft.diagnostics.component.ComponentInspector;
import dev.voidcraft.diagnostics.lock.PermissionedLockInspector;
import dev.voidcraft.diagnostics.helm.HelmInspector;
import dev.voidcraft.diagnostics.hazard.HazardInspector;
import dev.voidcraft.diagnostics.power.PowerInspector;
import dev.voidcraft.diagnostics.power.ReactorInspector;
import dev.voidcraft.diagnostics.propulsion.PropulsionInspector;
import dev.voidcraft.diagnostics.shield.ShieldInspector;
import dev.voidcraft.diagnostics.station.StationInspector;
import dev.voidcraft.domain.atmosphere.AirlockSystem;
import dev.voidcraft.domain.atmosphere.AirlockTuning;
import dev.voidcraft.domain.atmosphere.AtmosphereTypes;
import dev.voidcraft.domain.atmosphere.CompartmentAtmosphereSystem;
import dev.voidcraft.domain.atmosphere.CompartmentTopologyBudgets;
import dev.voidcraft.domain.atmosphere.CompartmentTopologyScheduler;
import dev.voidcraft.domain.atmosphere.CompartmentTopologySystem;
import dev.voidcraft.domain.atmosphere.DecompressionCandidateBatch;
import dev.voidcraft.domain.atmosphere.DecompressionEntityPort;
import dev.voidcraft.domain.atmosphere.DecompressionSystem;
import dev.voidcraft.domain.atmosphere.DecompressionTuning;
import dev.voidcraft.domain.atmosphere.ProductionSealCatalog;
import dev.voidcraft.domain.atmosphere.RegionGraphEngine;
import dev.voidcraft.domain.component.ComponentCommands;
import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.BoundedInvalidationQueue;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.damage.DamageEngine;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.ewar.EwarTypes;
import dev.voidcraft.domain.lock.LockRegistry;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.helm.HelmCommandOrigin;
import dev.voidcraft.domain.helm.HelmCommands;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.helm.PhysicsResultIngestor;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerAllocationCommands;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerCommands;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.ReactorCommands;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.shield.ShieldCommands;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageRequest;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.helm.ControlToken;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.lock.LockTuning;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.atmosphere.AtmosphereTuning;
import dev.voidcraft.model.atmosphere.DecompressionEntityKey;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.StationPermissions;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.ArrayList;
import java.util.Optional;

/**
 * Assembles a real (non-Fabric, non-VS) instance of every system {@link DevCommandContext} bundles
 * — the same collaborators {@code VoidcraftBootstrap.startRuntime} composes, minus the platform
 * glue — so the dev command logic classes can be tested against authoritative behaviour without a
 * running Minecraft server. This mirrors the construction pattern already used by
 * {@code PowerCommandsTest} and {@code ShieldPowerSystemTest}.
 */
final class DevCommandFixtureHarness {

    private final FakeShipWorld ships = FakeShipWorld.withOnePlateShip();
    private final ShipKey ship;
    private final ComponentRegistry registry;
    private final BoundedCausalJournal journal = new BoundedCausalJournal(CausalJournalLimits.patrol());
    private final PowerTopologyScheduler powerScheduler;
    private final PowerNetworkSystem power;
    private final PowerAllocationSystem allocation;
    private final ReactorThermalSystem reactors;
    private final ShieldSystem shields;
    private final ShieldPowerSystem shieldPower;
    private final DamageEngine damageEngine;
    private final DamageTickDriver damageDriver;
    private final List<DamageRequest> damageSubmissions = new ArrayList<>();
    private final PropulsionSystem propulsion;
    private final HelmSystem helm;
    private final HelmCommands helmCommands;
    private final PhysicsResultIngestor ingest;
    private final CompartmentTopologySystem atmosphere;
    private final DevCommandContext context;
    private final ProjectileRegistry projectiles = new ProjectileRegistry();
    private final LauncherSystem launchers;
    private final StationTickDriver stationDriver;
    private final dev.voidcraft.domain.tractor.TractorSystem tractors;
    private final RecordingShipSpawner shipSpawner = new RecordingShipSpawner();
    private long tick = 100L;
    /** Every warp order the shipped warp handler handed the drive: {@code "<ship> <intent> <actor> <tick>"}. */
    private final List<String> warpOrders = new ArrayList<>();
    private long intentSequence = 1L;

    DevCommandFixtureHarness() {
        this(ReactorTuning.defaults(), DevFlightProbeSource.NONE);
    }

    /**
     * A harness whose flight inspection can see a physics-thread probe.
     *
     * @param flightProbes what the physics thread would have recorded
     */
    DevCommandFixtureHarness(DevFlightProbeSource flightProbes) {
        this(ReactorTuning.defaults(), flightProbes);
    }

    DevCommandFixtureHarness(ReactorTuning reactorTuning) {
        this(reactorTuning, DevFlightProbeSource.NONE);
    }

    /**
     * A harness running a named balance configuration, so a test can drive the rig's sizing
     * refusals against a tuning that breaks them instead of only against the shipped one.
     *
     * @param reactorTuning the ADR-0017 constants every reactor and every trunk rating comes from
     */
    DevCommandFixtureHarness(ReactorTuning reactorTuning, DevFlightProbeSource flightProbes) {
        ship = ships.directory().activeShips().stream().findFirst().orElseThrow().ship();

        ComponentTypeCatalog types = new ComponentTypeCatalog();
        types.register(ShieldEmitterTypes.emitterDescriptor());
        ThrusterTypes.registerInto(types);
        PowerTypes.registerInto(types);
        AtmosphereTypes.registerInto(types);
        LauncherTypes.registerInto(types);
        PointDefenseTypes.registerInto(types);
        SensorTypes.registerInto(types);
        EwarTypes.registerInto(types);
        dev.voidcraft.domain.tractor.TractorTypes.registerInto(types);
        dev.voidcraft.domain.weapon.WeaponTypes.registerInto(types);
        registry = new ComponentRegistry(types);

        propulsion = new PropulsionSystem(registry, Optional.of(journal));
        registry.addListener(propulsion);
        PropulsionCommands propulsionCommands = new PropulsionCommands(propulsion, registry);
        helm = new HelmSystem(propulsion, propulsionCommands);
        helmCommands = new HelmCommands(helm);
        ingest = new PhysicsResultIngestor(propulsion);

        powerScheduler = new PowerTopologyScheduler(PowerTopologyBudgets.tierS(), SpanningForestEngine::new);
        power = new PowerNetworkSystem(registry, powerScheduler, Optional.of(journal));
        registry.addListener(power);
        allocation = new PowerAllocationSystem(registry, power, Optional.of(journal));
        registry.addListener(allocation);
        reactors = new ReactorThermalSystem(registry, power, allocation, reactorTuning,
                Optional.of(journal));
        registry.addListener(reactors);
        allocation.governGeneration(reactors);

        shields = new ShieldSystem(registry, Optional.of(journal));
        shieldPower = new ShieldPowerSystem(
                registry, shields, allocation, power, ShieldTuning.defaults(),
                ShieldFrequencyTuning.defaults(), Optional.of(journal), Optional.empty());
        damageEngine = new DamageEngine(
                ships.directory(),
                ships.state(),
                ships.blocks(),
                registry,
                shields,
                shieldPower,
                ProductionMaterialCatalog.create(),
                DamageConfig.defaults(DamageTier.S),
                ProtectionPolicy.ALLOW_ALL,
                new DamageState(DamageRuntimeConfig.defaults()),
                new BoundedInvalidationQueue(32),
                Optional.empty());
        damageDriver = new DamageTickDriver(damageEngine);
        damageEngine.addSubmitObserver((request, ignoredTick) -> damageSubmissions.add(request));

        // Every listener must observe the exact same epoch sequence `ships.directory()` will
        // later report for this ship, or every subsequent command is refused EPOCH_SUPERSEDED.
        // Driving the transition through FakeShipWorld itself — rather than hand-building a
        // second, independent epoch sequence — is what keeps the two in agreement, exactly as
        // one shared VsShipAdapter instance keeps them in agreement in production.
        ships.lifecycle().addLifecycleListener(power);
        ships.lifecycle().addLifecycleListener(allocation);
        ships.lifecycle().addLifecycleListener(reactors);
        ships.lifecycle().addLifecycleListener(shields);
        ships.lifecycle().addLifecycleListener(shieldPower);
        ships.lifecycle().addLifecycleListener(damageEngine);
        ships.lifecycle().addLifecycleListener(propulsion);
        ships.lifecycle().addLifecycleListener(helm);
        ships.integratePublishedWrenches(true);
        ships.suspend(ship);
        ships.reload(ship);

        StationRegistry stations = new StationRegistry();
        StationProtocol stationProtocol = new StationProtocol(
                stations, StationPolicy.standard(), StationPermissions.standard(), ships.proximity());

        PowerCommands powerCommands = new PowerCommands(power, (actor, target) -> false);
        PowerAllocationCommands allocationCommands = new PowerAllocationCommands(allocation, (actor, target) -> false);
        ReactorCommands reactorCommands = new ReactorCommands(reactors, (actor, target) -> false);
        ShieldCommands shieldCommands = new ShieldCommands(shields);
        ComponentCommands componentCommands = new ComponentCommands(registry);
        CompartmentTopologyScheduler compartmentScheduler = new CompartmentTopologyScheduler(
                CompartmentTopologyBudgets.tierS(), RegionGraphEngine::new);
        atmosphere = new CompartmentTopologySystem(
                compartmentScheduler, ProductionSealCatalog.create(), ships.blocks(), registry);
        ships.blocks().addStructureListener(atmosphere);
        ships.lifecycle().addLifecycleListener(atmosphere);
        registry.addListener(atmosphere);

        // Issue #129: the airlock surface the dev suite exposes needs a real cycle behind it, so
        // the harness builds the same gas, decompression and airlock chain production does. It
        // stays empty in these tests — no controller block is ever placed — which is exactly the
        // "ship with no airlocks" case the inspector has to answer without pretending.
        CompartmentAtmosphereSystem atmosphereGas = new CompartmentAtmosphereSystem(
                atmosphere, registry, allocation, AtmosphereTuning.defaults(), Optional.empty());
        ships.lifecycle().addLifecycleListener(atmosphereGas);
        DecompressionSystem decompression = new DecompressionSystem(
                registry,
                atmosphere,
                atmosphere,
                atmosphereGas,
                allocation,
                ships.state(),
                new InertDecompressionEntities(),
                DecompressionTuning.defaults());
        ships.lifecycle().addLifecycleListener(decompression);
        AirlockSystem airlocks = new AirlockSystem(
                registry,
                atmosphere,
                atmosphereGas,
                allocation,
                decompression,
                decompression,
                AirlockTuning.defaults(),
                DecompressionTuning.defaults().pressureInterlockThresholdPascals());
        ships.lifecycle().addLifecycleListener(airlocks);

        // Issue #107: the station pipeline `fire` submits into, composed the way VoidcraftBootstrap
        // composes it — the same protocol, the shipped launcher handler, and the gateway a physical
        // console uses — declaring only the kinds this harness has real handlers for.
        launchers = new LauncherSystem(
                registry, allocation, projectiles, ships.state(), new ServerAutomationActors(ships.directory()));
        // ADR-0072: the tractor system and its two handlers, composed as the bootstrap composes them,
        // so `tractor` is admitted and applied by the production handler here too.
        tractors = new dev.voidcraft.domain.tractor.TractorSystem(
                registry, dev.voidcraft.domain.tractor.TractorPowerPort.ofAllocation(allocation));
        tractors.useLineOfFire(new dev.voidcraft.domain.tractor.TractorLineOfFire(
                ships.blocks(), ships.locator(), ships.state(), dev.voidcraft.domain.ship.ShieldFieldLookup.none()));
        tractors.useProtection((from, to, principal) -> Optional.empty());
        registry.addListener(tractors);
        ships.lifecycle().addLifecycleListener(tractors);
        propulsion.useExternalWrenches(tractors.ledger());
        StationCommandBus stationBus = new StationCommandBus(stationProtocol, List.of(
                StationCommandKinds.LAUNCHER_REQUEST_LAUNCH, StationCommandKinds.ATMOSPHERE_REQUEST_DOOR,
                StationCommandKinds.TRACTOR_SET_MODE, StationCommandKinds.TRACTOR_SET_STRENGTH,
                StationCommandKinds.TRACTOR_SET_LENGTH, StationCommandKinds.WEAPON_REQUEST_FIRE,
                StationCommandKinds.WEAPON_REQUEST_BARRAGE, StationCommandKinds.NAV_PLANET_TRANSITION,
                StationCommandKinds.WARP_HELM, StationCommandKinds.WARP_ENGINEERING, StationCommandKinds.WARP_COMMAND));
        stationBus.register(new LauncherFireHandler(registry, launchers));
        // Issue #43: the shipped warp handlers, over a drive that records each order it is handed and refuses none.
        dev.voidcraft.domain.station.WarpCommandHandler.all(() -> Optional.of((handle, intent, actor, at) -> {
            warpOrders.add(handle.ship().value() + " " + intent + " " + actor + " " + at.tick());
            return dev.voidcraft.model.warp.Warp.Refusal.NONE;
        })).forEach(stationBus::register);
        // ADR-0186: the shipped INTERCEPT handler; with no runtime it answers every order UNAVAILABLE.
        stationBus.register(new dev.voidcraft.domain.station.InterceptCommandHandler(Optional::empty));
        stationBus.register(new dev.voidcraft.domain.station.SlipstreamCommandHandler(Optional::empty));
        // Issue #716: the harness has no weapon system, so a weapon command is recorded as the bus hands it to
        // its handler; what the weapon system does with it is FlakFireTest's.
        stationBus.register(new RecordingWeaponHandler(StationCommandKinds.WEAPON_REQUEST_FIRE, weaponCommands));
        stationBus.register(new RecordingWeaponHandler(StationCommandKinds.WEAPON_REQUEST_BARRAGE, weaponCommands));
        // ADR-0181: the harness has no planet runtime; an orbit entry is recorded as the bus hands it over.
        stationBus.register(new RecordingPlanetHandler(weaponCommands));
        stationBus.register(new AtmosphereDoorHandler(registry, decompression));
        stationBus.register(new dev.voidcraft.domain.station.TractorModeHandler(
                registry, tractors, session -> Optional.empty()));
        stationBus.register(new dev.voidcraft.domain.station.TractorStrengthHandler(registry, tractors));
        stationBus.register(new dev.voidcraft.domain.station.TractorLengthHandler(registry, tractors));
        stationBus.start();
        stationDriver = new StationTickDriver(stationProtocol, stationBus);
        ships.lifecycle().addLifecycleListener(stationDriver);
        StationGateway stationGateway = new StationGateway(
                stations, stationProtocol, stationBus, ships.locator(), ships.state());

        context = new DevCommandContext(
                registry,
                componentCommands,
                new ComponentInspector(registry),
                new CompartmentInspector(atmosphere),
                new AirlockInspector(airlocks),
                airlocks,
                decompression,
                new HazardInspector(ignored -> Optional.empty()),
                damageDriver,
                ships.directory(),
                ships.locator(),
                ships.state(),
                ships.blocks(),
                powerCommands,
                new PowerInspector(power, allocation),
                allocationCommands,
                reactorCommands,
                new ReactorInspector(reactors),
                shields,
                shieldCommands,
                new ShieldInspector(shields),
                shieldPower,
                reactors.tuning(),
                propulsionCommands,
                new PropulsionInspector(propulsion),
                helmCommands,
                new HelmInspector(helm),
                stations,
                stationProtocol,
                new StationInspector(stationProtocol, stations),
                new PermissionedLockInspector(
                        new LockRegistry(LockTuning.DEFAULT),
                        observer -> Optional.empty(),
                        principal -> true,
                        32,
                        4,
                        8,
                        64),
                this::currentTick,
                shipSpawner,
                flightProbes,
                power,
                atmosphere,
                atmosphereGas,
                propulsion,
                stationGateway);
        context.attachTractors(tractors, new dev.voidcraft.diagnostics.tractor.PermissionedTractorInspector(
                tractors, principal -> true, 16, 4, 8, 64));
    }

    /**
     * Another plate ship, beside the first.
     *
     * @param at where she is
     * @return her live handle
     */
    ShipHandle addPlateShip(WorldPoint at) {
        return ships.handleOf(ships.addPlateShip(FakeShipWorld.OVERWORLD, at, 1.0));
    }

    /** @return every warp order the shipped warp handler applied, in the order it applied them */
    List<String> warpOrders() {
        return List.copyOf(warpOrders);
    }

    /** The live tractor system, for asserting what a {@code tractor} command stored. */
    dev.voidcraft.domain.tractor.TractorSystem tractors() {
        return tractors;
    }

    /**
     * P2 and P3 of the station pipeline: observes the live ship, then drains the bus.
     *
     * @return what the drain decided this tick
     */
    List<dev.voidcraft.model.station.CommandAcknowledgement> drainStations() {
        stationDriver.bind(ships.directory());
        return stationDriver.ingest(currentTick());
    }

    /** P7's launch resolution for this harness's one ship. */
    List<?> resolveLaunches() {
        return launchers.resolveLaunches(handle(), currentTick());
    }

    /** The world-space rounds every resolved launch spawned. */
    ProjectileRegistry projectiles() {
        return projectiles;
    }

    DevCommandContext context() {
        return context;
    }

    BoundedCausalJournal journal() {
        return journal;
    }

    RecordingShipSpawner shipSpawner() {
        return shipSpawner;
    }

    ShipKey ship() {
        return ship;
    }

    ShipHandle handle() {
        return context.shipDirectory().resolve(ship).orElseThrow();
    }

    ActorKey actor() {
        return new ActorKey(42L);
    }

    List<DamageRequest> damageSubmissions() {
        return List.copyOf(damageSubmissions);
    }

    TickStamp currentTick() {
        return new TickStamp(tick);
    }

    void advanceTick() {
        tick++;
    }

    /** Pumps the power topology scheduler to convergence, exactly like {@code PowerCommandsTest.drain()}. */
    void drainPowerTopology() {
        for (int i = 0; i < 1_000
                && (powerScheduler.dirty(ship) || power.published(ship).map(view -> view.dirty()).orElse(true));
                i++) {
            power.pumpTopology();
        }
    }

    /**
     * Binds the shield system's current-frame view, exactly what the real per-tick
     * {@code ShieldTickDriver} keeps current in production. A dev shield-hit command needs this
     * done at least once since the last structural change.
     */
    void bindShieldFrame() {
        shields.bindActiveFrames(context.shipDirectory(), context.shipState(), currentTick());
    }

    /** Binds the P3 shield frame, then the matching P3 damage frame the request must name. */
    void bindDamageFrame() {
        bindShieldFrame();
        damageDriver.begin(currentTick());
    }

    /**
     * Runs one P5 reactor solve, exactly what the real per-tick {@code PowerTickDriver} does every
     * tick. {@code ReactorInspector} reports nothing for a ship that has never been stepped.
     */
    void stepReactor() {
        drainPowerTopology();
        reactors.step(handle(), currentTick());
        reactors.commitQueued(handle(), currentTick());
    }

    /**
     * One power tick for the fixture's launchers, in {@code VoidcraftBootstrap}'s order: the P3 demand,
     * the P5 allocation and the P6 launcher solve. Since Issue #239 a tube launches only once an
     * allocation has served it its launch power, so a test that fires right after installing the rig
     * runs this first, as a crew waits for the console to read ARMED.
     */
    void serveLaunchers() {
        drainPowerTopology();
        ShipHandle handle = handle();
        launchers.declareDemand(handle, currentTick());
        allocation.solve(handle, currentTick());
        launchers.solve(handle, currentTick());
    }

    /**
     * One whole server tick against the installed fixture, in {@code VoidcraftBootstrap}'s order.
     *
     * <p>Transcribed from the composition root rather than invented here: P1 ingest, the P3 shield
     * demand declaration, P4 topology publication, the P5 power and reactor solves, the P6 Helm and
     * propulsion solves, the P8 commits, and the P10 publish. A fixture that only works when its
     * phases are run in some other order is not a fixture that works.
     *
     * @param intent what the pilot is holding this tick
     */
    void runTick(HelmIntent intent) {
        advanceTick();
        ships.advanceTick();
        ShipHandle handle = handle();

        ingest.ingest(handle, ships.directory(), ships.physics());
        ingest.lastAccepted(ship).ifPresent(helm::recordKinematics);

        helm.bindActiveShips(ships.directory(), ships.state());
        propulsion.bindActiveShips(ships.directory(), ships.state());
        shields.bindActiveFrames(ships.directory(), ships.state(), currentTick());
        shieldPower.declareDemand(handle, currentTick());
        launchers.declareDemand(handle, currentTick());
        submitIntent(handle, intent);

        power.pumpTopology();
        allocation.solve(handle, currentTick());
        reactors.step(handle, currentTick());
        shieldPower.step(handle, currentTick());
        launchers.solve(handle, currentTick());

        helm.solve(ships.directory(), currentTick());
        propulsion.solve(ships.directory(), currentTick());

        reactors.commitQueued(handle, currentTick());
        shieldPower.commitQueued(handle, currentTick());
        propulsion.commitDemands(currentTick());
        helm.commitAuthority(ships.directory(), currentTick());

        propulsion.publish(ships.physics(), ships.directory(), currentTick());
        ships.simulatePhysicsTick(ship);
    }

    private void submitIntent(ShipHandle handle, HelmIntent intent) {
        ControlToken token = helm.tokenOf(ship).orElseGet(() -> helmCommands
                .grant(HelmCommandOrigin.SERVER, handle, actor(), 1L, currentTick())
                .orElseThrow());
        helmCommands.submitIntent(
                HelmCommandOrigin.CLIENT, handle, actor(), token.id(), intentSequence++, intent,
                currentTick())
                .orElseThrow();
    }

    /** The live propulsion system, for asserting what a Helm intent actually achieved. */
    PropulsionSystem propulsion() {
        return propulsion;
    }

    /** The live Helm session, for asserting the authority status a starved rig reports. */
    HelmSystem helm() {
        return helm;
    }

    /** The live P5 allocator, for asserting which actuators were served. */
    PowerAllocationSystem allocation() {
        return allocation;
    }

    /** The live topology, for asserting the rig formed and kept one network. */
    PowerNetworkSystem power() {
        return power;
    }

    /** The fake world, for reading the kinematics a published wrench moved. */
    FakeShipWorld ships() {
        return ships;
    }

    /** The live reactor system, for asserting the rig never cooks itself. */
    ReactorThermalSystem reactors() {
        return reactors;
    }

    /** A decompression entity port for a harness with no entities: it finds none and moves none. */
    private static final class InertDecompressionEntities implements DecompressionEntityPort {

        @Override
        public DecompressionCandidateBatch candidates(
                ShipHandle ship, ShipFrame frame, ModelPoint source, double radiusMetres, int limit) {
            return new DecompressionCandidateBatch(List.of(), false);
        }

        @Override
        public boolean bulkheadObstructed(ShipHandle ship, ShipFrame frame, BlockCell cell) {
            return false;
        }

        @Override
        public boolean applyVelocityChange(
                ShipHandle ship,
                ShipFrame frame,
                DecompressionEntityKey entity,
                ModelVector velocityChangeModel) {
            return false;
        }
    }

    private final List<dev.voidcraft.model.station.CommandEnvelope> weaponCommands = new java.util.ArrayList<>();

    /** @return every weapon command the bus applied, in order (Issue #716) */
    List<dev.voidcraft.model.station.CommandEnvelope> weaponCommands() {
        return weaponCommands;
    }

    /** Applies a weapon command by recording it: the harness composes no weapon system. */
    private record RecordingPlanetHandler(List<dev.voidcraft.model.station.CommandEnvelope> applied)
            implements dev.voidcraft.domain.station.StationCommandHandler {

        @Override
        public dev.voidcraft.model.station.StationCommandKind kind() {
            return StationCommandKinds.NAV_PLANET_TRANSITION;
        }

        @Override
        public boolean accepts(dev.voidcraft.model.station.CommandPayload payload,
                dev.voidcraft.model.station.CommandTarget target) {
            return payload instanceof dev.voidcraft.model.station.CommandPayload.PlanetTransitionPayload;
        }

        @Override
        public Optional<dev.voidcraft.model.station.StationFault> resolveTarget(
                dev.voidcraft.domain.station.AdmittedCommand command) {
            return Optional.empty();
        }

        @Override
        public Optional<dev.voidcraft.model.station.StationFault> apply(
                dev.voidcraft.domain.station.AdmittedCommand command) {
            applied.add(command.envelope());
            return Optional.empty();
        }
    }

    private record RecordingWeaponHandler(dev.voidcraft.model.station.StationCommandKind kind,
            List<dev.voidcraft.model.station.CommandEnvelope> applied)
            implements dev.voidcraft.domain.station.StationCommandHandler {

        @Override
        public boolean accepts(dev.voidcraft.model.station.CommandPayload payload,
                dev.voidcraft.model.station.CommandTarget target) {
            return payload instanceof dev.voidcraft.model.station.CommandPayload.WeaponFireRequestPayload
                    && target instanceof dev.voidcraft.model.station.CommandTarget.OnComponent;
        }

        @Override
        public Optional<dev.voidcraft.model.station.StationFault> resolveTarget(
                dev.voidcraft.domain.station.AdmittedCommand command) {
            return Optional.empty();
        }

        @Override
        public Optional<dev.voidcraft.model.station.StationFault> apply(
                dev.voidcraft.domain.station.AdmittedCommand command) {
            applied.add(command.envelope());
            return Optional.empty();
        }
    }
}
