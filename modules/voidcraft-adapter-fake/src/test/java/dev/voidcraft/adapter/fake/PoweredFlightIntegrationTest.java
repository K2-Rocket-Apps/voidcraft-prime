package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.helm.HelmCommandOrigin;
import dev.voidcraft.domain.helm.HelmCommands;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.helm.PhysicsResultIngestor;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerLinkExtension;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentExtension;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.AssistGains;
import dev.voidcraft.model.helm.ControlToken;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.helm.HelmStatus;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.power.OverloadMath;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ReactorProfile;
import dev.voidcraft.model.power.ReactorStatus;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.propulsion.ActuatorExclusionReason;
import dev.voidcraft.model.propulsion.AllocationOutcome;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The whole propulsion power chain, end to end, in production tick order: real generation and
 * storage, a real ADR-0012 topology, the P5 allocator, the P6 feasibility reduction, and the
 * wrench that reaches the physics bridge.
 *
 * <p>Written against a real defect. The developer fixture rig declared a 5 kW reactor and a 2 kW
 * battery on a trunk of one breaker and no conduits — 64 W of ADR-0017 carrying rating — so the
 * first solve overloaded it, P8 tripped the breaker, and the split network left every thruster
 * isolated. Helm reported {@code POWER_STARVED} with zero feasible actuators, and because the
 * allocator faithfully rewrites {@code powerFraction} from served watts every tick, a manual
 * {@code propulsion setpowerfraction 1} was erased before the next feasibility reduction. Every
 * link in that chain is asserted here, in the order a server tick runs them, so the next
 * regression fails in a test rather than in a world.
 *
 * <p>Composes only what adapter-fake may see: domain systems and model values, no application
 * driver. The tick order below is {@code VoidcraftBootstrap}'s, transcribed.
 */
class PoweredFlightIntegrationTest {

    /** Force on the hull toward +Z; see {@code ActuatorDescriptor}'s direction convention. */
    private static final ModelVector FORWARD = new ModelVector(0, 0, 1);

    private static final ActorKey PILOT = new ActorKey(11L);

    /** Rated thrust per test thruster: 20 kN of pair against the plate's 6 125 N demand. */
    private static final double THRUST_NEWTONS = 10_000.0;

    /** Three conduits and one breaker: 160 W of ADR-0017 trunk under the shipped tuning. */
    private static final int TRUNK_CONDUITS = 3;

    private static final int TRUNK_BREAKERS = 1;

    /**
     * Declared generation, watts. Inside the 160 W trunk rating <i>and</i> inside what the
     * auxiliary profile can cool, because utilized watts never exceed declared generation: a
     * review found the first revision of this rig one watt over the cooling line, climbing to an
     * auto-scram at tick 471 under a test whose name claimed it ran indefinitely.
     */
    private static final int GENERATION_WATTS = 46;

    private static final int STORAGE_CAPACITY = 256;

    private static final int CONSUMER_DEMAND_WATTS = 8;

    private static final int LINK_CAPACITY = 16;

    private FakeShipWorld world;
    private ShipKey key;
    private ShipHandle ship;
    private ComponentRegistry registry;
    private PowerTopologyScheduler scheduler;
    private PowerNetworkSystem power;
    private PowerAllocationSystem allocation;
    private ReactorThermalSystem reactors;
    private PropulsionSystem propulsion;
    private HelmSystem helm;
    private HelmCommands helmCommands;
    private PhysicsResultIngestor ingest;
    private ComponentKey breaker;
    private ComponentKey portThruster;
    private ComponentKey starboardThruster;
    private ComponentKey gappedThruster;
    private TickStamp tick = new TickStamp(500);

