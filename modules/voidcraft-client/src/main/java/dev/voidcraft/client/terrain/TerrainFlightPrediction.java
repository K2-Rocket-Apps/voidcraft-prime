package dev.voidcraft.client.terrain;

import dev.voidcraft.client.terrain.TerrainLodPlan.Tile;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Set;

/** Estimates the active view's arrival at coarse terrain tiles in world metres. */
public final class TerrainFlightPrediction {
    public static final long SAMPLE_NS = 125_000_000;
    public static final int MAX_PREFETCH = 12;
    static final double MAX_LEAD = 1_024;
    private static final double MIN_SPEED = 12;
    private static final double MAX_ACCELERATION = 240;
    private static final double MAX_SAMPLE_SECONDS = 0.75;
    private static final double MAX_WORLD_COORD = 30_000_000;

    private long last;
    private long anchor;
    private Point position;
    private Point velocity = Point.ZERO;
    private Point acceleration = Point.ZERO;

    /** A native position and optional velocity. A new mount starts a new motion history. */
    public boolean sample(long now, long nextAnchor, Point next, Point nativeVelocity) {
        if (!next.valid()) {
            reset();
            return true;
        }
        double seconds = (now - last) * 1e-9;
        boolean hasNative = nativeVelocity != null && nativeVelocity.valid();
        double knownSpeed = hasNative ? nativeVelocity.length() : 0;
        double plausibleSpeed = Math.min(16_000, Math.max(velocity.length(), knownSpeed));
        boolean jump = position != null && (anchor != nextAnchor || seconds <= 0 || seconds > MAX_SAMPLE_SECONDS
                || next.minus(position).length() > Math.max(96, 48 + plausibleSpeed * seconds * 2));
        if (position == null || jump) {
            velocity = Point.ZERO;
            acceleration = Point.ZERO;
        } else {
            Point observed = hasNative ? nativeVelocity : next.minus(position).scale(1 / seconds);
            boolean turned = opposite(velocity, observed);
            acceleration = turned ? Point.ZERO
                    : acceleration.scale(0.5).plus(observed.minus(velocity).scale(0.5 / seconds))
                            .limited(MAX_ACCELERATION);
            velocity = turned || observed.length() < MIN_SPEED ? observed
                    : velocity.scale(0.25).plus(observed.scale(0.75));
        }
        position = next;
        last = now;
        anchor = nextAnchor;
        return jump;
    }

    public void reset() {
        position = null;
        velocity = Point.ZERO;
        acceleration = Point.ZERO;
    }

    /** The cost of preparing a few roots determines the time to look ahead, within a fixed spatial bound. */
    public Point lead(double secondsPerRoot) {
        if (velocity.length() < MIN_SPEED) {
            return Point.ZERO;
        }
        double horizon = Math.max(0.65, Math.min(3.0, 0.35 + 5 * secondsPerRoot));
        Point displacement = velocity.scale(horizon);
        return displacement.plus(acceleration.scale(0.5 * horizon * horizon)
                .limited(displacement.length() * 0.5)).limited(MAX_LEAD);
    }

    private static boolean opposite(Point current, Point next) {
        double speedProduct = current.horizontal() * next.horizontal();
        return speedProduct >= MIN_SPEED * MIN_SPEED
                && current.x * next.x + current.z * next.z < speedProduct * 0.2;
    }

    /**
     * Selects aligned fallback roots absent from the current plan, near the early part of the swept view.
     * Narrow the lateral search to the forward corridor unless altitude alone expands the view.
     */
    public static List<Tile> prefetch(Point eye, Point lead, int radius, int arrivalRadius, Set<Tile> current) {
        return prefetch(eye, lead, radius, arrivalRadius, current, false);
    }

    public static List<Tile> prefetch(Point eye, Point lead, int radius, int arrivalRadius, Set<Tile> current,
            boolean wide) {
        if (!eye.valid() || !lead.valid() || lead.length() < 8
                || (lead.horizontal() < 8 && arrivalRadius <= radius)) {
            return List.of();
        }
        double x = eye.x + lead.x;
        double z = eye.z + lead.z;
        int size = wide ? TerrainLodPlan.WIDE_ROOT : TerrainLodPlan.ROOT;
        int minX = root(Math.max(-MAX_WORLD_COORD, Math.min(eye.x - radius, x - arrivalRadius)), size);
        int maxX = root(Math.min(MAX_WORLD_COORD, Math.max(eye.x + radius, x + arrivalRadius)), size);
        int minZ = root(Math.max(-MAX_WORLD_COORD, Math.min(eye.z - radius, z - arrivalRadius)), size);
        int maxZ = root(Math.min(MAX_WORLD_COORD, Math.max(eye.z + radius, z + arrivalRadius)), size);
        double horizontal = lead.horizontal();
        List<Arrival> candidates = new ArrayList<>();
        for (int i = minX; i <= maxX; i += size) {
            for (int j = minZ; j <= maxZ; j += size) {
                Tile tile = new Tile(i, j, size, true);
                if (current.contains(tile)) {
                    continue;
                }
                double dx = i + size / 2.0 - eye.x;
                double dz = j + size / 2.0 - eye.z;
                double forward = dx * lead.x + dz * lead.z;
                if (horizontal >= 8 && forward < 0 && arrivalRadius <= radius) {
                    continue;
                }
                double crossing = firstArrival(tile, eye, lead, radius, arrivalRadius);
                double lateral = horizontal < 8 ? 0 : Math.abs(dx * lead.z - dz * lead.x) / horizontal;
                if (crossing <= 1) {
                    candidates.add(new Arrival(tile, crossing + lateral / Math.max(size, arrivalRadius) * 0.35));
                }
            }
        }
        candidates.sort(Comparator.comparingDouble(Arrival::priority));
        return candidates.stream().limit(MAX_PREFETCH).map(Arrival::tile).toList();
    }

    private static double firstArrival(Tile tile, Point eye, Point lead, int radius, int arrivalRadius) {
        // Sample the sweep with a fixed cost, including roots passed before the end of a fast leg.
        for (int step = 1; step <= 8; step++) {
            double t = step / 8.0;
            double reach = radius + (arrivalRadius - radius) * t;
            if (tile.radialDistanceSquared(eye.x + lead.x * t, eye.z + lead.z * t) <= reach * reach) {
                return t;
            }
        }
        return Double.POSITIVE_INFINITY;
    }

    private static int root(double coordinate, int size) {
        return Math.floorDiv((int) Math.floor(coordinate), size) * size;
    }

    private record Arrival(Tile tile, double priority) { }

    public record Point(double x, double y, double z) {
        public static final Point ZERO = new Point(0, 0, 0);

        boolean valid() {
            return Math.abs(x) <= MAX_WORLD_COORD && Math.abs(y) <= MAX_WORLD_COORD && Math.abs(z) <= MAX_WORLD_COORD;
        }

        Point plus(Point other) {
            return new Point(x + other.x, y + other.y, z + other.z);
        }

        Point minus(Point other) {
            return new Point(x - other.x, y - other.y, z - other.z);
        }

        Point scale(double ratio) {
            return new Point(x * ratio, y * ratio, z * ratio);
        }

        double horizontal() {
            return Math.hypot(x, z);
        }

        double length() {
            return Math.hypot(horizontal(), y);
        }

        Point limited(double max) {
            double length = length();
            return length <= max ? this : scale(max / length);
        }
    }
}
