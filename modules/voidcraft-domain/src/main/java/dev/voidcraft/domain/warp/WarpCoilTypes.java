package dev.voidcraft.domain.warp;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.domain.component.DiscoveredComponent;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.topology.InvalidationTopic;
import dev.voidcraft.model.warp.WarpCoilRatings;
import dev.voidcraft.model.warp.WarpCoilRatings.CoilTuning;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The warp coil (Issue #43, ADR-0171 D2): the ship's warp drive. One placed block is one component, a power load that
 * draws only what the warp drive reserves for it on a tick (charging the field, or sustaining the bubble in transit),
 * the same same-tick transient idiom transporters and tractor emitters use. An idle coil is not a load. The ship's
 * reactors are her warp core; the coils turn their power into the field.
 *
 * <p>Three classes (ADR-0070): a light coil is small-hull equipment, slow and modest; a standard coil is the
 * Endeavour-class drive; a capital coil drives a capital hull faster for four times the watts.
 */
public final class WarpCoilTypes {

    /** The component one placed coil authors. */
    public static final ComponentTypeId COIL = new ComponentTypeId("voidcraft", "warp/coil");

    /** Capability the drive reads its coils through, so they are never found by scanning. */
    public static final CapabilityId COIL_CAPABILITY = new CapabilityId("voidcraft", "warp/coil");

    /** The block that authors a standard coil; {@code _light} and {@code _capital} author the other classes. */
    public static final BlockTypeId COIL_BLOCK = new BlockTypeId("voidcraft", "warp_coil");

    /** Every class a coil is built in. */
    public static final Set<ComponentGrade> GRADES = ComponentGrade.all();

    /** It is a power load, so the power view depends on it. */
    private static final Set<InvalidationTopic> TOPICS = Set.of(InvalidationTopic.POWER_TOPOLOGY);

    /** A coil's field runs along the hull; the component has no facing of its own. */
    private static final ModelVector UP = new ModelVector(0, 1, 0);

    private WarpCoilTypes() {
    }

    /** A coil class's numbers (the model's table, so the block's tooltip reads the same). */
    public static CoilTuning tuningFor(ComponentGrade grade) {
        return WarpCoilRatings.tuningFor(grade);
    }

    /**
     * @param record a live component
     * @return whether it is a warp coil
     */
    public static boolean isCoil(ComponentRecord record) {
        return COIL.equals(Objects.requireNonNull(record, "record").typeId());
    }

    /**
     * @param record a live component
     * @return its coil numbers, when it is a warp coil
     */
    public static Optional<CoilTuning> tuningOf(ComponentRecord record) {
        return isCoil(record) && GRADES.contains(record.grade()) ? Optional.of(tuningFor(record.grade()))
                : Optional.empty();
    }

    /**
     * @param record a live coil
     * @return whether it can drive a warp: intact, operational and at full health
     */
    public static boolean healthy(ComponentRecord record) {
        return record.operatingState() == ComponentOperatingState.OPERATIONAL
                && record.health().current() >= record.health().maximum();
    }

    /**
     * @param record a live coil
     * @return whether it still counts as a coil at all (not destroyed or inoperative)
     */
    public static boolean intact(ComponentRecord record) {
        return record.operatingState() != ComponentOperatingState.DESTROYED
                && record.operatingState() != ComponentOperatingState.INOPERATIVE;
    }

    /** @return the coil's descriptor, with no private extension payload */
    public static ComponentTypeDescriptor descriptor() {
        return ComponentTypeDescriptor.withoutExtension(COIL, Set.of(COIL_CAPABILITY)).withSupportedGrades(GRADES);
    }

    /**
     * Adds the coil descriptor to a shared catalog.
     *
     * @param catalog component catalog owned by the composition root
     */
    public static void registerInto(ComponentTypeCatalog catalog) {
        Objects.requireNonNull(catalog, "catalog").register(descriptor());
    }

    /**
     * Adds the coil's discovery rule, one per class block, to a shared discovery catalog.
     *
     * @param catalog the physical component catalog
     */
    public static void registerDiscoveryInto(ComponentDiscoveryCatalog catalog) {
        GradedBlocks.register(catalog, COIL_BLOCK, GRADES, COIL, TOPICS,
                (sample, grade) -> Optional.of(new DiscoveredComponent(COIL, new ComponentPlacement(sample.cell(), UP),
                        grade.freshHealth(), ComponentOperatingState.OPERATIONAL, Optional.empty(), grade)));
    }
}
