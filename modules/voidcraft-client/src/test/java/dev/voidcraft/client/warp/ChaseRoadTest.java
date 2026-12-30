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
    void theyRunHerDownFromAsternAndNeverJump() {
        for (Warp.Kind way : Warp.Kind.values()) {
            for (int cast = 0; cast < MovieChase.casts(); cast++) {
                MovieChase.Chase chase = MovieChase.chase(way, cast);
                for (ChaseRoad road : chase.roads()) {
                    double la = chase.stage().longest() + chase.stage().length();
                    assertTrue(road.pose(0, false).at()[2] < 0, way + ": astern of her at first");
                    double[] last = road.pose(-1, false).at();
                    double[] bow = road.pose(-1, false).axes()[2];
                    for (double t = -1 + 1 / 60.0; t < ChaseRoad.END + 1; t += 1 / 60.0) {
                        ChaseRoad.Pose p = road.pose(t, false);
                        assertTrue(off(p.at(), last) < la * 0.12, way + " cast " + cast + " jumps at " + t);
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

    @Test
    void theFirstTearsAtTheMoviesMomentAndTheOthersOneAfterAnother() {
        for (Warp.Kind way : Warp.Kind.values()) {
            double before = -1;
            for (ChaseRoad road : MovieChase.chase(way, 1).roads()) {
                assertEquals(ChaseRoad.tear(way) + road.delay(), road.clock(0), 1e-9, way + "");
                assertTrue(road.delay() > before, way + ": each after the one before");
                before = road.delay();
            }
        }
    }
}
