package dev.voidcraft.application.lifesupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.content.IonCurrent;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.LongPredicate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * ADR-0109 D10: the ion current's push, applied from inside the life-support hook after the drift check as a server
 * velocity marked hurt. The rig below is the hook's own per-tick sequence against a client that does what an honest one
 * does: a weightless client keeps the velocity it was last told, and a velocity the server sends marked hurt reaches it
 * at the start of the next tick, where the server also notes it for the drift check.
 */
class WeightlessPushTest {

    private static final WorldVector PUSH = IonCurrent.accelerationPerTick(12_345L);

    /** One weightless player, the server's view of them, and the hook's calls in the hook's order. */
    private static final class Rig {

        final WeightlessDriftCheck drift = new WeightlessDriftCheck();
        final WeightlessPush push = new WeightlessPush();
        WorldPoint truePosition = new WorldPoint(0, 64, 0);
        WorldPoint seen = truePosition;
        WorldPoint lastSeen = truePosition;
        WorldVector clientVelocity = WorldVector.ZERO;
        WorldVector cheat = WorldVector.ZERO;
        WorldVector serverVelocity = WorldVector.ZERO;
        boolean hurtMarked;
        boolean weightless = true;
        boolean touching;
        Optional<WorldVector> noted = Optional.empty();
        LongPredicate late = tick -> false;
        WorldVector field = PUSH;
        long tick;
        int rewinds;
        final List<WorldVector> told = new ArrayList<>();
        final List<WorldVector> clientVelocities = new ArrayList<>();
        int echoesIgnored;
        int impulsesTaken;

        Rig() {
            drift.observe(truePosition, false, 0);
        }

        void run(int ticks) {
            for (int i = 0; i < ticks; i++) {
                step();
            }
        }

        /** One server tick: the level's tracking sends what is hurt-marked, the client moves, then the hook runs. */
        void step() {
            tick++;
            if (hurtMarked) {
                clientVelocity = serverVelocity;
                noted = Optional.of(serverVelocity);
                hurtMarked = false;
            } else {
                noted = Optional.empty();
            }
            if (touching) {
                clientVelocity = WorldVector.ZERO;
            }
            clientVelocities.add(clientVelocity);
            truePosition = truePosition.plus(clientVelocity.plus(cheat));
            if (!late.test(tick)) {
                seen = truePosition;
            }
            boolean own = push.ownEcho(noted);
            if (noted.isPresent()) {
                if (own) {
                    echoesIgnored++;
                } else {
                    impulsesTaken++;
                    drift.impulse(seen, noted.get(), tick);
                }
            }
            if (!hurtMarked) {
                serverVelocity = seen.minus(lastSeen);
            }
            lastSeen = seen;
            WeightlessDriftCheck.Verdict verdict = drift.observe(seen, !touching, tick);
            if (verdict == WeightlessDriftCheck.Verdict.REWIND) {
                rewinds++;
                truePosition = drift.rewindTo();
                seen = truePosition;
                lastSeen = truePosition;
                serverVelocity = drift.referenceVelocity();
                hurtMarked = true;
                return;
            }
            Optional<WorldVector> velocity = push.apply(weightless, drift, field, serverVelocity, hurtMarked, tick);
            if (velocity.isPresent()) {
                serverVelocity = velocity.get();
                hurtMarked = true;
                told.add(velocity.get());
            }
        }
    }

    /** Long enough for a player at rest to have their line taken: three windows. */
    private static void settle(Rig rig) {
        rig.run(70);
    }

    @Nested
    @DisplayName("the push in the hook's own sequence")
    class Loop {

