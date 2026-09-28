package dev.voidcraft.domain.gravity;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The artificial-gravity generator (ADR-0079): the deck plating and inertial dampers that keep a
 * crew standing on the deck when their ship rolls, pitches, turns or accelerates.
 *
 * <p>One placed block is one component. It is a continuous power load, like a sensor array or a
 * hull camera; a generator that is not served watts projects no field, and the crew inside it are
 * back under the world's gravity.
 */
public final class GravityGeneratorTypes {

    /** The component one placed generator authors. */
    public static final ComponentTypeId GENERATOR = new ComponentTypeId("voidcraft", "gravity/generator");

    /** Capability the field is read through, so generators are never found by scanning. */
    public static final CapabilityId GENERATOR_CAPABILITY = new CapabilityId("voidcraft", "gravity/generator");

    /** The block that authors a generator. */
    public static final BlockTypeId GENERATOR_BLOCK = new BlockTypeId("voidcraft", "gravity_generator");

    /**
     * The standard generator: a field 48 blocks in radius for 10 W. Small enough a draw that the
     * Endeavour's capped core carries two, large enough a field that two cover her whole length.
     */
    public static final GravityGeneratorTuning TUNING = new GravityGeneratorTuning(48, 10);

    private GravityGeneratorTypes() {
    }

    /**
     * @param typeId a component type
     * @return the generator tuning when the type is a gravity generator
     */
    public static Optional<GravityGeneratorTuning> tuningOf(ComponentTypeId typeId) {
        return GENERATOR.equals(Objects.requireNonNull(typeId, "typeId")) ? Optional.of(TUNING) : Optional.empty();
    }

    /** @return the generator's descriptor, with no private extension payload */
    public static ComponentTypeDescriptor descriptor() {
        return ComponentTypeDescriptor.withoutExtension(GENERATOR, Set.of(GENERATOR_CAPABILITY));
    }

    /**
     * Adds the generator descriptor to a shared catalog.
     *
     * @param catalog component catalog owned by the composition root
     */
    public static void registerInto(ComponentTypeCatalog catalog) {
        Objects.requireNonNull(catalog, "catalog").register(descriptor());
    }
}
