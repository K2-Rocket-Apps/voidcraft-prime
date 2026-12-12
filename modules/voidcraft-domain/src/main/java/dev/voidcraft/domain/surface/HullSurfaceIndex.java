package dev.voidcraft.domain.surface;

import dev.voidcraft.domain.damage.DamageCommitObserver;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The hull surface index (Issue #661, ADR-0164): for any ship contact code may need, a bounded, current-enough
 * answer to "which cells of this hull near here are occupied, and which of them face outside air?", labelled
 * {@link SurfaceFreshness#UNKNOWN} or {@code STALE} whenever it does not know, never guessed.
 *
 * <p><b>Shape.</b> A hull is held section by section. Each section read through {@link ShipBlockPort#readSection} is
 * folded by the same {@link SectionMasks} fold the hull field's exterior scan uses, and its
 * air labelled into pockets by one bounded flood of at most 4,096 cells ({@link SurfaceSection}). The pockets of
 * neighbouring sections are joined by a union-find over the label pairs meeting on their shared faces: an exact
 * connected-components computation of the hull's air, at pocket granularity, with no flood over the hull's bounding
 * box on any hull. Air beyond the section box is outside by construction (the box holds every block). A pocket set is
 * <em>proven outside</em> as soon as it reaches the box's boundary through read sections, and <em>proven enclosed</em>
 * once none of its pockets touches a section not yet read. Until then the cells beside it are
 * {@link SurfaceCellState#OCCUPIED_EXPOSURE_UNKNOWN}. A cell is exterior when an air neighbour is proven outside, so
 * the classification is exact at cell resolution on every hull, the Cosco included, once its neighbourhood is proven.
 *
 * <p><b>Bounded.</b> At most {@link #SECTIONS_PER_TICK} first reads and {@link #REFRESH_SECTIONS_PER_TICK} re-reads a
 * tick across every hull, shared evenly; a query reads no section and is refused above {@link #MAX_QUERY_CELLS}; a
 * settled hull nobody changes costs nothing a tick. The only work above a section's own cells is the air graph, which
 * is pocket-sized: grown in place as sections are first read, and rebuilt once in a tick that re-read a changed
 * section ({@link SurfaceStatus#lastRebuildNanos()} says what it cost).
 *
 * <p><b>Current.</b> A committed change marks the sections it touches dirty: through {@link #onStructureChanged} for an
 * ordinary commit or edit, and through {@link #onDamageCommitted} for a damage plan, which commits without a structure
 * event. Dirty sections are re-read first, in the next {@link #tick} (phase P3), so a removal committed in P8 is
 * read by the next P7 within {@link #REFRESH_SECTIONS_PER_TICK}; past that bound the answer says {@code STALE}.
 *
 * <p><b>Demand.</b> A hull is held while somebody {@link #demand demands} it (A2's broad phase, while a body is within
 * its margin, and A4's open episodes) and forgotten {@link #FORGET_TICKS} after the last demand. A demand may name a
 * focus box; its sections, and then their neighbours outward, are read before the rest. At most {@link #MAX_SHIPS}
 * hulls and about {@link #MAX_BYTES} are held; past either cap the hull demanded longest ago is evicted, and when every
 * hull was demanded this tick the newcomer waits ({@link #refusals()}).
 *
 * <p>Server thread only: reads go through {@link ShipBlockPort} and never load a chunk (a section not resident is
 * {@code UNKNOWN} and retried after {@link #RETRY_TICKS}). It is interior layout: nothing here is replicated.
 */
@CalledOn(ThreadRole.GAME)
public final class HullSurfaceIndex implements ShipStructureListener, DamageCommitObserver {

    /** First reads a tick, across every hull. */
    public static final int SECTIONS_PER_TICK = 32;

    /** Re-reads of changed sections a tick, across every hull, done before any first read. */
    public static final int REFRESH_SECTIONS_PER_TICK = 64;

    /** How long a hull nobody demands is kept: thirty seconds. */
    public static final int FORGET_TICKS = 600;

    /** How long a section refused as not resident waits before it is read again: one second. */
    public static final int RETRY_TICKS = 20;

    /** The most hulls held at once. */
    public static final int MAX_SHIPS = 128;

    /** The heap held across every hull, about: 256 MiB. */
    public static final long MAX_BYTES = 256L << 20;

    /** Air-graph rebuilds a tick, across every hull; a hull past them answers {@code STALE} until the next tick. */
    public static final int REBUILDS_PER_TICK = 4;

    /** The largest box one query answers: 32 x 32 x 32 cells. */
    public static final int MAX_QUERY_CELLS = 32_768;

    /** The largest section box a hull may have: 2,097,152 sections (a 2,048-cell cube). */
    public static final int MAX_BOX_SECTIONS = 1 << 21;

    /** Sections of margin round a focus box read before the rest. */
    public static final int FOCUS_MARGIN_SECTIONS = 1;

    /** The most sections one focus box may name; a larger focus is an ordinary demand. */
    public static final int MAX_FOCUS_SECTIONS = 4_096;

    private static final byte UNREAD = 0;
    private static final byte READ = 1;
    private static final byte ABSENT = 2;

    private static final int[] DX = {1, -1, 0, 0, 0, 0};
    private static final int[] DY = {0, 0, 1, -1, 0, 0};
    private static final int[] DZ = {0, 0, 0, 0, 1, -1};

    private final ShipDirectory directory;
    private final ShipBlockPort blocks;
    private final Map<ShipKey, Hull> hulls = new LinkedHashMap<>();
    private final int[] scratch = new int[BlockSection.CELLS];
    private int roundRobin;
    private int rebuildsLeft;
    private long deferredRebuilds;
    private long sectionsRead;
    private long refusals;
    private long evictions;
    private long queries;
    private long nextLifetime;

    /**
     * @param directory resolves a ship's key to its live handle
     * @param blocks reads her sections
     */
    public HullSurfaceIndex(ShipDirectory directory, ShipBlockPort blocks) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
    }

    // -----------------------------------------------------------------
    // demand
    // -----------------------------------------------------------------

    /**
     * Somebody may need this hull's surface: keep it, and build it if it is missing.
     *
     * @param ship the hull
     * @param now this tick
     */
    public void demand(ShipKey ship, TickStamp now) {
        hull(ship, now);
    }

    /**
     * Somebody may need this hull's surface near a ship-local box: keep it, and read the sections round the box first.
     *
     * @param ship the hull
     * @param focus the ship-local box contact may ask about
     * @param now this tick
     */
    public void demand(ShipKey ship, BlockRegion focus, TickStamp now) {
        Objects.requireNonNull(focus, "focus");
        Hull hull = hull(ship, now);
        if (hull != null && !focus.equals(hull.lastFocus)) {
            hull.lastFocus = focus;
            if (hull.box != null) {
                hull.focus(focus);
            } else if (hull.pendingFocus.size() < 8) {
                hull.pendingFocus.add(focus);
            }
        }
    }

    private Hull hull(ShipKey ship, TickStamp now) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(now, "now");
        Hull hull = hulls.get(ship);
        if (hull == null) {
            if (hulls.size() >= MAX_SHIPS && !evictOne(now.tick())) {
                refusals++;
                return null;
            }
            hull = new Hull(ship, now.tick(), ++nextLifetime);
            hulls.put(ship, hull);
        }
        hull.lastDemand = now.tick();
        return hull;
    }

    /** Evicts the hull demanded longest ago, unless every hull was demanded this tick. */
    private boolean evictOne(long now) {
        Hull oldest = null;
        for (Hull hull : hulls.values()) {
            if (hull.lastDemand < now && (oldest == null || hull.lastDemand < oldest.lastDemand)) {
                oldest = hull;
            }
        }
        if (oldest == null) {
            return false;
        }
        hulls.remove(oldest.key);
        evictions++;
        return true;
    }

    /**
     * Forgets a hull at once (it retired).
     *
     * @param ship the hull
     */
    public void forget(ShipKey ship) {
        hulls.remove(Objects.requireNonNull(ship, "ship"));
    }

    // -----------------------------------------------------------------
    // change
    // -----------------------------------------------------------------

    @Override
    public void onStructureChanged(ShipStructureChange change) {
        Hull hull = hulls.get(change.ship().ship());
        if (hull != null) {
            hull.changed(change.ship().epoch(), change.region());
        }
    }

    @Override
    public void onDamageCommitted(DamagePlan plan, TickStamp tick) {
        Hull hull = hulls.get(plan.ship().ship());
        if (hull == null || plan.mutations().isEmpty()
                || (hull.epoch != null && !hull.epoch.equals(plan.ship().epoch()))) {
            return;
        }
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxY = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (BlockMutation mutation : plan.mutations()) {
            BlockCell cell = mutation.cell();
            hull.markCell(cell);
            minX = Math.min(minX, cell.x());
            minY = Math.min(minY, cell.y());
            minZ = Math.min(minZ, cell.z());
            maxX = Math.max(maxX, cell.x());
            maxY = Math.max(maxY, cell.y());
            maxZ = Math.max(maxZ, cell.z());
        }
        hull.changed(plan.ship().epoch(), BlockRegion.between(new BlockCell(minX, minY, minZ),
                new BlockCell(maxX, maxY, maxZ)), false);
    }

    // -----------------------------------------------------------------
    // tick
    // -----------------------------------------------------------------

    /**
     * Forgets hulls nobody demands, re-reads changed sections, and advances first reads, within this tick's budgets.
     *
     * @param now this tick
     */
    public void tick(TickStamp now) {
        Objects.requireNonNull(now, "now");
        hulls.values().removeIf(hull -> now.tick() - hull.lastDemand > FORGET_TICKS);
        if (hulls.isEmpty()) {
            return;
        }
        while (totalBytes() > MAX_BYTES && hulls.size() > 1 && evictOne(now.tick())) {
            // Past the memory cap: the hull demanded longest ago goes first.
        }
        List<Hull> due = new ArrayList<>();
        for (Hull hull : hulls.values()) {
            if (hull.due(now.tick()) || !current(hull) && hull.epoch != null) {
                // A settled hull whose ship came back as another incarnation is due too: it is read afresh.
                due.add(hull);
            }
        }
        if (due.isEmpty()) {
            return;
        }
        int refresh = REFRESH_SECTIONS_PER_TICK;
        int reads = SECTIONS_PER_TICK;
        rebuildsLeft = REBUILDS_PER_TICK;
        boolean roomForMore = totalBytes() <= MAX_BYTES;
        int start = Math.floorMod(roundRobin++, due.size());
        for (int i = 0; i < due.size(); i++) {
            Hull hull = due.get((start + i) % due.size());
            int left = due.size() - i;
            int refreshShare = Math.max(1, refresh / left);
            int readShare = roomForMore ? Math.max(1, reads / left) : 0;
            long began = System.nanoTime();
            int[] used = advance(hull, Math.min(refresh, refreshShare), Math.min(reads, readShare), now.tick());
            hull.lastTickNanos = System.nanoTime() - began;
            hull.maxTickNanos = Math.max(hull.maxTickNanos, hull.lastTickNanos);
            refresh -= used[0];
            reads -= used[1];
        }
    }

    /** @return {@code {re-reads, first reads}} spent */
    private int[] advance(Hull hull, int refreshBudget, int readBudget, long now) {
        int[] used = new int[2];
        ShipResult<ShipHandle> resolved = directory.resolve(hull.key);
        if (!resolved.isAvailable()) {
            return used;
        }
        ShipHandle handle = resolved.orElseThrow();
        if (hull.epoch != null && !hull.epoch.equals(handle.epoch())) {
            hull.reset();
        }
        hull.epoch = handle.epoch();
        hull.handle = handle;
        if (hull.box == null || hull.extentRecheck) {
            if (!blocks.supportsSectionReads()) {
                hull.unsupported = true;
                return used;
            }
            ShipResult<BlockRegion> extent = blocks.extentOf(handle);
            if (!extent.isAvailable()) {
                return used;
            }
            hull.extentRecheck = false;
            if (!hull.fit(extent.orElseThrow())) {
                return used;
            }
        }
        // Re-reads of changed sections first: they are what keeps an answer current.
        while (used[0] < refreshBudget && !hull.dirtyQueue.isEmpty()) {
            int index = hull.dirtyQueue.poll();
            if (!hull.dirty.get(index)) {
                continue;
            }
            hull.dirty.clear(index);
            hull.dirtyCount--;
            used[0]++;
            read(hull, index, now, false);
        }
        // Then first reads: the focus frontier outward, retries that are due, then the rest in raster order.
        while (used[1] < readBudget) {
            int index = hull.nextToRead(now);
            if (index < 0) {
                break;
            }
            used[1]++;
            read(hull, index, now, true);
        }
        if (!hull.graphStale && hull.graph.nodes() > 2 * hull.liveNodes + 4_096) {
            hull.graphStale = true;
        }
        if (hull.graphStale && rebuildsLeft > 0) {
            rebuildsLeft--;
            long began = System.nanoTime();
            hull.graph.rebuild(hull);
            hull.lastRebuildNanos = System.nanoTime() - began;
            hull.rebuilds++;
            hull.graphStale = false;
        } else if (hull.graphStale) {
            // Past this tick's rebuilds: she answers STALE until her turn next tick.
            deferredRebuilds++;
        }
        hull.settle(now);
        return used;
    }

    private void read(Hull hull, int index, long now, boolean first) {
        int sx = hull.minSx + index / (hull.ny * hull.nz);
        int sy = hull.minSy + (index / hull.nz) % hull.ny;
        int sz = hull.minSz + index % hull.nz;
        ShipResult<BlockSection> section = blocks.readSection(hull.handle, sx, sy, sz);
        sectionsRead++;
        hull.sectionsRead++;
        if (!section.isAvailable()) {
            if (hull.sections[index] != null) {
                hull.drop(index);
                hull.graphStale = true;
            }
            if (hull.state[index] != ABSENT) {
                hull.state[index] = ABSENT;
                hull.absentCount++;
            }
            hull.absent.add((now + RETRY_TICKS) << 22 | index);
            return;
        }
        if (hull.state[index] == ABSENT) {
            hull.absentCount--;
        }
        SurfaceSection built = SurfaceSection.of(section.orElseThrow(), scratch);
        SurfaceSection old = hull.sections[index];
        hull.put(index, built);
        if (hull.graphStale) {
            // A rebuild is due this tick anyway: it takes this section in with the rest.
        } else if (old == null) {
            hull.graph.add(hull, index);
        } else if (built.openedFrom(old) && hull.enclosedByRead(index)) {
            // Only cells emptied, every neighbour read: the air can only have joined, so the graph grows in place.
            hull.graph.reopen(hull, index, old, built);
            hull.reopens++;
        } else {
            hull.graphStale = true;
        }
        if (first) {
            hull.expand(index);
        }
    }

    // -----------------------------------------------------------------
    // answers
    // -----------------------------------------------------------------

    /**
     * Every cell of a bounded ship-local box, labelled. Reads no section: it answers from what is held.
     *
     * @param ship the hull
     * @param box the box, at most {@link #MAX_QUERY_CELLS} cells
     * @param now this tick
     * @return the answer, or {@code REQUEST_TOO_LARGE} for a box over the bound
     */
    public ShipResult<SurfaceQuery> query(ShipKey ship, BlockRegion box, TickStamp now) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(box, "box");
        Objects.requireNonNull(now, "now");
        if (box.cellCount() > MAX_QUERY_CELLS) {
            return ShipResult.unavailable(dev.voidcraft.model.fault.FaultCode.REQUEST_TOO_LARGE);
        }
        queries++;
        byte[] states = new byte[(int) box.cellCount()];
        Hull hull = hulls.get(ship);
        if (hull == null || hull.box == null || hull.unsupported || !current(hull)) {
            Arrays.fill(states, (byte) SurfaceCellState.UNKNOWN.ordinal());
            long revision = hull == null ? 0 : hull.revision;
            long observed = hull == null ? 0 : hull.observedRevision;
            return ShipResult.of(new SurfaceQuery(ship, box, SurfaceFreshness.UNKNOWN, revision, observed,
                    now.tick(), states));
        }
        int unknown = 0;
        int unproven = 0;
        int i = 0;
        for (int x = box.min().x(); x <= box.max().x(); x++) {
            for (int y = box.min().y(); y <= box.max().y(); y++) {
                for (int z = box.min().z(); z <= box.max().z(); z++) {
                    SurfaceCellState state = hull.classify(x, y, z);
                    if (state == SurfaceCellState.UNKNOWN) {
                        unknown++;
                    } else if (state == SurfaceCellState.OCCUPIED_EXPOSURE_UNKNOWN) {
                        unproven++;
                    }
                    states[i++] = (byte) state.ordinal();
                }
            }
        }
        SurfaceFreshness freshness;
        if (unknown == states.length) {
            freshness = SurfaceFreshness.UNKNOWN;
        } else if (hull.revision < hull.observedRevision || hull.graphStale) {
            freshness = SurfaceFreshness.STALE;
        } else if (unknown > 0 || unproven > 0) {
            freshness = SurfaceFreshness.PARTIAL;
        } else {
            freshness = SurfaceFreshness.CURRENT;
        }
        return ShipResult.of(new SurfaceQuery(ship, box, freshness, hull.revision, hull.observedRevision, now.tick(),
                states));
    }

    /** Whether the held hull is the ship's current incarnation. */
    private boolean current(Hull hull) {
        ShipResult<ShipHandle> resolved = directory.resolve(hull.key);
        return resolved.isAvailable() && resolved.orElseThrow().epoch().equals(hull.epoch);
    }

    /**
     * A hull's coarse bounds for a broad phase: the box round every occupied cell read and one tight box per occupied
     * section. Built once per structure revision and kept.
     *
     * @param ship the hull
     * @return its bounds, if it is held and anything of it is read
     */
    public Optional<SurfaceBounds> bounds(ShipKey ship) {
        Hull hull = hulls.get(Objects.requireNonNull(ship, "ship"));
        if (hull == null || hull.box == null || hull.unsupported || !current(hull)) {
            return Optional.empty();
        }
        return Optional.of(hull.bounds());
    }

    /**
     * @param ship a hull
     * @return what is held for her, for {@code inspect surface}
     */
    public Optional<SurfaceStatus> status(ShipKey ship) {
        Hull hull = hulls.get(Objects.requireNonNull(ship, "ship"));
        return hull == null ? Optional.empty() : Optional.of(hull.status());
    }

    /** An O(1) binding for local consumers, including changes still awaiting a cached section read. */
    public record ObservedRevision(long lifetime, long structure) { }

    public Optional<ObservedRevision> observedRevision(ShipKey ship) {
        Hull hull = hulls.get(Objects.requireNonNull(ship, "ship"));
        return hull == null ? Optional.empty()
                : Optional.of(new ObservedRevision(hull.lifetime, hull.observedRevision));
    }

    /** @return hulls held now */
    public int held() {
        return hulls.size();
    }

    /** @return an estimate of the heap held across every hull, in bytes */
    public long totalBytes() {
        long total = 0;
        for (Hull hull : hulls.values()) {
            total += hull.bytes();
        }
        return total;
    }

    /** @return sections read since the server started, every read and re-read */
    public long sectionsRead() {
        return sectionsRead;
    }

    /** @return demands turned away because every held hull was demanded the same tick */
    public long refusals() {
        return refusals;
    }

    /** @return hulls evicted for a newcomer or for memory */
    public long evictions() {
        return evictions;
    }

    /** @return air-graph rebuilds put off to a later tick by {@link #REBUILDS_PER_TICK} */
    public long deferredRebuilds() {
        return deferredRebuilds;
    }

    /** @return queries answered */
    public long queries() {
        return queries;
    }

    // -----------------------------------------------------------------
    // one hull
    // -----------------------------------------------------------------

    private static final class Hull {
        final ShipKey key;
        final long heldSince;
        final long lifetime;
        long lastDemand;
        ShipEpoch epoch;
        ShipHandle handle;
        boolean unsupported;
        boolean extentRecheck;
        BlockRegion lastFocus;
        final List<BlockRegion> pendingFocus = new ArrayList<>();

        /** The section box: every section that may hold one of her blocks. */
        BlockRegion box;
        int minSx;
        int minSy;
        int minSz;
        int nx;
        int ny;
        int nz;
        SurfaceSection[] sections;
        byte[] state;
        int readCount;
        int absentCount;
        long sectionBytes;
        /** Air pockets of the sections read: the nodes a compact graph holds. */
        int liveNodes;

        final BitSet dirty = new BitSet();
        final IntQueue dirtyQueue = new IntQueue(64);
        int dirtyCount;
        final IntQueue frontier = new IntQueue(64);
        final BitSet queued = new BitSet();
        int cursor;
        final ArrayDeque<Long> absent = new ArrayDeque<>();

        final AirGraph graph = new AirGraph();
        boolean graphStale;

        long revision;
        long observedRevision;
        long completedTick = -1;
        long sectionsRead;
        long rebuilds;
        long reopens;
        long lastTickNanos;
        long maxTickNanos;
        long lastRebuildNanos;
        SurfaceBounds bounds;

        Hull(ShipKey key, long now, long lifetime) {
            this.key = key;
            this.heldSince = now;
            this.lifetime = lifetime;
            this.lastDemand = now;
        }

        void reset() {
            box = null;
            sections = null;
            state = null;
            readCount = 0;
            absentCount = 0;
            sectionBytes = 0;
            liveNodes = 0;
            dirty.clear();
            dirtyQueue.clear();
            dirtyCount = 0;
            frontier.clear();
            queued.clear();
            cursor = 0;
            absent.clear();
            graph.clear();
            graphStale = false;
            completedTick = -1;
            bounds = null;
            lastFocus = null;
            unsupported = false;
            extentRecheck = false;
            revision = observedRevision;
        }

        boolean due(long now) {
            if (box == null || extentRecheck) {
                return !unsupported;
            }
            if (dirtyCount > 0 || graphStale || !frontier.isEmpty() || cursor < state.length) {
                return true;
            }
            Long head = absent.peekFirst();
            return head != null && (head >>> 22) <= now;
        }

        /**
         * Grows the section box to hold an extent, keeping every section already read.
         *
         * @return false when the box would exceed {@link #MAX_BOX_SECTIONS}
         */
        boolean fit(BlockRegion extent) {
            int loX = Math.floorDiv(extent.min().x(), SurfaceSection.EDGE);
            int loY = Math.floorDiv(extent.min().y(), SurfaceSection.EDGE);
            int loZ = Math.floorDiv(extent.min().z(), SurfaceSection.EDGE);
            int hiX = Math.floorDiv(extent.max().x(), SurfaceSection.EDGE);
            int hiY = Math.floorDiv(extent.max().y(), SurfaceSection.EDGE);
            int hiZ = Math.floorDiv(extent.max().z(), SurfaceSection.EDGE);
            if (box != null) {
                if (loX >= minSx && loY >= minSy && loZ >= minSz && hiX < minSx + nx && hiY < minSy + ny
                        && hiZ < minSz + nz) {
                    return true;
                }
                loX = Math.min(loX, minSx);
                loY = Math.min(loY, minSy);
                loZ = Math.min(loZ, minSz);
                hiX = Math.max(hiX, minSx + nx - 1);
                hiY = Math.max(hiY, minSy + ny - 1);
                hiZ = Math.max(hiZ, minSz + nz - 1);
            }
            long count = (long) (hiX - loX + 1) * (hiY - loY + 1) * (hiZ - loZ + 1);
            if (count > MAX_BOX_SECTIONS) {
                unsupported = true;
                return false;
            }
            SurfaceSection[] oldSections = sections;
            byte[] oldState = state;
            BitSet oldDirty = (BitSet) dirty.clone();
            int oldMinX = minSx;
            int oldMinY = minSy;
            int oldMinZ = minSz;
            int oldNy = ny;
            int oldNz = nz;
            minSx = loX;
            minSy = loY;
            minSz = loZ;
            nx = hiX - loX + 1;
            ny = hiY - loY + 1;
            nz = hiZ - loZ + 1;
            sections = new SurfaceSection[(int) count];
            state = new byte[(int) count];
            readCount = 0;
            absentCount = 0;
            dirty.clear();
            dirtyQueue.clear();
            dirtyCount = 0;
            frontier.clear();
            queued.clear();
            absent.clear();
            cursor = 0;
            if (oldSections != null) {
                for (int old = 0; old < oldSections.length; old++) {
                    if (oldSections[old] == null) {
                        continue;
                    }
                    int sx = oldMinX + old / (oldNy * oldNz);
                    int sy = oldMinY + (old / oldNz) % oldNy;
                    int sz = oldMinZ + old % oldNz;
                    int index = indexOf(sx, sy, sz);
                    sections[index] = oldSections[old];
                    state[index] = READ;
                    readCount++;
                    if (oldState[old] == READ && oldDirty.get(old)) {
                        markDirty(index);
                    }
                }
            }
            box = BlockRegion.between(
                    new BlockCell(minSx * SurfaceSection.EDGE, minSy * SurfaceSection.EDGE,
                            minSz * SurfaceSection.EDGE),
                    new BlockCell((minSx + nx) * SurfaceSection.EDGE - 1, (minSy + ny) * SurfaceSection.EDGE - 1,
                            (minSz + nz) * SurfaceSection.EDGE - 1));
            graphStale = true;
            bounds = null;
            if (lastFocus != null && pendingFocus.isEmpty()) {
                // The frontier was cleared with the old box: the standing focus is read first again.
                pendingFocus.add(lastFocus);
            }
            for (BlockRegion focus : pendingFocus) {
                focus(focus);
            }
            pendingFocus.clear();
            return true;
        }

        int indexOf(int sx, int sy, int sz) {
            return ((sx - minSx) * ny + (sy - minSy)) * nz + (sz - minSz);
        }

        /** @return the section index holding a cell, or -1 outside the box */
        int sectionOf(int x, int y, int z) {
            int sx = Math.floorDiv(x, SurfaceSection.EDGE) - minSx;
            int sy = Math.floorDiv(y, SurfaceSection.EDGE) - minSy;
            int sz = Math.floorDiv(z, SurfaceSection.EDGE) - minSz;
            if (sx < 0 || sy < 0 || sz < 0 || sx >= nx || sy >= ny || sz >= nz) {
                return -1;
            }
            return (sx * ny + sy) * nz + sz;
        }

        /** @return whether every neighbour of a section is read or beyond the box */
        boolean enclosedByRead(int index) {
            for (int f = 0; f < SurfaceSection.FACES; f++) {
                int next = neighbour(index, f);
                if (next >= 0 && sections[next] == null) {
                    return false;
                }
            }
            return true;
        }

        /** @return the neighbouring section's index across face {@code f}, or -1 beyond the box */
        int neighbour(int index, int f) {
            int sx = index / (ny * nz) + DX[f];
            int sy = (index / nz) % ny + DY[f];
            int sz = index % nz + DZ[f];
            if (sx < 0 || sy < 0 || sz < 0 || sx >= nx || sy >= ny || sz >= nz) {
                return -1;
            }
            return (sx * ny + sy) * nz + sz;
        }

        void focus(BlockRegion focus) {
            int loX = Math.max(0, Math.floorDiv(focus.min().x(), SurfaceSection.EDGE) - minSx - FOCUS_MARGIN_SECTIONS);
            int loY = Math.max(0, Math.floorDiv(focus.min().y(), SurfaceSection.EDGE) - minSy - FOCUS_MARGIN_SECTIONS);
            int loZ = Math.max(0, Math.floorDiv(focus.min().z(), SurfaceSection.EDGE) - minSz - FOCUS_MARGIN_SECTIONS);
            int hiX = Math.min(nx - 1, Math.floorDiv(focus.max().x(), SurfaceSection.EDGE) - minSx
                    + FOCUS_MARGIN_SECTIONS);
            int hiY = Math.min(ny - 1, Math.floorDiv(focus.max().y(), SurfaceSection.EDGE) - minSy
                    + FOCUS_MARGIN_SECTIONS);
            int hiZ = Math.min(nz - 1, Math.floorDiv(focus.max().z(), SurfaceSection.EDGE) - minSz
                    + FOCUS_MARGIN_SECTIONS);
            if (loX > hiX || loY > hiY || loZ > hiZ
                    || (long) (hiX - loX + 1) * (hiY - loY + 1) * (hiZ - loZ + 1) > MAX_FOCUS_SECTIONS) {
                return;
            }
            for (int x = loX; x <= hiX; x++) {
                for (int y = loY; y <= hiY; y++) {
                    for (int z = loZ; z <= hiZ; z++) {
                        enqueue((x * ny + y) * nz + z);
                    }
                }
            }
        }

        private void enqueue(int index) {
            if (state[index] == UNREAD && !queued.get(index)) {
                queued.set(index);
                frontier.add(index);
            }
        }

        /** After a first read: its neighbours join the frontier, so reading spreads outward from a focus. */
        void expand(int index) {
            if (!queued.get(index)) {
                return;
            }
            for (int f = 0; f < SurfaceSection.FACES; f++) {
                int next = neighbour(index, f);
                if (next >= 0) {
                    enqueue(next);
                }
            }
        }

        /** @return the next section to read for the first time or retry, or -1 */
        int nextToRead(long now) {
            while (!frontier.isEmpty()) {
                int index = frontier.poll();
                if (state[index] == UNREAD) {
                    return index;
                }
            }
            Long head = absent.peekFirst();
            if (head != null && (head >>> 22) <= now) {
                absent.pollFirst();
                int index = (int) (head & ((1 << 22) - 1));
                if (state[index] == ABSENT) {
                    return index;
                }
                return nextToRead(now);
            }
            while (cursor < state.length) {
                int index = cursor++;
                if (state[index] == UNREAD) {
                    return index;
                }
            }
            return -1;
        }

        void put(int index, SurfaceSection section) {
            SurfaceSection old = sections[index];
            if (old != null) {
                sectionBytes -= old.bytes();
                liveNodes -= old.components;
            } else {
                readCount++;
            }
            liveNodes += section.components;
            sections[index] = section;
            state[index] = READ;
            for (int f = 0; f < SurfaceSection.FACES; f++) {
                int next = neighbour(index, f);
                SurfaceSection other = next < 0 ? null : sections[next];
                if (other == null) {
                    if (f % 2 == 0) {
                        section.edges[f / 2] = null;
                    }
                    continue;
                }
                if (f % 2 == 0) {
                    section.join(f / 2, other);
                } else {
                    sectionBytes -= other.bytes();
                    other.join(f / 2, section);
                    sectionBytes += other.bytes();
                }
            }
            sectionBytes += section.bytes();
            bounds = null;
        }

        void drop(int index) {
            SurfaceSection old = sections[index];
            sectionBytes -= old.bytes();
            liveNodes -= old.components;
            sections[index] = null;
            readCount--;
            for (int f = 1; f < SurfaceSection.FACES; f += 2) {
                int next = neighbour(index, f);
                if (next >= 0 && sections[next] != null) {
                    sectionBytes -= sections[next].bytes();
                    sections[next].edges[f / 2] = null;
                    sectionBytes += sections[next].bytes();
                }
            }
            bounds = null;
        }

        void markCell(BlockCell cell) {
            if (box == null) {
                return;
            }
            int index = sectionOf(cell.x(), cell.y(), cell.z());
            if (index < 0) {
                extentRecheck = true;
            } else {
                markDirty(index);
            }
        }

        void changed(ShipEpoch changedEpoch, BlockRegion region) {
            changed(changedEpoch, region, true);
        }

        void changed(ShipEpoch changedEpoch, BlockRegion region, boolean markRegion) {
            if (epoch != null && !epoch.equals(changedEpoch)) {
                return;
            }
            observedRevision++;
            bounds = null;
            if (box != null) {
                if (markRegion) {
                    int loX = Math.max(0, Math.floorDiv(region.min().x(), SurfaceSection.EDGE) - minSx);
                    int loY = Math.max(0, Math.floorDiv(region.min().y(), SurfaceSection.EDGE) - minSy);
                    int loZ = Math.max(0, Math.floorDiv(region.min().z(), SurfaceSection.EDGE) - minSz);
                    int hiX = Math.min(nx - 1, Math.floorDiv(region.max().x(), SurfaceSection.EDGE) - minSx);
                    int hiY = Math.min(ny - 1, Math.floorDiv(region.max().y(), SurfaceSection.EDGE) - minSy);
                    int hiZ = Math.min(nz - 1, Math.floorDiv(region.max().z(), SurfaceSection.EDGE) - minSz);
                    for (int x = loX; x <= hiX; x++) {
                        for (int y = loY; y <= hiY; y++) {
                            for (int z = loZ; z <= hiZ; z++) {
                                markDirty((x * ny + y) * nz + z);
                            }
                        }
                    }
                }
                if (!box.contains(region.min()) || !box.contains(region.max())) {
                    extentRecheck = true;
                }
            }
            if (dirtyCount == 0 && !extentRecheck) {
                revision = observedRevision;
            }
        }

        private void markDirty(int index) {
            if (state[index] == READ && !dirty.get(index)) {
                dirty.set(index);
                dirtyQueue.add(index);
                dirtyCount++;
            }
        }

        void settle(long now) {
            if (dirtyCount == 0 && !extentRecheck && !graphStale && revision != observedRevision) {
                bounds = null;
                revision = observedRevision;
            }
            if (completedTick < 0 && readCount == state.length) {
                completedTick = now;
            }
        }

        SurfaceCellState classify(int x, int y, int z) {
            int index = sectionOf(x, y, z);
            if (index < 0) {
                return extentRecheck ? SurfaceCellState.UNKNOWN : SurfaceCellState.EMPTY;
            }
            SurfaceSection section = sections[index];
            if (section == null) {
                return SurfaceCellState.UNKNOWN;
            }
            int cell = BlockSection.index(Math.floorMod(x, 16), Math.floorMod(y, 16), Math.floorMod(z, 16));
            if (!section.isOccupied(cell)) {
                return SurfaceCellState.EMPTY;
            }
            if (graphStale) {
                // A rebuild put off to the next tick: occupancy is known, exposure is not until the graph is.
                return SurfaceCellState.OCCUPIED_EXPOSURE_UNKNOWN;
            }
            boolean unproven = false;
            for (int f = 0; f < SurfaceSection.FACES; f++) {
                int nxCell = x + DX[f];
                int nyCell = y + DY[f];
                int nzCell = z + DZ[f];
                int next = sectionOf(nxCell, nyCell, nzCell);
                if (next < 0) {
                    if (extentRecheck) {
                        unproven = true;
                        continue;
                    }
                    return SurfaceCellState.EXTERIOR;
                }
                SurfaceSection other = sections[next];
                if (other == null) {
                    unproven = true;
                    continue;
                }
                int label = other.label(BlockSection.index(Math.floorMod(nxCell, 16), Math.floorMod(nyCell, 16),
                        Math.floorMod(nzCell, 16)));
                if (label == SurfaceSection.SOLID) {
                    continue;
                }
                int root = graph.find(other.nodeBase + label);
                if (graph.outside(root)) {
                    return SurfaceCellState.EXTERIOR;
                }
                if (graph.open(root)) {
                    unproven = true;
                }
            }
            return unproven ? SurfaceCellState.OCCUPIED_EXPOSURE_UNKNOWN : SurfaceCellState.INTERIOR;
        }

        SurfaceBounds bounds() {
            if (bounds != null) {
                return bounds;
            }
            List<BlockRegion> boxes = new ArrayList<>();
            int loX = Integer.MAX_VALUE;
            int loY = Integer.MAX_VALUE;
            int loZ = Integer.MAX_VALUE;
            int hiX = Integer.MIN_VALUE;
            int hiY = Integer.MIN_VALUE;
            int hiZ = Integer.MIN_VALUE;
            for (int index = 0; index < sections.length; index++) {
                SurfaceSection section = sections[index];
                if (section == null || section.bounds == null) {
                    continue;
                }
                int ox = (minSx + index / (ny * nz)) * SurfaceSection.EDGE;
                int oy = (minSy + (index / nz) % ny) * SurfaceSection.EDGE;
                int oz = (minSz + index % nz) * SurfaceSection.EDGE;
                int[] b = section.bounds;
                boxes.add(BlockRegion.between(new BlockCell(ox + b[0], oy + b[1], oz + b[2]),
                        new BlockCell(ox + b[3], oy + b[4], oz + b[5])));
                loX = Math.min(loX, ox + b[0]);
                loY = Math.min(loY, oy + b[1]);
                loZ = Math.min(loZ, oz + b[2]);
                hiX = Math.max(hiX, ox + b[3]);
                hiY = Math.max(hiY, oy + b[4]);
                hiZ = Math.max(hiZ, oz + b[5]);
            }
            Optional<BlockRegion> occupied = boxes.isEmpty() ? Optional.empty()
                    : Optional.of(BlockRegion.between(new BlockCell(loX, loY, loZ), new BlockCell(hiX, hiY, hiZ)));
            int unread = state.length - readCount;
            SurfaceFreshness freshness = revision < observedRevision || graphStale ? SurfaceFreshness.STALE
                    : unread > 0 ? SurfaceFreshness.PARTIAL : SurfaceFreshness.CURRENT;
            // Kept in every state: a read, a drop, a change or a settled revision clears it, so a broad phase that
            // asks each tick pays the box walk once per change, not once per call.
            bounds = new SurfaceBounds(key, freshness, revision, occupied, boxes, unread);
            return bounds;
        }

        long bytes() {
            long bytes = 256 + sectionBytes + graph.bytes();
            if (sections != null) {
                bytes += 16 + 4L * sections.length + 16 + state.length;
            }
            return bytes;
        }

        SurfaceStatus status() {
            int boxSections = state == null ? 0 : state.length;
            return new SurfaceStatus(key, boxSections, readCount, boxSections - readCount - absentCount,
                    absentCount, dirtyCount, liveNodes, openNodes(), bytes(), revision, observedRevision,
                    heldSince, lastDemand, completedTick, sectionsRead, rebuilds, reopens, lastTickNanos,
                    maxTickNanos, lastRebuildNanos);
        }

        private int openNodes() {
            if (graphStale) {
                return -1;
            }
            int open = 0;
            for (SurfaceSection section : sections == null ? new SurfaceSection[0] : sections) {
                if (section == null) {
                    continue;
                }
                for (int c = 0; c < section.components; c++) {
                    int root = graph.find(section.nodeBase + c);
                    if (!graph.outside(root) && graph.open(root)) {
                        open++;
                    }
                }
            }
            return open;
        }
    }

    // -----------------------------------------------------------------
    // the air graph
    // -----------------------------------------------------------------

    /**
     * A union-find over a hull's air pockets. Each root carries whether its set is proven outside and how many of its
     * pockets' faces still touch a section not read; a set with none and not outside is proven enclosed.
     */
    static final class AirGraph {
        private int[] parent = new int[0];
        private int[] size = new int[0];
        private int[] open = new int[0];
        private boolean[] outside = new boolean[0];
        private int count;

        void clear() {
            parent = new int[0];
            size = new int[0];
            open = new int[0];
            outside = new boolean[0];
            count = 0;
        }

        int nodes() {
            return count;
        }

        long bytes() {
            return 64 + 13L * parent.length;
        }

        private void allocate(SurfaceSection section) {
            section.nodeBase = count;
            int needed = count + section.components;
            if (needed > parent.length) {
                int capacity = Math.max(needed, Math.max(64, parent.length * 2));
                parent = Arrays.copyOf(parent, capacity);
                size = Arrays.copyOf(size, capacity);
                open = Arrays.copyOf(open, capacity);
                outside = Arrays.copyOf(outside, capacity);
            }
            for (int c = 0; c < section.components; c++) {
                int node = count + c;
                parent[node] = node;
                size[node] = 1;
                open[node] = 0;
                outside[node] = false;
            }
            count = needed;
        }

        /** Seeds a newly allocated section's pockets from its faces: outside beyond the box, open toward unread. */
        private void seed(Hull hull, int index, SurfaceSection section) {
            for (int f = 0; f < SurfaceSection.FACES; f++) {
                int next = hull.neighbour(index, f);
                boolean beyond = next < 0;
                boolean unread = !beyond && hull.sections[next] == null;
                if (!beyond && !unread) {
                    continue;
                }
                for (int c = 0; c < section.components; c++) {
                    if ((section.faceMask[c] & (1 << f)) != 0) {
                        if (beyond) {
                            outside[section.nodeBase + c] = true;
                        } else {
                            open[section.nodeBase + c]++;
                        }
                    }
                }
            }
        }

        private void join(SurfaceSection low, SurfaceSection high, int axis) {
            int[] pairs = low.edges[axis];
            if (pairs == null) {
                low.join(axis, high);
                pairs = low.edges[axis];
            }
            for (int pair : pairs) {
                union(low.nodeBase + (pair >>> 16), high.nodeBase + (pair & 0xFFFF));
            }
        }

        /** Adds a newly read section to the graph in place. */
        void add(Hull hull, int index) {
            SurfaceSection section = hull.sections[index];
            allocate(section);
            seed(hull, index, section);
            for (int f = 0; f < SurfaceSection.FACES; f++) {
                int next = hull.neighbour(index, f);
                if (next < 0 || hull.sections[next] == null) {
                    continue;
                }
                SurfaceSection other = hull.sections[next];
                int opposite = f ^ 1;
                // Its pockets on the shared face counted this section as unread; they no longer do.
                for (int c = 0; c < other.components; c++) {
                    if ((other.faceMask[c] & (1 << opposite)) != 0) {
                        open[find(other.nodeBase + c)]--;
                    }
                }
                if (f % 2 == 0) {
                    join(section, other, f / 2);
                } else {
                    join(other, section, f / 2);
                }
            }
        }

        /**
         * Grows the graph in place for a section read again with only cells emptied and every neighbour read: its new
         * pockets are added and joined to its neighbours and to the old pockets they swallowed. Removing a block can
         * only join air, so every union the old pockets carried still holds; the old nodes stay as aliases until the
         * next rebuild compacts them.
         */
        void reopen(Hull hull, int index, SurfaceSection old, SurfaceSection fresh) {
            int oldBase = old.nodeBase;
            allocate(fresh);
            seed(hull, index, fresh);
            for (int cell = 0; cell < SurfaceSection.CELLS; cell++) {
                int before = old.label(cell);
                if (before != SurfaceSection.SOLID) {
                    union(oldBase + before, fresh.nodeBase + fresh.label(cell));
                }
            }
            for (int f = 0; f < SurfaceSection.FACES; f++) {
                int next = hull.neighbour(index, f);
                if (next < 0 || hull.sections[next] == null) {
                    continue;
                }
                if (f % 2 == 0) {
                    join(fresh, hull.sections[next], f / 2);
                } else {
                    join(hull.sections[next], fresh, f / 2);
                }
            }
        }

        /** Rebuilds the graph from every read section: pocket-sized, done once in a tick that re-read a section. */
        void rebuild(Hull hull) {
            count = 0;
            if (parent.length > 2 * hull.liveNodes + 64) {
                // Compact: aliases left by in-place updates are dropped, and so is the room they took.
                parent = new int[0];
                size = new int[0];
                open = new int[0];
                outside = new boolean[0];
            }
            for (int index = 0; index < hull.sections.length; index++) {
                if (hull.sections[index] != null) {
                    allocate(hull.sections[index]);
                }
            }
            for (int index = 0; index < hull.sections.length; index++) {
                SurfaceSection section = hull.sections[index];
                if (section != null) {
                    seed(hull, index, section);
                }
            }
            for (int index = 0; index < hull.sections.length; index++) {
                SurfaceSection section = hull.sections[index];
                if (section == null) {
                    continue;
                }
                for (int axis = 0; axis < 3; axis++) {
                    int next = hull.neighbour(index, axis * 2);
                    if (next >= 0 && hull.sections[next] != null) {
                        join(section, hull.sections[next], axis);
                    }
                }
            }
        }

        int find(int node) {
            while (parent[node] != node) {
                parent[node] = parent[parent[node]];
                node = parent[node];
            }
            return node;
        }

        private void union(int a, int b) {
            int ra = find(a);
            int rb = find(b);
            if (ra == rb) {
                return;
            }
            if (size[ra] < size[rb]) {
                int swap = ra;
                ra = rb;
                rb = swap;
            }
            parent[rb] = ra;
            size[ra] += size[rb];
            open[ra] += open[rb];
            outside[ra] |= outside[rb];
        }

        boolean outside(int root) {
            return outside[root];
        }

        boolean open(int root) {
            return open[root] > 0;
        }
    }
}