        @Test
        @DisplayName("an honest player pushed every tick for 600 ticks is never rewound, gains 0.3 m/s^2 along the "
                + "seed's direction, and is told the line's velocity each tick")
        void honest() {
            Rig rig = new Rig();
            rig.field = WorldVector.ZERO;
            settle(rig);
            rig.field = PUSH;
            int pushed = 600;
            WorldVector before = rig.clientVelocity;
            rig.run(pushed);
            assertEquals(0, rig.rewinds);
            assertEquals(0, rig.drift.violations());
            WorldVector gained = rig.clientVelocity.minus(before);
            // The client holds the velocity told at the end of the last tick but one, so 599 pushes have reached it.
            double perTick = gained.length() / (pushed - 1);
            assertEquals(IonCurrent.STRENGTH_PER_TICK_SQUARED, perTick, IonCurrent.STRENGTH_PER_TICK_SQUARED * 0.01);
            assertEquals(IonCurrent.STRENGTH_METRES_PER_SECOND_SQUARED, perTick * 400.0,
                    IonCurrent.STRENGTH_METRES_PER_SECOND_SQUARED * 0.01, "metres per second squared");
            WorldVector direction = IonCurrent.direction(12_345L);
            assertEquals(direction.x(), gained.x() / gained.length(), 1.0e-9);
            assertEquals(direction.z(), gained.z() / gained.length(), 1.0e-9);
            assertEquals(0.0, gained.y(), 0.0);
            // And the distance: v0 = 0, so 0.5 a t^2 over the pushed ticks, to a percent.
            WorldVector moved = rig.truePosition.minus(new WorldPoint(0, 64, 0));
            double expected = 0.5 * IonCurrent.STRENGTH_PER_TICK_SQUARED * pushed * pushed;
            assertEquals(expected, moved.length(), expected * 0.02);
        }

        @Test
        @DisplayName("the told velocity each tick is the line's own: previous told plus the acceleration, exactly")
        void toldIsTheLine() {
            Rig rig = new Rig();
            rig.field = WorldVector.ZERO;
            settle(rig);
            rig.field = PUSH;
            rig.run(50);
            assertEquals(50, rig.told.size());
            for (int i = 1; i < rig.told.size(); i++) {
                assertEquals(rig.told.get(i - 1).x() + PUSH.x(), rig.told.get(i).x(), 1.0e-15);
                assertEquals(rig.told.get(i - 1).z() + PUSH.z(), rig.told.get(i).z(), 1.0e-15);
            }
        }

        @Test
        @DisplayName("a player pushed along while drifting keeps the drift: the push builds on the line")
        void buildsOnTheDrift() {
            Rig rig = new Rig();
            rig.field = WorldVector.ZERO;
            rig.clientVelocity = new WorldVector(0.05, 0.0, -0.02);
            settle(rig);
            WorldVector drifting = rig.drift.referenceVelocity();
            assertEquals(0.05, drifting.x(), 1.0e-9);
            rig.field = PUSH;
            rig.run(100);
            assertEquals(drifting.x() + 100 * PUSH.x(), rig.drift.referenceVelocity().x(), 1.0e-12);
            assertEquals(drifting.z() + 100 * PUSH.z(), rig.drift.referenceVelocity().z(), 1.0e-12);
            assertEquals(0, rig.rewinds);
        }

        @Test
        @DisplayName("a cheating client in the field is still rewound, because the push did not blind the check")
        void cheaterIsStillCaught() {
            Rig rig = new Rig();
            rig.field = WorldVector.ZERO;
            settle(rig);
            rig.field = PUSH;
            rig.run(200);
            assertEquals(0, rig.rewinds);
            rig.cheat = new WorldVector(0.2, 0.0, 0.0);
            rig.run(400);
            assertTrue(rig.rewinds >= 1, "rewound within 20 seconds of cheating");
        }

        @Test
        @DisplayName("an honest player leaving the field is not struck: the line carries what it gave them")
        void leavingTheField() {
            Rig rig = new Rig();
            rig.field = WorldVector.ZERO;
            settle(rig);
            rig.field = PUSH;
            rig.run(200);
            rig.field = WorldVector.ZERO;
            rig.run(2_000);
            assertEquals(0, rig.rewinds);
            assertEquals(0, rig.drift.violations());
        }

        @Test
        @DisplayName("touching something stops the push, and it resumes a second after leaving contact")
        void contact() {
            Rig rig = new Rig();
            rig.field = WorldVector.ZERO;
            settle(rig);
            rig.field = PUSH;
            rig.run(40);
            int pushedBefore = rig.told.size();
            rig.touching = true;
            rig.run(30);
            assertEquals(pushedBefore, rig.told.size(), "nothing is pushed while they hold on");
            rig.touching = false;
            rig.clientVelocity = new WorldVector(0.05, 0.0, 0.0);
            rig.run(15);
            assertEquals(pushedBefore, rig.told.size(), "nor while their new line is being measured");
            rig.run(30);
            assertTrue(rig.told.size() > pushedBefore, "and it resumes once the line is known");
            assertEquals(0, rig.rewinds);
        }
    }

