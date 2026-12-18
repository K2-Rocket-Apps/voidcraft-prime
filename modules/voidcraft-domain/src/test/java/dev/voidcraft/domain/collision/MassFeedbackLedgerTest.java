package dev.voidcraft.domain.collision;

import static dev.voidcraft.domain.collision.EpisodeFixtures.OPEN;
import static dev.voidcraft.domain.collision.EpisodeFixtures.impact;
import static dev.voidcraft.domain.collision.EpisodeFixtures.lifted;
import static dev.voidcraft.domain.collision.EpisodeFixtures.ontoGround;
import static dev.voidcraft.domain.collision.EpisodeFixtures.report;
import static dev.voidcraft.domain.collision.EpisodeFixtures.resting;
import static dev.voidcraft.domain.collision.EpisodeFixtures.ship;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.collision.ContactEpisodeBook.Ack;
import dev.voidcraft.domain.collision.ContactEpisodeBook.EventKind;
import dev.voidcraft.domain.collision.ContactEpisodeBook.Receipt;
import dev.voidcraft.domain.collision.ContactEpisodeBook.Reserved;
import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.collision.EpisodeRecord;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;

/** Issue #666, B8: the episode ledger stays correct when a crush commit changes the body's mass under it. */
class MassFeedbackLedgerTest {

    private static final ShipHandle A = ship(7);
    /** ½ · 1,000 kg · (10 m/s)²: the first pulse's budget. */
    private static final long FIRST_PULSE = 50_000;

    private static ContactEpisodeBook book() {
        return new ContactEpisodeBook(1, Set.of());
    }

    private static void observe(ContactEpisodeBook book, CollisionWitnessTracker.Report report, long tick) {
        book.observe(report, tick, OPEN, ship -> true);
    }

    private static List<EpisodeRecord> all(ContactEpisodeBook book) {
        List<EpisodeRecord> all = new ArrayList<>(book.snapshot().recent());
        all.addAll(book.snapshot().open());
        return all;
    }

    private static long generated(ContactEpisodeBook book) {
        return all(book).stream().mapToLong(episode -> episode.ledger().generated()).sum();
    }

    private static long events(ContactEpisodeBook book, EventKind kind) {
        return book.snapshot().counts().getOrDefault(kind, 0L);
    }

    /** First impact at 10 m/s, then a commit that consumes part of its work (cells removed). */
    private static EpisodeRecord crushedOnce(ContactEpisodeBook book) {
        observe(book, report(impact(ontoGround(A, 1, 10.0))), 1);
        EpisodeRecord episode = book.snapshot().open().get(0);
        assertEquals(FIRST_PULSE, episode.ledger().generated());
        Reserved slice = assertInstanceOf(Reserved.class, book.reserve(episode.id(), 20_000, 0, 2));
        assertEquals(Ack.Outcome.APPLIED, book.acknowledge(new Receipt(slice.slice(), Receipt.Outcome.COMMITTED,
                20_000, 0, 0, 20, 0, 1), 3).outcome());
        return episode;
    }

    private static final ShipHandle B = ship(8);

    private static CollisionWitnessTracker.Report ram(long step, double speed) {
        return report(impact(EpisodeFixtures.shipOnShip(A, B, step, speed, 0, new BlockCell(0, 0, 0))));
    }

    private static ContactEpisodeBook separatedPair() {
        var book = book();
        observe(book, ram(1, 30), 1);
        var first = book.snapshot().open().get(0);
        var slice = assertInstanceOf(Reserved.class, book.reserve(first.id(), 20_000, 0, 2));
        assertEquals(Ack.Outcome.APPLIED, book.acknowledge(new Receipt(slice.slice(), Receipt.Outcome.COMMITTED,
                20_000, 0, 0, 20, 0, 1), 3).outcome());
        for (int step = 3; step <= 5; step++) {
            observe(book, report(List.of(), List.of(EpisodeFixtures.pose(A, step, 0, 0, 0),
                    EpisodeFixtures.pose(B, step, 1.3, 0, 0))), step);
        }
        assertEquals(1, events(book, EventKind.SEPARATED));
        return book;
    }

