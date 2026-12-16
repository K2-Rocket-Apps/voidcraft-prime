package dev.voidcraft.domain.collision;

import static dev.voidcraft.domain.collision.EpisodeFixtures.OPEN;
import static dev.voidcraft.domain.collision.EpisodeFixtures.impact;
import static dev.voidcraft.domain.collision.EpisodeFixtures.lifted;
import static dev.voidcraft.domain.collision.EpisodeFixtures.ontoGround;
import static dev.voidcraft.domain.collision.EpisodeFixtures.pose;
import static dev.voidcraft.domain.collision.EpisodeFixtures.report;
import static dev.voidcraft.domain.collision.EpisodeFixtures.resting;
import static dev.voidcraft.domain.collision.EpisodeFixtures.ship;
import static dev.voidcraft.domain.collision.EpisodeFixtures.shipOnShip;
import static dev.voidcraft.domain.collision.EpisodeFixtures.touching;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.collision.CollisionWitnessTracker.Pose;
import dev.voidcraft.domain.collision.CollisionWitnessTracker.Result;
import dev.voidcraft.domain.collision.ContactEpisodeBook.Ack;
import dev.voidcraft.domain.collision.ContactEpisodeBook.EventKind;
import dev.voidcraft.domain.collision.ContactEpisodeBook.Receipt;
import dev.voidcraft.domain.collision.ContactEpisodeBook.Reserved;
import dev.voidcraft.model.collision.CollisionConfig;
import dev.voidcraft.model.collision.CollisionCaps;
import dev.voidcraft.model.collision.EpisodeRecord;
import dev.voidcraft.model.collision.EpisodeState;
import dev.voidcraft.model.collision.WorkLedger;
import dev.voidcraft.model.collision.WorkLedger.ReleaseReason;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Issue #647, A4: the contact episode book's state machine, identities, separation and joule ledger. */
class ContactEpisodeBookTest {

    private static final ShipHandle A = ship(7);
    private static final ShipHandle B = ship(9);
    private static final ShipHandle C = ship(11);

    private static ContactEpisodeBook book() {
        return new ContactEpisodeBook(1, Set.of());
    }

    private static void observe(ContactEpisodeBook book, CollisionWitnessTracker.Report report, long tick,
            CollisionConfig config) {
        book.observe(report, tick, config, ship -> true);
    }

    private static List<EpisodeRecord> all(ContactEpisodeBook book) {
        List<EpisodeRecord> all = new ArrayList<>(book.snapshot().recent());
        all.addAll(book.snapshot().open());
        return all;
    }

    private static long count(ContactEpisodeBook book, EventKind kind) {
        return book.snapshot().counts().getOrDefault(kind, 0L);
    }

    @Test
    void aShipHoldingARecoveryGrantIsWatchedSoTheGrantCanSettle() {
        ContactEpisodeBook book = book();
        assertTrue(book.watched().isEmpty());
        book.authorizations().recover(A.ship(), dev.voidcraft.model.collision.ContactAuthorization.Cause.CREATED, 1);
        assertEquals(Set.of(A.ship()), book.watched());
    }

    @Test
    void oneSteadyContactOverTenThousandStepsMintsOnePulse() {
        ContactEpisodeBook book = book();
        observe(book, report(impact(ontoGround(A, 1, 2.0))), 1, OPEN);
        long tick = 2;
        for (long callback = 2; callback <= 10_001; callback += 30) {
            long last = Math.min(callback + 29, 10_001);
            CollisionWitnessTracker.Report resting = resting(A, callback, last);
            List<Result> results = new ArrayList<>(resting.results());
            // Solver correction, gravity support, sleep and wake: now and then a "validated" witness of the resting
            // pair. Not one of them may mint work.
            if (callback % 300 == 2) {
                results.add(impact(ontoGround(A, callback, 1.5)));
            }
            observe(book, report(results, resting.poses()), tick++, OPEN);
        }
        EpisodeRecord episode = book.snapshot().open().get(0);
        assertEquals(1, book.snapshot().open().size());
        assertEquals(1, episode.pulses());
        assertEquals(2_000, episode.ledger().generated());
        assertEquals(2_000, episode.ledger().pending());
        assertTrue(episode.continuing() >= 30, "the resting witnesses were counted, not minted");
        assertEquals(1, count(book, EventKind.PULSE_PENDING));
        assertFalse(episode.separated());
    }

