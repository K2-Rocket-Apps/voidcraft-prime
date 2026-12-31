package dev.voidcraft.adapter.fabric.defense;

import dev.voidcraft.adapter.fabric.profile.ProfileCallbacks;
import dev.voidcraft.model.profile.TickWork;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBlockEntity;
import dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge;
import dev.voidcraft.adapter.fabric.bridge.DefenseConsoleMenu;
import dev.voidcraft.contract.hullfield.HullFieldWire;
import dev.voidcraft.model.hullfield.HullFieldReport;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.fabricmc.fabric.api.networking.v1.PacketByteBufs;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * ADR-0148's five clientbound channels. All one-way: there is no client ingress on any of them, and the Defense
 * Console's keys are ordinary menu buttons the station pipeline decides.
 *
 * <ul>
 *   <li>{@link #STATE}: one ship's hull fields for one client ({@code HullFieldStateProjection});</li>
 *   <li>{@link #EVENT}: one hull field moment ({@code HullFieldEventProjection});</li>
 *   <li>{@link #STEALTH}: every stealthed ship in the client's dimension ({@code StealthListProjection});</li>
 *   <li>{@link #OCCUPANCY}: the client's own occupancy ({@code OccupancyProjection});</li>
 *   <li>{@link #VIEW}: the Defense Console's report, sent only to its seat, published here.</li>
 * </ul>
 *
 * <p>Who is sent what is decided in the composition root ({@code HullFieldReplicationHook}); this class only puts the
 * bytes {@link HullFieldWire} made on the wire, so the module that decides audiences never speaks the wire (ADR-0002
 * D1).
 */
public final class HullFieldNetworking {

    /** One ship's hull fields. */
    public static final ResourceLocation STATE = new ResourceLocation("voidcraft", "hull_field_state");
    /** One hull field moment. */
    public static final ResourceLocation EVENT = new ResourceLocation("voidcraft", "hull_field_event");
    /** The dimension's stealthed ships. */
    public static final ResourceLocation STEALTH = new ResourceLocation("voidcraft", "stealth_list");
    /** The player's own occupancy. */
    public static final ResourceLocation OCCUPANCY = new ResourceLocation("voidcraft", "ship_occupancy");
    /** The Defense Console's report. */
    public static final ResourceLocation VIEW = new ResourceLocation("voidcraft", "defense_view");

    /** How often a seated player's report is refreshed. */
    public static final int VIEW_EVERY_TICKS = 5;
    /** How often an unchanged report is sent again anyway. */
    public static final int UNCHANGED_EVERY_TICKS = 100;

    private static final Logger LOG = LoggerFactory.getLogger("voidcraft/hull-field");
    private static final Map<UUID, Sent> SENT = new ConcurrentHashMap<>();

    private HullFieldNetworking() {
    }

    /** Registers the Defense Console report publisher; once. */
    public static void registerAll() {
        ProfileCallbacks.end(TickWork.DEFENSE_NETWORK, HullFieldNetworking::publishViews);
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> SENT.remove(handler.getPlayer().getUUID()));
    }

    /**
     * Sends one payload on one channel to one player, when their client listens on it.
     *
     * @param player the player
     * @param channel one of this class's channels
     * @param bytes the payload's bytes
     * @return whether it was sent
     */
    public static boolean send(ServerPlayer player, ResourceLocation channel, byte[] bytes) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(bytes, "bytes");
        if (!ServerPlayNetworking.canSend(player, channel)) {
            return false;
        }
        FriendlyByteBuf buf = PacketByteBufs.create();
        buf.writeByteArray(bytes);
        ServerPlayNetworking.send(player, channel, buf);
        return true;
    }

    private static void publishViews(MinecraftServer server) {
        long tick = server.getTickCount();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            // The Defense console's report; Damage Control is sent it too, for the transport inhibitors it may set
            // (plan section 5.8).
            Optional<BridgeStationBlockEntity> console = player.containerMenu instanceof DefenseConsoleMenu menu
                    ? menu.console()
                    : player.containerMenu instanceof dev.voidcraft.adapter.fabric.bridge.DamageControlConsoleMenu menu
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
            var views = BridgeStationBridge.defenseViews();
            if (ship.isEmpty() || views.isEmpty()) {
                continue;
            }
            Optional<HullFieldReport> report;
            byte[] bytes;
            try {
                report = views.orElseThrow().apply(ship.orElseThrow());
                if (report.isEmpty()) {
                    continue;
                }
                bytes = HullFieldWire.encodeReport(report.orElseThrow());
            } catch (RuntimeException failure) {
                LOG.warn("the defense view for {} could not be built: {}", player.getGameProfile().getName(),
                        failure.toString());
                SENT.put(player.getUUID(), new Sent(0, tick));
                continue;
            }
            int hash = Arrays.hashCode(bytes);
            if (sent != null && sent.hash() == hash && tick - sent.tick() < UNCHANGED_EVERY_TICKS) {
                continue;
            }
            send(player, VIEW, bytes);
            SENT.put(player.getUUID(), new Sent(hash, tick));
        }
    }

    private record Sent(int hash, long tick) {
    }
}
