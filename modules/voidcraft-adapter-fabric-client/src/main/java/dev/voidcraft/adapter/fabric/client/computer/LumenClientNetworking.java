package dev.voidcraft.adapter.fabric.client.computer;

import dev.voidcraft.adapter.fabric.computer.LumenChannels;
import dev.voidcraft.contract.computer.LumenCodec;
import dev.voidcraft.contract.computer.LumenReply;
import dev.voidcraft.contract.computer.LumenRequest;
import java.util.concurrent.atomic.AtomicLong;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.network.FriendlyByteBuf;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The client half of {@code voidcraft:lumen_request} and {@code voidcraft:lumen_reply} (ADR-0136 D7): a reply is read
 * with a bounded length, decoded by the strict codec on the network thread and handed to the client thread.
 */
final class LumenClientNetworking {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/lumen");

    /** At most one warning a minute for malformed replies: a server sending nothing else must not fill the log. */
    private static final long WARN_GAP_NANOS = 60_000_000_000L;

    private static final AtomicLong lastWarned = new AtomicLong(System.nanoTime() - WARN_GAP_NANOS);
    private static final AtomicLong dropped = new AtomicLong();

    private LumenClientNetworking() {
    }

    static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(LumenChannels.REPLY, (client, handler, buf, sender) -> {
            LumenReply reply;
            try {
                reply = LumenCodec.decodeReply(buf.readByteArray(LumenCodec.MAX_REPLY_BYTES));
            } catch (RuntimeException malformed) {
                long count = dropped.incrementAndGet();
                long now = System.nanoTime();
                long last = lastWarned.get();
                if (now - last >= WARN_GAP_NANOS && lastWarned.compareAndSet(last, now)) {
                    dropped.set(0);
                    LOG.warn("dropped {} malformed ship computer repl{} since the last warning; the latest: {}", count,
                            count == 1 ? "y" : "ies", malformed.getMessage());
                }
                return;
            }
            client.execute(() -> LumenClient.get().receive(reply));
        });
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) ->
                client.execute(() -> LumenClient.get().joined(client)));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) ->
                client.execute(() -> LumenClient.get().left()));
    }

    /**
     * Sends one request, on the client thread.
     *
     * @param request the request
     * @return whether the server takes ship computer requests at all
     */
    static boolean send(LumenRequest request) {
        if (!ClientPlayNetworking.canSend(LumenChannels.REQUEST)) {
            return false;
        }
        byte[] bytes;
        try {
            bytes = LumenCodec.encode(request);
        } catch (IllegalArgumentException tooLarge) {
            LOG.warn("a ship computer request could not be encoded: {}", tooLarge.getMessage());
            return false;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeByteArray(bytes);
        if (request instanceof LumenRequest.Call call) {
            dev.voidcraft.adapter.fabric.client.seat.FighterFlightInput.computerOrder(call.tool());
            // The server picks the console a held player attends by their reach: their feet go just ahead.
            dev.voidcraft.adapter.fabric.client.gravity.CrewGravityClient.beforeAction();
        }
        ClientPlayNetworking.send(LumenChannels.REQUEST, buf);
        return true;
    }
}
