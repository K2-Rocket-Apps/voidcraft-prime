package dev.voidcraft.domain.farhull;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.farhull.FarHullEntry;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #999: who is sent which far hull, how often, and why one stops.
 *
 * <p>Red without the code: none of it compiles without {@link FarHullStream}; a stream that ignored {@code hidden}
 * would send the cloaked hull in {@link #aHiddenHullIsNeverSentAndIsWithdrawn}; one with a flat range would send the
 * shuttle at 8 km or miss the capital hull at 40 km; one without the drift check would wait the full interval after a
 * hull turned hard.
 */
class FarHullStreamTest {

    private static final FarHullInterest.Config CONFIG = FarHullInterest.Config.defaults(640);
    private static final WorldPoint EYE = new WorldPoint(0, 100, 0);

    private static FarHullStream.Sighting at(long id, double x, double radius, boolean hidden, boolean jumped,
            WorldVector velocity) {
        return new FarHullStream.Sighting(id, 1, 1, new WorldPoint(x, 100, 0), new ModelPoint(0, 0, 0),
                Rotation.IDENTITY, velocity, WorldVector.ZERO, radius, jumped, hidden);
    }

    private static FarHullStream.Sighting at(long id, double x, double radius) {
        return at(id, x, radius, false, false, WorldVector.ZERO);
    }

    @Test
    @DisplayName("range follows size: a 260 m-radius capital hull at 40 km is sent, a 10 m shuttle at 8 km is not")
    void rangeFollowsSize() {
        assertEquals(48_000, FarHullInterest.range(CONFIG, 260, 1e9), 1e-9, "capped by the server");
        assertEquals(32_000, FarHullInterest.range(CONFIG, 260, 32_000), 1e-9, "capped by the player");
        assertEquals(2_000, FarHullInterest.range(CONFIG, 10, 32_000), 1e-9);
        assertEquals(1_000, FarHullInterest.range(CONFIG, 2, 32_000), 1e-9, "never under the minimum");
        assertEquals(0, FarHullInterest.range(CONFIG, 260, 0), "a player who turned it off is sent nothing");
        FarHullStream stream = new FarHullStream();
        List<FarHullEntry> sent = stream.plan(0, EYE, 48_000, CONFIG, List.of(at(1, 40_000, 260), at(2, 8_000, 10)),
                Set.of());
        assertEquals(Set.of(1L), stream.sentIds());
        assertEquals(1, sent.size());
    }

    @Test
    @DisplayName("inside half the engine's load distance nothing is sent: Valkyrien Skies has her")
    void insideTheEngineRadiusNothingIsSent() {
        FarHullStream stream = new FarHullStream();
        assertTrue(stream.plan(0, EYE, 32_000, CONFIG, List.of(at(1, 300, 60)), Set.of()).isEmpty());
    }

    @Test
    @DisplayName("a hidden hull is never sent, and one that becomes hidden is withdrawn as HIDDEN")
    void aHiddenHullIsNeverSentAndIsWithdrawn() {
        FarHullStream stream = new FarHullStream();
        assertTrue(stream.plan(0, EYE, 32_000, CONFIG, List.of(at(1, 5_000, 100, true, false, WorldVector.ZERO)),
                Set.of()).isEmpty());
        stream.plan(1, EYE, 32_000, CONFIG, List.of(at(1, 5_000, 100)), Set.of());
        List<FarHullEntry> next = stream.plan(2, EYE, 32_000, CONFIG,
                List.of(at(1, 5_000, 100, true, false, WorldVector.ZERO)), Set.of());
        FarHullEntry.Gone gone = assertInstanceOf(FarHullEntry.Gone.class, next.get(0));
        assertEquals(FarHullEntry.Reason.HIDDEN, gone.reason());
        assertTrue(stream.sentIds().isEmpty());
    }

    @Test
    @DisplayName("an absent hull is gone at once (fail closed), RETIRED when it was deleted")
    void absentIsGone() {
        FarHullStream stream = new FarHullStream();
        stream.plan(0, EYE, 32_000, CONFIG, List.of(at(1, 5_000, 100), at(2, 6_000, 100)), Set.of());
        List<FarHullEntry> next = stream.plan(1, EYE, 32_000, CONFIG, List.of(), Set.of(2L));
        assertEquals(2, next.size());
        assertEquals(FarHullEntry.Reason.LEFT_RANGE, ((FarHullEntry.Gone) next.get(0)).reason());
        assertEquals(FarHullEntry.Reason.RETIRED, ((FarHullEntry.Gone) next.get(1)).reason());
    }

    @Test
    @DisplayName("updates are spaced by distance, and go early when the client's extrapolation would drift")
    void updatesAreSpacedAndGoEarlyOnDrift() {
        FarHullStream stream = new FarHullStream();
        WorldVector cruise = new WorldVector(0, 0, 100);
        stream.plan(0, EYE, 32_000, CONFIG, List.of(at(1, 10_000, 200, false, false, cruise)), Set.of());
        assertEquals(40, FarHullInterest.intervalTicks(10_000));
        int sent = 0;
        for (long tick = 1; tick < 20; tick++) {
            WorldPoint flown = new WorldPoint(10_000, 100, 100 * tick / 20.0);
            var sighting = new FarHullStream.Sighting(1, 1, 1, flown, ModelPoint.ORIGIN, Rotation.IDENTITY, cruise,
                    WorldVector.ZERO, 200, false, false);
            sent += stream.plan(tick, EYE, 32_000, CONFIG, List.of(sighting), Set.of()).size();
        }
        assertEquals(0, sent, "straight flight the client extrapolates exactly costs nothing until the interval");
        var turned = new FarHullStream.Sighting(1, 1, 1, new WorldPoint(10_000, 100, 100), ModelPoint.ORIGIN,
                Rotation.ofAxisAngle(0, 1, 0, Math.toRadians(10)), cruise, WorldVector.ZERO, 200, false, false);
        assertEquals(1, stream.plan(20, EYE, 32_000, CONFIG, List.of(turned), Set.of()).size(),
                "a 10 degree turn the last update did not predict goes at once");
    }

    @Test
    @DisplayName("a jump is DISCONTINUOUS; a hull that jumps into view is ARRIVED; one that jumps away is JUMPED")
    void jumps() {
        FarHullStream stream = new FarHullStream();
        FarHullEntry.Update arrived = (FarHullEntry.Update) stream.plan(0, EYE, 32_000, CONFIG,
                List.of(at(1, 5_000, 100, false, true, WorldVector.ZERO)), Set.of()).get(0);
        assertTrue(arrived.arrived() && arrived.discontinuous());
        FarHullEntry.Update moved = (FarHullEntry.Update) stream.plan(1, EYE, 32_000, CONFIG,
                List.of(at(1, 7_000, 100, false, true, WorldVector.ZERO)), Set.of()).get(0);
        assertTrue(moved.discontinuous() && !moved.arrived());
        FarHullEntry.Gone gone = (FarHullEntry.Gone) stream.plan(2, EYE, 32_000, CONFIG,
                List.of(at(1, 900_000, 100, false, true, WorldVector.ZERO)), Set.of()).get(0);
        assertEquals(FarHullEntry.Reason.JUMPED, gone.reason());
        assertTrue(FarHullInterest.isJump(5_000, 300));
        assertTrue(!FarHullInterest.isJump(15, 300), "flying at 300 m/s is not a jump");
    }

    @Test
    @DisplayName("at most the configured number of hulls, the largest-looking first")
    void capByProjectedSize() {
        FarHullInterest.Config two = new FarHullInterest.Config(200, 1_000, 48_000, 320, 2);
        List<FarHullStream.Sighting> fleet = new ArrayList<>();
        fleet.add(at(1, 4_000, 20));
        fleet.add(at(2, 20_000, 250));
        fleet.add(at(3, 2_000, 30));
        FarHullStream stream = new FarHullStream();
        stream.plan(0, EYE, 48_000, two, fleet, Set.of());
        assertEquals(Set.of(3L, 2L), stream.sentIds(), "radius/distance: 0.015 and 0.0125 beat 0.005");
    }

    @Test
    @DisplayName("a level her shape lacks is answered with the nearest held one once a revision, not every retry")
    void aSubstituteLevelIsSentOnceARevision() {
        // A capital hull's finest level can be over the quad cap, so her shape holds L1 and L2 only. The client asks
        // for L0 again every five seconds while it lacks it; each answer was the whole of L1 again, for ever.
        FarHullStream stream = new FarHullStream();
        stream.plan(0, EYE, 48_000, CONFIG, List.of(at(1, 9_000, 260)), Set.of());
        assertTrue(stream.answer(1, 1, 1, 0, 1), "the first ask for L0 is answered with L1");
        assertTrue(!stream.answer(1, 1, 1, 0, 1), "a retry is not answered with L1 again");
        assertTrue(stream.answer(1, 1, 1, 2, 2), "a level she holds is always sent when asked for");
        assertTrue(!stream.answer(1, 1, 2, 0, 1), "not a revision this player was told of");
        assertTrue(!stream.answer(7, 1, 1, 0, 1), "not a hull this player is sent");
        FarHullStream.Sighting edited = new FarHullStream.Sighting(1, 1, 2, new WorldPoint(9_000, 100, 0),
                new ModelPoint(0, 0, 0), Rotation.IDENTITY, WorldVector.ZERO, WorldVector.ZERO, 260, false, false);
        stream.plan(2, EYE, 48_000, CONFIG, List.of(edited), Set.of());
        assertTrue(stream.answer(1, 1, 2, 0, 1), "a new revision's L1 is new to the client");
        assertTrue(!stream.answer(1, 1, 2, 0, 1));
        stream.plan(4, EYE, 48_000, CONFIG, List.of(), Set.of());
        stream.plan(6, EYE, 48_000, CONFIG, List.of(edited), Set.of());
        assertTrue(stream.answer(1, 1, 2, 0, 1), "gone and sent again, the client was told to forget her levels");
    }

    @Test
    @DisplayName("predicted rotation integrates world-axis angular velocity")
    void predictedRotation() {
        Rotation start = Rotation.IDENTITY;
        Rotation after = FarHullStream.predictRotation(start, new WorldVector(0, Math.PI / 2, 0), 1.0);
        assertEquals(Math.PI / 2, FarHullStream.angleBetween(start, after), 1e-9);
    }
}
