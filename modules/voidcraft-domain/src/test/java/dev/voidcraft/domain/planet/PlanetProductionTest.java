package dev.voidcraft.domain.planet;

import static dev.voidcraft.domain.planet.PlanetTransformsTest.BINDING;
import static dev.voidcraft.domain.planet.PlanetTransformsTest.EARTH;
import static dev.voidcraft.domain.planet.PlanetTransformsTest.R;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.planet.PlanetTransitionRequests.Answer;
import dev.voidcraft.domain.planet.PlanetTransitionRequests.Ask;
import dev.voidcraft.domain.planet.PlanetTransitionValidator.Crew;
import dev.voidcraft.domain.planet.PlanetTransitionValidator.Facts;
import dev.voidcraft.domain.planet.PlanetTransitionValidator.Location;
import dev.voidcraft.domain.planet.TransferCompatibility.Mode;
import dev.voidcraft.domain.planet.TransferCompatibility.Participant;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.planet.CubeFace;
import dev.voidcraft.model.planet.PlanetFrames.Motion;
import dev.voidcraft.model.planet.PlanetFrames.SurfaceMotion;
import dev.voidcraft.model.planet.PlanetFrames.VelocityPolicy;
import dev.voidcraft.model.planet.PlanetRegion;
import dev.voidcraft.model.planet.PlanetTransfer;
import dev.voidcraft.model.planet.PlanetTransition;
import dev.voidcraft.model.planet.PlanetTransition.Intent;
import dev.voidcraft.model.planet.PlanetTransition.Refusal;
import dev.voidcraft.model.planet.PlanetTransition.Target;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** Issue #41, ADR-0170: request validation, insertion geometry, arrival clearance, compatibility and the desk. */
class PlanetProductionTest {
    private static final ShipHandle SHIP = new ShipHandle(new ShipKey(41), new ShipEpoch(3));

    private static Ask ask(Intent intent, Optional<Target> target, String key) {
        return new Ask(SHIP, intent, EARTH, target, "pilot", key, new TickStamp(100));
    }

    private static Facts facts(Location location) {
        return new Facts(true, true, true, Optional.of(BINDING), true, 3, false, false, Optional.empty(), location,
                new Crew(2, 1), List.of(), 0);
    }

    private static Refusal judge(Ask ask, Facts facts) {
        return PlanetTransitionValidator.validate(ask, facts).refusal();
    }

    @Test
    void anOrbitEntryInsideTheRendezvousRangeIsAcceptedAndEveryCheckNamesItsRefusal() {
        Ask enter = ask(Intent.ENTER_ORBIT, Optional.empty(), "k");
        Location near = new Location.InSpace(200_000);
        assertEquals(Refusal.NONE, judge(enter, facts(near)));
        Facts base = facts(near);
        assertEquals(Refusal.UNAVAILABLE, judge(enter, new Facts(false, true, true, base.binding(), true, 3, false,
                false, Optional.empty(), near, base.crew(), List.of(), 0)));
        assertEquals(Refusal.DISABLED, judge(enter, new Facts(true, false, true, base.binding(), true, 3, false,
                false, Optional.empty(), near, base.crew(), List.of(), 0)));
        assertEquals(Refusal.UNKNOWN_BODY, judge(enter, new Facts(true, true, false, base.binding(), true, 3, false,
                false, Optional.empty(), near, base.crew(), List.of(), 0)));
        assertEquals(Refusal.NOT_BOUND, judge(enter, new Facts(true, true, true, Optional.empty(), true, 3, false,
                false, Optional.empty(), near, base.crew(), List.of(), 0)));
        assertEquals(Refusal.SHIP_NOT_ACTIVE, judge(enter, new Facts(true, true, true, base.binding(), false, 3,
                false, false, Optional.empty(), near, base.crew(), List.of(), 0)));
        assertEquals(Refusal.STALE_EPOCH, judge(enter, new Facts(true, true, true, base.binding(), true, 4, false,
                false, Optional.empty(), near, base.crew(), List.of(), 0)));
        assertEquals(Refusal.BUSY, judge(enter, new Facts(true, true, true, base.binding(), true, 3, true,
                false, Optional.empty(), near, base.crew(), List.of(), 0)));
        assertEquals(Refusal.SHIP_DESTROYED, judge(enter, new Facts(true, true, true, base.binding(), true, 3, false,
                true, Optional.empty(), near, base.crew(), List.of(), 0)));
        assertEquals(Refusal.POLICY, judge(enter, new Facts(true, true, true, base.binding(), true, 3, false,
                false, Optional.of("a match"), near, base.crew(), List.of(), 0)));
        assertEquals(Refusal.OUT_OF_RANGE, judge(enter, facts(new Location.InSpace(
                PlanetInsertion.rendezvousHeight(BINDING) + 1))));
        assertEquals(Refusal.WRONG_DIMENSION, judge(enter, facts(new Location.OnSurface(40_000,
                PlanetRegion.UPPER_ORBIT))));
        assertEquals(Refusal.WRONG_DIMENSION, judge(enter, facts(new Location.Elsewhere("the Nether"))));
        assertEquals(Refusal.TARGET_OUTSIDE_CHART, judge(ask(Intent.ENTER_ORBIT,
                Optional.of(new Target(CubeFace.POS_Y, R + 1, 0)), "k"), facts(near)));
        assertEquals(Refusal.CREW, judge(enter, new Facts(true, true, true, base.binding(), true, 3, false, false,
                Optional.empty(), near, new Crew(PlanetTransfer.MAX_PLAYERS + 1, 0), List.of(), 0)));
        assertEquals(Refusal.CREW, judge(enter, new Facts(true, true, true, base.binding(), true, 3, false, false,
                Optional.empty(), near, new Crew(1, PlanetTransfer.MAX_PASSENGERS), List.of(), 0)));
        assertEquals(Refusal.INCOMPATIBLE_STATE, judge(enter, new Facts(true, true, true, base.binding(), true, 3,
                false, false, Optional.empty(), near, base.crew(), List.of("tractor: towing"), 0)));
        assertEquals(Refusal.QUEUE_FULL, judge(enter, new Facts(true, true, true, base.binding(), true, 3, false,
                false, Optional.empty(), near, base.crew(), List.of(), PlanetTransition.MAX_QUEUED)));
    }

