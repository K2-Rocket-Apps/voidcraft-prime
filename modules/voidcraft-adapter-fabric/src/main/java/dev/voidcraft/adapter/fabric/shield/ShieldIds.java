package dev.voidcraft.adapter.fabric.shield;

import net.minecraft.resources.ResourceLocation;

/**
 * Registered ids for Issue #131's placeable shield emitter block.
 *
 * <p>This string is load-bearing twice over: once here, where it names a Minecraft block, and
 * once in {@code ShieldEmitterTypes}' {@code EMITTER_BLOCK} constant, where it names the thing the
 * discovery pass looks for. {@code ShieldBlockRegistrationTest} asserts the two agree, exactly as
 * {@code ThrusterBlockRegistrationTest} does for Issue #130's propulsion blocks.
 *
 * <p>{@code shield_emitter} rather than a new id: {@code ProductionMaterialCatalog} has priced a
 * {@code voidcraft:shield_emitter} as a ship system since Issue #24, and the issue asks that id be
 * reused rather than a parallel one minted beside it.
 */
public final class ShieldIds {

    public static final ResourceLocation SHIELD_EMITTER = id("shield_emitter");

    private ShieldIds() {
    }

    private static ResourceLocation id(String path) {
        return new ResourceLocation("voidcraft", path);
    }
}
