package dev.voidcraft.domain.ship;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * Walks the block cells a straight ship-local segment passes through, in the order it meets them.
 *
 * <p>Shared by Issue #108's swept contact fuse and Issue #226's cross-hull beam, both through
 * {@link ShipSegmentSweep}.
 *
 * <p>Issue #108's swept contact fuse. A round used to be tested against its end-of-tick position
 * only, so a torpedo at its 8 m/tick cruise stepped clean over a hull thinner than one tick's
 * travel. This walk is the exact voxel traversal (Amanatides and Woo) of the segment a round flew
 * this tick, so every cell the path genuinely enters is tested once and in path order, and the
 * first solid one is the one the round met.
 *
 * <p><b>Coordinate space.</b> Both endpoints are ship-local {@link ModelPoint}s: the caller converts
 * its world-space segment through the target's {@code ShipFrame} first. That conversion is rigid,
 * so a straight world segment is a straight model segment and walking it in model space is exact.
 *
 * <p><b>Bounded.</b> A segment of length {@code L} crosses at most {@code 3 * ceil(L) + 1} unit
 * cells, and the caller passes a cap derived from the round's own per-tick travel, which the tuning
 * already bounds. A walk that would exceed its cap stops and reports nothing rather than marching
 * on, so the cost of a swept test is visible in its argument.
 */
public final class SegmentCellWalk {

    /**
     * A solid cell the segment entered, and how far along the segment it entered it.
     *
     * @param cell the first solid cell in path order
     * @param entry the segment parameter in {@code [0, 1]} at which the path entered that cell
     */
    public record Hit(BlockCell cell, double entry) {
    }

    private SegmentCellWalk() {
    }

    /**
     * The most cells a segment of a given length can cross, plus the start cell.
     *
     * @param lengthMetres the segment length
     * @return the traversal cap for {@link #firstSolid}
     */
    public static int cellCapFor(double lengthMetres) {
        if (!Double.isFinite(lengthMetres) || lengthMetres < 0.0) {
            throw new IllegalArgumentException("segment length must be finite and non-negative");
        }
        return 3 * (int) Math.ceil(lengthMetres) + 4;
    }

    /**
     * The first cell, in the order the segment meets them, for which {@code solid} answers true.
     *
     * <p>The start cell is tested first, with an entry of {@code 0}. When the segment runs exactly
     * along a cell boundary the walk steps one axis at a time, never diagonally, so it cannot skip
     * the two cells that share the corner it passes through.
     *
     * @param from the segment start, ship-local
     * @param to the segment end, ship-local
     * @param solid whether a cell stops the round
     * @param maxCells the most cells this walk may test, positive
     * @return the first solid cell and its entry parameter, or empty when the path meets none within
     *     its cap
     */
    public static Optional<Hit> firstSolid(
            ModelPoint from, ModelPoint to, Predicate<BlockCell> solid, int maxCells) {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(solid, "solid");
        if (maxCells <= 0) {
            throw new IllegalArgumentException("maxCells must be positive");
        }
        BlockCell start = from.containingCell();
        BlockCell end = to.containingCell();
        double dx = to.x() - from.x();
        double dy = to.y() - from.y();
        double dz = to.z() - from.z();
        int stepX = Integer.signum(Double.compare(dx, 0.0));
        int stepY = Integer.signum(Double.compare(dy, 0.0));
        int stepZ = Integer.signum(Double.compare(dz, 0.0));

        // A point exactly on a cell boundary belongs, by flooring, to the cell on its positive
        // side. A path leaving such a point in the negative direction never enters that cell, and
        // a path arriving at one in the positive direction only touches it, so both ends are
        // assigned to the cell the path actually occupies.
        int x = startIndex(from.x(), start.x(), stepX);
        int y = startIndex(from.y(), start.y(), stepY);
        int z = startIndex(from.z(), start.z(), stepZ);
        end = new BlockCell(endIndex(to.x(), end.x(), stepX, x), endIndex(to.y(), end.y(), stepY, y),
                endIndex(to.z(), end.z(), stepZ, z));
        double deltaX = stepX == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dx);
        double deltaY = stepY == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dy);
        double deltaZ = stepZ == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / dz);
        double nextX = firstBoundary(from.x(), x, stepX, deltaX);
        double nextY = firstBoundary(from.y(), y, stepY, deltaY);
        double nextZ = firstBoundary(from.z(), z, stepZ, deltaZ);

        double entry = 0.0;
        for (int tested = 0; tested < maxCells; tested++) {
            BlockCell cell = new BlockCell(x, y, z);
            if (solid.test(cell)) {
                return Optional.of(new Hit(cell, entry));
            }
            if (x == end.x() && y == end.y() && z == end.z()) {
                return Optional.empty();
            }
            // One axis per step, and ties broken x, then y, then z, so a path through an edge or a
            // corner visits every cell sharing it rather than jumping the diagonal.
            if (nextX <= nextY && nextX <= nextZ) {
                entry = nextX;
                x += stepX;
                nextX += deltaX;
            } else if (nextY <= nextZ) {
                entry = nextY;
                y += stepY;
                nextY += deltaY;
            } else {
                entry = nextZ;
                z += stepZ;
                nextZ += deltaZ;
            }
            if (entry > 1.0) {
                // Floating-point drift at the far end: the next boundary lies past the segment, so
                // the end cell has already been tested or never will be reached.
                return Optional.empty();
            }
        }
        return Optional.empty();
    }

    private static int startIndex(double coordinate, int floored, int step) {
        return step < 0 && coordinate == floored ? floored - 1 : floored;
    }

    private static int endIndex(double coordinate, int floored, int step, int startIndex) {
        if (step > 0 && coordinate == floored && floored > startIndex) {
            return floored - 1;
        }
        return step == 0 ? startIndex : floored;
    }

    private static double firstBoundary(double origin, int cell, int step, double delta) {
        if (step == 0) {
            return Double.POSITIVE_INFINITY;
        }
        double boundary = step > 0 ? cell + 1.0 : cell;
        return Math.abs(boundary - origin) * delta;
    }
}
