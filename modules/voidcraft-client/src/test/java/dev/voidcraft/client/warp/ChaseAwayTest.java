package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;

/**
 * She gets away, as the Movie has it: {@code movie-away.csv} is written by running its own {@code awayFrom} and
 * {@code shotLost} for the four casts of {@link MovieChase} by each of the three drives.
 */
class ChaseAwayTest {

    private record Row(String name, String angle, double q, double[] v) {
        double[] three(int at) {
            return Arrays.copyOfRange(v, at, at + 3);
        }
    }

    private static List<Row> rows() throws IOException {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                ChaseAwayTest.class.getResourceAsStream("movie-away.csv"), StandardCharsets.UTF_8))) {
            List<Row> rows = in.lines().map(line -> {
                String[] c = line.split(",");
                double[] v = Arrays.stream(c).skip(4).mapToDouble(Double::parseDouble).toArray();
                return new Row(String.join(" ", c[0], c[1], c[2], c[3]), c[2], Double.parseDouble(c[3]), v);
            }).toList();
            assertEquals(1440, rows.size());
            return rows;
        }
    }

    @Test
    void sheRunsOffAndTheyFallBackAsInTheMovie() throws IOException {
        for (Row r : rows()) {
            double l = r.v()[0];
            assertEquals(r.v()[2], ChaseAway.ahead(r.q()) * l, 0.01, r.name());
            assertEquals(r.v()[3], ChaseAway.stretch(r.q()), 1e-4, r.name());
            assertEquals(r.v()[4] > 0, ChaseAway.gone(r.q()), r.name());
            assertEquals(r.v()[5], -ChaseAway.back(r.q()) * l, 0.01, r.name());
        }
    }

    @Test
    void itIsWatchedFromWhereTheMovieWatchesIt() throws IOException {
        for (Row r : rows()) {
            WarpShots.Angle angle = r.angle().equals("auto") ? WarpShots.Angle.MOVIE
                    : WarpShots.Angle.valueOf(r.angle().toUpperCase(Locale.ROOT));
            WarpShots.Shot s = ChaseAway.shot(angle, r.three(6), r.three(9), r.v()[0], r.v()[1], r.q());
            assertArrayEquals(r.three(12), s.eye(), 0.02, r.name());
            assertArrayEquals(r.three(15), s.at(), 0.02, r.name());
            assertEquals(r.v()[18], s.roll(), 1e-4, r.name());
        }
    }

    @Test
    void nothingJumpsAsItBeginsOrEnds() {
        assertEquals(0, ChaseAway.ahead(0));
        assertEquals(0, ChaseAway.back(0));
        assertEquals(1, ChaseAway.stretch(0), 1e-9);
        assertEquals(1, ChaseAway.hold(0), 1e-9);
        assertEquals(0, ChaseAway.hold(1), 1e-9);
        assertEquals(1, ChaseAway.left(ChaseAway.LAST - ChaseAway.FADE));
        assertEquals(0, ChaseAway.left(ChaseAway.LAST));
        for (double q = 0; q < ChaseAway.LAST; q += 0.01) {
            assertTrue(Math.abs(ChaseAway.left(q + 0.01) - ChaseAway.left(q)) < 0.05, "left at " + q);
            assertTrue(ChaseAway.ahead(q + 0.01) >= ChaseAway.ahead(q), "ahead at " + q);
        }
    }

    @Test
    void herSparkComesAsSheGoes() {
        assertEquals(0, ChaseAway.spark(ChaseAway.GONE - 0.3));
        assertEquals(1, ChaseAway.spark(ChaseAway.GONE), 1e-9);
        assertTrue(ChaseAway.spark(ChaseAway.LAST) < 0.02);
    }

    @Test
    void aViewerRightOnHerRoadStillSeesSomething() {
        // Straight astern, straight below and in the very same place: never a camera that is nowhere.
        for (double[] b : new double[][] {{0, 0, 500}, {0, 500, 0}, {0, 0, 0}}) {
            WarpShots.Shot s = ChaseAway.shot(WarpShots.Angle.MOVIE, new double[3], b, 90, 64, 1);
            for (int a = 0; a < 3; a++) {
                assertTrue(Double.isFinite(s.eye()[a]) && Double.isFinite(s.at()[a]), Arrays.toString(b));
            }
            double[] d = {s.at()[0] - s.eye()[0], s.at()[1] - s.eye()[1], s.at()[2] - s.eye()[2]};
            assertTrue(Math.hypot(Math.hypot(d[0], d[1]), d[2]) > 1, Arrays.toString(b));
        }
    }

    /** What of it hangs on the moment she goes: her lean lets go, her strings go taut, the spark dies. */
    @Test
    void howItLetsGo() {
        assertEquals(1, ChaseAway.hold(0), 0);
        assertEquals(0.5, ChaseAway.hold(0.45), 1e-9);
        assertEquals(0, ChaseAway.hold(0.9), 0);
        assertEquals(0.5, ChaseAway.taut(0.6 + 0.25), 1e-9);
        assertEquals(1, ChaseAway.taut(0.6 + 0.499), 1e-3);
        assertEquals(Math.exp(-2.2), ChaseAway.spark(ChaseAway.GONE + 1), 1e-9);
    }
}
