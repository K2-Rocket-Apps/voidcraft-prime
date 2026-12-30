package dev.voidcraft.model.warp;

import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * The room a hull sweeps coming about in place onto her warp lane: a level disc about her centre, as wide as her
 * horizontal half-diagonal, as tall as she stands. Another hull inside it would be run through by the swing (ADR-0171
 * Amendment 15: the Cosco's 523 m hull and the corvette 58 m off her beam, 2026-12-30).
 *
 * @param dimension where she is
 * @param centre her centre; only its x and z are read
 * @param radius how far her farthest point reaches from her centre as she turns, in metres
 * @param minY her lowest world height
 * @param maxY her highest world height
 */
public record WarpTurnRoom(DimensionKey dimension, WorldPoint centre, double radius, double minY, double maxY) {

    public WarpTurnRoom {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(centre, "centre");
        if (!Double.isFinite(radius) || radius < 0 || !(minY <= maxY)) {
            throw new IllegalArgumentException("radius " + radius + ", heights " + minY + " to " + maxY);
        }
    }

    /**
     * The room of a hull whose world box is given while she lies along the world's axes.
     *
     * @param box her world box
     * @return the disc her corners sweep
     */
    public static WarpTurnRoom of(WorldAabb box) {
        double halfX = (box.max().x() - box.min().x()) / 2;
        double halfZ = (box.max().z() - box.min().z()) / 2;
        return new WarpTurnRoom(box.dimension(), new WorldPoint(box.min().x() + halfX, 0, box.min().z() + halfZ),
                Math.hypot(halfX, halfZ), box.min().y(), box.max().y());
    }

    /** The box to ask the ship locator about: it holds the whole disc. */
    public WorldAabb query() {
        return new WorldAabb(dimension, new WorldPoint(centre.x() - radius, minY, centre.z() - radius),
                new WorldPoint(centre.x() + radius, maxY, centre.z() + radius));
    }

    /**
     * {@link #query()} cut into equal tiles no edge of which is longer than the locator takes: it refuses a larger box
     * rather than truncate its answer, and the Cosco's circle is 594 m across.
     *
     * @param maxEdge the longest edge the locator answers for, in metres, positive
     * @return tiles that together cover the query box exactly
     */
    public List<WorldAabb> queries(double maxEdge) {
        if (!(maxEdge > 0)) {
            throw new IllegalArgumentException("max edge " + maxEdge);
        }
        WorldAabb whole = query();
        double sx = whole.max().x() - whole.min().x();
        double sy = whole.max().y() - whole.min().y();
        double sz = whole.max().z() - whole.min().z();
        int nx = Math.max(1, (int) Math.ceil(sx / maxEdge));
        int ny = Math.max(1, (int) Math.ceil(sy / maxEdge));
        int nz = Math.max(1, (int) Math.ceil(sz / maxEdge));
        List<WorldAabb> tiles = new ArrayList<>(nx * ny * nz);
        for (int i = 0; i < nx; i++) {
            for (int j = 0; j < ny; j++) {
                for (int k = 0; k < nz; k++) {
                    tiles.add(new WorldAabb(dimension,
                            new WorldPoint(cut(whole.min().x(), whole.max().x(), i, nx),
                                    cut(whole.min().y(), whole.max().y(), j, ny),
                                    cut(whole.min().z(), whole.max().z(), k, nz)),
                            new WorldPoint(cut(whole.min().x(), whole.max().x(), i + 1, nx),
                                    cut(whole.min().y(), whole.max().y(), j + 1, ny),
                                    cut(whole.min().z(), whole.max().z(), k + 1, nz))));
                }
            }
        }
        return List.copyOf(tiles);
    }

    /** The {@code i}th of {@code n} cuts from {@code min} to {@code max}, exact at both ends. */
    private static double cut(double min, double max, int i, int n) {
        return i == n ? max : min + (max - min) * i / n;
    }

    /**
     * Whether another hull's world box reaches into the disc: its nearest point to her centre, seen from above, is
     * inside her radius, and it stands at a height she spans.
     *
     * @param other the other hull's world box
     * @return true when her swing would meet it
     */
    public boolean crowdedBy(WorldAabb other) {
        if (!other.dimension().equals(dimension) || other.max().y() < minY || other.min().y() > maxY) {
            return false;
        }
        double nx = Math.max(other.min().x(), Math.min(centre.x(), other.max().x())) - centre.x();
        double nz = Math.max(other.min().z(), Math.min(centre.z(), other.max().z())) - centre.z();
        return nx * nx + nz * nz < radius * radius;
    }
}
