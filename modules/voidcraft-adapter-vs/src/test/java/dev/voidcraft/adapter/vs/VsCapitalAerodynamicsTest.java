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
        // 2000 x 1000 x 1 = 2,000,000 cells.
        assertTrue(VsCapitalAerodynamics.applies(new AABBi(0, 0, 0, 2000, 1000, 1)));
        assertTrue(VsCapitalAerodynamics.applies(new AABBi(0, 0, 0, 1000, 2000, 1)), "the same box, turned");
        assertFalse(VsCapitalAerodynamics.applies(new AABBi(0, 0, 0, 1999, 1000, 1)), "1,999,000 cells");
        assertFalse(VsCapitalAerodynamics.applies(new AABBi(0, 0, 0, 1, 1, 1_999_999)), "1,999,999 cells");
        assertTrue(VsCapitalAerodynamics.applies(new AABBi(0, 0, 0, 1, 1, 2_000_000)), "2,000,000 cells");
        assertTrue(VsCapitalAerodynamics.applies(new AABBi(0, 0, 0, 2001, 1000, 1)), "2,001,000 cells");
    }

    @Test
    @DisplayName("the adapter applies the same number the generators' inventory test reads")
    void theThresholdIsTheSharedModelConstant() {
        assertEquals(dev.voidcraft.model.ship.CapitalHullBound.CELLS, VsCapitalAerodynamics.CAPITAL_BOUND_CELLS);
        assertEquals(2_000_000L, VsCapitalAerodynamics.CAPITAL_BOUND_CELLS, "ADR-0082 as amended for Issue #337");
    }

    @Test
    @DisplayName("the Tempest is capital, and the largest hull below the class is nowhere near it")
    void theTempestIsCapitalAndTheEndeavourIsNot() {
        // The generators' bounds (CapitalHullInventoryTest lists every hull): the USS Tempest spans about
        // 131 x 87 x 260 blocks, the Endeavour about 27 x 10 x 48.
        assertTrue(VsCapitalAerodynamics.applies(new AABBi(-66, 1, -130, 66, 88, 130)), "the USS Tempest");
        assertFalse(VsCapitalAerodynamics.applies(new AABBi(-14, 0, -2, 14, 10, 47)), "the Endeavour");
        // The scale probe's 100k hull is the nearest hull below the cutoff, and stays on Valkyrien Skies'
        // aerodynamics; its 150k hull is the one probe size this change moves into the class.
        assertFalse(VsCapitalAerodynamics.applies(new AABBi(0, 0, 0, 115, 74, 227)), "scale probe 100k");
        assertTrue(VsCapitalAerodynamics.applies(new AABBi(0, 0, 0, 135, 90, 265)), "scale probe 150k");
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
