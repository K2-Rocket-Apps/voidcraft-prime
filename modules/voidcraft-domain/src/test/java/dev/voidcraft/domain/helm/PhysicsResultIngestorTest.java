package dev.voidcraft.domain.helm;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.propulsion.PropulsionSystem;
import dev.voidcraft.domain.propulsion.ThrusterExtension;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.ship.PhysicsDrainSummary;
import dev.voidcraft.domain.ship.PhysicsResultConsumer;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipPhysicsPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.physics.PhysicsResultFrame;
import dev.voidcraft.model.physics.PhysicsResultRejection;
import dev.voidcraft.model.propulsion.ActuatorControlState;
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
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** P1 ingest meters R4–R6 and never presents a stale-generation frame. */
class PhysicsResultIngestorTest {

    private final ComponentRegistry registry = new ComponentRegistry(ThrusterTypes.catalog());
    private final PropulsionSystem propulsion = new PropulsionSystem(registry);
    private final PhysicsResultIngestor ingest = new PhysicsResultIngestor(propulsion);
    private final ShipHandle ship = new ShipHandle(new ShipKey(1), ShipEpoch.INITIAL);
    private final StubDirectory directory = new StubDirectory(ship);
    private final StubState state = new StubState(ship);
    private final QueuingPhysics physics = new QueuingPhysics();

    PhysicsResultIngestorTest() {
        registry.addListener(propulsion);
        propulsion.bindActiveShips(directory, state);
    }

    private PhysicsResultFrame frame(long physTick, ActuatorGeneration generation) {
        return new PhysicsResultFrame(ship, 1L, generation, kinematics(physTick));
    }

    private ShipKinematics kinematics(long physTick) {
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

    @Test
    @DisplayName("destroying an actuator advances generation so an old frame is R6")
    void staleGenerationIsR6() {
        ComponentRecord thruster = registry.register(
                ship.ship(),
                ThrusterTypes.MANEUVERING_THRUSTER,
                new ComponentPlacement(new BlockCell(6, 8, 8), new ModelVector(0, 0, 1)),
                new ComponentHealth(100, 100),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new ThrusterExtension(
                        ThrusterTypes.MANEUVERING_THRUSTER, 100.0,
                        ActuatorControlState.ENABLED, 1.0, 0.0, Optional.empty())),
                ComponentCause.EXPLICIT_MUTATION,
                new TickStamp(1)).orElseThrow();
        assertTrue(propulsion.generationOf(ship.ship()).isAfter(ActuatorGeneration.INITIAL),
                "registering an actuator advances generation before any solve");
        propulsion.bindActiveShips(directory, state);
        propulsion.solveOne(ship, new TickStamp(2)).orElseThrow();
        ActuatorGeneration first = propulsion.generationOf(ship.ship());

        registry.update(
                thruster.key(),
                ship.ship(),
                thruster.revision(),
                new ComponentHealth(0, 100),
                ComponentOperatingState.DESTROYED,
                thruster.extension(),
                ComponentCause.EXPLICIT_MUTATION,
                new TickStamp(3));
        assertTrue(propulsion.generationOf(ship.ship()).isAfter(first),
                "generation must advance at the feasibility event, before P6");

        physics.enqueue(frame(20, first));
        var summary = ingest.ingest(ship, directory, physics);
        assertEquals(1, summary.rejected(PhysicsResultRejection.ACTUATOR_GENERATION_STALE));
        assertEquals(0, summary.delivered());
        assertTrue(ingest.lastAccepted(ship.ship()).isEmpty());
    }

    @Test
    @DisplayName("an older phys-tick is R4; a far-forward tick is R5; quiesce is R1")
    void orderingCeilingAndQuiesce() {
        physics.enqueue(frame(10, ActuatorGeneration.INITIAL));
        assertEquals(1, ingest.ingest(ship, directory, physics).delivered());
        physics.enqueue(frame(9, ActuatorGeneration.INITIAL));
        assertEquals(1, ingest.ingest(ship, directory, physics)
                .rejected(PhysicsResultRejection.OUT_OF_ORDER));
        physics.enqueue(frame(
                PhysicsResultIngestor.MAX_PLAUSIBLE_PHYS_TICK_INDEX, ActuatorGeneration.INITIAL));
        assertEquals(1, ingest.ingest(ship, directory, physics)
                .rejected(PhysicsResultRejection.IMPLAUSIBLE_TICK_INDEX));
        ingest.beginQuiesce();
        physics.enqueue(frame(12, ActuatorGeneration.INITIAL));
        assertEquals(1, ingest.ingest(ship, directory, physics)
                .rejected(PhysicsResultRejection.SERVER_QUIESCING));
    }

