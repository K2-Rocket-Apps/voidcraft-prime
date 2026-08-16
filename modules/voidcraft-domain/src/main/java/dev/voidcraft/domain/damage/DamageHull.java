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
import java.util.Optional;
import java.util.Set;

/**
 * In-memory occupancy for the Issue #23 prototype. Production #24 reads {@code ShipBlockPort}.
 *
 * <p>Sampling a non-resident cell returns {@code REGION_NOT_RESIDENT} so the pipeline can defer
 * the whole interaction. The hull never scans every cell; callers name the cells they walk, and
 * a component's health is reached through a key index rather than a sweep over every occupant.
 */
public final class DamageHull {

    private final ShipHandle handle;
    private final Map<BlockCell, BlockTypeId> blocks = new LinkedHashMap<>();
    private final Map<BlockCell, List<DamageOccupant>> occupants = new LinkedHashMap<>();
    /** Cell of each placed component, so a health write is a lookup and not a sweep. */
    private final Map<ComponentKey, BlockCell> occupantCells = new LinkedHashMap<>();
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

    /**
     * Place one component. A key may only be placed once: a second placement would leave the key
     * index disagreeing with the per-cell lists.
     *
     * @param occupant the component and its ship-local cell
     */
    public void placeOccupant(DamageOccupant occupant) {
        Objects.requireNonNull(occupant, "occupant");
        BlockCell previous = occupantCells.putIfAbsent(occupant.key(), occupant.cell());
        if (previous != null) {
            throw new IllegalArgumentException(
                    "component " + occupant.key().value() + " is already placed at " + previous);
        }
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
     * The committed type at a cell, without counting a sample and without a residency check. Used
     * by the commit path to record what it is about to overwrite.
     *
     * @param cell the cell
     * @return the type, air when empty
     */
    public BlockTypeId typeAt(BlockCell cell) {
        return blocks.getOrDefault(Objects.requireNonNull(cell, "cell"), BlockTypeId.AIR);
    }

    /**
     * The committed health of a placed component.
     *
     * @param key the component
     * @return its health, empty when the component is not placed on this hull
     */
    public Optional<ComponentHealth> healthOf(ComponentKey key) {
        Objects.requireNonNull(key, "key");
        BlockCell cell = occupantCells.get(key);
        if (cell == null) {
            return Optional.empty();
        }
        for (DamageOccupant occupant : occupants.getOrDefault(cell, List.of())) {
            if (occupant.key().equals(key)) {
                return Optional.of(occupant.health());
            }
        }
        return Optional.empty();
    }

    /**
     * Apply a block type change. Callers that need rollback record {@link #typeAt} first.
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
        BlockCell cell = occupantCells.get(key);
        if (cell == null) {
            return;
        }
        List<DamageOccupant> list = occupants.get(cell);
        if (list == null) {
            return;
        }
        for (int i = 0; i < list.size(); i++) {
            DamageOccupant occupant = list.get(i);
            if (occupant.key().equals(key)) {
                list.set(i, new DamageOccupant(key, cell, health));
                return;
            }
        }
    }

    public int occupiedCount() {
        return blocks.size();
    }
}
