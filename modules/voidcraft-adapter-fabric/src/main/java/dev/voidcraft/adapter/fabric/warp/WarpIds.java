package dev.voidcraft.adapter.fabric.warp;

import net.minecraft.resources.ResourceLocation;

/**
 * The warp coil's ids (Issue #43, ADR-0171), kept apart from {@link WarpRegistrations} so they can be read without
 * constructing the blocks: {@code ClientAssetCompletenessTest} reads ids by reflection.
 */
public final class WarpIds {

    /** The standard coil: {@code voidcraft:warp_coil}. */
    public static final ResourceLocation WARP_COIL = new ResourceLocation("voidcraft", "warp_coil");

    /** The light coil (ADR-0070): {@code voidcraft:warp_coil_light}. */
    public static final ResourceLocation WARP_COIL_LIGHT = new ResourceLocation("voidcraft", "warp_coil_light");

    /** The capital coil (ADR-0070): {@code voidcraft:warp_coil_capital}. */
    public static final ResourceLocation WARP_COIL_CAPITAL = new ResourceLocation("voidcraft", "warp_coil_capital");
    public static final ResourceLocation WARP_COIL_SUPERCAPITAL =
            new ResourceLocation("voidcraft", "warp_coil_supercapital");
    public static final ResourceLocation WARP_COIL_STRATEGIC = new ResourceLocation("voidcraft", "warp_coil_strategic");

    private WarpIds() {
    }
}
