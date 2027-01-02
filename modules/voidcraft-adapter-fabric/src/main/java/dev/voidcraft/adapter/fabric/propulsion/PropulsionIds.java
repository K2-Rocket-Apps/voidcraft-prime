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

    /** Issue #271's class variants: {@code GradedBlocks.variant} of the ids above. */
    public static final ResourceLocation THRUSTER_LIGHT = id("thruster_light");
    public static final ResourceLocation THRUSTER_CAPITAL = id("thruster_capital");
    public static final ResourceLocation THRUSTER_SUPERCAPITAL = id("thruster_supercapital");
    public static final ResourceLocation THRUSTER_STRATEGIC = id("thruster_strategic");
    public static final ResourceLocation MAIN_ENGINE_LIGHT = id("main_engine_light");
    public static final ResourceLocation MAIN_ENGINE_CAPITAL = id("main_engine_capital");
    public static final ResourceLocation MAIN_ENGINE_SUPERCAPITAL = id("main_engine_supercapital");
    public static final ResourceLocation MAIN_ENGINE_STRATEGIC = id("main_engine_strategic");
    public static final ResourceLocation LIFT_ENGINE_LIGHT = id("lift_engine_light");
    public static final ResourceLocation LIFT_ENGINE_CAPITAL = id("lift_engine_capital");
    public static final ResourceLocation LIFT_ENGINE_SUPERCAPITAL = id("lift_engine_supercapital");
    public static final ResourceLocation LIFT_ENGINE_STRATEGIC = id("lift_engine_strategic");

    /** ADR-0197's prototype: an engine whose nozzle turns. */
    public static final ResourceLocation SWIVEL_ENGINE = id("swivel_engine");

    private PropulsionIds() {
    }

    private static ResourceLocation id(String path) {
        return new ResourceLocation("voidcraft", path);
    }
}
