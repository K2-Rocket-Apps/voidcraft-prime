package dev.voidcraft.adapter.fabric.client.navigation;

import dev.voidcraft.adapter.fabric.navigation.NavMapNetworking;
import dev.voidcraft.contract.navigation.NavMapCodec;
import dev.voidcraft.contract.navigation.NavMapRequest;
import dev.voidcraft.contract.navigation.NavMapView;
import dev.voidcraft.model.station.CommandPayload;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.minecraft.network.FriendlyByteBuf;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The client half of the Helm map (ADR-0169 D7): the last view the server sent this seat, and the requests and route
 * orders it sends back. It decides nothing: every place, distance, hazard and route on the map is the server's, and a
 * reconnect or a world change forgets the last view, so a map never shows another session's charts.
 */
public final class NavMapClient {

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/navigation");
    private static final long WARN_GAP_NANOS = 10_000_000_000L;
    private static final AtomicLong LAST_WARNED = new AtomicLong(System.nanoTime() - WARN_GAP_NANOS);

    private static volatile Optional<NavMapView> view = Optional.empty();
    private static volatile long received;

    private NavMapClient() {
    }

    /** Registers the view receiver; once. */
    public static void registerAll() {
        ClientPlayNetworking.registerGlobalReceiver(NavMapNetworking.VIEW, (client, handler, buf, sender) -> {
            NavMapView decoded;
            try {
                decoded = NavMapCodec.decodeView(buf.readByteArray(NavMapCodec.MAX_VIEW_BYTES));
            } catch (RuntimeException malformed) {
                long now = System.nanoTime();
                long last = LAST_WARNED.get();
                if (now - last >= WARN_GAP_NANOS && LAST_WARNED.compareAndSet(last, now)) {
                    LOG.warn("dropped a malformed navigation map: {}", malformed.getMessage());
                }
                return;
            }
            client.execute(() -> {
                view = Optional.of(decoded);
                received++;
            });
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(NavMapClient::reset));
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> client.execute(NavMapClient::reset));
    }

    /** @return the last view the server sent, empty before the first */
    public static Optional<NavMapView> view() {
        return view;
    }

    /** @return how many views have arrived */
    public static long received() {
        return received;
    }

    /** Forgets the last view. */
    public static void reset() {
        view = Optional.empty();
        received = 0;
    }

    /**
     * @param request what to look at
     * @return whether the server takes map requests
     */
    public static boolean request(NavMapRequest request) {
        if (!ClientPlayNetworking.canSend(NavMapNetworking.REQUEST)) {
            return false;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeByteArray(NavMapCodec.encodeRequest(request));
        ClientPlayNetworking.send(NavMapNetworking.REQUEST, buf);
        return true;
    }

    /**
     * @param order a route order
     * @return whether the server takes route orders
     */
    public static boolean order(CommandPayload.RoutePayload order) {
        if (!ClientPlayNetworking.canSend(NavMapNetworking.ROUTE)) {
            return false;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeByteArray(NavMapCodec.encodeOrder(order));
        ClientPlayNetworking.send(NavMapNetworking.ROUTE, buf);
        return true;
    }
}
