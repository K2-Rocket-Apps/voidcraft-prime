package dev.voidcraft.adapter.fabric.transporter;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.TransporterConsoleMenu;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends each player seated at a Transporter Operations console the view of its installation (ADR-0152) on
 * {@code voidcraft:transporter_view}: every 4 ticks while it changes, every 100 when it does not, and never to a player
 * whose open menu is not a transporter console.
 */
public final class TransporterNetworking {

    /** The console's view. */
    public static final ResourceLocation VIEW = new ResourceLocation("voidcraft", "transporter_view");

    /** A transport's authoritative moments, for its presentation (ADR-0152 Amendment 5). */
    public static final ResourceLocation CYCLE = new ResourceLocation("voidcraft", "transporter_cycle");

    /** How often a seated player's view is refreshed. */
    public static final int VIEW_EVERY_TICKS = 4;
    /** How often an unchanged view is sent again anyway. */
    public static final int UNCHANGED_EVERY_TICKS = 100;

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/transporter");
    private static final Map<UUID, Sent> SENT = new ConcurrentHashMap<>();

    private TransporterNetworking() {
    }

    /** Registers the publisher; once. */
    public static void registerAll() {
        ServerTickEvents.END_SERVER_TICK.register(TransporterNetworking::publishViews);
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> SENT.remove(handler.getPlayer().getUUID()));
    }

    /**
     * Sends a transport cycle event to every player in its dimension within reach of one of its anchors.
     *
     * @param server the server
     * @param dimension the anchors' dimension
     * @param anchors world points
     * @param radiusMetres how near a player must be
     * @param bytes the event's wire form
     */
    public static void sendCycle(MinecraftServer server, DimensionKey dimension, List<WorldPoint> anchors,
            double radiusMetres, byte[] bytes) {
        ServerLevel level = server.getLevel(ResourceKey.create(Registries.DIMENSION,
                new ResourceLocation(dimension.namespace(), dimension.path())));
        if (level == null || anchors.isEmpty()) {
            return;
        }
        double reach = radiusMetres * radiusMetres;
        for (ServerPlayer player : level.players()) {
            boolean near = false;
            for (WorldPoint anchor : anchors) {
                if (player.distanceToSqr(anchor.x(), anchor.y(), anchor.z()) <= reach) {
                    near = true;
                    break;
                }
            }
            if (near && ServerPlayNetworking.canSend(player, CYCLE)) {
                FriendlyByteBuf buf = PacketByteBufs.create();
                buf.writeByteArray(bytes);
                ServerPlayNetworking.send(player, CYCLE, buf);
            }
        }
    }

    private static void publishViews(MinecraftServer server) {
        long tick = server.getTickCount();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Optional<BridgeStationBlockEntity> console = player.containerMenu instanceof TransporterConsoleMenu menu
                    ? menu.console() : Optional.empty();
            if (console.isEmpty()) {
                SENT.remove(player.getUUID());
                continue;
            }
            Sent sent = SENT.get(player.getUUID());
            if (sent != null && tick - sent.tick() < VIEW_EVERY_TICKS) {
                continue;
            }
            Optional<ShipKey> ship = console.orElseThrow().boundShip();
            Optional<TransporterConsoles.Source> source = TransporterConsoles.source();
            if (ship.isEmpty() || source.isEmpty()) {
                continue;
            }
            var pos = console.orElseThrow().getBlockPos();
            byte[] bytes;
            try {
                bytes = source.orElseThrow().view(ship.orElseThrow(), new BlockCell(pos.getX(), pos.getY(),
                        pos.getZ()), tick).encode();
            } catch (RuntimeException failure) {
                LOG.warn("the transporter view for {} could not be built: {}", player.getGameProfile().getName(),
                        failure.toString());
                SENT.put(player.getUUID(), new Sent(0, tick));
                continue;
            }
            int hash = Arrays.hashCode(bytes);
            if (sent != null && sent.hash() == hash && tick - sent.tick() < UNCHANGED_EVERY_TICKS) {
                continue;
            }
            if (ServerPlayNetworking.canSend(player, VIEW)) {
                FriendlyByteBuf buf = PacketByteBufs.create();
                buf.writeByteArray(bytes);
                ServerPlayNetworking.send(player, VIEW, buf);
            }
            SENT.put(player.getUUID(), new Sent(hash, tick));
        }
    }

    private record Sent(int hash, long tick) {
    }
}