    @Test
    void aReleaseAndReimpactIsANewEpisodeButJitterIsNot() {
        ContactEpisodeBook book = book();
        observe(book, report(impact(ontoGround(A, 1, 2.0))), 1, CollisionConfig.GATES_OFF);
        // Two steps 0.5 m up, then down again: not three consecutive steps apart, so the same episode.
        observe(book, lifted(A, 2, 3, 0.5), 2, CollisionConfig.GATES_OFF);
        observe(book, resting(A, 4, 6), 3, CollisionConfig.GATES_OFF);
        observe(book, report(impact(ontoGround(A, 7, 2.0))), 4, CollisionConfig.GATES_OFF);
        assertEquals(1, all(book).size());
        assertEquals(1, all(book).get(0).pulses());
        // Jitter below the separation distance never separates, however long.
        observe(book, lifted(A, 8, 200, 0.05), 5, CollisionConfig.GATES_OFF);
        assertEquals(1, book.snapshot().open().size());
        // A genuine lift: three steps more than 0.1 m apart closes it.
        observe(book, lifted(A, 201, 203, 0.5), 6, CollisionConfig.GATES_OFF);
        assertEquals(0, book.snapshot().open().size());
        EpisodeRecord first = book.snapshot().recent().get(0);
        assertEquals(EpisodeState.CLOSED, first.state());
        // The second crash is a new episode with a new identity and its own pulse.
        observe(book, report(impact(ontoGround(A, 204, 3.0))), 7, CollisionConfig.GATES_OFF);
        EpisodeRecord second = book.snapshot().open().get(0);
        assertNotEquals(first.id(), second.id());
        assertEquals(4_500, second.ledger().generated());
        assertEquals(2, count(book, EventKind.OPENED));
    }

    @Test
    void aStepWithoutPosesNeitherSeparatesNorTouches() {
        ContactEpisodeBook book = book();
        observe(book, report(impact(ontoGround(A, 1, 2.0))), 1, OPEN);
        // Apart on steps 3 and 4, nothing for step 5 (an overrun), apart on 6 and 7: never three consecutive.
        observe(book, lifted(A, 3, 4, 0.5), 2, OPEN);
        observe(book, lifted(A, 6, 7, 0.5), 3, OPEN);
        assertEquals(1, book.snapshot().open().size());
        observe(book, lifted(A, 8, 8, 0.5), 4, OPEN);
        assertTrue(book.snapshot().open().get(0).separated(), "steps 6, 7 and 8 are consecutive");
    }

    @Test
    void timescaleSkipsMintNothingOverTwoThousandTicks() {
        ContactEpisodeBook book = book();
        observe(book, report(impact(ontoGround(A, 1, 2.0))), 1, OPEN);
        long callback = 2;
        for (long tick = 2; tick <= 2_001; tick++) {
            if (tick % 10 != 0) {
                // A skipped simulation tick runs no P1: the book sees nothing at all.
                continue;
            }
            // One admitted tick in ten: its ring overran (no poses) every other time, else a burst of rest.
            if (tick % 20 == 0) {
                observe(book, report(), tick, OPEN);
            } else {
                observe(book, resting(A, callback, callback + 29), tick, OPEN);
            }
            callback += 30;
        }
        assertEquals(1, all(book).size(), "the episode stayed open or closed once");
        assertEquals(1, all(book).get(0).pulses());
        assertEquals(1, count(book, EventKind.PULSE_PENDING));
    }

