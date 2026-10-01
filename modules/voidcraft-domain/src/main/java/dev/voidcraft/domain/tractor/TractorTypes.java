package dev.voidcraft.domain.tractor;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.tractor.TractorTuning;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The tractor emitter component type ADR-0072 registers, its capability, its blocks, and its classes.
 *
 * <p>One type, three classes (ADR-0070, ADR-0081 D1): a light, standard or capital emitter is the same
 * {@link #EMITTER} component with a different {@link ComponentGrade} on its record, placed as
 * {@code voidcraft:tractor_emitter_light}, {@code voidcraft:tractor_emitter} or
 * {@code voidcraft:tractor_emitter_capital}. Everything that simulates a tractor reads the emitter's
 * tuning through {@link #tuningOf(ComponentRecord)}, never a constant, so the class is decided in one
 * place.
 */
public final class TractorTypes {

    /** The tractor emitter, in every class. */
    public static final ComponentTypeId EMITTER = new ComponentTypeId("voidcraft", "tractor/emitter");

    /** Declared by every tractor emitter type; what {@code TractorSystem} and the allocator query by. */
    public static final CapabilityId TRACTOR_EMITTER = new CapabilityId("voidcraft", "tractor/emitter");

    /** The block a placed standard emitter is. */
    public static final BlockTypeId EMITTER_BLOCK = new BlockTypeId("voidcraft", "tractor_emitter");

    /** Every class a tractor emitter is built in. */
    public static final Set<ComponentGrade> GRADES = ComponentGrade.all();

    /** The block a placed light emitter is: {@code voidcraft:tractor_emitter_light}. */
    public static final BlockTypeId EMITTER_LIGHT_BLOCK = GradedBlocks.variant(EMITTER_BLOCK, ComponentGrade.LIGHT);

    /** The block a placed capital emitter is: {@code voidcraft:tractor_emitter_capital}. */
    public static final BlockTypeId EMITTER_CAPITAL_BLOCK =
            GradedBlocks.variant(EMITTER_BLOCK, ComponentGrade.CAPITAL);

    private TractorTypes() {
    }

    /**
     * The standard class of an emitter type: what a type is before a grade is known.
     *
     * @param typeId a component type
     * @return its standard tuning, empty for a type that is not a tractor emitter
     */
    public static Optional<TractorTuning> tuningOf(ComponentTypeId typeId) {
        Objects.requireNonNull(typeId, "typeId");
        return EMITTER.equals(typeId) ? Optional.of(TractorTuning.STANDARD) : Optional.empty();
    }

    /**
     * The class an emitter type is tuned to in one grade.
     *
     * @param typeId a component type
     * @param grade the grade its record carries
     * @return its tuning, empty for a type that is not a tractor emitter
     */
    public static Optional<TractorTuning> tuningOf(ComponentTypeId typeId, ComponentGrade grade) {
        Objects.requireNonNull(grade, "grade");
        return tuningOf(typeId).map(standard -> tuningOf(grade));
    }

    /**
     * The class one emitter is tuned to, from its record's grade.
     *
     * @param record a component
     * @return its tuning, empty for a component that is not a tractor emitter
     */
    public static Optional<TractorTuning> tuningOf(ComponentRecord record) {
        Objects.requireNonNull(record, "record");
        return tuningOf(record.typeId(), record.grade());
    }

    /**
     * The tuning of one class.
     *
     * @param grade the class
     * @return {@link TractorTuning#LIGHT}, {@link TractorTuning#STANDARD} or {@link TractorTuning#CAPITAL}
     */
    public static TractorTuning tuningOf(ComponentGrade grade) {
        return TractorTuning.forGrade(grade);
    }

    /**
     * Whether a type is a tractor emitter.
     *
     * @param typeId a component type
     * @return true for every registered emitter class
     */
    public static boolean isEmitter(ComponentTypeId typeId) {
        return tuningOf(typeId).isPresent();
    }

    /** @return the emitter's descriptor, with its required extension, in every class */
    public static ComponentTypeDescriptor emitterDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                EMITTER, Set.of(TRACTOR_EMITTER), new TractorEmitterExtensionCodec(EMITTER))
                .withSupportedGrades(GRADES);
    }

    /** @return a catalog holding only the tractor types */
    public static ComponentTypeCatalog catalog() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        registerInto(catalog);
        return catalog;
    }

    /**
     * Registers every tractor emitter type.
     *
     * @param catalog the catalog to extend
     */
    public static void registerInto(ComponentTypeCatalog catalog) {
        catalog.register(emitterDescriptor());
    }
}
