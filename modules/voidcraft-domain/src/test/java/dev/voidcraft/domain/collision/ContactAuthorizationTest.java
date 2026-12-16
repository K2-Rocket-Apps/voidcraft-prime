package dev.voidcraft.domain.collision;

import static dev.voidcraft.domain.collision.EpisodeFixtures.OPEN;
import static dev.voidcraft.domain.collision.EpisodeFixtures.impact;
import static dev.voidcraft.domain.collision.EpisodeFixtures.lifted;
import static dev.voidcraft.domain.collision.EpisodeFixtures.ontoGround;
import static dev.voidcraft.domain.collision.EpisodeFixtures.report;
import static dev.voidcraft.domain.collision.EpisodeFixtures.resting;
import static dev.voidcraft.domain.collision.EpisodeFixtures.ship;
import static dev.voidcraft.domain.collision.EpisodeFixtures.shipOnShip;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.collision.CollisionWitnessTracker.Classification;
import dev.voidcraft.domain.collision.CollisionWitnessTracker.Reason;
import dev.voidcraft.domain.collision.CollisionWitnessTracker.Result;
import dev.voidcraft.domain.collision.ContactEpisodeBook.EventKind;
import dev.voidcraft.model.collision.ContactAuthorization;
import dev.voidcraft.model.collision.ContactAuthorization.Cause;
import dev.voidcraft.model.collision.ContactAuthorization.Kind;
import dev.voidcraft.model.collision.ContactEpisodeCodec;
import dev.voidcraft.model.collision.EpisodeRecord;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Issue #664, B6: authorized soft contact, every rule positive and negative. */
class ContactAuthorizationTest {

    private static final ShipHandle A = ship(7);
    private static final ShipHandle B = ship(9);
    private static final ShipHandle C = ship(11);
    private static final BlockCell ORIGIN = new BlockCell(0, 0, 0);

    private static ContactEpisodeBook book() {
        return new ContactEpisodeBook(1, Set.of());
    }

    private static void observe(ContactEpisodeBook book, CollisionWitnessTracker.Report report, long tick) {
        book.observe(report, tick, OPEN, ship -> true);
    }

    private static EpisodeRecord only(ContactEpisodeBook book) {
        List<EpisodeRecord> all = new ArrayList<>(book.snapshot().open());
        all.addAll(book.snapshot().recent());
        assertEquals(1, all.size(), "one episode");
        return all.get(0);
    }

    private static long count(ContactEpisodeBook book, EventKind kind) {
        return book.snapshot().counts().getOrDefault(kind, 0L);
    }

    private static Result refused(ShipHandle ship, Reason reason, long callback) {
        return new Result(Classification.UNAVAILABLE, reason, callback, ship, Optional.empty(), Optional.empty());
    }

    // --- no grant: the default is an impact ---

    @Test
    void anUnrecognizedSituationIsAnImpact() {
        ContactEpisodeBook book = book();
        observe(book, report(impact(ontoGround(A, 1, 2.0))), 1);
        EpisodeRecord episode = only(book);
        assertEquals(Kind.IMPACT, episode.authorization().kind());
        assertEquals(Cause.NONE, episode.authorization().cause());
        assertEquals(1, episode.pulses());
        assertEquals(2_000, episode.ledger().generated());
    }

    // --- RECOVERY: created, assembled, copied, launched, teleported ---

    @Test
    void aShipCreatedMomentsAgoSettlingOntoTheGroundIsRecovery() {
        ContactEpisodeBook book = book();
        book.authorizations().recover(A.ship(), Cause.CREATED, 1);
        observe(book, report(impact(ontoGround(A, 1, 4.0))), 1);
        EpisodeRecord episode = only(book);
        assertEquals(Kind.RECOVERY, episode.authorization().kind());
        assertEquals(Cause.CREATED, episode.authorization().cause());
        assertEquals(0, episode.pulses());
        assertEquals(0, episode.ledger().generated());
        assertFalse(episode.armed(), "nothing in the same contact can admit a pulse later");
        assertEquals(1, count(book, EventKind.AUTHORIZED_SOFT_CONTACT));
        // Solver jitter while it settles: still nothing.
        observe(book, report(impact(ontoGround(A, 5, 3.0))), 2);
        assertEquals(0, only(book).ledger().generated());
    }

