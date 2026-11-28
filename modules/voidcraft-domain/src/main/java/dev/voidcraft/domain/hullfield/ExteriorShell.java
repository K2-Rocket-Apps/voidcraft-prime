package dev.voidcraft.domain.hullfield;

import dev.voidcraft.model.shield.ShieldClassifier;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * One finished scan of a hull's exterior (ADR-0148 D2): which of its blocks face open space, and which of the six
 * sections each of them belongs to. Immutable; {@link ExteriorShellService} builds a new one whenever the hull
 * changes, never mutates an old one.
 *
 * <p><b>Exterior</b> means a block (other than a breach field) with at least one face-neighbour that is air
 * connected to the space around the hull, found by a flood fill from outside the hull's extent. A sealed interior is
 * not exterior, an open breach exposes the rooms behind it, and a breach field counts as hull for the flood (so a
 * sealed hole does not expose the rooms behind it) without itself being a polarized cell.
 */
public final class ExteriorShell {

    private final long generation;
    private final long startedTick;
    private final long finishedTick;
    private final BlockRegion extent;
    private final int sizeX;
    private final int sizeY;
    private final int sizeZ;
    private final BitSet exterior;
    private final BitSet interior;
    private final int count;
    private final Map<ShieldRegion, Integer> sectionCounts;
    private final ShieldFieldGeometry geometry;
    private final boolean coarse;

    ExteriorShell(long generation, long startedTick, long finishedTick, BlockRegion extent, BitSet exterior,
            BitSet interior, boolean coarse) {
        this(generation, startedTick, finishedTick, extent, (BitSet) exterior.clone(),
                (BitSet) Objects.requireNonNull(interior, "interior").clone(), coarse, null);
    }

    /**
     * Takes the bitsets as they are, without a copy, and the per-section counts when the caller already counted them
     * a budget at a time (Issue #661: counting a coarse Cosco's 1.18 million cells here took one 90 ms tick).
     */
    ExteriorShell(long generation, long startedTick, long finishedTick, BlockRegion extent, BitSet exterior,
            BitSet interior, boolean coarse, Map<ShieldRegion, Integer> counted) {
        this.generation = generation;
        this.startedTick = startedTick;
        this.finishedTick = finishedTick;
        this.extent = Objects.requireNonNull(extent, "extent");
        this.sizeX = extent.max().x() - extent.min().x() + 1;
        this.sizeY = extent.max().y() - extent.min().y() + 1;
        this.sizeZ = extent.max().z() - extent.min().z() + 1;
        this.exterior = Objects.requireNonNull(exterior, "exterior");
        this.interior = Objects.requireNonNull(interior, "interior");
        this.count = this.exterior.cardinality();
        this.coarse = coarse;
        this.geometry = geometryOf(extent);
        if (counted != null) {
            this.sectionCounts = Map.copyOf(counted);
            return;
        }
        Map<ShieldRegion, Integer> counts = new EnumMap<>(ShieldRegion.class);
        for (ShieldRegion region : ShieldRegion.values()) {
            counts.put(region, 0);
        }
        for (int index = this.exterior.nextSetBit(0); index >= 0; index = this.exterior.nextSetBit(index + 1)) {
            counts.merge(sectionOf(cellAt(index)), 1, Integer::sum);
        }
        this.sectionCounts = Map.copyOf(counts);
    }

    /** @return which scan of this hull this is, from 1 */
    public long generation() {
        return generation;
    }

    /** @return the tick the scan read its first section */
    public long startedTick() {
        return startedTick;
    }

    /** @return the tick it finished */
    public long finishedTick() {
        return finishedTick;
    }

    /** @return the hull's block extent when it was scanned */
    public BlockRegion extent() {
        return extent;
    }

    /** @return how many exterior cells it found */
    public int exteriorCount() {
        return count;
    }

    /**
     * Whether this shell was built coarsely: a hull too large for a block-resolution flood counts every one of its
     * blocks as exterior (ADR-0148 D2's named fallback). Never true for the Endeavour or the Strake.
     *
     * @return true for the fallback
     */
    public boolean coarse() {
        return coarse;
    }

