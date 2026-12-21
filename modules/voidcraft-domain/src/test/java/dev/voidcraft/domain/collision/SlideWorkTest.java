package dev.voidcraft.domain.collision;

import static dev.voidcraft.domain.collision.EpisodeFixtures.impact;
import static dev.voidcraft.domain.collision.EpisodeFixtures.ontoGround;
import static dev.voidcraft.domain.collision.EpisodeFixtures.report;
import static dev.voidcraft.domain.collision.EpisodeFixtures.ship;
import static dev.voidcraft.domain.collision.EpisodeFixtures.sliding;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.collision.ContactEpisodeBook.EventKind;
import dev.voidcraft.model.collision.CollisionConfig;
import dev.voidcraft.model.collision.CollisionDimension;
import dev.voidcraft.model.collision.CollisionGate;
import dev.voidcraft.model.collision.EpisodeRecord;
import dev.voidcraft.model.collision.WorkLedger;
import dev.voidcraft.model.ship.ShipHandle;
import java.util.EnumSet;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Issue #676 (C9): sliding work is admitted only from measured slip, measured normal force and measured loss. */
class SlideWorkTest {
    private static final ShipHandle A = ship(7);
    private static final CollisionConfig SCRAPES = new CollisionConfig(
            EnumSet.of(CollisionGate.SHIP_TERRAIN_DAMAGE, CollisionGate.SCRAPE_DAMAGE),
            EnumSet.allOf(CollisionDimension.class), CollisionConfig.GATES_OFF.caps(), Optional.empty());

    private static ContactEpisodeBook opened(CollisionConfig config) {
        var book = new ContactEpisodeBook(1, Set.of());
        book.observe(report(impact(ontoGround(A, 1, 5.0))), 1, config, ship -> true);
        return book;
    }

    @Test
    void responseSharingCountsPartnersAndNotDuplicateSamples() {
        var book = new ContactEpisodeBook(1, Set.of());
        var cell = new dev.voidcraft.model.space.BlockCell(0, 0, 0);
        var ab = impact(EpisodeFixtures.shipOnShip(A, ship(8), 1, 30, 64, cell));
        var ac = impact(EpisodeFixtures.shipOnShip(A, ship(9), 1, 30, 64, cell));
        book.observe(EpisodeFixtures.report(java.util.List.of(ac, ab, ab), java.util.List.of()),
                1, EpisodeFixtures.OPEN, key -> true);
        var pairs = book.snapshot().open();
        assertEquals(2, pairs.size());
        for (var pair : pairs) {
            var diagnostic = book.diagnostic(pair.id()).orElseThrow();
            assertEquals(2, diagnostic.limit().pairs());
            var split = ImpactBudget.measure(diagnostic);
            assertTrue(split.normal() > 0);
            assertTrue(split.normal() + split.slide() <= split.loss() / 2);
        }
    }

    @Test
    void anOpeningSlideKeepsItsMeasuredTangentialLossSeparate() {
        var witness = sliding(A, 2, 30, 29, 9_810);
        var measured = ImpactBudget.measure(witness, 0, ImpactBudget.Limit.SINGLE);
        assertEquals(29_500, measured.slide());
        assertEquals(0, measured.normal());
        assertTrue(measured.loss() >= measured.slide());
        assertEquals(measured.slide() / 2, ImpactBudget.measure(witness, 0,
                new ImpactBudget.Limit(2, Long.MAX_VALUE)).slide());
    }

    @Test
    void aSlipThatLosesSpeedAdmitsFrictionTimesNormalTimesDistance() {
        var book = opened(SCRAPES);
        long before = book.snapshot().open().get(0).ledger().generated();
        // 30 m/s slip, pressed with 9,810 N s over a 0.05 s step (196 kN), slowing to 29 m/s: 29,500 J lost.
        book.observe(report(impact(sliding(A, 2, 30, 29, 9_810))), 2, SCRAPES, ship -> true);
        EpisodeRecord episode = book.snapshot().open().get(0);
        long slide = episode.ledger().generated() - before;
        // mu * F * s = 0.45 * 196,200 * 1.5 = 132,435 J, capped at the measured 29,500 J.
        assertEquals(29_500, slide);
        assertEquals(EpisodeRecord.EntryType.SLIDE, episode.entries().get(episode.entries().size() - 1).type());
        assertEquals(1, book.snapshot().counts().getOrDefault(EventKind.SLIDE_PENDING, 0L));
    }