    @BeforeEach
    void setUp() {
        world = FakeShipWorld.withOnePlateShip();
        key = world.directory().activeShips().iterator().next().ship();
        ship = world.handleOf(key);

        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        ThrusterTypes.registerInto(catalog);
        registry = new ComponentRegistry(catalog);
        scheduler = new PowerTopologyScheduler(
                PowerTopologyBudgets.tierS(), SpanningForestEngine::new);
        power = new PowerNetworkSystem(registry, scheduler);
        allocation = new PowerAllocationSystem(registry, power);
        reactors = new ReactorThermalSystem(
                registry, power, allocation, ReactorTuning.defaults(), Optional.empty());
        allocation.governGeneration(reactors);
        propulsion = new PropulsionSystem(registry);
        PropulsionCommands propulsionCommands = new PropulsionCommands(propulsion, registry);
        helm = new HelmSystem(propulsion, propulsionCommands);
        // The same 0.05 m/s² ask Issue #12's plate fixture can meet: 6 125 N inside a 20 kN pair.
        helm.setGains(key, new AssistGains(0.05, 0.4, 0.0, 0.0, 0.0, 0.0, 0.0));
        helmCommands = new HelmCommands(helm);
        ingest = new PhysicsResultIngestor(propulsion);

        registry.addListener(power);
        registry.addListener(allocation);
        registry.addListener(reactors);
        registry.addListener(propulsion);
        world.lifecycle().addLifecycleListener(power);
        world.lifecycle().addLifecycleListener(allocation);
        world.lifecycle().addLifecycleListener(reactors);
        world.lifecycle().addLifecycleListener(propulsion);
        world.lifecycle().addLifecycleListener(helm);
        world.integratePublishedWrenches(true);
        world.suspend(key);
        world.reload(key);
        ship = world.handleOf(key);

        installRig();
        drainTopology();
    }

    /**
     * A trunk that carries what the ship declares, and three thrusters: a mirrored pair face
     * adjacent to it, and one deliberately gapped away from every node.
     *
     * <p>The pair straddles the plate's centre of mass at model {@code (8, 6.5, 8)} — cells 6 and
     * 9 are the mirrored pair about {@code x = 8.0}, because a cell's force acts at its centre —
     * so its y-torques cancel and a forward demand is answered with forward force and nothing
     * else.
     *
     * <p>Both generation and storage sit on the far side of the breaker from the thrusters, so
     * {@code power breaker} cuts propulsion off from every source at once rather than leaving a
     * battery quietly holding the ship up.
     */
    private void installRig() {
        registerPower(PowerTypes.GENERATOR, new BlockCell(8, 6, 4), GENERATION_WATTS);
        registerPower(PowerTypes.CONDUIT, new BlockCell(8, 6, 5), 0);
        registerPower(PowerTypes.STORAGE, new BlockCell(8, 6, 6), STORAGE_CAPACITY);
        breaker = registerPower(PowerTypes.BREAKER, new BlockCell(8, 6, 7), 0);
        registerPower(PowerTypes.CONDUIT, new BlockCell(8, 6, 8), 0);
        registerPower(PowerTypes.CONDUIT, new BlockCell(7, 6, 8), 0);
        registerPower(PowerTypes.CONSUMER, new BlockCell(8, 6, 9), CONSUMER_DEMAND_WATTS);

        portThruster = registerThruster(new BlockCell(6, 6, 8));
        starboardThruster = registerThruster(new BlockCell(9, 6, 8));
        gappedThruster = registerThruster(new BlockCell(2, 6, 2));
    }

    @Test
    @DisplayName("the rig's demand fits its reactor, which fits both its trunk and its own cooling")
    void theRigIsSizedForItsOwnProtectiveRules() {
        ReactorTuning tuning = ReactorTuning.defaults();
        int rating = OverloadMath.networkRating(TRUNK_CONDUITS, TRUNK_BREAKERS, tuning);
        int declaredLoad = CONSUMER_DEMAND_WATTS
                + 2 * PowerAllocationSystem.DEFAULT_ACTUATOR_DEMAND_WATTS;
        ReactorProfile profile = tuning.profileFor(GENERATION_WATTS);
        int coolable = (profile.coolingRemovalPerTick() - profile.idleHeatPerTick())
                * 100 / profile.heatPerHundredWatts();
        assertTrue(declaredLoad <= GENERATION_WATTS,
                "declared load " + declaredLoad + " W must fit inside " + GENERATION_WATTS + " W");
        assertTrue(GENERATION_WATTS <= rating,
                "declared generation " + GENERATION_WATTS + " W must fit inside the trunk's "
                        + rating + " W rating");
        // The third inequality, and the one this rig originally broke: utilized watts never exceed
        // declared generation, so a reactor whose class can cool its own declared output can run
        // for ever. Without this the rig auto-scrams a few hundred ticks in, long after the
        // assertions below have stopped looking.
        assertTrue(GENERATION_WATTS <= coolable,
                "declared generation " + GENERATION_WATTS + " W must fit inside what the reactor's"
                        + " profile can cool (" + coolable + " W)");
    }

