package dev.voidcraft.domain.hullfield;

import dev.voidcraft.domain.surface.IntQueue;
import dev.voidcraft.domain.surface.SectionMasks;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Every fitted hull's exterior, at block resolution, built only for hulls that carry a hull field emitter
 * (ADR-0148 D2), in the bounded, demand-driven idiom of {@code HullSilhouetteService} (ADR-0134).
 *
 * <p><b>Demand-driven.</b> {@code HullFieldSystem} calls {@link #demand} each tick for every ship with an emitter;
 * a hull nobody has demanded for {@link #FORGET_TICKS} is forgotten.
 *
 * <p><b>Bounded.</b> A scan reads the hull's sections through {@link ShipBlockPort#readSection} on the server
 * thread, at most {@link #SECTIONS_PER_TICK} a tick across every hull, shared evenly. It folds each section into one
 * occupancy bitset over the hull's extent padded by a cell; the flood fill that finds outside air runs once, when the
 * last section has been read. A hull is rescanned after a structure change, no sooner than {@link #REFRESH_TICKS}
 * after its last scan finished. A settled hull costs nothing.
 *
 * <p><b>The flood is bounded too</b> (Issue #600). Once the last section is read, seeding the padding, the flood that
 * finds outside air, picking out the exterior cells and marking enclosed air all advance at most
 * {@link #FLOOD_CELLS_PER_TICK} cells a tick across every hull, so a capital hull's exterior is found exactly over a
 * few ticks rather than in one long one. Until it finishes, the hull keeps its previous shell.
 *
 * <p><b>Large hulls.</b> Up to {@link #MAX_FLOOD_CELLS} padded cells (the same bound the client builds its drawn skin
 * to) the exterior is exact. Above it the flood is skipped and every block counts as exterior
 * ({@link ExteriorShell#coarse()}): an overestimate of what is covered, never an unbounded walk. That copy is itself
 * spread over ticks within {@link #FLOOD_CELLS_PER_TICK}, as the flood is (Issue #661: it used to take one tick, 88 ms
 * on the Cosco). It used to be
 * 2,000,000 cells, under a Tempest-class hull (3.1 million), so hers counted her corridors, floors and machinery as
 * polarized hull while her crew saw (and were meant to see) only her outside lit.
 */
@CalledOn(ThreadRole.GAME)
public final class ExteriorShellService implements ShipStructureListener {

    /** Sections read a tick, across every hull. */
    public static final int SECTIONS_PER_TICK = 32;

    /** The least time between two scans of one hull: two seconds. */
    public static final int REFRESH_TICKS = 40;

    /** How long a hull nobody asks about is kept: thirty seconds. */
    public static final int FORGET_TICKS = 600;

    /** The most hulls held at once. */
    public static final int MAX_SHIPS = 64;

    /** Above this many padded cells the flood is skipped: the client's drawn skin is built to the same bound. */
    public static final long MAX_FLOOD_CELLS = 8_000_000L;

    /** Cells the flood and the shell's classification advance a tick, across every hull. */
    public static final int FLOOD_CELLS_PER_TICK = 262_144;

    private static final int[][] FACES = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1},
    };

    private final ShipDirectory directory;
    private final ShipBlockPort blocks;
    private final Map<ShipKey, Hull> hulls = new LinkedHashMap<>();
    private int roundRobin;
    /** Cells the flood may still visit this tick, across every hull. */
    private int cellBudget;
    private long scans;
    private long sectionsRead;

    private static final class Hull {
        final ShipKey key;
        long lastDemand;
        boolean stale = true;
        long lastScanned = Long.MIN_VALUE / 2;
        ShipEpoch epoch;
        long generation;
        ExteriorShell shell;
        Scan scan;

        Hull(ShipKey key) {
            this.key = key;
        }
    }

    private static final class Scan {
        final ShipHandle handle;
        final long started;
        final BlockRegion extent;
        final int px;
        final int py;
        final int pz;
        final boolean flood;
        final BitSet occupied;
        final BitSet fields;
        final int minSx;
        final int minSy;
        final int minSz;
        final int maxSx;
        final int maxSy;
        final int maxSz;
        int sx;
        int sy;
        int sz;
        boolean changedWhileScanning;

        Scan(ShipHandle handle, BlockRegion extent, long started) {
            this.handle = handle;
            this.started = started;
            this.extent = extent;
            this.px = extent.max().x() - extent.min().x() + 3;
            this.py = extent.max().y() - extent.min().y() + 3;
            this.pz = extent.max().z() - extent.min().z() + 3;
            long padded = (long) px * py * pz;
            this.flood = padded <= MAX_FLOOD_CELLS;
            int bits = (int) Math.min(Integer.MAX_VALUE - 8, flood ? padded
                    : (long) (px - 2) * (py - 2) * (pz - 2));
            this.occupied = new BitSet(bits);
            this.fields = new BitSet();
            this.minSx = Math.floorDiv(extent.min().x(), BlockSection.EDGE);
            this.minSy = Math.floorDiv(extent.min().y(), BlockSection.EDGE);
            this.minSz = Math.floorDiv(extent.min().z(), BlockSection.EDGE);
            this.maxSx = Math.floorDiv(extent.max().x(), BlockSection.EDGE);
            this.maxSy = Math.floorDiv(extent.max().y(), BlockSection.EDGE);
            this.maxSz = Math.floorDiv(extent.max().z(), BlockSection.EDGE);
            this.sx = minSx;
            this.sy = minSy;
            this.sz = minSz;
        }

        boolean done() {
            return sx > maxSx;
        }

        void advance() {
            if (++sz > maxSz) {
                sz = minSz;
                if (++sy > maxSy) {
                    sy = minSy;
                    sx++;
                }
            }
        }

        /** Padded index: the extent sits one cell in from every side. */
        int padded(int x, int y, int z) {
            return ((x - extent.min().x() + 1) * py + (y - extent.min().y() + 1)) * pz + (z - extent.min().z() + 1);
        }

        /** Folds one section in through the shared {@link SectionMasks} fold (Issue #661): solid and field cells. */
        void accept(BlockSection section) {
            long[] solid = SectionMasks.occupied(section);
            long[] field = SectionMasks.ofType(section, HullFieldTypes.BREACH_FIELD_BLOCK);
            if (solid == null && field == null) {
                return;
            }
            // A cell is hull when it is solid or a breach field, whatever the port says of the field's solidity.
            long[] hull = solid == null ? field.clone() : solid.clone();
            if (field != null && solid != null) {
                for (int word = 0; word < SectionMasks.WORDS; word++) {
                    hull[word] |= field[word];
                }
            }
            BlockCell min = section.min();
            for (int word = 0; word < SectionMasks.WORDS; word++) {
                for (long bits = hull[word]; bits != 0; bits &= bits - 1) {
                    int cell = word * Long.SIZE + Long.numberOfTrailingZeros(bits);
                    int x = min.x() + (cell >>> 8);
                    int y = min.y() + ((cell >>> 4) & 15);
                    int z = min.z() + (cell & 15);
                    if (x < extent.min().x() || x > extent.max().x() || y < extent.min().y()
                            || y > extent.max().y() || z < extent.min().z() || z > extent.max().z()) {
                        continue;
                    }
                    int index = flood ? padded(x, y, z) : extentIndex(x, y, z);
                    occupied.set(index);
                    if (SectionMasks.get(field, cell)) {
                        fields.set(index);
                    }
                }
            }
        }

        int extentIndex(int x, int y, int z) {
            int sy0 = py - 2;
            int sz0 = pz - 2;
            return ((x - extent.min().x()) * sy0 + (y - extent.min().y())) * sz0 + (z - extent.min().z());
        }

        /** Air the flood did not reach: enclosed rooms, in extent (unpadded) indices; filled by {@link #compute}. */
        final BitSet interior = new BitSet();

        /** The exterior cells, in extent (unpadded) indices; filled by {@link #compute}. */
        BitSet exterior;

        /** How far the classification has got once every section is read. */
        private int stage;
        private BitSet outside;
        private IntQueue queue;
        private int seedX;
        private int cursor;

        private static final int SEED = 0;
        private static final int FLOOD = 1;
        private static final int EXTERIOR = 2;
        private static final int INTERIOR = 3;
        private static final int DONE = 4;
        private static final int COARSE = 5;
        private static final int COUNT = 6;

        /**
         * Advances the classification of a fully read hull: seeding the padding, flooding outside air, picking out the
         * exterior cells, marking enclosed air. Each cell visited costs one of the budget.
         *
         * @param budget cells it may visit
         * @return the budget left; {@link #computed()} says whether it finished
         */
        int compute(int budget) {
            int ex = px - 2;
            int ey = py - 2;
            int ez = pz - 2;
            if (exterior == null) {
                exterior = new BitSet(ex * ey * ez);
                interior.clear();
                if (!flood) {
                    stage = COARSE;
                    cursor = occupied.nextSetBit(0);
                } else {
                    outside = new BitSet(px * py * pz);
                    queue = new IntQueue();
                    stage = SEED;
                }
            }
            if (stage == COARSE) {
                // Every block counts as exterior, copied a budget at a time like the exact flood: a capital hull's
                // million occupied cells used to be copied in one tick (88 ms on the Cosco, Issue #661).
                while (budget > 0 && cursor >= 0) {
                    int index = cursor;
                    cursor = occupied.nextSetBit(index + 1);
                    budget--;
                    if (!fields.get(index)) {
                        exterior.set(index);
                    }
                }
                if (cursor >= 0) {
                    return budget;
                }
                startCounting();
            }
            if (stage == SEED) {
                // Every padding cell is outside by construction: a whole end slice, or the rim of a middle one.
                while (seedX < px && budget > 0) {
                    int x = seedX++;
                    boolean end = x == 0 || x == px - 1;
                    for (int y = 0; y < py; y++) {
                        boolean edge = end || y == 0 || y == py - 1;
                        for (int z = 0; z < pz; z += edge ? 1 : pz - 1) {
                            int index = (x * py + y) * pz + z;
                            outside.set(index);
                            queue.add(index);
                            budget--;
                            if (pz == 1) {
                                break;
                            }
                        }
                    }
                }
                if (seedX < px) {
                    return budget;
                }
                stage = FLOOD;
            }
            if (stage == FLOOD) {
                while (budget > 0 && !queue.isEmpty()) {
                    int index = queue.poll();
                    budget--;
                    int z = index % pz;
                    int rest = index / pz;
                    int y = rest % py;
                    int x = rest / py;
                    for (int[] face : FACES) {
                        int nx = x + face[0];
                        int ny = y + face[1];
                        int nz = z + face[2];
                        if (nx < 0 || ny < 0 || nz < 0 || nx >= px || ny >= py || nz >= pz) {
                            continue;
                        }
                        int next = (nx * py + ny) * pz + nz;
                        if (!outside.get(next) && !occupied.get(next)) {
                            outside.set(next);
                            queue.add(next);
                        }
                    }
                }
                if (!queue.isEmpty()) {
                    return budget;
                }
                queue = null;
                stage = EXTERIOR;
                cursor = occupied.nextSetBit(0);
            }
            if (stage == EXTERIOR) {
                while (budget > 0 && cursor >= 0) {
                    int index = cursor;
                    cursor = occupied.nextSetBit(index + 1);
                    budget--;
                    if (fields.get(index)) {
                        continue;
                    }
                    int z = index % pz;
                    int rest = index / pz;
                    int y = rest % py;
                    int x = rest / py;
                    for (int[] face : FACES) {
                        int next = ((x + face[0]) * py + (y + face[1])) * pz + (z + face[2]);
                        if (outside.get(next)) {
                            exterior.set(((x - 1) * ey + (y - 1)) * ez + (z - 1));
                            break;
                        }
                    }
                }
                if (cursor >= 0) {
                    return budget;
                }
                stage = INTERIOR;
                cursor = 0;
            }
            if (stage == INTERIOR) {
                // One extent row (an x, y column along z) at a time; a row costs the cells in it the flood did not
                // reach, found with nextClearBit, plus one.
                int rows = ex * ey;
                while (budget > 0 && cursor < rows) {
                    int row = cursor++;
                    int x = row / ey + 1;
                    int y = row % ey + 1;
                    int start = (x * py + y) * pz + 1;
                    int end = start + ez;
                    budget--;
                    for (int i = outside.nextClearBit(start); i < end; i = outside.nextClearBit(i + 1)) {
                        budget--;
                        if (!occupied.get(i)) {
                            interior.set(((x - 1) * ey + (y - 1)) * ez + (i - start));
                        }
                    }
                }
                if (cursor < rows) {
                    return budget;
                }
                outside = null;
                startCounting();
            }
            if (stage == COUNT) {
                // Each exterior cell's section, a budget at a time: the counts the shell would otherwise make in one
                // go when it is built.
                while (budget > 0 && cursor >= 0) {
                    int index = cursor;
                    cursor = exterior.nextSetBit(index + 1);
                    budget--;
                    int z = index % ez;
                    int rest = index / ez;
                    BlockCell cell = new BlockCell(extent.min().x() + rest / ey, extent.min().y() + rest % ey,
                            extent.min().z() + z);
                    counts.merge(ExteriorShell.sectionOf(geometry, cell), 1, Integer::sum);
                }
                if (cursor >= 0) {
                    return budget;
                }
                stage = DONE;
            }
            return budget;
        }

        private void startCounting() {
            geometry = ExteriorShell.geometryOf(extent);
            counts = new java.util.EnumMap<>(dev.voidcraft.model.shield.ShieldRegion.class);
            for (dev.voidcraft.model.shield.ShieldRegion region : dev.voidcraft.model.shield.ShieldRegion.values()) {
                counts.put(region, 0);
            }
            cursor = exterior.nextSetBit(0);
            stage = COUNT;
        }

        /** The field geometry and per-section counts, filled by the {@code COUNT} stage. */
        dev.voidcraft.model.shield.ShieldFieldGeometry geometry;
        Map<dev.voidcraft.model.shield.ShieldRegion, Integer> counts;

        /** @return whether {@link #compute} has finished */
        boolean computed() {
            return exterior != null && stage == DONE;
        }
    }

    /**
     * @param directory resolves a ship's key to its live handle
     * @param blocks reads its sections
     */
    public ExteriorShellService(ShipDirectory directory, ShipBlockPort blocks) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
    }

    /**
     * Somebody needs this hull's exterior: keep it, and build it if it is missing or stale.
     *
     * @param ship the hull
     * @param now this tick
     */
    public void demand(ShipKey ship, TickStamp now) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(now, "now");
        Hull hull = hulls.get(ship);
        if (hull == null) {
            if (hulls.size() >= MAX_SHIPS) {
                return;
            }
            hull = new Hull(ship);
            hulls.put(ship, hull);
        }
        hull.lastDemand = now.tick();
    }

    /**
     * @param ship a hull
     * @return its latest finished exterior, if one of its current incarnation has finished
     */
    public Optional<ExteriorShell> shell(ShipKey ship) {
        Hull hull = hulls.get(Objects.requireNonNull(ship, "ship"));
        return hull == null ? Optional.empty() : Optional.ofNullable(hull.shell);
    }

    /**
     * Whether a hull's exterior is being rebuilt or is due to be.
     *
     * @param ship a hull
     * @return true while a scan is running or the shell is stale
     */
    public boolean scanning(ShipKey ship) {
        Hull hull = hulls.get(Objects.requireNonNull(ship, "ship"));
        return hull != null && (hull.scan != null || hull.stale);
    }

    /**
     * Forgets a hull at once (it retired).
     *
     * @param ship the hull
     */
    public void forget(ShipKey ship) {
        hulls.remove(Objects.requireNonNull(ship, "ship"));
    }

    @Override
    public void onStructureChanged(ShipStructureChange change) {
        Hull hull = hulls.get(change.ship().ship());
        if (hull == null) {
            return;
        }
        hull.stale = true;
        if (hull.scan != null) {
            hull.scan.changedWhileScanning = true;
        }
    }

    /**
     * Forgets hulls nobody asks about and advances the scans that are due, sharing this tick's section budget.
     *
     * @param now this tick
     */
    public void tick(TickStamp now) {
        Objects.requireNonNull(now, "now");
        hulls.values().removeIf(hull -> now.tick() - hull.lastDemand > FORGET_TICKS);
        List<Map.Entry<ShipKey, Hull>> due = new ArrayList<>();
        for (Map.Entry<ShipKey, Hull> entry : hulls.entrySet()) {
            Hull hull = entry.getValue();
            if (hull.scan != null || (hull.stale && now.tick() - hull.lastScanned >= REFRESH_TICKS)) {
                due.add(entry);
            }
        }
        if (due.isEmpty()) {
            return;
        }
        int budget = SECTIONS_PER_TICK;
        cellBudget = FLOOD_CELLS_PER_TICK;
        int share = Math.max(1, SECTIONS_PER_TICK / due.size());
        int start = Math.floorMod(roundRobin++, due.size());
        for (int i = 0; i < due.size() && budget > 0; i++) {
            Map.Entry<ShipKey, Hull> entry = due.get((start + i) % due.size());
            int allowance = Math.min(budget, share);
            budget -= allowance - advance(entry.getValue(), allowance, now);
        }
    }

    private int advance(Hull hull, int allowance, TickStamp now) {
        int budget = allowance;
        if (hull.scan == null) {
            ShipResult<ShipHandle> handle = directory.resolve(hull.key);
            if (!handle.isAvailable()) {
                return budget;
            }
            ShipEpoch epoch = handle.orElseThrow().epoch();
            if (hull.epoch != null && !hull.epoch.equals(epoch)) {
                hull.shell = null;
            }
            hull.epoch = epoch;
            ShipResult<BlockRegion> extent = blocks.extentOf(handle.orElseThrow());
            if (!extent.isAvailable() || !blocks.supportsSectionReads()) {
                hull.lastScanned = now.tick();
                return budget;
            }
            hull.scan = new Scan(handle.orElseThrow(), extent.orElseThrow(), now.tick());
            hull.stale = false;
        }
        Scan scan = hull.scan;
        while (budget > 0 && !scan.done()) {
            ShipResult<BlockSection> section = blocks.readSection(scan.handle, scan.sx, scan.sy, scan.sz);
            budget--;
            sectionsRead++;
            if (!section.isAvailable()) {
                hull.scan = null;
                hull.stale = true;
                hull.lastScanned = now.tick();
                return budget;
            }
            scan.accept(section.orElseThrow());
            scan.advance();
        }
        if (scan.done() && cellBudget > 0) {
            cellBudget = scan.compute(cellBudget);
        }
        if (scan.done() && scan.computed()) {
            hull.generation++;
            BitSet exterior = scan.exterior;
            hull.shell = new ExteriorShell(hull.generation, scan.started, now.tick(), scan.extent, exterior,
                    scan.interior, !scan.flood, scan.counts);
            hull.lastScanned = now.tick();
            hull.stale = hull.stale || scan.changedWhileScanning;
            hull.scan = null;
            scans++;
        }
        return budget;
    }

    /** @return hulls held now */
    public int held() {
        return hulls.size();
    }

    /** @return scans finished since the server started */
    public long scans() {
        return scans;
    }

    /** @return sections read since the server started */
    public long sectionsRead() {
        return sectionsRead;
    }
}
