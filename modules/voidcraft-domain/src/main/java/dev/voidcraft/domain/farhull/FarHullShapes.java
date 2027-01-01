package dev.voidcraft.domain.farhull;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.farhull.FarHullLevel;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Every far hull's outer surface, built only for hulls somebody can see from far away (Issue #999).
 *
 * <p>The silhouette scanner's discipline (ADR-0134), applied to a coarse colour grid: a hull is scanned only after
 * {@link #demand} names it; sections are read through {@link ShipBlockPort#readSection}, which refuses rather than
 * loads, at most {@link #SECTIONS_PER_TICK} a tick shared fairly among at most {@link #MAX_SCANS} hulls; a section that
 * is not resident abandons the scan, which is tried again later; nothing here takes a ticket or keeps a chunk.
 * The finished grid is handed whole to {@code mesher}, which seals and meshes it and which no game-thread code touches
 * again, and the result is taken back on the game thread in {@link #tick}, fenced by the hull's epoch.
 *
 * <p>Structure events (an authoritative damage commit publishes one, or its coordinator does after it commits) mark a
 * hull stale; it is rescanned no sooner than {@link #REFRESH_TICKS} after the last scan and twice that scan's length,
 * so a hull under fire cannot keep the scanner busy. Every finished shape gets the next revision.
 */
@CalledOn(ThreadRole.GAME)
public final class FarHullShapes implements ShipStructureListener {

    /** Sections read a tick, across every hull. */
    public static final int SECTIONS_PER_TICK = 32;
    /** Hulls scanned at once. */
    public static final int MAX_SCANS = 2;
    /** The least time between two scans of one hull: five seconds. */
    public static final int REFRESH_TICKS = 100;
    /** How long a hull nobody can see is kept: a minute. */
    public static final int FORGET_TICKS = 1_200;
    /** The most hulls held at once. */
    public static final int MAX_SHIPS = 256;

    /**
     * One finished outer surface of one incarnation.
     *
     * @param revision 1 and up, the same for every level
     * @param levels finest first; never empty
     * @param stealthed whether she was hidden by her stealth field when it was made (kept for a dormant hull)
     */
    public record Shape(ShipKey ship, ShipEpoch epoch, int revision, List<FarHullLevel> levels, boolean stealthed) {

        public Shape {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(epoch, "epoch");
            levels = List.copyOf(levels);
            if (levels.isEmpty() || revision < 1) {
                throw new IllegalArgumentException("a shape has a revision and at least one level");
            }
        }

        /** @return the level, or the nearest held one, coarser first */
        public FarHullLevel level(int wanted) {
            FarHullLevel coarser = null;
            FarHullLevel finer = null;
            for (FarHullLevel level : levels) {
                if (level.level() == wanted) {
                    return level;
                }
                if (level.level() > wanted && (coarser == null || level.level() < coarser.level())) {
                    coarser = level;
                }
                if (level.level() < wanted && (finer == null || level.level() > finer.level())) {
                    finer = level;
                }
            }
            return coarser != null ? coarser : finer;
        }

        /** @return the quads of every level */
        public long quads() {
            return levels.stream().mapToLong(FarHullLevel::quadCount).sum();
        }
    }

    private static final class Hull {
        long lastDemand;
        boolean stale = true;
        long lastScanned = Long.MIN_VALUE / 2;
        long lastScanLength;
        ShipEpoch epoch;
        int revision;
        Shape shape;
        Scan scan;
        boolean meshing;
        boolean stealthed;
    }

    private static final class Scan {
        final ShipHandle handle;
        final long started;
        final FarHullGrid grid;
        final int minX;
        final int minY;
        final int minZ;
        final int maxX;
        final int maxY;
        final int maxZ;
        int sx;
        int sy;
        int sz;
        boolean changed;

        Scan(ShipHandle handle, BlockRegion extent, long started, FarHullPalette palette) {
            this.handle = handle;
            this.started = started;
            this.grid = new FarHullGrid(extent, palette);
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

    private record Done(ShipKey ship, ShipEpoch epoch, long started, List<FarHullLevel> levels, boolean changed,
            Throwable failure) { }

    private final ShipDirectory directory;
    private final ShipBlockPort blocks;
    private final FarHullPalette palette;
    private final Executor mesher;
    private final Function<FarHullGrid, FarHullGrid.Sealed> seal;
    private final Map<ShipKey, Hull> hulls = new LinkedHashMap<>(16, 0.75f, true);
    private final ConcurrentLinkedQueue<Done> done = new ConcurrentLinkedQueue<>();
    private Consumer<Shape> finished = shape -> { };
    private int roundRobin;
    private long scans;
    private long sectionsRead;
    private long abandoned;
    private long failures;

    /**
     * @param directory resolves a key to its live handle
     * @param blocks reads her sections
     * @param palette how each block looks
     * @param mesher where the mesher runs: one worker thread, or a direct executor in tests
     */
    public FarHullShapes(ShipDirectory directory, ShipBlockPort blocks, FarHullPalette palette, Executor mesher) {
        this(directory, blocks, palette, mesher, FarHullGrid::seal);
    }

    /** As the public one, with what seals a finished grid given: a test counts or breaks it. */
    FarHullShapes(ShipDirectory directory, ShipBlockPort blocks, FarHullPalette palette, Executor mesher,
            Function<FarHullGrid, FarHullGrid.Sealed> seal) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.palette = Objects.requireNonNull(palette, "palette");
        this.mesher = Objects.requireNonNull(mesher, "mesher");
        this.seal = Objects.requireNonNull(seal, "seal");
    }

    /** @param listener told on the game thread of every shape this service finishes (to save it for a dormant hull) */
    public void onFinished(Consumer<Shape> listener) {
        this.finished = Objects.requireNonNull(listener, "listener");
    }

    /**
     * Somebody can see this hull: keep her, and build her shape if it is missing or stale.
     *
     * @param ship the hull
     * @param stealthed whether her stealth field hides her from those not aboard, recorded with the next shape
     * @param tick this tick
     */
    public void demand(ShipKey ship, boolean stealthed, long tick) {
        hullFor(ship, stealthed, tick);
    }

    /**
     * Somebody can see this hull as she is now: as {@link #demand(ShipKey, boolean, long)}, and when what is held was
     * made of another incarnation, she is scanned again at once. A ship moved by her warp comes back as a new
     * incarnation (ADR-0002); a shape made of the old one says nothing of her now, and without this a hull scanned in
     * ordinary sight before her warp was never scanned again (the 30 Dec 2026 live test: nothing of a break-in sent).
     *
     * @param ship the hull
     * @param epoch her incarnation now
     * @param stealthed whether her stealth field hides her from those not aboard, recorded with the next shape
     * @param tick this tick
     */
    public void demand(ShipKey ship, ShipEpoch epoch, boolean stealthed, long tick) {
        Objects.requireNonNull(epoch, "epoch");
        Hull hull = hullFor(ship, stealthed, tick);
        if (hull != null && hull.epoch != null && !hull.epoch.equals(epoch)) {
            hull.scan = null; // a scan of the old incarnation reads nothing of her now
            hull.stale = true;
            hull.lastScanned = Long.MIN_VALUE / 2; // a new incarnation waits for no refresh
        }
    }

    private Hull hullFor(ShipKey ship, boolean stealthed, long tick) {
        Objects.requireNonNull(ship, "ship");
        Hull hull = hulls.get(ship);
        if (hull == null) {
            if (hulls.size() >= MAX_SHIPS && !evictOne(tick)) {
                return null;
            }
            hull = new Hull();
            hulls.put(ship, hull);
        }
        hull.lastDemand = tick;
        hull.stealthed = stealthed;
        return hull;
    }

    /**
     * A saved shape of a dormant hull. Taken only when nothing newer is held for the same incarnation; the revision
     * counter continues from it, so a new scan never reuses a revision a client may hold.
     *
     * @param shape the saved shape
     * @param tick this tick
     */
    public void offer(Shape shape, long tick) {
        Objects.requireNonNull(shape, "shape");
        Hull hull = hulls.get(shape.ship());
        if (hull == null) {
            if (hulls.size() >= MAX_SHIPS && !evictOne(tick)) {
                return;
            }
            hull = new Hull();
            hull.lastDemand = tick;
            hulls.put(shape.ship(), hull);
        }
        if (hull.epoch != null && !hull.epoch.equals(shape.epoch())) {
            return;
        }
        if (hull.shape == null || hull.shape.revision() < shape.revision()) {
            hull.epoch = shape.epoch();
            hull.shape = shape;
            hull.revision = Math.max(hull.revision, shape.revision());
        }
    }

    private boolean evictOne(long tick) {
        Iterator<Map.Entry<ShipKey, Hull>> it = hulls.entrySet().iterator();
        while (it.hasNext()) {
            Hull eldest = it.next().getValue();
            if (tick - eldest.lastDemand >= REFRESH_TICKS && eldest.scan == null && !eldest.meshing) {
                it.remove();
                return true;
            }
        }
        return false;
    }

    /**
     * @param ship a hull
     * @return her latest shape
     */
    public Optional<Shape> shape(ShipKey ship) {
        Hull hull = hulls.get(Objects.requireNonNull(ship, "ship"));
        return hull == null ? Optional.empty() : Optional.ofNullable(hull.shape);
    }

    /**
     * Her stealth now, whether or not anybody can see her. A held shape stamped otherwise is restamped (same surface,
     * same revision) and handed to the {@link #onFinished} listener, so the copy saved for when she is dormant says
     * whether she was hidden when she went: a stamp taken only when a scan finished let a hull scanned in plain sight
     * and cloaked afterwards be served to everyone once dormant.
     *
     * @param ship the hull
     * @param stealthed whether her stealth field hides her from those not aboard
     * @return her shape as now held, or empty when none is
     */
    public Optional<Shape> stealth(ShipKey ship, boolean stealthed) {
        Hull hull = hulls.get(Objects.requireNonNull(ship, "ship"));
        if (hull == null) {
            return Optional.empty();
        }
        hull.stealthed = stealthed;
        if (hull.shape != null && hull.shape.stealthed() != stealthed) {
            hull.shape = new Shape(hull.shape.ship(), hull.shape.epoch(), hull.shape.revision(), hull.shape.levels(),
                    stealthed);
            finished.accept(hull.shape);
        }
        return Optional.ofNullable(hull.shape);
    }

    /**
     * Drops a hull that no longer exists, at once.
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
            hull.scan.changed = true;
        }
    }

    /**
     * Takes back finished meshes, forgets hulls nobody sees, and advances the scans that are due.
     *
     * @param tick this tick
     */
    public void tick(long tick) {
        for (Done result; (result = done.poll()) != null; ) {
            publish(result, tick);
        }
        hulls.values().removeIf(hull -> tick - hull.lastDemand > FORGET_TICKS && hull.scan == null && !hull.meshing);
        List<Map.Entry<ShipKey, Hull>> due = new ArrayList<>();
        int scanning = 0;
        for (Map.Entry<ShipKey, Hull> entry : hulls.entrySet()) {
            if (entry.getValue().scan != null) {
                scanning++;
                due.add(entry);
            }
        }
        for (Map.Entry<ShipKey, Hull> entry : hulls.entrySet()) {
            Hull hull = entry.getValue();
            long wait = Math.max(REFRESH_TICKS, 2 * hull.lastScanLength);
            if (scanning < MAX_SCANS && hull.scan == null && !hull.meshing && hull.stale
                    && tick - hull.lastScanned >= wait && tick - hull.lastDemand <= REFRESH_TICKS) {
                if (begin(entry.getKey(), hull, tick)) {
                    scanning++;
                    due.add(entry);
                }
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
            budget -= allowance - advance(entry.getKey(), entry.getValue(), allowance, tick);
        }
    }

    private boolean begin(ShipKey ship, Hull hull, long tick) {
        ShipResult<ShipHandle> handle = directory.resolve(ship);
        if (!handle.isAvailable()) {
            return false;
        }
        ShipEpoch epoch = handle.orElseThrow().epoch();
        if (hull.epoch != null && !hull.epoch.equals(epoch)) {
            // A new incarnation: nothing made of the old one describes her.
            hull.shape = null;
        }
        hull.epoch = epoch;
        ShipResult<BlockRegion> extent = blocks.extentOf(handle.orElseThrow());
        if (!extent.isAvailable() || !blocks.supportsSectionReads()) {
            // Her region is not resident (or the backend reads no sections): the same give-up as a missing section.
            hull.lastScanned = tick;
            abandoned++;
            return false;
        }
        hull.scan = new Scan(handle.orElseThrow(), extent.orElseThrow(), tick, palette);
        hull.stale = false;
        return true;
    }

    /** @return the part of {@code allowance} left unspent */
    private int advance(ShipKey ship, Hull hull, int allowance, long tick) {
        Scan scan = hull.scan;
        int budget = allowance;
        while (budget > 0 && !scan.done()) {
            ShipResult<BlockSection> section = blocks.readSection(scan.handle, scan.sx, scan.sy, scan.sz);
            budget--;
            sectionsRead++;
            if (!section.isAvailable()) {
                // Not resident, or replaced: give up, and try again after the refresh. Never load to finish.
                hull.scan = null;
                hull.stale = true;
                hull.lastScanned = tick;
                abandoned++;
                return budget;
            }
            scan.grid.accept(section.orElseThrow());
            scan.advance();
        }
        if (scan.done()) {
            hull.scan = null;
            hull.meshing = true;
            hull.lastScanned = tick;
            hull.lastScanLength = tick - scan.started + 1;
            // The scan is let go above, so nothing here writes the grid again: it is the mesher's, and sealed there,
            // for sealing may share colours among up to 255 and renumbers up to 2,097,152 cells.
            FarHullGrid grid = scan.grid;
            ShipEpoch epoch = hull.epoch;
            boolean changed = scan.changed;
            long started = scan.started;
            try {
                mesher.execute(() -> {
                    try {
                        done.add(new Done(ship, epoch, started, FarHullMesher.mesh(seal.apply(grid)), changed, null));
                    } catch (Throwable failure) {
                        // An Error too: without a Done the hull would stay "meshing" and never be scanned again.
                        done.add(new Done(ship, epoch, started, List.of(), changed, failure));
                    }
                });
            } catch (RejectedExecutionException busy) {
                hull.meshing = false;
                hull.stale = true;
            }
        }
        return budget;
    }

    private void publish(Done result, long tick) {
        Hull hull = hulls.get(result.ship());
        if (hull == null) {
            return;
        }
        hull.meshing = false;
        hull.stale = hull.stale || result.changed();
        if (result.failure() != null) {
            failures++;
            hull.stale = true; // begin() marked her clean; she is not, so she is scanned again after the refresh
            return;
        }
        if (!result.epoch().equals(hull.epoch) || result.levels().isEmpty()) {
            return;
        }
        hull.revision++;
        hull.shape = new Shape(result.ship(), result.epoch(), hull.revision, result.levels(), hull.stealthed);
        scans++;
        finished.accept(hull.shape);
    }

    /** @return hulls held */
    public int held() {
        return hulls.size();
    }

    /** @return the counters, for {@code /voidcraftdev farhull} */
    public String describe() {
        long scanning = hulls.values().stream().filter(hull -> hull.scan != null).count();
        long meshing = hulls.values().stream().filter(hull -> hull.meshing).count();
        return "held=" + hulls.size() + " scanning=" + scanning + " meshing=" + meshing + " scans=" + scans
                + " sectionsRead=" + sectionsRead + " abandoned=" + abandoned + " failures=" + failures;
    }
}
