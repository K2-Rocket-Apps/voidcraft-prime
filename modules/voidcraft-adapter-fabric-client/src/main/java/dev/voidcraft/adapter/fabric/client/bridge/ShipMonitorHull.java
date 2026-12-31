package dev.voidcraft.adapter.fabric.client.bridge;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlock;
import dev.voidcraft.adapter.fabric.client.ship.ClientBlock;
import dev.voidcraft.adapter.fabric.client.ship.ClientShips;
import dev.voidcraft.client.schematic.hologram.HullVoxels;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.chunk.EmptyLevelChunk;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

/**
 * A small, client-only picture of the blocks of the ship carrying a physical bridge monitor.
 * Coordinates read from chunks and the VS extent are ship-local storage coordinates. Only the
 * final normalized points leave this class; they are never world or render-space positions.
 *
 * <p>All monitors share this cache. On the render thread, at most 16 sections are read across all
 * ships in one game tick. Time is checked after each section against a 1 ms target; one fixed-size
 * section can overrun that target. A pass is retried every 40 ticks so placed and broken blocks
 * change the picture. Unloaded chunks are unknown, never silently interpreted as air.
 */
public final class ShipMonitorHull {

    static final int MAX_CACHED_SHIPS = 8;
    static final int MAX_TRACKED_MONITORS = 64;
    static final int MAX_SECTIONS_PER_TICK = 16;
    static final long MAX_NANOS_PER_TICK = 1_000_000L;
    static final long RESCAN_TICKS = 40;
    static final int MAX_POINTS = 1_200;

    public enum Status {
        READY, COARSE, LOADING, PARTIAL, NO_SHIP, TOO_LARGE
    }

    /** A point at the centre of an occupied ship-local bin, normalized about the ship's extent. */
    public record Point(float x, float y, float z) {
    }

    /** Frozen for a renderer call; subsequent scans never mutate its points. */
    public record Snapshot(long shipId, long version, Status status, List<Point> points,
            int sizeX, int sizeY, int sizeZ, long occupiedBlocks) {

        public Snapshot {
            points = List.copyOf(points);
        }

        public boolean drawable() {
            return status == Status.READY || status == Status.COARSE;
        }
    }

    private static final Snapshot NO_SHIP = new Snapshot(0, 0, Status.NO_SHIP, List.of(), 0, 0, 0, 0);
    private record Hull(ClientLevel storage, long number) {
    }

    private static final Map<Hull, Entry> ENTRIES = new LinkedHashMap<>(16, 0.75f, true);
    private static final Map<ClientBlock, Hull> MONITOR_OWNERS = new LinkedHashMap<>(64, 0.75f, true);
    private static ClientLevel cachedLevel;
    private static long budgetTick = Long.MIN_VALUE;
    private static long pruneTick = Long.MIN_VALUE;
    private static int sectionsThisTick;
    private static long nanosThisTick;

    private ShipMonitorHull() {
    }

    /** Releases all client-level and ship references on disconnect or renderer shutdown. */
    public static void release() {
        ENTRIES.clear();
        MONITOR_OWNERS.clear();
        cachedLevel = null;
        budgetTick = Long.MIN_VALUE;
        pruneTick = Long.MIN_VALUE;
        sectionsThisTick = 0;
        nanosThisTick = 0;
    }

    /**
     * Prunes retired ships and removed monitors without waiting for a renderer to be called again.
     * Called once each client tick; the work is limited to 64 tracked monitor positions and eight
     * ships, and never scans hull blocks.
     */
    public static void prune(ClientLevel level) {
        if (level == null) {
            release();
            return;
        }
        if (cachedLevel != level) {
            release();
            return;
        }
        long tick = level.getGameTime();
        if (pruneTick == tick || ENTRIES.isEmpty() && MONITOR_OWNERS.isEmpty()) {
            return;
        }
        pruneTick = tick;
        MONITOR_OWNERS.entrySet().removeIf(owner -> !owner.getKey().current(level)
                || !monitorStillPresent(owner.getValue().storage(), owner.getKey().pos()));
        ENTRIES.entrySet().removeIf(entry -> !MONITOR_OWNERS.containsValue(entry.getKey())
                || ClientShips.engine().blockExtent(level, entry.getKey().number())
                        .filter(entry.getValue().extent::equals).isEmpty());
        MONITOR_OWNERS.values().removeIf(shipId -> !ENTRIES.containsKey(shipId));
    }

