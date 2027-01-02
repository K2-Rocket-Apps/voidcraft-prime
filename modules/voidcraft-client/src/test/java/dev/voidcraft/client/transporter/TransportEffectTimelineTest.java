package dev.voidcraft.client.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.audio.CombatCue;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Plan section 14.2's timeline, from the server's moments alone. */
class TransportEffectTimelineTest {

    @Test
    @DisplayName("a whole sequence sounds energize, dematerialize, materialize, complete once each, in order")
    void wholeSequence() {
        List<CombatCue> heard = new ArrayList<>();
        int last = -1;
        for (int tick = 0; tick < 60; tick++) {
            heard.addAll(TransportEffectTimeline.cues(last, tick, tick >= 32));
            last = tick;
        }
        assertEquals(List.of(CombatCue.TRANSPORTER_ENERGIZE, CombatCue.TRANSPORTER_DEMATERIALIZE,
                CombatCue.TRANSPORTER_MATERIALIZE, CombatCue.TRANSPORTER_COMPLETE), heard);
    }

    @Test
    @DisplayName("without the server's commit no success cue sounds and nobody is hidden after an abort")
    void abortNeverSucceeds() {
        List<CombatCue> heard = new ArrayList<>();
        int last = -1;
        for (int tick = 0; tick < 60; tick++) {
            heard.addAll(TransportEffectTimeline.cues(last, tick, false));
            last = tick;
        }
        assertFalse(heard.contains(CombatCue.TRANSPORTER_MATERIALIZE));
        assertFalse(heard.contains(CombatCue.TRANSPORTER_COMPLETE));
        assertFalse(TransportEffectTimeline.hidden(31, false, true), "an aborted passenger stays visible");
        assertEquals(TransportEffectTimeline.sourceColumn(20), TransportEffectTimeline.sourceColumn(20, 20, 0),
                "an abort starts from where the beam was");
        assertEquals(0.0, TransportEffectTimeline.sourceColumn(32, 20, 12), "and the beam goes");
    }

    @Test
    @DisplayName("a late joiner at tick 40 hears materialize only, never energize")
    void lateJoin() {
        List<CombatCue> heard = TransportEffectTimeline.cues(32, 40, true);
        assertEquals(List.of(CombatCue.TRANSPORTER_MATERIALIZE), heard);
        assertTrue(TransportEffectTimeline.cues(39, 40, true).isEmpty());
    }

    @Test
    @DisplayName("hidden only for ticks 31 and 32; the flash is three ticks and none in reduced-flash mode")
    void hideAndFlash() {
        for (int tick = 0; tick < 60; tick++) {
            assertEquals(tick == 31 || tick == 32, TransportEffectTimeline.hidden(tick, tick >= 32, false),
                    "tick " + tick);
            assertEquals(0.0, TransportEffectTimeline.flash(tick, true), "tick " + tick);
        }
        assertTrue(TransportEffectTimeline.flash(32, false) > 0);
        assertEquals(0.0, TransportEffectTimeline.flash(35, false));
        assertEquals(0.0, TransportEffectTimeline.vignette(20, true), "reduced motion");
    }

