package dev.voidcraft.model.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ShipIdentityTest {

    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");

    /** The tensor of a uniform one-metre cube of 6 kg: 1 kg·m² on each diagonal. */
    private static final InertiaTensor UNIT_CUBE_TENSOR =
            new InertiaTensor(1.0, 0, 0, 0, 1.0, 0, 0, 0, 1.0);

    private static ShipFrame frame() {
        return new ShipFrame(OVERWORLD, ModelPoint.ORIGIN, WorldPoint.ORIGIN, Rotation.IDENTITY, 1.0);
    }

    @Test
    @DisplayName("a ship key is a Voidcraft identity, not a runtime index, so zero is refused")
    void keyRejectsZero() {
        assertThrows(IllegalArgumentException.class, () -> new ShipKey(0));
        assertThrows(IllegalArgumentException.class, () -> new ShipKey(-1));
    }

    @Test
    @DisplayName("an epoch starts at one and only ever moves forward")
    void epochMovesForward() {
        ShipEpoch first = ShipEpoch.INITIAL;
        assertEquals(1L, first.value());
        assertTrue(first.next().isAfter(first));
        assertFalse(first.isAfter(first.next()));
        assertFalse(first.isAfter(first));
        assertThrows(IllegalArgumentException.class, () -> new ShipEpoch(0));
    }

    @Test
    @DisplayName("a handle names one incarnation, so the same key at two epochs is two handles")
    void handleIsPerIncarnation() {
        ShipKey key = new ShipKey(7);
        ShipHandle first = new ShipHandle(key, ShipEpoch.INITIAL);
        ShipHandle second = new ShipHandle(key, ShipEpoch.INITIAL.next());
        assertNotEquals(first, second);
        assertEquals(first.ship(), second.ship());
        assertTrue(second.supersedes(first));
        assertFalse(first.supersedes(second));
    }

    @Test
    @DisplayName("a handle never supersedes a handle for a different ship")
    void supersessionIsPerShip() {
        ShipHandle a = new ShipHandle(new ShipKey(1), ShipEpoch.INITIAL.next());
        ShipHandle b = new ShipHandle(new ShipKey(2), ShipEpoch.INITIAL);
        assertFalse(a.supersedes(b));
        assertFalse(b.supersedes(a));
    }

    @Test
    @DisplayName("mass properties refuse a non-positive or non-finite mass")
    void massValidated() {
        assertThrows(IllegalArgumentException.class, () -> new MassProperties(0.0, ModelPoint.ORIGIN));
        assertThrows(IllegalArgumentException.class, () -> new MassProperties(-1.0, ModelPoint.ORIGIN));
        assertThrows(IllegalArgumentException.class,
                () -> new MassProperties(Double.POSITIVE_INFINITY, ModelPoint.ORIGIN));
    }

    @Test
    @DisplayName("a kinematic snapshot carries the handle it was taken for")
    void kinematicsCarryHandle() {
        ShipHandle handle = new ShipHandle(new ShipKey(3), ShipEpoch.INITIAL);
        ShipKinematics kinematics = new ShipKinematics(
                handle,
                frame(),
                new MassProperties(122_500.0, new ModelPoint(3.5, 0.5, 3.5)),
                UNIT_CUBE_TENSOR,
                WorldVector.ZERO,
                WorldVector.ZERO,
                new TickStamp(700),
                42L);
        assertEquals(handle, kinematics.ship());
        assertEquals(42L, kinematics.physTickIndex());
        assertEquals(OVERWORLD, kinematics.frame().dimension());
    }

    @Test
    @DisplayName("a snapshot carries a server tick as well as the backend's own counter")
    void kinematicsCarryBothClocks() {
        ShipKinematics kinematics = new ShipKinematics(
                new ShipHandle(new ShipKey(3), ShipEpoch.INITIAL),
                frame(),
                new MassProperties(1.0, ModelPoint.ORIGIN),
                UNIT_CUBE_TENSOR,
                WorldVector.ZERO,
                WorldVector.ZERO,
                new TickStamp(700),
                42L);
        assertEquals(new TickStamp(700), kinematics.sourceTick());
        assertEquals(42L, kinematics.physTickIndex());
        assertNotEquals(kinematics.sourceTick().tick(), kinematics.physTickIndex(),
                "the two clocks are different clocks; a consumer asking how old this is wants the"
                        + " server tick, and the rejection rules want the backend's counter");
    }

    @Test
    @DisplayName("a snapshot without a server tick cannot be constructed")
    void kinematicsRequireASourceTick() {
        assertThrows(NullPointerException.class, () -> new ShipKinematics(
                new ShipHandle(new ShipKey(3), ShipEpoch.INITIAL),
                frame(),
                new MassProperties(1.0, ModelPoint.ORIGIN),
                UNIT_CUBE_TENSOR,
                WorldVector.ZERO,
                WorldVector.ZERO,
                null,
                1L));
    }

    @Test
    @DisplayName("a kinematic snapshot refuses a negative physics tick index")
    void kinematicsRejectNegativeIndex() {
        assertThrows(IllegalArgumentException.class, () -> new ShipKinematics(
                new ShipHandle(new ShipKey(3), ShipEpoch.INITIAL),
                frame(),
                new MassProperties(1.0, ModelPoint.ORIGIN),
                UNIT_CUBE_TENSOR,
                WorldVector.ZERO,
                WorldVector.ZERO,
                new TickStamp(1),
                -1L));
    }
}