    @Test
    void leavingOrbitNeedsUpperOrbitOnTheSurfaceWorldAndACancelNeedsSomethingInHand() {
        Ask leave = ask(Intent.LEAVE_ORBIT, Optional.empty(), "l");
        assertEquals(Refusal.NONE, judge(leave, facts(new Location.OnSurface(30_000, PlanetRegion.UPPER_ORBIT))));
        assertEquals(Refusal.WRONG_REGION, judge(leave, facts(new Location.OnSurface(3_000,
                PlanetRegion.ATMOSPHERE))));
        assertEquals(Refusal.WRONG_DIMENSION, judge(leave, facts(new Location.InSpace(1_000))));
        Ask cancel = ask(Intent.CANCEL, Optional.empty(), "c");
        assertEquals(Refusal.NOTHING_TO_CANCEL, judge(cancel, facts(new Location.InSpace(1_000))));
        Facts base = facts(new Location.InSpace(1_000));
        assertEquals(Refusal.NONE, judge(cancel, new Facts(true, true, true, base.binding(), true, 3, true, false,
                Optional.empty(), base.location(), base.crew(), List.of(), 0)));
        assertThrows(IllegalArgumentException.class, () -> ask(Intent.LEAVE_ORBIT,
                Optional.of(new Target(CubeFace.POS_Y, 0, 0)), "x"));
    }

