package dev.voidcraft.bootstrap.surface;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.scenario.HullSource;
import dev.voidcraft.domain.ship.IntQueue;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.domain.ship.surface.HullSurfaceIndex;
import dev.voidcraft.domain.ship.surface.SurfaceCellState;
import dev.voidcraft.domain.ship.surface.SurfaceFreshness;
import dev.voidcraft.domain.ship.surface.SurfaceQuery;
import dev.voidcraft.domain.ship.surface.SurfaceStatus;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.block.StructureChangeKind;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * One generated hull ({@link HullSource}) served to a {@link HullSurfaceIndex} section by section, as a resident ship
 * would be, beside an independent brute-force reference: a flood of outside air over her whole padded extent. Issue
 * #661's acceptance runs each real hull through it.
 */
final class SurfaceFixture {

    static final int[][] FACES = {{1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1}};

    final String name;
    final HullSource source;
    final ShipKey key = new ShipKey(661L);
    final ShipHandle handle = new ShipHandle(key, new ShipEpoch(1));
    final Port port = new Port();
    final Directory directory = new Directory();
    HullSurfaceIndex index;
    private final Set<BlockCell> removed = new HashSet<>();
    private final Map<Long, BlockSection> cache = new HashMap<>();
    long tick = 100;

    // The reference, over her extent padded by one cell.
    final BlockRegion extent;
    final int minX;
    final int minY;
    final int minZ;
    final int sx;
    final int sy;
    final int sz;
    BitSet occupied;
    BitSet outside;

    SurfaceFixture(String name, HullSource source) {
        this.name = name;
        this.source = source;
        this.extent = source.bounds();
        this.minX = extent.min().x() - 1;
        this.minY = extent.min().y() - 1;
        this.minZ = extent.min().z() - 1;
        this.sx = extent.max().x() - extent.min().x() + 3;
        this.sy = extent.max().y() - extent.min().y() + 3;
        this.sz = extent.max().z() - extent.min().z() + 3;
        this.index = new HullSurfaceIndex(directory, port);
        rebuildReference();
    }

    /** Starts again with an empty index: nothing held, nothing read. */
    void freshIndex() {
        index = new HullSurfaceIndex(directory, port);
    }

    TickStamp now() {
        return new TickStamp(tick++);
    }

    long padded() {
        return (long) sx * sy * sz;
    }

    int ref(int x, int y, int z) {
        return ((x - minX) * sy + (y - minY)) * sz + (z - minZ);
    }

    /** Fills {@link #occupied} from the source and floods outside air from the padding: the brute-force reference. */
    void rebuildReference() {
        occupied = new BitSet((int) padded());
        for (HullSource.SectionKey key : source.sections()) {
            source.fillSection(key, (x, y, z, type, facing) -> {
                if (!isAir(type) && !removed.contains(new BlockCell(x, y, z))) {
                    occupied.set(ref(x, y, z));
                }
            });
        }
        outside = new BitSet((int) padded());
        IntQueue queue = new IntQueue(1 << 20);
        outside.set(0);
        queue.add(0);
        while (!queue.isEmpty()) {
            int i = queue.poll();
            int z = i % sz;
            int y = (i / sz) % sy;
            int x = i / (sy * sz);
            for (int[] f : FACES) {
                int nx = x + f[0];
                int ny = y + f[1];
                int nz = z + f[2];
                if (nx < 0 || ny < 0 || nz < 0 || nx >= sx || ny >= sy || nz >= sz) {
                    continue;
                }
                int n = (nx * sy + ny) * sz + nz;
                if (!outside.get(n) && !occupied.get(n)) {
                    outside.set(n);
                    queue.add(n);
                }
            }
        }
    }

    /** The reference's state of a cell. */
    SurfaceCellState reference(int x, int y, int z) {
        if (x <= minX || y <= minY || z <= minZ || x >= minX + sx - 1 || y >= minY + sy - 1 || z >= minZ + sz - 1) {
            return SurfaceCellState.EMPTY;
        }
        int i = ref(x, y, z);
        if (!occupied.get(i)) {
            return SurfaceCellState.EMPTY;
        }
        for (int[] f : FACES) {
            if (outside.get(ref(x + f[0], y + f[1], z + f[2]))) {
                return SurfaceCellState.EXTERIOR;
            }
        }
        return SurfaceCellState.INTERIOR;
    }