    @Test
    void aMissingSlideSurfaceOnlyRetiresTheUnspentFrictionAfterNormalSettlement() {
        var book = opened(SCRAPES);
        book.observe(report(impact(sliding(A, 2, 30, 29, 9_810))), 2, SCRAPES, ship -> true);
        var both = book.snapshot().open().get(0);
        book.lostSlide(both, 0);
        assertEquals(both.ledger(), book.snapshot().open().get(0).ledger());
        book.finishNormal(both.id(), 0);
        var slip = book.snapshot().open().get(0);
        assertEquals(29_500, slip.ledger().pending());
        book.refuseSeparatedSlide(slip, 0);
        assertEquals(slip.ledger(), book.snapshot().open().get(0).ledger());
        book.lostSlide(slip, 0);
        book.lostSlide(slip, 0);
        var settled = book.snapshot().open().get(0).ledger();
        assertEquals(0, settled.pending());
        assertEquals(29_500, settled.released(WorkLedger.ReleaseReason.RESISTED));
        assertEquals(0, settled.consumed());
    }

    @Test
    void noSlipOrNoMeasuredLossAdmitsNothing() {
        var book = opened(SCRAPES);
        long before = book.snapshot().open().get(0).ledger().generated();
        for (long step = 2; step < 400; step++) {
            book.observe(report(impact(sliding(A, step, 0, 0, 9_810))), step, SCRAPES, ship -> true);
        }
        book.observe(report(impact(sliding(A, 400, 30, 30, 9_810))), 400, SCRAPES, ship -> true);
        book.observe(report(impact(sliding(A, 401, 30, 31, 9_810))), 401, SCRAPES, ship -> true);
        assertEquals(before, book.snapshot().open().get(0).ledger().generated());
        assertEquals(0, book.snapshot().counts().getOrDefault(EventKind.SLIDE_PENDING, 0L));
    }

    @Test
    void withTheGateOffSlideWorkIsReleasedAndTheLedgerBalances() {
        var off = EpisodeFixtures.OPEN;
        var book = opened(off);
        book.observe(report(impact(sliding(A, 2, 30, 29, 9_810))), 2, off, ship -> true);
        WorkLedger ledger = book.snapshot().open().get(0).ledger();
        assertEquals(29_500, ledger.released(WorkLedger.ReleaseReason.GATE_OFF));
        assertEquals(ledger.generated(), ledger.pending() + ledger.reserved() + ledger.consumed()
                + ledger.releasedTotal());
        assertTrue(book.snapshot().counts().getOrDefault(EventKind.SLIDE_GATED, 0L) > 0);
    }

    @Test
    void aGrazeThatOpensAndPartsInOneStepAdmitsItsSlipThere() {
        // A glancing first contact that slides 30 to 29 m/s in the step it opens, then parts: the live ship graze of
        // Issue #676, whose only step was its first. Its slide must be admitted in that step or never.
        var book = new ContactEpisodeBook(1, Set.of());
        book.observe(report(impact(sliding(A, 1, 30, 29, 9_810))), 1, SCRAPES, ship -> true);
        EpisodeRecord episode = book.snapshot().open().get(0);
        assertEquals(EpisodeRecord.EntryType.SLIDE, episode.entries().get(episode.entries().size() - 1).type());
        assertEquals(29_500, episode.entries().get(episode.entries().size() - 1).joules());
        assertEquals(1, book.snapshot().counts().getOrDefault(EventKind.SLIDE_PENDING, 0L));
        // The live Strake drop refused "OBSERVED -> PLANNED": slide work alone validates the episode for reserving.
        assertEquals(dev.voidcraft.model.collision.EpisodeState.VALIDATED, episode.state());
        var reservation = book.reserve(episode.id(), episode.ledger().pending(), 0, 2);
        assertTrue(!(reservation instanceof ContactEpisodeBook.ReserveRefused), reservation.toString());
    }

    @Test
    void anAdmittedImpactHandsItsHullOneCrewPulseOnce() {
        // Issue #681 (D5): the crew aboard feel the hull's own measured change across the response.
        var book = opened(SCRAPES);
        var pulses = book.drainCrewPulses();
        assertEquals(1, pulses.size(), pulses.toString());
        assertEquals(A.ship(), pulses.get(0).ship());
        assertEquals(1, pulses.get(0).pulse().pulse());
        assertTrue(book.drainCrewPulses().isEmpty());
    }
}
