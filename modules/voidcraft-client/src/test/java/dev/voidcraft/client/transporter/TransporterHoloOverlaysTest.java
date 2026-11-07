package dev.voidcraft.client.transporter;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Plan section 6.5: where the hologram's Technical overlays stand. */
class TransporterHoloOverlaysTest {

    private static final double[] MIN = {0, 0, 0};
    private static final double[] MAX = {10, 6, 40};

    @Test
    @DisplayName("a face's point keeps the pad's other coordinates and sits on that face, by the shield's axes")
    void facePoints() {
        double[] pad = {4, 2, 30};
        assertArrayEquals(new double[] {4, 2, 40}, TransporterHoloOverlays.facePoint(MIN, MAX, 0, pad), "forward +Z");
        assertArrayEquals(new double[] {4, 2, 0}, TransporterHoloOverlays.facePoint(MIN, MAX, 1, pad), "aft -Z");
        assertArrayEquals(new double[] {10, 2, 30}, TransporterHoloOverlays.facePoint(MIN, MAX, 2, pad), "port +X");
        assertArrayEquals(new double[] {0, 2, 30}, TransporterHoloOverlays.facePoint(MIN, MAX, 3, pad), "stbd -X");
        assertArrayEquals(new double[] {4, 6, 30}, TransporterHoloOverlays.facePoint(MIN, MAX, 4, pad), "dorsal");
        assertArrayEquals(new double[] {4, 0, 30}, TransporterHoloOverlays.facePoint(MIN, MAX, 5, pad), "ventral");
        assertArrayEquals(new double[] {10, 6, 40},
                TransporterHoloOverlays.facePoint(MIN, MAX, 0, new double[] {99, 99, 2}), "clamped into the box");
        assertThrows(IllegalArgumentException.class, () -> TransporterHoloOverlays.facePoint(MIN, MAX, 6, pad));
    }

    @Test
    @DisplayName("the sweep runs back and forth at 0.5 Hz while scanning, stands still in reduced motion, and stops")
    void sweep() {
        assertEquals(Optional.empty(), TransporterHoloOverlays.sweep(1.3, false, false), "a stable lock: no sweep");
        assertEquals(0.0, TransporterHoloOverlays.sweep(0.0, true, false).orElseThrow(), 1e-9);
        assertEquals(1.0, TransporterHoloOverlays.sweep(1.0, true, false).orElseThrow(), 1e-9, "far end at 1 s");
        assertEquals(0.0, TransporterHoloOverlays.sweep(2.0, true, false).orElseThrow(), 1e-9, "back at 2 s");
        assertEquals(0.5, TransporterHoloOverlays.sweep(1.7, true, true).orElseThrow(), 1e-9);
        assertEquals(2, TransporterHoloOverlays.longestAxis(MIN, MAX));
    }

    @Test
    @DisplayName("the scale bar is the longest round length that fits, and none when nothing fits")
    void scale() {
        assertEquals(20, TransporterHoloOverlays.scaleMetres(3.0, 80), "20 m is 60 px; 50 m would be 150");
        assertEquals(2, TransporterHoloOverlays.scaleMetres(40.0, 80), "2 m is exactly 80 px and fits");
        assertEquals(1, TransporterHoloOverlays.scaleMetres(40.0, 79));
        assertEquals(0, TransporterHoloOverlays.scaleMetres(0.0, 80));
        assertEquals(0, TransporterHoloOverlays.scaleMetres(500.0, 80), "even a metre is wider than the bar");
        assertEquals(1.0, TransporterHoloOverlays.pulse(true, 0.3, false));
        assertTrue(TransporterHoloOverlays.pulse(false, 0.75, false) < 0.5, "a blocked face pulses");
        assertEquals(1.0, TransporterHoloOverlays.pulse(false, 0.75, true));
    }
}
