package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class TacticalRevealTest {
    @Test
    void exactPickSurvivesAnEmptyFrameButDoesNotReplay() {
        var reveal = new TacticalReveal();
        reveal.request(1, 5, 100);
        assertEquals(0, reveal.lead(-1, 155, false));
        assertEquals(172, reveal.lead(5, 272, false));
        assertEquals(0, reveal.lead(5, 305, false));
    }

    @Test
    void cycleRequiresAnActualChangeAndLimitsSkippedFrames() {
        var reveal = new TacticalReveal();
        reveal.request(1, 0, 100);
        assertEquals(0, reveal.lead(1, 121, false));
        assertEquals(250, reveal.lead(3, 550, false));
    }

    @Test
    void unsolicitedAndExpiredSelectionsStartAtZero() {
        var reveal = new TacticalReveal();
        assertEquals(0, reveal.lead(3, 100, false));
        reveal.request(3, 4, 150);
        assertEquals(0, reveal.lead(4, 1151, false));
        reveal.request(4, 6, 1200);
        assertEquals(0, reveal.lead(6, 1300, true));
        assertEquals(0, reveal.lead(6, 1301, false));
    }

    @Test
    void mostRecentPickWinsEvenIfThePreviousReplyIsInFlight() {
        var reveal = new TacticalReveal();
        reveal.request(3, 4, 100);
        reveal.request(3, 5, 150);
        assertEquals(0, reveal.lead(4, 181, false));
        assertEquals(95, reveal.lead(5, 245, false));
    }
}
