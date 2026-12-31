package dev.voidcraft.adapter.fabric.navigation;

import dev.voidcraft.adapter.fabric.profile.ProfileCallbacks;
import dev.voidcraft.model.profile.TickWork;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge;
import dev.voidcraft.adapter.fabric.bridge.HelmConsoleMenu;
import dev.voidcraft.application.computer.LumenExplanations;
import dev.voidcraft.contract.navigation.NavMapCodec;
import dev.voidcraft.contract.navigation.NavMapRequest;
import dev.voidcraft.contract.navigation.NavMapView;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandStatus;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationFaultCode;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The Helm map's three channels (Issue #42, ADR-0169 D7).
 *
 * <p><b>{@code voidcraft:nav_map_request}</b>, serverbound: one {@link NavMapRequest}, which level to look at and
 * what is selected. <b>{@code voidcraft:nav_route}</b>, serverbound: a route order, which becomes a
 * {@code nav.set_route} station command under the player's own Helm session, so the station pipeline (lease, role,
 * context) decides it exactly as it decides a key. Both are read with a bounded length, decoded on the network
 * thread by the strict codec, rate-limited per player before anything is queued, and acted on only on the server
 * thread and only for a player whose open menu is a Helm console they are seated at. Neither names a ship: the ship
 * is the console's.
 *
 * <p><b>{@code voidcraft:nav_map}</b>, clientbound: that seat's {@link NavMapView}, projected from the ship's own
 * charts, sent only to that seat, answering each request, again two ticks after an order (once it has drained),
 * and every {@link #REFRESH_TICKS} while the map is open so moving bodies and a stale plan show. It is capped at
 * {@link NavMapCodec#MAX_VIEW_BYTES}; a view over it is sent {@link NavMapView#withoutLegs()}.
 */
public final class NavMapNetworking {

    /** Serverbound: which level and selection. */
    public static final ResourceLocation REQUEST = new ResourceLocation("voidcraft", "nav_map_request");
    /** Serverbound: a route order. */
    public static final ResourceLocation ROUTE = new ResourceLocation("voidcraft", "nav_route");
    /** Clientbound: one seat's view. */
    public static final ResourceLocation VIEW = new ResourceLocation("voidcraft", "nav_map");
    /** Requests and orders one player may queue in a second. */
    public static final int PACKETS_PER_SECOND = 10;
    /** How often an open map is refreshed without being asked. */
    public static final int REFRESH_TICKS = 40;
    /** How long a map stays open without a request from its client: three refreshes. */
    public static final int OPEN_TICKS = 3 * REFRESH_TICKS + 20;

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/navigation");
    private static final Map<UUID, long[]> WINDOWS = new ConcurrentHashMap<>();
    private static final Map<UUID, Open> OPEN = new ConcurrentHashMap<>();

    private NavMapNetworking() {
    }

    /** Registers the receivers and the per-tick publisher; once. */
    public static void registerAll() {
        ServerPlayNetworking.registerGlobalReceiver(REQUEST, (server, player, handler, buf, sender) -> {
            Optional<byte[]> bytes = read(player, buf, "map request");
            if (bytes.isEmpty()) {
                return;
            }
            NavMapRequest request;
            try {
                request = NavMapCodec.decodeRequest(bytes.get());
            } catch (IllegalArgumentException malformed) {
                LOG.debug("dropped a malformed map request from {}: {}", player.getGameProfile().getName(),
                        malformed.getMessage());
                return;
            }
            server.execute(() -> {
                if (player.hasDisconnected()) {
                    return;
                }
                OPEN.put(player.getUUID(), new Open(request, server.getTickCount(), -1L));
                send(player, request);
            });
        });
        ServerPlayNetworking.registerGlobalReceiver(ROUTE, (server, player, handler, buf, sender) -> {
            Optional<byte[]> bytes = read(player, buf, "route order");
            if (bytes.isEmpty()) {
                return;
            }
            CommandPayload.RoutePayload order;
            try {
                order = NavMapCodec.decodeOrder(bytes.get());
            } catch (IllegalArgumentException malformed) {
                LOG.debug("dropped a malformed route order from {}: {}", player.getGameProfile().getName(),
                        malformed.getMessage());
                return;
            }
            server.execute(() -> {
                if (!player.hasDisconnected()) {
                    order(server, player, order);
                }
            });
        });
        ProfileCallbacks.end(TickWork.NAVIGATION, NavMapNetworking::publish);
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            WINDOWS.remove(handler.getPlayer().getUUID());
            OPEN.remove(handler.getPlayer().getUUID());
        });
    }

    private static Optional<byte[]> read(ServerPlayer player, FriendlyByteBuf buf, String what) {
        if (!admit(player.getUUID(), System.nanoTime())) {
            return Optional.empty();
        }
        try {
            byte[] bytes = buf.readByteArray(NavMapCodec.MAX_REQUEST_BYTES);
            if (buf.isReadable()) {
                LOG.debug("dropped a {} with trailing bytes from {}", what, player.getGameProfile().getName());
                return Optional.empty();
            }
            return Optional.of(bytes);
        } catch (RuntimeException oversized) {
            LOG.debug("dropped an oversized {} from {}", what, player.getGameProfile().getName());
            return Optional.empty();
        }
    }

    private static void order(MinecraftServer server, ServerPlayer player, CommandPayload.RoutePayload order) {
        Optional<BridgeStationBlockEntity> console = consoleOf(player);
        if (console.isEmpty()) {
            return;
        }
        Optional<CommandAcknowledgement> ack = console.get().submitAsHelm(player, StationCommandKinds.NAV_SET_ROUTE,
                order);
        if (ack.isEmpty()) {
            player.displayClientMessage(Component.translatable("message.voidcraft.navigation.not_seated"), true);
            return;
        }
        if (ack.get().status() == CommandStatus.REJECTED) {
            player.displayClientMessage(Component.translatable("message.voidcraft.navigation.refused",
                    LumenExplanations.of(ack.get().reason().orElse(StationFaultCode.MALFORMED))), true);
        }
        // The order drains at the start of the next tick; the view two ticks on shows it, or that it was refused.
        OPEN.computeIfPresent(player.getUUID(), (id, open) -> new Open(open.request(), open.lastAsked(),
                server.getTickCount() + 2L));
    }

    private static void publish(MinecraftServer server) {
        long tick = server.getTickCount();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            Open open = OPEN.get(player.getUUID());
            if (open == null) {
                continue;
            }
            if (consoleOf(player).isEmpty() || tick - open.lastAsked() > OPEN_TICKS) {
                OPEN.remove(player.getUUID());
                continue;
            }
            boolean afterOrder = open.resendAt() >= 0 && tick >= open.resendAt();
            boolean refresh = (tick - open.lastAsked()) % REFRESH_TICKS == 0 && tick != open.lastAsked();
            if (afterOrder || refresh) {
                if (afterOrder) {
                    OPEN.put(player.getUUID(), new Open(open.request(), open.lastAsked(), -1L));
                }
                send(player, open.request());
            }
        }
    }

    private static void send(ServerPlayer player, NavMapRequest request) {
        Optional<BridgeStationBlockEntity> console = consoleOf(player);
        Optional<ShipKey> ship = console.flatMap(BridgeStationBlockEntity::boundShip);
        var maps = BridgeStationBridge.navMaps();
        if (ship.isEmpty() || maps.isEmpty() || !ServerPlayNetworking.canSend(player, VIEW)) {
            return;
        }
        byte[] bytes;
        try {
            NavMapView view = maps.get().apply(ship.get(), request);
            try {
                bytes = NavMapCodec.encodeView(view);
            } catch (IllegalArgumentException tooLarge) {
                bytes = NavMapCodec.encodeView(view.withoutLegs());
            }
        } catch (RuntimeException failure) {
            LOG.warn("the navigation map for {} could not be built: {}", player.getGameProfile().getName(),
                    failure.toString());
            return;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeByteArray(bytes);
        ServerPlayNetworking.send(player, VIEW, buf);
    }

    private static Optional<BridgeStationBlockEntity> consoleOf(ServerPlayer player) {
        if (player.containerMenu instanceof HelmConsoleMenu menu) {
            return menu.console();
        }
        // Issue #43: the Captain's console opens the same map, to look at; a route pressed there is the station
        // pipeline's to decide, as any press is.
        if (player.containerMenu instanceof dev.voidcraft.adapter.fabric.bridge.CaptainConsoleMenu menu) {
            return menu.console();
        }
        return Optional.empty();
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

    private record Open(NavMapRequest request, long lastAsked, long resendAt) {
    }
}