    @Test
    void replaysOutOfOrderReportsStaleEpochsAndEarlierStepsChangeNothing() {
        ContactEpisodeBook book = book();
        CollisionWitnessTracker.Report first = report(impact(ontoGround(A, 10, 2.0)));
        observe(book, first, 1, OPEN);
        List<EpisodeRecord> before = book.snapshot().open();
        observe(book, first, 2, OPEN);
        observe(book, report(impact(ontoGround(A, 9, 5.0))), 3, OPEN);
        observe(book, report(impact(ontoGround(ship(7, 1), 8, 5.0))), 4, OPEN);
        assertEquals(before.get(0).ledger(), book.snapshot().open().get(0).ledger());
        assertEquals(1, book.snapshot().open().get(0).pulses());
        assertTrue(count(book, EventKind.DUPLICATE_FACT) >= 3);
        // A later epoch of the same ship continues the episode; an older one after it is stale.
        observe(book, report(touching(ship(7, 3), Optional.empty(), 12)), 5, OPEN);
        observe(book, report(touching(ship(7, 2), Optional.empty(), 13)), 6, OPEN);
        assertEquals(3, book.snapshot().open().get(0).a().epoch().value());
        assertEquals(1, count(book, EventKind.STALE_EPOCH));
        // A closed episode's late fact cannot open another.
        observe(book, lifted(ship(7, 3), 14, 16, 1.0), 7, OPEN);
        assertTrue(book.snapshot().open().get(0).separated());
        observe(book, report(impact(ontoGround(ship(7, 3), 14, 4.0))), 8, OPEN);
        assertEquals(1, all(book).size());
    }

    @Test
    void shuffledDuplicatedStreamsEndInTheSameState() {
        List<CollisionWitnessTracker.Report> canonical = stream();
        ContactEpisodeBook reference = book();
        long tick = 1;
        for (CollisionWitnessTracker.Report report : canonical) {
            observe(reference, report, tick++, OPEN);
        }
        Random random = new Random(647);
        for (int trial = 0; trial < 200; trial++) {
            ContactEpisodeBook book = book();
            tick = 1;
            for (CollisionWitnessTracker.Report report : canonical) {
                List<Result> results = new ArrayList<>(report.results());
                List<Pose> poses = new ArrayList<>(report.poses());
                if (random.nextBoolean() && !results.isEmpty()) {
                    results.add(results.get(random.nextInt(results.size())));
                }
                Collections.shuffle(results, random);
                Collections.shuffle(poses, random);
                CollisionWitnessTracker.Report shuffled = report(results, poses);
                observe(book, shuffled, tick, OPEN);
                if (random.nextInt(4) == 0) {
                    observe(book, shuffled, tick, OPEN);
                }
                tick++;
            }
            assertEquals(records(reference), records(book), "trial " + trial);
        }
    }

    private static List<String> records(ContactEpisodeBook book) {
        List<String> lines = new ArrayList<>();
        for (EpisodeRecord record : all(book)) {
            lines.add(record.id() + " " + record.state() + " " + record.ledger() + " " + record.pulses() + " "
                    + record.patches() + " " + record.first() + " " + record.separated());
        }
        return lines;
    }

    /** A three-body, two-patch stream: A-B with two patches, A on the ground, B against C, then separations. */
    private static List<CollisionWitnessTracker.Report> stream() {
        List<CollisionWitnessTracker.Report> reports = new ArrayList<>();
        reports.add(report(List.of(impact(shipOnShip(A, B, 1, 4.0, 70, new BlockCell(0, 0, 0))),
                impact(shipOnShip(A, B, 1, 4.0, 70, new BlockCell(0, 3, 0))),
                impact(ontoGround(A, 1, 2.0)), impact(shipOnShip(B, C, 1, 1.0, 90, new BlockCell(0, 1, 0)))),
                List.of()));
        reports.add(report(List.of(touching(A, Optional.of(B), 2), touching(B, Optional.of(C), 2)),
                List.of(pose(A, 2, 0, 64, 0), pose(B, 2, 1, 70, 0))));
        reports.add(report(List.of(), List.of(pose(A, 3, -1, 64, 0), pose(B, 3, 1, 70, 0), pose(C, 3, 2, 90, 0),
                pose(A, 4, -1, 64, 0), pose(B, 4, 1, 70, 0), pose(C, 4, 2, 90, 0),
                pose(A, 5, -1, 64, 0), pose(B, 5, 1, 70, 0), pose(C, 5, 2, 90, 0))));
        return reports;
    }