    @org.junit.jupiter.api.Test
    @org.junit.jupiter.api.DisplayName("the body dissolves from 16, 95% by 30, gone at 31, back from 33, solid at 49")
    void dissolve() {
        org.junit.jupiter.api.Assertions.assertEquals(0.0, TransportEffectTimeline.dissolve(10, false, -1, -1));
        org.junit.jupiter.api.Assertions.assertEquals(0.0, TransportEffectTimeline.dissolve(16, false, -1, -1));
        org.junit.jupiter.api.Assertions.assertTrue(TransportEffectTimeline.dissolve(23, false, -1, -1) > 0.4);
        org.junit.jupiter.api.Assertions.assertEquals(0.95, TransportEffectTimeline.dissolve(30, false, -1, -1),
                1e-9);
        org.junit.jupiter.api.Assertions.assertEquals(1.0, TransportEffectTimeline.dissolve(31, false, -1, -1),
                1e-9);
        org.junit.jupiter.api.Assertions.assertEquals(1.0, TransportEffectTimeline.dissolve(32.5, true, -1, -1));
        org.junit.jupiter.api.Assertions.assertEquals(0.5, TransportEffectTimeline.dissolve(41, true, -1, -1),
                1e-9);
        org.junit.jupiter.api.Assertions.assertEquals(0.0, TransportEffectTimeline.dissolve(49, true, -1, -1));
        org.junit.jupiter.api.Assertions.assertEquals(0.0, TransportEffectTimeline.dissolve(37, false, 25, 12),
                "an abort leaves them solid");
        double previous = 0.0;
        for (double tick = 16; tick <= 31; tick += 0.25) {
            double now = TransportEffectTimeline.dissolve(tick, false, -1, -1);
            org.junit.jupiter.api.Assertions.assertTrue(now >= previous, "never thickens while leaving: " + tick);
            previous = now;
        }
        org.junit.jupiter.api.Assertions.assertTrue(TransportEffectTimeline.fromFeet(false));
        org.junit.jupiter.api.Assertions.assertFalse(TransportEffectTimeline.fromFeet(true));
    }

    @Test
    @DisplayName("an involuntary commit at 64 stretches stages 1 to 3 over its warning and keeps the standard tail")
    void involuntaryStretch() {
        assertEquals(16.0, TransportEffectTimeline.standardTick(32.0, 64), 1e-9);
        assertEquals(TransportEffectTimeline.COMMIT, TransportEffectTimeline.standardTick(64, 64));
        assertEquals(33, TransportEffectTimeline.standardTick(65, 64));
        assertEquals(20, TransportEffectTimeline.standardTick(20, TransportEffectTimeline.COMMIT), "standard as is");
        int previous = -1;
        List<CombatCue> heard = new ArrayList<>();
        for (int tick = 0; tick < 100; tick++) {
            int standard = TransportEffectTimeline.standardTick(tick, 64);
            assertTrue(standard >= previous, "never runs backward: " + tick);
            assertFalse(TransportEffectTimeline.hidden(standard, false, false) && tick < 62,
                    "not hidden long before the commit: " + tick);
            heard.addAll(TransportEffectTimeline.cues(previous, standard, tick >= 64));
            previous = standard;
        }
        assertEquals(List.of(CombatCue.TRANSPORTER_ENERGIZE, CombatCue.TRANSPORTER_DEMATERIALIZE,
                CombatCue.TRANSPORTER_MATERIALIZE, CombatCue.TRANSPORTER_COMPLETE), heard, "every cue once");
    }

    @Test
    @DisplayName("ribbons rise from 6, stand to the commit and go; a half turn a second, still in reduced motion")
    void ribbonsAndRing() {
        assertEquals(0.0, TransportEffectTimeline.ribbons(5, false, -1, -1));
        assertEquals(0.5, TransportEffectTimeline.ribbons(11, false, -1, -1), 1e-9);
        assertEquals(1.0, TransportEffectTimeline.ribbons(20, false, -1, -1));
        assertEquals(0.0, TransportEffectTimeline.ribbons(36, true, -1, -1));
        assertEquals(0.0, TransportEffectTimeline.ribbons(32, false, 20, 12), "an abort takes them down");
        assertEquals(Math.PI, TransportEffectTimeline.ribbonAngle(20, false), 1e-9, "half a turn in a second");
        assertEquals(0.0, TransportEffectTimeline.ribbonAngle(20, true));
        assertTrue(TransportEffectTimeline.sourceRing(0, false, -1, -1) < TransportEffectTimeline.sourceRing(5,
                false, -1, -1), "the ring expands over the precharge");
        assertEquals(0.0, TransportEffectTimeline.sourceRing(45, true, -1, -1));
        assertTrue(TransportEffectTimeline.anchor(32, true, -1, -1) > 1.0, "a bright pulse at the commit");
        assertEquals(0.0, TransportEffectTimeline.anchor(32, false, 20, 12), "no arrival shown for an abort");
        assertEquals(0.0, TransportEffectTimeline.anchor(60, true, -1, -1));
        double low = 1.0;
        double high = 0.0;
        for (double tick = 0; tick < 10; tick += 0.5) {
            low = Math.min(low, TransportEffectTimeline.emergencyPulse(tick));
            high = Math.max(high, TransportEffectTimeline.emergencyPulse(tick));
        }
        assertTrue(low < 0.05 && high > 0.95, "an emergency pulses fully twice a second");
    }

