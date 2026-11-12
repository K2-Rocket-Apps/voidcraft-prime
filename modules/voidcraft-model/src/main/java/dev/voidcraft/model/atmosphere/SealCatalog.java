package dev.voidcraft.model.atmosphere;

import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The table that turns an authoritative block observation into a compartment cell classification.
 *
 * <p>ADR-0006 D5 kept {@link BlockSample} to cell, type, and solid "and nothing more", and the
 * live adapter's own comment records that seal behaviour is Issue #28's decision rather than the
 * adapter's. This is that decision, expressed as data: a namespaced block type maps to a
 * {@link CellState}, and everything else about the block — hardness, component identity, health —
 * stays with the issue that owns it.
 *
 * <p>Three rules, in order:
 *
 * <ol>
 *   <li>{@link BlockTypeId#AIR} is {@link CellState#AIR}. An empty cell is open space, and no
 *       registration may change that; registering air is refused.
 *   <li>A registered type answers with its registered state. This is where hull plating, glass,
 *       bulkhead grading, vents, and door blocks are decided.
 *   <li>An unregistered type seals when the sample reports it solid, and is open otherwise. A
 *       starship hull is mostly ordinary blocks, so sealing is the honest default for something
 *       physically in the way; a sample that says a block does not obstruct is taken at its word.
 * </ol>
 *
 * <p>Doors are classified from their block alone as {@link CellState#DOOR_CLOSED}. Their live
 * open state is authoritative component state, not a block property the Ship API publishes, so
 * the topology system overlays it after this table has answered. Closed is the safe base: an
 * unobserved door seals rather than silently venting a room.
 */
public final class SealCatalog {

    private final CellState unknownSolid;
    private final Map<BlockTypeId, CellState> registered = new LinkedHashMap<>();
    private final java.util.Set<BlockTypeId> retainBreach = new java.util.LinkedHashSet<>();

    /**
     * @param unknownSolid the state an unregistered solid block produces; must not be a member
     */
    public SealCatalog(CellState unknownSolid) {
        Objects.requireNonNull(unknownSolid, "unknownSolid");
        if (unknownSolid.member()) {
            throw new IllegalArgumentException(
                    "an unregistered solid block cannot classify as a compartment member");
        }
        this.unknownSolid = unknownSolid;
    }

    /** A catalog whose unregistered solid blocks seal like ordinary plating. */
    public static SealCatalog sealingByDefault() {
        return new SealCatalog(CellState.SOLID);
    }

    /**
     * Register one block type's classification.
     *
     * <p>Registering {@link CellState#AIR} is allowed and means "this block occupies the cell but
     * does not close it" — a torch, a ladder, a run of bars. That is a deliberate per-block
     * statement, which is why it is allowed here and refused as the catalog-wide default: a hull
     * whose <em>unknown</em> blocks were all permeable would seal nothing at all.
     *
     * @param type the block type
     * @param state the cell state its presence produces
     * @throws IllegalArgumentException the type is air
     */
    public void register(BlockTypeId type, CellState state) {
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(state, "state");
        if (BlockTypeId.AIR.equals(type)) {
            throw new IllegalArgumentException("air is not classifiable: an empty cell is air");
        }
        registered.put(type, state);
    }

    /**
     * The registered classification of a block type.
     *
     * @param type the block type
     * @return the state, or empty when the type falls through to the default
     */
    public Optional<CellState> registrationOf(BlockTypeId type) {
        return Optional.ofNullable(registered.get(Objects.requireNonNull(type, "type")));
    }

    /**
     * Registers a block that seals its cell like a solid but does not repair the breach there (ADR-0148): an
     * emergency breach field. The cell keeps its durable breach identity while the field holds it, so when the field
     * goes down the room vents through the breach again rather than merging with the exterior as authored air.
     *
     * @param type the block type
     */
    public void registerBreachSeal(BlockTypeId type) {
        register(type, CellState.SOLID);
        retainBreach.add(type);
    }

    /**
     * Whether a block seals a breach without repairing it.
     *
     * @param type the block type
     * @return true for a type registered with {@link #registerBreachSeal}
     */
    public boolean retainsBreach(BlockTypeId type) {
        return retainBreach.contains(java.util.Objects.requireNonNull(type, "type"));
    }

    /** How many block types are registered. */
    public int size() {
        return registered.size();
    }

    /**
     * Classify one authoritative block observation.
     *
     * @param sample what the cell contains
     * @return the cell state the mirror should hold
     */
    public CellState classify(BlockSample sample) {
        Objects.requireNonNull(sample, "sample");
        if (BlockTypeId.AIR.equals(sample.type())) {
            return CellState.AIR;
        }
        CellState known = registered.get(sample.type());
        if (known != null) {
            return known;
        }
        return sample.solid() ? unknownSolid : CellState.AIR;
    }
}