    @Test
    void aThirdBodyRammingARecoveringShipAtSpeedIsAnImpact() {
        ContactEpisodeBook book = book();
        book.authorizations().recover(B.ship(), Cause.CREATED, 1);
        observe(book, report(impact(shipOnShip(A, B, 1, 40.0, 0, ORIGIN))), 1);
        EpisodeRecord episode = only(book);
        assertEquals(Kind.IMPACT, episode.authorization().kind());
        assertTrue(episode.authorization().exceeded(), "a grant cannot make a ship invulnerable to a ram");
        assertEquals(Cause.CREATED, episode.authorization().cause());
        assertEquals(1, episode.pulses());
        assertEquals(1, count(book, EventKind.AUTHORIZATION_EXCEEDED));
    }

    @Test
    void aTeleportSeenByTheTrackerMakesTheNextOverlapRecovery() {
        ContactEpisodeBook book = book();
        List<Result> results = new ArrayList<>();
        results.add(refused(A, Reason.TELEPORTED, 1));
        results.add(impact(ontoGround(A, 2, 6.0)));
        observe(book, report(results, List.of()), 1);
        EpisodeRecord episode = only(book);
        assertEquals(Kind.RECOVERY, episode.authorization().kind());
        assertEquals(Cause.TELEPORTED, episode.authorization().cause());
        assertEquals(0, episode.ledger().generated());
        assertEquals(1, count(book, EventKind.AUTHORIZATION_GRANTED));
    }

    @Test
    void aTeleportAfterTheImpactDoesNotSoftenIt() {
        ContactEpisodeBook book = book();
        List<Result> results = new ArrayList<>();
        results.add(impact(ontoGround(A, 1, 6.0)));
        results.add(refused(A, Reason.TELEPORTED, 5));
        observe(book, report(results, List.of()), 1);
        assertEquals(Kind.IMPACT, only(book).authorization().kind());
        assertEquals(1, only(book).pulses());
    }

    @Test
    void dimensionChangesAndNewIncarnationsAreRecovery() {
        for (Reason reason : List.of(Reason.CROSS_DIMENSION, Reason.STALE_INCARNATION)) {
            ContactEpisodeBook book = book();
            List<Result> results = new ArrayList<>();
            results.add(refused(A, reason, 1));
            results.add(impact(ontoGround(A, 2, 3.0)));
            observe(book, report(results, List.of()), 1);
            assertEquals(Kind.RECOVERY, only(book).authorization().kind(), reason.name());
        }
    }

    @Test
    void anOverlapTheShipNeverReachedIsRecoveryOnlyAgainstThatBody() {
        ContactEpisodeBook book = book();
        Result overlap = new Result(Classification.UNCERTAIN_DEFERRED, Reason.INITIAL_OVERLAP, 1, A,
                Optional.of(B), Optional.empty());
        List<Result> results = new ArrayList<>();
        results.add(overlap);
        results.add(impact(shipOnShip(A, B, 2, 3.0, 0, ORIGIN)));
        observe(book, report(results, List.of()), 1);
        assertEquals(Cause.INITIAL_OVERLAP, only(book).authorization().cause());
        // The same ship against a third body: the overlap grant does not cover it.
        assertEquals(Kind.IMPACT,
                book.authorizations().classify(A.ship(), Optional.of(C.ship()), 3.0, 1).kind());
        assertEquals(Kind.IMPACT, book.authorizations().classify(A.ship(), Optional.empty(), 3.0, 1).kind());
    }

