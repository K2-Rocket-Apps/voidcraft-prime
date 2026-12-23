package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.warp.WarpOutsideConductor.Card;
import dev.voidcraft.client.warp.WarpOutsideConductor.Frame;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.EventKind;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The Boreshot conductor for someone watching from space: the prototype's own numbers, and the server's events. */
class WarpOutsideConductorTest {

    private static final long S = 1_000_000_000L;
    private static final long FRAME = S / 60;
    private static final AccessibilityConfig PLAIN = AccessibilityConfig.defaults();
    private static final AccessibilityConfig NO_MOTION = new AccessibilityConfig(true, false, false, 1, false, true);
    private static final AccessibilityConfig NO_FLASH = new AccessibilityConfig(false, true, false, 1, false, true);

    private static Warp.Event event(EventKind kind, float radius) {
        return new Warp.Event(kind, 10, 20, -30, radius, 0.6f, -0.8f);
    }

    private static WarpOutsideConductor seen(EventKind kind) {
        WarpOutsideConductor outside = new WarpOutsideConductor();
        outside.add(event(kind, 60), 0);
        return outside;
    }

    @Test
    void everyNumberIsTheOneThePrototypeComputes() throws IOException {
        List<BoreshotGolden> golden = BoreshotGolden.read("golden-outside.txt");
        assertEquals(52, golden.size());
        Frame f = new Frame();
        for (BoreshotGolden g : golden) {
            WarpOutsideConductor.conduct(g.in()[0].equals("arrive"), g.number(1), g.flag(2), g.flag(3), g.flag(4),
                    g.flag(5), f);
            assertEquals(g.number(1), f.seconds, 1e-6);
            // The prototype also fades its own drawing of the ship ("ship"); the game's is a real one.
            g.check("arr", f.arriving);
            g.check("build", f.built);
            g.check("lock", f.locked);
            g.check("glow", f.glow);
            g.check("shot", f.shot);
            g.check("fade", f.fade);
            g.check("F", f.shotColour);
            g.check("G", f.grooves);
            g.check("S", f.shade);
            g.check("C", f.cooled);
            g.check("door", f.door);
            g.check("litC", f.light);
            g.check("litZ", f.lightAt);
            g.check("litR", f.lightReach);
            g.check("cards", f.cardCount);
            for (int i = 0; i < f.cardCount; i++) {
                Card c = f.cards[i];
                g.check("card" + i, c.kind, c.from[0], c.from[1], c.from[2], c.to[0], c.to[1], c.to[2], c.colour[0],
                        c.colour[1], c.colour[2], c.amounts[0], c.amounts[1], c.amounts[2], c.amounts[3]);
            }
        }
    }

    @Test
    void aShipIsSeenGoingOrComingFromTheMomentTheServerSaysSo() {
        for (EventKind kind : List.of(EventKind.DEPART, EventKind.ARRIVE, EventKind.DROP_OUT)) {
            WarpOutsideConductor outside = new WarpOutsideConductor();
            assertEquals(0, outside.count(5 * S));
            assertTrue(outside.add(event(kind, 81.3f), 5 * S));
            assertEquals(1, outside.count(5 * S));
            Frame f = outside.frame(0, 5 * S + S / 4, PLAIN);
            assertEquals(.25, f.seconds, 1e-6, "the shot is now, not ten seconds from now");
            assertEquals(kind == EventKind.DEPART ? 0 : 1, f.arriving, 0);
            assertEquals(kind == EventKind.DROP_OUT ? 1 : 0, f.distress, 0, "one thrown out of her warp is red");
            assertArrayEquals(new double[] {10, 20, -30, .6, -.8},
                    new double[] {f.x, f.y, f.z, f.headingX, f.headingZ}, 1e-6);
            assertEquals(.5, f.scale, .001, "a ship half as large as the prototype's has collars half as large");
        }
    }

    @Test
    void turbulenceIsHerOwnCrewsAndIsNotSeenOutside() {
        WarpOutsideConductor outside = new WarpOutsideConductor();
        assertFalse(outside.add(event(EventKind.TURBULENCE, 32), 0));
        assertEquals(0, outside.count(0));
        assertTrue(outside.add(event(EventKind.DEPART, 32), 0));
    }

