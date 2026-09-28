package dev.voidcraft.domain.launcher;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.Set;

/** The launcher mount and magazine component types Issue #26 registers, each with its own capability. */
public final class LauncherTypes {

    /** Fixed or turreted launcher mount. */
    public static final ComponentTypeId LAUNCHER_MOUNT = new ComponentTypeId("voidcraft", "launcher/mount");

    /** Magazine that feeds rounds to a launcher mount. */
    public static final ComponentTypeId MAGAZINE = new ComponentTypeId("voidcraft", "launcher/magazine");

    /** Declared by launcher mounts; the power allocator's and station handler's capability query. */
    public static final CapabilityId LAUNCHER_CAPABILITY = new CapabilityId("voidcraft", "launcher/mount");

    /** Declared by magazines; the power allocator's and station handler's capability query. */
    public static final CapabilityId MAGAZINE_CAPABILITY = new CapabilityId("voidcraft", "launcher/magazine");

    /** The block a placed launcher mount is. New id; see {@code WeaponTypes.BEAM_MOUNT_BLOCK}. */
    public static final BlockTypeId LAUNCHER_MOUNT_BLOCK = new BlockTypeId("voidcraft", "launcher_mount");

    /** The block a placed magazine is. */
    public static final BlockTypeId MAGAZINE_BLOCK = new BlockTypeId("voidcraft", "launcher_magazine");

    /**
     * The classes launchers and magazines are built in (Issue #271): all three. A light launcher
     * is a missile rack and a capital one a heavy torpedo tube; a magazine feeds only a launcher of
     * its own class ({@link LauncherMagazineAssociationSystem}).
     */
    public static final Set<ComponentGrade> GRADES = ComponentGrade.all();

    private LauncherTypes() {
    }

    public static ComponentTypeDescriptor launcherDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                LAUNCHER_MOUNT, Set.of(LAUNCHER_CAPABILITY), new LauncherExtensionCodec())
                .withSupportedGrades(GRADES);
    }

    public static ComponentTypeDescriptor magazineDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                MAGAZINE, Set.of(MAGAZINE_CAPABILITY), new MagazineExtensionCodec())
                .withSupportedGrades(GRADES);
    }

    public static ComponentTypeCatalog catalog() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        registerInto(catalog);
        return catalog;
    }

    public static void registerInto(ComponentTypeCatalog catalog) {
        catalog.register(launcherDescriptor());
        catalog.register(magazineDescriptor());
    }
}