    @Nested
    @DisplayName("packet timing never changes the velocity the player is told")
    class Bunching {

        private List<WorldVector> run(LongPredicate late) {
            Rig rig = new Rig();
            rig.field = WorldVector.ZERO;
            rig.clientVelocity = new WorldVector(0.08, 0.0, 0.03);
            settle(rig);
            rig.late = late;
            rig.field = PUSH;
            rig.run(900);
            assertEquals(0, rig.rewinds, "an honest player with late packets is never rewound");
            return rig.told;
        }

        @Test
        @DisplayName("a stalled tick then a tick holding three ticks of movement, repeating, tells the player exactly "
                + "what steady packets tell them")
        void stalledThenBunched() {
            List<WorldVector> steady = run(tick -> false);
            List<WorldVector> bunched = run(tick -> tick % 4 != 0);
            assertEquals(steady.size(), bunched.size());
            for (int i = 0; i < steady.size(); i++) {
                assertEquals(steady.get(i), bunched.get(i), "tick " + i);
            }
        }

        @Test
        @DisplayName("a velocity built on one tick's observed displacement would have stopped the player: the "
                + "observed displacement really is wild")
        void theObservedDisplacementIsWild() {
            Rig rig = new Rig();
            rig.field = WorldVector.ZERO;
            rig.clientVelocity = new WorldVector(0.15, 0.0, 0.0);
            settle(rig);
            rig.late = tick -> tick % 4 != 0;
            double smallest = Double.MAX_VALUE;
            double largest = 0;
            for (int i = 0; i < 40; i++) {
                rig.step();
                double speed = rig.serverVelocity.length();
                smallest = Math.min(smallest, speed);
                largest = Math.max(largest, speed);
            }
            assertEquals(0.0, smallest, 1.0e-12, "a stalled tick reads as standing still");
            assertTrue(largest > 0.4, "and a bunched one as three times the speed: " + largest);
        }
    }

    @Nested
    @DisplayName("the push's own echo and an impulse from somewhere else")
    class Echo {

        @Test
        @DisplayName("the echo of the push is ignored, so the check's window is never restarted by it")
        void ownEchoIsIgnored() {
            Rig rig = new Rig();
            rig.field = WorldVector.ZERO;
            settle(rig);
            rig.field = PUSH;
            rig.run(100);
            assertEquals(99, rig.echoesIgnored, "every push but the last has come back");
            assertEquals(0, rig.impulsesTaken, "none of them reached the check as an impulse");
        }

        @Test
        @DisplayName("ownEcho is true only for the velocity the push sent, and never swallows a later real impulse")
        void ownEchoSemantics() {
            WeightlessPush push = new WeightlessPush();
            WeightlessDriftCheck drift = trackingCheck();
            WorldVector sent = push.apply(true, drift, PUSH, WorldVector.ZERO, false, 100).orElseThrow();
            assertTrue(push.ownEcho(Optional.of(sent)));
            assertFalse(push.ownEcho(Optional.of(sent)), "an expectation is spent by one answer");
            WorldVector next = push.apply(true, drift, PUSH, WorldVector.ZERO, false, 101).orElseThrow();
            assertFalse(push.ownEcho(Optional.of(new WorldVector(next.x() + 1.0e-6, next.y(), next.z()))),
                    "a different velocity is somebody else's impulse");
            push.apply(true, drift, PUSH, WorldVector.ZERO, false, 102);
            assertFalse(push.ownEcho(Optional.empty()), "no echo this tick");
            assertFalse(push.ownEcho(Optional.of(sent)), "and a stale expectation does not linger to match later");
        }

