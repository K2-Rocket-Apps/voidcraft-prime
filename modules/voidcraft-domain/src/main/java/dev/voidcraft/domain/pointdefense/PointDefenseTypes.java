package dev.voidcraft.domain.pointdefense;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Set;

/** The point-defense mount component type Issue #26 registers. */
public final class PointDefenseTypes {

    /** Point-defense mount. */
    public static final ComponentTypeId MOUNT = new ComponentTypeId("voidcraft", "pointdefense/mount");

    /** Declared by the mount type; the power allocator's and station handler's capability query. */
    public static final CapabilityId CAPABILITY = new CapabilityId("voidcraft", "pointdefense/mount");

    /** The block a placed point-defense mount is. New id; see {@code WeaponTypes.BEAM_MOUNT_BLOCK}. */
    public static final BlockTypeId MOUNT_BLOCK = new BlockTypeId("voidcraft", "pointdefense_mount");

    /** The classes a point-defense mount is built in (Issue #271): all three. */
    public static final Set<ComponentGrade> GRADES = ComponentGrade.all();

    private PointDefenseTypes() {
    }

    public static ComponentTypeDescriptor mountDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                MOUNT, Set.of(CAPABILITY), new PointDefenseExtensionCodec())
                .withSupportedGrades(GRADES);
    }

    public static ComponentTypeCatalog catalog() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        registerInto(catalog);
        return catalog;
    }

    public static void registerInto(ComponentTypeCatalog catalog) {
        catalog.register(mountDescriptor());
    }
}