    @Test
    void recoveryEndsByObservedStateNotOnlyByTimer() {
        ContactEpisodeBook book = book();
        book.authorizations().recover(A.ship(), Cause.CREATED, 1);
        // Seen apart from everything for long enough: the grant ends well before its timer.
        observe(book, lifted(A, 1, ContactAuthorizations.MIN_RECOVERY_STEPS + 2, 5.0), 2);
        assertTrue(book.authorizations().grantsOf(A.ship(), 3).isEmpty(), "settled ships lose their recovery");
        observe(book, report(impact(ontoGround(A, 100, 4.0))), 3);
        assertEquals(Kind.IMPACT, only(book).authorization().kind());
        assertEquals(1, only(book).pulses());
    }

    @Test
    void recoveryAlsoEndsAtItsTimer() {
        ContactAuthorizations grants = new ContactAuthorizations();
        grants.recover(A.ship(), Cause.CREATED, 10);
        assertEquals(Kind.RECOVERY, grants.classify(A.ship(), Optional.empty(), 1, 10).kind());
        assertEquals(Kind.IMPACT, grants.classify(A.ship(), Optional.empty(), 1,
                10 + ContactAuthorizations.MAX_RECOVERY_TICKS).kind());
    }

    // --- SUPPORTED: clamps, pads and pylons ---

    @Test
    void aPadDropUnderItsToleranceIsSupportedAndAboveItIsAnImpact() {
        ContactEpisodeBook book = book();
        book.authorizations().grant(A.ship(), new ContactAuthorizations.World(), Cause.SPAWN_PAD,
                ContactAuthorizations.SUPPORT_TOLERANCE, 1, 1_200);
        observe(book, report(impact(ontoGround(A, 1, 8.9))), 1);
        assertEquals(Kind.SUPPORTED, only(book).authorization().kind());
        assertEquals(0, only(book).ledger().generated());

        ContactEpisodeBook hard = book();
        hard.authorizations().grant(A.ship(), new ContactAuthorizations.World(), Cause.DRYDOCK,
                ContactAuthorizations.SUPPORT_TOLERANCE, 1, 1_200);
        observe(hard, report(impact(ontoGround(A, 1, 25.0))), 1);
        assertEquals(Kind.IMPACT, only(hard).authorization().kind());
        assertTrue(only(hard).authorization().exceeded());
        assertEquals(1, only(hard).pulses());
    }

    @Test
    void aPadGrantCoversTheWorldNotAnotherShip() {
        ContactEpisodeBook book = book();
        book.authorizations().grant(A.ship(), new ContactAuthorizations.World(), Cause.SPAWN_PAD,
                ContactAuthorizations.SUPPORT_TOLERANCE, 1, 1_200);
        observe(book, report(impact(shipOnShip(A, B, 1, 3.0, 0, ORIGIN))), 1);
        assertEquals(Kind.IMPACT, only(book).authorization().kind());
        assertFalse(only(book).authorization().exceeded());
    }

    @Test
    void aReleasedClampNoLongerProtects() {
        ContactAuthorizations grants = new ContactAuthorizations();
        grants.grant(A.ship(), new ContactAuthorizations.World(), Cause.DRYDOCK,
                ContactAuthorizations.SUPPORT_TOLERANCE, 1, 100_000);
        assertEquals(Kind.SUPPORTED, grants.classify(A.ship(), Optional.empty(), 2, 5).kind());
        grants.revoke(A.ship(), Cause.DRYDOCK);
        assertEquals(Kind.IMPACT, grants.classify(A.ship(), Optional.empty(), 2, 5).kind());
    }

    // --- CONTROLLED: bay recovery and tractor DOCK ---

