package dev.voidcraft.adapter.fabric.propulsion;

import net.minecraft.resources.ResourceLocation;

/**
 * Registered ids for Issue #130's two placeable propulsion blocks.
 *
 * <p>These strings are load-bearing twice over: once here, where they name a Minecraft block, and
 * once in {@code ThrusterTypes}' {@code BlockTypeId} constants, where they name the thing the
 * discovery pass looks for. {@code ThrusterBlockRegistrationTest} asserts the two agree, because
 * nothing else would — a typo on either side compiles, registers, places, and simply never becomes
 * a component.
 *
 * <p>{@code thruster} rather than {@code maneuvering_thruster}: {@code ProductionMaterialCatalog}
 * has priced a {@code voidcraft:thruster} as a ship system since Issue #24, and the issue asks
 * that id be reused rather than a parallel one minted beside it.
 */
public final class PropulsionIds {

    public static final ResourceLocation THRUSTER = id("thruster");
    public static final ResourceLocation MAIN_ENGINE = id("main_engine");
    public static final ResourceLocation LIFT_ENGINE = id("lift_engine");

    private PropulsionIds() {
    }

    private static ResourceLocation id(String path) {
        return new ResourceLocation("voidcraft", path);
    }
}