    @Test
    void theLastBlocksFadeBeforeItIsOver() {
        for (EventKind kind : List.of(EventKind.DEPART, EventKind.ARRIVE)) {
            WarpOutsideConductor outside = seen(kind);
            long end = kind == EventKind.DEPART ? WarpOutsideConductor.DEPART_NANOS
                    : WarpOutsideConductor.ARRIVE_NANOS;
            assertEquals(1, outside.count(end - 1));
            assertEquals(1, outside.frame(0, S, PLAIN).fade, 0);
            Frame last = outside.frame(0, end - 1, PLAIN);
            assertEquals(0, last.fade, 1e-6);
            assertEquals(0, last.shot, .01);
            for (int i = 0; i < last.cardCount; i++) {
                assertEquals(0, last.cards[i].amounts[0], .001, "and no light is left to cut off");
            }
            assertEquals(0, outside.count(end));
        }
    }

    @Test
    void aFleetGoingAtOnceIsBoundedAndTheOldestMakesRoom() {
        WarpOutsideConductor outside = new WarpOutsideConductor();
        for (int i = 0; i < 20; i++) {
            outside.add(event(EventKind.DEPART, 1 + i), i);
        }
        assertEquals(WarpOutsideConductor.MAX_SEEN, outside.count(20));
        float first = outside.frame(0, 20, PLAIN).scale;
        float last = outside.frame(WarpOutsideConductor.MAX_SEEN - 1, 20, PLAIN).scale;
        assertEquals(13.0 / 20, first / last, 1e-5, "the last eight of the twenty");
        // The first of them ends while the rest go on.
        assertEquals(WarpOutsideConductor.MAX_SEEN - 1, outside.count(WarpOutsideConductor.DEPART_NANOS + 12));
        assertEquals(14.0 / 20, outside.frame(0, 20, PLAIN).scale / last, 1e-5);
        outside.clear();
        assertEquals(0, outside.count(20));
    }

    private static double most(float[] colour) {
        return Math.max(colour[0], Math.max(colour[1], colour[2]));
    }

    /** The prototype has no other hull near the shot of a departure; the game has, and the watcher's own. */
    @Test
    void theShotOfADepartureLightsTheHullsBesideIt() {
        WarpOutsideConductor outside = seen(EventKind.DEPART);
        Frame f = outside.frame(0, S / 25, PLAIN);
        double first = most(f.light);
        assertTrue(first > 5, "0.04 s after the shot the light on a hull beside it is " + first);
        for (int c = 0; c < 3; c++) {
            assertEquals(f.shotColour[c] / most(f.shotColour), f.light[c] / first, 1e-5, "in the shot's own colour");
        }
        assertTrue(Math.abs(f.lightAt) <= f.size[2] && f.lightReach >= 120, "from where she was: " + f.lightAt);
        assertTrue(outside.frame(0, S, PLAIN).lightAt > f.size[2], "and it goes the way she went");
        double before = first;
        for (long now = S / 20; now < WarpOutsideConductor.DEPART_NANOS; now += FRAME) {
            double light = most(outside.frame(0, now, PLAIN).light);
            assertTrue(light <= before + 1e-6, "it only gets weaker");
            before = light;
        }
        assertTrue(before < .05, "and is gone when the picture ends: " + before);

        double calm = 0;
        double dim = 0;
        for (AccessibilityConfig access : List.of(NO_MOTION, NO_FLASH)) {
            double last = 0;
            for (long now = 0; now < WarpOutsideConductor.DEPART_NANOS; now += FRAME) {
                double light = most(outside.frame(0, now, access).light);
                assertTrue(Math.abs(light - last) < .1, "with less motion or flash it comes and goes slowly: " + last
                        + " to " + light);
                last = light;
                calm = access == NO_MOTION ? Math.max(calm, light) : calm;
                dim = access == NO_FLASH ? Math.max(dim, light) : dim;
            }
            assertTrue(last < .05);
        }
        assertTrue(calm > .2 && calm < 2, "she goes into the light: " + calm);
        assertTrue(dim > .1 && dim < 1, "no flash: " + dim);
    }