    @Test
    void theMostLoadedPatchIsKeptEvenPastThePatchCap() {
        ContactEpisodeBook book = book();
        List<Result> results = new ArrayList<>();
        for (int i = 0; i < EpisodeRecord.MAX_PATCHES + 1; i++) {
            // The last cell, under the centre of mass, meets the ground fastest (a flat keel landing with a roll).
            results.add(impact(ontoGround(A, 10, i == EpisodeRecord.MAX_PATCHES ? 30 : 10, 0, 0,
                    new BlockCell(i - EpisodeRecord.MAX_PATCHES, 0, 0))));
        }
        observe(book, report(results, List.of()), 1, OPEN);
        EpisodeRecord episode = book.snapshot().open().get(0);
        BlockCell loaded = new BlockCell(0, 0, 0);
        assertEquals(EpisodeRecord.MAX_PATCHES, episode.patches().size());
        assertEquals(new BlockCell(-EpisodeRecord.MAX_PATCHES, 0, 0), episode.patches().get(0).cellA(),
                "the opening patch stays first");
        assertEquals(loaded, book.diagnostic(episode.id()).orElseThrow().witness().bodyA().cell());
        assertTrue(episode.patches().stream().anyMatch(patch -> patch.cellA().equals(loaded)),
                "the witness the work was measured on is one of the episode's patches");
    }

    @Test
    void threeBodiesAndTwoPatchesAreSeparateBoundedEpisodes() {
        ContactEpisodeBook book = book();
        long tick = 1;
        for (CollisionWitnessTracker.Report report : stream()) {
            observe(book, report, tick++, OPEN);
        }
        List<EpisodeRecord> episodes = all(book);
        assertEquals(3, episodes.size());
        EpisodeRecord ab = episodes.stream().filter(e -> e.id().b().equals(Optional.of(B.ship()))).findFirst()
                .orElseThrow();
        EpisodeRecord ground = episodes.stream().filter(e -> e.id().terrain()).findFirst().orElseThrow();
        EpisodeRecord bc = episodes.stream().filter(e -> e.id().a().equals(B.ship())).findFirst().orElseThrow();
        assertEquals(2, ab.patches().size());
        assertEquals(new BlockCell(0, 0, 0), ab.patches().get(0).cellA());
        // Two patches of one step are not two crashes: the larger patch's work, never the sum (A3's caution).
        assertEquals(1, ab.entries().size());
        assertEquals(2, ab.entries().get(0).patches());
        assertEquals(ab.entries().get(0).joules(), ab.ledger().generated());
        assertTrue(ab.ledger().generated() <= 4_000, "at most the pair's ideal loss, " + ab.ledger().generated());
        assertEquals(2_000, ground.ledger().generated());
        assertEquals(EpisodeState.VALIDATED, ground.state(), "A rests on the ground while it leaves B");
        assertTrue(ab.separated() || ab.state() == EpisodeState.CLOSED);
        assertFalse(bc.separated(), "C was posed but B's anchor stayed at C");
        // A is in two episodes at once (with B and with the ground), each with its own identity.
        assertNotEquals(ab.id(), ground.id());
    }