    /** The exterior cell furthest along an axis: (2, +1) is her bow, (1, -1) her keel, (0, +1) her outboard tip. */
    BlockCell extreme(int axis, int sign) {
        BlockCell best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        double cx = (extent.min().x() + extent.max().x()) / 2.0;
        double cy = (extent.min().y() + extent.max().y()) / 2.0;
        double cz = (extent.min().z() + extent.max().z()) / 2.0;
        for (int i = occupied.nextSetBit(0); i >= 0; i = occupied.nextSetBit(i + 1)) {
            int z = i % sz + minZ;
            int y = (i / sz) % sy + minY;
            int x = i / (sy * sz) + minX;
            double along = sign * (axis == 0 ? x : axis == 1 ? y : z);
            // Ties go to the cell nearest her centre line, so the box sits on her, not on a corner of her extent.
            double off = axis == 0 ? Math.abs(y - cy) + Math.abs(z - cz)
                    : axis == 1 ? Math.abs(x - cx) + Math.abs(z - cz) : Math.abs(x - cx) + Math.abs(y - cy);
            double score = along * 10_000 - off;
            if (score > bestScore) {
                bestScore = score;
                best = new BlockCell(x, y, z);
            }
        }
        return best;
    }

    /** A 16-cube box with the cell at its centre. */
    static BlockRegion boxAround(BlockCell cell) {
        return BlockRegion.between(cell.offset(-8, -8, -8), cell.offset(7, 7, 7));
    }

    SurfaceQuery query(BlockRegion box) {
        return index.query(key, box, new TickStamp(tick)).orElseThrow();
    }

    /** Asserts every cell of a box matches the reference, and returns how many are exterior. */
    int assertMatches(String what, BlockRegion box) {
        SurfaceQuery answer = query(box);
        assertEquals(SurfaceFreshness.CURRENT, answer.freshness(), name + " " + what);
        int exterior = 0;
        for (int x = box.min().x(); x <= box.max().x(); x++) {
            for (int y = box.min().y(); y <= box.max().y(); y++) {
                for (int z = box.min().z(); z <= box.max().z(); z++) {
                    BlockCell cell = new BlockCell(x, y, z);
                    SurfaceCellState expected = reference(x, y, z);
                    assertEquals(expected, answer.state(cell), name + " " + what + " " + cell);
                    if (expected == SurfaceCellState.EXTERIOR) {
                        exterior++;
                    }
                }
            }
        }
        return exterior;
    }

    /** Demands her and ticks until every section is read. */
    int buildWhole(int maxTicks) {
        for (int i = 0; i < maxTicks; i++) {
            index.demand(key, now());
            index.tick(now());
            SurfaceStatus status = index.status(key).orElseThrow();
            if (status.boxSections() > 0 && status.readSections() == status.boxSections()
                    && status.dirtySections() == 0) {
                return i + 1;
            }
        }
        throw new AssertionError(name + ": not read through in " + maxTicks + " ticks");
    }

    /** Removes one cell, as a committed plan would, and tells the index. */
    void remove(BlockCell cell) {
        assertTrue(removed.add(cell));
        cache.remove(sectionKey(Math.floorDiv(cell.x(), 16), Math.floorDiv(cell.y(), 16), Math.floorDiv(cell.z(), 16)));
        index.onStructureChanged(new ShipStructureChange(handle, BlockRegion.of(cell),
                StructureChangeKind.BLOCKS_REMOVED, new TickStamp(tick), Optional.empty()));
    }

    /** Puts a removed cell back, as a repair would, and tells the index. */
    void restore(BlockCell cell) {
        assertTrue(removed.remove(cell));
        cache.remove(sectionKey(Math.floorDiv(cell.x(), 16), Math.floorDiv(cell.y(), 16), Math.floorDiv(cell.z(), 16)));
        index.onStructureChanged(new ShipStructureChange(handle, BlockRegion.of(cell),
                StructureChangeKind.BLOCKS_ADDED, new TickStamp(tick), Optional.empty()));
    }

    private static long sectionKey(int x, int y, int z) {
        return ((long) (x & 0x1FFFFF) << 42) | ((long) (y & 0x1FFFFF) << 21) | (z & 0x1FFFFF);
    }

