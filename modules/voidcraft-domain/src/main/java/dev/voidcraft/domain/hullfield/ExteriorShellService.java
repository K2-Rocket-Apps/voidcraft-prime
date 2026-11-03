package dev.voidcraft.domain.hullfield;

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
 * <p><b>Large hulls.</b> Above {@link #MAX_FLOOD_CELLS} padded cells (the shared capital-hull bound) the flood is
 * skipped and every block counts as exterior ({@link ExteriorShell#coarse()}): an overestimate of what is covered,
 * never an unbounded walk. No hull this issue fits comes near it.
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

    /** Above this many padded cells the flood is skipped (the same bound as {@code CapitalHullBound.CELLS}). */
    public static final long MAX_FLOOD_CELLS = 2_000_000L;

    private static final int[][] FACES = {
        {1, 0, 0}, {-1, 0, 0}, {0, 1, 0}, {0, -1, 0}, {0, 0, 1}, {0, 0, -1},
    };

    private final ShipDirectory directory;
    private final ShipBlockPort blocks;
    private final Map<ShipKey, Hull> hulls = new LinkedHashMap<>();
    private int roundRobin;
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

        void accept(BlockSection section) {
            if (section.isEmpty()) {
                return;
            }
            List<BlockSection.Entry> palette = section.palette();
            boolean[] solid = new boolean[palette.size()];
            boolean[] field = new boolean[palette.size()];
            for (int i = 0; i < palette.size(); i++) {
                BlockSection.Entry entry = palette.get(i);
                solid[i] = !entry.isAir() && entry.solid();
                field[i] = HullFieldTypes.BREACH_FIELD_BLOCK.equals(entry.type());
            }
            BlockCell min = section.min();
            for (int dx = 0; dx < BlockSection.EDGE; dx++) {
                int x = min.x() + dx;
                if (x < extent.min().x() || x > extent.max().x()) {
                    continue;
                }
                for (int dy = 0; dy < BlockSection.EDGE; dy++) {
                    int y = min.y() + dy;
                    if (y < extent.min().y() || y > extent.max().y()) {
                        continue;
                    }
                    for (int dz = 0; dz < BlockSection.EDGE; dz++) {
                        int z = min.z() + dz;
                        if (z < extent.min().z() || z > extent.max().z()) {
                            continue;
                        }
                        int palette0 = section.paletteIndex(dx, dy, dz);
                        if (!solid[palette0] && !field[palette0]) {
                            continue;
                        }
                        int index = flood ? padded(x, y, z) : extentIndex(x, y, z);
                        occupied.set(index);
                        if (field[palette0]) {
                            fields.set(index);
                        }
                    }
                }
            }
        }

        int extentIndex(int x, int y, int z) {
            int sy0 = py - 2;
            int sz0 = pz - 2;
            return ((x - extent.min().x()) * sy0 + (y - extent.min().y())) * sz0 + (z - extent.min().z());
        }

        /** Air the flood did not reach: enclosed rooms, in extent (unpadded) indices; filled by {@link #exterior}. */
        final BitSet interior = new BitSet();

        /** The exterior bitset, in extent (unpadded) indices. */
        BitSet exterior() {
            int ex = px - 2;
            int ey = py - 2;
            int ez = pz - 2;
            BitSet exterior = new BitSet(ex * ey * ez);
            interior.clear();
            if (!flood) {
                for (int i = occupied.nextSetBit(0); i >= 0; i = occupied.nextSetBit(i + 1)) {
                    if (!fields.get(i)) {
                        exterior.set(i);
                    }
                }
                return exterior;
            }
            BitSet outside = new BitSet(px * py * pz);
            int[] queue = new int[Math.max(16, px * py * pz)];
            int head = 0;
            int tail = 0;
            // Seed every padding cell: the padding is outside by construction.
            for (int x = 0; x < px; x++) {
                for (int y = 0; y < py; y++) {
                    for (int z = 0; z < pz; z++) {
                        if (x == 0 || y == 0 || z == 0 || x == px - 1 || y == py - 1 || z == pz - 1) {
                            int index = (x * py + y) * pz + z;
                            outside.set(index);
                            queue[tail++] = index;
                        }
                    }
                }
            }
            while (head < tail) {
                int index = queue[head++];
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
                        queue[tail++] = next;
                    }
                }
            }
            for (int index = occupied.nextSetBit(0); index >= 0; index = occupied.nextSetBit(index + 1)) {
                if (fields.get(index)) {
                    continue;
                }
                int z = index % pz;
                int rest = index / pz;
                int y = rest % py;
                int x = rest / py;
                boolean touches = false;
                for (int[] face : FACES) {
                    int next = ((x + face[0]) * py + (y + face[1])) * pz + (z + face[2]);
                    if (outside.get(next)) {
                        touches = true;
                        break;
                    }
                }
                if (touches) {
                    exterior.set(((x - 1) * ey + (y - 1)) * ez + (z - 1));
                }
            }
            for (int x = 1; x < px - 1; x++) {
                for (int y = 1; y < py - 1; y++) {
                    for (int z = 1; z < pz - 1; z++) {
                        int index = (x * py + y) * pz + z;
                        if (!outside.get(index) && !occupied.get(index)) {
                            interior.set(((x - 1) * ey + (y - 1)) * ez + (z - 1));
                        }
                    }
                }
            }
            return exterior;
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
        if (scan.done()) {
            hull.generation++;
            BitSet exterior = scan.exterior();
            hull.shell = new ExteriorShell(hull.generation, scan.started, now.tick(), scan.extent, exterior,
                    scan.interior, !scan.flood);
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
