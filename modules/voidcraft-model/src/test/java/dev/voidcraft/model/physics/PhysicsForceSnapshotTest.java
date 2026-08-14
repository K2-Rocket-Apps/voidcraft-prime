package dev.voidcraft.model.physics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PhysicsForceSnapshotTest {

    private static final ShipHandle SHIP = new ShipHandle(new ShipKey(1), ShipEpoch.INITIAL);
    private static final InertiaTensor TENSOR = InertiaTensor.rowMajor(2, 0, 0, 0, 3, 0, 0, 0, 4);

    @Test
    @DisplayName("a non-positive mass is refused")
    void massMustBePositive() {
        assertThrows(IllegalArgumentException.class, () -> snapshot(0.0, 0.0167));
        assertThrows(IllegalArgumentException.class, () -> snapshot(-1.0, 0.0167));
    }

    @Test
    @DisplayName("a non-finite delta is refused rather than stored as a cadence measurement")
    void deltaMustBeFinite() {
        assertThrows(IllegalArgumentException.class, () -> snapshot(1000.0, Double.NaN));
    }

    @Test
    @DisplayName("the snapshot carries both centres of mass so a disagreement is observable")
    void bothCentresArePresent() {
        PhysicsForceSnapshot snap = new PhysicsForceSnapshot(
                SHIP, 1000.0, new ModelPoint(8, 8, 8), new ModelPoint(8.1, 8, 8),
                ModelPoint.ORIGIN, TENSOR, false, 0.0167, 12L);
        assertEquals(8.0, snap.centreOfMassInModel().x());
        assertEquals(8.1, snap.experimentalCentreOfMassInModel().x());
        assertTrue(snap.bodyOriginInModel().equals(ModelPoint.ORIGIN));
        assertEquals(9.0, snap.momentOfInertia().trace());
    }

    private static PhysicsForceSnapshot snapshot(double mass, double delta) {
        return new PhysicsForceSnapshot(
                SHIP, mass, ModelPoint.ORIGIN, ModelPoint.ORIGIN, ModelPoint.ORIGIN,
                TENSOR, false, delta, 0L);
    }
}