    /** With reduced flash nothing gets brighter or darker quickly, from the first frame. */
    @Test
    void reducedFlashLimitsHowFastItsLightChanges() {
        double[] worst = new double[2];
        for (int kind = 0; kind < 2; kind++) {
            for (EventKind event : List.of(EventKind.DEPART, EventKind.ARRIVE, EventKind.DROP_OUT)) {
                WarpOutsideConductor outside = seen(event);
                double shot = 0;
                double light = 0;
                double fade = 0;
                for (long now = 0; now < 3 * S; now += FRAME) {
                    Frame f = outside.frame(0, now, kind == 0 ? PLAIN : NO_FLASH);
                    double brightest = 0;
                    for (int i = 0; i < f.cardCount; i++) {
                        Card c = f.cards[i];
                        brightest = Math.max(brightest, c.amounts[0]);
                        assertFalse(kind == 1 && c.kind == Card.GLARE && c.from[2] < 1000, "no flash round the ship");
                    }
                    worst[kind] = Math.max(worst[kind], Math.max(Math.abs(f.shot - shot),
                            Math.max(Math.abs(brightest - light), kind == 1 ? Math.abs(f.fade - fade) : 0)));
                    shot = f.shot;
                    light = brightest;
                    fade = f.fade;
                }
            }
        }
        assertTrue(worst[1] > 0 && worst[1] < .1, "in one frame: " + worst[1]);
        assertTrue(worst[0] > 2, "for everyone else the shot is a flash: " + worst[0]);
    }

    @Test
    void reducedMotionThrowsNothingAndKicksNothing() {
        for (EventKind kind : List.of(EventKind.DEPART, EventKind.ARRIVE, EventKind.DROP_OUT)) {
            WarpOutsideConductor outside = seen(kind);
            float[] ends = null;
            boolean beam = false;
            for (long now = 0; now < 4 * S; now += FRAME) {
                Frame f = outside.frame(0, now, NO_MOTION);
                assertArrayEquals(new float[3], f.kick, 1e-9f);
                assertEquals(1, f.calm, 0);
                for (int i = 0; i < f.cardCount; i++) {
                    Card c = f.cards[i];
                    assertTrue(c.kind == Card.BEAM || c.kind == Card.DOOR, "no square is thrown off");
                    if (c.kind == Card.DOOR) {
                        assertEquals(0, c.amounts[3], 0, "the door does not turn");
                    } else {
                        float[] now3 = {c.from[2], c.to[2]};
                        assertArrayEquals(ends == null ? now3 : ends, now3, "the light round her does not run");
                        ends = now3;
                        beam = true;
                    }
                }
            }
            assertTrue(beam, "there is light round her");
        }
        assertTrue(Math.abs(seen(EventKind.DEPART).frame(0, S / 20, PLAIN).kick[1]) > .5);
        assertArrayEquals(new float[3], seen(EventKind.DEPART).frame(0, S / 20,
                new AccessibilityConfig(false, false, true, 1, false, true)).kick, "reduced shake");
    }

    @Test
    void thereIsRoomForEveryShapeOfLightAtEveryMoment() {
        Frame f = new Frame();
        int most = 0;
        for (int kind = 0; kind < 32; kind++) {
            for (double t = -10.5; t < 8; t += .01) {
                WarpOutsideConductor.conduct((kind & 1) != 0, t, (kind & 2) != 0, (kind & 4) != 0, (kind & 8) != 0,
                        (kind & 16) != 0, f);
                most = Math.max(most, f.cardCount);
            }
        }
        assertEquals(WarpOutsideConductor.MAX_CARDS, most);
    }

    @Test
    void noObjectIsMadeForAFrame() {
        WarpOutsideConductor outside = seen(EventKind.DEPART);
        Frame first = outside.frame(0, S / 10, PLAIN);
        Card card = first.cards[0];
        assertSame(first, outside.frame(0, S, PLAIN));
        assertSame(card, first.cards[0]);
    }

    /** The hulls' real boxes, half beam, half height and half length: see docs/halcyon.md and her sisters'. */
    private static final float[][] HULLS = {
            {7.5f, 2.5f, 11.5f}, {20.5f, 7.5f, 50}, {43, 46, 150}, {66, 45, 128}, {133, 90, 261.5f},
            // A needle, a tower and a plate, for whatever a player builds.
            {3, 3, 120}, {5, 60, 5}, {80, 2, 10}};