    @Test
    void reservationsSettleExactlyOnceAndTheLedgerAlwaysBalances() {
        ContactEpisodeBook book = book();
        observe(book, report(impact(ontoGround(A, 1, 2.0))), 1, OPEN);
        EpisodeRecord episode = book.snapshot().open().get(0);
        Reserved first = assertInstanceOf(Reserved.class, book.reserve(episode.id(), 500, 300, 2));
        assertEquals(EpisodeState.PLANNED, book.snapshot().open().get(0).state());
        assertInstanceOf(ContactEpisodeBook.ReserveRefused.class, book.reserve(episode.id(), 2_000, 0, 2));
        // P8 commits part of it.
        Receipt partial = new Receipt(first.slice(), Receipt.Outcome.COMMITTED, 400, 300, 0, 4, 3, 1);
        assertEquals(Ack.Outcome.APPLIED, book.acknowledge(partial, 3).outcome());
        assertEquals(Ack.Outcome.DUPLICATE, book.acknowledge(partial, 3).outcome());
        WorkLedger ledger = book.snapshot().open().get(0).ledger();
        assertEquals(new WorkLedger(2_000, 1_300, 0, 700, java.util.Map.of()), ledger);
        assertEquals(EpisodeState.PARTIALLY_PENDING, book.snapshot().open().get(0).state());
        EpisodeRecord.Slice settled = book.snapshot().open().get(0).slices().get(0);
        assertEquals(1, settled.calibrationVersion());
        // A receipt that does not fit its reservation is refused without a change.
        Reserved second = assertInstanceOf(Reserved.class, book.reserve(episode.id(), 600, 0, 4));
        assertEquals(Ack.Outcome.REJECTED, book.acknowledge(
                new Receipt(second.slice(), Receipt.Outcome.COMMITTED, 601, 0, 0, 0, 0, 0), 5).outcome());
        assertEquals(Ack.Outcome.REJECTED, book.acknowledge(new Receipt(
                new ContactEpisodeBook.SliceRef(episode.id(), 99), Receipt.Outcome.ROLLED_BACK, 0, 0, 0, 0, 0, 0),
                5).outcome());
        assertEquals(600, book.snapshot().open().get(0).ledger().reserved());
        // Rolled back: the work is pending again, never consumed.
        assertEquals(Ack.Outcome.APPLIED, book.acknowledge(
                new Receipt(second.slice(), Receipt.Outcome.ROLLED_BACK, 0, 0, 0, 0, 0, 0), 6).outcome());
        assertEquals(1_300, book.snapshot().open().get(0).ledger().pending());
        // A protection refuses the next one: released by name.
        Reserved third = assertInstanceOf(Reserved.class, book.reserve(episode.id(), 1_000, 300, 7));
        book.acknowledge(new Receipt(third.slice(), Receipt.Outcome.REFUSED, 0, 0, 0, 0, 0, 0), 8);
        ledger = book.snapshot().open().get(0).ledger();
        assertEquals(1_300, ledger.released(ReleaseReason.REFUSED));
        assertEquals(0, ledger.pending());
        assertEquals(EpisodeState.COMMITTED, book.snapshot().open().get(0).state(),
                "nothing pending or reserved, and some of it was committed");
        // Separating with nothing outstanding closes it.
        observe(book, lifted(A, 3, 5, 1.0), 9, OPEN);
        assertEquals(EpisodeState.CLOSED, book.snapshot().recent().get(0).state());
        assertEquals(Ack.Outcome.DUPLICATE, book.acknowledge(partial, 10).outcome());
    }

    @Test
    void separatedWorkStaysUntilSettledThenCloses() {
        ContactEpisodeBook book = book();
        observe(book, report(impact(ontoGround(A, 1, 2.0))), 1, OPEN);
        EpisodeRecord episode = book.snapshot().open().get(0);
        Reserved slice = assertInstanceOf(Reserved.class, book.reserve(episode.id(), 2_000, 0, 2));
        observe(book, lifted(A, 3, 5, 1.0), 3, OPEN);
        assertTrue(book.snapshot().open().get(0).separated());
        assertEquals(EpisodeState.PLANNED, book.snapshot().open().get(0).state());
        book.acknowledge(new Receipt(slice.slice(), Receipt.Outcome.COMMITTED, 2_000, 0, 0, 20, 0, 1), 4);
        EpisodeRecord closed = book.snapshot().recent().get(0);
        assertEquals(EpisodeState.CLOSED, closed.state());
        assertEquals(2_000, closed.ledger().consumed());
    }

    @Test
    void gatesOffReleaseEverythingAndPendingWorkExpires() {
        ContactEpisodeBook book = book();
        observe(book, report(impact(ontoGround(A, 1, 2.0))), 1, CollisionConfig.GATES_OFF);
        WorkLedger ledger = book.snapshot().open().get(0).ledger();
        assertEquals(2_000, ledger.released(ReleaseReason.GATE_OFF));
        assertEquals(1, count(book, EventKind.PULSE_GATED));
        ContactEpisodeBook expiring = book();
        observe(expiring, report(impact(ontoGround(A, 1, 2.0))), 1, OPEN);
        observe(expiring, report(), 1 + ContactEpisodeBook.PENDING_HORIZON_TICKS, OPEN);
        assertEquals(0, expiring.snapshot().open().get(0).ledger().released(ReleaseReason.EXPIRED));
        observe(expiring, report(), 2 + ContactEpisodeBook.PENDING_HORIZON_TICKS, OPEN);
        assertEquals(2_000, expiring.snapshot().open().get(0).ledger().released(ReleaseReason.EXPIRED));
    }

