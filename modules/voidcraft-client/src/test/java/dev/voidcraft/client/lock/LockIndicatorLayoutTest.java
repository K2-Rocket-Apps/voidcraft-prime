package dev.voidcraft.client.lock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.lock.LockIndicatorLayout.RingMode;
import dev.voidcraft.client.lock.LockIndicatorLayout.StatusKind;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Readout;
import dev.voidcraft.client.lock.LockIndicatorPresentation.Tone;
import dev.voidcraft.client.sensor.ScienceHudPresentation.LockRow;
import dev.voidcraft.model.ewar.InterferenceBand;
import dev.voidcraft.model.lock.LockCause;
import dev.voidcraft.model.lock.LockState;
import dev.voidcraft.model.sensor.ContactToken;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #163: the drawing decisions of the lock indicator, kept out of the renderer so they are
 * proved without a screen. What is left in the renderer is turning these answers into rectangles.
 */
class LockIndicatorLayoutTest {

    private static Readout readout(LockState state, LockCause cause, int quality, int progress, InterferenceBand jam) {
        return LockIndicatorPresentation.readoutOf(
                new LockRow(new ContactToken(3L), state, cause, quality, progress, jam), Optional.empty());
    }

    @Test
    @DisplayName("every lock state has a ring mode: an acquisition fills, a held or lost lock is closed")
    void everyStateHasARingMode() {
        assertEquals(RingMode.EMPTY, LockIndicatorLayout.ringModeOf(LockState.UNLOCKED));
        assertEquals(RingMode.PROGRESS, LockIndicatorLayout.ringModeOf(LockState.ACQUIRING));
        assertEquals(RingMode.CLOSED, LockIndicatorLayout.ringModeOf(LockState.LOCKED));
        assertEquals(RingMode.CLOSED, LockIndicatorLayout.ringModeOf(LockState.DEGRADED));
        assertEquals(RingMode.BROKEN, LockIndicatorLayout.ringModeOf(LockState.BROKEN));
        assertEquals(RingMode.EMPTY, LockIndicatorLayout.ringModeOf(LockState.RELEASED));
    }

    @Test
    @DisplayName("the status text is the quality for a guiding lock, the progress for an acquisition, else none")
    void statusFollowsWhatTheLockHas() {
        assertEquals(StatusKind.QUALITY, LockIndicatorLayout.statusOf(
                readout(LockState.LOCKED, LockCause.SUSTAINED, 800, 1000, InterferenceBand.NONE)));
        assertEquals(StatusKind.QUALITY, LockIndicatorLayout.statusOf(
                readout(LockState.DEGRADED, LockCause.QUALITY_FELL, 300, 1000, InterferenceBand.NONE)));
        assertEquals(StatusKind.PROGRESS, LockIndicatorLayout.statusOf(
                readout(LockState.ACQUIRING, LockCause.PROGRESS, 0, 340, InterferenceBand.NONE)));
        assertEquals(StatusKind.NONE, LockIndicatorLayout.statusOf(
                readout(LockState.BROKEN, LockCause.SIGNAL_LOST, 0, 0, InterferenceBand.NONE)));
        assertEquals(StatusKind.NONE, LockIndicatorLayout.statusOf(
                readout(LockState.UNLOCKED, LockCause.DESIGNATED, 0, 0, InterferenceBand.NONE)));
    }

    @Test
    @DisplayName("the meter fills in whole pixels, clamped to its own width")
    void theMeterFillIsClamped() {
        assertEquals(0, LockIndicatorLayout.meterFill(0.0));
        assertEquals(LockIndicatorLayout.METER_WIDTH, LockIndicatorLayout.meterFill(1.0));
        assertEquals(LockIndicatorLayout.METER_WIDTH / 2, LockIndicatorLayout.meterFill(0.5));
        assertEquals(0, LockIndicatorLayout.meterFill(-3.0));
        assertEquals(LockIndicatorLayout.METER_WIDTH, LockIndicatorLayout.meterFill(9.0));
        assertEquals(0, LockIndicatorLayout.meterFill(Double.NaN));
    }

    @Test
    @DisplayName("the ring grows while settling and rests at its own radius")
    void theRingSettlesToItsRadius() {
        assertEquals(LockIndicatorLayout.RING_RADIUS, LockIndicatorLayout.ringRadius(0.0));
        assertEquals(LockIndicatorLayout.RING_RADIUS + LockIndicatorLayout.SETTLE_GROWTH_PIXELS,
                LockIndicatorLayout.ringRadius(1.0));
        assertTrue(LockIndicatorLayout.ringRadius(0.5) > LockIndicatorLayout.RING_RADIUS);
        assertEquals(LockIndicatorLayout.RING_RADIUS, LockIndicatorLayout.ringRadius(-1.0));
    }

