package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.primitives.AABBi;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.valkyrienskies.core.api.ships.DragController;

class VsCapitalAerodynamicsTest {

    @Test
    @DisplayName("the Cosco's bound is capital; the Endeavour's and a plate's are not")
    void aCapitalHullIsDecidedByItsVoxelBound() {
        assertTrue(VsCapitalAerodynamics.applies(new AABBi(-133, 1, -172, 133, 157, 351)),
                "the USS Cosco, 266 x 156 x 523");
        assertFalse(VsCapitalAerodynamics.applies(new AABBi(-15, 0, -21, 15, 12, 30)),
                "the Endeavour, about 30 x 12 x 51");
        assertFalse(VsCapitalAerodynamics.applies(new AABBi(0, 0, 0, 32, 1, 32)), "a fixture plate");
    }

    @Test
    @DisplayName("the threshold is exact: one cell below it is not capital, the threshold is")
    void theThresholdIsInclusive() {
        // 2000 x 2000 x 1 = 4,000,000 cells.
        assertTrue(VsCapitalAerodynamics.applies(new AABBi(0, 0, 0, 2000, 1, 2000)));
        assertFalse(VsCapitalAerodynamics.applies(new AABBi(0, 0, 0, 1999, 1, 2001)), "3,999,999 cells");
    }

    @Test
    @DisplayName("no bound, an empty bound or an inverted one is never capital")
    void anEmptyOrMissingBoundIsNotCapital() {
        assertFalse(VsCapitalAerodynamics.applies(null));
        assertFalse(VsCapitalAerodynamics.applies(new AABBi(5, 5, 5, 5, 400, 400)), "zero width");
        assertFalse(VsCapitalAerodynamics.applies(new AABBi(10, 0, 0, 0, 400, 400)), "inverted");
    }

    @Test
    @DisplayName("a bound as wide as the int range decides capital without overflowing")
    void aHugeBoundDoesNotOverflow() {
        assertTrue(VsCapitalAerodynamics.applies(
                new AABBi(Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE,
                        Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE)));
        assertTrue(VsCapitalAerodynamics.applies(new AABBi(0, 0, 0, 1, 1, Integer.MAX_VALUE)),
                "one long side alone");
    }

    @Test
    @DisplayName("disabling turns off drag, lift and rotational drag, and nothing else")
    void disablingTurnsOffEveryAerodynamicTerm() {
        Recording controller = new Recording();
        VsCapitalAerodynamics.disable(controller);
        assertEquals(List.of("disableDrag", "disableLift", "disableRotDrag"), controller.calls);
    }

    /** Records which of the controller's switches were thrown. */
    private static final class Recording implements DragController {

        final List<String> calls = new ArrayList<>();

        @Override
        public void enableDrag() {
            calls.add("enableDrag");
        }

        @Override
        public void disableDrag() {
            calls.add("disableDrag");
        }

        @Override
        public void enableLift() {
            calls.add("enableLift");
        }

        @Override
        public void disableLift() {
            calls.add("disableLift");
        }

        @Override
        public void enableRotDrag() {
            calls.add("enableRotDrag");
        }

        @Override
        public void disableRotDrag() {
            calls.add("disableRotDrag");
        }

        @Override
        public Vector3dc getDragForce() {
            return new Vector3d();
        }

        @Override
        public Vector3dc getLiftForce() {
            return new Vector3d();
        }

        @Override
        public void setWindDirection(double x, double y, double z, String source) {
            calls.add("setWindDirection");
        }

        @Override
        public void setWindSpeed(double speed, String source) {
            calls.add("setWindSpeed");
        }

        @Override
        public void applyWindImpulse(Vector3dc direction, double magnitude) {
            calls.add("applyWindImpulse");
        }

        @Override
        public Vector3dc getWindVector() {
            return new Vector3d();
        }
    }
}
