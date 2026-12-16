package dev.voidcraft.domain.collision;

import static dev.voidcraft.domain.collision.EpisodeFixtures.impact;
import static dev.voidcraft.domain.collision.EpisodeFixtures.lifted;
import static dev.voidcraft.domain.collision.EpisodeFixtures.ontoGround;
import static dev.voidcraft.domain.collision.EpisodeFixtures.report;
import static dev.voidcraft.domain.collision.EpisodeFixtures.ship;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.collision.CollisionConfig;
import dev.voidcraft.model.collision.CollisionCalibration;
import dev.voidcraft.model.space.BlockCell;
import java.util.Set;
import java.util.Optional;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The inspector must read the very witness and solve that created the episode, without solving it again. */
class CollisionDiagnosticsTest {
    @Test
    void duplicateWitnessIsNotPresentedAsAnAcceptedEpisodeUpdate() {
        var book = new ContactEpisodeBook(1, Set.of());
        var ship = ship(7);
        var first = report(impact(ontoGround(ship, 1, 2)));
        book.observe(first, 1, CollisionConfig.GATES_OFF, key -> true);
        book.observe(first, 2, CollisionConfig.GATES_OFF, key -> true);
        String output = String.join("\n", CollisionInspector.inspect(book, ship.ship(), Optional.empty(), 100));
        assertTrue(output.contains("last delivered witness"), output);
        assertTrue(output.contains("discovery, not episode admission"), output);
        assertTrue(output.contains("last book event #647: DUPLICATE_FACT"), output);
    }

    @Test
    void cancellationWithReservedWorkIsNotRetiredUntilItsReceiptArrives() {
        var book = new ContactEpisodeBook(1, Set.of());
        var events = new ArrayList<ContactEpisodeBook.Event>();
        book.useEventObserver(events::add);
        var ship = ship(7);
        book.observe(report(impact(ontoGround(ship, 1, 2))), 1, EpisodeFixtures.OPEN, key -> true);
        var id = book.snapshot().open().get(0).id();
        var reservation = (ContactEpisodeBook.Reserved) book.reserve(id, 2_000, 0, 2);
        book.retire(ship.ship(), 3);
        assertTrue(events.stream().noneMatch(e -> e.kind().name().equals("RETIRED")));
        book.acknowledge(new ContactEpisodeBook.Receipt(reservation.slice(),
                ContactEpisodeBook.Receipt.Outcome.COMMITTED, 2_000, 0, 0, 20, 0, 1), 4);
        var kinds = events.stream().map(e -> e.kind().name()).toList();
        assertTrue(kinds.indexOf("COMMITTED") < kinds.indexOf("RETIRED"), kinds.toString());
    }

    @Test
    void finalCommitIsObservedBeforeRetirementOfASeparatedEpisode() {
        var book = new ContactEpisodeBook(1, Set.of());
        var events = new ArrayList<ContactEpisodeBook.Event>();
        book.useEventObserver(events::add);
        var ship = ship(7);
        book.observe(report(impact(ontoGround(ship, 1, 2))), 1, EpisodeFixtures.OPEN, key -> true);
        var id = book.snapshot().open().get(0).id();
        var reservation = (ContactEpisodeBook.Reserved) book.reserve(id, 2_000, 0, 2);
        book.observe(lifted(ship, 3, 5, 0.5), 3, EpisodeFixtures.OPEN, key -> true);
        book.acknowledge(new ContactEpisodeBook.Receipt(reservation.slice(),
                ContactEpisodeBook.Receipt.Outcome.COMMITTED, 2_000, 0, 0, 20, 0, 1), 4);
        var kinds = events.stream().map(e -> e.kind().name()).toList();
        assertTrue(kinds.indexOf("OPENED") < kinds.indexOf("COMMITTED"));
        assertTrue(kinds.indexOf("COMMITTED") < kinds.indexOf("CLOSED"), kinds.toString());
        assertTrue(kinds.indexOf("CLOSED") < kinds.indexOf("RETIRED"), kinds.toString());
    }

    @Test
    void inspectorExplainsRejectedWitnessWhenNoEpisodeOpened() {
        var book = new ContactEpisodeBook(1, Set.of());
        var ship = ship(7);
        var refused = new CollisionWitnessTracker.Result(CollisionWitnessTracker.Classification.UNCERTAIN_DEFERRED,
                CollisionWitnessTracker.Reason.STALE_FRAME, 12, ship, Optional.empty(), Optional.empty());
        book.observe(report(refused), 1, CollisionConfig.GATES_OFF, key -> true);
        String output = String.join("\n", CollisionInspector.inspect(book, ship.ship(), Optional.empty(), 100));
        assertTrue(output.contains("STALE_FRAME"));
        assertTrue(output.contains("UNCERTAIN_DEFERRED"));
        assertTrue(output.contains("no contact episode"));
    }