    @Test
    @DisplayName("every square of a fully settled ring lands inside its own row and clear of the text")
    void aSettledRingFitsItsRow() {
        // Measured from the real geometry, square by square, rather than from the constants that
        // define the layout: a check derived from those would be true whatever they were.
        int radius = LockIndicatorLayout.ringRadius(1.0);
        int reach = LockIndicatorLayout.SEGMENT_REACH;
        int left = Integer.MAX_VALUE;
        int right = Integer.MIN_VALUE;
        int top = Integer.MAX_VALUE;
        int bottom = Integer.MIN_VALUE;
        for (int segment = 0; segment < LockArc.SEGMENTS; segment++) {
            int x = LockIndicatorLayout.RING_CENTRE + LockArc.offsetX(segment, radius);
            int y = LockIndicatorLayout.RING_CENTRE + LockArc.offsetY(segment, radius);
            left = Math.min(left, x - reach);
            right = Math.max(right, x + reach);
            top = Math.min(top, y - reach);
            bottom = Math.max(bottom, y + reach);
        }
        assertTrue(left >= 0, "the ring draws left of its row at " + left);
        assertTrue(top >= 0, "the ring draws above its row at " + top);
        assertTrue(bottom <= LockIndicatorLayout.ROW_HEIGHT, "the ring draws into the next row at " + bottom);
        assertTrue(right <= LockIndicatorLayout.TEXT_X, "the ring runs into the text at " + right);
    }

    @Test
    @DisplayName("a lost lock's ring is bright when the loss lands and settles to a steady level")
    void aLostRingDecays() {
        assertEquals(1.0, LockIndicatorLayout.ringIntensity(LockState.BROKEN, 1.0, 1.0), 1e-12);
        double settled = LockIndicatorLayout.ringIntensity(LockState.BROKEN, 0.0, 1.0);
        assertTrue(settled > 0.0 && settled < 1.0, "a lost ring stays visible, dimmer than the moment it broke");
        assertEquals(settled * 0.8, LockIndicatorLayout.ringIntensity(LockState.BROKEN, 0.0, 0.8), 1e-12,
                "and it still pulses like any critical lock");
    }

    @Test
    @DisplayName("a lock that is not lost draws its ring at the pulse alone")
    void otherRingsFollowThePulse() {
        for (LockState state : LockState.values()) {
            if (state != LockState.BROKEN) {
                assertEquals(0.7, LockIndicatorLayout.ringIntensity(state, 0.0, 0.7), 1e-12, state.name());
                assertEquals(0.7, LockIndicatorLayout.ringIntensity(state, 1.0, 0.7), 1e-12,
                        state + " has no loss to fade");
            }
        }
    }

    @Test
    @DisplayName("only warnings and losses pulse")
    void onlyWarningsAndLossesPulse() {
        assertTrue(LockIndicatorLayout.pulses(Tone.WARNING));
        assertTrue(LockIndicatorLayout.pulses(Tone.CRITICAL));
        assertFalse(LockIndicatorLayout.pulses(Tone.IDLE));
        assertFalse(LockIndicatorLayout.pulses(Tone.PROGRESS));
        assertFalse(LockIndicatorLayout.pulses(Tone.GOOD));
    }

    @Test
    @DisplayName("light interference warns and anything harder is critical")
    void jamToneFollowsTheBand() {
        assertEquals(Tone.WARNING, LockIndicatorLayout.jamTone(InterferenceBand.LIGHT));
        assertEquals(Tone.CRITICAL, LockIndicatorLayout.jamTone(InterferenceBand.MODERATE));
        assertEquals(Tone.CRITICAL, LockIndicatorLayout.jamTone(InterferenceBand.SEVERE));
    }

    @Test
    @DisplayName("a row grows by one line for a reason and one for jamming, and by none when clean")
    void rowHeightCountsItsDetailLines() {
        Readout clean = readout(LockState.LOCKED, LockCause.SUSTAINED, 800, 1000, InterferenceBand.NONE);
        Readout reasonOnly = readout(LockState.DEGRADED, LockCause.QUALITY_FELL, 300, 1000, InterferenceBand.NONE);
        Readout jamOnly = readout(LockState.LOCKED, LockCause.SUSTAINED, 800, 1000, InterferenceBand.LIGHT);
        Readout both = readout(LockState.DEGRADED, LockCause.INTERFERENCE, 300, 1000, InterferenceBand.SEVERE);

        assertEquals(0, LockIndicatorLayout.detailLines(clean));
        assertEquals(1, LockIndicatorLayout.detailLines(reasonOnly));
        assertEquals(1, LockIndicatorLayout.detailLines(jamOnly));
        assertEquals(2, LockIndicatorLayout.detailLines(both));
        assertEquals(LockIndicatorLayout.ROW_HEIGHT, LockIndicatorLayout.rowHeight(clean));
        assertEquals(LockIndicatorLayout.ROW_HEIGHT + 2 * LockIndicatorLayout.DETAIL_HEIGHT,
                LockIndicatorLayout.rowHeight(both));
    }

    @Test
    @DisplayName("a lost lock's ring is broken: runs of lit segments with gaps between, half of it missing")
    void aLostRingIsBroken() {
        int gaps = 0;
        for (int segment = 0; segment < LockArc.SEGMENTS; segment++) {
            if (LockIndicatorLayout.brokenGap(segment)) {
                gaps++;
            }
        }
        assertEquals(LockArc.SEGMENTS / 2, gaps);
        assertEquals(false, LockIndicatorLayout.brokenGap(0), "the ring's first run, at twelve o'clock, is lit");
        assertEquals(true, LockIndicatorLayout.brokenGap(LockIndicatorLayout.BROKEN_RUN));
    }

    @Test
    @DisplayName("a ring drawn around a bracket settles out from its own radius exactly as the row's ring does")
    void aLargerRingSettlesAlike() {
        for (double settle : new double[] {0.0, 0.5, 1.0}) {
            assertEquals(LockIndicatorLayout.ringRadius(settle) - LockIndicatorLayout.RING_RADIUS + 30,
                    LockIndicatorLayout.ringRadiusAround(30, settle));
        }
    }
}
