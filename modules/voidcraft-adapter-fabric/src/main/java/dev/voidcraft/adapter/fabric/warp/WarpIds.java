package dev.voidcraft.adapter.fabric.warp;

import net.minecraft.resources.ResourceLocation;

/**
 * The warp coils' and drive cores' ids (Issue #43, ADR-0171; ADR-0185), kept apart from {@link WarpRegistrations} so
 * they can be read without constructing the blocks: {@code ClientAssetCompletenessTest} reads ids by reflection.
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

    /** The standard Transwarp core (ADR-0185): {@code voidcraft:transwarp_core}. */
    public static final ResourceLocation TRANSWARP_CORE = new ResourceLocation("voidcraft", "transwarp_core");
    public static final ResourceLocation TRANSWARP_CORE_LIGHT =
            new ResourceLocation("voidcraft", "transwarp_core_light");
    public static final ResourceLocation TRANSWARP_CORE_CAPITAL =
            new ResourceLocation("voidcraft", "transwarp_core_capital");
    public static final ResourceLocation TRANSWARP_CORE_SUPERCAPITAL =
            new ResourceLocation("voidcraft", "transwarp_core_supercapital");
    public static final ResourceLocation TRANSWARP_CORE_STRATEGIC =
            new ResourceLocation("voidcraft", "transwarp_core_strategic");

    /** The standard Riptide core (ADR-0185): {@code voidcraft:riptide_core}. */
    public static final ResourceLocation RIPTIDE_CORE = new ResourceLocation("voidcraft", "riptide_core");
    public static final ResourceLocation RIPTIDE_CORE_LIGHT = new ResourceLocation("voidcraft", "riptide_core_light");
    public static final ResourceLocation RIPTIDE_CORE_CAPITAL =
            new ResourceLocation("voidcraft", "riptide_core_capital");
    public static final ResourceLocation RIPTIDE_CORE_SUPERCAPITAL =
            new ResourceLocation("voidcraft", "riptide_core_supercapital");
    public static final ResourceLocation RIPTIDE_CORE_STRATEGIC =
            new ResourceLocation("voidcraft", "riptide_core_strategic");

    private WarpIds() {
    }
}