    @Test
    void aSlowDockIsControlledAndASixtyMetreDockIsARam() {
        ContactEpisodeBook slow = book();
        slow.authorizations().grant(A.ship(), new ContactAuthorizations.Ship(B.ship()), Cause.TRACTOR_DOCK,
                ContactAuthorizations.CONTROLLED_TOLERANCE, 1, 40);
        observe(slow, report(impact(shipOnShip(A, B, 1, 2.0, 0, ORIGIN))), 1);
        assertEquals(Kind.CONTROLLED, only(slow).authorization().kind());
        assertEquals(0, only(slow).ledger().generated());

        ContactEpisodeBook ram = book();
        ram.authorizations().grant(A.ship(), new ContactAuthorizations.Ship(B.ship()), Cause.TRACTOR_DOCK,
                ContactAuthorizations.CONTROLLED_TOLERANCE, 1, 40);
        observe(ram, report(impact(shipOnShip(A, B, 1, 60.0, 0, ORIGIN))), 1);
        assertEquals(Kind.IMPACT, only(ram).authorization().kind());
        assertTrue(only(ram).authorization().exceeded());
        assertEquals(1, only(ram).pulses());
    }

    private static final java.util.OptionalDouble LEVEL = java.util.OptionalDouble.of(0.0);

    @Test
    void aDockIsControlledOnlyWhileTheShipsAreAligned() {
        ContactAuthorizations grants = new ContactAuthorizations();
        grants.grant(B.ship(), new ContactAuthorizations.Ship(A.ship()), Cause.BAY_RECOVERY,
                ContactAuthorizations.CONTROLLED_TOLERANCE, 1, 40);
        assertEquals(Kind.CONTROLLED, grants.classify(A.ship(), Optional.of(B.ship()), 1,
                java.util.OptionalDouble.of(ContactAuthorizations.CONTROLLED_TILT_DEGREES), 2).kind());
        var tilted = grants.classify(A.ship(), Optional.of(B.ship()), 1, java.util.OptionalDouble.of(45.0), 2);
        assertEquals(Kind.IMPACT, tilted.kind(), "a craft rolled 45 degrees into her bay is not docking");
        assertTrue(tilted.exceeded());
        assertEquals(Kind.IMPACT, grants.classify(A.ship(), Optional.of(B.ship()), 1, 2).kind(),
                "an alignment nobody measured does not authorize a dock");
        // Alignment is asked of controlled contacts only: a recovering ship needs none.
        grants.recover(C.ship(), Cause.CREATED, 2);
        assertEquals(Kind.RECOVERY, grants.classify(C.ship(), Optional.of(A.ship()), 1, 3).kind());
    }

    @Test
    void aGrantNamedByEitherParticipantCoversThePairOnly() {
        ContactAuthorizations grants = new ContactAuthorizations();
        // The carrier (B) names her craft (A): the pair is covered whichever key sorts first.
        grants.grant(B.ship(), new ContactAuthorizations.Ship(A.ship()), Cause.BAY_RECOVERY,
                ContactAuthorizations.CONTROLLED_TOLERANCE, 1, 40);
        assertEquals(Kind.CONTROLLED, grants.classify(A.ship(), Optional.of(B.ship()), 1, LEVEL, 2).kind());
        assertEquals(Kind.IMPACT, grants.classify(A.ship(), Optional.of(C.ship()), 1, LEVEL, 2).kind());
        assertEquals(Kind.IMPACT, grants.classify(B.ship(), Optional.of(C.ship()), 1, 2).kind());
        assertEquals(Kind.IMPACT, grants.classify(B.ship(), Optional.empty(), 1, 2).kind());
    }

    @Test
    void aTowAtTetherLengthIsAnOrdinaryImpact() {
        ContactEpisodeBook book = book();
        // TOW grants nothing: only DOCK does. The towed ship striking her tug is a collision.
        observe(book, report(impact(shipOnShip(A, B, 1, 3.0, 0, ORIGIN))), 1);
        assertEquals(Kind.IMPACT, only(book).authorization().kind());
        assertEquals(1, only(book).pulses());
    }