    @Test
    void theEpisodeCapReleasesTheExcessByName() {
        CollisionConfig capped = new CollisionConfig(OPEN.gates(), OPEN.dimensions(),
                new CollisionCaps(1_500, 256, 8, 64, 100.0), Optional.empty());
        ContactEpisodeBook book = book();
        observe(book, report(impact(ontoGround(A, 1, 2.0))), 1, capped);
        WorkLedger ledger = book.snapshot().open().get(0).ledger();
        assertEquals(2_000, ledger.generated());
        assertEquals(1_500, ledger.pending());
        assertEquals(500, ledger.released(ReleaseReason.EPISODE_CAP));
        assertEquals(500, book.snapshot().open().get(0).entries().get(0).capped());
    }

    @Test
    void backpressureRefusesByNameAndCapsBoundTheBook() {
        CollisionConfig tight = new CollisionConfig(OPEN.gates(), OPEN.dimensions(),
                new CollisionCaps(CollisionCaps.DEFAULTS.maxJoulesPerEpisode(), 256, 1, 1, 100.0), Optional.empty());
        ContactEpisodeBook book = book();
        observe(book, report(impact(ontoGround(A, 1, 2.0)), impact(ontoGround(B, 1, 2.0))), 1, tight);
        List<EpisodeRecord> open = book.snapshot().open();
        assertEquals(2_000, open.get(0).ledger().pending(), "the first is queued");
        assertEquals(2_000, open.get(1).ledger().released(ReleaseReason.BACKPRESSURE), "the second is refused");
        assertEquals(1, count(book, EventKind.PULSE_BACKPRESSURE));
        // The per-ship cap: one ship against many others.
        ContactEpisodeBook many = book();
        List<Result> results = new ArrayList<>();
        for (int other = 0; other < ContactEpisodeBook.MAX_OPEN_PER_SHIP + 4; other++) {
            results.add(impact(shipOnShip(A, ship(100 + other), 1, 1.0, 70 + 3 * other, new BlockCell(0, 0, 0))));
        }
        observe(many, report(results, List.of()), 1, OPEN);
        assertEquals(ContactEpisodeBook.MAX_OPEN_PER_SHIP, many.snapshot().open().size());
        assertEquals(4, count(many, EventKind.REFUSED_SHIP_CAP));
        // The server cap.
        ContactEpisodeBook full = book();
        List<Result> crowd = new ArrayList<>();
        for (int s = 0; s < ContactEpisodeBook.MAX_OPEN + 10; s++) {
            crowd.add(impact(ontoGround(ship(1_000 + s), 1, 1.0)));
        }
        observe(full, report(crowd, List.of()), 1, OPEN);
        assertEquals(ContactEpisodeBook.MAX_OPEN, full.snapshot().open().size());
        assertEquals(10, count(full, EventKind.REFUSED_SERVER_CAP));
    }

    @Test
    void retirementCancelsWithAccountingAndLeavesNoShard() {
        ContactEpisodeBook book = book();
        observe(book, report(impact(ontoGround(A, 1, 2.0)), impact(shipOnShip(A, B, 1, 2.0, 80,
                new BlockCell(0, 0, 0)))), 1, OPEN);
        EpisodeRecord withB = book.snapshot().open().stream().filter(e -> !e.id().terrain()).findFirst()
                .orElseThrow();
        Reserved outstanding = assertInstanceOf(Reserved.class, book.reserve(withB.id(), 100, 100, 2));
        assertEquals(2, book.drainDirty().get(0).episodes().size());
        book.retire(B.ship(), 3);
        // Its pending work is released as cancelled; the reserved slice stays until P8 or reconciliation settles it.
        EpisodeRecord cancelled = book.snapshot().open().stream().filter(e -> !e.id().terrain()).findFirst()
                .orElseThrow();
        assertEquals(EpisodeState.CANCELLED, cancelled.state());
        assertEquals(200, cancelled.ledger().reserved());
        assertEquals(cancelled.ledger().generated() - 200, cancelled.ledger().released(ReleaseReason.CANCELLED));
        book.acknowledge(new Receipt(outstanding.slice(), Receipt.Outcome.ROLLED_BACK, 0, 0, 0, 0, 0, 0), 4);
        assertEquals(1, book.snapshot().open().size());
        EpisodeRecord ended = book.snapshot().recent().get(0);
        assertEquals(0, ended.ledger().pending() + ended.ledger().reserved());
        assertEquals(ended.ledger().generated(), ended.ledger().released(ReleaseReason.CANCELLED));
        // A's other episode goes when A retires; then A's shard is empty, which means delete the file.
        book.retire(A.ship(), 5);
        List<ContactEpisodeBook.ShardWrite> writes = book.drainDirty();
        assertEquals(1, writes.size());
        assertTrue(writes.get(0).episodes().isEmpty());
        assertEquals(0, book.snapshot().open().size());
    }

