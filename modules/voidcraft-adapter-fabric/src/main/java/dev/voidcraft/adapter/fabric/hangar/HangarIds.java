package dev.voidcraft.adapter.fabric.hangar;

import net.minecraft.resources.ResourceLocation;

/**
 * The hangar console's registry ids (ADR-0076), as plain data a test can read without constructing
 * the block.
 */
public final class HangarIds {

    /** The console block and its item: {@code voidcraft:hangar_console}. */
    public static final ResourceLocation HANGAR_CONSOLE = new ResourceLocation("voidcraft", "hangar_console");

    private HangarIds() {
    }
}