        @Test
        @DisplayName("an impulse already pending the same tick is added to, not erased, expects no echo, and leaves "
                + "the line alone")
        void pendingImpulseIsAddedTo() {
            WeightlessPush push = new WeightlessPush();
            WeightlessDriftCheck drift = trackingCheck();
            WorldVector line = drift.referenceVelocity();
            WorldVector knockback = new WorldVector(0.4, 0.1, -0.2);
            WorldVector told = push.apply(true, drift, PUSH, knockback, true, 100).orElseThrow();
            assertEquals(knockback.x() + PUSH.x(), told.x(), 1.0e-15);
            assertEquals(knockback.y() + PUSH.y(), told.y(), 1.0e-15);
            assertEquals(knockback.z() + PUSH.z(), told.z(), 1.0e-15);
            assertEquals(line, drift.referenceVelocity(), "the line is the impulse's to set, not ours");
            assertFalse(push.ownEcho(Optional.of(told)), "it comes back as a real impulse");
        }

        @Test
        @DisplayName("in the rig, a knockback the same tick as a push is the new line plus the push, and is taken as "
                + "an impulse, not ignored as an echo")
        void knockbackInTheRig() {
            Rig rig = new Rig();
            rig.field = WorldVector.ZERO;
            settle(rig);
            rig.field = PUSH;
            rig.run(30);
            WorldVector knock = new WorldVector(0.3, 0.0, 0.3);
            rig.serverVelocity = knock;
            rig.hurtMarked = true;
            int impulsesBefore = rig.impulsesTaken;
            rig.run(2);
            assertEquals(impulsesBefore + 1, rig.impulsesTaken, "the knockback reached the check as an impulse");
            rig.run(500);
            assertEquals(0, rig.rewinds);
            assertEquals(0, rig.drift.violations());
        }
    }

    @Nested
    @DisplayName("who is pushed")
    class Eligibility {

        @Test
        @DisplayName("a player who is not weightless is never pushed, whatever the check's state")
        void notWeightless() {
            WeightlessPush push = new WeightlessPush();
            assertEquals(Optional.empty(), push.apply(false, trackingCheck(), PUSH, WorldVector.ZERO, false, 100));
            assertEquals(Optional.empty(), push.apply(false, trackingCheck(), PUSH, WorldVector.ZERO, true, 100));
            Rig rig = new Rig();
            rig.weightless = false;
            settle(rig);
            rig.run(200);
            assertEquals(0, rig.told.size());
            assertEquals(WorldVector.ZERO, rig.clientVelocity);
        }

        @Test
        @DisplayName("no field, no push; and an untracked check, no push")
        void nothingToPush() {
            WeightlessPush push = new WeightlessPush();
            assertEquals(Optional.empty(),
                    push.apply(true, trackingCheck(), WorldVector.ZERO, WorldVector.ZERO, false, 100));
            WeightlessDriftCheck contact = new WeightlessDriftCheck();
            contact.observe(new WorldPoint(0, 64, 0), false, 0);
            assertEquals(Optional.empty(), push.apply(true, contact, PUSH, WorldVector.ZERO, false, 1));
            assertEquals(Optional.empty(), push.apply(true, contact, PUSH, WorldVector.ZERO, true, 1));
        }

        @Test
        @DisplayName("each tick's push is exactly one acceleration: the line moves by one step a call, never two")
        void oncePerCall() {
            WeightlessPush push = new WeightlessPush();
            WeightlessDriftCheck drift = trackingCheck();
            WorldVector before = drift.referenceVelocity();
            push.apply(true, drift, PUSH, WorldVector.ZERO, false, 100);
            assertEquals(before.x() + PUSH.x(), drift.referenceVelocity().x(), 1.0e-18);
            assertEquals(before.z() + PUSH.z(), drift.referenceVelocity().z(), 1.0e-18);
        }
    }

    /** A check that has measured a line at rest and is tracking it. */
    private static WeightlessDriftCheck trackingCheck() {
        WeightlessDriftCheck check = new WeightlessDriftCheck();
        WorldPoint at = new WorldPoint(0, 64, 0);
        check.observe(at, false, 0);
        for (int tick = 1; tick <= 65; tick++) {
            check.observe(at, true, tick);
        }
        assertTrue(check.accelerate(WorldVector.ZERO, 65).isPresent(), "the fixture must be tracking");
        return check;
    }
}
