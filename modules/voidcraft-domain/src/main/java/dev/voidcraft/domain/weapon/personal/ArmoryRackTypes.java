package dev.voidcraft.domain.weapon.personal;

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
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The phaser armory rack (ADR-0149): a ship fitting that stores and charges handheld phasers and their cells from the
 * ship's own power network. One placed block is one component; it draws only while something in it is charging,
 * the same same-tick transient idiom weapon mounts use, so an armory full of charged weapons is no load at all.
 *
 * <p>The type id is saved in every component file that names a rack and can never be renamed or removed.
 */
public final class ArmoryRackTypes {

    /** The component one placed rack authors. */
    public static final ComponentTypeId RACK = new ComponentTypeId("voidcraft", "armory/rack");

    /** Capability racks are read through. */
    public static final CapabilityId RACK_CAPABILITY = new CapabilityId("voidcraft", "armory/rack");

    /** The block that authors a rack. */
    public static final BlockTypeId RACK_BLOCK = new BlockTypeId("voidcraft", "phaser_armory");

    /** A rack is built in the standard class only. */
    public static final Set<ComponentGrade> GRADES = ComponentGrade.standardOnly();

    /** A rack's ship-local facing is not used; it is a store, not an emitter. */
    private static final ModelVector UP = new ModelVector(0, 1, 0);

    private ArmoryRackTypes() {
    }

    /**
     * @param record a live component
     * @return true for a rack
     */
    public static boolean isRack(ComponentRecord record) {
        Objects.requireNonNull(record, "record");
        return RACK.equals(record.typeId()) && GRADES.contains(record.grade());
    }

    /**
     * Adds the rack descriptor to a shared catalog.
     *
     * @param catalog component catalog owned by the composition root
     */
    public static void registerInto(ComponentTypeCatalog catalog) {
        Objects.requireNonNull(catalog, "catalog").register(
                ComponentTypeDescriptor.withoutExtension(RACK, Set.of(RACK_CAPABILITY)).withSupportedGrades(GRADES));
    }

    /**
     * Adds the rack's discovery rule: a placed rack block on a ship is a rack.
     *
     * @param catalog the physical component catalog
     */
    public static void registerDiscovery(ComponentDiscoveryCatalog catalog) {
        GradedBlocks.register(catalog, RACK_BLOCK, GRADES, RACK, Set.of(InvalidationTopic.POWER_TOPOLOGY),
                (sample, grade) -> Optional.of(new DiscoveredComponent(RACK, new ComponentPlacement(sample.cell(), UP),
                        grade.freshHealth(), ComponentOperatingState.OPERATIONAL, Optional.empty(), grade)));
    }
}
