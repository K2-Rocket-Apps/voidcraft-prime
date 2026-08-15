package dev.voidcraft.application.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.helm.PhysicsResultIngestor;
import dev.voidcraft.domain.propulsion.PropulsionCommands;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.ship.PhysicsDrainSummary;
import dev.voidcraft.domain.ship.PhysicsResultConsumer;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipPhysicsPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.physics.PhysicsResultFrame;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** P1 records a sample only when a frame was accepted; a fence clears the watermark. */
class FlightTickDriverTest {

    @Test
    @DisplayName("an empty drain does not republish the last kinematics sample")
    void emptyDrainDoesNotRerecord() {
        ComponentRegistry registry = new ComponentRegistry(ThrusterTypes.catalog());
        PropulsionSystem propulsion = new PropulsionSystem(registry);
        HelmSystem helm = new HelmSystem(propulsion, new PropulsionCommands(propulsion, registry));
        PhysicsResultIngestor ingest = new PhysicsResultIngestor(propulsion);
        FlightTickDriver driver = new FlightTickDriver(helm, propulsion, ingest);
        ShipHandle ship = new ShipHandle(new ShipKey(1), ShipEpoch.INITIAL);
        StubDirectory directory = new StubDirectory(ship);
        QueuingPhysics physics = new QueuingPhysics();
        helm.bindActiveShips(directory, new StubState(ship));
        propulsion.bindActiveShips(directory, new StubState(ship));

        physics.enqueue(frame(ship, 4L));
        assertEquals(1, driver.ingestPhysics(directory, physics).delivered());
        long first = helm.lastSample(ship.ship()).orElseThrow().sequence();

        assertEquals(0, driver.ingestPhysics(directory, physics).delivered());
        assertEquals(first, helm.lastSample(ship.ship()).orElseThrow().sequence());
    }

    @Test
    @DisplayName("a lifecycle fence clears the ingest watermark")
    void fenceClearsWatermark() {
        ComponentRegistry registry = new ComponentRegistry(ThrusterTypes.catalog());
        PropulsionSystem propulsion = new PropulsionSystem(registry);
        HelmSystem helm = new HelmSystem(propulsion, new PropulsionCommands(propulsion, registry));
        PhysicsResultIngestor ingest = new PhysicsResultIngestor(propulsion);
        FlightTickDriver driver = new FlightTickDriver(helm, propulsion, ingest);
        ShipHandle ship = new ShipHandle(new ShipKey(1), ShipEpoch.INITIAL);
        StubDirectory directory = new StubDirectory(ship);
        QueuingPhysics physics = new QueuingPhysics();
        propulsion.bindActiveShips(directory, new StubState(ship));
        physics.enqueue(frame(ship, 9L));
        driver.ingestPhysics(directory, physics);
        assertTrue(ingest.lastAccepted(ship.ship()).isPresent());

        ShipHandle successor = new ShipHandle(ship.ship(), ship.epoch().next());
        driver.onLifecycleTransition(new ShipLifecycleTransition(
                ship, successor, ShipLifecycleState.ACTIVE, ShipLifecycleState.QUIESCING,
                LifecycleReason.ABSENT_FROM_LOADED_SET, new TickStamp(2)));
        assertTrue(ingest.lastAccepted(ship.ship()).isEmpty());
    }

    private static PhysicsResultFrame frame(ShipHandle ship, long physTick) {
        return new PhysicsResultFrame(ship, 1L, ActuatorGeneration.INITIAL, kinematics(ship, physTick));
    }

    private static ShipKinematics kinematics(ShipHandle ship, long physTick) {
        return new ShipKinematics(
                ship,
                new ShipFrame(
                        new DimensionKey("minecraft", "overworld"),
                        new ModelPoint(8, 8, 8),
                        new WorldPoint(0, 64, 0),
                        Rotation.IDENTITY,
                        1.0),
                new MassProperties(1000.0, new ModelPoint(8, 8, 8)),
                new InertiaTensor(1000, 0, 0, 0, 1000, 0, 0, 0, 1000),
                WorldVector.ZERO,
                WorldVector.ZERO,
                new TickStamp(1),
                physTick);
    }

    private static final class StubState implements ShipStatePort {
        private final ShipHandle ship;

        private StubState(ShipHandle ship) {
            this.ship = ship;
        }

        @Override
        public ShipResult<ShipFrame> frameOf(ShipHandle handle) {
            return ShipResult.of(kinematics(ship, 1L).frame());
        }

        @Override
        public ShipResult<ShipKinematics> kinematicsOf(ShipHandle handle) {
            return ShipResult.of(kinematics(handle.equals(ship) ? ship : handle, 1L));
        }
    }

    private static final class StubDirectory implements ShipDirectory {
        private final ShipHandle ship;

        private StubDirectory(ShipHandle ship) {
            this.ship = ship;
        }

        @Override
        public ShipResult<ShipHandle> resolve(ShipKey key) {
            return key.equals(ship.ship())
                    ? ShipResult.of(ship)
                    : ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_UNKNOWN));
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

    private static final class QueuingPhysics implements ShipPhysicsPort {
        private final Deque<PhysicsResultFrame> frames = new ArrayDeque<>();

        private void enqueue(PhysicsResultFrame frame) {
            frames.add(frame);
        }

        @Override
        public void publish(ActuatorFrame frame) {
        }

        @Override
        public PhysicsDrainSummary drainResults(ShipHandle ship, PhysicsResultConsumer consumer) {
            int delivered = 0;
            while (!frames.isEmpty()) {
                consumer.accept(frames.removeFirst());
                delivered++;
            }
            return new PhysicsDrainSummary(delivered, 0);
        }
    }
}
