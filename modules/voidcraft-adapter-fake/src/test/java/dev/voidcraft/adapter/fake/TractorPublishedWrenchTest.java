package dev.voidcraft.adapter.fake;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.propulsion.ExternalWrenchSource;
import dev.voidcraft.domain.propulsion.PropulsionCommandOrigin;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.tractor.TractorWrenchLedger;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.propulsion.AccelerationRequest;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@code PropulsionSystem.publish} publishes {@code achieved + external} in the one actuator frame,
 * and only an external wrench stamped for this tick and this incarnation (ADR-0072 D1, issue #273).
 *
 * <p>The seam is tested with a stub source here, so the freshness rule is the publisher's own and not
 * something the tractor ledger happens to guarantee; the ledger's own summing is tested below it.
 */
class TractorPublishedWrenchTest {

    private static final Wrench EXTERNAL = new Wrench(new ModelVector(-900, 40, 7), new ModelVector(3, -200, 11));

    private FakeShipWorld world;
    private ShipKey key;
    private ShipHandle ship;
    private ComponentRegistry registry;
    private PropulsionSystem propulsion;
    private RecordingPhysicsPort physics;
    private final AtomicReference<Optional<ExternalWrenchSource.ExternalWrench>> stub =
            new AtomicReference<>(Optional.empty());

    @BeforeEach
    void setUp() {
        world = FakeShipWorld.withOnePlateShip();
        key = world.directory().activeShips().iterator().next().ship();
        ship = world.handleOf(key);
        physics = new RecordingPhysicsPort(world.physics());
        registry = new ComponentRegistry(ThrusterTypes.catalog());
        propulsion = new PropulsionSystem(registry);
        registry.addListener(propulsion);
        world.lifecycle().addLifecycleListener(propulsion);
        propulsion.useExternalWrenches((handle, tick) -> stub.get());
    }

    @Test
    @DisplayName("published = achieved + external when both are fresh")
    void publishesAchievedPlusExternal() {
        addThruster(new BlockCell(5, 6, 8));
        addThruster(new BlockCell(10, 6, 8));
        TickStamp tick = world.tick();
        propulsion.bindActiveShips(world.directory(), world.state());
        new PropulsionCommands(propulsion, registry)
                .requestAcceleration(PropulsionCommandOrigin.SERVER, ship, forward()).orElseThrow();
        propulsion.solve(world.directory(), tick);
        stub.set(Optional.of(new ExternalWrenchSource.ExternalWrench(ship, tick, EXTERNAL)));
        propulsion.publish(physics, world.directory(), tick);

        Wrench achieved = propulsion.solutionOf(key).orElseThrow().allocation().achieved();
        assertTrue(achieved.forceNewtons().z() > 0.0, "the thrusters must contribute: " + achieved);
        ActuatorFrame frame = physics.last().orElseThrow();
        assertEquals(achieved.plus(EXTERNAL), frame.wrench());
        assertEquals(Optional.of(EXTERNAL), propulsion.lastPublishedExternal(key));
    }

    @Test
    @DisplayName("an external wrench stamped for an earlier tick is not published")
    void staleTickIsDropped() {
        TickStamp tick = world.tick();
        propulsion.bindActiveShips(world.directory(), world.state());
        propulsion.solve(world.directory(), tick);
        TickStamp earlier = new TickStamp(tick.tick() - 1);
        stub.set(Optional.of(new ExternalWrenchSource.ExternalWrench(ship, earlier, EXTERNAL)));
        propulsion.publish(physics, world.directory(), tick);
        assertEquals(Wrench.ZERO, physics.last().orElseThrow().wrench());
        assertTrue(propulsion.lastPublishedExternal(key).isEmpty());
    }

    @Test
    @DisplayName("an external wrench computed against another incarnation is not published")
    void staleIncarnationIsDropped() {
        TickStamp tick = world.tick();
        world.suspend(key);
        world.reload(key);
        ShipHandle current = world.handleOf(key);
        assertTrue(current.supersedes(ship));
        propulsion.bindActiveShips(world.directory(), world.state());
        propulsion.solve(world.directory(), tick);
        stub.set(Optional.of(new ExternalWrenchSource.ExternalWrench(ship, tick, EXTERNAL)));
        propulsion.publish(physics, world.directory(), tick);
        ActuatorFrame frame = physics.last().orElseThrow();
        assertEquals(current, frame.ship());
        assertEquals(Wrench.ZERO, frame.wrench(), "a force solved for the old incarnation leaked into the new one");
    }

    @Test
    @DisplayName("a ship with no solve this tick still publishes a fresh external wrench alone")
    void externalAloneWhenNoSolve() {
        TickStamp tick = world.tick();
        stub.set(Optional.of(new ExternalWrenchSource.ExternalWrench(ship, tick, EXTERNAL)));
        propulsion.publish(physics, world.directory(), tick);
        assertEquals(EXTERNAL, physics.last().orElseThrow().wrench());
    }

    @Test
    @DisplayName("the tractor ledger sums its links on a ship, stamps them, and forgets a cleared link")
    void ledgerSumsAndClears() {
        TractorWrenchLedger ledger = new TractorWrenchLedger();
        propulsion.useExternalWrenches(ledger);
        TickStamp tick = world.tick();
        Wrench first = new Wrench(new ModelVector(100, 0, 0), new ModelVector(0, 5, 0));
        Wrench second = new Wrench(new ModelVector(-30, 20, 0), new ModelVector(1, 0, 0));
        ledger.put(1L, ship, tick, first);
        ledger.put(2L, ship, tick, second);
        propulsion.publish(physics, world.directory(), tick);
        assertEquals(first.plus(second), physics.last().orElseThrow().wrench(), "several beams' forces add");

        ledger.clearLink(1L);
        propulsion.publish(physics, world.directory(), tick);
        assertEquals(second, physics.last().orElseThrow().wrench());

        // A link that did not solve this tick leaves only an old entry, which the publisher discards.
        world.advanceTick();
        propulsion.publish(physics, world.directory(), world.tick());
        assertEquals(Wrench.ZERO, physics.last().orElseThrow().wrench());
    }

    private static AccelerationRequest forward() {
        return new AccelerationRequest(new ModelVector(0, 0, 1), ModelVector.ZERO);
    }

    private void addThruster(BlockCell cell) {
        registry.register(key, ThrusterTypes.MANEUVERING_THRUSTER,
                new ComponentPlacement(cell, new ModelVector(0, 0, 1)),
                new ComponentHealth(100, 100), ComponentOperatingState.OPERATIONAL,
                Optional.of(new ThrusterExtension(ThrusterTypes.MANEUVERING_THRUSTER, 2_000_000.0,
                        ActuatorControlState.ENABLED, 1.0, 0.0, Optional.empty())),
                ComponentCause.FIXTURE, world.tick());
    }
}
