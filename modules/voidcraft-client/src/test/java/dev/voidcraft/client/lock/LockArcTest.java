package dev.voidcraft.client.lock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #163: the geometry of the acquisition arc, which is the one piece of arithmetic in the
 * renderer and so the one piece worth proving without a screen.
 */
class LockArcTest {

    @Test
    @DisplayName("no progress lights no segment and full progress lights them all")
    void theEndsOfTheRange() {
        assertEquals(0, LockArc.litSegments(0.0));
        assertEquals(LockArc.SEGMENTS, LockArc.litSegments(1.0));
    }

    @Test
    @DisplayName("half progress lights half the ring")
    void halfProgressLightsHalf() {
        assertEquals(LockArc.SEGMENTS / 2, LockArc.litSegments(0.5));
    }

    @Test
    @DisplayName("a ring is never full until the acquisition really is")
    void nearlyFullIsNotFull() {
        assertEquals(LockArc.SEGMENTS - 1, LockArc.litSegments(0.999));
    }

    @Test
    @DisplayName("lit segments never decrease as progress rises")
    void litSegmentsAreMonotonic() {
        int previous = 0;
        for (int permille = 0; permille <= 1000; permille++) {
            int lit = LockArc.litSegments(permille / 1000.0);
            assertTrue(lit >= previous, "went backwards at " + permille);
            previous = lit;
        }
    }

    @Test
    @DisplayName("out-of-range and non-finite progress is clamped rather than drawn wrong")
    void badProgressIsClamped() {
        assertEquals(0, LockArc.litSegments(-0.5));
        assertEquals(LockArc.SEGMENTS, LockArc.litSegments(3.0));
        assertEquals(0, LockArc.litSegments(Double.NaN));
        assertEquals(0.0, LockArc.partialSegment(Double.NaN));
        assertEquals(0.0, LockArc.partialSegment(1.0), "a full ring has no partial segment");
    }

    @Test
    @DisplayName("the segment being filled shows how far through it progress is")
    void thePartialSegmentIsTheRemainder() {
        double perSegment = 1.0 / LockArc.SEGMENTS;
        assertEquals(0.5, LockArc.partialSegment(perSegment * 3.5), 1e-9);
        assertEquals(0.0, LockArc.partialSegment(perSegment * 3.0), 1e-9);
    }

    @Test
    @DisplayName("the ring starts at twelve o'clock and runs clockwise")
    void theRingStartsAtTheTopAndRunsClockwise() {
        int radius = 20;
        assertEquals(0, LockArc.offsetX(0, radius));
        assertEquals(-radius, LockArc.offsetY(0, radius));
        int quarter = LockArc.SEGMENTS / 4;
        assertEquals(radius, LockArc.offsetX(quarter, radius));
        assertEquals(0, LockArc.offsetY(quarter, radius));
        assertEquals(0, LockArc.offsetX(2 * quarter, radius));
        assertEquals(radius, LockArc.offsetY(2 * quarter, radius));
        assertEquals(-radius, LockArc.offsetX(3 * quarter, radius));
        assertEquals(0, LockArc.offsetY(3 * quarter, radius));
    }

    @Test
    @DisplayName("every segment sits on the circle, to the pixel")
    void everySegmentIsOnTheCircle() {
        int radius = 12;
        for (int segment = 0; segment < LockArc.SEGMENTS; segment++) {
            double x = LockArc.offsetX(segment, radius);
            double y = LockArc.offsetY(segment, radius);
            assertEquals(radius, Math.hypot(x, y), 0.75, "segment " + segment);
        }
    }
}
