package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.List;

/** Only the seated ship's committed shield strikes. Six slots match the bridge shader. */
final class TacticalWaves {
    static final long LIFETIME_MS = 2200;
    record Hit(double dx, double dy, double dz, long atMs, int tint, int absorbed) {
        Hit(double dx, double dy, double dz, long atMs) {
            this(dx, dy, dz, atMs, 0x9fd8ff, 0);
        }
    }

    private final List<Hit> hits = new ArrayList<>(6);
    private long owner = -1;

    void impact(long ship, BlockRegion hull, ModelPoint point, long now) {
        var low = hull.min();
        var high = hull.max();
        double dx = point.x() - (low.x() + (double) high.x() + 1) * .5;
        double dy = point.y() - (low.y() + (double) high.y() + 1) * .5;
        double dz = point.z() - (low.z() + (double) high.z() + 1) * .5;
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        if (!Double.isFinite(length) || length < 1e-8) {
            return;
        }
        visible(ship, now);
        if (hits.size() == 6) {
            hits.remove(0);
        }
        hits.add(new Hit(dx / length, dy / length, dz / length, now));
    }

    List<Hit> visible(long ship, long now) {
        if (ship != owner) {
            owner = ship;
            hits.clear();
        }
        while (!hits.isEmpty() && now - hits.get(0).atMs() > LIFETIME_MS) {
            hits.remove(0);
        }
        return hits;
    }

    /** Distance along a unit bearing from the hull centre to the fitted ellipsoid. */
    static double distance(double dx, double dy, double dz, double[] radii) {
        double x = dx / radii[0], y = dy / radii[1], z = dz / radii[2];
        return 1 / Math.max(1e-8, Math.sqrt(x * x + y * y + z * z));
    }
}
