package dev.voidcraft.adapter.fabric.transit;

import net.minecraft.resources.ResourceLocation;

/**
 * The turbolift pad's id (Issue #281, ADR-0075), kept apart from {@link TurboliftRegistrations} so
 * it can be read without constructing the block: {@code ClientAssetCompletenessTest} reads ids by
 * reflection, and reading a constant on the registrations class would run its initialiser.
 */
public final class TurboliftIds {

    /** The pad: {@code voidcraft:turbolift}. */
    public static final ResourceLocation TURBOLIFT = new ResourceLocation("voidcraft", "turbolift");

    private TurboliftIds() {
    }
}
