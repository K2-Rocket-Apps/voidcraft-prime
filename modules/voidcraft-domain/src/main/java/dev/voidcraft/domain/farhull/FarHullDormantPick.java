package dev.voidcraft.domain.farhull;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which dormant hulls near a viewer have their saved shape held in memory. They are ranked by how large they look from
 * the nearest viewer (radius over distance: the nearest and the biggest), and the ones held are kept while they stay
 * in reach unless one not held looks more than {@link #DISPLACE} times as large as the smallest held. At most
 * {@code reads} new ones are taken a pass, so a viewer arriving among many hulls does not queue every file at once.
 * Pure.
 */
public final class FarHullDormantPick {
    /** How much larger a newcomer must look to take a held hull's place. */
    static final double DISPLACE = 2.0;

    private FarHullDormantPick() {
    }

    /**
     * A dormant hull within some viewer's reach.
     *
     * @param id her engine id
     * @param distance metres from her to the nearest viewer
     * @param radius her radius, metres
     */
    public record Near(long id, double distance, double radius) {
        double looks() {
            return radius / Math.max(1, distance);
        }
    }

    /**
     * @param near the dormant hulls within reach (and not known to have no file)
     * @param held the ones whose shape is held or being read now
     * @param max the most to hold
     * @param reads the most not held to take this pass
     * @return the ones to hold; every other held shape is let go
     */
    public static Set<Long> pick(List<Near> near, Set<Long> held, int max, int reads) {
        List<Near> ranked = new ArrayList<>(near);
        ranked.sort(Comparator.comparingDouble(Near::looks).reversed().thenComparingLong(Near::id));
        Map<Long, Near> kept = new HashMap<>();
        for (Near hull : ranked) {
            if (held.contains(hull.id()) && kept.size() < max) {
                kept.put(hull.id(), hull);
            }
        }
        int taken = 0;
        for (Near hull : ranked) {
            if (taken >= reads) {
                break;
            }
            if (kept.containsKey(hull.id())) {
                continue;
            }
            if (kept.size() < max) {
                kept.put(hull.id(), hull);
                taken++;
                continue;
            }
            Near smallest = null;
            for (Near candidate : kept.values()) {
                if (smallest == null || candidate.looks() < smallest.looks()) {
                    smallest = candidate;
                }
            }
            if (smallest == null || hull.looks() <= DISPLACE * smallest.looks()) {
                break; // ranked: no later one is larger
            }
            kept.remove(smallest.id());
            kept.put(hull.id(), hull);
            taken++;
        }
        return new HashSet<>(kept.keySet());
    }
}
