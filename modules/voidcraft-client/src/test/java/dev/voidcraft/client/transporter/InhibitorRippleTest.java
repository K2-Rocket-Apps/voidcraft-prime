package dev.voidcraft.client.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Plan section 5.8: the inhibitor's wall ripple. */
class InhibitorRippleTest {

    @Test
    @DisplayName("the lattice lies wholly on the face, edge to edge, and is the same every time")
    void lattice() {
        List<InhibitorRipple.Segment> lattice = InhibitorRipple.lattice();
        assertTrue(lattice.size() > 8, "a face holds several cells: " + lattice.size());
        for (InhibitorRipple.Segment segment : lattice) {
            for (double value : new double[] {segment.u0(), segment.v0(), segment.u1(), segment.v1()}) {
                assertTrue(value >= -1e-9 && value <= 1.0 + 1e-9, "clipped to the face: " + segment);
            }
        }
        assertEquals(lattice, InhibitorRipple.lattice());
    }

    @Test
    @DisplayName("faint everywhere in reach, brighter on the moving ring, nothing beyond; still in reduced motion")
    void strength() {
        double onRing = InhibitorRipple.strength(2.0, 1.0, false);
        double offRing = InhibitorRipple.strength(5.0, 1.0, false);
        assertTrue(onRing > offRing, "the ring 2 m out at 1 s is brightest");
        assertEquals(0.0, InhibitorRipple.strength(InhibitorRipple.REACH + 0.1, 1.0, false));
        assertEquals(InhibitorRipple.strength(2.0, 0.0, true), InhibitorRipple.strength(2.0, 9.0, true), 1e-12,
                "reduced motion: no ring moves");
        assertNotEquals(InhibitorRipple.rgb(true, false), InhibitorRipple.rgb(false, false),
                "LOCKDOWN and HOSTILE ONLY differ");
    }
}
