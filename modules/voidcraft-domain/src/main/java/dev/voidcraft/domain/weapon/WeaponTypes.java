package dev.voidcraft.domain.weapon;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.model.component.CapabilityId;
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

    private WeaponTypes() {
    }

    public static ComponentTypeDescriptor beamDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                BEAM_MOUNT, Set.of(WEAPON_MOUNT), new WeaponExtensionCodec(BEAM_MOUNT));
    }

    public static ComponentTypeDescriptor spinalDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                SPINAL_MOUNT, Set.of(WEAPON_MOUNT), new WeaponExtensionCodec(SPINAL_MOUNT));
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
