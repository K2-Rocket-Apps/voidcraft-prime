package dev.voidcraft.engine.lab;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Lay out opposite pairs of feet from the outside in. A heavier set of legs can call for more
 * feet on the same columns. Keep the chosen pairs and each column's distance to its nearest foot.
 */
final class FootPattern {
    private final List<int[]> chosen = new ArrayList<>();
    private final int[][] sites;
    private final int[][] opposite;
    private final double[] nearest;
    private int next = -1;

    FootPattern(List<int[]> free, double x, double z) {
        Map<Long, int[]> at = new HashMap<>();
        free.forEach(column -> at.put(key(column[0], column[2]), column));
        sites = free.toArray(int[][]::new);
        opposite = new int[sites.length][];
        nearest = new double[sites.length];
        Arrays.fill(nearest, Double.POSITIVE_INFINITY);
        double far = 0.5;
        for (int i = 0; i < sites.length; i++) {
            int[] site = sites[i];
            int acrossX = (int) Math.floor(2 * x - site[0] - 0.5);
            int acrossZ = (int) Math.floor(2 * z - site[2] - 0.5);
            opposite[i] = at.get(key(acrossX, acrossZ));
            double distance = square(site[0] + 0.5 - x, site[2] + 0.5 - z);
            if (opposite[i] != null && distance > far) {
                far = distance;
                next = i;
            }
        }
    }

    /** Extend the pattern to at least this many feet if the hull has room. Keep pairs together. */
    List<int[]> extend(int minimum) {
        while (next >= 0 && chosen.size() < minimum) {
            int[] one = sites[next];
            int[] two = opposite[next];
            chosen.add(one);
            if (one != two) {
                chosen.add(two);
            }
            next = -1;
            double far = 0.5;
            for (int i = 0; i < sites.length; i++) {
                int[] p = sites[i];
                if (opposite[i] != null) {
                    double a = square(p[0] - one[0], p[2] - one[2]);
                    double b = square(p[0] - two[0], p[2] - two[2]);
                    nearest[i] = Math.min(nearest[i], Math.min(a, b));
                    if (nearest[i] > far) {
                        far = nearest[i];
                        next = i;
                    }
                }
            }
        }
        return List.copyOf(chosen);
    }

    private static double square(double x, double z) {
        return x * x + z * z;
    }

    private static long key(int x, int z) {
        return (long) x << 32 | z & 0xFFFFFFFFL;
    }
}
