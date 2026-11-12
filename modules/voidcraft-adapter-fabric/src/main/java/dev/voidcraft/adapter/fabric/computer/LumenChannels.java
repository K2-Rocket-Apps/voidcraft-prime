package dev.voidcraft.adapter.fabric.computer;

import net.minecraft.resources.ResourceLocation;

/** The ship computer's two channels (ADR-0136 D7). */
public final class LumenChannels {

    /** Serverbound: a catalog request, a tool call, a cancel or a status subscription. */
    public static final ResourceLocation REQUEST = new ResourceLocation("voidcraft", "lumen_request");

    /** Clientbound: status, catalog, a tool's result or a shipwide announcement. */
    public static final ResourceLocation REPLY = new ResourceLocation("voidcraft", "lumen_reply");

    private LumenChannels() {
    }
}
