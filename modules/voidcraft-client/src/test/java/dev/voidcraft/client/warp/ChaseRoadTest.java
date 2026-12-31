package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.warp.Warp;
import org.junit.jupiter.api.Test;

/** The way each ship of a chase flies in, against the Movie's own. */
class ChaseRoadTest {

    private static double off(double[] a, double[] b) {
        return Math.sqrt(Math.pow(a[0] - b[0], 2) + Math.pow(a[1] - b[1], 2) + Math.pow(a[2] - b[2], 2));
    }

    @Test
    void everyShipFliesWhereTheMovieHasHer() {
        int looked = 0;
        for (MovieChase.Row row : MovieChase.rows()) {
            if (row.ship()) {
                ChaseRoad.Pose p = MovieChase.chase(row.way(), row.cast()).roads().get(Integer.parseInt(row.who()))
                        .pose(row.t(), true);
                assertArrayEquals(new double[] {row.v()[0], row.v()[1], row.v()[2]}, p.at(), 0.005, row.toString());
                assertArrayEquals(new double[] {row.v()[3], row.v()[4], row.v()[5]}, p.tan(), 1e-4, row.toString());
                looked++;
            }
        }
        assertTrue(looked > 1500, "only " + looked + " places compared");
    }

    @Test
    void sheLiesRollsAndStretchesAsTheMovieHasHer() {
        int looked = 0;
        for (MovieChase.Row row : MovieChase.rows()) {
            // The longer the ships the wider ours look ahead for their heading, so only those of the Movie's own size.
            if (!row.ship() || row.cast() > 1 || row.t() > ChaseRoad.IN) {
                continue;
            }
            ChaseRoad.Pose p = MovieChase.chase(row.way(), row.cast()).roads().get(Integer.parseInt(row.who()))
                    .pose(row.t(), false);
            double[] v = row.v();
            if (Math.hypot(Math.hypot(v[3], v[4]), v[5]) < 0.5) {
                // Past the end of her way the Movie's has no direction left and her bow flicks; ours holds its last.
                continue;
            }
            assertEquals(v[6], p.stretch(), 1e-4, row + ": her stretch");
            assertEquals(v[7], p.glow(), 1e-4, row + ": her engines");
            assertEquals(v[8], p.strain(), 1e-4, row + ": how hard she drives");
            assertArrayEquals(new double[] {v[9], v[10], v[11]}, p.axes()[0], 2e-3, row + ": her right");
            assertArrayEquals(new double[] {v[12], v[13], v[14]}, p.axes()[2], 2e-3, row + ": her bow");
            looked++;
        }
        assertTrue(looked > 350, "only " + looked + " compared");
    }

    /** A road laid anew while she is on it, for more ships or a longer one, leads her over and never throws her. */
    @Test
    void aRoadLaidAnewDoesNotThrowHer() {
        double[] ship = {26, 14, 64};
        for (Warp.Kind way : Warp.Kind.values()) {
            for (double at = 6; at < 25; at += 1.5) {
                ChaseRoad one = road(way, ship, 3);
                ChaseRoad other = road(way, ship, 4);
                ChaseCarry carry = new ChaseCarry();
                double[] last = carry.led(one.pose(at, true).at(), 0);
                carry.changed(one.pose(at, true).at(), other.pose(at, true).at(), 0);
                for (int i = 1; i <= 120; i++) {
                    double t = at + i / 60.0;
                    double[] now = carry.led(other.pose(t, true).at(), i * 1_000_000_000L / 60);
                    double own = off(other.pose(t, true).at(), other.pose(t - 1 / 60.0, true).at());
                    assertTrue(off(now, last) < own + 0.8, way + " thrown " + off(now, last) + " at " + t);
                    last = now;
                }
                assertEquals(0, off(last, other.pose(at + 2, true).at()), 1e-9, way + ": she is on the new one");
            }
        }
    }

    private static ChaseRoad road(Warp.Kind way, double[] ship, int together) {
        ChaseRoad.Stage stage = new ChaseRoad.Stage(way, ship, 64, together);
        return new ChaseRoad(stage, new ChaseRoad.Ship(1, 1, ship,
                dev.voidcraft.model.warp.ChaseBerths.rest(way, 1, ship, 64, together)));
    }

    @Test
    void theyRunHerDownFromAsternAndNeverJump() {
        for (Warp.Kind way : Warp.Kind.values()) {
            for (int cast = 0; cast < MovieChase.casts(); cast++) {
                MovieChase.Chase chase = MovieChase.chase(way, cast);
                for (ChaseRoad road : chase.roads()) {
                    assertTrue(road.pose(0, false).at()[2] < 0, way + ": astern of her at first");
                    double[] last = road.pose(-1, false).at();
                    double[] bow = road.pose(-1, false).axes()[2];
                    double before = Double.NaN;
                    for (double t = -1 + 1 / 60.0; t < ChaseRoad.END + 1; t += 1 / 60.0) {
                        ChaseRoad.Pose p = road.pose(t, false);
                        // A frame's way is about as long as the one before: a jump is one that is not.
                        double step = off(p.at(), last);
                        assertTrue(Double.isNaN(before) || Math.abs(step - before) < chase.stage().length() * 0.012,
                                way + " cast " + cast + " jumps at " + t + ": " + before + " then " + step);
                        before = step;
                        assertTrue(off(p.axes()[2], bow) < 0.25, way + " cast " + cast + " snaps round at " + t);
                        last = p.at();
                        bow = p.axes()[2];
                    }
                }
            }
        }
    }

    @Test
    void sheEndsLevelInHerPlace() {
        for (Warp.Kind way : Warp.Kind.values()) {
            MovieChase.Chase chase = MovieChase.chase(way, 0);
            ChaseRoad.Pose p = chase.roads().get(0).pose(ChaseRoad.END, false);
            assertArrayEquals(chase.rest(), p.at(), 0.01, way + ": where she is");
            assertArrayEquals(new double[] {0, 0, 1}, p.axes()[2], 1e-6, way + ": her bow ahead");
            assertArrayEquals(new double[] {0, 1, 0}, p.axes()[1], 1e-6, way + ": her deck level");
        }
    }

    /** At her own tear, and not before it, she is where she comes through. */
    @Test
    void sheGoesThroughTheWallAtHerOwnTear() {
        for (Warp.Kind way : new Warp.Kind[] {Warp.Kind.NORMAL, Warp.Kind.TRANSWARP}) {
            for (int cast = 0; cast < MovieChase.casts(); cast++) {
                MovieChase.Chase chase = MovieChase.chase(way, cast);
                for (int i = 0; i < chase.roads().size(); i++) {
                    ChaseRoad road = chase.roads().get(i);
                    double half = chase.sizes().get(i)[2] / 2;
                    assertTrue(road.gone(road.clock(-1)) < 0, way + " cast " + cast + ": her middle is not in yet");
                    assertTrue(road.gone(road.clock(1.2)) > 0, way + " cast " + cast + ": now it is");
                    if (way == Warp.Kind.NORMAL) {
                        assertEquals(6, road.gone(road.clock(0.25)) + half, 0.01, "her bow is 6 m in");
                    }
                }
            }
        }
    }
}