    @Test
    @DisplayName("R4/R5 pin the Issue #2 literal jump and ceiling constants")
    void jumpAndCeilingAreLiterals() {
        assertEquals(4096L, PhysicsResultIngestor.MAX_PHYS_TICK_JUMP);
        assertEquals(1L << 40, PhysicsResultIngestor.MAX_PLAUSIBLE_PHYS_TICK_INDEX);
        PhysicsResultIngestor justOverJump = new PhysicsResultIngestor(propulsion);
        physics.enqueue(frame(10, ActuatorGeneration.INITIAL));
        assertEquals(1, justOverJump.ingest(ship, directory, physics).delivered());
        physics.enqueue(frame(10 + 4097L, ActuatorGeneration.INITIAL));
        assertEquals(1, justOverJump.ingest(ship, directory, physics)
                .rejected(PhysicsResultRejection.IMPLAUSIBLE_TICK_INDEX));
        physics.enqueue(frame(10, ActuatorGeneration.INITIAL));
        assertEquals(1, ingest.ingest(ship, directory, physics).delivered());
        physics.enqueue(frame(10 + 4096L, ActuatorGeneration.INITIAL));
        assertEquals(1, ingest.ingest(ship, directory, physics).delivered());
        physics.enqueue(frame(10 + 4096L + 4097L, ActuatorGeneration.INITIAL));
        assertEquals(1, ingest.ingest(ship, directory, physics)
                .rejected(PhysicsResultRejection.IMPLAUSIBLE_TICK_INDEX));
        PhysicsResultIngestor fresh = new PhysicsResultIngestor(propulsion);
        physics.enqueue(frame((1L << 40) - 1L, ActuatorGeneration.INITIAL));
        assertEquals(1, fresh.ingest(ship, directory, physics).delivered());
        physics.enqueue(frame(1L << 40, ActuatorGeneration.INITIAL));
        assertEquals(1, fresh.ingest(ship, directory, physics)
                .rejected(PhysicsResultRejection.IMPLAUSIBLE_TICK_INDEX));
    }

    @Test
    @DisplayName("eight strictly increasing out-of-order rejects reset a poisoned watermark")
    void outOfOrderRunResetsWatermark() {
        physics.enqueue(frame(100, ActuatorGeneration.INITIAL));
        assertEquals(1, ingest.ingest(ship, directory, physics).delivered());
        for (long physTick = 20L; physTick <= 27L; physTick++) {
            physics.enqueue(frame(physTick, ActuatorGeneration.INITIAL));
            assertEquals(1, ingest.ingest(ship, directory, physics)
                    .rejected(PhysicsResultRejection.OUT_OF_ORDER));
        }
        physics.enqueue(frame(28, ActuatorGeneration.INITIAL));
        assertEquals(1, ingest.ingest(ship, directory, physics).delivered());
        assertEquals(28L, ingest.lastAccepted(ship.ship()).orElseThrow().physTickIndex());
    }

    @Test
    @DisplayName("a non-ACTIVE ship is R2; a superseded epoch is R3")
    void inactiveAndEpochMismatch() {
        directory.state = ShipLifecycleState.QUIESCING;
        physics.enqueue(frame(3, ActuatorGeneration.INITIAL));
        assertEquals(1, ingest.ingest(ship, directory, physics)
                .rejected(PhysicsResultRejection.SHIP_NOT_ACTIVE));
        directory.state = ShipLifecycleState.ACTIVE;
        ShipHandle successor = new ShipHandle(ship.ship(), ship.epoch().next());
        physics.enqueue(new PhysicsResultFrame(successor, 1L, ActuatorGeneration.INITIAL,
                kinematicsFor(successor, 4L)));
        assertEquals(1, ingest.ingest(ship, directory, physics)
                .rejected(PhysicsResultRejection.EPOCH_MISMATCH));
    }

    private ShipKinematics kinematicsFor(ShipHandle handle, long physTick) {
        return new ShipKinematics(
                handle,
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
            return ShipResult.of(new ShipFrame(
                    new DimensionKey("minecraft", "overworld"),
                    new ModelPoint(8, 8, 8),
                    new WorldPoint(0, 64, 0),
                    Rotation.IDENTITY,
                    1.0));
        }

        @Override
        public ShipResult<ShipKinematics> kinematicsOf(ShipHandle handle) {
            return ShipResult.of(new ShipKinematics(
                    handle.equals(ship) ? ship : handle,
                    frameOf(handle).orElseThrow(),
                    new MassProperties(1000.0, new ModelPoint(8, 8, 8)),
                    new InertiaTensor(1000, 0, 0, 0, 1000, 0, 0, 0, 1000),
                    WorldVector.ZERO,
                    WorldVector.ZERO,
                    new TickStamp(1),
                    1L));
        }
    }

    private static final class StubDirectory implements ShipDirectory {
        private final ShipHandle ship;
        private ShipLifecycleState state = ShipLifecycleState.ACTIVE;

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
            return ShipResult.of(state);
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