    /** @return the box the six sections are classified against, the shield field box fitted to this extent */
    public ShieldFieldGeometry geometry() {
        return geometry;
    }

    /**
     * Whether a cell is exterior hull.
     *
     * @param cell a ship-local cell
     * @return true when this scan found it facing open space
     */
    public boolean isExterior(BlockCell cell) {
        int index = indexOf(Objects.requireNonNull(cell, "cell"));
        return index >= 0 && exterior.get(index);
    }

    /**
     * Whether a cell is enclosed air: inside the hull, where the flood from open space never reached (a sealed room,
     * or a room behind a breach field). A blast there is inside the hull, and its exterior layers do not take it.
     * Always false for a coarse shell.
     *
     * @param cell a ship-local cell
     * @return true for enclosed air
     */
    public boolean isInterior(BlockCell cell) {
        int index = indexOf(Objects.requireNonNull(cell, "cell"));
        return index >= 0 && interior.get(index);
    }

    /**
     * The section a cell belongs to.
     *
     * @param cell a ship-local cell
     * @return its section; a cell far outside the box goes to the face it lies beyond
     */
    public ShieldRegion sectionOf(BlockCell cell) {
        return sectionOf(geometry, cell);
    }

    /** @return the field geometry a shell of this extent classifies its cells against */
    static ShieldFieldGeometry geometryOf(BlockRegion extent) {
        return ShieldFieldGeometry.fittedTo(extent, ShieldFieldGeometry.standard());
    }

    /**
     * @param geometry the field geometry of the shell's extent
     * @param cell a cell
     * @return its section, as {@link #sectionOf(BlockCell)} gives it
     */
    static ShieldRegion sectionOf(ShieldFieldGeometry geometry, BlockCell cell) {
        ModelPoint centre = new ModelPoint(cell.x() + 0.5, cell.y() + 0.5, cell.z() + 0.5);
        Optional<ShieldRegion> region = ShieldClassifier.classifyLocalPoint(geometry, centre);
        if (region.isPresent()) {
            return region.orElseThrow();
        }
        // Outside the classifier's reach: the dominant normalized axis, positive axes winning ties.
        double nx = (centre.x() - geometry.origin().x()) / geometry.halfExtents().x();
        double ny = (centre.y() - geometry.origin().y()) / geometry.halfExtents().y();
        double nz = (centre.z() - geometry.origin().z()) / geometry.halfExtents().z();
        double ax = Math.abs(nx);
        double ay = Math.abs(ny);
        double az = Math.abs(nz);
        if (az >= ax && az >= ay) {
            return nz >= 0 ? ShieldRegion.FORWARD : ShieldRegion.AFT;
        }
        if (ax >= ay) {
            return nx >= 0 ? ShieldRegion.PORT : ShieldRegion.STARBOARD;
        }
        return ny >= 0 ? ShieldRegion.DORSAL : ShieldRegion.VENTRAL;
    }

    /**
     * How many exterior cells lie in each section.
     *
     * @return an entry for every section
     */
    public Map<ShieldRegion, Integer> sectionCounts() {
        return sectionCounts;
    }

