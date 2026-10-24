package dev.voidcraft.domain.computer;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Objects;
import java.util.Set;

/**
 * The ship computer core (ADR-0136 D2): the physical half of Lumen.
 *
 * <p>One placed block is one component. It is a continuous power load, like a hull camera or a gravity generator; a
 * core that is not served watts runs nothing, and a ship whose cores are all unpowered or destroyed has no computer.
 * What the computer thinks with is not here: inference runs on each player's own machine, so the core decides only
 * whether the ship's computer is available, never how capable it is.
 *
 * <p>The type id is saved in every component file that names a core and can never be renamed or removed.
 */
public final class ComputerCoreTypes {

    /** The component one placed core authors. */
    public static final ComponentTypeId CORE = new ComponentTypeId("voidcraft", "computer/core");

    /** Capability the cores are read through, so they are never found by scanning. */
    public static final CapabilityId CORE_CAPABILITY = new CapabilityId("voidcraft", "computer/core");

    /** The block that authors a core. */
    public static final BlockTypeId CORE_BLOCK = new BlockTypeId("voidcraft", "computer_core");

    /** A core is built in the standard class only. */
    public static final Set<ComponentGrade> GRADES = ComponentGrade.standardOnly();

    private ComputerCoreTypes() {
    }

    /**
     * Whether a live component is a computer core.
     *
     * @param record a live component
     * @return true for a core in a class it is built in
     */
    public static boolean isCore(ComponentRecord record) {
        Objects.requireNonNull(record, "record");
        return CORE.equals(record.typeId()) && GRADES.contains(record.grade());
    }

    /** @return the core's descriptor, with no private extension payload */
    public static ComponentTypeDescriptor descriptor() {
        return ComponentTypeDescriptor.withoutExtension(CORE, Set.of(CORE_CAPABILITY)).withSupportedGrades(GRADES);
    }

    /**
     * Adds the core descriptor to a shared catalog.
     *
     * @param catalog component catalog owned by the composition root
     */
    public static void registerInto(ComponentTypeCatalog catalog) {
        Objects.requireNonNull(catalog, "catalog").register(descriptor());
    }
}
