package dev.voidcraft.bootstrap.cascade;

import dev.voidcraft.adapter.fake.FakeShipWorld;
import dev.voidcraft.application.atmosphere.AtmosphereTickDriver;
import dev.voidcraft.application.component.ComponentTickDriver;
import dev.voidcraft.application.shield.ShieldTickDriver;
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
import dev.voidcraft.domain.launcher.LauncherSystem;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.lock.LockQualityProvider;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.projectile.ProjectileRegistry;
import dev.voidcraft.domain.projectile.ProjectileSystem;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.shield.ShieldPowerSystem;
import dev.voidcraft.domain.shield.ShieldSystem;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.atmosphere.AtmosphereTuning;
import dev.voidcraft.model.atmosphere.CompartmentAtmosphereStatus;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.CompartmentPublishedView;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.damage.ProtectionPolicy;
import dev.voidcraft.model.helm.AssistGains;
import dev.voidcraft.model.lock.LockQuality;
import dev.voidcraft.model.lock.LockQualityView;
import dev.voidcraft.model.lock.TargetRef;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.shield.ShieldFrequencyTuning;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldTuning;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;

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

    private static final ModelVector UP = new ModelVector(0, 1, 0);

    private static final ModelPoint CENTRE =
            new ModelPoint(CascadeShip.MAX_X / 2.0, CascadeShip.MAX_Y / 2.0, CascadeShip.MAX_Z / 2.0);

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
    final DamageEngine damage;
    final DecompressionSystem decompression;
    final PropulsionSystem propulsion;
    final HelmSystem helm;
    final HelmCommands helmCommands;
    final BridgeAlertSystem alerts;
    final ProjectileRegistry projectiles;
    final LauncherSystem launchers;
    final ProjectileSystem projectileSystem;
    final ComponentTickDriver components;
    final AtmosphereTickDriver driver;
    final ShieldTickDriver shieldDriver;
    final BoundedCausalJournal journal = new BoundedCausalJournal(CausalJournalLimits.patrol());
    final RecordingEntityPort entities = new RecordingEntityPort();

    ComponentKey portThruster;
    ComponentKey starboardThruster;
    ComponentKey portEmitter;

    CascadeHarness() {
        ship = world.addShip(
                new ShipFrame(FakeShipWorld.OVERWORLD, CENTRE, new WorldPoint(2000, 80, 2000),
                        Rotation.IDENTITY, 1.0),
                new MassProperties(60_000.0, CENTRE),
                CascadeShip.blocks());

        ComponentTypeCatalog types = new ComponentTypeCatalog();
        AtmosphereTypes.registerInto(types);
        PowerTypes.registerInto(types);
        ThrusterTypes.registerInto(types);
        LauncherTypes.registerInto(types);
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
        shields = new ShieldSystem(registry, Optional.of(journal));
        shieldPower = new ShieldPowerSystem(
                registry, shields, allocation, power, ShieldTuning.defaults(),
                ShieldFrequencyTuning.defaults(), Optional.of(journal), Optional.empty());
        damage = new DamageEngine(
                world.directory(), world.state(), world.blocks(), registry, shields, shieldPower,
                ProductionMaterialCatalog.create(), DamageConfig.defaults(DamageTier.S),
                ProtectionPolicy.ALLOW_ALL, new DamageState(DamageRuntimeConfig.defaults()),
                new BoundedInvalidationQueue(256), Optional.of(journal));
        decompression = new DecompressionSystem(
                registry, atmosphere, atmosphere, gas, allocation, world.state(), entities,
                DecompressionTuning.defaults());
        propulsion = new PropulsionSystem(registry, Optional.of(journal));
        helm = new HelmSystem(propulsion, new PropulsionCommands(propulsion, registry));
        helmCommands = new HelmCommands(helm);
        alerts = new BridgeAlertSystem(reactors, Optional.of(shieldPower), Optional.of(decompression));
        projectiles = new ProjectileRegistry();
        launchers = new LauncherSystem(registry, allocation, projectiles, world.state());
        projectileSystem = new ProjectileSystem(
                projectiles, CascadeHarness::fullLock, world.state(), world.locator(),
                world.blocks(), damage, world.directory());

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
        world.lifecycle().addLifecycleListener(shieldPower);
        world.lifecycle().addLifecycleListener(damage);
        world.lifecycle().addLifecycleListener(decompression);
        world.lifecycle().addLifecycleListener(propulsion);
        world.lifecycle().addLifecycleListener(helm);
        world.lifecycle().addLifecycleListener(projectileSystem);

        helm.setGains(ship, new AssistGains(0.05, 0.4, 0.0, 0.0, 0.0, 0.0, 0.0));

        // The same epoch every production listener sees: the ship leaves the loaded set and comes
        // back, so nothing is admitted by a test reaching past the lifecycle.
        world.suspend(ship);
        world.reload(ship);
    }

    ShipHandle handle() {
        return world.handleOf(ship);
    }

    TickStamp tick() {
        return world.tick();
    }

    /** Installs the components no discovery rule authors: thrusters and the port shield emitter. */
    void installMounts() {
        portThruster = registerThruster(CascadeShip.PORT_THRUSTER_CELL);
        starboardThruster = registerThruster(CascadeShip.STARBOARD_THRUSTER_CELL);
        portEmitter = register(
                ShieldEmitterTypes.EMITTER, CascadeShip.PORT_EMITTER_CELL, UP, Optional.empty());
        long revision = shields.snapshot(ship).orElseThrow().revision();
        shields.setEmitters(ship, revision, ShieldRegion.PORT, List.of(portEmitter)).orElseThrow();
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
        // P2: block notifications reach discovery and the compartment mirror.
        components.applyStructureEvents(tick);
        driver.applyStructureEvents(tick);
        // P3: transient reservations, declared before the solve decides whether they arrive.
        helm.bindActiveShips(world.directory(), world.state());
        propulsion.bindActiveShips(world.directory(), world.state());
        shieldDriver.declareDemand(handle(), tick);
        driver.declareLifeSupportDemand(handle(), tick);
        decompression.declareBulkheadDemand(handle(), tick);
        launchers.declareDemand(handle(), tick);
        // P4: publish completed bounded topology jobs.
        driver.publishTopology();
        power.pumpTopology();
        // P5: generation, routing, allocation, heat.
        allocation.solve(handle(), tick);
        reactors.step(handle(), tick);
        shieldDriver.step(handle(), tick);
        // P6: systems, against the watts they actually received.
        shields.bindActiveFrames(world.directory(), world.state(), tick);
        driver.solveAtmosphere(handle(), tick);
        decompression.solve(handle(), tick);
        launchers.solve(handle(), tick);
        helm.solve(world.directory(), tick);
        propulsion.solve(world.directory(), tick);
        // P7: resolve interactions into plans, committing nothing.
        damage.beginTick(tick);
        launchers.resolveLaunches(handle(), tick);
        projectileSystem.tick(FakeShipWorld.OVERWORLD, tick);
        damage.resolveQueued();
        // P8: commit.
        damage.commitResolved();
        decompression.commit(handle(), tick);
        shieldDriver.commit(handle(), tick);
        reactors.commitQueued(handle(), tick);
        propulsion.commitDemands(tick);
        helm.commitAuthority(world.directory(), tick);
        // P8 again: classify cells the commits above dirtied, so a breach reaches the same tick's
        // topology rather than waiting a tick for the next P2.
        driver.applyCommittedMutations(tick);
        // P10: publish the physics command frame.
        propulsion.publish(world.physics(), world.directory(), tick);
        world.advanceTick();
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

    /** The component key of the power node discovered at {@code cell}, when one still exists. */
    Optional<ComponentKey> powerComponentAt(BlockCell cell) {
        for (ComponentRecord record : registry.recordsOf(ship)) {
            if (PowerTypes.isPowerType(record.typeId()) && cell.equals(record.placement().cell())) {
                return Optional.of(record.key());
            }
        }
        return Optional.empty();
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
        for (ComponentRecord record : List.copyOf(registry.recordsOf(ship))) {
            if (record.extension().isEmpty()
                    || !(record.extension().orElseThrow() instanceof PowerLinkExtension link)
                    || link.linkCapacity() >= LINK_CAPACITY) {
                continue;
            }
            registry.update(
                    record.key(), ship, record.revision(), record.health(), record.operatingState(),
                    Optional.of(new PowerLinkExtension(
                            link.typeId(), link.declaredCapacity(), LINK_CAPACITY, link.closed())),
                    ComponentCause.EXPLICIT_MUTATION, world.tick()).orElseThrow();
        }
    }

    private static LockQualityView fullLock(ShipHandle observer, TargetRef target, TickStamp tick) {
        return new LockQualityView(target, LockQuality.FULL, tick);
    }

    HelmCommandOrigin serverOrigin() {
        return HelmCommandOrigin.SERVER;
    }

    static LockQualityProvider fullLockProvider() {
        return CascadeHarness::fullLock;
    }
}