    private static boolean monitorStillPresent(ClientLevel level, BlockPos position) {
        LevelChunk chunk = level.getChunk(position.getX() >> 4, position.getZ() >> 4);
        return chunk != null && !(chunk instanceof EmptyLevelChunk)
                && level.getBlockState(position).getBlock() instanceof BridgeStationBlock;
    }

    /**
     * Returns the last complete read of the owning ship's client-side blocks. This read-only
     * diagnostic is also used by the live monitor witness; it must run on the render thread.
     */
    public static Snapshot snapshot(ClientLevel level, BlockPos console) {
        if (level == null) {
            release();
            return NO_SHIP;
        }
        if (console == null) {
            return NO_SHIP;
        }
        ClientBlock block = new ClientBlock(level, console);
        ClientLevel host = net.minecraft.client.Minecraft.getInstance().level;
        if (!block.current(host)) {
            return NO_SHIP;
        }
        if (cachedLevel != host) {
            release();
            cachedLevel = host;
        }
        prune(host);
        Optional<Long> owner = block.owner();
        if (owner.isEmpty()) {
            Hull previous = MONITOR_OWNERS.remove(block);
            if (previous != null && !MONITOR_OWNERS.containsValue(previous)) {
                ENTRIES.remove(previous);
            }
            return NO_SHIP;
        }
        long shipId = owner.get();
        Hull hull = new Hull(level, shipId);
        Hull previous = MONITOR_OWNERS.put(block, hull);
        if (previous != null && !previous.equals(hull) && !MONITOR_OWNERS.containsValue(previous)) {
            ENTRIES.remove(previous);
        }
        if (MONITOR_OWNERS.size() > MAX_TRACKED_MONITORS) {
            MONITOR_OWNERS.remove(MONITOR_OWNERS.keySet().iterator().next());
        }
        Optional<BlockRegion> extent = ClientShips.engine().blockExtent(host, shipId);
        if (extent.isEmpty()) {
            ENTRIES.remove(hull);
            return new Snapshot(shipId, 0, Status.LOADING, List.of(), 0, 0, 0, 0);
        }
        Entry entry = ENTRIES.get(hull);
        if (entry == null || !entry.extent.equals(extent.get())) {
            entry = new Entry(shipId, extent.get());
            ENTRIES.put(hull, entry);
            if (ENTRIES.size() > MAX_CACHED_SHIPS) {
                ENTRIES.remove(ENTRIES.keySet().iterator().next());
            }
        }
        long tick = host.getGameTime();
        if (budgetTick != tick) {
            budgetTick = tick;
            sectionsThisTick = 0;
            nanosThisTick = 0;
        }
        if (entry.lastStepTick != tick && sectionsThisTick < MAX_SECTIONS_PER_TICK
                && nanosThisTick < MAX_NANOS_PER_TICK) {
            entry.lastStepTick = tick;
            long start = System.nanoTime();
            int used = entry.step(level, tick, MAX_SECTIONS_PER_TICK - sectionsThisTick,
                    MAX_NANOS_PER_TICK - nanosThisTick);
            sectionsThisTick += used;
            nanosThisTick += System.nanoTime() - start;
        }
        return entry.snapshot;
    }

    /** One exact block pass with a bounded, display-resolution occupancy summary. */
    private static final class Entry {

        private final long shipId;
        private final BlockRegion extent;
        private final int sectionX0;
        private final int sectionY0;
        private final int sectionZ0;
        private final int sectionsY;
        private final int sectionsZ;
        private final int sectionCount;
        private Snapshot snapshot;
        private HullBins building;
        private int nextSection;
        private boolean missingChunk;
        private long nextScanTick;
        private long lastStepTick = Long.MIN_VALUE;
        private long version;

