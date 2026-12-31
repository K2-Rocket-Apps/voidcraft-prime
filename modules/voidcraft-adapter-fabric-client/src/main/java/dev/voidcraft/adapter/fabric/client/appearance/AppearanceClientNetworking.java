package dev.voidcraft.adapter.fabric.client.appearance;

import dev.voidcraft.adapter.fabric.appearance.AppearanceChannels;
import dev.voidcraft.contract.appearance.AppearanceChunkCodec;
import dev.voidcraft.contract.appearance.AppearanceChunkPayload;
import dev.voidcraft.contract.appearance.AppearanceEdit;
import dev.voidcraft.contract.appearance.AppearanceRequest;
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
    private static long visit;

    private AppearanceClientNetworking() {
    }

    /** Registers the receiver and clears the store whenever the client leaves a world. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(AppearanceChannels.VISIT, (client, handler, buf, sender) -> {
            long number = buf.readableBytes() == Long.BYTES ? buf.readLong() : 0;
            client.execute(() -> {
                if (client.getConnection() == handler) {
                    AppearanceCorners.clear();
                    visit = Math.max(0, number);
                }
            });
        });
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
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> forgetAll());
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> forgetAll());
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
        visit = 0;
        AppearanceCorners.clear();
        ClientAppearances.clear();
    }

    static long visit() {
        return visit;
    }

    static boolean current(long number) {
        return number > 0 && number == visit;
    }

    /**
     * Sends a request to the server.
     *
     * @param opened the visit in which the panel was opened
     * @param request the request
     * @return false when the server does not accept the channel
     */
    public static boolean send(long opened, AppearanceRequest request) {
        if (!current(opened) || !ClientPlayNetworking.canSend(AppearanceChannels.REQUEST)) {
            return false;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeByteArray(new AppearanceEdit(opened, request).encode());
        ClientPlayNetworking.send(AppearanceChannels.REQUEST, buf);
        return true;
    }
}
