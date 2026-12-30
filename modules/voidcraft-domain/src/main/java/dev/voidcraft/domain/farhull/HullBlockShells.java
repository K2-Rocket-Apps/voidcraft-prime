package dev.voidcraft.domain.farhull;

import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.farhull.HullBlockShell;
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
import java.util.function.Predicate;

/**
 * Every hull's outside blocks, block for block, built only for hulls somebody is to be shown that way (ADR-0182
 * Amendment 2): today the ships of a break-in, before the tear. Nothing here knows who is shown; a far hull near enough
 * to show blocks could {@link #demand} the same shells.
 *
 * <p>{@link FarHullShapes}' discipline: a hull is read only after {@link #demand} names her; sections are read through
 * {@link ShipBlockPort#readSection}, which refuses rather than loads, at most {@link #SECTIONS_PER_TICK} a tick across
 * at most {@link #MAX_SCANS} hulls; a section that is not resident abandons the scan, which is tried again after
 * {@link #REFRESH_TICKS}; nothing takes a ticket or keeps a chunk. An extent over the cap is refused before a section
 * is read. The sections read are handed whole to {@code worker}, where {@link HullBlockShellBuilder} makes the shell
 * and {@code encoder} its bytes; the result is taken back on the game thread in {@link #tick}, fenced by her epoch. A
 * structure change marks her stale; she is read again no sooner than {@link #REFRESH_TICKS} after the last read, and
 * every finished shell has the next revision.
 *
 * @param <E> her shell as it is sent
 */
@CalledOn(ThreadRole.GAME)
public final class HullBlockShells<E> implements ShipStructureListener {

    /** Sections read a tick, across every hull: half {@link FarHullShapes}', which reads beside it. */
    public static final int SECTIONS_PER_TICK = 16;
    /** Hulls read at once. */
    public static final int MAX_SCANS = 2;
    /** The least time between two reads of one hull, and before an abandoned read is tried again: five seconds. */
    public static final int REFRESH_TICKS = 100;
    /** How long a hull nobody is shown is kept: a minute. */
    public static final int FORGET_TICKS = 1_200;
    /** The most hulls held at once: a break-in shows at most 16. */
    public static final int MAX_SHIPS = 32;

    /**
     * Makes her shell's bytes, on the worker.
     *
     * @param <E> what it makes
     */
    @FunctionalInterface
    public interface Encoder<E> {
        /**
         * @param shell her shell
         * @return its bytes as sent
         * @throws IllegalArgumentException when they are over a cap; its message says which
         */
        E encode(HullBlockShell shell);
    }

    /**
     * One shell ready to send.
     *
     * @param revision 1 and up
     * @param blocks the blocks it holds
     * @param sections the sections that hold them
     * @param readTicks ticks from the first section read to the shell taken back
     * @param encoded its bytes
     */
    public record Ready<E>(ShipKey ship, ShipEpoch epoch, int revision, int blocks, int sections, long readTicks,
            E encoded) {
        public Ready {
            Objects.requireNonNull(ship, "ship");
            Objects.requireNonNull(epoch, "epoch");
            Objects.requireNonNull(encoded, "encoded");
        }
    }

    /**
     * What a read came to, told to {@link #onOutcome}: ready, or too large with why.
     *
     * @param ready the shell, or null when she is too large
     * @param tooLarge why she has none, or null
     */
    public record Outcome<E>(ShipKey ship, ShipEpoch epoch, Ready<E> ready, String tooLarge) { }

    private static final class Hull<E> {
        long lastDemand;
        boolean stale = true;
        long lastScanned = Long.MIN_VALUE / 2;
        ShipEpoch epoch;
        int revision;
        Ready<E> ready;
        String tooLarge;
        Scan scan;
        boolean building;
    }

    private static final class Scan {
        final ShipHandle handle;
        final BlockRegion extent;
        final long started;
        final List<BlockSection> read = new ArrayList<>();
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

        Scan(ShipHandle handle, BlockRegion extent, long started) {
            this.handle = handle;
            this.extent = extent;
            this.started = started;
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

    private record Done<E>(ShipKey ship, ShipEpoch epoch, long started, boolean changed, E encoded, int blocks,
            int sections, String tooLarge, Throwable failure) { }

    private final ShipDirectory directory;
    private final ShipBlockPort blocks;
    private final Predicate<BlockTypeId> seeThrough;
    private final Executor worker;
    private final Encoder<E> encoder;
    private final Map<ShipKey, Hull<E>> hulls = new LinkedHashMap<>(16, 0.75f, true);
    private final ConcurrentLinkedQueue<Done<E>> done = new ConcurrentLinkedQueue<>();
    private Consumer<Outcome<E>> outcomes = outcome -> { };
    private int roundRobin;
    private long built;
    private long sectionsRead;
    private long abandoned;
    private long refusedTooLarge;
    private long failures;

    /**
     * @param directory resolves a key to her live handle
     * @param blocks reads her sections
     * @param seeThrough whether a kind of block shows what is behind it (the platform's answer)
     * @param worker where her shell is made and encoded: one worker thread, or a direct executor in tests
     * @param encoder her shell's bytes
     */
    public HullBlockShells(ShipDirectory directory, ShipBlockPort blocks, Predicate<BlockTypeId> seeThrough,
            Executor worker, Encoder<E> encoder) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.seeThrough = Objects.requireNonNull(seeThrough, "seeThrough");
        this.worker = Objects.requireNonNull(worker, "worker");
        this.encoder = Objects.requireNonNull(encoder, "encoder");
    }

