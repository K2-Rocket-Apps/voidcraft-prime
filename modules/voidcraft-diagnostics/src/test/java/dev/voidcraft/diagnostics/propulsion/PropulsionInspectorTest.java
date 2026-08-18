package dev.voidcraft.diagnostics.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.propulsion.PropulsionCommandOrigin;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.ship.PhysicsDrainSummary;
import dev.voidcraft.domain.ship.PhysicsResultConsumer;
import dev.voidcraft.domain.ship.ShipPhysicsPort;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.propulsion.AccelerationRequest;
import dev.voidcraft.model.propulsion.ActuatorControlState;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.propulsion.AllocationOutcome;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The inspector explains a solution — including why a demand was unattainable — and is bounded. */
class PropulsionInspectorTest {

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");

    private final ComponentRegistry registry = new ComponentRegistry(ThrusterTypes.catalog());
    private final PropulsionSystem system = new PropulsionSystem(registry);
    private final PropulsionCommands commands = new PropulsionCommands(system, registry);
    private final ShipKey key = new ShipKey(1);
    private final ShipHandle ship = new ShipHandle(key, ShipEpoch.INITIAL);

    PropulsionInspectorTest() {
        registry.addListener(system);
    }

    @Test
    @DisplayName("an uninspectable ship is empty; a solved one explains itself")
    void inspectionExplainsTheSolution() {
        PropulsionInspector inspector = new PropulsionInspector(system);
        assertTrue(inspector.inspect(key).isEmpty(), "no solve has committed yet");

        TickStamp tick = new TickStamp(300);
        registry.register(
                key,
                ThrusterTypes.MANEUVERING_THRUSTER,
                new ComponentPlacement(new BlockCell(6, 8, 8), new ModelVector(0, 0, 1)),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new ThrusterExtension(
                        ThrusterTypes.MANEUVERING_THRUSTER, 100.0,
                        ActuatorControlState.ENABLED, 1.0, 0.0, Optional.empty())),
                ComponentCause.EXPLICIT_MUTATION,
                tick);
        registry.register(
                key,
                ThrusterTypes.MANEUVERING_THRUSTER,
                new ComponentPlacement(new BlockCell(10, 8, 8), new ModelVector(0, 0, 1)),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new ThrusterExtension(
                        ThrusterTypes.MANEUVERING_THRUSTER, 100.0,
                        ActuatorControlState.DISABLED, 1.0, 0.0, Optional.empty())),
                ComponentCause.EXPLICIT_MUTATION,
                tick);

        system.bindActiveShips(new StubDirectory(ship), new StubState());
        commands.requestAcceleration(PropulsionCommandOrigin.SERVER, ship, new AccelerationRequest(
                new ModelVector(0, 0, 1.0), ModelVector.ZERO)).orElseThrow();
        system.solveOne(ship, tick.next());

        PropulsionInspector.ShipInspection inspection = inspector.inspect(key).orElseThrow();
        assertEquals(AllocationOutcome.SATURATED, inspection.outcome(),
                "1000 kg × 1 m/s² needs 1000 N; one enabled 100 N thruster saturates");
        assertEquals(1, inspection.feasibleCount());
        assertEquals(1, inspection.excludedCount());
        assertEquals(1, inspection.saturatedCount());
        assertTrue(inspection.requested().startsWith("requested:F=(0.0,0.0,1000.0)"),
                inspection.requested());
        assertTrue(inspection.actuatorLines().get(0).contains("throttle=1.000"),
                inspection.actuatorLines().toString());
        assertEquals(1, inspection.exclusionLines().size());
        assertTrue(inspection.exclusionLines().get(0).endsWith("excluded=DISABLED"),
                inspection.exclusionLines().toString());

        // What P10 handed the port, which is a different claim from what P6 achieved. Nothing has
        // published yet, and the inspection has to say that rather than imply a zero wrench.
        assertEquals("published:none", inspection.published());
        system.publish(new ShipPhysicsPort() {
            @Override
            public void publish(ActuatorFrame frame) {
            }

            @Override
            public PhysicsDrainSummary drainResults(ShipHandle handle, PhysicsResultConsumer consumer) {
                return PhysicsDrainSummary.EMPTY;
            }
        }, new StubDirectory(ship), tick.next());
        PropulsionInspector.ShipInspection afterPublish = inspector.inspect(key).orElseThrow();
        assertTrue(afterPublish.published().startsWith("published:v1:"), afterPublish.published());
        assertTrue(afterPublish.published().contains("wrench:F=(0.0,0.0,100.0)"),
                "P10 must publish the wrench P6 achieved: " + afterPublish.published());
    }

    @Test
    @DisplayName("the per-actuator lines are capped while the counts stay whole")
    void inspectionIsBounded() {
        TickStamp tick = new TickStamp(300);
        for (int i = 0; i < 8; i++) {
            registry.register(
                    key,
                    ThrusterTypes.MANEUVERING_THRUSTER,
                    new ComponentPlacement(new BlockCell(i, 8, 8), new ModelVector(0, 0, 1)),
                    new ComponentHealth(100, 100),
                    ComponentOperatingState.OPERATIONAL,
                    Optional.of(new ThrusterExtension(
                            ThrusterTypes.MANEUVERING_THRUSTER, 100.0,
                            ActuatorControlState.ENABLED, 1.0, 0.0, Optional.empty())),
                    ComponentCause.EXPLICIT_MUTATION,
                    tick);
        }
        system.bindActiveShips(new StubDirectory(ship), new StubState());
        commands.requestAcceleration(PropulsionCommandOrigin.SERVER, ship, new AccelerationRequest(
                new ModelVector(0, 0, 0.1), ModelVector.ZERO)).orElseThrow();
        system.solveOne(ship, tick.next());

        PropulsionInspector capped = new PropulsionInspector(system, 3);
        PropulsionInspector.ShipInspection inspection = capped.inspect(key).orElseThrow();
        assertEquals(3, inspection.actuatorLines().size());
        assertEquals(8, inspection.feasibleCount(), "the count reports the whole set");
    }

    private final class StubState implements ShipStatePort {

        private ShipFrame frame() {
            return new ShipFrame(
                    OVERWORLD, new ModelPoint(8, 8, 8), new WorldPoint(0, 100, 0),
                    Rotation.IDENTITY, 1.0);
        }

        @Override
        public ShipResult<ShipFrame> frameOf(ShipHandle handle) {
            return ShipResult.of(frame());
        }

        @Override
        public ShipResult<ShipKinematics> kinematicsOf(ShipHandle handle) {
            return ShipResult.of(new ShipKinematics(
                    handle,
                    frame(),
                    new MassProperties(1000.0, new ModelPoint(6.5, 8.5, 8.5)),
                    new InertiaTensor(1000.0, 0, 0, 0, 1000.0, 0, 0, 0, 1000.0),
                    WorldVector.ZERO,
                    WorldVector.ZERO,
                    new TickStamp(299),
                    5L));
        }
    }

    private static final class StubDirectory implements ShipDirectory {

        private final ShipHandle ship;

        private StubDirectory(ShipHandle ship) {
            this.ship = ship;
        }

        @Override
        public ShipResult<ShipHandle> resolve(ShipKey key) {
            return ShipResult.of(ship);
        }

        @Override
        public ShipResult<ShipLifecycleState> stateOf(ShipKey key) {
            return ShipResult.of(ShipLifecycleState.ACTIVE);
        }

        @Override
        public Set<ShipHandle> activeShips() {
            return Set.of(ship);
        }
    }
}
