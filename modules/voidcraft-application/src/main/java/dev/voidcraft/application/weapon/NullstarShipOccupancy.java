package dev.voidcraft.application.weapon;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.LongSupplier;

/**
 * Which ship, if any, holds a solid block at a world cell: what the Nullstar terrain wave asks of every cell it
 * probes (design §10.2 step 6), so that a ship the wave reaches is splashed through the damage engine instead of
 * being invisible to it.
 *
 * <p>A ship's blocks are not in the world where she floats: the level stores them in her shipyard, millions of
 * blocks away, and the world cells she covers read as air. Without this answer the wave crossed every ship as
 * vacuum. The lookup goes through the Ship API only: the active ships' frames and block extents give each a world
 * box once a tick per dimension; a cell inside a box is converted into that ship's own space through her frame and
 * sampled ({@link ShipBlockPort#sample}). A chunk claim is never taken for occupancy (ADR-0006 D6).
 *
 * <p>Cost: one pass over the active ships per dimension per tick, then for each probe a box test per ship in that
 * dimension and at most one block sample per box that contains the cell. The wave's own per-tick probe cap bounds
 * the number of probes.
 */
@CalledOn(ThreadRole.GAME)
public final class NullstarShipOccupancy {

    private record Candidate(ShipHandle ship, ShipFrame frame, double[] min, double[] max) {
        boolean contains(WorldPoint p) {
            return p.x() >= min[0] && p.x() <= max[0] && p.y() >= min[1] && p.y() <= max[1]
                    && p.z() >= min[2] && p.z() <= max[2];
        }
    }

    private final ShipDirectory directory;
    private final ShipStatePort state;
    private final ShipBlockPort blocks;
    private final LongSupplier tick;
    private final Map<DimensionKey, List<Candidate>> candidates = new HashMap<>();
    private long cachedTick = Long.MIN_VALUE;

    /**
     * @param directory the active ships
     * @param state their frames
     * @param blocks their blocks and extents
     * @param tick the server tick, so the ships' boxes are read once a tick
     */
    public NullstarShipOccupancy(
            ShipDirectory directory, ShipStatePort state, ShipBlockPort blocks, LongSupplier tick) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.state = Objects.requireNonNull(state, "state");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.tick = Objects.requireNonNull(tick, "tick");
    }

    /**
     * @param dimension the dimension the cell is in
     * @param cell a world cell
     * @return the ship whose solid block occupies it, or empty for ordinary world
     */
    public Optional<ShipKey> occupying(DimensionKey dimension, BlockCell cell) {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(cell, "cell");
        long now = tick.getAsLong();
        if (now != cachedTick) {
            candidates.clear();
            cachedTick = now;
        }
        WorldPoint centre = new WorldPoint(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5);
        for (Candidate candidate : candidates.computeIfAbsent(dimension, this::boxes)) {
            if (!candidate.contains(centre)) {
                continue;
            }
            BlockCell local = candidate.frame().toModel(centre).containingCell();
            var sample = blocks.sample(candidate.ship(), local);
            if (sample.isAvailable()) {
                BlockSample block = sample.orElseThrow();
                if (block.solid() && !block.type().equals(BlockTypeId.AIR)) {
                    return Optional.of(candidate.ship().ship());
                }
            }
        }
        return Optional.empty();
    }

    private List<Candidate> boxes(DimensionKey dimension) {
        List<Candidate> found = new ArrayList<>();
        for (ShipHandle ship : directory.activeShips()) {
            var frame = state.frameOf(ship);
            if (!frame.isAvailable() || !frame.orElseThrow().dimension().equals(dimension)) {
                continue;
            }
            var extent = blocks.extentOf(ship);
            if (!extent.isAvailable()) {
                continue;
            }
            found.add(box(ship, frame.orElseThrow(), extent.orElseThrow()));
        }
        found.sort(java.util.Comparator.comparingLong(c -> c.ship().ship().value()));
        return List.copyOf(found);
    }

    private static Candidate box(ShipHandle ship, ShipFrame frame, BlockRegion extent) {
        double[] min = {Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY, Double.POSITIVE_INFINITY};
        double[] max = {Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY, Double.NEGATIVE_INFINITY};
        for (int corner = 0; corner < 8; corner++) {
            ModelPoint local = new ModelPoint(
                    (corner & 1) == 0 ? extent.min().x() : extent.max().x() + 1.0,
                    (corner & 2) == 0 ? extent.min().y() : extent.max().y() + 1.0,
                    (corner & 4) == 0 ? extent.min().z() : extent.max().z() + 1.0);
            WorldPoint world = frame.toWorld(local);
            double[] at = {world.x(), world.y(), world.z()};
            for (int axis = 0; axis < 3; axis++) {
                min[axis] = Math.min(min[axis], at[axis]);
                max[axis] = Math.max(max[axis], at[axis]);
            }
        }
        return new Candidate(ship, frame, min, max);
    }
}
