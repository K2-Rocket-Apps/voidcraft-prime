package dev.voidcraft.adapter.fabric.atmosphere;

import net.minecraft.resources.ResourceLocation;

/** Resource ids for the atmosphere and sealing palette blocks, and Issue #129's airlock. */
public final class AtmosphereIds {

    public static final ResourceLocation PRESSURE_DOOR = id("pressure_door");
    public static final ResourceLocation BLAST_DOOR = id("blast_door");
    public static final ResourceLocation LIFE_SUPPORT_UNIT = id("life_support_unit");
    public static final ResourceLocation BULKHEAD_PLATING = id("bulkhead_plating");
    public static final ResourceLocation VIEWPORT_PANEL = id("viewport_panel");
    public static final ResourceLocation ATMOSPHERE_VENT = id("atmosphere_vent");
    public static final ResourceLocation AIRLOCK_CONTROLLER = id("airlock_controller");

    /** Issue #271's class variants: {@code GradedBlocks.variant} of {@link #LIFE_SUPPORT_UNIT}. */
    public static final ResourceLocation LIFE_SUPPORT_UNIT_LIGHT = id("life_support_unit_light");
    public static final ResourceLocation LIFE_SUPPORT_UNIT_CAPITAL = id("life_support_unit_capital");
    public static final ResourceLocation LIFE_SUPPORT_UNIT_SUPERCAPITAL = id("life_support_unit_supercapital");
    public static final ResourceLocation LIFE_SUPPORT_UNIT_STRATEGIC = id("life_support_unit_strategic");

    private AtmosphereIds() {
    }

    private static ResourceLocation id(String path) {
        return new ResourceLocation("voidcraft", path);
    }
}
