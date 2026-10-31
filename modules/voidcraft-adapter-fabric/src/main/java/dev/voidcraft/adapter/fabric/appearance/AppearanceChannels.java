package dev.voidcraft.adapter.fabric.appearance;

import net.minecraft.resources.ResourceLocation;

/** The appearance tool's two payload channels and the chunk attachment its records are saved in. */
public final class AppearanceChannels {

    /** Client to server: an {@link dev.voidcraft.contract.appearance.AppearanceRequest}. */
    public static final ResourceLocation REQUEST = new ResourceLocation("voidcraft", "appearance_request");

    /** Server to client: an {@link dev.voidcraft.contract.appearance.AppearanceChunkPayload}. */
    public static final ResourceLocation CHUNK = new ResourceLocation("voidcraft", "appearance_chunk");

    /** The chunk attachment that stores a chunk column's appearances with the chunk. */
    public static final ResourceLocation CHUNK_ATTACHMENT = new ResourceLocation("voidcraft", "block_appearances");

    private AppearanceChannels() {
    }
}
