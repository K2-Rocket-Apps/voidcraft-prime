package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.helm.HelmCommandOrigin;
import dev.voidcraft.domain.helm.HelmCommands;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.helm.PhysicsResultIngestor;
import dev.voidcraft.domain.propulsion.PropulsionCommandOrigin;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.helm.AssistFlags;
import dev.voidcraft.model.helm.AssistGains;
import dev.voidcraft.model.helm.ControlToken;
import dev.voidcraft.model.helm.HelmIntent;
import dev.voidcraft.model.helm.HelmStatus;
import dev.voidcraft.model.helm.KinematicsInterpolator;
import dev.voidcraft.model.helm.KinematicsSample;
import dev.voidcraft.model.helm.PresentedPose;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.propulsion.AllocationOutcome;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #13's fake-adapter flight loop: Helm intent → assists → allocator → published wrench →
 * observed motion, plus two-observer interpolation and asymmetric damage.
 */
class HelmFlightIntegrationTest {

    private static final ModelVector PLUS_Z = new ModelVector(0, 0, 1);
    private static final ActorKey PILOT = new ActorKey(11);

    private FakeShipWorld world;
    private ShipKey key;
    private ShipHandle ship;
    private ComponentRegistry registry;
    private PropulsionSystem propulsion;
    private PropulsionCommands propulsionCommands;
    private HelmSystem helm;
    private HelmCommands commands;
    private PhysicsResultIngestor ingest;
    private TickStamp tick = new TickStamp(300);

    @BeforeEach
    void setUp() {
        world = FakeShipWorld.withOnePlateShip();
        key = world.directory().activeShips().iterator().next().ship();
        ship = world.handleOf(key);
        registry = new ComponentRegistry(ThrusterTypes.catalog());
        propulsion = new PropulsionSystem(registry);
        propulsionCommands = new PropulsionCommands(propulsion, registry);
        helm = new HelmSystem(propulsion, propulsionCommands);
        // Same 0.05 m/s² ask Issue #12's plate-ship fixture can meet: 6 125 N inside 20 kN.
        helm.setGains(key, new AssistGains(0.05, 0.4, 0.0, 0.0, 0.0, 0.0, 0.0));
        commands = new HelmCommands(helm);
        ingest = new PhysicsResultIngestor(propulsion);
        registry.addListener(propulsion);
        world.lifecycle().addLifecycleListener(propulsion);
        world.lifecycle().addLifecycleListener(helm);
        world.integratePublishedWrenches(true);
        helm.bindActiveShips(world.directory(), world.state());
        propulsion.bindActiveShips(world.directory(), world.state());
        propulsion.publish(world.physics(), world.directory(), nextTick());
        world.simulatePhysicsTick(key);
        ingest.ingest(ship, world.directory(), world.physics());
        ingest.lastAccepted(key).ifPresent(helm::recordKinematics);
    }

    private TickStamp nextTick() {
        tick = tick.next();
        return tick;
    }

    private ComponentRecord[] addSymmetricPair() {
        return new ComponentRecord[] {
            addThruster(new BlockCell(5, 6, 8), PLUS_Z, 10_000.0),
            addThruster(new BlockCell(10, 6, 8), PLUS_Z, 10_000.0),
        };
    }