    @Test
    void insertionPlacesTheHullInUpperOrbitKeepingHerVelocityAndAttitudeAndNoCarry() {
        // A spinning, moving body: insertion must still carry neither its orbital nor its spin velocity.
        var body = new dev.voidcraft.model.planet.PlanetFrames.BodyFrame(EARTH, PlanetTransformsTest.SPACE, 7,
                new WorldPoint(1_000_000, 0, -500_000), Rotation.ofAxisAngle(0, 1, 0, 0.3),
                new WorldVector(7_800, 0, 0), new WorldVector(0, 0.001, 0));
        WorldVector up = new WorldVector(0, R + 120_000, 0);
        Motion pilot = PlanetTransformsTest.motion(body.centre().plus(rotated(body, up)),
                new WorldVector(5, -40, 2), Rotation.IDENTITY);
        SurfaceMotion captured = PlanetTransforms.captureAssisted(BINDING, body, pilot, false);
        SurfaceMotion inserted = PlanetInsertion.insert(BINDING, body, pilot, Optional.empty());
        assertEquals(PlanetInsertion.INSERTION_HEIGHT, inserted.height(), 1e-9);
        assertEquals(CubeFace.POS_Y, inserted.address().face());
        assertEquals(captured.address(), inserted.address());
        assertEquals(captured.linearVelocity(), inserted.linearVelocity());
        assertEquals(captured.angularVelocity(), inserted.angularVelocity());
        assertEquals(captured.rotation(), inserted.rotation());
        assertEquals(VelocityPolicy.ASSISTED_PILOT, inserted.policy());
        // The pilot's own 40 m/s descent is kept to the millimetre per second; 7.8 km/s of orbit is not added.
        assertEquals(40.0, inserted.linearVelocity().length(), 1.0);
        assertTrue(inserted.linearVelocity().length() < 100);
        SurfaceMotion targeted = PlanetInsertion.insert(BINDING, body, pilot,
                Optional.of(new Target(CubeFace.NEG_Z, 1_000, -2_000)));
        assertEquals(CubeFace.NEG_Z, targeted.address().face());
        assertEquals(1_000, targeted.address().u(), 0);
        assertEquals(-2_000, targeted.address().v(), 0);
        assertEquals(PlanetInsertion.INSERTION_HEIGHT, targeted.height(), 0);
        // Already deep in the bands: still inserted into upper orbit, never lower than the release line allows.
        Motion deep = PlanetTransformsTest.motion(body.centre().plus(rotated(body,
                new WorldVector(0, R + 3_000, 0))), WorldVector.ZERO, Rotation.IDENTITY);
        assertEquals(PlanetInsertion.INSERTION_HEIGHT, PlanetInsertion.insert(BINDING, body, deep, Optional.empty())
                .height(), 0);
        Motion far = PlanetTransformsTest.motion(body.centre().plus(rotated(body,
                new WorldVector(0, R + PlanetInsertion.rendezvousHeight(BINDING) + 10, 0))), WorldVector.ZERO,
                Rotation.IDENTITY);
        assertThrows(IllegalArgumentException.class, () -> PlanetInsertion.insert(BINDING, body, far,
                Optional.empty()));
        // At the native move's own tick the same hull is placed, never refused: a durable intent is not quarantined
        // because the body moved her past the range while the transfer was prepared (review of #41).
        assertEquals(PlanetInsertion.INSERTION_HEIGHT, PlanetInsertion.insertAtMove(BINDING, body, far,
                Optional.empty()).height(), 0);
        assertEquals(CubeFace.POS_Y, PlanetInsertion.insertAtMove(BINDING, body, far,
                Optional.of(new Target(CubeFace.POS_Y, R + 5, 0))).address().face());
        assertTrue(PlanetInsertion.INSERTION_HEIGHT < PlanetApproach.CAPTURE_HEIGHT);
        assertTrue(PlanetInsertion.INSERTION_HEIGHT > PlanetApproach.LOW_ORBIT_HEIGHT);
        assertEquals(290_000, PlanetInsertion.rendezvousHeight(BINDING), 0);
    }

    private static WorldVector rotated(
            dev.voidcraft.model.planet.PlanetFrames.BodyFrame body, WorldVector bodyAxes) {
        return body.rotation().rotate(new dev.voidcraft.model.space.ModelVector(bodyAxes.x(), bodyAxes.y(),
                bodyAxes.z()));
    }

    @Test
    void theArrivalWalkLeavesTheBuildBandByTheNearerSideThenStepsAway() {
        // Clear above or below: try in place first, then step away from the band.
        assertEquals(List.of(0.0, 32.0, 64.0), ArrivalClearance.candidates(700, 720, -384, 639).subList(0, 3));
        assertEquals(List.of(0.0, -32.0), ArrivalClearance.candidates(-500, -400, -384, 639).subList(0, 2));
        // Overlapping near the top: up by the overlap and the margin.
        List<Double> top = ArrivalClearance.candidates(630, 650, -384, 639);
        assertEquals(640 + ArrivalClearance.MARGIN - 630, top.get(0), 1e-9);
        assertEquals(top.get(0) + ArrivalClearance.STEP, top.get(1), 1e-9);
        // Overlapping near the bottom: down.
        List<Double> bottom = ArrivalClearance.candidates(-390, -370, -384, 639);
        assertEquals(-384 - ArrivalClearance.MARGIN - (-370), bottom.get(0), 1e-9);
        assertTrue(bottom.get(1) < bottom.get(0));
        assertEquals(ArrivalClearance.MAX_CANDIDATES, top.size());
        for (double dy : top) { assertTrue(630 + dy >= 640 + ArrivalClearance.MARGIN - 1e-9); }
        assertThrows(IllegalArgumentException.class, () -> ArrivalClearance.candidates(10, 0, -384, 639));
        assertThrows(IllegalArgumentException.class, () -> ArrivalClearance.candidates(Double.NaN, 0, -384, 639));
    }

