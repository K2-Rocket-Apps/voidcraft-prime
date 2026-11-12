package dev.voidcraft.domain.hullfield;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.hullfield.CloakTuning;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The cloaking device component (Issue #548, ADR-0148): the machine that wraps a ship in a camouflage or full
 * cloak field.
 *
 * <p>It is its own component rather than a mode of the hull field emitter because Voidcraft gives each machine one
 * job (a shield emitter, a jammer and a decoy launcher are three blocks), and because a device is a thing an enemy
 * can find with a deep scan and shoot: losing it drops the field. Three classes, as every family has; a ship's
 * devices add their ratings together.
 */
public final class CloakingDeviceTypes {

    /** The cloaking device, in every class. */
    public static final ComponentTypeId DEVICE = new ComponentTypeId("voidcraft", "defense/cloaking_device");

    /** Declared by every cloaking device. */
    public static final CapabilityId CLOAKING = new CapabilityId("voidcraft", "defense/cloaking");

    /** The block a placed standard device is. */
    public static final BlockTypeId DEVICE_BLOCK = new BlockTypeId("voidcraft", "cloaking_device");

    /** Every class a device is built in. */
    public static final Set<ComponentGrade> GRADES = ComponentGrade.all();

    /** The block a placed light device is. */
    public static final BlockTypeId DEVICE_LIGHT_BLOCK = GradedBlocks.variant(DEVICE_BLOCK, ComponentGrade.LIGHT);

    /** The block a placed capital device is. */
    public static final BlockTypeId DEVICE_CAPITAL_BLOCK = GradedBlocks.variant(DEVICE_BLOCK, ComponentGrade.CAPITAL);

    private CloakingDeviceTypes() {
    }

    /**
     * The tuning one device runs at, from its record's grade.
     *
     * @param record a component
     * @return its tuning, empty for a component that is not a cloaking device
     */
    public static Optional<CloakTuning> tuningOf(ComponentRecord record) {
        Objects.requireNonNull(record, "record");
        return DEVICE.equals(record.typeId()) && GRADES.contains(record.grade())
                ? Optional.of(CloakTuning.forGrade(record.grade())) : Optional.empty();
    }

    /**
     * Whether a type is the cloaking device.
     *
     * @param typeId a component type
     * @return true for the device in any class
     */
    public static boolean isDevice(ComponentTypeId typeId) {
        return DEVICE.equals(typeId);
    }

    /**
     * Whether a block is a placed device, in any class.
     *
     * @param block the block type
     * @return true for the three device blocks
     */
    public static boolean isDeviceBlock(BlockTypeId block) {
        return GradedBlocks.isVariantOf(block, DEVICE_BLOCK, GRADES);
    }

    /** @return the device's descriptor, in every class */
    public static ComponentTypeDescriptor descriptor() {
        return ComponentTypeDescriptor.withoutExtension(DEVICE, Set.of(CLOAKING)).withSupportedGrades(GRADES);
    }

    /**
     * Registers the device type.
     *
     * @param catalog the catalog to extend
     */
    public static void registerInto(ComponentTypeCatalog catalog) {
        Objects.requireNonNull(catalog, "catalog").register(descriptor());
    }
}