    @Test
    void aSoftContactNeverHidesALaterRealImpactOnTheSamePair() {
        ContactEpisodeBook book = book();
        book.authorizations().grant(A.ship(), new ContactAuthorizations.World(), Cause.SPAWN_PAD,
                ContactAuthorizations.SUPPORT_TOLERANCE, 1, 600);
        observe(book, report(impact(ontoGround(A, 1, 8.0))), 1);
        // Still touching the ground (never separated), she skims on and strikes at 40 m/s: above the tolerance.
        observe(book, resting(A, 3, 20), 2);
        observe(book, report(impact(ontoGround(A, 30, 40.0))), 3);
        List<EpisodeRecord> all = new ArrayList<>(book.snapshot().open());
        all.addAll(book.snapshot().recent());
        assertEquals(2, all.size(), "the soft episode ended and the hit opened its own");
        EpisodeRecord hit = all.stream().filter(e -> e.pulses() == 1).findFirst().orElseThrow();
        assertEquals(Kind.IMPACT, hit.authorization().kind());
        assertTrue(hit.authorization().exceeded());
        // Under the tolerance, inside the grant's time, the same contact stays one soft episode.
        ContactEpisodeBook gentle = book();
        gentle.authorizations().grant(A.ship(), new ContactAuthorizations.World(), Cause.SPAWN_PAD,
                ContactAuthorizations.SUPPORT_TOLERANCE, 1, 600);
        observe(gentle, report(impact(ontoGround(A, 1, 8.0))), 1);
        observe(gentle, report(impact(ontoGround(A, 30, 6.0))), 3);
        assertEquals(1, gentle.snapshot().open().size());
        assertEquals(0, gentle.snapshot().open().get(0).pulses());
    }

    @Test
    void aSoftContactWhoseGrantExpiredDoesNotHideALaterGentleImpact() {
        ContactEpisodeBook book = book();
        book.authorizations().grant(A.ship(), new ContactAuthorizations.World(), Cause.SPAWN_PAD,
                ContactAuthorizations.SUPPORT_TOLERANCE, 1, 600);
        observe(book, report(impact(ontoGround(A, 1, 8.0))), 1);
        observe(book, report(impact(ontoGround(A, 30, 6.0))), 700);
        List<EpisodeRecord> all = new ArrayList<>(book.snapshot().open());
        all.addAll(book.snapshot().recent());
        assertEquals(1, all.stream().filter(e -> e.pulses() == 1).count());
    }

    @Test
    void aSupportGrantEndsOnceSheIsSeenClearOfEverything() {
        ContactEpisodeBook book = book();
        book.authorizations().grant(A.ship(), new ContactAuthorizations.World(), Cause.DRYDOCK,
                ContactAuthorizations.SUPPORT_TOLERANCE, 1, 600);
        observe(book, lifted(A, 1, ContactAuthorizations.MIN_RECOVERY_STEPS + 2, 5.0), 2);
        assertTrue(book.authorizations().grantsOf(A.ship(), 3).isEmpty(), "lifted off her clamps");
    }

    @Test
    void trackerGrantsCannotBeKeptAliveByRepeatingTheirCause() {
        ContactEpisodeBook book = book();
        long tick = 1;
        for (long callback = 1; callback < 2_000; callback += 5) {
            Result overlap = new Result(Classification.UNCERTAIN_DEFERRED, Reason.INITIAL_OVERLAP, callback, A,
                    Optional.empty(), Optional.empty());
            observe(book, report(List.of(overlap), List.of()), tick++);
        }
        // Granted once at tick 1; by tick 201 it is over however often the overlap was reported.
        assertEquals(Kind.IMPACT, book.authorizations().classify(A.ship(), Optional.empty(), 1, tick).kind());
        assertEquals(1, count(book, EventKind.AUTHORIZATION_GRANTED));
    }