    /** A value of the timeline at a tick: whether it is committed, and when it was cut and how long ago. */
    @FunctionalInterface
    private interface Curve {
        double at(double tick, boolean committed, double cut, double since);
    }

    private static final Map<String, Curve> CUT_CURVES = Map.of(
            "column", (tick, committed, cut, since) -> TransportEffectTimeline.sourceColumn(tick, cut, since),
            "ring", TransportEffectTimeline::sourceRing,
            "ribbons", TransportEffectTimeline::ribbons,
            "dissolve", TransportEffectTimeline::dissolve,
            "anchor", TransportEffectTimeline::anchor,
            "destination", TransportEffectTimeline::destinationColumn);

    @Test
    @DisplayName("an abort at any tick never brightens anything, steps gently, and ends at nothing by 12 ticks")
    void anAbortOnlyFades() {
        for (Map.Entry<String, Curve> curve : CUT_CURVES.entrySet()) {
            for (int cut = 0; cut <= 31; cut++) {
                double previous = curve.getValue().at(0, false, -1, -1);
                for (double tick = 0.25; tick < cut; tick += 0.25) {
                    double now = curve.getValue().at(tick, false, -1, -1);
                    assertTrue(Math.abs(now - previous) <= 0.12, curve.getKey() + " steps at " + tick);
                    previous = now;
                }
                String where = curve.getKey() + " cut at " + cut;
                assertEquals(curve.getValue().at(cut, false, -1, -1), curve.getValue().at(cut, false, cut, 0.0),
                        1e-12, where + " starts from what it was");
                previous = curve.getValue().at(cut, false, cut, 0.0);
                for (double since = 0.25; since <= 30; since += 0.25) {
                    double now = curve.getValue().at(cut + since, false, cut, since);
                    assertTrue(now <= previous + 1e-12, where + " rises at " + since + ": " + previous + " to " + now);
                    assertTrue(previous - now <= 0.12, where + " steps at " + since + ": " + previous + " to " + now);
                    if (since >= TransportEffectTimeline.CUT_TICKS) {
                        assertEquals(0.0, now, where + " is not gone at " + since);
                    }
                    previous = now;
                }
            }
        }
        assertEquals(1.0, TransportEffectTimeline.cutShare(0.0));
        assertEquals(0.0, TransportEffectTimeline.cutShare(12.0));
        assertEquals(0.5, TransportEffectTimeline.cutShare(6.0), 1e-9, "half way at half the time");
        assertEquals(1.0, TransportEffectTimeline.cutShare(-1.0), "nothing cut yet");
    }

    @Test
    @DisplayName("the abort at 28 that came back at 32: the column, ring and dissolve stay down")
    void theAbortAt28() {
        for (double since = 0; since <= 20; since += 0.25) {
            double tick = 28 + since;
            assertTrue(TransportEffectTimeline.sourceColumn(tick, 28, since) <= TransportEffectTimeline
                    .sourceColumn(28), "column at " + tick);
            assertTrue(TransportEffectTimeline.sourceRing(tick, false, 28, since) <= 1.0 - (since > 0 ? 1e-6 : 0),
                    "ring at " + tick);
        }
        assertTrue(TransportEffectTimeline.dissolve(28.25, false, 28, 0.25) > 0.7,
                "the body comes back over ticks, not in one");
    }

