package dev.voidcraft.adapter.fabric.pointdefense;

import net.minecraft.resources.ResourceLocation;

/**
 * Registered id for Issue #132's placeable point-defense mount block. Load-bearing twice over,
 * exactly like {@code WeaponIds}: once here, once in {@code PointDefenseTypes}' {@code BlockTypeId}
 * constant. {@code PointDefenseBlockRegistrationTest} asserts the two agree.
 */
public final class PointDefenseIds {

    public static final ResourceLocation MOUNT = id("pointdefense_mount");

    private PointDefenseIds() {
    }

    private static ResourceLocation id(String path) {
        return new ResourceLocation("voidcraft", path);
    }
}
