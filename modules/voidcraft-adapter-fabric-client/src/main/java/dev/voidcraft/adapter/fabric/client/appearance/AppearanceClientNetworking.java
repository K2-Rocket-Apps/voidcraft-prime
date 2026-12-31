package dev.voidcraft.adapter.fabric.client.appearance;

import dev.voidcraft.adapter.fabric.appearance.AppearanceChannels;
import dev.voidcraft.contract.appearance.AppearanceChunkCodec;
import dev.voidcraft.contract.appearance.AppearanceChunkPayload;
import dev.voidcraft.contract.appearance.AppearanceRequest;
import dev.voidcraft.contract.appearance.AppearanceRequestCodec;
import java.util.Optional;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.network.FriendlyByteBuf;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** The client ends of the appearance channels: decodes what the server says, and sends what the player asks. */
public final class AppearanceClientNetworking {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/appearance");
    private static final AppearanceChunkCodec CHUNKS = new AppearanceChunkCodec();
    private static final AppearanceRequestCodec REQUESTS = new AppearanceRequestCodec();

    private AppearanceClientNetworking() {
    }

    /** Registers the receiver and clears the store whenever the client leaves a world. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(AppearanceChannels.CHUNK, (client, handler, buf, sender) -> {
            byte[] bytes;
            try {
                bytes = buf.readByteArray(AppearanceChunkCodec.MAX_BYTES);
            } catch (RuntimeException oversized) {
                bytes = null;
            }
            Optional<AppearanceChunkPayload> payload = CHUNKS.decode(bytes);
            if (payload.isEmpty()) {
                LOG.warn("dropped a malformed appearance payload");
                return;
            }
            client.execute(() -> ClientAppearances.apply(payload.get()));
        });
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> ClientAppearances.clear());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            ClientAppearances.clear();
            AppearanceCorners.clear();
        });
    }

    /**
     * Forgets a chunk column, from the chunk packet mixin.
     *
     * @param chunkX the column's x
     * @param chunkZ the column's z
     */
    public static void forget(int chunkX, int chunkZ) {
        ClientAppearances.forget(chunkX, chunkZ);
    }

    /** Forgets every column, from the respawn packet mixin. */
    public static void forgetAll() {
        AppearanceCorners.clear();
        ClientAppearances.clear();
    }

    /**
     * Sends a request to the server.
     *
     * @param request the request
     * @return false when the server does not accept the channel
     */
    public static boolean send(AppearanceRequest request) {
        if (!ClientPlayNetworking.canSend(AppearanceChannels.REQUEST)) {
            return false;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeByteArray(REQUESTS.encode(request));
        ClientPlayNetworking.send(AppearanceChannels.REQUEST, buf);
        return true;
    }
}
