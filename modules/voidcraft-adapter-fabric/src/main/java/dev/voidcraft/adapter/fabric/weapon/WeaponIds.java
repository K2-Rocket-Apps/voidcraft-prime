package dev.voidcraft.adapter.fabric.weapon;

import net.minecraft.resources.ResourceLocation;

/**
 * Registered ids for Issue #132's two placeable weapon mount blocks.
 *
 * <p>These strings are load-bearing twice over: once here, where they name a Minecraft block, and
 * once in {@code WeaponTypes}' {@code BlockTypeId} constants, where they name the thing the
 * discovery pass looks for. {@code WeaponBlockRegistrationTest} asserts the two agree, exactly as
 * {@code ThrusterBlockRegistrationTest} does for Issue #130's propulsion blocks.
 *
 * <p>New ids, unlike {@code thruster}/{@code shield_emitter}: no prior issue priced a weapon mount
 * block in {@code ProductionMaterialCatalog}, so {@code beam_mount}/{@code spinal_mount} are minted
 * fresh here and priced alongside the other ship-system blocks by this same issue.
 */
public final class WeaponIds {

    public static final ResourceLocation BEAM_MOUNT = id("beam_mount");
    public static final ResourceLocation SPINAL_MOUNT = id("spinal_mount");

    /** Issue #271's class variants: {@code GradedBlocks.variant} of the ids above. */
    public static final ResourceLocation BEAM_MOUNT_LIGHT = id("beam_mount_light");
    public static final ResourceLocation BEAM_MOUNT_CAPITAL = id("beam_mount_capital");
    public static final ResourceLocation BEAM_MOUNT_SUPERCAPITAL = id("beam_mount_supercapital");
    public static final ResourceLocation BEAM_MOUNT_STRATEGIC = id("beam_mount_strategic");
    public static final ResourceLocation SPINAL_MOUNT_CAPITAL = id("spinal_mount_capital");
    public static final ResourceLocation SPINAL_MOUNT_SUPERCAPITAL = id("spinal_mount_supercapital");
    public static final ResourceLocation SPINAL_MOUNT_STRATEGIC = id("spinal_mount_strategic");

    /** Issue #272's phaser array, in all three classes ({@code WeaponTypes.PHASER_ARRAY_BLOCK}). */
    public static final ResourceLocation PHASER_ARRAY = id("phaser_array");
    public static final ResourceLocation PHASER_ARRAY_LIGHT = id("phaser_array_light");
    public static final ResourceLocation PHASER_ARRAY_CAPITAL = id("phaser_array_capital");
    public static final ResourceLocation PHASER_ARRAY_SUPERCAPITAL = id("phaser_array_supercapital");
    public static final ResourceLocation PHASER_ARRAY_STRATEGIC = id("phaser_array_strategic");

    /** Nullstar launcher (ADR-0151), all three classes. */
    public static final ResourceLocation NULLSTAR_LAUNCHER = id("nullstar_launcher");
    public static final ResourceLocation NULLSTAR_LAUNCHER_LIGHT = id("nullstar_launcher_light");
    public static final ResourceLocation NULLSTAR_LAUNCHER_CAPITAL = id("nullstar_launcher_capital");
    public static final ResourceLocation NULLSTAR_LAUNCHER_SUPERCAPITAL = id("nullstar_launcher_supercapital");
    public static final ResourceLocation NULLSTAR_LAUNCHER_STRATEGIC = id("nullstar_launcher_strategic");

    /** Flak cannon (Issue #716), all three classes ({@code WeaponTypes.FLAK_CANNON_BLOCK}). */
    public static final ResourceLocation FLAK_CANNON = id("flak_cannon");
    public static final ResourceLocation FLAK_CANNON_LIGHT = id("flak_cannon_light");
    public static final ResourceLocation FLAK_CANNON_CAPITAL = id("flak_cannon_capital");
    public static final ResourceLocation FLAK_CANNON_SUPERCAPITAL = id("flak_cannon_supercapital");
    public static final ResourceLocation FLAK_CANNON_STRATEGIC = id("flak_cannon_strategic");

    private WeaponIds() {
    }

    private static ResourceLocation id(String path) {
        return new ResourceLocation("voidcraft", path);
    }
}
