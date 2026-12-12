package dev.voidcraft.domain.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.collision.CollisionWitnessTracker.Reason;
import dev.voidcraft.domain.collision.ContactEpisodeBook.Event;
import dev.voidcraft.domain.collision.ContactEpisodeBook.EventKind;
import dev.voidcraft.model.collision.CollisionConfig;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

class CollisionStatisticsTest {
    @Test
    void committedEnergySaturatesInsteadOfWrapping() {
        var stats = new CollisionStatistics();
        for (int i = 0; i < 9_224; i++) {
            stats.event(new Event(i, EventKind.COMMITTED, Optional.empty(), 1_000_000_000_000_000L, ""));
        }
        assertEquals(Long.MAX_VALUE, stats.snapshot().committedJoules());
        assertTrue(stats.snapshot().committedJoulesOverflow());
    }

    @Test
    void aReceiptThatExceedsItsReservationCountsAsALedgerMismatch() {
        var stats = new CollisionStatistics();
        var book = new ContactEpisodeBook(1, Set.of());
        book.useEventObserver(stats::event);
        var report = EpisodeFixtures.report(EpisodeFixtures.impact(EpisodeFixtures.ontoGround(
                EpisodeFixtures.ship(7), 1, 2)));
        book.observe(report, 1, EpisodeFixtures.OPEN, key -> true);
        var id = book.snapshot().open().get(0).id();
        var reserved = (ContactEpisodeBook.Reserved) book.reserve(id, 2_000, 0, 2);
        book.acknowledge(new ContactEpisodeBook.Receipt(reserved.slice(),
                ContactEpisodeBook.Receipt.Outcome.COMMITTED, 2_001, 0, 0, 0, 0, 1), 3);
        assertEquals(1, stats.snapshot().events().entrySet().stream()
                .filter(e -> e.getKey().name().equals("LEDGER_MISMATCH")).mapToLong(Map.Entry::getValue).sum());
    }

    @Test
    void observesEventsProducedByTheRealEpisodeBook() {
        var stats = new CollisionStatistics();
        var book = new ContactEpisodeBook(1, Set.of());
        book.useEventObserver(stats::event);
        var witness = EpisodeFixtures.ontoGround(EpisodeFixtures.ship(7), 1, 2);
        var report = EpisodeFixtures.report(EpisodeFixtures.impact(witness));
        stats.report(report);
        book.observe(report, 1, CollisionConfig.GATES_OFF, key -> true);
        book.observe(report, 2, CollisionConfig.GATES_OFF, key -> true);
        assertEquals(1, stats.snapshot().events().get(EventKind.OPENED));
        assertEquals(1, stats.snapshot().events().get(EventKind.DUPLICATE_FACT));
    }

    @Test
    void countsReportsAndEventsAndResetStartsANewWindow() {
        CollisionStatistics stats = new CollisionStatistics();
        stats.report(new CollisionWitnessTracker.Report(List.of(), Map.of(Reason.STALE_FRAME, 2),
                3, 7, 11, 0, 0, List.of(), 0, 0, List.of()));
        stats.event(new Event(4, EventKind.OPENED, Optional.empty(), 0, ""));
        stats.event(new Event(4, EventKind.DUPLICATE_FACT, Optional.empty(), 0, ""));
        stats.event(new Event(5, EventKind.COMMITTED, Optional.empty(), 123, ""));
        stats.endTick(1_000_000, 50_000_000);
        var snapshot = stats.snapshot();
        assertEquals(3, snapshot.candidatePairs());
        assertEquals(7, snapshot.sweeps());
        assertEquals(11, snapshot.cellsSampled());
        assertEquals(2, snapshot.reasons().get(Reason.STALE_FRAME));
        assertEquals(1, snapshot.events().get(EventKind.OPENED));
        assertEquals(1, snapshot.events().get(EventKind.DUPLICATE_FACT));
        assertEquals(123, snapshot.committedJoules());
        assertEquals(1_000_000, snapshot.tickNanos()[0]);
        assertEquals(50_000_000, snapshot.serverTickNanos()[0]);
        stats.reset();
        assertEquals(0, stats.snapshot().candidatePairs());
        assertEquals(0, stats.snapshot().tickNanos().length);
    }
}