    @Test
    void restingShipsDoNotKeepExpiredGrantsForever() {
        ContactEpisodeBook book = book();
        book.authorizations().recover(A.ship(), Cause.CREATED, 1);
        observe(book, report(impact(ontoGround(A, 1, 2.0))), 1);
        long callback = 3;
        for (long tick = 2; tick < 400; tick++) {
            observe(book, resting(A, callback, callback + 2), tick);
            callback += 3;
        }
        assertTrue(book.authorizations().isEmpty(), "the expired grant of a resting ship is purged");
    }

    @Test
    void revokingOneDockTargetKeepsTheOther() {
        ContactAuthorizations grants = new ContactAuthorizations();
        grants.grant(A.ship(), new ContactAuthorizations.Ship(B.ship()), Cause.TRACTOR_DOCK, 5, 1, 1_000);
        grants.grant(A.ship(), new ContactAuthorizations.Ship(C.ship()), Cause.TRACTOR_DOCK, 5, 1, 1_000);
        grants.revoke(A.ship(), Cause.TRACTOR_DOCK, new ContactAuthorizations.Ship(B.ship()));
        assertEquals(Kind.IMPACT, grants.classify(A.ship(), Optional.of(B.ship()), 1, 2).kind());
        assertEquals(Kind.CONTROLLED, grants.classify(A.ship(), Optional.of(C.ship()), 1, LEVEL, 2).kind());
    }

    // --- never a new episode by itself ---

    @Test
    void restingSleepAndTimescaleSkipsOpenNothingUnderAGrant() {
        ContactEpisodeBook book = book();
        book.authorizations().grant(A.ship(), new ContactAuthorizations.World(), Cause.SPAWN_PAD,
                ContactAuthorizations.SUPPORT_TOLERANCE, 1, 100_000);
        long callback = 1;
        // 2,000 ticks at timescale 0.25: three of four ticks run no P1 at all.
        for (long tick = 1; tick <= 2_000; tick++) {
            if (tick % 4 != 0) {
                continue;
            }
            observe(book, resting(A, callback, callback + 11), tick);
            callback += 12;
        }
        assertEquals(0, count(book, EventKind.OPENED));
        assertEquals(0, count(book, EventKind.PULSE_PENDING));
    }

    // --- stored on the episode; a restart does not reclassify ---

    @Test
    void theDecisionIsStoredAndSurvivesTheCodec() throws Exception {
        ContactEpisodeBook book = book();
        book.authorizations().grant(A.ship(), new ContactAuthorizations.World(), Cause.SPAWN_PAD,
                ContactAuthorizations.SUPPORT_TOLERANCE, 1, 1_200);
        observe(book, report(impact(ontoGround(A, 1, 7.5))), 1);
        EpisodeRecord episode = only(book);
        byte[] bytes = ContactEpisodeCodec.encode(A.ship(), List.of(episode));
        EpisodeRecord back = ContactEpisodeCodec.decode(A.ship(), bytes).get(0);
        assertEquals(episode, back);
        assertEquals(Kind.SUPPORTED, back.authorization().kind());
        // Rehydrated in a later boot with no grants at all: still SUPPORTED, still no work.
        ContactEpisodeBook later = new ContactEpisodeBook(2, Set.of());
        later.rehydrate(List.of(back), ContactEpisodeBook.CommitProbe.NOTHING_COMMITS, 2);
        later.observe(resting(A, 3, 40), 3, OPEN, ship -> true);
        EpisodeRecord after = later.snapshot().open().get(0);
        assertEquals(Kind.SUPPORTED, after.authorization().kind());
        assertEquals(0, after.ledger().generated());
        // A new hit after the restart is judged by the grants of this boot (none): an impact of its own, while the
        // saved episode keeps the decision it was given.
        later.observe(report(impact(ontoGround(A, 50, 7.5))), 4, OPEN, ship -> true);
        List<EpisodeRecord> all = new ArrayList<>(later.snapshot().open());
        all.addAll(later.snapshot().recent());
        assertEquals(Kind.SUPPORTED, all.stream().filter(e -> e.id().equals(back.id())).findFirst().orElseThrow()
                .authorization().kind());
        assertEquals(1, all.stream().filter(e -> e.pulses() == 1).count());
    }

