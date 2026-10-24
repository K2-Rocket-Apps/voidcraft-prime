package dev.voidcraft.adapter.fabric.computer;

import dev.voidcraft.contract.computer.LumenCodec;
import dev.voidcraft.contract.computer.LumenReply;
import dev.voidcraft.contract.computer.LumenRequest;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Registers {@code voidcraft:lumen_request} and sends {@code voidcraft:lumen_reply} (ADR-0136 D7).
 *
 * <p>A request is read with a bounded length, decoded on the network thread by the strict codec, and handed to the
 * server thread; a packet names no ship, station or session, so the sender's own state is all that is consulted.
 * Before anything is queued on the server thread, a per-player limit of {@value #PACKETS_PER_SECOND} packets a second
 * drops a flood on the network thread, so a client cannot fill the server's task queue.
 */
public final class LumenNetworking {

    /** Requests one player may queue on the server thread in a second. */
    public static final int PACKETS_PER_SECOND = 30;

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/lumen");
    private static final Map<UUID, long[]> WINDOWS = new ConcurrentHashMap<>();

    private LumenNetworking() {
    }

    /** Registers the receiver and forgets a player's window when they leave; once. */
    public static void registerAll() {
        ServerPlayNetworking.registerGlobalReceiver(LumenChannels.REQUEST, (server, player, handler, buf, sender) -> {
            if (!admit(player.getUUID(), System.nanoTime())) {
                return;
            }
            byte[] bytes;
            try {
                bytes = buf.readByteArray(LumenCodec.MAX_REQUEST_BYTES);
            } catch (RuntimeException oversized) {
                LOG.debug("dropped an oversized lumen request from {}", player.getGameProfile().getName());
                return;
            }
            if (buf.isReadable()) {
                LOG.debug("dropped a lumen request with trailing bytes from {}", player.getGameProfile().getName());
                return;
            }
            LumenRequest request;
            try {
                request = LumenCodec.decodeRequest(bytes);
            } catch (IllegalArgumentException malformed) {
                LOG.debug("dropped a malformed lumen request from {}: {}", player.getGameProfile().getName(),
                        malformed.getMessage());
                return;
            }
            // Decoded on the network thread; acted on only on the server thread.
            server.execute(() -> LumenBridge.handle(player, request));
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> WINDOWS.remove(handler.getPlayer()
                .getUUID()));
    }

    /**
     * Sends one reply to one player.
     *
     * @param player the recipient
     * @param reply the message
     * @return whether it was sent
     */
    public static boolean send(ServerPlayer player, LumenReply reply) {
        if (!ServerPlayNetworking.canSend(player, LumenChannels.REPLY)) {
            return false;
        }
        byte[] bytes;
        try {
            bytes = LumenCodec.encode(reply);
        } catch (IllegalArgumentException tooLarge) {
            LOG.warn("a lumen reply to {} could not be encoded: {}", player.getGameProfile().getName(),
                    tooLarge.getMessage());
            return false;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeByteArray(bytes);
        ServerPlayNetworking.send(player, LumenChannels.REPLY, buf);
        return true;
    }

    /** One-second fixed window per player, on the network thread. */
    static boolean admit(UUID player, long nowNanos) {
        long[] window = WINDOWS.computeIfAbsent(player, ignored -> new long[] {nowNanos, 0});
        synchronized (window) {
            if (nowNanos - window[0] >= 1_000_000_000L) {
                window[0] = nowNanos;
                window[1] = 0;
            }
            if (window[1] >= PACKETS_PER_SECOND) {
                return false;
            }
            window[1]++;
            return true;
        }
    }
}
