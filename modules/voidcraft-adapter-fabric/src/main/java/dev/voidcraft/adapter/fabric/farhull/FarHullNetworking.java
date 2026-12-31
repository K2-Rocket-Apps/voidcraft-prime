package dev.voidcraft.adapter.fabric.farhull;

import dev.voidcraft.contract.farhull.FarHullWire;
import java.util.List;
import java.util.Objects;
import java.util.function.Supplier;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Issue #999: the four far-hull channels, and ADR-0187's {@link #BREACH}. A client opts in with a hello; until it does,
 * nothing but a break-in's is sent to it. Every payload is {@link FarHullWire}'s bytes as one byte array, refused whole
 * when malformed.
 */
public final class FarHullNetworking {
    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/far-hull");

    /** Client to server: the version and the player's visual distance. */
    public static final ResourceLocation HELLO = new ResourceLocation("voidcraft", "far_hull_hello");
    /** Server to client: motions and gones. */
    public static final ResourceLocation MOTION = new ResourceLocation("voidcraft", "far_hull_motion");
    /** Server to client: one piece of one shape level. */
    public static final ResourceLocation SHAPE = new ResourceLocation("voidcraft", "far_hull_shape");
    /**
     * Server to client: motions and gones of the ships a break-in shows from the corridor (ADR-0187), in
     * {@link #MOTION}'s bytes; kept apart so the far pass never draws them. Their levels come on {@link #SHAPE}
     * unasked. Sent whatever the player's far-hull distance, since these are no distant ships.
     */
    public static final ResourceLocation BREACH = new ResourceLocation("voidcraft", "far_hull_breach");
    /** Client to server: shape levels wanted. */
    public static final ResourceLocation REQUEST = new ResourceLocation("voidcraft", "far_hull_request");
    /**
     * ADR-0182 Amendment 2: a break-in's hull's outside blocks ({@code FarHullBlocksWire}), to the crews the break-in
     * shows her. A client without it is never sent one, and keeps the far hull.
     */
    public static final ResourceLocation BLOCKS = new ResourceLocation("voidcraft", "far_hull_blocks");

    /** What the server does with what clients send. */
    public interface Handler {
        void hello(ServerPlayer player, int maxRangeMetres);

        void request(ServerPlayer player, List<FarHullWire.Request> requests);

        void left(ServerPlayer player);
    }

    private FarHullNetworking() {
    }

    /**
     * Registers the server receivers; once, at mod start.
     *
     * @param handler the running far-hull service, or null while none runs
     */
    public static void register(Supplier<Handler> handler) {
        Objects.requireNonNull(handler, "handler");
        ServerPlayNetworking.registerGlobalReceiver(HELLO, (server, player, network, buf, sender) -> {
            int range;
            try {
                range = FarHullWire.decodeHello(bytes(buf, FarHullWire.HELLO_BYTES));
            } catch (RuntimeException malformed) {
                LOG.debug("dropped a malformed far hull hello from {}: {}", player.getGameProfile().getName(),
                        malformed.getMessage());
                return;
            }
            server.execute(() -> {
                Handler running = handler.get();
                if (running != null) {
                    running.hello(player, range);
                }
            });
        });
        ServerPlayNetworking.registerGlobalReceiver(REQUEST, (server, player, network, buf, sender) -> {
            List<FarHullWire.Request> requests;
            try {
                requests = FarHullWire.decodeRequest(bytes(buf, FarHullWire.REQUEST_BYTES));
            } catch (RuntimeException malformed) {
                LOG.debug("dropped a malformed far hull request from {}: {}", player.getGameProfile().getName(),
                        malformed.getMessage());
                return;
            }
            server.execute(() -> {
                Handler running = handler.get();
                if (running != null) {
                    running.request(player, requests);
                }
            });
        });
        ServerPlayConnectionEvents.DISCONNECT.register((network, server) -> server.execute(() -> {
            Handler running = handler.get();
            if (running != null) {
                running.left(network.getPlayer());
            }
        }));
    }

    private static byte[] bytes(FriendlyByteBuf buf, int ceiling) {
        byte[] bytes = buf.readByteArray(ceiling);
        if (buf.isReadable()) {
            throw new IllegalArgumentException("trailing bytes");
        }
        return bytes;
    }

    /** @return whether it was sent; false when the client does not listen */
    public static boolean sendMotion(ServerPlayer player, byte[] bytes) {
        return send(player, MOTION, bytes);
    }

    /** @return whether it was sent; false when the client does not listen */
    public static boolean sendBreach(ServerPlayer player, byte[] bytes) {
        return send(player, BREACH, bytes);
    }

    /** @return whether it was sent; false when the client does not listen */
    public static boolean sendShape(ServerPlayer player, byte[] bytes) {
        return send(player, SHAPE, bytes);
    }

    /**
     * @param player who is sent it
     * @param bytes one {@code FarHullBlocksWire} message
     * @return false when their client does not listen on the channel, and nothing was sent
     */
    public static boolean sendBlocks(ServerPlayer player, byte[] bytes) {
        return send(player, BLOCKS, bytes);
    }

    private static boolean send(ServerPlayer player, ResourceLocation channel, byte[] bytes) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(bytes, "bytes");
        if (!ServerPlayNetworking.canSend(player, channel)) {
            return false;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeByteArray(bytes);
        ServerPlayNetworking.send(player, channel, buf);
        return true;
    }
}