    static boolean isAir(BlockTypeId type) {
        return type.equals(BlockTypeId.AIR) || type.path().equals("air") || type.path().endsWith("_air");
    }

    final class Port implements ShipBlockPort {
        long reads;
        long portNanos;

        @Override
        public ShipResult<BlockRegion> extentOf(ShipHandle ship) {
            return ShipResult.of(extent);
        }

        @Override
        public long maxSampleRegionCells() {
            return 32_768;
        }

        @Override
        public ShipResult<BlockSample> sample(ShipHandle ship, BlockCell cell) {
            return ShipResult.unavailable(FaultCode.REQUEST_TOO_LARGE);
        }

        @Override
        public ShipResult<List<BlockSample>> sampleRegion(ShipHandle ship, BlockRegion region) {
            return ShipResult.unavailable(FaultCode.REQUEST_TOO_LARGE);
        }

        @Override
        public ShipResult<CommittedPlan> commit(BlockMutationPlan plan) {
            throw new UnsupportedOperationException();
        }

        @Override
        public ShipResult<CommittedPlan> commitWithoutStructureNotification(BlockMutationPlan plan) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean supportsSectionReads() {
            return true;
        }

        @Override
        public ShipResult<BlockSection> readSection(ShipHandle ship, int x, int y, int z) {
            reads++;
            long began = System.nanoTime();
            BlockSection section = cache.computeIfAbsent(sectionKey(x, y, z), k -> build(x, y, z));
            portNanos += System.nanoTime() - began;
            return ShipResult.of(section);
        }

        /** Builds every section of her box once, so a measurement times the index and not the generator. */
        void warm() {
            for (int x = Math.floorDiv(extent.min().x(), 16); x <= Math.floorDiv(extent.max().x(), 16); x++) {
                for (int y = Math.floorDiv(extent.min().y(), 16); y <= Math.floorDiv(extent.max().y(), 16); y++) {
                    for (int z = Math.floorDiv(extent.min().z(), 16); z <= Math.floorDiv(extent.max().z(), 16);
                            z++) {
                        int fx = x;
                        int fy = y;
                        int fz = z;
                        cache.computeIfAbsent(sectionKey(x, y, z), k -> build(fx, fy, fz));
                    }
                }
            }
        }

        private BlockSection build(int x, int y, int z) {
            BlockCell min = new BlockCell(x * 16, y * 16, z * 16);
            short[] indices = new short[BlockSection.CELLS];
            List<BlockSection.Entry> palette = new ArrayList<>(List.of(BlockSection.Entry.AIR));
            Map<BlockTypeId, Short> local = new HashMap<>();
            boolean[] any = {false};
            source.fillSection(new HullSource.SectionKey(x, y, z), (bx, by, bz, type, facing) -> {
                if (isAir(type) || removed.contains(new BlockCell(bx, by, bz))) {
                    return;
                }
                Short code = local.get(type);
                if (code == null) {
                    code = (short) palette.size();
                    local.put(type, code);
                    palette.add(new BlockSection.Entry(type, true, Optional.empty()));
                }
                indices[BlockSection.index(bx - min.x(), by - min.y(), bz - min.z())] = code;
                any[0] = true;
            });
            return any[0] ? BlockSection.of(min, palette, indices) : BlockSection.empty(min);
        }

        @Override
        public void addStructureListener(ShipStructureListener listener) {
        }
    }

    final class Directory implements ShipDirectory {
        @Override
        public ShipResult<ShipHandle> resolve(ShipKey ship) {
            return ship.equals(key) ? ShipResult.of(handle) : ShipResult.unavailable(FaultCode.SHIP_UNKNOWN);
        }

        @Override
        public ShipResult<ShipLifecycleState> stateOf(ShipKey ship) {
            return ShipResult.of(ShipLifecycleState.ACTIVE);
        }

        @Override
        public Set<ShipHandle> activeShips() {
            return Set.of(handle);
        }
    }

    static long percentile(long[] values, double p) {
        long[] sorted = values.clone();
        Arrays.sort(sorted);
        return sorted[Math.min(sorted.length - 1, (int) Math.ceil(p * sorted.length) - 1)];
    }
}
