package dev.voidcraft.adapter.fabric.economy;

import dev.voidcraft.application.economy.EconomyDesk;
import io.netty.buffer.Unpooled;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Optional;
import net.fabricmc.fabric.api.networking.v1.S2CPlayChannelEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * {@code voidcraft:economy_prices}, server to client: every item's sell price, sent on join and after a reprice, so
 * the client can show it in tooltips. Display only: the server prices every trade itself.
 */
public final class EconomyPricePacket {

    /** The channel. */
    public static final ResourceLocation CHANNEL = new ResourceLocation("voidcraft", "economy_prices");
    /** The wire version. */
    public static final int VERSION = 1;
    /** The most entries one packet may carry. */
    public static final int MAX_ENTRIES = 16_384;
    /** The longest item id. */
    public static final int MAX_ID = 256;

    private static final Set<UUID> WAITING = ConcurrentHashMap.newKeySet();

    /**
     * @param units price per item in price-table units, only items the server buys
     * @param overPermille what an item pays past the daily allowance, in permille
     */
    public record Prices(Map<String, Long> units, int overPermille) {
        public Prices {
            units = Map.copyOf(units);
        }
    }

    private EconomyPricePacket() {
    }

    /**
     * Notes each client that says it listens on the channel, which can be after it joined, so that {@link
     * #sendWaiting} sends it the prices. Fabric reports the channels while it is still building the connection,
     * before anything can be sent, so the send waits for the server tick. Call once at init.
     */
    public static void listen() {
        S2CPlayChannelEvents.REGISTER.register((handler, sender, server, channels) -> {
            if (channels.contains(CHANNEL)) {
                WAITING.add(handler.player.getUUID());
            }
        });
    }

    /**
     * Sends the prices to every client that registered the channel since the last call. Call on the server thread,
     * once a tick.
     *
     * @param server the server
     * @param desk the world's desk, empty while none is open (the waiting clients are then forgotten)
     */
    public static void sendWaiting(MinecraftServer server, Optional<EconomyDesk> desk) {
        if (WAITING.isEmpty()) {
            return;
        }
        for (UUID id : List.copyOf(WAITING)) {
            WAITING.remove(id);
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player != null && desk.isPresent()) {
                send(player, desk.get());
            }
        }
    }

    /** Sends a desk's prices to one player, when their client listens on the channel. */
    public static void send(ServerPlayer player, EconomyDesk desk) {
        if (!ServerPlayNetworking.canSend(player, CHANNEL)) {
            return;
        }
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        write(buf, desk.prices().prices(), desk.settings().overPermille());
        ServerPlayNetworking.send(player, CHANNEL, buf);
    }

    /** Writes the priced entries of a table. */
    public static void write(FriendlyByteBuf buf, Map<String, Long> prices, int overPermille) {
        Map<String, Long> priced = new HashMap<>();
        prices.forEach((id, units) -> {
            if (units != null && units > 0) {
                priced.put(id, units);
            }
        });
        if (priced.size() > MAX_ENTRIES) {
            throw new IllegalArgumentException("too many prices for one packet: " + priced.size());
        }
        buf.writeVarInt(VERSION);
        buf.writeVarInt(overPermille);
        buf.writeVarInt(priced.size());
        priced.forEach((id, units) -> {
            buf.writeUtf(id, MAX_ID);
            buf.writeVarLong(units);
        });
    }

    /** @return the prices read, refusing an oversized or malformed packet */
    public static Prices read(FriendlyByteBuf buf) {
        int version = buf.readVarInt();
        if (version != VERSION) {
            throw new IllegalArgumentException("unknown economy price packet version " + version);
        }
        int over = buf.readVarInt();
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_ENTRIES) {
            throw new IllegalArgumentException("economy price packet claims " + count + " entries");
        }
        Map<String, Long> units = new HashMap<>();
        for (int i = 0; i < count; i++) {
            String id = buf.readUtf(MAX_ID);
            long price = buf.readVarLong();
            if (price <= 0) {
                throw new IllegalArgumentException("a non-positive price for " + id);
            }
            units.put(id, price);
        }
        return new Prices(units, over);
    }
}
