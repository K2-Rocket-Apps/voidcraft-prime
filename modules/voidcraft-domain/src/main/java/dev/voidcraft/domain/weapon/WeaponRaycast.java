package dev.voidcraft.domain.weapon;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.OpenCells;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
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
     * @param boundaryDistanceMetres distance to the first face of that cell, before the small
     *     inward nudge used to make damage cell resolution stable
     */
    public record Hit(
            WorldPoint worldImpact,
            ModelPoint localImpact,
            BlockCell cell,
            int travelledCells,
            double boundaryDistanceMetres) {
        public Hit {
            Objects.requireNonNull(worldImpact, "worldImpact");
            Objects.requireNonNull(localImpact, "localImpact");
            Objects.requireNonNull(cell, "cell");
            if (!Double.isFinite(boundaryDistanceMetres) || boundaryDistanceMetres < 0.0) {
                throw new IllegalArgumentException("boundaryDistanceMetres must be finite and nonnegative");
            }
        }
    }

    /**
     * What a march bounded by distance found.
     *
     * @param hit the nearest solid cell within the distance, if any
     * @param readable false when a cell on the path could not be read before a hit was found; the
     *     path is then neither clear nor struck, and a caller must not treat it as clear
     */
    public record Trace(Optional<Hit> hit, boolean readable) {
        public Trace {
            Objects.requireNonNull(hit, "hit");
        }
    }

    /**
     * Marches like {@link #cast}, but bounded by distance along the ray rather than by boundary
     * crossings, and saying whether it could read its whole path.
     *
     * <p>Issue #226's review. A beam's own-hull walk and its sweep of every other ship must end at
     * the same point, or an oblique shot — which crosses up to √3 boundaries per metre — stops
     * looking for its own hull well before it stops looking for anyone else's, and fires through
     * itself. And an unreadable cell of the firing ship is not a clear path: {@link #cast} answers
     * both with empty, which was harmless while a miss was the only other outcome and is not now
     * that a clear path goes on to strike other ships. A non-resident cell outside the ship's own
     * block extent is open space, not unknown: the Valkyrien Skies adapter keeps two chunks around a
     * hull resident (ADR-0030 D2 as amended), and a walk past the hull leaves that margin (ADR-0057 D4).
     *
     * @param maxTravelMetres the longest the ray may travel, in metres, positive
     * @return the trace
     */
    public static Trace trace(
            ShipBlockPort blocks,
            ShipHandle ship,
            ShipFrame frame,
            ModelPoint originModel,
            ModelVector directionModel,
            double maxTravelMetres) {
        if (!(maxTravelMetres > 0.0) || !Double.isFinite(maxTravelMetres)) {
            throw new IllegalArgumentException("maxTravelMetres must be positive, got " + maxTravelMetres);
        }
        // None of the ship's blocks lies outside its own extent, so the walk ends where the ray leaves it
        // (ADR-0095): what the walk costs is the ship's size along the ray, not the weapon's reach, and a
        // capital mount's long reach walks no more of her than a short one does. An extent that cannot be
        // read leaves the walk at its full distance.
        double travel = maxTravelMetres;
        ShipResult<BlockRegion> extent = blocks.extentOf(ship);
        if (extent.isAvailable()) {
            travel = Math.min(travel, leaves(extent.orElseThrow(), originModel, directionModel) + 1.0);
        }
        if (!(travel > 0.0)) {
            return new Trace(Optional.empty(), true);
        }
        // A ray of length L crosses at most |dx| + |dy| + |dz| + 3 <= sqrt(3) L + 3 boundaries, so
        // this cap never ends the walk before the distance does; it only keeps it bounded.
        int crossings = (int) Math.min(Integer.MAX_VALUE, Math.ceil(Math.sqrt(3.0) * travel) + 3);
        return march(blocks, ship, frame, originModel, directionModel, crossings, travel);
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
        Trace trace = march(blocks, ship, frame, originModel, directionModel, maxTravelCells,
                Double.POSITIVE_INFINITY);
        return trace.readable() ? trace.hit() : Optional.empty();
    }

    private static Trace march(
            ShipBlockPort blocks,
            ShipHandle ship,
            ShipFrame frame,
            ModelPoint originModel,
            ModelVector directionModel,
            int maxTravelCells,
            double maxTravelMetres) {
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

        ShipResult<BlockRegion> extent = null;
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
            if (enteredAt > maxTravelMetres) {
                return new Trace(Optional.empty(), true);
            }
            BlockCell cell = new BlockCell(x, y, z);
            ShipResult<BlockSample> sample = blocks.sample(ship, cell);
            if (!sample.isAvailable()) {
                // A cell beyond every block the ship has is open space even when its chunk is not
                // loaded, which is where any walk past the hull ends up: past the two chunks the
                // adapter keeps resident (ADR-0030 D2). Only a cell inside the ship's own extent
                // that cannot be read is unknown, and only residency is forgiven: a ship that is
                // busy or quarantined is not open space. The extent is asked for lazily, on the
                // first such cell, so a walk that reads every cell it crosses never asks at all.
                if (sample.fault().orElseThrow().code() == FaultCode.REGION_NOT_RESIDENT) {
                    if (extent == null) {
                        extent = blocks.extentOf(ship);
                    }
                    if (extent.isAvailable() && !extent.orElseThrow().contains(cell)) {
                        continue;
                    }
                }
                return new Trace(Optional.empty(), false);
            }
            if (OpenCells.holdsBlock(sample.orElseThrow())) {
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
                return new Trace(
                        Optional.of(new Hit(frame.toWorld(localImpact), localImpact, cell, travelled, enteredAt)),
                        true);
            }
        }
        return new Trace(Optional.empty(), true);
    }

    /**
     * How far along a ray, in metres, it is when it last leaves a block region (its cells span {@code [min,
     * max + 1)} on each axis); zero when it never meets it.
     */
    static double leaves(BlockRegion region, ModelPoint origin, ModelVector directionModel) {
        double length = directionModel.length();
        double[] o = {origin.x(), origin.y(), origin.z()};
        double[] d = {directionModel.x() / length, directionModel.y() / length, directionModel.z() / length};
        double[] low = {region.min().x(), region.min().y(), region.min().z()};
        double[] high = {region.max().x() + 1.0, region.max().y() + 1.0, region.max().z() + 1.0};
        double enter = 0.0;
        double leave = Double.POSITIVE_INFINITY;
        for (int axis = 0; axis < 3; axis++) {
            if (Math.abs(d[axis]) < 1.0e-12) {
                if (o[axis] < low[axis] || o[axis] > high[axis]) {
                    return 0.0;
                }
                continue;
            }
            double t1 = (low[axis] - o[axis]) / d[axis];
            double t2 = (high[axis] - o[axis]) / d[axis];
            enter = Math.max(enter, Math.min(t1, t2));
            leave = Math.min(leave, Math.max(t1, t2));
        }
        return enter <= leave ? leave : 0.0;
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
