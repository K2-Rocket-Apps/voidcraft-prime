package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.client.warp.WarpOutsideConductor.Card;
import dev.voidcraft.client.warp.WarpOutsideConductor.Frame;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.EventKind;
import java.io.IOException;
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
}