        private Entry(long shipId, BlockRegion extent) {
            this.shipId = shipId;
            this.extent = extent;
            this.sectionX0 = Math.floorDiv(extent.min().x(), 16);
            this.sectionY0 = Math.floorDiv(extent.min().y(), 16);
            this.sectionZ0 = Math.floorDiv(extent.min().z(), 16);
            int sectionsX = Math.floorDiv(extent.max().x(), 16) - sectionX0 + 1;
            sectionsY = Math.floorDiv(extent.max().y(), 16) - sectionY0 + 1;
            sectionsZ = Math.floorDiv(extent.max().z(), 16) - sectionZ0 + 1;
            sectionCount = sectionsX * sectionsY * sectionsZ;
            int sx = extent.max().x() - extent.min().x() + 1;
            int sy = extent.max().y() - extent.min().y() + 1;
            int sz = extent.max().z() - extent.min().z() + 1;
            Status initial = HullVoxels.fits(extent) ? Status.LOADING : Status.TOO_LARGE;
            snapshot = new Snapshot(shipId, version, initial, List.of(), sx, sy, sz, 0);
        }

        private int step(ClientLevel level, long tick, int sectionBudget, long nanosBudget) {
            if (snapshot.status() == Status.TOO_LARGE) {
                return 0;
            }
            if (building == null) {
                if (tick < nextScanTick) {
                    return 0;
                }
                building = new HullBins(extent);
                nextSection = 0;
                missingChunk = false;
            }
            long start = System.nanoTime();
            int used = 0;
            while (nextSection < sectionCount && used < sectionBudget) {
                readSection(level, nextSection++);
                used++;
                if (System.nanoTime() - start >= nanosBudget) {
                    break;
                }
            }
            if (nextSection == sectionCount) {
                version++;
                if (missingChunk) {
                    snapshot = new Snapshot(shipId, version, Status.PARTIAL, List.of(),
                            building.sizeX, building.sizeY, building.sizeZ, building.occupiedBlocks);
                } else if (building.occupiedBlocks == 0) {
                    // A VS extent without any client-held block is not a known empty hull.
                    snapshot = new Snapshot(shipId, version, Status.LOADING, List.of(),
                            building.sizeX, building.sizeY, building.sizeZ, 0);
                } else {
                    List<Point> points = building.points();
                    Status status = building.coarse() ? Status.COARSE : Status.READY;
                    snapshot = new Snapshot(shipId, version, status, points,
                            building.sizeX, building.sizeY, building.sizeZ, building.occupiedBlocks);
                }
                building = null;
                nextScanTick = tick + RESCAN_TICKS;
            }
            return used;
        }

        private void readSection(ClientLevel level, int index) {
            int sx = sectionX0 + index / (sectionsY * sectionsZ);
            int sy = sectionY0 + index / sectionsZ % sectionsY;
            int sz = sectionZ0 + index % sectionsZ;
            LevelChunk chunk = level.getChunk(sx, sz);
            if (chunk == null || chunk instanceof EmptyLevelChunk) {
                markMissing();
                return;
            }
            int slot = chunk.getSectionIndexFromSectionY(sy);
            if (slot < 0 || slot >= chunk.getSectionsCount()) {
                markMissing();
                return;
            }
            LevelChunkSection section = chunk.getSection(slot);
            if (section == null) {
                markMissing();
                return;
            }
            if (section.hasOnlyAir()) {
                return;
            }
            int minX = Math.max(extent.min().x(), sx * 16);
            int minY = Math.max(extent.min().y(), sy * 16);
            int minZ = Math.max(extent.min().z(), sz * 16);
            int maxX = Math.min(extent.max().x(), sx * 16 + 15);
            int maxY = Math.min(extent.max().y(), sy * 16 + 15);
            int maxZ = Math.min(extent.max().z(), sz * 16 + 15);
            for (int y = minY; y <= maxY; y++) {
                for (int z = minZ; z <= maxZ; z++) {
                    for (int x = minX; x <= maxX; x++) {
                        if (!section.getBlockState(x & 15, y & 15, z & 15).isAir()) {
                            building.add(x, y, z);
                        }
                    }
                }
            }
        }

