package dev.voidcraft.adapter.fabric.hull;

import net.minecraft.resources.ResourceLocation;

/** Placeable Issue #134 armour and structural palette. */
public final class HullIds {

    public static final ResourceLocation ABLATIVE_PLATE = id("ablative_plate");
    public static final ResourceLocation SLAG = id("slag");
    public static final ResourceLocation HULL_PLATE = id("hull_plate");
    public static final ResourceLocation BELT_ARMOR = id("belt_armor");
    public static final ResourceLocation SPALL_LINER = id("spall_liner");
    public static final ResourceLocation STRUCTURAL_RIB = id("structural_rib");
    public static final ResourceLocation REACTIVE_PLATE = id("reactive_plate");
    public static final ResourceLocation GRATE = id("grate");
    public static final ResourceLocation CATWALK = id("catwalk");
    public static final ResourceLocation WALL_PANEL = id("wall_panel");
    public static final ResourceLocation LIGHT_STRIP = id("light_strip");

    /**
     * Issue #271's capital hull, both component-free: a gunmetal armour belt and a light Starfleet-grey
     * skin plate. Neither carries a class band; they are hull, not components.
     */
    public static final ResourceLocation CAPITAL_ARMOR = id("capital_armor");
    public static final ResourceLocation CAPITAL_HULL_PLATE = id("capital_hull_plate");

    /** ADR-0174's supercapital and strategic hull: heavier armour belts and skin plate above capital's. */
    public static final ResourceLocation SUPERCAPITAL_ARMOR = id("supercapital_armor");
    public static final ResourceLocation SUPERCAPITAL_HULL_PLATE = id("supercapital_hull_plate");
    public static final ResourceLocation STRATEGIC_ARMOR = id("strategic_armor");
    public static final ResourceLocation STRATEGIC_HULL_PLATE = id("strategic_hull_plate");

    /**
     * Issue #271's hull markings: flat paint to lay out lettering in, near-black for the light hull
     * and off-white for dark areas. Pure dressing — {@code hull_plate}'s material, no component.
     * {@code hull_marking_light} is a paint colour, not a component class; no discovery rule reads it.
     */
    public static final ResourceLocation HULL_MARKING = id("hull_marking");
    public static final ResourceLocation HULL_MARKING_LIGHT = id("hull_marking_light");

    private HullIds() {
    }

    private static ResourceLocation id(String path) {
        return new ResourceLocation("voidcraft", path);
    }
}
