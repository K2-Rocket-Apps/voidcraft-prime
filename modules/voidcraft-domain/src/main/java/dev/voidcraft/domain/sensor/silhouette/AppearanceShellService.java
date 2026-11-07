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
import dev.voidcraft.model.transporter.HullAppearanceShell;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Every contact's appearance shell, built only for hulls an operator is asking about (ADR-0154 D3, plan section 6.6),
 * as {@link HullSilhouetteService} builds ADR-0134's silhouettes: on demand, a few sections a tick, read on the server
 * thread through {@link ShipBlockPort#readSection}, folded into a BETTER and a DEEP {@link AppearanceGrid} as they are
 * read, so a scan never holds a copy of the hull. A hull nobody asks about for {@link #FORGET_TICKS} is forgotten, at
 * most {@link #MAX_SHIPS} are held, and a hull is scanned again after a structure change, no sooner than
 * {@link #REFRESH_TICKS} after the last scan. A hull replaced by a new incarnation starts again. Game thread only.
 */
@CalledOn(ThreadRole.GAME)
public final class AppearanceShellService implements ShipStructureListener {

    /** Sections read a tick, across every hull. */
    public static final int SECTIONS_PER_TICK = 16;
    /** The least time between two scans of one hull: five seconds. */
    public static final int REFRESH_TICKS = 100;
    /** How long a hull nobody asks about is kept: thirty seconds. */
    public static final int FORGET_TICKS = 600;
    /** The most hulls held at once. */
    public static final int MAX_SHIPS = 8;

    /**
     * The shells of one hull from one scan.
     *
     * @param revision which scan of this hull, from 1
     * @param better the BETTER shell, classes only
     * @param deep the DEEP shell, allow-listed block ids, without an orientation (the sender adds it while a lock is
     *     held)
     */
    public record Shells(long revision, HullAppearanceShell better, HullAppearanceShell deep) {

        public Shells {
            Objects.requireNonNull(better, "better");
            Objects.requireNonNull(deep, "deep");
        }
    }

    private final ShipDirectory directory;
    private final ShipBlockPort blocks;
    private final Map<ShipKey, Hull> hulls = new LinkedHashMap<>(16, 0.75f, true);
    private int roundRobin;
    private long sectionsRead;

    /**
     * @param directory resolves a ship's key to its live handle
     * @param blocks reads its sections
     */
    public AppearanceShellService(ShipDirectory directory, ShipBlockPort blocks) {
        this.directory = Objects.requireNonNull(directory, "directory");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
    }

    /**
     * Asks for a hull's shells, now and for {@link #FORGET_TICKS} after.
     *
     * @param ship the hull
     * @param now this tick
     */
    public void demand(ShipKey ship, TickStamp now) {
        Objects.requireNonNull(ship, "ship");
        Hull hull = hulls.get(ship);
        if (hull == null) {
            if (hulls.size() >= MAX_SHIPS && !evictOne(now)) {
                return;
            }
            hull = new Hull();
            hulls.put(ship, hull);
        }
        hull.lastDemand = now.tick();
    }

    /**
     * @param ship a hull
     * @return its last finished shells, if any
     */
    public Optional<Shells> shells(ShipKey ship) {
        Hull hull = hulls.get(Objects.requireNonNull(ship, "ship"));
        return hull == null ? Optional.empty() : Optional.ofNullable(hull.built);
    }

    @Override
    public void onStructureChanged(ShipStructureChange change) {
        Hull hull = hulls.get(change.ship().ship());
        if (hull != null) {
            hull.stale = true;
            if (hull.scan != null) {
                hull.scan.changedWhileScanning = true;
            }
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
            if (hull.scan != null || hull.stale && now.tick() - hull.lastScanned >= REFRESH_TICKS) {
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

    /** @return hulls held now */
    public int held() {
        return hulls.size();
    }

    /** @return sections read since the server started */
    public long sectionsRead() {
        return sectionsRead;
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
                hull.built = null;
            }
            hull.epoch = epoch;
            ShipResult<BlockRegion> extent = blocks.extentOf(handle.orElseThrow());
            if (!extent.isAvailable() || !blocks.supportsSectionReads()) {
                hull.lastScanned = now.tick();
                return budget;
            }
            hull.scan = new Scan(handle.orElseThrow(), extent.orElseThrow());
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
            scan.better.accept(section.orElseThrow());
            scan.deep.accept(section.orElseThrow());
            scan.advance();
        }
        if (scan.done()) {
            hull.revision++;
            long target = ship.value();
            hull.built = new Shells(hull.revision, scan.better.shell(target, hull.revision, Optional.empty()),
                    scan.deep.shell(target, hull.revision, Optional.empty()));
            hull.lastScanned = now.tick();
            hull.stale = scan.changedWhileScanning;
            hull.scan = null;
        }
        return budget;
    }

    private boolean evictOne(TickStamp now) {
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

    private static final class Hull {
        long lastDemand;
        boolean stale = true;
        long lastScanned = Long.MIN_VALUE / 2;
        ShipEpoch epoch;
        long revision;
        Shells built;
        Scan scan;
    }

    private static final class Scan {
        final ShipHandle handle;
        final AppearanceGrid better;
        final AppearanceGrid deep;
        final int minY;
        final int minZ;
        final int maxX;
        final int maxY;
        final int maxZ;
        final int minX;
        int sx;
        int sy;
        int sz;
        boolean changedWhileScanning;

        Scan(ShipHandle handle, BlockRegion extent) {
            this.handle = handle;
            this.better = new AppearanceGrid(extent, false);
            this.deep = new AppearanceGrid(extent, true);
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
}