    @Test
    @DisplayName("at whole ticks the running table is what it was")
    void wholeTicksUnchanged() {
        for (int tick = 0; tick <= 80; tick++) {
            String at = "tick " + tick;
            assertEquals(oldSourceColumn(tick), TransportEffectTimeline.sourceColumn(tick), 1e-12, at);
            for (boolean committed : new boolean[] {false, true}) {
                assertEquals(oldDestinationColumn(tick, committed),
                        TransportEffectTimeline.destinationColumn(tick, committed), 1e-12, at);
                assertEquals(oldDissolve(tick, committed), TransportEffectTimeline.dissolve(tick, committed, -1, -1),
                        1e-12, at);
            }
            for (boolean reduced : new boolean[] {false, true}) {
                assertEquals(oldVignette(tick, reduced), TransportEffectTimeline.vignette((double) tick, reduced),
                        1e-12, at);
                assertEquals(oldFlash(tick, reduced), TransportEffectTimeline.flash((double) tick, reduced), 1e-12,
                        at);
            }
        }
    }

    @Test
    @DisplayName("between whole ticks the curves move smoothly and the flash still lasts three ticks")
    void fractions() {
        for (double tick = 0; tick < 70; tick += 0.25) {
            double next = tick + 0.25;
            assertTrue(Math.abs(TransportEffectTimeline.sourceColumn(next) - TransportEffectTimeline
                    .sourceColumn(tick)) <= 0.17, "column at " + tick);
            assertTrue(Math.abs(TransportEffectTimeline.vignette(next, false) - TransportEffectTimeline
                    .vignette(tick, false)) <= 0.12, "vignette at " + tick);
        }
        assertTrue(TransportEffectTimeline.flash(34.5, false) > 0.0, "the flash fades rather than stops");
        assertEquals(0.0, TransportEffectTimeline.flash(35.0, false));
        assertEquals(0.0, TransportEffectTimeline.flash(31.9, false));
        assertEquals(0.0, TransportEffectTimeline.flash(33.0, true), "none in reduced-flash mode");
    }

    private static double oldSourceColumn(int tick) {
        if (tick < 6) {
            return tick / 12.0;
        }
        if (tick < 32) {
            return 0.5 + 0.5 * (tick - 6) / 25.0;
        }
        return Math.max(0.0, 1.0 - (tick - 32) / 6.0);
    }

    private static double oldDestinationColumn(int tick, boolean committed) {
        if (tick < 16) {
            return 0.0;
        }
        if (!committed) {
            return Math.min(0.4, (tick - 16) / 40.0);
        }
        if (tick < 50) {
            return 1.0 - 0.6 * Math.max(0, tick - 33) / 16.0;
        }
        return Math.max(0.0, 0.4 - (tick - 50) / 25.0);
    }

    private static double oldDissolve(double tick, boolean committed) {
        if (!committed || tick < 33) {
            if (tick < 16) {
                return committed ? 1.0 : 0.0;
            }
            if (tick < 30) {
                return committed ? 1.0 : 0.95 * (tick - 16) / 14.0;
            }
            return tick < 31 && !committed ? 0.95 + 0.05 * (tick - 30) : 1.0;
        }
        if (tick >= 49) {
            return 0.0;
        }
        return 1.0 - (tick - 33) / 16.0;
    }

    private static double oldVignette(int tick, boolean reducedMotion) {
        if (reducedMotion) {
            return 0.0;
        }
        if (tick >= 12 && tick < 32) {
            return (tick - 12) / 20.0;
        }
        if (tick >= 32 && tick < 50) {
            return 1.0 - (tick - 32) / 18.0;
        }
        return 0.0;
    }

    private static double oldFlash(int tick, boolean reducedFlash) {
        if (reducedFlash || tick < 32 || tick > 34) {
            return 0.0;
        }
        return 1.0 - (tick - 32) / 3.0;
    }
}
