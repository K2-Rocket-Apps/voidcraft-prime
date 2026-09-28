package dev.voidcraft.model.tractor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.ModelPoint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TractorBeamStyleTest {

    @Test
    @DisplayName("the budgets are the issue's: four beams a packet, eight drawn, six quads each")
    void budgets() {
        assertEquals(4, TractorBeamStyle.MAX_BEAMS_PER_SHIP);
        assertEquals(8, TractorBeamStyle.MAX_BEAMS_DRAWN);
        assertEquals(6, TractorBeamStyle.QUADS_PER_BEAM);
        assertEquals(48, TractorBeamStyle.MAX_QUADS_PER_FRAME);
        assertEquals(96.0, TractorBeamStyle.SINGLE_RIBBON_BEYOND_METRES);
    }

    @Test
    @DisplayName("a pull's brightness crest moves toward the emitter, a push's toward the target")
    void bandsTravelTheRightWay() {
        assertTrue(crestAt(TractorMode.PULL, 0.05) < crestAt(TractorMode.PULL, 0.0), "pull: crest moves home");
        assertTrue(crestAt(TractorMode.PUSH, 0.05) > crestAt(TractorMode.PUSH, 0.0), "push: crest moves out");
    }

    @Test
    @DisplayName("reduced motion is a static gradient and parks the chevron at the middle")
    void reducedMotionIsStatic() {
        for (TractorMode mode : new TractorMode[] {TractorMode.HOLD, TractorMode.PULL, TractorMode.PUSH}) {
            assertEquals(1.0, TractorBeamStyle.brightnessAlong(mode, 0.0, 3.7, true));
            assertEquals(0.6, TractorBeamStyle.brightnessAlong(mode, 1.0, 9.1, true), 1e-12);
            assertEquals(0.5, TractorBeamStyle.chevronAlong(mode, 3.7, true));
        }
    }

    @Test
    @DisplayName("the chevron runs from the target home while pulling and out while pushing, clear of both ends")
    void chevronTravels() {
        double pullEarly = TractorBeamStyle.chevronAlong(TractorMode.PULL, 0.1, false);
        double pullLate = TractorBeamStyle.chevronAlong(TractorMode.PULL, 0.5, false);
        double pushEarly = TractorBeamStyle.chevronAlong(TractorMode.PUSH, 0.1, false);
        double pushLate = TractorBeamStyle.chevronAlong(TractorMode.PUSH, 0.5, false);

        assertTrue(pullLate < pullEarly);
        assertTrue(pushLate > pushEarly);
        for (double seconds = 0.0; seconds < 3.0; seconds += 0.05) {
            double along = TractorBeamStyle.chevronAlong(TractorMode.PULL, seconds, false);
            assertTrue(along >= TractorBeamStyle.CHEVRON_MARGIN && along <= 1.0 - TractorBeamStyle.CHEVRON_MARGIN);
        }
        assertEquals(-1, TractorBeamStyle.chevronDirection(TractorMode.PULL));
        assertEquals(1, TractorBeamStyle.chevronDirection(TractorMode.PUSH));
        assertEquals(0, TractorBeamStyle.chevronDirection(TractorMode.HOLD));
    }

    @Test
    @DisplayName("strain brightens a beam; the top band flickers unless flashing is reduced")
    void strain() {
        assertTrue(TractorBeamStyle.strainIntensity(2, 0.0, false) > TractorBeamStyle.strainIntensity(0, 0.0, false));
        boolean dark = false;
        boolean lit = false;
        for (int step = 0; step < 32; step++) {
            double value = TractorBeamStyle.strainIntensity(3, step / 32.0, false);
            dark |= value < 0.5;
            lit |= value == 1.0;
            assertEquals(1.0, TractorBeamStyle.strainIntensity(3, step / 32.0, true));
        }
        assertTrue(dark && lit, "the near-break band flickers");
    }

    @Test
    @DisplayName("the colour-safe palette changes the hue, not the mode's shape")
    void palette() {
        assertNotEquals(TractorBeamStyle.coreArgb(false), TractorBeamStyle.coreArgb(true));
        assertEquals(0x56B4E9, TractorBeamStyle.coreArgb(true) & 0xFFFFFF, "Okabe-Ito sky blue");
        assertEquals(0x56B4E9, TractorBeamStyle.glowArgb(true) & 0xFFFFFF);
    }

    @Test
    @DisplayName("strain bands split at a quarter, a half and four fifths of the limit")
    void bands() {
        assertEquals(0, TractorBeamSample.bandOf(0.0));
        assertEquals(1, TractorBeamSample.bandOf(0.25));
        assertEquals(2, TractorBeamSample.bandOf(0.5));
        assertEquals(3, TractorBeamSample.bandOf(0.8));
        assertEquals(3, TractorBeamSample.bandOf(Double.NaN), "an unreadable strain reads as near breaking");
    }

    @Test
    @DisplayName("a sample never carries RELEASE or a band out of range; one beam is one emitter on one hull")
    void sample() {
        ModelPoint at = new ModelPoint(0.5, 0.5, 0.5);
        assertThrows(IllegalArgumentException.class,
                () -> new TractorBeamSample(at, 1L, at, TractorMode.RELEASE, 0, TractorBeamPhase.HELD));
        assertThrows(IllegalArgumentException.class,
                () -> new TractorBeamSample(at, 1L, at, TractorMode.HOLD, 4, TractorBeamPhase.HELD));
        TractorBeamSample held = new TractorBeamSample(at, 1L, at, TractorMode.HOLD, 0, TractorBeamPhase.HELD);
        assertTrue(held.sameBeam(new TractorBeamSample(at, 1L, new ModelPoint(2, 2, 2), TractorMode.PULL, 3,
                TractorBeamPhase.BROKEN)));
        assertFalse(held.sameBeam(new TractorBeamSample(at, 2L, at, TractorMode.HOLD, 0, TractorBeamPhase.HELD)));
    }

    @Test
    @DisplayName("an end is BROKEN for a fault and RELEASED for a crew's own release or a push clear")
    void phases() {
        assertEquals(TractorBeamPhase.BROKEN, TractorBeamPhase.endedBy(TractorFaultCode.OVERSTRAINED));
        assertEquals(TractorBeamPhase.BROKEN, TractorBeamPhase.endedBy(TractorFaultCode.EMITTER_DESTROYED));
        assertEquals(TractorBeamPhase.RELEASED, TractorBeamPhase.endedBy(TractorFaultCode.RELEASED_BY_CREW));
        assertEquals(TractorBeamPhase.RELEASED, TractorBeamPhase.endedBy(TractorFaultCode.PUSHED_CLEAR));
        assertFalse(TractorBeamPhase.HELD.ended());
    }

    @Test
    @DisplayName("an ended beam fades linearly over the fade window")
    void fade() {
        assertEquals(1.0, TractorBeamCadence.fade(0L, 0.0));
        assertEquals(0.5, TractorBeamCadence.fade(3L, 0.0), 1e-12);
        assertEquals(0.0, TractorBeamCadence.fade(TractorBeamCadence.CLIENT_FADE_TICKS, 0.0));
        assertEquals(1.0, TractorBeamCadence.fade(-4L, 0.0));
    }

    /**
     * Where the one crest that starts two thirds of the way along the beam is, sampled finely. The
     * window is narrower than the gap between crests, so it follows that crest and no other.
     */
    private static double crestAt(TractorMode mode, double seconds) {
        double best = -1.0;
        double where = 0.0;
        for (int step = 0; step <= 400; step++) {
            double along = 0.467 + 0.4 * step / 400.0;
            double value = TractorBeamStyle.brightnessAlong(mode, along, seconds, false);
            if (value > best) {
                best = value;
                where = along;
            }
        }
        return where;
    }
}
