package dev.voidcraft.adapter.fabric.computer;

import net.minecraft.resources.ResourceLocation;

/**
 * The ship computer core's id (ADR-0136), kept apart from {@link ComputerRegistrations} so it can be read without
 * constructing the block: {@code ClientAssetCompletenessTest} reads ids by reflection. The Computer Station is a
 * console and its id is {@code BridgeIds.COMPUTER_STATION}.
 */
public final class ComputerIds {

    /** The core: {@code voidcraft:computer_core}. */
    public static final ResourceLocation COMPUTER_CORE = new ResourceLocation("voidcraft", "computer_core");

    private ComputerIds() {
    }
}