    @Test
    void unloadingPausesTheResidentPlanningHorizon() {
        ContactEpisodeBook book = book();
        observe(book, report(impact(ontoGround(A, 1, 2.0))), 1, OPEN);
        book.observe(report(), 2, OPEN, ship -> false);
        book.observe(report(), 1302, OPEN, ship -> true);
        assertEquals(2_000, book.snapshot().open().get(0).ledger().pending());
        book.observe(report(), 2603, OPEN, ship -> true);
        assertEquals(0, book.snapshot().open().get(0).ledger().pending());
    }

    @Test
    void nonresidentEpisodesAreHeldThenExpire() {
        ContactEpisodeBook book = book();
        observe(book, report(impact(ontoGround(A, 1, 2.0))), 1, OPEN);
        book.observe(report(), 2, OPEN, ship -> false);
        EpisodeRecord held = book.snapshot().open().get(0);
        assertEquals(EpisodeState.DEFERRED, held.state());
        assertEquals(EpisodeState.VALIDATED, held.held());
        assertEquals(2_000, held.ledger().pending(), "held, not lost");
        assertInstanceOf(ContactEpisodeBook.ReserveRefused.class, book.reserve(held.id(), 10, 0, 3));
        book.observe(report(), 3, OPEN, ship -> true);
        assertEquals(EpisodeState.VALIDATED, book.snapshot().open().get(0).state());
        book.observe(report(), 4, OPEN, ship -> false);
        book.observe(report(), 5 + ContactEpisodeBook.DORMANT_HORIZON_TICKS, OPEN, ship -> false);
        EpisodeRecord expired = book.snapshot().recent().get(0);
        assertEquals(EpisodeState.CANCELLED, expired.state());
        assertTrue(expired.ledger().released(ReleaseReason.DORMANT_EXPIRED) > 0
                || expired.ledger().released(ReleaseReason.EXPIRED) > 0);
    }

    @Test
    void transitionsCarryAMonotonicSequence() {
        ContactEpisodeBook book = book();
        observe(book, report(impact(ontoGround(A, 1, 2.0))), 1, OPEN);
        EpisodeRecord episode = book.snapshot().open().get(0);
        Reserved slice = assertInstanceOf(Reserved.class, book.reserve(episode.id(), 2_000, 0, 2));
        book.defer(episode.id(), dev.voidcraft.model.collision.EpisodeReason.BUDGET, 3);
        book.resumeDeferred(episode.id(), 4);
        book.acknowledge(new Receipt(slice.slice(), Receipt.Outcome.COMMITTED, 2_000, 0, 0, 0, 0, 0), 5);
        observe(book, lifted(A, 3, 5, 1.0), 6, OPEN);
        EpisodeRecord closed = book.snapshot().recent().get(0);
        long previous = 0;
        for (EpisodeRecord.Transition transition : closed.history()) {
            assertTrue(transition.sequence() > previous);
            previous = transition.sequence();
        }
        assertEquals(List.of(EpisodeState.OBSERVED, EpisodeState.VALIDATED, EpisodeState.PLANNED,
                EpisodeState.DEFERRED, EpisodeState.PLANNED, EpisodeState.COMMITTED, EpisodeState.CLOSED),
                closed.history().stream().map(EpisodeRecord.Transition::to).toList());
        assertEquals(closed.sequence(), previous);
    }

    @Test
    void fencedShipsGetNoEpisodes() {
        ContactEpisodeBook book = new ContactEpisodeBook(3, Set.of(new ShipKey(7)));
        observe(book, report(impact(ontoGround(A, 1, 2.0)), impact(ontoGround(B, 1, 2.0))), 1, OPEN);
        assertEquals(1, book.snapshot().open().size());
        assertEquals(B.ship(), book.snapshot().open().get(0).id().a());
        assertEquals(1, count(book, EventKind.REFUSED_FENCED));
    }
}
