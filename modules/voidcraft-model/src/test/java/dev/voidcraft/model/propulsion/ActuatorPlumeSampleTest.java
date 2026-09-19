package dev.voidcraft.model.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ActuatorPlumeSampleTest {

    private static final ModelPoint NOZZLE = new ModelPoint(2.5, -1.5, 8.5);

    @Test
    @DisplayName("the factory normalises the thrust direction the caller supplies")
    void factoryNormalisesDirection() {
        ActuatorPlumeSample sample = ActuatorPlumeSample.of(
                NOZZLE, new ModelVector(0.0, 0.0, 4.0), ActuatorClass.MAIN_ENGINE, 0.5, false);

        assertEquals(1.0, sample.thrustDirection().length(), 1e-9);
        assertEquals(1.0, sample.thrustDirection().z(), 1e-9);
    }

    @Test
    @DisplayName("the plume points opposite the force the actuator puts on the hull")
    void exhaustIsOppositeThrust() {
        ActuatorPlumeSample sample = ActuatorPlumeSample.of(
                NOZZLE, new ModelVector(0.0, 0.0, 1.0), ActuatorClass.MAIN_ENGINE, 1.0, false);

        assertEquals(-1.0, sample.exhaustDirection().z(), 1e-9);
    }

    @Test
    @DisplayName("a direction with no length is refused rather than drawn in an unknown direction")
    void zeroDirectionIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> ActuatorPlumeSample.of(
                NOZZLE, ModelVector.ZERO, ActuatorClass.MAIN_ENGINE, 1.0, false));
    }

    @Test
    @DisplayName("a magnitude outside [0, 1] is refused: it is a fraction of the rated maximum")
    void magnitudeMustBeAFraction() {
        ModelVector direction = new ModelVector(1.0, 0.0, 0.0);
        assertThrows(IllegalArgumentException.class, () -> new ActuatorPlumeSample(
                NOZZLE, direction, ActuatorClass.MAIN_ENGINE, 1.5, false));
        assertThrows(IllegalArgumentException.class, () -> new ActuatorPlumeSample(
                NOZZLE, direction, ActuatorClass.MAIN_ENGINE, -0.1, false));
        assertThrows(IllegalArgumentException.class, () -> new ActuatorPlumeSample(
                NOZZLE, direction, ActuatorClass.MAIN_ENGINE, Double.NaN, false));
    }

    @Test
    @DisplayName("a direction that is not unit length is refused by the canonical constructor")
    void constructorRequiresUnitDirection() {
        assertThrows(IllegalArgumentException.class, () -> new ActuatorPlumeSample(
                NOZZLE, new ModelVector(0.0, 0.0, 2.0), ActuatorClass.MAIN_ENGINE, 0.5, false));
    }

    @Test
    @DisplayName("quantisation is stable: a value already on a step survives a round trip")
    void quantisationIsStable() {
        double once = ActuatorPlumeSample.quantize(0.37);
        assertEquals(once, ActuatorPlumeSample.quantize(once), 0.0);
        assertEquals(0.0, ActuatorPlumeSample.quantize(-3.0), 0.0);
        assertEquals(1.0, ActuatorPlumeSample.quantize(4.0), 0.0);
        assertEquals(0.0, ActuatorPlumeSample.quantize(Double.NaN), 0.0);
    }

    @Test
    @DisplayName("quantisation never exceeds one wire step of error")
    void quantisationStaysInsideOneStep() {
        for (int step = 0; step <= 1000; step++) {
            double magnitude = step / 1000.0;
            double quantized = ActuatorPlumeSample.quantize(magnitude);
            assertTrue(
                    Math.abs(quantized - magnitude) <= 1.0 / ActuatorPlumeSample.MAGNITUDE_STEPS,
                    "quantising " + magnitude + " moved it to " + quantized);
        }
    }

    @Test
    @DisplayName("an actuator below the visibility floor is not a plume and is not published")
    void belowFloorIsNotVisible() {
        ActuatorPlumeSample dark = ActuatorPlumeSample.of(
                NOZZLE, new ModelVector(1.0, 0.0, 0.0), ActuatorClass.MANEUVERING_THRUSTER,
                ActuatorPlumeSample.MIN_VISIBLE_MAGNITUDE / 2.0, false);
        ActuatorPlumeSample lit = ActuatorPlumeSample.of(
                NOZZLE, new ModelVector(1.0, 0.0, 0.0), ActuatorClass.MANEUVERING_THRUSTER,
                ActuatorPlumeSample.MIN_VISIBLE_MAGNITUDE, false);

        assertFalse(dark.visible());
        assertTrue(lit.visible());
    }

    @Test
    @DisplayName("the factory snaps a position to the wire's own resolution")
    void factorySnapsPosition() {
        ActuatorPlumeSample sample = ActuatorPlumeSample.of(
                new ModelPoint(2.03, -1.49, 8.6), new ModelVector(1.0, 0.0, 0.0),
                ActuatorClass.MAIN_ENGINE, 0.5, false);

        assertEquals(2.0, sample.position().x(), 0.0);
        assertEquals(-1.5, sample.position().y(), 0.0);
        assertEquals(8.5, sample.position().z(), 0.0);
    }

    @Test
    @DisplayName("snapping never moves a position by more than half a step")
    void snappingStaysInsideHalfAStep() {
        double half = ActuatorPlumeSample.POSITION_STEP_METRES / 2.0;
        for (int step = -200; step <= 200; step++) {
            ModelPoint raw = new ModelPoint(step * 0.037, step * -0.011, step * 0.113);
            ModelPoint snapped = ActuatorPlumeSample.quantizePosition(raw);
            assertTrue(Math.abs(snapped.x() - raw.x()) <= half + 1e-9);
            assertTrue(Math.abs(snapped.y() - raw.y()) <= half + 1e-9);
            assertTrue(Math.abs(snapped.z() - raw.z()) <= half + 1e-9);
        }
    }

    @Test
    @DisplayName("a position the wire cannot carry is refused rather than silently moved")
    void outOfRangePositionIsRefused() {
        ModelPoint tooFar = new ModelPoint(
                ActuatorPlumeSample.MAX_POSITION_METRES + 1.0, 0.0, 0.0);

        assertFalse(ActuatorPlumeSample.withinWireRange(tooFar));
        assertTrue(ActuatorPlumeSample.withinWireRange(new ModelPoint(0.0, 0.0, -8.0)));
        assertThrows(
                IllegalArgumentException.class,
                () -> ActuatorPlumeSample.quantizePosition(tooFar));
        assertThrows(IllegalArgumentException.class, () -> new ActuatorPlumeSample(
                tooFar, new ModelVector(1.0, 0.0, 0.0), ActuatorClass.MAIN_ENGINE, 0.5, false));
    }

    @Test
    @DisplayName("the factory quantises so a server and a client agree on the same value")
    void factoryQuantises() {
        ActuatorPlumeSample sample = ActuatorPlumeSample.of(
                NOZZLE, new ModelVector(1.0, 0.0, 0.0), ActuatorClass.MAIN_ENGINE, 0.123456789,
                true);

        assertEquals(ActuatorPlumeSample.quantize(0.123456789), sample.magnitude(), 0.0);
        assertTrue(sample.impaired());
    }
}
