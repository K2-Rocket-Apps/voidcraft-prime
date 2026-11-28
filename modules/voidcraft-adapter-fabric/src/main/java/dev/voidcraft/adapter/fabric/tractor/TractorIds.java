package dev.voidcraft.adapter.fabric.tractor;

import net.minecraft.resources.ResourceLocation;

/**
 * ADR-0072's placeable block ids, in each class ADR-0081 D1 builds them in. Each must equal the
 * domain's block id — {@code TractorTypes.EMITTER_BLOCK} and its {@code GradedBlocks.variant}s — which
 * is what discovery matches a placed block against; this module may not name the domain type, so the
 * values are repeated here and {@code ClientAssetCompletenessTest}, {@code ComponentClassAssetsTest} and
 * the discovery tests pin both.
 */
public final class TractorIds {

    /** The standard tractor emitter. */
    public static final ResourceLocation TRACTOR_EMITTER = new ResourceLocation("voidcraft", "tractor_emitter");

    /** The light tractor emitter, for shuttles and small hulls. */
    public static final ResourceLocation TRACTOR_EMITTER_LIGHT =
            new ResourceLocation("voidcraft", "tractor_emitter_light");

    /** The capital tractor emitter, a flagship's. */
    public static final ResourceLocation TRACTOR_EMITTER_CAPITAL =
            new ResourceLocation("voidcraft", "tractor_emitter_capital");
    public static final ResourceLocation TRACTOR_EMITTER_SUPERCAPITAL =
            new ResourceLocation("voidcraft", "tractor_emitter_supercapital");
    public static final ResourceLocation TRACTOR_EMITTER_STRATEGIC =
            new ResourceLocation("voidcraft", "tractor_emitter_strategic");

    private TractorIds() {
    }
}