    @Test
    void aSchemaOneShardReadsAsAnImpact() throws Exception {
        ContactEpisodeBook book = book();
        observe(book, report(impact(ontoGround(A, 1, 2.0))), 1);
        EpisodeRecord episode = only(book);
        byte[] v2 = ContactEpisodeCodec.encode(A.ship(), List.of(episode));
        // Strip the B6 tail (1 + 1 + 8 + 8 + 1 bytes before the CRC), mark it schema 1 and re-checksum.
        int tail = 19 + 17; // Also remove the two schema 3 release amounts.
        byte[] v1 = new byte[v2.length - tail];
        System.arraycopy(v2, 0, v1, 0, v1.length - 4);
        v1[5] = (byte) ContactEpisodeCodec.VERSION_WITHOUT_AUTHORIZATION;
        java.util.zip.CRC32 crc = new java.util.zip.CRC32();
        crc.update(v1, 0, v1.length - 4);
        int value = (int) crc.getValue();
        v1[v1.length - 4] = (byte) (value >>> 24);
        v1[v1.length - 3] = (byte) (value >>> 16);
        v1[v1.length - 2] = (byte) (value >>> 8);
        v1[v1.length - 1] = (byte) value;
        EpisodeRecord back = ContactEpisodeCodec.decode(A.ship(), v1).get(0);
        assertEquals(ContactAuthorization.LEGACY, back.authorization());
        assertEquals(episode.ledger(), back.ledger());
    }

    @Test
    void theInspectorShowsTheAuthorizationAndWhy() {
        ContactEpisodeBook book = book();
        book.authorizations().grant(A.ship(), new ContactAuthorizations.World(), Cause.SPAWN_PAD,
                ContactAuthorizations.SUPPORT_TOLERANCE, 1, 1_200);
        observe(book, report(impact(ontoGround(A, 1, 7.5))), 1);
        String output = String.join("\n", CollisionInspector.inspect(book, A.ship(), Optional.empty(), 100,
                OPEN));
        assertTrue(output.contains("authorization #664: SUPPORTED (SPAWN_PAD): closing 7.50 m/s <= tolerance 10.00"),
                output);
        assertTrue(output.contains("grant SPAWN_PAD (SUPPORTED)"), output);
    }

    // --- invariants ---

    @Test
    void aSoftEpisodeCannotCarryWorkAndARecordThatClaimsItIsRefused() {
        ContactEpisodeBook book = book();
        observe(book, report(impact(ontoGround(A, 1, 2.0))), 1);
        EpisodeRecord impact = only(book);
        ContactAuthorization soft = new ContactAuthorization(Kind.SUPPORTED, Cause.SPAWN_PAD, 10, 2, false);
        assertThrows(IllegalArgumentException.class, () -> new EpisodeRecord(impact.id(), impact.a(), impact.b(),
                impact.state(), impact.held(), impact.patches(), impact.first(), impact.last(), impact.watermark(),
                impact.apart(), impact.separated(), impact.armed(), impact.pulses(), impact.continuing(),
                impact.entries(), impact.slices(), impact.nextSlice(), impact.ledger(), impact.sequence(),
                impact.history(), impact.openedTick(), impact.progressTick(), impact.dormantSince(), soft));
        assertThrows(IllegalArgumentException.class,
                () -> new ContactAuthorization(Kind.SUPPORTED, Cause.TRACTOR_DOCK, 5, 1, false),
                "a cause grants its own kind only");
        assertThrows(IllegalArgumentException.class,
                () -> new ContactAuthorizations.Grant(A.ship(), new ContactAuthorizations.Ship(A.ship()),
                        Cause.BAY_RECOVERY, 5, 1, 2), "a ship is never its own pair");
    }

