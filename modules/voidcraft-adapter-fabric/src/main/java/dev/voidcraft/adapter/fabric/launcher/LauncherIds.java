package dev.voidcraft.adapter.fabric.launcher;

import net.minecraft.resources.ResourceLocation;

/**
 * Registered ids for Issue #132's two placeable launcher blocks.
 *
 * <p>Load-bearing twice over, exactly like {@code WeaponIds}: once here, once in {@code
 * LauncherTypes}' {@code BlockTypeId} constants. {@code LauncherBlockRegistrationTest} asserts the
 * two agree.
 */
public final class LauncherIds {

    public static final ResourceLocation LAUNCHER_MOUNT = id("launcher_mount");
    public static final ResourceLocation MAGAZINE = id("launcher_magazine");

    /** Issue #271's class variants: {@code GradedBlocks.variant} of the ids above. */
    public static final ResourceLocation LAUNCHER_MOUNT_LIGHT = id("launcher_mount_light");
    public static final ResourceLocation LAUNCHER_MOUNT_CAPITAL = id("launcher_mount_capital");
    public static final ResourceLocation MAGAZINE_LIGHT = id("launcher_magazine_light");
    public static final ResourceLocation MAGAZINE_CAPITAL = id("launcher_magazine_capital");

    private LauncherIds() {
    }

    private static ResourceLocation id(String path) {
        return new ResourceLocation("voidcraft", path);
    }
}
