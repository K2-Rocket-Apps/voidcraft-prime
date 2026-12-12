package dev.voidcraft.adapter.fabric.drone;

import net.minecraft.resources.ResourceLocation;

/**
 * The repair drone feature's ids (ADR-0178, ADR-0173), kept apart from {@link RepairDroneRegistrations}
 * so they can be read without constructing a block: {@code ClientAssetCompletenessTest} reads ids by
 * reflection, and reading a constant on the registrations class would run its initialiser.
 */
public final class RepairDroneIds {

    /**
     * The Stage 2 GeckoLib proof-of-concept drone stand: {@code voidcraft:repair_drone_poc}. Its
     * GeckoLib assets live at {@code geo/block/repair_drone_poc.geo.json},
     * {@code animations/block/repair_drone_poc.animation.json} and
     * {@code textures/block/repair_drone_poc.png} (+ optional {@code _glowmask}), authored in Blockbench.
     */
    public static final ResourceLocation REPAIR_DRONE_POC = new ResourceLocation("voidcraft", "repair_drone_poc");

    public static final ResourceLocation BAY_FEED = new ResourceLocation("voidcraft", "drone_bay_feed");
    public static final ResourceLocation BAY_LEAF = new ResourceLocation("voidcraft", "drone_bay_leaf");
    public static final ResourceLocation BAY_CONTROLLER = new ResourceLocation("voidcraft", "drone_bay_controller");

    private RepairDroneIds() {
    }
}
