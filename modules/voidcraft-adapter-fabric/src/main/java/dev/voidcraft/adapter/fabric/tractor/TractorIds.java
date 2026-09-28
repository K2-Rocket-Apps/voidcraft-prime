package dev.voidcraft.adapter.fabric.tractor;

import net.minecraft.resources.ResourceLocation;

/**
 * ADR-0072's placeable block id. It must equal {@code TractorTypes.EMITTER_BLOCK}, which is what
 * discovery matches a placed block against; this module may not name the domain type, so the value
 * is repeated here and {@code ClientAssetCompletenessTest} and the discovery tests pin both.
 */
public final class TractorIds {

    /** The standard tractor emitter. */
    public static final ResourceLocation TRACTOR_EMITTER = new ResourceLocation("voidcraft", "tractor_emitter");

    private TractorIds() {
    }
}