    /** @param listener told on the game thread of every read that finished, ready or too large */
    public void onOutcome(Consumer<Outcome<E>> listener) {
        this.outcomes = Objects.requireNonNull(listener, "listener");
    }

    /**
     * Somebody is to be shown her blocks as she is now: keep her, and read her when she has no shell of this
     * incarnation or hers is stale.
     *
     * @param ship the hull
     * @param epoch her incarnation now
     * @param tick this tick
     */
    public void demand(ShipKey ship, ShipEpoch epoch, long tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(epoch, "epoch");
        Hull<E> hull = hulls.get(ship);
        if (hull == null) {
            if (hulls.size() >= MAX_SHIPS && !evictOne(tick)) {
                return;
            }
            hull = new Hull<>();
            hulls.put(ship, hull);
        }
        hull.lastDemand = tick;
        if (hull.epoch != null && !hull.epoch.equals(epoch)) {
            // A new incarnation: nothing read of the old one describes her, and she waits for no refresh.
            hull.epoch = epoch;
            hull.scan = null;
            hull.ready = null;
            hull.tooLarge = null;
            hull.stale = true;
            hull.lastScanned = Long.MIN_VALUE / 2;
        }
    }

    /**
     * @param ship a hull
     * @param epoch her incarnation now
     * @return her latest shell of that incarnation
     */
    public Optional<Ready<E>> ready(ShipKey ship, ShipEpoch epoch) {
        Hull<E> hull = hulls.get(Objects.requireNonNull(ship, "ship"));
        return hull == null || hull.ready == null || !hull.ready.epoch().equals(epoch) ? Optional.empty()
                : Optional.of(hull.ready);
    }

    /**
     * @param ship a hull
     * @param epoch her incarnation now
     * @return why she has no shell of that incarnation and will not, while she is as she is
     */
    public Optional<String> tooLarge(ShipKey ship, ShipEpoch epoch) {
        Hull<E> hull = hulls.get(Objects.requireNonNull(ship, "ship"));
        return hull == null || hull.tooLarge == null || !epoch.equals(hull.epoch) ? Optional.empty()
                : Optional.of(hull.tooLarge);
    }

    /** @param ship a hull that no longer exists: dropped at once */
    public void forget(ShipKey ship) {
        hulls.remove(Objects.requireNonNull(ship, "ship"));
    }

    @Override
    public void onStructureChanged(ShipStructureChange change) {
        Hull<E> hull = hulls.get(change.ship().ship());
        if (hull == null) {
            return;
        }
        hull.stale = true;
        if (hull.scan != null) {
            hull.scan.changed = true;
        }
    }

    private boolean evictOne(long tick) {
        Iterator<Map.Entry<ShipKey, Hull<E>>> it = hulls.entrySet().iterator();
        while (it.hasNext()) {
            Hull<E> eldest = it.next().getValue();
            if (tick - eldest.lastDemand >= REFRESH_TICKS && eldest.scan == null && !eldest.building) {
                it.remove();
                return true;
            }
        }
        return false;
    }