    private static Warp.Event told(long show, EventKind kind, int moment, double x) {
        return told(show, kind, moment, x, 0, Rotation.IDENTITY);
    }

    private static Warp.Event told(long show, EventKind kind, int moment, double x, float speed, Rotation attitude) {
        return new Warp.Event(kind, show, new Warp.Sighting(x, 70, -30, 43, 46, 150, attitude, speed, 0, 0), false,
                moment);
    }

    private static Frame only(WarpOutsideConductor outside, long now) {
        assertEquals(1, outside.count(now), "one ship, one picture");
        return outside.frame(0, now, PLAIN);
    }

    private static double brightest(Frame f) {
        double most = 0;
        for (int i = 0; i < f.cardCount; i++) {
            most = Math.max(most, Math.max(f.cards[i].amounts[0], f.cards[i].kind == Card.DOOR
                    ? f.cards[i].amounts[1] : 0));
        }
        return most;
    }

    @Test
    void theCageFitsEveryHullFromTheSmallestToTheLargest() {
        for (float[] half : HULLS) {
            String hull = Arrays.toString(half);
            WarpOutsideConductor outside = new WarpOutsideConductor();
            outside.add(new Warp.Event(EventKind.FORMING, 1, new Warp.Sighting(0, 0, 0, half[0], half[1], half[2],
                    Rotation.IDENTITY, 0, 0, 0), false, 900), 0);
            Frame f = only(outside, S);
            // The shader's own numbers: its collars stand 7.5 blocks of .215 of her half beam off the axis.
            double block = f.size[0] * .215 * f.scale;
            assertTrue(block * 7.5 >= 1.2 * Math.max(half[0], half[1]), hull + ": the cage is clear of her sides");
            assertTrue(block * 7.5 <= 1.75 * Math.max(half[0], Math.max(half[1], half[2] / 6)), hull + ": and close");
            assertTrue(f.size[2] * f.scale >= half[2] * .999, hull + ": and as long as she is");
            assertTrue(f.size[2] / f.size[0] >= 1.59 && f.size[2] / f.size[0] <= 6.01, hull
                    + ": its collars are neither one lump nor lost in space");
            assertTrue(f.size[1] * f.scale >= half[1] * .999, hull + ": the light round her covers her");
            Frame gone = new Frame();
            System.arraycopy(f.size, 0, gone.size, 0, 3);
            WarpOutsideConductor.conduct(false, .02, false, false, false, false, gone);
            double tail = 0;
            for (int i = 0; i < gone.cardCount; i++) {
                tail = gone.cards[i].kind == Card.BEAM ? Math.min(tail, gone.cards[i].from[2]) : tail;
            }
            assertEquals(-1.1, tail / f.size[2], .06, hull + ": the shot starts at her stern");
        }
    }

    @Test
    void theCageIsBuiltAsFarAsHerFieldIsFull() {
        WarpOutsideConductor outside = new WarpOutsideConductor();
        assertTrue(outside.add(told(7, EventKind.FORMING, 0, 10), 0));
        assertEquals(-10.5, only(outside, 0).seconds, 1e-4);
        double before = 0;
        for (int tick = 1; tick <= 40; tick++) {
            long now = tick * S / 20;
            if (tick % 5 == 0) {
                assertTrue(outside.add(told(7, EventKind.FORMING, tick * 25, 10), now));
            }
            for (long within = 0; within < S / 20; within += FRAME) {
                double built = only(outside, now + within).built;
                assertTrue(built >= before - 1e-6, "it never comes undone");
                assertTrue(built - before < .04, "nor grows by jerks: " + (built - before) + " at " + tick);
                before = built;
            }
        }
        Frame f = only(outside, 3 * S);
        assertEquals(-3, f.seconds, 1e-4, "all of it is there");
        assertEquals(0, f.locked, 0, "and it waits for the order");
        outside.add(told(7, EventKind.FORMING, 1000, 10), 4 * S);
        assertEquals(-3, only(outside, 5 * S).seconds, 1e-4);
    }

