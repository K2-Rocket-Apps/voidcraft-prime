package dev.voidcraft.client.transporter;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.audio.CombatCue;
import java.util.ArrayList;
import java.util.List;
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
        assertEquals(0.0, TransportEffectTimeline.sourceColumn(20, true), "the beam goes when it is aborted");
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
}