    private static void flight(ContactEpisodeBook book, long step, double distance, double width, ShipHandle other) {
        var space = EpisodeFixtures.SPACE;
        var left = EpisodeFixtures.pose(A, step, 0, 0, 0);
        var right = EpisodeFixtures.pose(other, step, distance, 0, 0);
        observe(book, report(List.of(), List.of(
                new CollisionWitnessTracker.Pose(space, step, step, A, left.frame(), false, false,
                        Optional.of(new WorldAabb(space, new WorldPoint(0, 0, 0), new WorldPoint(width, 1, 1)))),
                new CollisionWitnessTracker.Pose(space, step, step, other, right.frame(), false, false,
                        Optional.of(new WorldAabb(space, new WorldPoint(distance, 0, 0),
                                new WorldPoint(distance + 1, 1, 1)))))), step);
    }

    @Test
    void aSlowerSecondRamAfterVerifiedFreeFlightGetsOnlyItsOwnMeasuredWork() {
        var book = separatedPair();
        long before = generated(book);
        for (int step = 6; step <= 8; step++) {
            flight(book, step, step - 3, 1, B);
        }
        observe(book, ram(7, 30), 8);
        assertEquals(before, generated(book), "late contact from before verified clearance");
        observe(book, ram(9, 12), 9);
        var fresh = book();
        observe(fresh, ram(9, 12), 9);
        assertTrue(generated(fresh) > 0);
        assertEquals(before + generated(fresh), generated(book));
        assertEquals(0, events(book, EventKind.CONTINUATION));
    }

    @Test
    void aRecedingAnchorWithoutThreeClearContinuousHullPosesCannotRenewTheBudget() {
        for (String caseName : List.of("overlap", "missing", "stationary", "closing",
                "wrong epoch", "margin", "drift")) {
            var book = separatedPair();
            long before = generated(book);
            for (int step = 6; step <= 8; step++) {
                if (step == 7 && caseName.equals("missing")) { continue; }
                double x = switch (caseName) {
                    case "stationary" -> 4;
                    case "drift" -> 4 + step * 0.00001;
                    case "closing" -> 11 - step;
                    default -> step - 3;
                };
                double width = switch (caseName) {
                    case "overlap" -> 6;
                    case "margin" -> x - 0.05;
                    default -> 1;
                };
                flight(book, step, x, width, caseName.equals("wrong epoch") ? ship(8, 2) : B);
            }
            observe(book, ram(9, 12), 9);
            assertEquals(before, generated(book), caseName);
            assertEquals(1, events(book, EventKind.CONTINUATION), caseName);
        }
    }

    @Test
    void aStepInMassAndCentreOfMassWithinAnEpisodeAddsNoWork() {
        ContactEpisodeBook book = book();
        crushedOnce(book);
        // The bow is gone: the engine publishes 600 kg with the centre of mass moved aft, and keeps reporting the
        // same contact, faster in the frame of the lighter body. None of it is a new crash.
        for (long step = 3; step <= 30; step++) {
            observe(book, report(impact(ontoGround(A, step, 10.5, 600, new ModelPoint(0.5, 0.5, 3.0)))), step);
        }
        assertEquals(1, all(book).size());
        assertEquals(1, all(book).get(0).pulses());
        assertEquals(FIRST_PULSE, generated(book));
        assertTrue(events(book, EventKind.PULSE_SUPPRESSED) >= 28);
    }

    @Test
    void rollingOntoAFreshBearingAdmitsOnlyTheNewResponse() {
        var book = book();
        crushedOnce(book);
        observe(book, lifted(A, 3, 5, 0.3), 4);
        var next = rollingKeel(24, 0);
        observe(book, report(impact(next)), 6);
        var second = all(book).stream().filter(e -> !e.separated()).findFirst().orElseThrow();
        var budget = ImpactBudget.measure(book.diagnostic(second.id()).orElseThrow());
        assertTrue(budget.principal(second) > 0);
        assertTrue(budget.principal(second) <= budget.loss());
        assertTrue(generated(book) > FIRST_PULSE, "rising first keel hid a new strike on the opposite side");
        assertEquals(0, events(book, EventKind.CONTINUATION));
    }

    @Test
    void rollingBackOntoTheSameGroundCellDoesNotBypassContinuation() {
        var book = book();
        crushedOnce(book);
        observe(book, lifted(A, 3, 5, 0.3), 4);
        observe(book, report(impact(rollingKeel(24, -24))), 6);
        assertEquals(FIRST_PULSE, generated(book));
    }