    /**
     * The exterior cells within a radius of a point, in index order.
     *
     * @param centre a ship-local cell
     * @param radiusBlocks the radius, centre to centre
     * @return those cells
     */
    public List<BlockCell> within(BlockCell centre, int radiusBlocks) {
        Objects.requireNonNull(centre, "centre");
        List<BlockCell> found = new ArrayList<>();
        long r2 = (long) radiusBlocks * radiusBlocks;
        int x0 = Math.max(extent.min().x(), centre.x() - radiusBlocks);
        int x1 = Math.min(extent.max().x(), centre.x() + radiusBlocks);
        int y0 = Math.max(extent.min().y(), centre.y() - radiusBlocks);
        int y1 = Math.min(extent.max().y(), centre.y() + radiusBlocks);
        int z0 = Math.max(extent.min().z(), centre.z() - radiusBlocks);
        int z1 = Math.min(extent.max().z(), centre.z() + radiusBlocks);
        long box = x0 > x1 || y0 > y1 || z0 > z1 ? 0L
                : (long) (x1 - x0 + 1) * (y1 - y0 + 1) * (z1 - z0 + 1);
        if (box > exterior.cardinality()) {
            // ADR-0174: a supercapital or strategic emitter's 96- or 128-block reach can span millions of
            // cells on a large hull. Walking only the exterior cells gives the same set in the same index
            // order at a cost bounded by the shell, never by the sphere.
            for (int index = exterior.nextSetBit(0); index >= 0; index = exterior.nextSetBit(index + 1)) {
                int z = extent.min().z() + index % sizeZ;
                int y = extent.min().y() + (index / sizeZ) % sizeY;
                int x = extent.min().x() + index / (sizeZ * sizeY);
                long dx = x - centre.x();
                long dy = y - centre.y();
                long dz = z - centre.z();
                if (dx * dx + dy * dy + dz * dz <= r2) {
                    found.add(new BlockCell(x, y, z));
                }
            }
            return found;
        }
        for (int x = x0; x <= x1; x++) {
            long dx = x - centre.x();
            for (int y = y0; y <= y1; y++) {
                long dy = y - centre.y();
                long rem = r2 - dx * dx - dy * dy;
                if (rem < 0) {
                    continue;
                }
                for (int z = z0; z <= z1; z++) {
                    long dz = z - centre.z();
                    if (dz * dz <= rem) {
                        int index = ((x - extent.min().x()) * sizeY + (y - extent.min().y())) * sizeZ
                                + (z - extent.min().z());
                        if (exterior.get(index)) {
                            found.add(new BlockCell(x, y, z));
                        }
                    }
                }
            }
        }
        return found;
    }

    /**
     * The exterior cell an impact point struck: the cell containing it, or the nearest exterior cell within
     * {@code reachBlocks} of it.
     *
     * @param point a ship-local point
     * @param reachBlocks how far to look
     * @return the cell, empty when no exterior cell is that close
     */
    public Optional<BlockCell> struck(ModelPoint point, int reachBlocks) {
        Objects.requireNonNull(point, "point");
        BlockCell home = new BlockCell(
                (int) Math.floor(point.x()), (int) Math.floor(point.y()), (int) Math.floor(point.z()));
        if (isExterior(home)) {
            return Optional.of(home);
        }
        BlockCell best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (BlockCell cell : within(home, reachBlocks)) {
            double dx = cell.x() + 0.5 - point.x();
            double dy = cell.y() + 0.5 - point.y();
            double dz = cell.z() + 0.5 - point.z();
            double distance = dx * dx + dy * dy + dz * dz;
            if (distance < bestDistance) {
                bestDistance = distance;
                best = cell;
            }
        }
        return Optional.ofNullable(best);
    }

    /**
     * Every exterior cell, in index order.
     *
     * @return the cells
     */
    public List<BlockCell> cells() {
        List<BlockCell> cells = new ArrayList<>(count);
        for (int index = exterior.nextSetBit(0); index >= 0; index = exterior.nextSetBit(index + 1)) {
            cells.add(cellAt(index));
        }
        return cells;
    }

    private int indexOf(BlockCell cell) {
        int x = cell.x() - extent.min().x();
        int y = cell.y() - extent.min().y();
        int z = cell.z() - extent.min().z();
        if (x < 0 || y < 0 || z < 0 || x >= sizeX || y >= sizeY || z >= sizeZ) {
            return -1;
        }
        return (x * sizeY + y) * sizeZ + z;
    }

    private BlockCell cellAt(int index) {
        int z = index % sizeZ;
        int rest = index / sizeZ;
        int y = rest % sizeY;
        int x = rest / sizeY;
        return new BlockCell(extent.min().x() + x, extent.min().y() + y, extent.min().z() + z);
    }
}
