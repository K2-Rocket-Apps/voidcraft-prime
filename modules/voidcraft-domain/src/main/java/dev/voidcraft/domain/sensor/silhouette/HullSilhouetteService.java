package dev.voidcraft.domain.sensor.silhouette;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Every hull's exterior shell, built only for hulls somebody is asking about (ADR-0134).
 *
 * <p><b>Demand-driven.</b> A hull is scanned only after {@link #demand} names it, which the silhouette replication
 * does for the few contacts it would send one for; a hull nobody looks at costs nothing. A hull nobody has demanded for
 * {@link #FORGET_TICKS} is forgotten, and at most {@link #MAX_SHIPS} are held at once (a demand beyond that is not
 * scanned until one is forgotten).
 *
 * <p><b>Bounded and fair.</b> A scan reads the hull's sections through {@link ShipBlockPort#readSection} on the server
 * thread, at most {@link #SECTIONS_PER_TICK} a tick across every hull, shared out evenly among the hulls being scanned
 * (and where the last tick left off), so one huge or constantly changing hull cannot starve the others. Each section
 * is folded at once into a 32-cell and a 16-cell occupancy, so a scan holds two small bitsets and never a copy of the
 * hull; the flood fill that makes a shell runs over at most 34³ cells. A scan that cannot read a section (the hull is
 * unloading or was replaced) is abandoned and tried again later.
 *
 * <p><b>When a shell is from.</b> Every finished scan is kept with the tick it started and the tick it finished, the
 * last {@link #HISTORY} of them, so the replication can send an observer only a shell as it stood when that observer
 * last saw the hull (ADR-0031 D3), and only one scanned since that observer started looking. A hull is rescanned when
 * a structure change or a {@linkplain #demand demand for a fresh shell} says so, but no sooner than
 * {@link #REFRESH_TICKS} after its last scan finished, nor sooner than twice that scan's own length, so a hull that
 * keeps changing cannot keep the scanner busy. A hull replaced by a new incarnation (a new epoch) starts again empty.
 */
@CalledOn(ThreadRole.GAME)
public final class HullSilhouetteService implements ShipStructureListener {

    /** Sections read a tick, across every hull. A count, not a time: the cost of one read is not yet measured. */
    public static final int SECTIONS_PER_TICK = 24;
    /** The least time between two scans of one hull: two seconds. */
    public static final int REFRESH_TICKS = 40;
    /** How long a hull nobody asks about is kept: thirty seconds. */
    public static final int FORGET_TICKS = 600;
    /** The most hulls held at once. */
    public static final int MAX_SHIPS = 64;
    /** How many finished scans of one hull are kept. */
    public static final int HISTORY = 4;
    /** The coarse grid, sent at {@code BETTER}. */
    public static final int COARSE_RESOLUTION = 16;
    /** The fine grid, sent at {@code DEEP}. */
    public static final int FINE_RESOLUTION = 32;
    /** Single designated contact at DEEP, subject to the same send and byte caps. */
    public static final int TACTICAL_RESOLUTION = HullSilhouette.MAX_RESOLUTION;
    private static final int MAX_DETAIL_CELLS = 160_000;

    private final ShipDirectory directory;
    private final ShipBlockPort blocks;
    private final Map<ShipKey, Hull> hulls = new LinkedHashMap<>(16, 0.75f, true);
    private int roundRobin;
    private long scans;
    private long sectionsRead;

    /**
     * @param directory resolves a ship's key to its live handle
     * @param blocks reads its sections
     */
    public HullSilhouetteService(ShipDirectory directory, ShipBlockPort blocks) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
    }

    /**
     * The shell of one hull at both resolutions, from one scan.
     *
     * @param generation which scan of this hull, from 1
     * @param startedTick the tick the scan read its first section
     * @param finishedTick the tick it read its last
     * @param coarse the 16-cell shell
     * @param fine the 32-cell shell
     * @param extent the hull's block extent the grids were laid over, in its model space
     */
    public record Shells(long generation, long startedTick, long finishedTick, HullSilhouette coarse,
            HullSilhouette fine, BlockRegion extent, Optional<HullSilhouette> detail) {
        public Shells(long generation, long startedTick, long finishedTick, HullSilhouette coarse,
                HullSilhouette fine, BlockRegion extent) {
            this(generation, startedTick, finishedTick, coarse, fine, extent, Optional.empty());
        }


        public Shells {
            Objects.requireNonNull(coarse, "coarse");
            Objects.requireNonNull(fine, "fine");
            Objects.requireNonNull(extent, "extent");
        }

        /**
         * @param resolution {@link #COARSE_RESOLUTION} or {@link #FINE_RESOLUTION}
         * @return the side of one of that shell's cells, in model metres (ADR-0134: the extent's longest side over
         *     the resolution)
         */
        public double cellSize(int resolution) {
            int longest = Math.max(extent.max().x() - extent.min().x(),
                    Math.max(extent.max().y() - extent.min().y(), extent.max().z() - extent.min().z())) + 1;
            return longest / (double) at(resolution).resolution();
        }

        /**
         * @param resolution {@link #COARSE_RESOLUTION} or {@link #FINE_RESOLUTION}
         * @return the shell at that resolution
         */
        public HullSilhouette at(int resolution) {
            if (resolution == TACTICAL_RESOLUTION && detail.isPresent()) {
                return detail.orElseThrow();
            }
            return resolution >= FINE_RESOLUTION ? fine : coarse;
        }
    }

    private static final class Hull {
        long lastDemand;
        boolean detailed;
        long freshSince = Long.MIN_VALUE;
        boolean stale = true;
        long lastScanned = Long.MIN_VALUE / 2;
        long lastScanLength;
        ShipEpoch epoch;
        long generation;
        final Deque<Shells> history = new ArrayDeque<>(HISTORY);
        Scan scan;
    }

    // Bound the padded flood fill as well as the wire representation. No extra section reads.
    private static boolean eligible(BlockRegion extent) {
        int x = extent.max().x() - extent.min().x() + 1;
        int y = extent.max().y() - extent.min().y() + 1;
        int z = extent.max().z() - extent.min().z() + 1;
        double step = Math.max(x, Math.max(y, z)) / (double) TACTICAL_RESOLUTION;
        return Math.ceil(x / step) * Math.ceil(y / step) * Math.ceil(z / step) <= MAX_DETAIL_CELLS;
    }

    private static final class Scan {
        final ShipHandle handle;
        final long started;
        final BlockRegion extent;
        final HullOccupancy detail;
        final HullOccupancy fine;
        final HullOccupancy coarse;
        final int minX;
        final int minY;
        final int minZ;
        final int maxX;
        final int maxY;
        final int maxZ;
        int sx;
        int sy;
        int sz;
        boolean changedWhileScanning;

        Scan(ShipHandle handle, BlockRegion extent, long started, boolean detailed) {
            this.handle = handle;
            this.started = started;
            this.extent = extent;
            this.detail = detailed && eligible(extent) ? new HullOccupancy(extent, TACTICAL_RESOLUTION) : null;
            this.fine = new HullOccupancy(extent, FINE_RESOLUTION);
            this.coarse = new HullOccupancy(extent, COARSE_RESOLUTION);
            this.minX = Math.floorDiv(extent.min().x(), BlockSection.EDGE);
            this.minY = Math.floorDiv(extent.min().y(), BlockSection.EDGE);
            this.minZ = Math.floorDiv(extent.min().z(), BlockSection.EDGE);
            this.maxX = Math.floorDiv(extent.max().x(), BlockSection.EDGE);
            this.maxY = Math.floorDiv(extent.max().y(), BlockSection.EDGE);
            this.maxZ = Math.floorDiv(extent.max().z(), BlockSection.EDGE);
            this.sx = minX;
            this.sy = minY;
            this.sz = minZ;
        }

        boolean done() {
            return sx > maxX;
        }

        void advance() {
            if (++sz > maxZ) {
                sz = minZ;
                if (++sy > maxY) {
                    sy = minY;
                    sx++;
                }
            }
        }
    }

    /**
     * Somebody wants this hull's shell: keep it, and build it if it is missing or stale.
     *
     * @param ship the hull
     * @param now this tick
     */
    public void demand(ShipKey ship, TickStamp now) {
        demand(ship, Long.MIN_VALUE, now);
    }

    /**
     * Somebody wants a shell of this hull scanned no earlier than a given tick: the replication asks for one scanned
     * since its observer started looking, so when a shell arrives says nothing about who looked before.
     *
     * @param ship the hull
     * @param since the earliest tick the wanted scan may have started
     * @param now this tick
     */
    public void demand(ShipKey ship, long since, TickStamp now) {
        demand(ship, since, now, false);
    }

    /** Request a finer exterior from the same observations, without bypassing the normal refresh budget. */
    public void demand(ShipKey ship, long since, TickStamp now, boolean detailed) {
        Objects.requireNonNull(ship, "ship");
        Hull hull = hulls.get(ship);
        if (hull == null) {
            if (hulls.size() >= MAX_SHIPS && !evictOne(now)) {
                return;
            }
            hull = new Hull();
            hulls.put(ship, hull);
        }
        if (detailed && !hull.detailed) {
            hull.detailed = true;
            hull.stale = true;
        }
        hull.lastDemand = now.tick();
        if (since > hull.freshSince) {
            hull.freshSince = since;
        }
        Shells latest = hull.history.peekLast();
        if (latest == null || latest.startedTick() < hull.freshSince) {
            hull.stale = true;
        }
    }

    private boolean evictOne(TickStamp now) {
        // Access order: the first entry is the one asked about least recently.
        Iterator<Map.Entry<ShipKey, Hull>> it = hulls.entrySet().iterator();
        if (!it.hasNext()) {
            return false;
        }
        Map.Entry<ShipKey, Hull> eldest = it.next();
        if (now.tick() - eldest.getValue().lastDemand < REFRESH_TICKS) {
            return false;
        }
        it.remove();
        return true;
    }

    /**
     * @param ship a hull
     * @return its latest finished shells, if a scan of its current incarnation has finished
     */
    public Optional<Shells> shells(ShipKey ship) {
        Hull hull = hulls.get(Objects.requireNonNull(ship, "ship"));
        return hull == null ? Optional.empty() : Optional.ofNullable(hull.history.peekLast());
    }

    /**
     * The newest shells of a hull that were scanned wholly inside a window: started no earlier than {@code from} and
     * finished no later than {@code to}.
     *
     * @param ship a hull
     * @param from the earliest start
     * @param to the latest finish
     * @return those shells, if any kept scan fits
     */
    public Optional<Shells> shells(ShipKey ship, long from, long to) {
        Hull hull = hulls.get(Objects.requireNonNull(ship, "ship"));
        if (hull == null) {
            return Optional.empty();
        }
        Iterator<Shells> newestFirst = hull.history.descendingIterator();
        while (newestFirst.hasNext()) {
            Shells shells = newestFirst.next();
            if (shells.startedTick() >= from && shells.finishedTick() <= to) {
                return Optional.of(shells);
            }
        }
        return Optional.empty();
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
            long wait = Math.max(REFRESH_TICKS, 2 * hull.lastScanLength);
            if (hull.scan != null || (hull.stale && now.tick() - hull.lastScanned >= wait)) {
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
            budget -= allowance - advance(entry.getKey(), entry.getValue(), allowance, now);
        }
    }

    /** @return the part of {@code allowance} left unspent */
    private int advance(ShipKey ship, Hull hull, int allowance, TickStamp now) {
        int budget = allowance;
        if (hull.scan == null) {
            ShipResult<ShipHandle> handle = directory.resolve(ship);
            if (!handle.isAvailable()) {
                return budget;
            }
            ShipEpoch epoch = handle.orElseThrow().epoch();
            if (hull.epoch != null && !hull.epoch.equals(epoch)) {
                // A new incarnation of the ship: nothing scanned of the old one describes it.
                hull.history.clear();
            }
            hull.epoch = epoch;
            ShipResult<BlockRegion> extent = blocks.extentOf(handle.orElseThrow());
            if (!extent.isAvailable() || !blocks.supportsSectionReads()) {
                hull.lastScanned = now.tick();
                return budget;
            }
            hull.scan = new Scan(handle.orElseThrow(), extent.orElseThrow(), now.tick(), hull.detailed);
            hull.stale = false;
        }
        Scan scan = hull.scan;
        while (budget > 0 && !scan.done()) {
            ShipResult<BlockSection> section = blocks.readSection(scan.handle, scan.sx, scan.sy, scan.sz);
            budget--;
            sectionsRead++;
            if (!section.isAvailable()) {
                // The hull is unloading or was replaced: give up this scan, and try again after the refresh.
                hull.scan = null;
                hull.stale = true;
                hull.lastScanned = now.tick();
                return budget;
            }
            if (scan.detail != null) {
                scan.detail.accept(section.orElseThrow());
            }
            scan.fine.accept(section.orElseThrow());
            scan.coarse.accept(section.orElseThrow());
            scan.advance();
        }
        if (scan.done()) {
            hull.generation++;
            if (hull.history.size() >= HISTORY) {
                hull.history.removeFirst();
            }
            hull.history.addLast(new Shells(hull.generation, scan.started, now.tick(), scan.coarse.shell(),
                    scan.fine.shell(), scan.extent, Optional.ofNullable(scan.detail).map(HullOccupancy::shell)));
            hull.lastScanned = now.tick();
            hull.lastScanLength = now.tick() - scan.started + 1;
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