    private ComponentRecord addThruster(BlockCell cell, ModelVector forward, double thrust) {
        return registry.register(
                key,
                ThrusterTypes.MANEUVERING_THRUSTER,
                new ComponentPlacement(cell, forward),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new ThrusterExtension(
                        ThrusterTypes.MANEUVERING_THRUSTER,
                        thrust,
                        ActuatorControlState.ENABLED,
                        1.0,
                        0.0,
                        Optional.empty())),
                ComponentCause.EXPLICIT_MUTATION,
                tick).orElseThrow();
    }

    private void fly(HelmIntent intent, long sequence) {
        ControlToken token = helm.tokenOf(key).orElseGet(() ->
                commands.grant(HelmCommandOrigin.SERVER, ship, PILOT, 1L, tick).orElseThrow());
        commands.submitIntent(
                HelmCommandOrigin.CLIENT, ship, PILOT, token.id(), sequence, intent, tick)
                .orElseThrow();
        TickStamp solveTick = nextTick();
        helm.bindActiveShips(world.directory(), world.state());
        propulsion.bindActiveShips(world.directory(), world.state());
        helm.solve(world.directory(), solveTick);
        propulsion.solve(world.directory(), solveTick);
        propulsion.commitDemands(solveTick);
        helm.commitAuthority(world.directory(), solveTick);
        propulsion.publish(world.physics(), world.directory(), solveTick);
        world.simulatePhysicsTick(key);
        ingest.ingest(ship, world.directory(), world.physics());
        ingest.lastAccepted(key).ifPresent(helm::recordKinematics);
    }

    @Test
    @DisplayName("validated Helm stick becomes observed velocity through the Issue #12 allocator")
    void stickMovesTheShip() {
        addSymmetricPair();
        fly(new HelmIntent(
                new ModelVector(0, 0, 1), ModelVector.ZERO, Optional.empty(), Optional.empty(),
                1.0, AssistFlags.NONE, false), 1L);
        assertEquals(AllocationOutcome.ACHIEVED,
                propulsion.solutionOf(key).orElseThrow().allocation().outcome());
        assertTrue(world.state().kinematicsOf(ship).orElseThrow()
                .linearVelocityMetresPerSecond().length() > 0.0);
    }

    @Test
    @DisplayName("destroying one flank yaws the same stick; two clients see the same pose")
    void asymmetricDamageYawsAndReplicates() {
        ComponentRecord[] pair = addSymmetricPair();
        fly(new HelmIntent(
                new ModelVector(0, 0, 1), ModelVector.ZERO, Optional.empty(), Optional.empty(),
                1.0, AssistFlags.NONE, false), 1L);
        KinematicsSample from = helm.lastSample(key).orElseThrow();
        double symmetricSpin = world.state().kinematicsOf(ship).orElseThrow()
                .angularVelocityRadiansPerSecond().length();
        assertEquals(0.0, symmetricSpin, 1e-9);

        ComponentRecord starboard = registry.get(pair[1].key(), key).orElseThrow();
        registry.update(
                starboard.key(),
                key,
                starboard.revision(),
                new ComponentHealth(0, 100),
                ComponentOperatingState.DESTROYED,
                starboard.extension(),
                ComponentCause.EXPLICIT_MUTATION,
                tick);
        fly(new HelmIntent(
                new ModelVector(0, 0, 1), ModelVector.ZERO, Optional.empty(), Optional.empty(),
                1.0, AssistFlags.NONE, false), 2L);
        assertTrue(world.state().kinematicsOf(ship).orElseThrow()
                .angularVelocityRadiansPerSecond().y() > 0.0,
                "destroying the starboard +Z thruster must yaw positive about +Y");

        KinematicsSample to = helm.lastSample(key).orElseThrow();
        assertNotEquals(from.position(), to.position());
        PresentedPose observerA = KinematicsInterpolator.interpolate(from, to, 0.5);
        PresentedPose observerB = KinematicsInterpolator.interpolate(from, to, 0.5);
        assertEquals(observerA, observerB);
        assertTrue(helm.authorityOf(key).isPresent());
    }

    @Test
    @DisplayName("power starvation is a named authority status, not a hidden handling debuff")
    void powerStarvationIsVisible() {
        ComponentRecord[] pair = addSymmetricPair();
        propulsionCommands.setPowerFraction(
                PropulsionCommandOrigin.SERVER, pair[0].key(), key, 0.0, tick);
        propulsionCommands.setPowerFraction(
                PropulsionCommandOrigin.SERVER, pair[1].key(), key, 0.0, tick);
        fly(new HelmIntent(
                new ModelVector(0, 0, 1), ModelVector.ZERO, Optional.empty(), Optional.empty(),
                1.0, AssistFlags.NONE, false), 1L);
        assertEquals(HelmStatus.POWER_STARVED, helm.authorityOf(key).orElseThrow().status());
    }
}