    @Test
    void grantsAreBoundedPerShipAndRetiringAShipEndsThem() {
        ContactEpisodeBook book = book();
        ContactAuthorizations grants = book.authorizations();
        for (int i = 0; i < 20; i++) {
            grants.grant(A.ship(), new ContactAuthorizations.Ship(new ShipKey(100 + i)), Cause.BAY_RECOVERY,
                    ContactAuthorizations.CONTROLLED_TOLERANCE, 1, 10 + i);
        }
        assertEquals(ContactAuthorizations.MAX_GRANTS_PER_SHIP, grants.grantsOf(A.ship(), 1).size());
        book.retire(A.ship(), 2);
        assertTrue(grants.grantsOf(A.ship(), 2).isEmpty());
    }

    @Test
    void aLevelDockWithinItsToleranceIsControlledEvenWhileAWiderSettlingGrantHolds() {
        ContactEpisodeBook book = book();
        ContactAuthorizations grants = book.authorizations();
        grants.recover(A.ship(), Cause.CREATED, 1);
        grants.grant(A.ship(), new ContactAuthorizations.Ship(B.ship()), Cause.TRACTOR_DOCK,
                ContactAuthorizations.CONTROLLED_TOLERANCE, 1, 1_000);
        java.util.OptionalDouble level = java.util.OptionalDouble.of(0.0);
        assertEquals(Kind.CONTROLLED, grants.classify(A.ship(), Optional.of(B.ship()), 2.0, level, 2).kind(),
                "the dock names the contact more exactly than the settling grant");
        assertEquals(Kind.RECOVERY, grants.classify(A.ship(), Optional.of(B.ship()), 2.0,
                java.util.OptionalDouble.of(45.0), 2).kind(), "rolled, the dock does not apply; settling still does");
        assertEquals(Kind.RECOVERY, grants.classify(A.ship(), Optional.of(B.ship()), 8.0, level, 2).kind(),
                "over the dock's tolerance, the wider settling grant still applies");
    }

    @Test
    void aBayRecoveryWinsOverHerLaunchGrantLevelAndTheLaunchGrantStillCoversHerRolled() {
        ContactEpisodeBook book = book();
        ContactAuthorizations grants = book.authorizations();
        grants.grant(A.ship(), new ContactAuthorizations.Ship(B.ship()), Cause.BAY_LAUNCH,
                ContactAuthorizations.RECOVERY_TOLERANCE, 1, ContactAuthorizations.MAX_RECOVERY_TICKS);
        grants.grant(A.ship(), new ContactAuthorizations.Ship(B.ship()), Cause.BAY_RECOVERY,
                ContactAuthorizations.CONTROLLED_TOLERANCE, 1, 40);
        java.util.OptionalDouble level = java.util.OptionalDouble.of(0.0);
        ContactAuthorization docked = grants.classify(A.ship(), Optional.of(B.ship()), 2.0, level, 2);
        assertEquals(Kind.CONTROLLED, docked.kind());
        assertEquals(Cause.BAY_RECOVERY, docked.cause());
        ContactAuthorization rolled = grants.classify(A.ship(), Optional.of(B.ship()), 2.0,
                java.util.OptionalDouble.of(45.0), 2);
        assertEquals(Cause.BAY_LAUNCH, rolled.cause(), "while her launch grant lives it covers her carrier, any tilt");
        grants.revoke(A.ship(), Cause.BAY_LAUNCH);
        assertEquals(Kind.IMPACT, grants.classify(A.ship(), Optional.of(B.ship()), 2.0,
                java.util.OptionalDouble.of(45.0), 2).kind(), "once it ends, rolled is an impact");
    }
}