    @Test
    @DisplayName("generation reaches a thruster, a Helm intent becomes a wrench, and the ship moves")
    void realPowerBecomesRealMotion() {
        // P4/P5 before any intent: the allocator is the only thing that may power an actuator, and
        // the rig registered its thrusters starved.
        assertEquals(0.0, powerFractionOf(portThruster));
        runTick(HelmIntent.IDLE, 1L);

        PowerAllocationView allocated = allocation.last(key).orElseThrow();
        assertTrue(allocated.conserves());
        assertEquals(1.0, allocated.attachedFraction(portThruster).orElseThrow());
        assertEquals(1.0, allocated.attachedFraction(starboardThruster).orElseThrow());
        assertEquals(0.0, allocated.attachedFraction(gappedThruster).orElseThrow());
        assertEquals(PowerShedReason.ISOLATED, allocated.attached().get(gappedThruster).reason());
        assertEquals(1.0, powerFractionOf(portThruster),
                "P5 must write served watts onto the extension P6 reduces");
        assertEquals(1.0, powerFractionOf(starboardThruster));
        assertEquals(0.0, powerFractionOf(gappedThruster));

        double before = world.state().kinematicsOf(ship).orElseThrow()
                .linearVelocityMetresPerSecond().length();
        runTick(forward(), 2L);

        PropulsionSolution solution = propulsion.solutionOf(key).orElseThrow();
        assertEquals(2, solution.feasibility().feasible().size(),
                "both powered thrusters must survive feasibility: " + solution.feasibility());
        assertEquals(
                ActuatorExclusionReason.POWER_STARVED,
                solution.feasibility().exclusions().get(gappedThruster));
        assertEquals(AllocationOutcome.ACHIEVED, solution.allocation().outcome());
        assertTrue(solution.allocation().achieved().forceNewtons().z() > 0.0,
                "a forward intent must achieve forward force, got "
                        + solution.allocation().achieved());
        assertEquals(0.0, solution.allocation().achieved().torqueNewtonMetres().length(), 1e-6,
                "the mirrored pair must not introduce parasitic torque");
        assertNotEquals(HelmStatus.POWER_STARVED, helm.authorityOf(key).orElseThrow().status());

        // The published frame is what physics consumes; the fake integrates exactly what it is
        // handed, so a velocity that rose is a wrench that arrived.
        ActuatorFrame published = world.bridgeOf(key).incarnation().mailbox().read().orElseThrow();
        assertTrue(published.wrench().forceNewtons().z() > 0.0,
                "the frame physics consumes must carry this tick's forward force, got " + published);
        double after = world.state().kinematicsOf(ship).orElseThrow()
                .linearVelocityMetresPerSecond().length();
        assertTrue(after > before,
                "the ship must accelerate: " + before + " -> " + after + " m/s");
    }

    @Test
    @DisplayName("opening the breaker starves the thrusters and the achieved wrench falls to zero")
    void cuttingSupplyStopsThrust() {
        runTick(forward(), 1L);
        runTick(forward(), 2L);
        assertTrue(propulsion.solutionOf(key).orElseThrow()
                .allocation().achieved().forceNewtons().z() > 0.0);

        power.setBreaker(world.handleOf(key), breaker, false, tick).orElseThrow();
        runTick(forward(), 3L);
        runTick(forward(), 4L);

        assertEquals(0.0, powerFractionOf(portThruster),
                "an actuator cut off from generation must lose its served fraction");
        assertEquals(0.0, powerFractionOf(starboardThruster));
        PropulsionSolution solution = propulsion.solutionOf(key).orElseThrow();
        assertEquals(0, solution.feasibility().feasible().size());
        assertEquals(
                ActuatorExclusionReason.POWER_STARVED,
                solution.feasibility().exclusions().get(portThruster));
        assertEquals(0.0, solution.allocation().achieved().forceNewtons().length(), 1e-9);
        assertEquals(HelmStatus.POWER_STARVED, helm.authorityOf(key).orElseThrow().status());
    }

