package dev.voidcraft.adapter.fabric.pointdefense;

import net.minecraft.resources.ResourceLocation;

/**
 * Registered id for Issue #132's placeable point-defense mount block. Load-bearing twice over,
 * exactly like {@code WeaponIds}: once here, once in {@code PointDefenseTypes}' {@code BlockTypeId}
 * constant. {@code PointDefenseBlockRegistrationTest} asserts the two agree.
 */
public final class PointDefenseIds {

    public static final ResourceLocation MOUNT = id("pointdefense_mount");

    /** Issue #271's class variants: {@code GradedBlocks.variant} of the id above. */
    public static final ResourceLocation MOUNT_LIGHT = id("pointdefense_mount_light");
    public static final ResourceLocation MOUNT_CAPITAL = id("pointdefense_mount_capital");
    public static final ResourceLocation MOUNT_SUPERCAPITAL = id("pointdefense_mount_supercapital");
    public static final ResourceLocation MOUNT_STRATEGIC = id("pointdefense_mount_strategic");

    private PointDefenseIds() {
    }

    private static ResourceLocation id(String path) {
        return new ResourceLocation("voidcraft", path);
    }
}
