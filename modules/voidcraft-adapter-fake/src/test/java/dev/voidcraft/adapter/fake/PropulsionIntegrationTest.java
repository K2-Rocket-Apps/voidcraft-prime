package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.propulsion.PropulsionCommandOrigin;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.propulsion.AccelerationRequest;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.propulsion.AllocationOutcome;
import dev.voidcraft.model.propulsion.PropulsionSolution;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #12's fake-adapter deterministic integration: the whole loop from a demanded acceleration
 * through feasibility, allocation, one published actuator frame, and observed motion.
 *
 * <p>The fake integrates the published wrench over ADR-0011's measured {@code 1/60} s step when
 * {@link FakeShipWorld#integratePublishedWrenches} is on, so the assertions here are about real
 * observed velocity — the fake-world stand-in for the live motion run whose harness ADR-0011
 * built. Every expectation is hand-derived from {@code F = m·a} and {@code r × F}.
 */
class PropulsionIntegrationTest {

    private static final ModelVector PLUS_Z = new ModelVector(0, 0, 1);

    private FakeShipWorld world;
    private ShipKey key;
    private ShipHandle ship;
    private ComponentRegistry registry;
    private PropulsionSystem system;
    private PropulsionCommands commands;
    private TickStamp tick = new TickStamp(200);

    @BeforeEach
    void setUp() {
        world = FakeShipWorld.withOnePlateShip();
        key = world.directory().activeShips().iterator().next().ship();
        ship = world.handleOf(key);
        registry = new ComponentRegistry(ThrusterTypes.catalog());
        system = new PropulsionSystem(registry);
        commands = new PropulsionCommands(system, registry);
        registry.addListener(system);
        world.lifecycle().addLifecycleListener(system);
        world.integratePublishedWrenches(true);
        // Mirror the live bootstrap sequence a review asked to see exercised: the first tick
        // publishes a zero wrench before any solve, and the physics view appears afterwards.
        system.bindActiveShips(world.directory(), world.state());
        system.publish(world.physics(), world.directory(), nextTick());
        world.simulatePhysicsTick(key);
    }

    private TickStamp nextTick() {
        tick = tick.next();
        return tick;
    }

    /**
     * Two thrusters symmetric about the plate ship's centre of mass x = 8: cell centres at
     * (5.5, 6.5, 8.5) and (10.5, 6.5, 8.5), thrust +Z, 10 kN each.
     */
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

    private PropulsionSolution solveAndPublish(AccelerationRequest request) {
        TickStamp solveTick = nextTick();
        commands.requestAcceleration(PropulsionCommandOrigin.SERVER, ship, request).orElseThrow();
        system.bindActiveShips(world.directory(), world.state());
        PropulsionSolution solution = system.solveOne(ship, solveTick).orElseThrow();
        system.publish(world.physics(), world.directory(), solveTick);
        return solution;
    }

    @Test
    @DisplayName("a demanded forward acceleration becomes observed velocity through F = m·a")
    void forwardDemandMoves() {
        addSymmetricPair();
        // The plate ship: 122 500 kg, centre of mass (8, 6.5, 8). The pair is symmetric about
        // x = 8; each thruster's z-offset arm crosses to nothing for a +Z force. Demanding
        // 0.05 m/s² asks for 6 125 N, well inside 20 kN of authority.
        PropulsionSolution solution = solveAndPublish(new AccelerationRequest(
                new ModelVector(0, 0, 0.05), ModelVector.ZERO));
        assertEquals(AllocationOutcome.ACHIEVED, solution.allocation().outcome());
        assertEquals(6_125.0, solution.allocation().achieved().forceNewtons().z(), 1e-6);

        world.simulatePhysicsTick(key);
        ShipKinematics observed = world.state().kinematicsOf(ship).orElseThrow();
        // The ship is turned a quarter turn about +Y, so model +Z is world +X. One 1/60 s step
        // of 0.05 m/s² is 0.05/60 m/s.
        assertEquals(0.05 / 60.0, observed.linearVelocityMetresPerSecond().x(), 1e-12);
        assertEquals(0.0, observed.linearVelocityMetresPerSecond().z(), 1e-12);
        assertEquals(0.0, observed.angularVelocityRadiansPerSecond().length(), 1e-12,
                "a symmetric pair adds no spin");
    }

    @Test
    @DisplayName("destroying one side makes the same demand yaw the ship, not a debuff")
    void asymmetricDamageYaws() {
        ComponentRecord[] pair = addSymmetricPair();
        solveAndPublish(new AccelerationRequest(new ModelVector(0, 0, 0.05), ModelVector.ZERO));
        world.simulatePhysicsTick(key);
        double symmetricSpin = world.state().kinematicsOf(ship).orElseThrow()
                .angularVelocityRadiansPerSecond().length();
        assertEquals(0.0, symmetricSpin, 1e-12);

        ComponentRecord port = registry.get(pair[1].key(), key).orElseThrow();
        registry.update(
                port.key(), key, port.revision(),
                new ComponentHealth(0, 100),
                ComponentOperatingState.DESTROYED,
                port.extension(),
                ComponentCause.DAMAGE,
                nextTick());

        PropulsionSolution wounded = solveAndPublish(new AccelerationRequest(
                new ModelVector(0, 0, 0.05), ModelVector.ZERO));
        assertEquals(1, wounded.feasibility().feasible().size());
        assertNotEquals(AllocationOutcome.ACHIEVED, wounded.allocation().outcome());

        world.simulatePhysicsTick(key);
        ShipKinematics observed = world.state().kinematicsOf(ship).orElseThrow();
        // The surviving starboard thruster sits at x = 5.5, arm x = −2.5 m from the centre of mass;
        // its +Z push torques +Y: r × F = (−2.5, 0, 0.5) × (0, 0, F) has τ_y = +2.5 F.
        assertTrue(observed.angularVelocityRadiansPerSecond().y() > 0.0,
                "losing the port thruster must yaw the ship positively about +Y, got "
                        + observed.angularVelocityRadiansPerSecond());
    }

    @Test
    @DisplayName("rotating a thruster in place reverses its authority")
    void rotatedThrusterReverses() {
        ComponentRecord thruster = addThruster(new BlockCell(8, 6, 8), PLUS_Z, 10_000.0);
        PropulsionSolution forward = solveAndPublish(new AccelerationRequest(
                new ModelVector(0, 0, 0.01), ModelVector.ZERO));
        assertTrue(forward.allocation().achieved().forceNewtons().z() > 0.0);

        ComponentRecord latest = registry.get(thruster.key(), key).orElseThrow();
        registry.relocate(
                latest.key(), key, latest.revision(),
                new ComponentPlacement(new BlockCell(8, 6, 8), new ModelVector(0, 0, -1)),
                ComponentCause.REPAIR,
                nextTick());

        PropulsionSolution reversed = solveAndPublish(new AccelerationRequest(
                new ModelVector(0, 0, 0.01), ModelVector.ZERO));
        assertEquals(0.0, reversed.allocation().achieved().forceNewtons().z(), 1e-9,
                "an aft-facing thruster has no authority over a forward demand");
        assertEquals(AllocationOutcome.INFEASIBLE, reversed.allocation().outcome());
        assertTrue(reversed.generation().isAfter(forward.generation()),
                "reorientation turns the actuator set over");
    }

    @Test
    @DisplayName("moving the centre of mass changes the split without touching an actuator")
    void movedComChangesSplit() {
        addSymmetricPair();
        PropulsionSolution centred = solveAndPublish(new AccelerationRequest(
                new ModelVector(0, 0, 0.05), ModelVector.ZERO));
        assertEquals(
                centred.allocation().commands().get(0).throttle(),
                centred.allocation().commands().get(1).throttle(),
                1e-9);

        // Damage shifts the mass toward port; no thruster changed. The port thruster
        // (registered second, so command index 1) now has the shorter arm and must carry more.
        world.setMass(key, new MassProperties(122_500.0, new ModelPoint(9.5, 6.5, 8)));
        PropulsionSolution shifted = solveAndPublish(new AccelerationRequest(
                new ModelVector(0, 0, 0.05), ModelVector.ZERO));
        assertTrue(shifted.allocation().commands().get(1).throttle()
                        > shifted.allocation().commands().get(0).throttle(),
                "the shorter-arm side must carry more of an even demand");
        assertEquals(centred.generation(), shifted.generation(),
                "a mass change alone does not turn the actuator set over");
    }

    @Test
    @DisplayName("a depowered thruster stops contributing until power returns")
    void depowerAndRestore() {
        ComponentRecord[] pair = addSymmetricPair();
        ComponentRecord starboard = registry.get(pair[0].key(), key).orElseThrow();
        ThrusterExtension extension = (ThrusterExtension) starboard.extension().orElseThrow();
        registry.update(
                starboard.key(), key, starboard.revision(),
                starboard.health(), starboard.operatingState(),
                Optional.of(extension.withPowerFraction(0.0)),
                ComponentCause.EXPLICIT_MUTATION,
                nextTick());

        PropulsionSolution starved = solveAndPublish(new AccelerationRequest(
                new ModelVector(0, 0, 0.05), ModelVector.ZERO));
        assertEquals(1, starved.feasibility().feasible().size());

        ComponentRecord restoredRecord = registry.get(pair[0].key(), key).orElseThrow();
        ThrusterExtension starvedExtension =
                (ThrusterExtension) restoredRecord.extension().orElseThrow();
        registry.update(
                restoredRecord.key(), key, restoredRecord.revision(),
                restoredRecord.health(), restoredRecord.operatingState(),
                Optional.of(starvedExtension.withPowerFraction(1.0)),
                ComponentCause.REPAIR,
                nextTick());
        PropulsionSolution restored = solveAndPublish(new AccelerationRequest(
                new ModelVector(0, 0, 0.05), ModelVector.ZERO));
        assertEquals(2, restored.feasibility().feasible().size());
        assertEquals(AllocationOutcome.ACHIEVED, restored.allocation().outcome());
    }
}
