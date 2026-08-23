package dev.voidcraft.domain.atmosphere;

import dev.voidcraft.model.atmosphere.CellState;
import dev.voidcraft.model.atmosphere.CellSubstance;
import dev.voidcraft.model.atmosphere.CellWrite;
import dev.voidcraft.model.atmosphere.CompartmentSnapshot;
import dev.voidcraft.model.atmosphere.RegionKey;
import dev.voidcraft.model.atmosphere.RegionState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Game-thread owner of one ship's authoritative cell mirror.
 *
 * <p>Regions are immutable values, so every write replaces one region reference and bumps the
 * version; a snapshot is a shallow copy of the map. A region whose last non-air cell clears is
 * removed, which is what keeps "unstored means vacuum" true and keeps memory proportional to
 * authored structure rather than to the ship's bounding box.
 */
public final class CompartmentGrid {

    private final ShipKey ship;
    private final LinkedHashMap<RegionKey, RegionState> regions = new LinkedHashMap<>();
    private long version = 1L;
    private RegionBounds bounds;

    public CompartmentGrid(ShipKey ship) {
        this.ship = Objects.requireNonNull(ship, "ship");
    }

    /**
     * Rebuild a grid from a snapshot, for a worker or a reload.
     *
     * @param snapshot the immutable copy
     * @return a new grid at the snapshot's version
     */
    public static CompartmentGrid fromSnapshot(CompartmentSnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        CompartmentGrid grid = new CompartmentGrid(snapshot.ship());
        grid.regions.putAll(snapshot.regions());
        grid.version = snapshot.topologyVersion();
        grid.recomputeBounds();
        return grid;
    }

    public ShipKey ship() {
        return ship;
    }

    /** The version, bumped by every effective write. */
    public long version() {
        return version;
    }

    /**
     * One cell's state; air when the cell's region is unstored.
     *
     * @param cell the ship-local cell
     * @return the state
     */
    public CellState stateAt(BlockCell cell) {
        RegionState region = regions.get(RegionKey.of(cell));
        if (region == null) {
            return CellState.AIR;
        }
        return region.stateAt(RegionKey.indexOf(cell));
    }

    /**
     * One cell's substance; air when the cell's region is unstored.
     *
     * @param cell the ship-local cell
     * @return the substance
     */
    public CellSubstance substanceAt(BlockCell cell) {
        RegionState region = regions.get(RegionKey.of(cell));
        if (region == null) {
            return CellSubstance.AIR;
        }
        return region.substanceAt(RegionKey.indexOf(cell));
    }

    /**
     * Apply one write.
     *
     * @param write the change
     * @return the previous state; the version is unchanged when the write was a no-op
     */
    public CellState apply(CellWrite write) {
        Objects.requireNonNull(write, "write");
        RegionKey key = RegionKey.of(write.cell());
        int index = RegionKey.indexOf(write.cell());
        RegionState before = regions.getOrDefault(key, RegionState.allAir());
        CellState previous = before.stateAt(index);
        if (previous.equals(write.state())) {
            return previous;
        }
        RegionState after = before.with(index, write.state());
        if (after.empty()) {
            regions.remove(key);
            recomputeBounds();
        } else {
            boolean grew = !regions.containsKey(key);
            regions.put(key, after);
            if (grew) {
                growBounds(key);
            }
        }
        version++;
        return previous;
    }

    /** Stored regions, unmodifiable and insertion-stable. */
    public Map<RegionKey, RegionState> regions() {
        return Collections.unmodifiableMap(regions);
    }

    /**
     * One stored region.
     *
     * @param key the region
     * @return the state, or the shared all-air region when unstored
     */
    public RegionState region(RegionKey key) {
        return regions.getOrDefault(Objects.requireNonNull(key, "key"), RegionState.allAir());
    }

    /** Whether a region is stored. */
    public boolean stored(RegionKey key) {
        return regions.containsKey(key);
    }

    /** Occupied regions: the job-input size ADR-0003 bounds. */
    public int occupiedRegionCount() {
        return regions.size();
    }

    /** The stored-region box, or empty for a grid with no structure at all. */
    public Optional<RegionBounds> bounds() {
        return Optional.ofNullable(bounds);
    }

    /** An immutable copy for one asynchronous job. */
    public CompartmentSnapshot snapshot() {
        return new CompartmentSnapshot(ship, version, regions);
    }

    /**
     * Detach a set of regions, for a ship split. The removed states are returned so the caller
     * can attach them to a successor grid; the version bumps once when anything moved.
     *
     * @param moved the regions to remove
     * @return the removed regions and their states
     */
    public Map<RegionKey, RegionState> detachRegions(Iterable<RegionKey> moved) {
        Objects.requireNonNull(moved, "moved");
        LinkedHashMap<RegionKey, RegionState> detached = new LinkedHashMap<>();
        for (RegionKey key : moved) {
            RegionState state = regions.remove(key);
            if (state != null) {
                detached.put(key, state);
            }
        }
        if (!detached.isEmpty()) {
            version++;
            recomputeBounds();
        }
        return detached;
    }

    /**
     * Attach detached regions, for the successor side of a ship split.
     *
     * @param attached regions detached from another grid
     */
    public void attachRegions(Map<RegionKey, RegionState> attached) {
        Objects.requireNonNull(attached, "attached");
        if (attached.isEmpty()) {
            return;
        }
        for (Map.Entry<RegionKey, RegionState> entry : attached.entrySet()) {
            if (regions.containsKey(entry.getKey())) {
                throw new IllegalArgumentException(
                        "region " + entry.getKey() + " is already stored");
            }
            if (entry.getValue().empty()) {
                throw new IllegalArgumentException(
                        "region " + entry.getKey() + " is all air and must not be stored");
            }
            regions.put(entry.getKey(), entry.getValue());
            growBounds(entry.getKey());
        }
        version++;
    }

    private void growBounds(RegionKey key) {
        if (bounds == null) {
            bounds = new RegionBounds(key.x(), key.y(), key.z(), key.x(), key.y(), key.z());
            return;
        }
        bounds = new RegionBounds(
                Math.min(bounds.minX(), key.x()),
                Math.min(bounds.minY(), key.y()),
                Math.min(bounds.minZ(), key.z()),
                Math.max(bounds.maxX(), key.x()),
                Math.max(bounds.maxY(), key.y()),
                Math.max(bounds.maxZ(), key.z()));
    }

    private void recomputeBounds() {
        bounds = null;
        for (RegionKey key : regions.keySet()) {
            growBounds(key);
        }
    }
}
