package dev.voidcraft.domain.gravity;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.gravity.GravityFieldRatings;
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
     * The classes a generator is built in (ADR-0070): standard, and capital for a capital hull.
     * {@code voidcraft:gravity_generator_capital} authors the same component in the capital class.
     */
    public static final Set<ComponentGrade> GRADES = ComponentGrade.standardAndCapital();

    /**
     * The standard generator: a field 48 blocks in radius for 10 W. Small enough a draw that the
     * Endeavour's capped core carries two, large enough a field that two cover her whole length.
     */
    public static final GravityGeneratorTuning TUNING = tuningFor(ComponentGrade.STANDARD);

    /**
     * A generator's tuning in one class, from {@link GravityFieldRatings}: 48 blocks for 10 W standard,
     * 96 blocks for 40 W capital.
     *
     * @param grade a class in {@link #GRADES}
     * @return its tuning
     */
    public static GravityGeneratorTuning tuningFor(ComponentGrade grade) {
        return new GravityGeneratorTuning(GravityFieldRatings.radiusBlocks(grade),
                GravityFieldRatings.powerDrawWatts(grade));
    }

    private GravityGeneratorTypes() {
    }

    /**
     * @param record a live component
     * @return the generator tuning in the record's class when it is a gravity generator
     */
    public static Optional<GravityGeneratorTuning> tuningOf(ComponentRecord record) {
        Objects.requireNonNull(record, "record");
        return GENERATOR.equals(record.typeId()) && GRADES.contains(record.grade())
                ? Optional.of(tuningFor(record.grade())) : Optional.empty();
    }

    /** @return the generator's descriptor, with no private extension payload */
    public static ComponentTypeDescriptor descriptor() {
        return ComponentTypeDescriptor.withoutExtension(GENERATOR, Set.of(GENERATOR_CAPABILITY))
                .withSupportedGrades(GRADES);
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
