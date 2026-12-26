package dev.voidcraft.domain.hullfield;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.OpenCells;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.hullfield.HullFieldTuning;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The hull field emitter component (Issue #548, ADR-0148): one placed block that polarizes the exterior hull
 * around it, projects emergency breach fields over holes it covers, and stiffens the hull against tractors.
 *
 * <p>One type, three classes (ADR-0070): {@code voidcraft:hull_field_emitter_light}, {@code hull_field_emitter} and
 * {@code hull_field_emitter_capital} each author the same {@link #EMITTER} component with the grade their block id
 * names. It carries no extension: every piece of its runtime state (coverage, charge, heat, the fields it holds) is
 * {@code HullFieldSystem}'s, keyed by the component, so a rotation or a class swap is a new emitter as ADR-0046 D4
 * says it should be.
 *
 * <p>It is a power load in the same-tick transient idiom shield emitters and tractor emitters use: an emitter with
 * nothing to do declares nothing.
 */
public final class HullFieldTypes {

    /** The hull field emitter, in every class. */
    public static final ComponentTypeId EMITTER = new ComponentTypeId("voidcraft", "defense/hull_field_emitter");

    /** Declared by every hull field emitter; what the field system and the power allocator query by. */
    public static final CapabilityId HULL_FIELD = new CapabilityId("voidcraft", "defense/hull_field");

    /** The block a placed standard emitter is. */
    public static final BlockTypeId EMITTER_BLOCK = new BlockTypeId("voidcraft", "hull_field_emitter");

    /** Every class an emitter is built in. */
    public static final Set<ComponentGrade> GRADES = ComponentGrade.all();

    /** The block a placed light emitter is. */
    public static final BlockTypeId EMITTER_LIGHT_BLOCK = GradedBlocks.variant(EMITTER_BLOCK, ComponentGrade.LIGHT);

    /** The block a placed capital emitter is. */
    public static final BlockTypeId EMITTER_CAPITAL_BLOCK =
            GradedBlocks.variant(EMITTER_BLOCK, ComponentGrade.CAPITAL);

    /**
     * The emergency breach field block: placed only by {@code HullFieldSystem} into the cells of a hole it seals,
     * never by a player and never as an item. It authors no component, and a hit passes through it
     * ({@code MaterialCatalog.registerPassThrough}): what a hit does to a field is decided against the field's own
     * integrity before the damage walk.
     */
    public static final BlockTypeId BREACH_FIELD_BLOCK = new BlockTypeId("voidcraft", "breach_field");

    /**
     * Whether a cell that holds this block is a hole all the same: a breach field stands in it, or water, lava or fire
     * got into it by itself.
     *
     * @param type the block
     * @return true for a breach field and for what {@link OpenCells} calls a filling; false for air
     */
    public static boolean leavesAHole(BlockTypeId type) {
        return BREACH_FIELD_BLOCK.equals(type) || OpenCells.FILLINGS.contains(type);
    }

    /** The {@code phase} block-state property every breach field block carries. */
    public static final String PHASE_PROPERTY = "phase";

    private HullFieldTypes() {
    }

    /**
     * The tuning one emitter runs at, from its record's grade.
     *
     * @param record a component
     * @return its tuning, empty for a component that is not a hull field emitter
     */
    public static Optional<HullFieldTuning> tuningOf(ComponentRecord record) {
        Objects.requireNonNull(record, "record");
        return EMITTER.equals(record.typeId()) && GRADES.contains(record.grade())
                ? Optional.of(HullFieldTuning.forGrade(record.grade())) : Optional.empty();
    }

    /**
     * Whether a type is the hull field emitter.
     *
     * @param typeId a component type
     * @return true for the emitter in any class
     */
    public static boolean isEmitter(ComponentTypeId typeId) {
        return EMITTER.equals(typeId);
    }

    /**
     * Whether a block is a placed emitter, in any class.
     *
     * @param block the block type
     * @return true for the three emitter blocks
     */
    public static boolean isEmitterBlock(BlockTypeId block) {
        return GradedBlocks.isVariantOf(block, EMITTER_BLOCK, GRADES);
    }

    /** @return the emitter's descriptor, in every class */
    public static ComponentTypeDescriptor descriptor() {
        return ComponentTypeDescriptor.withoutExtension(EMITTER, Set.of(HULL_FIELD)).withSupportedGrades(GRADES);
    }

    /**
     * Registers the emitter type.
     *
     * @param catalog the catalog to extend
     */
    public static void registerInto(ComponentTypeCatalog catalog) {
        Objects.requireNonNull(catalog, "catalog").register(descriptor());
    }
}
