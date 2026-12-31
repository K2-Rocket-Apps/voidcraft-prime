package dev.voidcraft.adapter.fabric.appearance;

import net.minecraft.resources.ResourceLocation;

/** The appearance tool's payload channels and the chunk attachment its records are saved in. */
public final class AppearanceChannels {

    /** Client to server: an {@link dev.voidcraft.contract.appearance.AppearanceEdit}. */
    public static final ResourceLocation REQUEST = new ResourceLocation("voidcraft", "appearance_request_v2");

    /** Server to client: the world visit to echo in panel edits, including same-world respawns. */
    public static final ResourceLocation VISIT = new ResourceLocation("voidcraft", "appearance_visit_v1");

    /** Server to client: an {@link dev.voidcraft.contract.appearance.AppearanceChunkPayload}. */
    public static final ResourceLocation CHUNK = new ResourceLocation("voidcraft", "appearance_chunk");

    /** The chunk attachment that stores a chunk column's appearances with the chunk. */
    public static final ResourceLocation CHUNK_ATTACHMENT = new ResourceLocation("voidcraft", "block_appearances");

    private AppearanceChannels() {
    }
}
