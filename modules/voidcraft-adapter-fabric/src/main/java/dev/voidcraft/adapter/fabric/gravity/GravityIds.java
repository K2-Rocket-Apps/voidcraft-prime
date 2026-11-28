package dev.voidcraft.adapter.fabric.gravity;

import net.minecraft.resources.ResourceLocation;

/**
 * The artificial-gravity generator's id (ADR-0079), kept apart from {@link GravityRegistrations} so
 * it can be read without constructing the block: {@code ClientAssetCompletenessTest} reads ids by
 * reflection, and reading a constant on the registrations class would run its initialiser.
 */
public final class GravityIds {

    /** The generator: {@code voidcraft:gravity_generator}. */
    public static final ResourceLocation GRAVITY_GENERATOR = new ResourceLocation("voidcraft", "gravity_generator");

    /** The capital generator (ADR-0070): {@code voidcraft:gravity_generator_capital}. */
    public static final ResourceLocation GRAVITY_GENERATOR_CAPITAL =
            new ResourceLocation("voidcraft", "gravity_generator_capital");
    public static final ResourceLocation GRAVITY_GENERATOR_SUPERCAPITAL =
            new ResourceLocation("voidcraft", "gravity_generator_supercapital");
    public static final ResourceLocation GRAVITY_GENERATOR_STRATEGIC =
            new ResourceLocation("voidcraft", "gravity_generator_strategic");

    private GravityIds() {
    }
}