    @Test
    void slidingToAnotherCellWithoutLiftingTheFirstKeelDoesNotAddWork() {
        var book = book();
        crushedOnce(book);
        observe(book, lifted(A, 3, 5, 0.3), 4);
        observe(book, report(impact(ontoGround(A, 6, 5, 0, 0, new BlockCell(24, 0, 0)))), 6);
        assertEquals(FIRST_PULSE, generated(book));
    }

    @Test
    void aSecondBearingWithoutConfirmedDepartureCannotRestartAnEpisode() {
        var book = book();
        crushedOnce(book);
        observe(book, report(impact(rollingKeel(24, 0))), 6);
        assertEquals(FIRST_PULSE, generated(book));
        assertEquals(1, all(book).size());
    }

    private static CollisionWitness rollingKeel(int offset, int translation) {
        var base = ontoGround(A, 6, 5, translation, 0, new BlockCell(offset, 0, 0));
        var body = base.bodyA();
        var k = body.before().kinematics();
        var frame = new ShipFrame(base.dimension(), body.point(), base.point(),
                Rotation.ofAxisAngle(0, 0, -1, 0.01), 1);
        var spin = new WorldVector(0, 0, -0.3);
        var mass = new MassProperties(1_000, new ModelPoint(12.5, 0.5, 0.5));
        var inertia = InertiaTensor.rowMajor(1_000, 0, 0, 0, 48_000, 0, 0, 0, 48_000);
        var arm = base.point().minus(frame.toWorld(mass.centreOfMassInModel()));
        var velocity = body.preContactPointVelocity().minus(spin.cross(arm));
        var motion = new ShipKinematics(A, frame, mass, inertia, velocity, spin, k.sourceTick(), k.physTickIndex());
        var before = new CollisionWitness.Sample(motion, body.before().actuatorGeneration(), 1, 6, 6);
        var impulse = new WorldVector(0, 1_000, 0);
        var response = new ShipKinematics(A, frame, mass, inertia, velocity.plus(impulse.scaled(1.0 / mass.massKg())),
                spin.plus(arm.cross(impulse).scaled(1.0 / 48_000)), k.sourceTick(), k.physTickIndex() + 1);
        var after = new CollisionWitness.Sample(response, body.before().actuatorGeneration(), 1, 7, 7);
        var rolled = new CollisionWitness.Body(before, before, after, frame, body.cell(), body.point(),
                frame.toModel(base.normal()), body.preContactPointVelocity(), Optional.of(impulse));
        return new CollisionWitness(base.dimension(), rolled, base.bodyB(), base.point(), base.normal(),
                base.stepFraction(), base.closingSpeed(), Optional.empty(), base.confidence(), base.engine(),
                base.provenance(), base.separationMetres());
    }

    @Test
    void touchingTheNextLayerDownAtTheSameSpeedIsTheSameCrash() {
        ContactEpisodeBook book = book();
        crushedOnce(book);
        // The contacted cells are gone, so the bodies part by more than 0.1 m for three steps ...
        observe(book, lifted(A, 3, 5, 0.3), 4);
        assertTrue(book.snapshot().open().isEmpty() || book.snapshot().open().get(0).separated());
        // ... and meet again one layer deeper, lighter, at no more closing speed.
        observe(book, report(impact(ontoGround(A, 6, 10.0, 600, new ModelPoint(0.5, 0.5, 3.0)))), 6);
        assertEquals(2, all(book).size(), "a new episode identity, but no new work");
        assertEquals(FIRST_PULSE, generated(book));
        assertEquals(1, events(book, EventKind.CONTINUATION));
        // The next layer again, and again: still nothing new.
        observe(book, lifted(A, 7, 10, 0.3), 7);
        observe(book, report(impact(ontoGround(A, 11, 9.0, 300, new ModelPoint(0.5, 0.5, 4.0)))), 8);
        assertEquals(FIRST_PULSE, generated(book));
        assertEquals(2, events(book, EventKind.CONTINUATION));
        // A continuation cannot renew the 40-tick window indefinitely.
        observe(book, lifted(A, 12, 15, 0.3), 9);
        observe(book, report(impact(ontoGround(A, 55, 10.0))), 45);
        assertEquals(2 * FIRST_PULSE, generated(book));
    }