    @Test
    void reportsEveryStateTransitionOnceWithoutReportingRestingSteps() {
        var book = new ContactEpisodeBook(1, Set.of());
        var transitions = new ArrayList<ContactEpisodeBook.TransitionNotice>();
        book.useTransitionObserver(transitions::add);
        var ship = ship(7);
        book.observe(report(impact(ontoGround(ship, 1, 2))), 1, CollisionConfig.GATES_OFF, key -> true);
        int count = transitions.size();
        book.observe(EpisodeFixtures.resting(ship, 3, 8), 2, CollisionConfig.GATES_OFF, key -> true);
        assertEquals(count, transitions.size());
        book.observe(lifted(ship, 9, 11, 0.5), 3, CollisionConfig.GATES_OFF, key -> true);
        var episode = book.recentOf(ship.ship()).get(0);
        assertEquals(episode.history().size(), transitions.size());
        assertEquals(episode.history(), transitions.stream().map(ContactEpisodeBook.TransitionNotice::transition)
                .toList());
    }

    @Test
    void retainsClosedEpisodesPerShipDespiteOtherShipsCrashing() {
        var book = new ContactEpisodeBook(1, Set.of());
        var first = ship(7);
        var other = ship(9);
        book.observe(report(impact(ontoGround(first, 1, 2))), 1, CollisionConfig.GATES_OFF, key -> true);
        var id = book.snapshot().open().get(0).id();
        book.observe(lifted(first, 3, 5, 0.5), 2, CollisionConfig.GATES_OFF, key -> true);
        book.observe(report(impact(ontoGround(first, 6, 2))), 3, CollisionConfig.GATES_OFF, key -> true);
        var second = book.snapshot().open().get(0).id();
        book.observe(lifted(first, 8, 10, 0.5), 4, CollisionConfig.GATES_OFF, key -> true);
        for (int i = 0; i < 70; i++) {
            long step = 10 + i * 5L;
            book.observe(report(impact(ontoGround(other, step, 2))), 3 + i * 2L,
                    CollisionConfig.GATES_OFF, key -> true);
            book.observe(lifted(other, step + 2, step + 4, 0.5), 4 + i * 2L,
                    CollisionConfig.GATES_OFF, key -> true);
        }
        assertEquals(id, book.recentOf(first.ship()).get(0).id());
        assertTrue(book.diagnostic(id).isPresent());
        String output = String.join("\n", CollisionInspector.inspect(book, first.ship(), Optional.empty(), 100));
        assertTrue(output.contains(id.text()));
        assertTrue(output.contains(second.text()));
        assertEquals(ContactEpisodeBook.MAX_RECENT_PER_SHIP, book.recentOf(other.ship()).size());
    }

    @Test
    void inspectorNamesConfiguredCalibrationAndTheActualStrongestPatch() {
        var book = new ContactEpisodeBook(1, Set.of());
        var ship = ship(7);
        var impacts = new ArrayList<CollisionWitnessTracker.Result>();
        for (int i = 0; i < 9; i++) {
            impacts.add(impact(ontoGround(ship, 1, i == 8 ? 100 : 1, 0, 0, new BlockCell(i, 0, 0))));
        }
        var config = new CollisionConfig(Set.of(), CollisionConfig.GATES_OFF.dimensions(),
                CollisionConfig.GATES_OFF.caps(), Optional.of(new CollisionCalibration(3, 2, 3, 1000)));
        book.observe(report(impacts, List.of()), 1, config, key -> true);
        String output = String.join("\n", CollisionInspector.inspect(book, ship.ship(), Optional.empty(), 100, config));
        assertTrue(output.contains("configured-calibration=3"), output);
        assertTrue(output.contains("selected-cell-A=cell(8, 0, 0)"), output);
        assertTrue(output.contains("received=9"), output);
        assertTrue(output.contains("ideal-rebound="), output);
    }

    @Test
    void retainsOpeningWitnessAndSolveAfterTheEpisodeCloses() {
        var ship = ship(7);
        var book = new ContactEpisodeBook(1, Set.of());
        var witness = ontoGround(ship, 1, 2.0);
        book.observe(report(impact(witness)), 1, CollisionConfig.GATES_OFF, key -> true);
        var episode = book.snapshot().open().get(0);
        var retained = book.diagnostic(episode.id()).orElseThrow();
        assertEquals(witness, retained.witness());
        assertEquals(2.0, retained.trace().orElseThrow().closingSpeed(), 1.0e-9);
        assertEquals(2_000, retained.trace().orElseThrow().ledger().authorizedJoules().value());
        book.observe(lifted(ship, 3, 5, 0.5), 2, CollisionConfig.GATES_OFF, key -> true);
        assertTrue(book.snapshot().recent().stream().anyMatch(value -> value.id().equals(episode.id())));
        assertEquals(retained, book.diagnostic(episode.id()).orElseThrow());
    }

    @Test
    void inspectorDescribesTheActualSyntheticEpisodeAndItsAccounting() {
        var ship = ship(7);
        var book = new ContactEpisodeBook(1, Set.of());
        book.observe(report(impact(ontoGround(ship, 1, 2))), 1, CollisionConfig.GATES_OFF, key -> true);
        var episode = book.snapshot().open().get(0);
        String output = String.join("\n", CollisionInspector.inspect(book, ship.ship(), Optional.empty(), 100));
        assertTrue(output.contains(episode.id().text()));
        assertTrue(output.contains("witness"));
        assertTrue(output.contains("closing=2.000"));
        assertTrue(output.contains("generated=2000"));
        assertTrue(output.contains("impact=2000 slide=0"));
        assertTrue(output.contains("separated=false"));
        assertTrue(output.contains("released=2000"));
        assertTrue(output.contains("error=0"));
        assertTrue(output.contains("#651"));
        assertTrue(output.contains("cap="));
    }
}
