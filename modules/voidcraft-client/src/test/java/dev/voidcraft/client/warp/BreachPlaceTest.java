package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.warp.BreachPlace.Held;
import dev.voidcraft.client.warp.BreachPlace.Scene;
import dev.voidcraft.model.warp.Warp;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Where a ship breaking into another's warp is drawn, for every drive, side and size of ship. */
class BreachPlaceTest {

    private static final double[][] SHIPS = {{18, 9, 48}, {60, 25, 40}, {90, 60, 300}, {40, 30, 520}};

    static List<Scene> scenes() {
        List<Scene> out = new ArrayList<>();
        for (Warp.Kind way : Warp.Kind.values()) {
            for (int side = 0; side < 3; side++) {
                for (double[] host : SHIPS) {
                    for (double[] guest : SHIPS) {
                        out.add(new Scene(way, side, host, guest, BreachPlace.round(way, side, host, guest),
                                BreachPlace.rest(side, host, guest)));
                    }
                }
            }
        }
        return out;
    }

    private static boolean meet(Scene s, double[] at) {
        for (int a = 0; a < 3; a++) {
            if (Math.abs(at[a]) >= (s.host()[a] + s.guest()[a]) / 2) {
                return false;
            }
        }
        return true;
    }

    @Test
    void sheNeverGoesThroughTheOtherHull() {
        for (Scene s : scenes()) {
            for (double q = BreachFilm.FIRST; q < BreachFilm.LAST + 1; q += 0.05) {
                assertTrue(!meet(s, BreachPlace.at(s, q)), s.way() + " side " + s.side() + " at " + q);
            }
        }
    }

    @Test
    void sheMovesWithoutAJumpAndEndsWhereSheReallyIs() {
        for (Scene s : scenes()) {
            double most = 0;
            double[] last = BreachPlace.at(s, BreachFilm.FIRST);
            for (double q = BreachFilm.FIRST; q < BreachFilm.LAST; q += 0.01) {
                double[] p = BreachPlace.at(s, q);
                most = Math.max(most, distance(p, last));
                last = p;
            }
            // A hundredth of a second: never more than a tenth of a length and a few metres.
            assertTrue(most < 0.13 * s.guestLength() + 0.03 * s.round() + 6, s.way() + " moved " + most);
            assertArrayEquals(s.rest(), BreachPlace.at(s, BreachFilm.LAST), 1e-6);
        }
    }

    /**
     * Narrows {@code [a, b]} by halves, keeping the half she moves the more in, until it is a hundred-millionth of a
     * second: a curve with no jump in it moves next to nothing there; one with a jump moves the jump.
     *
     * @return how far she moves over the last interval
     */
    static double narrowed(java.util.function.DoubleFunction<double[]> place, double a, double b) {
        double[] pa = place.apply(a);
        double[] pb = place.apply(b);
        for (int i = 0; i < 22; i++) {
            double m = (a + b) / 2;
            double[] pm = place.apply(m);
            if (distance(pa, pm) >= distance(pm, pb)) {
                b = m;
                pb = pm;
            } else {
                a = m;
                pa = pm;
            }
        }
        return distance(pa, pb);
    }

    @Test
    void sheIsNeverDrawnWithAJumpFromBeforeSheIsSeenToAfterSheIsInPlace() {
        for (Scene s : scenes()) {
            for (double q = BreachFilm.FIRST - 1; q < BreachFilm.LAST + 1; q += 0.02) {
                double jump = narrowed(k -> BreachPlace.at(s, k), q, q + 0.02);
                assertTrue(jump < 1e-3, s.way() + " side " + s.side() + " jumps " + jump + " m near " + q);
            }
        }
    }

    @Test
    void sheLeansOnTheWallFromOutsideUntilItTears() {
        for (Scene s : scenes()) {
            if (s.way() != Warp.Kind.NORMAL) {
                continue;
            }
            double[] n = BreachPlace.out(s);
            double[] hole = BreachPlace.hole(s);
            for (double q = -4; q <= -0.2; q += 0.1) {
                double[] p = BreachPlace.at(s, q);
                double out = 0;
                for (int a = 0; a < 3; a++) {
                    out += (p[a] - hole[a]) * n[a];
                }
                assertTrue(out > 0, "her middle is outside the wall");
                assertTrue(distance(p, hole) < s.guestLength() * 0.75, "her nose is on it at " + q);
            }
        }
    }

    @Test
    void theHoleIsOnTheWall() {
        for (Scene s : scenes()) {
            double[] hole = BreachPlace.hole(s);
            if (s.way() == Warp.Kind.NORMAL) {
                double[] r = BreachPlace.bubble(s.host(), BreachPlace.swell(s), List.of()).radii();
                double sum = 0;
                for (int a = 0; a < 3; a++) {
                    sum += hole[a] * hole[a] / (r[a] * r[a]);
                }
                assertEquals(1, sum, 1e-9);
            } else {
                assertEquals(s.round(), Math.hypot(hole[0], hole[1]), 1e-6);
            }
        }
    }

    @Test
    void theBubbleHoldsEveryCornerOfEveryShip() {
        for (Scene s : scenes()) {
            double[] beside = BreachPlace.near(s);
            for (double[] at : new double[][] {beside, s.rest()}) {
                BreachPlace.Bubble b = BreachPlace.bubble(s.host(), 1, List.of(new Held(at, s.guest(), 1)));
                assertTrue(holds(b, new double[3], s.host()), "the host");
                assertTrue(holds(b, at, s.guest()), "the guest");
            }
        }
    }

    @Test
    void aBubbleOnlySwellsForAShipTooBigForIt() {
        double[] rest = {0, 400, 0};
        for (int side = 0; side < 3; side++) {
            // Only from behind is a broad one in the other's way: over and under her there is room at any size.
            double big = BreachPlace.swell(new Scene(Warp.Kind.NORMAL, side, SHIPS[0], SHIPS[2], 1, rest));
            assertTrue(side == 0 ? big > 1.05 : big == 1, "side " + side + ": " + big);
            assertTrue(BreachPlace.swell(new Scene(Warp.Kind.NORMAL, side, SHIPS[2], SHIPS[0], 1, rest)) < 1.05);
        }
    }

    @Test
    void aBubbleWithNobodyInItYetIsHerOwn() {
        double[] host = SHIPS[0];
        double[] own = WarpMotion.bubbleRadii(host[0], host[1], host[2]);
        BreachPlace.Bubble alone = BreachPlace.bubble(host, 1, List.of());
        assertArrayEquals(own, alone.radii(), 1e-9);
        assertArrayEquals(new double[3], alone.middle(), 1e-9);
        BreachPlace.Bubble yet = BreachPlace.bubble(host, 1, List.of(new Held(new double[] {0, 500, 0}, SHIPS[2], 0)));
        assertArrayEquals(own, yet.radii(), 1e-9);
        assertArrayEquals(new double[3], yet.middle(), 1e-9);
    }

    private static boolean holds(BreachPlace.Bubble b, double[] at, double[] size) {
        for (int c = 0; c < 8; c++) {
            double sum = 0;
            for (int a = 0; a < 3; a++) {
                double d = (at[a] + ((c >> a & 1) == 0 ? -0.5 : 0.5) * size[a] - b.middle()[a]) / b.radii()[a];
                sum += d * d;
            }
            if (sum > 1) {
                return false;
            }
        }
        return true;
    }

    static double distance(double[] a, double[] b) {
        return Math.sqrt(Math.pow(a[0] - b[0], 2) + Math.pow(a[1] - b[1], 2) + Math.pow(a[2] - b[2], 2));
    }
}
