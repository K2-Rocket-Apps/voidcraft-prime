package dev.voidcraft.adapter.fabric.sensor;

import net.minecraft.resources.ResourceLocation;

/** The placed-block ids that must agree with {@code SensorTypes}' discovery ids. */
public final class SensorIds {

    public static final ResourceLocation SEARCH_ARRAY = id("search_array");
    public static final ResourceLocation SURVEY_ARRAY = id("survey_array");
    /** ADR-0183: the fire-control array, which tightens the estimate of the contact the guns are laid on. */
    public static final ResourceLocation FIRE_CONTROL_ARRAY = id("fire_control_array");
    /** Plan 6.3's structural scanner, which analyses a hull it is brought close to. */
    public static final ResourceLocation STRUCTURAL_SCANNER = id("structural_scanner");

    /** Issue #271's class variants: {@code GradedBlocks.variant} of the ids above. */
    public static final ResourceLocation SEARCH_ARRAY_LIGHT = id("search_array_light");
    public static final ResourceLocation SEARCH_ARRAY_CAPITAL = id("search_array_capital");
    public static final ResourceLocation SEARCH_ARRAY_SUPERCAPITAL = id("search_array_supercapital");
    public static final ResourceLocation SEARCH_ARRAY_STRATEGIC = id("search_array_strategic");
    public static final ResourceLocation SURVEY_ARRAY_LIGHT = id("survey_array_light");
    public static final ResourceLocation SURVEY_ARRAY_CAPITAL = id("survey_array_capital");
    public static final ResourceLocation SURVEY_ARRAY_SUPERCAPITAL = id("survey_array_supercapital");
    public static final ResourceLocation SURVEY_ARRAY_STRATEGIC = id("survey_array_strategic");
    public static final ResourceLocation FIRE_CONTROL_ARRAY_LIGHT = id("fire_control_array_light");
    public static final ResourceLocation FIRE_CONTROL_ARRAY_CAPITAL = id("fire_control_array_capital");
    public static final ResourceLocation FIRE_CONTROL_ARRAY_SUPERCAPITAL = id("fire_control_array_supercapital");
    public static final ResourceLocation FIRE_CONTROL_ARRAY_STRATEGIC = id("fire_control_array_strategic");
    public static final ResourceLocation STRUCTURAL_SCANNER_LIGHT = id("structural_scanner_light");
    public static final ResourceLocation STRUCTURAL_SCANNER_CAPITAL = id("structural_scanner_capital");
    public static final ResourceLocation STRUCTURAL_SCANNER_SUPERCAPITAL = id("structural_scanner_supercapital");
    public static final ResourceLocation STRUCTURAL_SCANNER_STRATEGIC = id("structural_scanner_strategic");

    private SensorIds() {
    }

    private static ResourceLocation id(String path) {
        return new ResourceLocation("voidcraft", path);
    }
}
