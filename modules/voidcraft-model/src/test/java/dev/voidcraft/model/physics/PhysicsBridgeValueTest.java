package dev.voidcraft.model.physics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.lang.reflect.RecordComponent;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.Deque;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PhysicsBridgeValueTest {

    private static final ShipHandle SHIP = new ShipHandle(new ShipKey(5), ShipEpoch.INITIAL);
    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");

    /** The tensor of a uniform one-metre cube of 6 kg: 1 kg·m² on each diagonal. */
    private static final InertiaTensor UNIT_CUBE_TENSOR =
            new InertiaTensor(1.0, 0, 0, 0, 1.0, 0, 0, 0, 1.0);

    private static ShipKinematics kinematics(long physTickIndex) {
        return new ShipKinematics(
                SHIP,
                new ShipFrame(OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0),
                new MassProperties(1000.0, ModelPoint.ORIGIN),
                UNIT_CUBE_TENSOR,
                WorldVector.ZERO,
                WorldVector.ZERO,
                new TickStamp(100),
                physTickIndex);
    }

    @Test
    @DisplayName("an actuator frame is one net wrench, so its size cannot grow with the actuator count")
    void frameIsOneWrench() {
        ActuatorFrame frame = new ActuatorFrame(
                SHIP,
                1L,
                new TickStamp(100),
                new ActuatorGeneration(3),
                new Wrench(new ModelVector(0, 5000, 0), ModelVector.ZERO));
        assertEquals(5000.0, frame.wrench().forceNewtons().y());
        assertEquals(0.0, frame.wrench().torqueNewtonMetres().length());
    }

    @Test
    @DisplayName("a frame version must be positive, so a missing version cannot masquerade as the first")
    void frameVersionPositive() {
        assertThrows(IllegalArgumentException.class, () -> new ActuatorFrame(
                SHIP, 0L, new TickStamp(1), ActuatorGeneration.INITIAL, Wrench.ZERO));
    }

    @Test
    @DisplayName("a non-finite force is refused before it can reach a physics backend")
    void nonFiniteForceRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new Wrench(new ModelVector(Double.NaN, 0, 0), ModelVector.ZERO));
    }

    @Test
    @DisplayName("an actuator generation only moves forward")
    void generationMovesForward() {
        assertEquals(1L, ActuatorGeneration.INITIAL.value());
        assertTrue(ActuatorGeneration.INITIAL.next().isAfter(ActuatorGeneration.INITIAL));
        assertThrows(IllegalArgumentException.class, () -> new ActuatorGeneration(0));
    }

    @Test
    @DisplayName("a result frame echoes the handle, version, and generation the command frame carried")
    void resultEchoesCommandIdentity() {
        PhysicsResultFrame result = new PhysicsResultFrame(
                SHIP, 7L, new ActuatorGeneration(3), kinematics(900));
        assertEquals(SHIP, result.ship());
        assertEquals(7L, result.frameVersion());
        assertEquals(3L, result.generation().value());
        assertEquals(900L, result.physTickIndex());
    }

    @Test
    @DisplayName("a result frame whose kinematics name another ship is refused")
    void resultShipMustMatchKinematics() {
        ShipHandle other = new ShipHandle(new ShipKey(6), ShipEpoch.INITIAL);
        assertThrows(IllegalArgumentException.class,
                () -> new PhysicsResultFrame(other, 1L, ActuatorGeneration.INITIAL, kinematics(1)));
    }

    @Test
    @DisplayName("the seven ADR-0002 result rejection rules are all present and numbered")
    void rejectionRulesMatchAdr0002() {
        assertEquals(7, PhysicsResultRejection.values().length);
        assertEquals(
                Set.of("R1", "R2", "R3", "R4", "R5", "R6", "R7"),
                Stream.of(PhysicsResultRejection.values())
                        .map(PhysicsResultRejection::ruleId)
                        .collect(Collectors.toUnmodifiableSet()));
        assertEquals("R3", PhysicsResultRejection.EPOCH_MISMATCH.ruleId());
        assertEquals("R7", PhysicsResultRejection.NON_FINITE_VALUE.ruleId());
        assertEquals(
                EnumSet.of(
                        PhysicsResultRejection.SERVER_QUIESCING,
                        PhysicsResultRejection.SHIP_NOT_ACTIVE,
                        PhysicsResultRejection.EPOCH_MISMATCH,
                        PhysicsResultRejection.OUT_OF_ORDER,
                        PhysicsResultRejection.IMPLAUSIBLE_TICK_INDEX,
                        PhysicsResultRejection.ACTUATOR_GENERATION_STALE,
                        PhysicsResultRejection.NON_FINITE_VALUE),
                EnumSet.allOf(PhysicsResultRejection.class));
    }

    /**
     * Every type reachable from a cross-thread payload, discovered rather than listed.
     *
     * <p>ADR-0002's immutability gate refuses a mutable collection, an array, an arbitrary object,
     * and — importantly — a {@code Collections.unmodifiable*} <i>view</i>, because that is a
     * read-only window onto a collection the sender still owns. Checking the two outermost records
     * by hand would miss a collection three components down, so the closure is walked.
     */
    private static Set<Class<?>> bridgePayloadClosure() {
        Set<Class<?>> seen = new LinkedHashSet<>();
        Deque<Class<?>> queue = new ArrayDeque<>(List.of(ActuatorFrame.class, PhysicsResultFrame.class));
        while (!queue.isEmpty()) {
            Class<?> type = queue.removeFirst();
            if (type.isPrimitive() || !seen.add(type)) {
                continue;
            }
            if (type.isRecord()) {
                for (RecordComponent component : type.getRecordComponents()) {
                    queue.add(component.getType());
                }
            }
        }
        return seen;
    }

    @Test
    @DisplayName("every value crossing the bridge is a record, an enum, or a primitive wrapper")
    void bridgePayloadsAreImmutableShapes() {
        assertTrue(bridgePayloadClosure().contains(ActuatorFrame.Control.class), "the closure must reach the helm");
        for (Class<?> type : bridgePayloadClosure()) {
            boolean acceptable = type.isRecord() || type.isEnum() || type.isPrimitive()
                    || type == String.class || Number.class.isAssignableFrom(type)
                    || type == Boolean.class || type == Character.class;
            assertTrue(acceptable,
                    type.getName() + " crosses the thread boundary but is neither a record, an enum,"
                            + " nor a primitive-like value");
        }
        assertTrue(bridgePayloadClosure().contains(ShipKinematics.class), "the closure must reach the snapshot");
        assertTrue(bridgePayloadClosure().contains(ShipFrame.class), "the closure must reach the frame");
    }

    @Test
    @DisplayName("no bridge payload holds a collection or an array anywhere in its component graph")
    void bridgePayloadsHoldNoCollections() {
        List<String> offenders = bridgePayloadClosure().stream()
                .filter(type -> type.isArray()
                        || Collection.class.isAssignableFrom(type)
                        || Map.class.isAssignableFrom(type)
                        || Iterable.class.isAssignableFrom(type))
                .map(Class::getName)
                .toList();
        assertEquals(List.of(), offenders,
                "a collection crossing the bridge is what ADR-0002's immutability gate exists to refuse");
    }

    @Test
    @DisplayName("a tick stamp is non-negative and comparable")
    void tickStamps() {
        assertThrows(IllegalArgumentException.class, () -> new TickStamp(-1));
        assertTrue(new TickStamp(11).isAfter(new TickStamp(10)));
        assertTrue(!new TickStamp(10).isAfter(new TickStamp(10)));
        assertTrue(!new TickStamp(10).isAfter(new TickStamp(11)));
        assertEquals(new TickStamp(11), new TickStamp(10).next());
    }
}
