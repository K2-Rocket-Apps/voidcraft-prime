package dev.voidcraft.adapter.fabric.repair;

import net.minecraft.resources.ResourceLocation;

/** Registered ids for Issue #33's physical repair content. */
public final class RepairIds {

    public static final ResourceLocation HULL_PLATING = id("hull_plating");
    public static final ResourceLocation POWER_CONDUIT = id("power_conduit");
    /** ADR-0174 D7's heavy power trunks: 512 W and 2,048 W a cell against plain conduit's 32 W. */
    public static final ResourceLocation POWER_CONDUIT_SUPERCAPITAL = id("power_conduit_supercapital");
    public static final ResourceLocation POWER_CONDUIT_STRATEGIC = id("power_conduit_strategic");
    public static final ResourceLocation COOLANT_CONDUIT = id("coolant_conduit");
    public static final ResourceLocation EMERGENCY_CABLE = id("emergency_cable");
    public static final ResourceLocation COMPONENT_PARTS = id("component_parts");
    public static final ResourceLocation CONSOLE_PARTS = id("console_parts");
    public static final ResourceLocation FIRE_SUPPRESSANT = id("fire_suppressant");
    public static final ResourceLocation HULL_SEALER = id("hull_sealer");
    public static final ResourceLocation CONDUIT_SPLICER = id("conduit_splicer");
    public static final ResourceLocation COMPONENT_KIT = id("component_kit");
    public static final ResourceLocation CONSOLE_KIT = id("console_kit");
    public static final ResourceLocation COOLANT_PATCH = id("coolant_patch");
    public static final ResourceLocation FIRE_SUPPRESSION = id("fire_suppression");
    public static final ResourceLocation CABLE_SPOOL = id("cable_spool");

    private RepairIds() {
    }

    private static ResourceLocation id(String path) {
        return new ResourceLocation("voidcraft", path);
    }
}
