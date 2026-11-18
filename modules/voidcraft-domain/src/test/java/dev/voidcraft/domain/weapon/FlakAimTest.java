package dev.voidcraft.domain.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.space.ModelVector;
import org.junit.jupiter.api.Test;

class FlakAimTest {

    private static final ModelVector UP = new ModelVector(0, 1, 0);

    private static double degrees(ModelVector a, ModelVector b) {
        return Math.toDegrees(Math.acos(a.dot(b) / (a.length() * b.length())));
    }

    @Test
    void aLineInsideTheArcIsKept() {
        ModelVector line = new ModelVector(3, 10, 0);
        ModelVector aimed = FlakAim.clamp(line, UP, 70);
        assertEquals(0.0, degrees(aimed, line), 1e-9);
        assertEquals(1.0, aimed.length(), 1e-9);
    }

    @Test
    void aLineOutsideTheArcIsTurnedToTheNearestEdgeInItsOwnPlane() {
        ModelVector line = new ModelVector(10, 1, 0);
        ModelVector aimed = FlakAim.clamp(line, UP, 55);
        assertEquals(55.0, degrees(aimed, UP), 1e-9);
        assertEquals(0.0, aimed.z(), 1e-12, "it stays in the plane of the facing and the line");
        assertEquals(1.0, aimed.length(), 1e-9);
        assertEquals(true, aimed.x() > 0, "it leans toward the target, not away");
    }

    @Test
    void aDegenerateOrBackwardLineFiresAlongTheFacing() {
        assertEquals(UP, FlakAim.clamp(ModelVector.ZERO, UP, 70));
        assertEquals(UP, FlakAim.clamp(new ModelVector(0, -5, 0), UP, 70));
    }
}
