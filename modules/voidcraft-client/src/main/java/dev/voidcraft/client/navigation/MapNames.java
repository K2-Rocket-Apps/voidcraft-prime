package dev.voidcraft.client.navigation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Keeps the names on the star map apart: each stands beside its own mark, on the side and as near as nothing else is in
 * the way. A name keeps its place from frame to frame while it is free, so that the turning camera does not make names
 * hop.
 */
public final class MapNames {

    /** The sides tried, in order, at each distance: right, left, below, above and the corners. */
    private static final double[][] SIDES = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}, {1, 1}, {1, -1}, {-1, 1}, {-1, -1}};
    private static final int[] AWAY = {0, 10, 20, 32, 46};

    private final Map<String, Integer> kept = new HashMap<>();

    /**
     * A name to place. The first in the list are placed first.
     *
     * @param id what it names, the same from frame to frame
     * @param x its mark's centre, right
     * @param y its mark's centre, down
     * @param clear how far from the centre the name begins
     * @param width the words' width
     * @param height the words' height
     */
    public record Want(String id, double x, double y, double clear, double width, double height) {

        public Want {
            Objects.requireNonNull(id, "id");
        }
    }

    /** Something no name may cover: a body's own disc. */
    public record Disc(double x, double y, double radius) {
    }

    /**
     * Where a name goes.
     *
     * @param x its left edge
     * @param y its top edge
     * @param away how far it was moved off its mark; above 0 a thin line leads back to the mark
     */
    public record Spot(double x, double y, int away) {
    }

    /** The map's area. */
    public record Area(double x, double y, double width, double height) {

        private boolean holds(double left, double top, double w, double h) {
            return left >= x && top >= y && left + w <= x + width && top + h <= y + height;
        }
    }

    /**
     * Places every name.
     *
     * @param wants the names, the most important first
     * @param discs what they may not cover, their own marks among them
     * @param area where they may stand
     * @return one spot a name, in the same order
     */
    public List<Spot> place(List<Want> wants, List<Disc> discs, Area area) {
        List<double[]> taken = new ArrayList<>();
        List<Spot> spots = new ArrayList<>();
        Map<String, Integer> now = new HashMap<>();
        for (Want want : wants) {
            int count = SIDES.length * AWAY.length;
            int chosen = -1;
            int before = kept.getOrDefault(want.id(), 0);
            if (before < count && free(want, before, taken, discs, area)) {
                chosen = before;
            }
            for (int i = 0; i < count && chosen < 0; i++) {
                if (free(want, i, taken, discs, area)) {
                    chosen = i;
                }
            }
            // No room anywhere: beside its mark, as it always was.
            int at = Math.max(0, chosen);
            Spot spot = spot(want, at);
            now.put(want.id(), at);
            taken.add(new double[] {spot.x(), spot.y(), want.width(), want.height()});
            spots.add(spot);
        }
        kept.clear();
        kept.putAll(now);
        return spots;
    }

    private static Spot spot(Want want, int index) {
        double[] side = SIDES[index % SIDES.length];
        int away = AWAY[index / SIDES.length];
        double off = want.clear() + away;
        double left = want.x() + side[0] * off - (side[0] < 0 ? want.width() : side[0] == 0 ? want.width() / 2 : 0);
        double top = want.y() + side[1] * off - (side[1] < 0 ? want.height() : side[1] == 0 ? 4 : 0);
        return new Spot(left, top, away);
    }

    private static boolean free(Want want, int index, List<double[]> taken, List<Disc> discs, Area area) {
        Spot spot = spot(want, index);
        double w = want.width();
        double h = want.height();
        if (!area.holds(spot.x(), spot.y(), w, h)) {
            return false;
        }
        for (double[] box : taken) {
            if (spot.x() < box[0] + box[2] + 2 && box[0] < spot.x() + w + 2 && spot.y() < box[1] + box[3] + 1
                    && box[1] < spot.y() + h + 1) {
                return false;
            }
        }
        for (Disc disc : discs) {
            double nearX = Math.max(spot.x(), Math.min(spot.x() + w, disc.x()));
            double nearY = Math.max(spot.y(), Math.min(spot.y() + h, disc.y()));
            if (Math.hypot(nearX - disc.x(), nearY - disc.y()) < disc.radius()) {
                return false;
            }
        }
        return true;
    }
}