    @Test
    void compatibilityReportsEveryParticipantAndBlocksByNameAndAThrowingOneBlocksToo() {
        TransferCompatibility compatibility = new TransferCompatibility();
        compatibility.register(Participant.keyed("components", "keyed"));
        compatibility.register(Participant.derived("atmosphere", "rebuilt"));
        compatibility.register(Participant.blocksWhile("tractor", "one world",
                ship -> ship.value() == 41 ? Optional.of("towing") : Optional.empty()));
        compatibility.register(Participant.blocksWhile("broken", "throws", ship -> {
            throw new IllegalStateException("boom");
        }));
        assertThrows(IllegalArgumentException.class, () -> compatibility.register(Participant.keyed("components",
                "twice")));
        var report = compatibility.report(new ShipKey(41));
        assertEquals(4, report.size());
        assertEquals(Mode.KEYED, report.get(0).mode());
        assertEquals(List.of("tractor: towing", "broken: could not be assessed (IllegalStateException)"),
                compatibility.blockers(new ShipKey(41)));
        assertEquals(List.of("broken: could not be assessed (IllegalStateException)"),
                compatibility.blockers(new ShipKey(7)));
    }

    @Test
    void theDeskQueuesOneRequestAShipRecognisesReplaysAndWithdrawsOnCancel() {
        PlanetTransitionDesk desk = new PlanetTransitionDesk();
        Ask first = ask(Intent.ENTER_ORBIT, Optional.empty(), "s1#1");
        Ask other = new Ask(new ShipHandle(new ShipKey(42), ShipEpoch.INITIAL), Intent.ENTER_ORBIT, EARTH,
                Optional.empty(), "pilot", "s2#1", new TickStamp(1));
        assertTrue(desk.replay("s1#1").isEmpty());
        assertEquals(1, desk.record(first, new Answer(Refusal.NONE, false, 1, "")));
        assertEquals(2, desk.record(other, new Answer(Refusal.NONE, false, 2, "")));
        assertEquals(0, desk.record(ask(Intent.ENTER_ORBIT, Optional.empty(), "s1#2"),
                Answer.refused(Refusal.BUSY, "")));
        assertEquals(2, desk.size());
        assertEquals(1, desk.position(SHIP.ship()));
        assertEquals(2, desk.position(new ShipKey(42)));
        Answer replayed = desk.replay("s1#1").orElseThrow();
        assertTrue(replayed.duplicate());
        assertTrue(replayed.accepted());
        assertEquals(1, replayed.queuePosition());
        assertEquals(Refusal.BUSY, desk.replay("s1#2").orElseThrow().refusal());
        // A cancel is answered, never queued.
        desk.record(ask(Intent.CANCEL, Optional.empty(), "s1#3"), new Answer(Refusal.NONE, false, 0, ""));
        assertEquals(2, desk.size());
        assertTrue(desk.withdraw(SHIP.ship()).isPresent());
        assertFalse(desk.queued(SHIP.ship()));
        assertEquals(1, desk.position(new ShipKey(42)));
        // A request refused when its turn came is answered so if replayed.
        desk.amend("s2#1", Answer.refused(Refusal.STALE_EPOCH, "re-incarnated"));
        assertEquals(Refusal.STALE_EPOCH, desk.replay("s2#1").orElseThrow().refusal());
        desk.amend("never-seen", Answer.refused(Refusal.BUSY, ""));
        assertTrue(desk.replay("never-seen").isEmpty());
        assertEquals(42, desk.poll().orElseThrow().ask().ship().ship().value());
        assertTrue(desk.poll().isEmpty());
        for (int i = 0; i < PlanetTransitionDesk.REMEMBERED + 10; i++) {
            desk.record(ask(Intent.ENTER_ORBIT, Optional.empty(), "r" + i), Answer.refused(Refusal.BUSY, ""));
        }
        assertTrue(desk.replay("r0").isEmpty());
        assertTrue(desk.replay("r" + (PlanetTransitionDesk.REMEMBERED + 9)).isPresent());
        assertTrue(new CelestialKey("voidcraft", "sol/earth").equals(EARTH));
    }
}
