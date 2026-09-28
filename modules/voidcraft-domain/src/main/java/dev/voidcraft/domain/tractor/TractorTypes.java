package dev.voidcraft.domain.tractor;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.tractor.TractorTuning;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The tractor emitter component type ADR-0072 registers, its capability, its block, and its class.
 *
 * <p>One type ships: the standard emitter. The owner's LIGHT and CAPITAL classes arrive with the
 * component-class work that lets a placed block carry a grade; each is then one more type id here,
 * one more {@link TractorTuning} constant, and one more arm of {@link #tuningOf}. Everything that
 * simulates a tractor reads the emitter's tuning through {@link #tuningOf}, never a constant.
 */
public final class TractorTypes {

    /** The standard tractor emitter. */
    public static final ComponentTypeId EMITTER = new ComponentTypeId("voidcraft", "tractor/emitter");

    /** Declared by every tractor emitter type; what {@code TractorSystem} and the allocator query by. */
    public static final CapabilityId TRACTOR_EMITTER = new CapabilityId("voidcraft", "tractor/emitter");

    /** The block a placed standard emitter is. */
    public static final BlockTypeId EMITTER_BLOCK = new BlockTypeId("voidcraft", "tractor_emitter");

    private TractorTypes() {
    }

    /**
     * The class an emitter type is tuned to.
     *
     * @param typeId a component type
     * @return its tuning, empty for a type that is not a tractor emitter
     */
    public static Optional<TractorTuning> tuningOf(ComponentTypeId typeId) {
        Objects.requireNonNull(typeId, "typeId");
        return EMITTER.equals(typeId) ? Optional.of(TractorTuning.STANDARD) : Optional.empty();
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

    /** @return the standard emitter's descriptor, with its required extension */
    public static ComponentTypeDescriptor emitterDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                EMITTER, Set.of(TRACTOR_EMITTER), new TractorEmitterExtensionCodec(EMITTER));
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