    @Test
    void theSpinUpRunsIntoTheShotAsOnePicture() {
        WarpOutsideConductor outside = new WarpOutsideConductor();
        outside.add(told(7, EventKind.FORMING, 1000, 10), 0);
        for (int moment = 0; moment < 60; moment += 5) {
            outside.add(told(7, EventKind.SPINNING_UP, moment, 10), S + moment * S / 20);
            assertEquals(-3 + moment / 20.0 + .1, only(outside, S + moment * S / 20 + S / 10).seconds, .02);
        }
        // The engine takes her a few ticks later than the clock says: the picture holds its breath.
        Frame held = only(outside, 4 * S + S / 4);
        assertTrue(held.seconds < 0 && held.seconds > -.1, "held at " + held.seconds);
        assertTrue(outside.add(told(7, EventKind.DEPART, 0, 10), 4 * S + S / 4));
        assertEquals(0, only(outside, 4 * S + S / 4).seconds, 1e-6);
        assertEquals(.5, only(outside, 4 * S + 3 * S / 4).seconds, 1e-6);
        assertEquals(1, only(outside, 4 * S + 3 * S / 4).fade, 0);
        assertEquals(0, outside.count(4 * S + S / 4 + WarpOutsideConductor.DEPART_NANOS));
    }

    @Test
    void theDoorOpensBeforeSheComesAndSheComesThroughIt() {
        WarpOutsideConductor outside = new WarpOutsideConductor();
        outside.add(told(9, EventKind.OPENING, 0, 10), 0);
        assertEquals(-3, only(outside, 0).seconds, 1e-6);
        assertEquals(1, only(outside, 0).arriving, 0);
        Frame f = only(outside, 2 * S);
        assertEquals(-1, f.seconds, 1e-4);
        assertTrue(f.cardCount > 0, "there is a door");
        // Later than the clock says: the light does not come in without her.
        outside.add(told(9, EventKind.OPENING, 65, 10), 13 * S / 4);
        f = only(outside, 7 * S / 2);
        assertTrue(f.seconds <= -.1 && f.seconds > -.3, "held at " + f.seconds);
        outside.add(told(9, EventKind.ARRIVE, 0, 10), 15 * S / 4);
        assertEquals(.25, only(outside, 4 * S).seconds, 1e-6);
        outside.add(told(9, EventKind.DROP_OUT, 0, 10), 5 * S);
        assertEquals(1, only(outside, 5 * S).distress, 0, "thrown out through the door she was to come by");
    }

    @Test
    void whoeverComesHalfwaySeesItFromWhereItIs() {
        WarpOutsideConductor outside = new WarpOutsideConductor();
        outside.add(told(7, EventKind.DEPART, 40, 10), S);
        assertEquals(2, only(outside, S).seconds, 1e-6);
        assertEquals(0, outside.count(S + WarpOutsideConductor.DEPART_NANOS - 2 * S), "and it ends when it ends");
        outside.add(told(8, EventKind.FORMING, 600, 10), 20 * S);
        assertEquals(.6 * 1.03, only(outside, 20 * S).built, 1e-4);
        assertTrue(only(outside, 20 * S).fade < .05, "a cage that was there before does not burst in");
        assertEquals(1, only(outside, 21 * S).fade, 1e-6);
        outside.clear();
        outside.add(told(8, EventKind.SPINNING_UP, 30, 10), 30 * S);
        assertEquals(-1.5, only(outside, 30 * S).seconds, 1e-6);
    }

