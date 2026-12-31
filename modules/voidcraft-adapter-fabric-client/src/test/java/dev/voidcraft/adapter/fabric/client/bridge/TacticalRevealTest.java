package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.sensor.ContactProjection;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.station.CommandDomain;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class TacticalRevealTest {
    @Test
    void soundFollowsOneConfirmedDesignationEvenWhenTheHullIsLateOrMotionIsReduced() {
        var reveal = new TacticalReveal();
        assertFalse(reveal.takeSelection(5, 0));
        reveal.request(2, 5, 100);
        assertFalse(reveal.takeSelection(2, 120));
        assertFalse(reveal.takeSelection(-1, 130));
        assertTrue(reveal.takeSelection(5, 230));
        assertFalse(reveal.takeSelection(5, 245));
        assertEquals(170, reveal.lead(5, 270, false));
        reveal.request(5, 0, 300);
        assertEquals(0, reveal.lead(7, 460, true));
        assertTrue(reveal.takeSelection(7, 460));
        assertFalse(reveal.takeSelection(7, 461));
    }

    @Test
    void repeatedSupersededStaleAndOtherSeatPicksStaySilent() {
        var reveal = new TacticalReveal();
        reveal.request(2, 2, 10);
        assertFalse(reveal.takeSelection(2, 20));
        reveal.request(2, 5, 30);
        reveal.request(2, 8, 40);
        assertFalse(reveal.takeSelection(5, 60));
        assertTrue(reveal.takeSelection(8, 120));
        reveal.request(8, 0, 130);
        assertFalse(reveal.takeSelection(8, 150));
        assertFalse(reveal.takeSelection(10, 1131));
        reveal.request(8, 10, 1200);
        reveal.clear();
        assertFalse(reveal.takeSelection(10, 1250));
        assertEquals(0, reveal.lead(10, 1250, false));
    }

    @Test
    void headerPreviewNeedsTheExactTrackedContactWithinTheReportWindow() {
        assertTrue(TacticalReveal.current(5, 5, ContactState.TRACKED, 35, 5));
        assertFalse(TacticalReveal.current(5, 2, ContactState.TRACKED, 0, 1));
        assertFalse(TacticalReveal.current(5, 5, ContactState.DEGRADED, 0, 1));
        assertFalse(TacticalReveal.current(5, 5, ContactState.TRACKED, 35, 6));
        assertFalse(TacticalReveal.current(5, 5, ContactState.TRACKED, 0, -1));
        assertFalse(TacticalReveal.current(0, 0, ContactState.TRACKED, 0, 0));
    }

    @Test
    void incomingBadgeCanOnlyUseThePickedContactsCurrentTier() {
        var old = new ContactProjection(new ContactToken(2), ContactState.TRACKED, ScanTier.DEEP, Confidence.FULL,
                1, Provenance.OWN_SENSORS, Set.of(CommandDomain.WEAPONS), List.of());
        var next = new ContactProjection(new ContactToken(5), ContactState.TRACKED, ScanTier.BETTER, Confidence.FULL,
                35, Provenance.OWN_SENSORS, Set.of(CommandDomain.WEAPONS), List.of());
        assertEquals(ScanTier.BETTER, TacticalReveal.previewTier(5, List.of(old, next), 5));
        assertNull(TacticalReveal.previewTier(5, List.of(old), 0));
        assertNull(TacticalReveal.previewTier(5, List.of(old, next), 6));
        assertNull(TacticalReveal.previewTier(0, List.of(old, next), 0));
        var reveal = new TacticalReveal();
        reveal.request(2, 5, 100);
        assertFalse(reveal.takeSelection(old, 0, 110));
        assertFalse(reveal.takeSelection(next, 6, 120));
        assertTrue(reveal.takeSelection(next, 5, 140));
        assertFalse(reveal.takeSelection(next, 5, 160));
    }

    @Test
    void previewOnlyTheExplicitPickWhileWaitingForTheServer() {
        var reveal = new TacticalReveal();
        reveal.request(2, 5, 100);
        assertEquals(5, reveal.preview(2, 101));
        assertEquals(5, reveal.preview(-1, 222));
        assertEquals(0, reveal.preview(4, 240));
        assertEquals(0, reveal.preview(2, 1101));
        reveal.request(2, 0, 400);
        assertEquals(0, reveal.preview(2, 420));
        reveal.request(2, 5, 500);
        reveal.lead(5, 620, false);
        assertEquals(0, reveal.preview(-1, 625));
    }

    @Test
    void lateMapPickCannotFlashThePreviousShipsOrdersWhenTheProjectorReachesItsLimit() {
        var reveal = new TacticalReveal();
        reveal.request(2, 1, 100);
        assertEquals(250, reveal.warming(2, 351, false));
        assertEquals(1, reveal.preview(2, 351));
        assertEquals(250, reveal.warming(-1, 670, false));
        assertEquals(-1, reveal.warming(1, 700, false));
        assertEquals(250, reveal.lead(1, 700, false));
        assertEquals(0, reveal.preview(2, 701));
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
