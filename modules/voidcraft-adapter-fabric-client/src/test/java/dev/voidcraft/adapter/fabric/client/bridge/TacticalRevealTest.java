package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class TacticalRevealTest {
    @Test
    void previewOnlyTheExplicitPickWhileWaitingForTheServer() {
        var reveal = new TacticalReveal();
        reveal.request(2, 5, 100);
        assertEquals(5, reveal.preview(2, 101));
        assertEquals(5, reveal.preview(-1, 222));
        assertEquals(0, reveal.preview(4, 240));
        assertEquals(0, reveal.preview(2, 351));
        reveal.request(2, 0, 400);
        assertEquals(0, reveal.preview(2, 420));
        reveal.request(2, 5, 500);
        reveal.lead(5, 620, false);
        assertEquals(0, reveal.preview(-1, 625));
    }

    @Test
    void lightTheProjectorWhileWaitingButNeverStartTheHullWithoutItsReply() {
        var reveal = new TacticalReveal();
        reveal.request(2, 5, 100);
        assertEquals(80, reveal.warming(2, 180, false));
        assertEquals(95, reveal.warming(-1, 195, false));
        assertEquals(-1, reveal.warming(2, 200, true));
        assertEquals(-1, reveal.warming(5, 210, false));
        assertEquals(110, reveal.lead(5, 210, false));
        assertEquals(-1, reveal.warming(-1, 225, false));
        reveal.request(5, 0, 300);
        assertEquals(-1, reveal.warming(5, 551, false));
        reveal.request(5, 5, 600);
        assertEquals(-1, reveal.warming(5, 650, false));
    }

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