    @Test
    void aPictureTheServerEndsGoesAndSoDoesOneItForgets() {
        for (boolean silent : new boolean[] {false, true}) {
            for (EventKind kind : List.of(EventKind.FORMING, EventKind.SPINNING_UP, EventKind.OPENING)) {
                WarpOutsideConductor outside = new WarpOutsideConductor();
                outside.add(told(7, kind, 40, 10), 0);
                long over = S;
                Frame f = only(outside, over);
                assertEquals(1, f.fade, 1e-6);
                double light = brightest(f);
                double door = f.door[2];
                assertTrue(light > 0 || kind == EventKind.FORMING);
                if (silent) {
                    over = (long) (WarpOutsideConductor.SILENCE_SECONDS * 1e9);
                    light = brightest(only(outside, over));
                    door = only(outside, over).door[2];
                } else {
                    assertFalse(outside.add(told(6, EventKind.OVER, 0, 10), over), "an end of nothing shown");
                    assertTrue(outside.add(told(7, EventKind.OVER, 0, 10), over));
                }
                long gone = over + (long) (WarpOutsideConductor.GONE_SECONDS * 1e9);
                f = only(outside, (over + gone) / 2);
                assertEquals(.5, f.fade, .1, kind + " fades");
                assertTrue(brightest(f) <= light * .6 + 1e-9, kind + ": its light too");
                assertTrue(f.door[2] <= door * .6 + 1e-9);
                assertTrue(f.glow < 1.3);
                assertEquals(0, outside.count(gone + 1));
            }
        }
        // She goes on without it: a picture that has ended is not brought back by a late word.
        WarpOutsideConductor outside = new WarpOutsideConductor();
        outside.add(told(7, EventKind.FORMING, 1000, 10), 0);
        outside.add(told(7, EventKind.OVER, 0, 10), S);
        outside.add(told(7, EventKind.OVER, 0, 10), S + S / 2);
        assertEquals(0, outside.count(S + (long) (WarpOutsideConductor.GONE_SECONDS * 1e9) + 1));
        // A ship that hides herself after she came takes her picture with her.
        outside.add(told(9, EventKind.ARRIVE, 0, 10), 10 * S);
        outside.add(told(9, EventKind.OVER, 0, 10), 11 * S);
        assertEquals(0, outside.count(12 * S));
    }

    @Test
    void theCageGoesWithAShipThatFliesAndTurns() {
        WarpOutsideConductor outside = new WarpOutsideConductor();
        double turn = Math.toRadians(4);
        double place = 0;
        double[] bow = null;
        // 40 m/s and 16 degrees a second, told every quarter of a second.
        for (long now = 0; now < 4 * S; now += FRAME) {
            if (now % (S / 4) < FRAME) {
                long step = now / (S / 4);
                outside.add(told(7, EventKind.FORMING, 500, 10 + 40 * now / 1e9, 40,
                        Rotation.ofAxisAngle(0, 1, 0, turn * step)), now);
            }
            Frame f = only(outside, now);
            assertEquals(10 + 40 * now / 1e9, f.x, .5, "it is where she is");
            assertEquals(70, f.y, 1e-9);
            double[] points = {f.headingX, f.headingZ};
            if (now > 0) {
                assertTrue(f.x >= place && f.x - place < 2, "and does not jump");
                assertTrue(points[0] * bow[0] + points[1] * bow[1] > Math.cos(Math.toRadians(2)), "nor jerk round");
            }
            place = f.x;
            bow = points;
        }
        Frame f = only(outside, 4 * S);
        double angle = 2 * Math.atan2(f.attitude[1], f.attitude[3]);
        assertEquals(turn * 15, angle, turn * 1.1);
        assertEquals(1, f.attitude[1] * f.attitude[1] + f.attitude[3] * f.attitude[3], 1e-5);
        assertEquals(Math.sin(angle), f.headingX, 1e-5);
        // The shot stays where she left, however fast she was.
        outside.add(told(7, EventKind.DEPART, 0, 170, 40, Rotation.IDENTITY), 4 * S);
        assertEquals(170, only(outside, 9 * S).x, 1e-3);
        // A ship that is suddenly somewhere else does not drag her cage through the sky.
        outside.add(told(8, EventKind.FORMING, 500, 0), 20 * S);
        outside.add(told(8, EventKind.FORMING, 500, 90_000), 21 * S);
        assertEquals(90_000, only(outside, 21 * S).x, 1e-3);
    }

    @Test
    void twoShipsAtOnceDoNotDisturbEachOther() {
        WarpOutsideConductor outside = new WarpOutsideConductor();
        outside.add(told(7, EventKind.FORMING, 1000, 10), 0);
        outside.add(told(8, EventKind.DEPART, 0, 500), S / 2);
        outside.add(told(7, EventKind.SPINNING_UP, 0, 10), S);
        assertEquals(2, outside.count(S));
        Frame first = outside.frame(0, S, PLAIN);
        Frame second = outside.frame(1, S, PLAIN);
        assertEquals(10, first.x, 1e-9);
        assertEquals(-3, first.seconds, 1e-3);
        assertEquals(500, second.x, 1e-9);
        assertEquals(.5, second.seconds, 1e-6);
        outside.add(told(8, EventKind.OVER, 0, 500), S);
        outside.add(told(7, EventKind.DEPART, 0, 10), 4 * S);
        assertEquals(1, outside.count(4 * S));
        assertEquals(10, outside.frame(0, 4 * S, PLAIN).x, 1e-9);
    }

