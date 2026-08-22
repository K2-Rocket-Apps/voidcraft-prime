package dev.voidcraft.domain.weapon;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;
import java.util.Optional;

/**
 * A bounded ship-local ray march: walks cell by cell from an origin along a direction until it
 * finds a solid cell or exhausts its travel budget. Uses a 3D DDA (Amanatides &amp; Woo) grid
 * traversal — stepping to whichever axis's cell boundary the ray reaches next, in parametric
 * order along the ray — rather than sampling fixed unit-length points, because fixed-length
 * sampling can skip a cell a non-axis-aligned ray genuinely passes through (the classic
 * "staircase" gap: consecutive unit-length samples can jump from one cell straight past a
 * diagonally-adjacent one). No block is ever sampled beyond the caller's {@code maxTravelCells},
 * matching every other bounded read in this codebase.
 */
public final class WeaponRaycast {

    /**
     * How far past the crossed boundary {@link Hit#localImpact()} is nudged, in metres.
     *
     * <p>{@code enteredAt} alone places the impact exactly on the boundary plane between the
     * empty cell and the hit cell. That is fine as a ship-local diagnostic, but
     * {@code DamagePipeline.resolveOccupied} re-derives the struck cell from {@code
     * frame.toModel(frame.toWorld(localImpact))} to survive a request queued across ticks, and
     * that round trip is not exact at Valkyrien Skies' shipyard-scale model coordinates (tens of
     * millions of metres) once the ship carries even a small rotation — the boundary-exact point
     * has zero margin against the rounding landing on either side. A tenth of a millimetre is
     * negligible for a beam weapon and comfortably larger than the nanometre-to-microsecond
     * round-trip error {@link dev.voidcraft.model.space.ShipFrame} measures at that scale.
     */
    private static final double BOUNDARY_MARGIN_METRES = 1.0e-4;

    private WeaponRaycast() {
    }

    /**
     * @param worldImpact the impact point in world space, for the {@code DamageRequest}
     * @param localImpact the impact point in ship-local space, for diagnostics/tests
     * @param cell the solid cell that was hit
     * @param travelledCells how many cell-boundary crossings the ray took before hitting
     */
    public record Hit(WorldPoint worldImpact, ModelPoint localImpact, BlockCell cell, int travelledCells) {
        public Hit {
            Objects.requireNonNull(worldImpact, "worldImpact");
            Objects.requireNonNull(localImpact, "localImpact");
            Objects.requireNonNull(cell, "cell");
        }
    }

    /**
     * Marches from {@code originModel} along {@code directionModel}, cell boundary by cell
     * boundary.
     *
     * @param blocks the ship's block reads
     * @param ship the incarnation to sample against
     * @param frame this tick's ship-local-to-world transform, for the returned world point only
     * @param originModel the ray's ship-local starting point
     * @param directionModel the ray's ship-local direction; need not be unit length
     * @param maxTravelCells the longest the ray may travel, in cell-boundary crossings, positive
     * @return the nearest solid hit, or empty when the ray exhausts its travel budget or a sample fails
     */
    public static Optional<Hit> cast(
            ShipBlockPort blocks,
            ShipHandle ship,
            ShipFrame frame,
            ModelPoint originModel,
            ModelVector directionModel,
            int maxTravelCells) {
        Objects.requireNonNull(blocks, "blocks");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(originModel, "originModel");
        Objects.requireNonNull(directionModel, "directionModel");
        if (maxTravelCells <= 0) {
            throw new IllegalArgumentException("maxTravelCells must be positive, got " + maxTravelCells);
        }
        double length = directionModel.length();
        if (length == 0.0) {
            throw new IllegalArgumentException("directionModel must not be the zero vector");
        }
        ModelVector direction = directionModel.scaled(1.0 / length);

        BlockCell startCell = originModel.containingCell();
        int x = startCell.x();
        int y = startCell.y();
        int z = startCell.z();

        int stepX = Double.compare(direction.x(), 0.0);
        int stepY = Double.compare(direction.y(), 0.0);
        int stepZ = Double.compare(direction.z(), 0.0);

        double tMaxX = axisEntry(stepX, x, originModel.x(), direction.x());
        double tMaxY = axisEntry(stepY, y, originModel.y(), direction.y());
        double tMaxZ = axisEntry(stepZ, z, originModel.z(), direction.z());
        double tDeltaX = stepX == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / direction.x());
        double tDeltaY = stepY == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / direction.y());
        double tDeltaZ = stepZ == 0 ? Double.POSITIVE_INFINITY : Math.abs(1.0 / direction.z());

        for (int travelled = 1; travelled <= maxTravelCells; travelled++) {
            double enteredAt;
            if (tMaxX <= tMaxY && tMaxX <= tMaxZ) {
                enteredAt = tMaxX;
                x += stepX;
                tMaxX += tDeltaX;
            } else if (tMaxY <= tMaxZ) {
                enteredAt = tMaxY;
                y += stepY;
                tMaxY += tDeltaY;
            } else {
                enteredAt = tMaxZ;
                z += stepZ;
                tMaxZ += tDeltaZ;
            }
            BlockCell cell = new BlockCell(x, y, z);
            ShipResult<BlockSample> sample = blocks.sample(ship, cell);
            if (!sample.isAvailable()) {
                return Optional.empty();
            }
            if (sample.orElseThrow().solid()) {
                // tMaxX/Y/Z, at this point, are each axis's next crossing out of the cell just
                // entered (the winning axis was just advanced past it above; the other two were
                // already there), so their minimum is exactly where the ray would next leave this
                // cell. A flat BOUNDARY_MARGIN_METRES nudge is not safe on its own: a near-45-degree
                // ray can enter this cell only a fraction of BOUNDARY_MARGIN_METRES before also
                // crossing a second face, and the flat nudge would overshoot straight through it
                // into the next cell over. Halving the distance to that next crossing keeps the
                // nudge strictly inside the cell regardless of how soon that crossing comes.
                double exitAt = Math.min(tMaxX, Math.min(tMaxY, tMaxZ));
                double margin = Math.min(BOUNDARY_MARGIN_METRES, (exitAt - enteredAt) / 2.0);
                ModelPoint localImpact = originModel.plus(direction.scaled(enteredAt + margin));
                return Optional.of(new Hit(frame.toWorld(localImpact), localImpact, cell, travelled));
            }
        }
        return Optional.empty();
    }

    /** The ray parameter at which the ray first crosses out of the starting cell on one axis. */
    private static double axisEntry(int step, int startIndex, double origin, double directionComponent) {
        if (step == 0) {
            return Double.POSITIVE_INFINITY;
        }
        double boundary = step > 0 ? startIndex + 1 : startIndex;
        return (boundary - origin) / directionComponent;
    }
}
