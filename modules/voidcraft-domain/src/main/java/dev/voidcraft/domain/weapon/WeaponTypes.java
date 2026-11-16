package dev.voidcraft.domain.weapon;

import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.ComponentTypeDescriptor;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.CapabilityId;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.weapon.WeaponKind;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * The weapon mount component types: Issue #25's beam and spinal mounts and Issue #272's phaser
 * array, and the Nullstar warhead launcher (ADR-0151), sharing one capability.
 */
public final class WeaponTypes {

    /** Turreted beam mount. */
    public static final ComponentTypeId BEAM_MOUNT = new ComponentTypeId("voidcraft", "weapon/beam_mount");

    /** Fixed-axis spinal mount. */
    public static final ComponentTypeId SPINAL_MOUNT = new ComponentTypeId("voidcraft", "weapon/spinal_mount");

    /**
     * A wide-arc phaser array (Issue #272, ADR-0071). Its own type rather than a beam mount with a
     * wider tuning, because what it does differently is not a number: the server aims it at the
     * firing seat's designation and traces every shot against its own hull first.
     */
    public static final ComponentTypeId PHASER_ARRAY = new ComponentTypeId("voidcraft", "weapon/phaser_array");

    /**
     * A Nullstar warhead launcher (ADR-0151). A weapon mount, not a magazine launcher: it locks its
     * capacitor's shot EU into one guided projectile instead of casting a ray.
     */
    public static final ComponentTypeId NULLSTAR_MOUNT = new ComponentTypeId("voidcraft", "weapon/nullstar_mount");

    /**
     * A flak cannon (Issue #716). A weapon mount, not a magazine launcher: each shot's capacitor energy
     * rides one unguided explosive shell through the shared projectile registry.
     */
    public static final ComponentTypeId FLAK_MOUNT = new ComponentTypeId("voidcraft", "weapon/flak_mount");

    /** Declared by every mount type; the power allocator's and station handler's capability query. */
    public static final CapabilityId WEAPON_MOUNT = new CapabilityId("voidcraft", "weapon/mount");

    /**
     * The block a placed beam mount is. New id: no prior issue priced a weapon mount block in
     * {@code ProductionMaterialCatalog}, unlike {@code voidcraft:thruster}/{@code shield_emitter}.
     */
    public static final BlockTypeId BEAM_MOUNT_BLOCK = new BlockTypeId("voidcraft", "beam_mount");

    /** The block a placed spinal mount is. */
    public static final BlockTypeId SPINAL_MOUNT_BLOCK = new BlockTypeId("voidcraft", "spinal_mount");

    /** The block a placed phaser array is; its classes are {@code phaser_array_light}/{@code _capital}. */
    public static final BlockTypeId PHASER_ARRAY_BLOCK = new BlockTypeId("voidcraft", "phaser_array");

    /**
     * The block a placed Nullstar launcher is; its classes are {@code nullstar_launcher_light}
     * and {@code nullstar_launcher_capital} ({@code GradedBlocks} leaves the standard path bare).
     */
    public static final BlockTypeId NULLSTAR_LAUNCHER_BLOCK = new BlockTypeId("voidcraft", "nullstar_launcher");

    /**
     * The block a placed flak cannon is; its classes are {@code flak_cannon_light} and
     * {@code flak_cannon_capital} ({@code GradedBlocks} leaves the standard path bare).
     */
    public static final BlockTypeId FLAK_CANNON_BLOCK = new BlockTypeId("voidcraft", "flak_cannon");

    /** The classes a beam mount is built in (Issue #271): all three. */
    public static final Set<ComponentGrade> BEAM_GRADES = ComponentGrade.all();

    /** The classes a spinal mount is built in (Issue #271): standard and capital; no light hull carries one. */
    public static final Set<ComponentGrade> SPINAL_GRADES = ComponentGrade.standardAndCapital();

    /** The classes a phaser array is built in (Issue #272): all three, 60, 75 and 90 degrees of arc. */
    public static final Set<ComponentGrade> PHASER_ARRAY_GRADES = ComponentGrade.all();

    /** The classes a Nullstar launcher is built in: all three (20,000 / 60,000 / 250,000 EU). */
    public static final Set<ComponentGrade> NULLSTAR_GRADES = ComponentGrade.all();

    /** The classes a flak cannon is built in (Issue #716): all three (150 / 300 / 600 EU shells). */
    public static final Set<ComponentGrade> FLAK_GRADES = ComponentGrade.all();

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

    public static ComponentTypeDescriptor phaserArrayDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                PHASER_ARRAY, Set.of(WEAPON_MOUNT), new WeaponExtensionCodec(PHASER_ARRAY))
                .withSupportedGrades(PHASER_ARRAY_GRADES);
    }

    public static ComponentTypeDescriptor nullstarDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                NULLSTAR_MOUNT, Set.of(WEAPON_MOUNT), new WeaponExtensionCodec(NULLSTAR_MOUNT))
                .withSupportedGrades(NULLSTAR_GRADES);
    }

    public static ComponentTypeDescriptor flakDescriptor() {
        return ComponentTypeDescriptor.withRequiredExtension(
                FLAK_MOUNT, Set.of(WEAPON_MOUNT), new WeaponExtensionCodec(FLAK_MOUNT))
                .withSupportedGrades(FLAK_GRADES);
    }

    public static ComponentTypeCatalog catalog() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        registerInto(catalog);
        return catalog;
    }

    public static void registerInto(ComponentTypeCatalog catalog) {
        catalog.register(beamDescriptor());
        catalog.register(spinalDescriptor());
        catalog.register(phaserArrayDescriptor());
        catalog.register(nullstarDescriptor());
        catalog.register(flakDescriptor());
    }

    /**
     * Whether a component type is one of the weapon mount types, and so carries a
     * {@code WeaponExtension}.
     *
     * @param type the type
     * @return true for a beam mount, a spinal mount, a phaser array, a Nullstar launcher or a flak cannon
     */
    public static boolean isMountType(ComponentTypeId type) {
        Objects.requireNonNull(type, "type");
        return type.equals(BEAM_MOUNT) || type.equals(SPINAL_MOUNT) || type.equals(PHASER_ARRAY)
                || type.equals(NULLSTAR_MOUNT) || type.equals(FLAK_MOUNT);
    }

    /**
     * The mount type a weapon family is built as.
     *
     * @param kind the family
     * @return its component type
     */
    public static ComponentTypeId typeOf(WeaponKind kind) {
        return switch (Objects.requireNonNull(kind, "kind")) {
            case BEAM -> BEAM_MOUNT;
            case SPINAL -> SPINAL_MOUNT;
            case PHASER_ARRAY -> PHASER_ARRAY;
            case NULLSTAR -> NULLSTAR_MOUNT;
            case FLAK -> FLAK_MOUNT;
        };
    }

    /**
     * The family a mount type fires as.
     *
     * @param type a component type
     * @return its weapon family, empty when it is not a mount type
     */
    public static Optional<WeaponKind> kindOf(ComponentTypeId type) {
        Objects.requireNonNull(type, "type");
        for (WeaponKind kind : WeaponKind.values()) {
            if (typeOf(kind).equals(type)) {
                return Optional.of(kind);
            }
        }
        return Optional.empty();
    }
}