    /** The emergency override goes off in the emergency's own colours, with crooked blocks. */
    @Test
    void anEmergencyDepartureLooksLikeOne() {
        WarpOutsideConductor outside = new WarpOutsideConductor();
        Warp.Event event = told(7, EventKind.FORMING, 300, 10);
        outside.add(new Warp.Event(event.kind(), 7, event.ship(), true, 300), 0);
        assertEquals(1, only(outside, S).distress, 0);
        outside.add(new Warp.Event(EventKind.DEPART, 7, event.ship(), true, 0), S);
        assertEquals(1, only(outside, S).distress, 0);
    }

    @Test
    void theShotShakesTheViewOfWhoeverIsNearHer() {
        WarpOutsideConductor outside = new WarpOutsideConductor();
        outside.add(told(1, EventKind.DEPART, 0, 0), 0);
        Frame frame = only(outside, 0);
        double metre = frame.scale;
        float[] view = new float[2];
        double near = 0;
        double far = 0;
        for (long now = 0; now < S / 2; now += FRAME) {
            outside.shake(now, PLAIN, frame.x + 300 * metre, frame.y, frame.z, view);
            near = Math.max(near, Math.max(Math.abs(view[0]), Math.abs(view[1])));
            outside.shake(now, PLAIN, frame.x + 15_000 * metre, frame.y, frame.z, view);
            far = Math.max(far, Math.max(Math.abs(view[0]), Math.abs(view[1])));
            outside.shake(now, PLAIN, frame.x, frame.y, frame.z, view);
            assertTrue(Math.abs(view[0]) < .02 && Math.abs(view[1]) < .02, "gentle even in the middle of it");
            outside.shake(now, NO_MOTION, frame.x, frame.y, frame.z, view);
            assertArrayEquals(new float[2], view);
        }
        assertTrue(near > .003, "a third of a degree or so, but was " + near);
        assertTrue(far < near / 20, "and nothing far off");
        outside.shake(4 * S, PLAIN, frame.x, frame.y, frame.z, view);
        assertArrayEquals(new float[2], view, 1e-4f, "it is over at once");
        outside.clear();
        view[0] = 1;
        outside.shake(0, PLAIN, 0, 0, 0, view);
        assertArrayEquals(new float[2], view);
    }

    /** What is drawn has to be told, but a player's own log is no place to read another ship's position from. */
    @Test
    void theLogSaysWhatWasSeenAndNotWhere() {
        for (EventKind kind : EventKind.values()) {
            Warp.Event event = told(7, kind, 300, 4_321);
            assertEquals("event=" + kind, WarpOutsideConductor.note(event, false));
            String wanted = "event=" + kind + " at=(4321.0, ";
            assertTrue(WarpOutsideConductor.note(event, true).startsWith(wanted), "a developer may ask for it");
        }
    }

    @Test
    void aWaitThatIsToldAgainIsNoNews() {
        WarpOutsideConductor outside = new WarpOutsideConductor();
        int news = 0;
        for (EventKind kind : List.of(EventKind.FORMING, EventKind.FORMING, EventKind.FORMING, EventKind.SPINNING_UP,
                EventKind.SPINNING_UP, EventKind.DEPART, EventKind.DEPART)) {
            Warp.Event event = told(1, kind, 0, 0);
            news += outside.news(event) ? 1 : 0;
            outside.add(event, 0);
        }
        assertEquals(3, news, "she forms, she spins up and she is gone");
        assertTrue(outside.news(told(2, EventKind.OPENING, 0, 0)), "another ship is");
        assertTrue(outside.news(event(EventKind.DEPART, 60)), "and one an older server tells of, each time");
        assertTrue(outside.news(told(1, EventKind.OVER, 0, 0)));
        outside.add(told(1, EventKind.OVER, 0, 0), 0);
        assertFalse(outside.news(told(1, EventKind.OVER, 0, 0)));
        assertFalse(outside.news(told(7, EventKind.OVER, 0, 0)), "the end of what was never seen");
    }
}