        private void markMissing() {
            missingChunk = true;
            snapshot = new Snapshot(shipId, version, Status.PARTIAL, List.of(),
                    snapshot.sizeX(), snapshot.sizeY(), snapshot.sizeZ(), 0);
        }
    }

    /** Pure, bounded aggregation; every occupied block is visited, including a one-block thin shell. */
    static final class HullBins {

        private static final int MAX_X = 24;
        private static final int MAX_Y = 12;
        private static final int MAX_Z = 24;

        private final BlockRegion extent;
        private final int sizeX;
        private final int sizeY;
        private final int sizeZ;
        private final int binsX;
        private final int binsY;
        private final int binsZ;
        private final BitSet occupied;
        private long occupiedBlocks;
        private boolean decimated;

        HullBins(BlockRegion extent) {
            this.extent = extent;
            sizeX = extent.max().x() - extent.min().x() + 1;
            sizeY = extent.max().y() - extent.min().y() + 1;
            sizeZ = extent.max().z() - extent.min().z() + 1;
            binsX = Math.min(MAX_X, sizeX);
            binsY = Math.min(MAX_Y, sizeY);
            binsZ = Math.min(MAX_Z, sizeZ);
            occupied = new BitSet(binsX * binsY * binsZ);
        }

        void add(int x, int y, int z) {
            if (x < extent.min().x() || x > extent.max().x() || y < extent.min().y()
                    || y > extent.max().y() || z < extent.min().z() || z > extent.max().z()) {
                throw new IllegalArgumentException("occupied block outside ship-local extent");
            }
            int bx = (int) ((long) (x - extent.min().x()) * binsX / sizeX);
            int by = (int) ((long) (y - extent.min().y()) * binsY / sizeY);
            int bz = (int) ((long) (z - extent.min().z()) * binsZ / sizeZ);
            occupied.set((bx * binsY + by) * binsZ + bz);
            occupiedBlocks++;
        }

        boolean coarse() {
            return decimated || binsX != sizeX || binsY != sizeY || binsZ != sizeZ;
        }

        long occupiedBlocks() {
            return occupiedBlocks;
        }

        List<Point> points() {
            List<Integer> surface = new ArrayList<>();
            for (int index = occupied.nextSetBit(0); index >= 0; index = occupied.nextSetBit(index + 1)) {
                int bx = index / (binsY * binsZ);
                int by = index / binsZ % binsY;
                int bz = index % binsZ;
                if (edge(bx - 1, by, bz) || edge(bx + 1, by, bz)
                        || edge(bx, by - 1, bz) || edge(bx, by + 1, bz)
                        || edge(bx, by, bz - 1) || edge(bx, by, bz + 1)) {
                    surface.add(index);
                }
            }
            decimated = surface.size() > MAX_POINTS;
            int count = Math.min(surface.size(), MAX_POINTS);
            List<Point> points = new ArrayList<>(count);
            int longest = Math.max(sizeX, Math.max(sizeY, sizeZ));
            for (int i = 0; i < count; i++) {
                int index = surface.get((int) ((long) i * surface.size() / count));
                int bx = index / (binsY * binsZ);
                int by = index / binsZ % binsY;
                int bz = index % binsZ;
                points.add(new Point(axis(bx, binsX, sizeX, longest), axis(by, binsY, sizeY, longest),
                        axis(bz, binsZ, sizeZ, longest)));
            }
            return List.copyOf(points);
        }

        private boolean edge(int x, int y, int z) {
            return x < 0 || y < 0 || z < 0 || x >= binsX || y >= binsY || z >= binsZ
                    || !occupied.get((x * binsY + y) * binsZ + z);
        }

        private static float axis(int bin, int total, int axisSize, int longest) {
            return ((2.0f * bin + 1.0f) / total - 1.0f) * axisSize / longest;
        }
    }
}
