package dev.voidcraft.domain.damage;

import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.damage.DamageFault;
import dev.voidcraft.model.damage.DamageFaultCode;
import dev.voidcraft.model.damage.DamageOccupant;
import dev.voidcraft.model.damage.DamageResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * In-memory occupancy for the Issue #23 prototype. Production #24 reads {@code ShipBlockPort}.
 *
 * <p>Sampling a non-resident cell returns {@code REGION_NOT_RESIDENT} so the pipeline can defer
 * the whole interaction. The hull never scans every cell; callers name the cells they walk.
 */
public final class DamageHull {

    private final ShipHandle handle;
    private final Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
    private final Map<BlockCell, List<DamageOccupant>> occupants = new LinkedHashMap<>();
    private final Set<BlockCell> nonResident = new java.util.LinkedHashSet<>();
    private boolean loaded = true;
    private int sampleCount;

    /**
     * @param handle the incarnation this occupancy belongs to
     */
    public DamageHull(ShipHandle handle) {
        this.handle = Objects.requireNonNull(handle, "handle");
    }

    public ShipHandle handle() {
        return handle;
    }

    public boolean loaded() {
        return loaded;
    }

    public void setLoaded(boolean loaded) {
        this.loaded = loaded;
    }

    /**
     * How many times {@link #sample} has been called. The CLIENT origin gate uses this to prove
     * it refused before any hull read.
     *
     * @return the sample count
     */
    public int sampleCount() {
        return sampleCount;
    }

    public void put(BlockCell cell, BlockTypeId type) {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(type, "type");
        if (type.equals(BlockTypeId.AIR)) {
            blocks.remove(cell);
        } else {
            blocks.put(cell, type);
        }
    }

    public void markNonResident(BlockCell cell) {
        nonResident.add(Objects.requireNonNull(cell, "cell"));
    }

    public void markResident(BlockCell cell) {
        nonResident.remove(Objects.requireNonNull(cell, "cell"));
    }

    public void placeOccupant(DamageOccupant occupant) {
        Objects.requireNonNull(occupant, "occupant");
        occupants.computeIfAbsent(occupant.cell(), ignored -> new ArrayList<>()).add(occupant);
    }

    /**
     * Occupants at a cell, empty when none.
     *
     * @param cell the cell
     * @return the occupants
     */
    public List<DamageOccupant> occupantsAt(BlockCell cell) {
        List<DamageOccupant> found = occupants.get(Objects.requireNonNull(cell, "cell"));
        return found == null ? List.of() : List.copyOf(found);
    }

    /**
     * One named cell. Never walks the ship.
     *
     * @param cell the cell
     * @return the sample, or {@code REGION_NOT_RESIDENT} / {@code SHIP_NOT_LOADED}
     */
    public DamageResult<BlockSample> sample(BlockCell cell) {
        Objects.requireNonNull(cell, "cell");
        sampleCount++;
        if (!loaded) {
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.SHIP_NOT_LOADED, handle));
        }
        if (nonResident.contains(cell)) {
            return DamageResult.unavailable(DamageFault.of(DamageFaultCode.REGION_NOT_RESIDENT, handle));
        }
        BlockTypeId type = blocks.getOrDefault(cell, BlockTypeId.AIR);
        return DamageResult.of(new BlockSample(cell, type, !type.equals(BlockTypeId.AIR)));
    }

    /**
     * Whether a resident cell currently holds a solid block. Empty when the cell is not resident.
     *
     * @param cell the cell
     * @return occupied, empty, or unknown
     */
    public DamageResult<Boolean> occupied(BlockCell cell) {
        DamageResult<BlockSample> sample = sample(cell);
        return sample.map(BlockSample::solid);
    }

    /**
     * Replace occupancy with the snapshot. Used to keep P8 atomic when a later step fails.
     *
     * @param snapshot the occupancy to restore
     */
    public void restore(Snapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        blocks.clear();
        blocks.putAll(snapshot.blocks);
        occupants.clear();
        for (Map.Entry<BlockCell, List<DamageOccupant>> entry : snapshot.occupants.entrySet()) {
            occupants.put(entry.getKey(), new ArrayList<>(entry.getValue()));
        }
    }

    public Snapshot snapshot() {
        Map<BlockCell, List<DamageOccupant>> copied = new LinkedHashMap<>();
        for (Map.Entry<BlockCell, List<DamageOccupant>> entry : occupants.entrySet()) {
            copied.put(entry.getKey(), new ArrayList<>(entry.getValue()));
        }
        return new Snapshot(new LinkedHashMap<>(blocks), copied);
    }

    /**
     * Apply a block type change. Callers must snapshot first if they need rollback.
     *
     * @param cell the cell
     * @param type the new type, or air to empty
     */
    public void applyBlock(BlockCell cell, BlockTypeId type) {
        put(cell, type);
    }

    /**
     * Replace one occupant's health, preserving key and cell.
     *
     * @param key the component
     * @param health the new health
     */
    public void applyHealth(ComponentKey key, ComponentHealth health) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(health, "health");
        for (Map.Entry<BlockCell, List<DamageOccupant>> entry : occupants.entrySet()) {
            List<DamageOccupant> list = entry.getValue();
            for (int i = 0; i < list.size(); i++) {
                DamageOccupant occupant = list.get(i);
                if (occupant.key().equals(key)) {
                    list.set(i, new DamageOccupant(key, occupant.cell(), health));
                    return;
                }
            }
        }
    }

    public int occupiedCount() {
        return blocks.size();
    }

    /** Immutable occupancy copy for rollback. */
    public static final class Snapshot {
        private final Map<BlockCell, BlockTypeId> blocks;
        private final Map<BlockCell, List<DamageOccupant>> occupants;

        private Snapshot(
                Map<BlockCell, BlockTypeId> blocks, Map<BlockCell, List<DamageOccupant>> occupants) {
            this.blocks = blocks;
            this.occupants = occupants;
        }
    }
}