    /**
     * Takes back finished shells, forgets hulls nobody is shown, and advances the reads that are due.
     *
     * @param tick this tick
     */
    public void tick(long tick) {
        for (Done<E> result; (result = done.poll()) != null; ) {
            publish(result, tick);
        }
        hulls.values().removeIf(hull -> tick - hull.lastDemand > FORGET_TICKS && hull.scan == null
                && !hull.building);
        List<Map.Entry<ShipKey, Hull<E>>> due = new ArrayList<>();
        int scanning = 0;
        for (Map.Entry<ShipKey, Hull<E>> entry : hulls.entrySet()) {
            if (entry.getValue().scan != null) {
                scanning++;
                due.add(entry);
            }
        }
        for (Map.Entry<ShipKey, Hull<E>> entry : hulls.entrySet()) {
            Hull<E> hull = entry.getValue();
            if (scanning < MAX_SCANS && hull.scan == null && !hull.building && hull.stale
                    && tick - hull.lastScanned >= REFRESH_TICKS && tick - hull.lastDemand <= REFRESH_TICKS) {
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
            Map.Entry<ShipKey, Hull<E>> entry = due.get((start + i) % due.size());
            int allowance = Math.min(budget, share);
            budget -= allowance - advance(entry.getKey(), entry.getValue(), allowance, tick);
        }
    }

    private boolean begin(ShipKey ship, Hull<E> hull, long tick) {
        ShipResult<ShipHandle> handle = directory.resolve(ship);
        if (!handle.isAvailable()) {
            return false;
        }
        ShipEpoch epoch = handle.orElseThrow().epoch();
        if (hull.epoch != null && !hull.epoch.equals(epoch)) {
            hull.ready = null;
            hull.tooLarge = null;
        }
        hull.epoch = epoch;
        ShipResult<BlockRegion> extent = blocks.extentOf(handle.orElseThrow());
        if (!extent.isAvailable() || !blocks.supportsSectionReads()) {
            hull.lastScanned = tick;
            abandoned++;
            return false;
        }
        Optional<String> over = HullBlockShellBuilder.whyTooLarge(extent.orElseThrow());
        if (over.isPresent()) {
            // Refused before a section is read: she stays a far hull until she changes.
            hull.stale = false;
            hull.lastScanned = tick;
            refuse(ship, hull, over.orElseThrow());
            return false;
        }
        hull.scan = new Scan(handle.orElseThrow(), extent.orElseThrow(), tick);
        hull.stale = false;
        return true;
    }

    private void refuse(ShipKey ship, Hull<E> hull, String why) {
        boolean first = !why.equals(hull.tooLarge);
        hull.tooLarge = why;
        hull.ready = null;
        refusedTooLarge++;
        if (first) {
            outcomes.accept(new Outcome<>(ship, hull.epoch, null, why));
        }
    }

    /** @return the part of {@code allowance} left unspent */
    private int advance(ShipKey ship, Hull<E> hull, int allowance, long tick) {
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
            if (!section.orElseThrow().isEmpty()) {
                scan.read.add(section.orElseThrow());
            }
            scan.advance();
        }
        if (scan.done()) {
            hull.scan = null;
            hull.building = true;
            hull.lastScanned = tick;
            ShipEpoch epoch = hull.epoch;
            List<BlockSection> read = List.copyOf(scan.read);
            BlockRegion extent = scan.extent;
            boolean changed = scan.changed;
            long started = scan.started;
            try {
                worker.execute(() -> done.add(make(ship, epoch, started, changed, extent, read)));
            } catch (RejectedExecutionException busy) {
                hull.building = false;
                hull.stale = true;
            }
        }
        return budget;
    }

    private Done<E> make(ShipKey ship, ShipEpoch epoch, long started, boolean changed, BlockRegion extent,
            List<BlockSection> read) {
        try {
            HullBlockShellBuilder.Result result = HullBlockShellBuilder.build(extent, read, seeThrough);
            if (result instanceof HullBlockShellBuilder.Result.TooLarge over) {
                return new Done<>(ship, epoch, started, changed, null, 0, 0, over.why(), null);
            }
            HullBlockShell shell = ((HullBlockShellBuilder.Result.Built) result).shell();
            try {
                E encoded = Objects.requireNonNull(encoder.encode(shell), "encoded");
                return new Done<>(ship, epoch, started, changed, encoded, shell.blocks(), shell.sections().size(),
                        null, null);
            } catch (IllegalArgumentException over) {
                return new Done<>(ship, epoch, started, changed, null, 0, 0, String.valueOf(over.getMessage()),
                        null);
            }
        } catch (Throwable failure) {
            // An Error too: without a Done she would stay "building" and never be read again.
            return new Done<>(ship, epoch, started, changed, null, 0, 0, null, failure);
        }
    }

    private void publish(Done<E> result, long tick) {
        Hull<E> hull = hulls.get(result.ship());
        if (hull == null) {
            return;
        }
        hull.building = false;
        hull.stale = hull.stale || result.changed();
        if (result.failure() != null) {
            failures++;
            hull.stale = true;
            return;
        }
        if (!result.epoch().equals(hull.epoch)) {
            return;
        }
        if (result.tooLarge() != null) {
            refuse(result.ship(), hull, result.tooLarge());
            return;
        }
        hull.revision++;
        hull.tooLarge = null;
        hull.ready = new Ready<>(result.ship(), result.epoch(), hull.revision, result.blocks(), result.sections(),
                tick - result.started() + 1, result.encoded());
        built++;
        outcomes.accept(new Outcome<>(result.ship(), result.epoch(), hull.ready, null));
    }

    /** @return hulls held */
    public int held() {
        return hulls.size();
    }

    /** @return the counters, for {@code /voidcraftdev farhull} */
    public String describe() {
        long scanning = hulls.values().stream().filter(hull -> hull.scan != null).count();
        long building = hulls.values().stream().filter(hull -> hull.building).count();
        return "held=" + hulls.size() + " reading=" + scanning + " building=" + building + " built=" + built
                + " sectionsRead=" + sectionsRead + " abandoned=" + abandoned + " tooLarge=" + refusedTooLarge
                + " failures=" + failures;
    }
}