    @Test
    @DisplayName("a rig inside its rating and its cooling runs indefinitely: no trip, no scram")
    void theProtectivePathStaysArmedAndIdle() {
        // Eight hundred ticks outlasts both ways this rig can stop flying: an overload trips within
        // a tick or two, and an under-cooled reactor reaches its auto-scram threshold in a few
        // hundred. The first revision of this test stopped at 200 and missed a scram at 471.
        // Sampled every tick, because a heat transient that alarms and then drains is invisible
        // to an end-state assertion — and was, until a verifier looked.
        for (int i = 0; i < 800; i++) {
            runTick(forward(), 1L + i);
            for (ReactorStatus status : reactors.last(key).orElseThrow().reactors().values()) {
                assertEquals(ReactorMode.RUNNING, status.state().mode(),
                        "the rig must still be generating, tick " + i + ": " + status);
                assertEquals(ThermalAlarmLevel.NOMINAL, status.alarmLevel(),
                        "the rig must not alarm on its own steady load, tick " + i + ": " + status);
            }
        }
        assertEquals(1, power.published(key).orElseThrow().members().size(),
                "a trip would have split the trunk into separate networks");
        assertEquals(1.0, powerFractionOf(portThruster));
        assertEquals(1.0, powerFractionOf(starboardThruster));
        assertEquals(AllocationOutcome.ACHIEVED,
                propulsion.solutionOf(key).orElseThrow().allocation().outcome());
        assertTrue(world.state().kinematicsOf(ship).orElseThrow()
                .linearVelocityMetresPerSecond().length() > 0.0);
    }

    /**
     * One server tick, in {@code VoidcraftBootstrap}'s order: P1 ingest, P2/P3 bind and intent,
     * P4 topology, P5 power then reactors, P6 Helm then propulsion, P8 commit, P10 publish.
     */
    private void runTick(HelmIntent intent, long sequence) {
        tick = tick.next();
        ship = world.handleOf(key);

        ingest.ingest(ship, world.directory(), world.physics());
        ingest.lastAccepted(key).ifPresent(helm::recordKinematics);

        helm.bindActiveShips(world.directory(), world.state());
        propulsion.bindActiveShips(world.directory(), world.state());
        ControlToken token = helm.tokenOf(key).orElseGet(() ->
                helmCommands.grant(HelmCommandOrigin.SERVER, ship, PILOT, 1L, tick).orElseThrow());
        helmCommands.submitIntent(
                HelmCommandOrigin.CLIENT, ship, PILOT, token.id(), sequence, intent, tick)
                .orElseThrow();

        power.pumpTopology();
        allocation.solve(ship, tick);
        reactors.step(ship, tick);

        helm.solve(world.directory(), tick);
        propulsion.solve(world.directory(), tick);

        reactors.commitQueued(ship, tick);
        propulsion.commitDemands(tick);
        helm.commitAuthority(world.directory(), tick);

        propulsion.publish(world.physics(), world.directory(), tick);
        world.simulatePhysicsTick(key);
        world.advanceTick();
    }

    private static HelmIntent forward() {
        return new HelmIntent(
                FORWARD, ModelVector.ZERO, Optional.empty(), Optional.empty(),
                1.0, AssistFlags.NONE, false);
    }

    private double powerFractionOf(ComponentKey actuator) {
        ThrusterExtension extension = (ThrusterExtension)
                registry.get(actuator, key).orElseThrow().extension().orElseThrow();
        return extension.powerFraction();
    }

    private ComponentKey registerPower(ComponentTypeId typeId, BlockCell cell, int declaredCapacity) {
        return register(
                typeId,
                cell,
                FORWARD,
                new PowerLinkExtension(typeId, declaredCapacity, LINK_CAPACITY, true));
    }

    private ComponentKey registerThruster(BlockCell cell) {
        return register(
                ThrusterTypes.MANEUVERING_THRUSTER,
                cell,
                FORWARD,
                new ThrusterExtension(
                        ThrusterTypes.MANEUVERING_THRUSTER,
                        THRUST_NEWTONS,
                        ActuatorControlState.ENABLED,
                        0.0,
                        0.0,
                        Optional.empty()));
    }

    private ComponentKey register(
            ComponentTypeId typeId,
            BlockCell cell,
            ModelVector forward,
            ComponentExtension extension) {
        ComponentRecord record = registry.register(
                key,
                typeId,
                new ComponentPlacement(cell, forward),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(extension),
                ComponentCause.FIXTURE,
                tick).orElseThrow();
        return record.key();
    }

    private void drainTopology() {
        for (int i = 0; i < 1_000; i++) {
            PowerPublishedView view = power.published(key).orElse(null);
            if (view != null && !view.dirty() && !power.dirty(key)) {
                assertEquals(List.of(), List.copyOf(view.isolated().keySet()),
                        "every rig node must conduct");
                return;
            }
            power.pumpTopology();
        }
        throw new AssertionError("published topology did not converge");
    }
}
