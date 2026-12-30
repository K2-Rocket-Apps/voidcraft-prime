package dev.voidcraft.adapter.fabric.sensor;

import net.minecraft.resources.ResourceLocation;

/** The placed-block ids that must agree with {@code SensorTypes}' discovery ids. */
public final class SensorIds {

    public static final ResourceLocation SEARCH_ARRAY = id("search_array");
    public static final ResourceLocation SURVEY_ARRAY = id("survey_array");
    /** ADR-0192: the fire-control array, which tightens the estimate of the contact the guns are laid on. */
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

    /** Plan 8.4 and 8.10 (ADR-0184): the long-range array and the four survey instruments, in every class. */
    public static final ResourceLocation LONG_RANGE_ARRAY = id("long_range_array");
    public static final ResourceLocation LONG_RANGE_ARRAY_LIGHT = id("long_range_array_light");
    public static final ResourceLocation LONG_RANGE_ARRAY_CAPITAL = id("long_range_array_capital");
    public static final ResourceLocation LONG_RANGE_ARRAY_SUPERCAPITAL = id("long_range_array_supercapital");
    public static final ResourceLocation LONG_RANGE_ARRAY_STRATEGIC = id("long_range_array_strategic");
    public static final ResourceLocation PLANET_SCANNER = id("planet_scanner");
    public static final ResourceLocation PLANET_SCANNER_LIGHT = id("planet_scanner_light");
    public static final ResourceLocation PLANET_SCANNER_CAPITAL = id("planet_scanner_capital");
    public static final ResourceLocation PLANET_SCANNER_SUPERCAPITAL = id("planet_scanner_supercapital");
    public static final ResourceLocation PLANET_SCANNER_STRATEGIC = id("planet_scanner_strategic");
    public static final ResourceLocation DEEP_PLANET_SCANNER = id("deep_planet_scanner");
    public static final ResourceLocation DEEP_PLANET_SCANNER_LIGHT = id("deep_planet_scanner_light");
    public static final ResourceLocation DEEP_PLANET_SCANNER_CAPITAL = id("deep_planet_scanner_capital");
    public static final ResourceLocation DEEP_PLANET_SCANNER_SUPERCAPITAL = id("deep_planet_scanner_supercapital");
    public static final ResourceLocation DEEP_PLANET_SCANNER_STRATEGIC = id("deep_planet_scanner_strategic");
    public static final ResourceLocation STELLAR_SCANNER = id("stellar_scanner");
    public static final ResourceLocation STELLAR_SCANNER_LIGHT = id("stellar_scanner_light");
    public static final ResourceLocation STELLAR_SCANNER_CAPITAL = id("stellar_scanner_capital");
    public static final ResourceLocation STELLAR_SCANNER_SUPERCAPITAL = id("stellar_scanner_supercapital");
    public static final ResourceLocation STELLAR_SCANNER_STRATEGIC = id("stellar_scanner_strategic");
    public static final ResourceLocation SPACE_SENSOR = id("space_sensor");
    public static final ResourceLocation SPACE_SENSOR_LIGHT = id("space_sensor_light");
    public static final ResourceLocation SPACE_SENSOR_CAPITAL = id("space_sensor_capital");
    public static final ResourceLocation SPACE_SENSOR_SUPERCAPITAL = id("space_sensor_supercapital");
    public static final ResourceLocation SPACE_SENSOR_STRATEGIC = id("space_sensor_strategic");

    private SensorIds() {
    }

    private static ResourceLocation id(String path) {
        return new ResourceLocation("voidcraft", path);
    }
}
