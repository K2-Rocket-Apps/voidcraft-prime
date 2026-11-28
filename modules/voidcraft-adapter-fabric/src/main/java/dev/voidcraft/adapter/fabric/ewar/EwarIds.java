package dev.voidcraft.adapter.fabric.ewar;

import net.minecraft.resources.ResourceLocation;

/**
 * Registered ids for Issue #36's electronic-warfare blocks.
 *
 * <p>These strings are load-bearing twice over: once here, where they name a Minecraft block, and
 * once in {@code EwarTypes}' {@code BlockTypeId} constants, where they name the thing the discovery
 * pass looks for. {@code EwarBlockRegistrationTest} asserts the two agree, because nothing else
 * would — a typo on either side compiles, registers, places, and simply never becomes a component.
 */
public final class EwarIds {

    public static final ResourceLocation JAMMER_ARRAY = id("jammer_array");
    public static final ResourceLocation DECOY_LAUNCHER = id("decoy_launcher");

    /** Issue #271's class variants: {@code GradedBlocks.variant} of the ids above. */
    public static final ResourceLocation JAMMER_ARRAY_LIGHT = id("jammer_array_light");
    public static final ResourceLocation JAMMER_ARRAY_CAPITAL = id("jammer_array_capital");
    public static final ResourceLocation JAMMER_ARRAY_SUPERCAPITAL = id("jammer_array_supercapital");
    public static final ResourceLocation JAMMER_ARRAY_STRATEGIC = id("jammer_array_strategic");
    public static final ResourceLocation DECOY_LAUNCHER_LIGHT = id("decoy_launcher_light");
    public static final ResourceLocation DECOY_LAUNCHER_CAPITAL = id("decoy_launcher_capital");
    public static final ResourceLocation DECOY_LAUNCHER_SUPERCAPITAL = id("decoy_launcher_supercapital");
    public static final ResourceLocation DECOY_LAUNCHER_STRATEGIC = id("decoy_launcher_strategic");

    private EwarIds() {
    }

    private static ResourceLocation id(String path) {
        return new ResourceLocation("voidcraft", path);
    }
}
