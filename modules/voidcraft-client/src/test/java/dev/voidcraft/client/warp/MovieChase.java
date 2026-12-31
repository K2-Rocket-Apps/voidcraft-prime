package dev.voidcraft.client.warp;

import dev.voidcraft.model.warp.ChaseBerths;
import dev.voidcraft.model.warp.Warp;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * What the bridge demo Movie itself works out for a chase: {@code movie-chase.csv} is written by running its own
 * {@code movie.js} for four casts by each of the three drives. A row that starts with P is a ship's place and the way
 * she flies; one with S is a camera. {@code movie-chase-oracle.js} beside it writes it.
 */
final class MovieChase {

    private static final double[] ENDEAVOUR = {26, 14, 64};
    private static final double[] COSCO = {60, 74, 400};
    private static final double[] RUNABOUT = {9, 6, 14};
    private static final double[] TALL = {90, 40, 300};
    private static final double[][] HOSTS = {ENDEAVOUR, ENDEAVOUR, COSCO, ENDEAVOUR};
    private static final double[][][] GUESTS = {{ENDEAVOUR},
        {ENDEAVOUR, ENDEAVOUR, ENDEAVOUR, ENDEAVOUR, ENDEAVOUR}, {ENDEAVOUR, ENDEAVOUR, RUNABOUT}, {TALL, ENDEAVOUR}};

    private MovieChase() {
    }

    /** One row: what of it, for whom, when, and the numbers. */
    record Row(boolean ship, Warp.Kind way, int cast, String who, double t, double[] v) {
        @Override
        public String toString() {
            return way + " cast " + cast + " " + who + " at " + t;
        }
    }

    static List<Row> rows() {
        List<Row> rows = new ArrayList<>();
        try (BufferedReader in = new BufferedReader(new InputStreamReader(
                MovieChase.class.getResourceAsStream("movie-chase.csv"), StandardCharsets.UTF_8))) {
            for (String line = in.readLine(); line != null; line = in.readLine()) {
                String[] c = line.split(",");
                boolean ship = c[0].equals("P");
                double[] v = new double[c.length - (ship ? 5 : 6)];
                for (int i = 0; i < v.length; i++) {
                    v[i] = Double.parseDouble(c[c.length - v.length + i]);
                }
                rows.add(new Row(ship, switch (c[1]) {
                    case "n" -> Warp.Kind.NORMAL;
                    case "t" -> Warp.Kind.TRANSWARP;
                    default -> Warp.Kind.RIPTIDE;
                }, Integer.parseInt(c[2]), c[3], Double.parseDouble(c[4]), v));
            }
        } catch (IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        }
        return rows;
    }

    static int casts() {
        return HOSTS.length;
    }

    /** One cast by one drive: the chased ship's, and the roads of all who come. */
    record Chase(ChaseRoad.Stage stage, List<ChaseRoad> roads, List<double[]> sizes, double[] rest) {
        ChaseShots.Scene scene(double t) {
            List<ChaseShots.Seen> ships = new ArrayList<>();
            for (int i = 0; i < roads.size(); i++) {
                ChaseRoad.Pose p = roads.get(i).pose(t, true);
                // Her roll is the Movie's own: with less motion there is none.
                ships.add(new ChaseShots.Seen(i, p.at(), p.tan(), sizes.get(i),
                        roads.get(i).pose(t, false).axes()[0][1]));
            }
            return new ChaseShots.Scene(stage, ships, roads.get(0).hole(), rest);
        }
    }

    static Chase chase(Warp.Kind way, int cast) {
        double[][] guests = GUESTS[cast];
        double longest = 0;
        for (double[] g : guests) {
            longest = Math.max(longest, ChaseBerths.length(g));
        }
        ChaseRoad.Stage stage = new ChaseRoad.Stage(way, HOSTS[cast], longest, guests.length);
        List<ChaseRoad> roads = new ArrayList<>();
        for (int i = 0; i < guests.length; i++) {
            roads.add(new ChaseRoad(stage, new ChaseRoad.Ship(i, i, guests[i],
                    ChaseBerths.rest(way, i, HOSTS[cast], longest, guests.length))));
        }
        return new Chase(stage, roads, List.of(guests), ChaseBerths.rest(way, 0, HOSTS[cast], longest, guests.length));
    }
}