    @Test
    void reContactAddsOnlyTheWorkOfGenuinelyNewClosingSpeed() {
        ContactEpisodeBook book = book();
        crushedOnce(book);
        observe(book, lifted(A, 3, 5, 0.3), 4);
        // Thrust drove her in harder: 20 m/s measured after the mass change. Only the speed above 10 m/s is new:
        // ½ m (20² - 10²) = ½ · 1,000 · 300.
        observe(book, report(impact(ontoGround(A, 6, 20.0))), 6);
        assertEquals(FIRST_PULSE + 150_000, generated(book));
    }

    @Test
    void reContactAfterTheWindowIsANewCrash() {
        ContactEpisodeBook book = book();
        crushedOnce(book);
        observe(book, lifted(A, 3, 5, 0.3), 4);
        observe(book, resting(A, 6, 6), 5 + ContactEpisodeBook.CONTINUATION_TICKS);
        observe(book, report(impact(ontoGround(A, 50, 10.0))), 6 + ContactEpisodeBook.CONTINUATION_TICKS);
        assertEquals(2 * FIRST_PULSE, generated(book));
        assertEquals(0, events(book, EventKind.CONTINUATION));
    }

    @Test
    void aSeparationWhoseWorkWasAllRefusedLeavesTheNextContactAFullCrash() {
        ContactEpisodeBook book = book();
        observe(book, report(impact(ontoGround(A, 1, 10.0))), 1);
        EpisodeRecord episode = book.snapshot().open().get(0);
        Reserved slice = assertInstanceOf(Reserved.class, book.reserve(episode.id(), FIRST_PULSE, 0, 2));
        // A protection refused it all: no cell was removed, so a second contact is not a deeper layer.
        book.acknowledge(new Receipt(slice.slice(), Receipt.Outcome.REFUSED, 0, 0, FIRST_PULSE, 0, 0, 0), 3);
        observe(book, lifted(A, 3, 5, 0.3), 4);
        observe(book, report(impact(ontoGround(A, 6, 10.0))), 6);
        assertEquals(2 * FIRST_PULSE, generated(book));
    }

    @Test
    void aGatedSlideCannotReplaceTheEarlierImpactBudget() {
        ContactEpisodeBook book = book();
        crushedOnce(book);
        observe(book, lifted(A, 3, 5, 0.3), 4);
        observe(book, report(impact(ontoGround(A, 6, 10.0))), 6);
        observe(book, report(impact(EpisodeFixtures.sliding(A, 7, 30, 29, 9810))), 7);
        assertEquals(1, events(book, EventKind.SLIDE_GATED));
        long withSlide = generated(book);
        observe(book, lifted(A, 9, 12, 0.3), 8);
        observe(book, report(impact(ontoGround(A, 13, 9.0))), 9);
        assertEquals(2, events(book, EventKind.CONTINUATION));
        assertEquals(withSlide, generated(book));
    }

    @Test
    void refusalAfterSeparationClearsTheProvisionalContinuation() {
        ContactEpisodeBook book = book();
        observe(book, report(impact(ontoGround(A, 1, 10.0))), 1);
        EpisodeRecord episode = book.snapshot().open().get(0);
        Reserved slice = assertInstanceOf(Reserved.class, book.reserve(episode.id(), FIRST_PULSE, 0, 2));
        observe(book, lifted(A, 3, 5, 0.3), 4);
        book.acknowledge(new Receipt(slice.slice(), Receipt.Outcome.REFUSED, 0, 0, FIRST_PULSE, 0, 0, 0), 5);
        observe(book, report(impact(ontoGround(A, 6, 10.0))), 6);
        assertEquals(2 * FIRST_PULSE, generated(book));
    }

    @Test
    void forgettingTheShipForgetsItsContinuation() {
        ContactEpisodeBook book = book();
        crushedOnce(book);
        observe(book, lifted(A, 3, 5, 0.3), 4);
        book.forget(A.ship(), 5);
        observe(book, report(impact(ontoGround(A, 6, 10.0))), 6);
        assertEquals(0, events(book, EventKind.CONTINUATION));
    }
}
