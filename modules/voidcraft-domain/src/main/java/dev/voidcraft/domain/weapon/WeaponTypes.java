package dev.voidcraft.domain.weapon;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Set;

/** The two weapon mount component types Issue #25 registers, sharing one capability. */
public final class WeaponTypes {

    /** Turreted beam mount. */
    public static final ComponentTypeId BEAM_MOUNT = new ComponentTypeId("voidcraft", "weapon/beam_mount");

    /** Fixed-axis spinal mount. */
    public static final ComponentTypeId SPINAL_MOUNT = new ComponentTypeId("voidcraft", "weapon/spinal_mount");

    /** Declared by both mount types; the power allocator's and station handler's capability query. */
    public static final CapabilityId WEAPON_MOUNT = new CapabilityId("voidcraft", "weapon/mount");

    /**
     * The block a placed beam mount is. New id: no prior issue priced a weapon mount block in
     * {@code ProductionMaterialCatalog}, unlike {@code voidcraft:thruster}/{@code shield_emitter}.
     */
    public static final BlockTypeId BEAM_MOUNT_BLOCK = new BlockTypeId("voidcraft", "beam_mount");

    /** The block a placed spinal mount is. */
    public static final BlockTypeId SPINAL_MOUNT_BLOCK = new BlockTypeId("voidcraft", "spinal_mount");

    /** The classes a beam mount is built in (Issue #271): all three. */
    public static final Set<ComponentGrade> BEAM_GRADES = ComponentGrade.all();

    /** The classes a spinal mount is built in (Issue #271): standard and capital; no light hull carries one. */
    public static final Set<ComponentGrade> SPINAL_GRADES = ComponentGrade.standardAndCapital();

    private WeaponTypes() {
    }

    public static ComponentTypeDescriptor beamDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                BEAM_MOUNT, Set.of(WEAPON_MOUNT), new WeaponExtensionCodec(BEAM_MOUNT))
                .withSupportedGrades(BEAM_GRADES);
    }

    public static ComponentTypeDescriptor spinalDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                SPINAL_MOUNT, Set.of(WEAPON_MOUNT), new WeaponExtensionCodec(SPINAL_MOUNT))
                .withSupportedGrades(SPINAL_GRADES);
    }

    public static ComponentTypeCatalog catalog() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        registerInto(catalog);
        return catalog;
    }

    public static void registerInto(ComponentTypeCatalog catalog) {
        catalog.register(beamDescriptor());
        catalog.register(spinalDescriptor());
    }
}
