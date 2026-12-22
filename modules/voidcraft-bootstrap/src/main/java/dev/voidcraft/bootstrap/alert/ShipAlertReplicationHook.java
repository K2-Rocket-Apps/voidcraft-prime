package dev.voidcraft.bootstrap.alert;

import dev.voidcraft.adapter.fabric.alert.ShipAlertSend;
import dev.voidcraft.bootstrap.engine.ReplicatedShips;
import dev.voidcraft.contract.alert.ShipAlertProjection;
import dev.voidcraft.domain.alert.ShipAlertConditions;
import dev.voidcraft.domain.alert.ShipAlertSystem;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.bridge.BridgeReadoutCadence;
import dev.voidcraft.model.condition.ShipCondition;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.replication.alert.ShipAlertCoordinator;
import dev.voidcraft.replication.alert.ShipAlertEntitlements;
import dev.voidcraft.replication.alert.ShipAlertProjector;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/**
 * Composition-root bridge from Issue #161's alert system to the {@code voidcraft:ship_alerts}
 * channel.
 *
 * <p>Nothing here is a rule, on the {@code BridgeReadoutReplicationHook} model: aggregation, expiry
 * and caps are {@code ShipAlertBook}'s, the condition reads are {@link ShipAlertConditions}', the
 * entitlement rule is {@link ShipAlertEntitlements}', relevance and redaction are
 * {@link ShipAlertProjector}'s and bandwidth is {@link ShipAlertCoordinator}'s — each unit-tested
 * without a server. What this class owns is what needs one: which players are online, which ship
 * each is standing on, and which engine id their client holds for it.
 *
 * <p><b>Cadence.</b> Conditions and the aboard lookup are refreshed once per
 * {@link BridgeReadoutCadence#MIN_PUBLISH_INTERVAL_TICKS}, not every tick: both are reads of
 * bounded, already-committed state (at most thirty-two bridge alerts, one propulsion solution, a
 * ship's weapon mounts, one interference value; one Valkyrien Skies lookup per online player), and
 * the coordinator will not deliver more often than that anyway. Events are recorded the tick they
 * commit, through {@code ShipAlertFeed}, whatever the cadence.
 */
public final class ShipAlertReplicationHook {

    private final MinecraftServer server;
    private final ReplicatedShips ships;
    private final StationProtocol stations;
    private final ShipAlertSystem alerts;
    private final ShipAlertConditions conditions;
    private final ShipAlertCoordinator coordinator = new ShipAlertCoordinator();
    private final Map<ShipKey, Long> engineIds = new LinkedHashMap<>();
    private final Map<ShipKey, ShipCondition> handed = new LinkedHashMap<>();
    private Map<Long, ServerPlayer> online = Map.of();
    private dev.voidcraft.bootstrap.computer.SeatProjections lumen;
    private Map<Long, ShipKey> aboard = Map.of();
    private long lastRefresh = Long.MIN_VALUE;

    /**
     * @param server the live server, used to list online players
     * @param ships the ship adapter: which ship a player is on, and the engine id a client holds
     * @param stations the authoritative station sessions and the permission table
     * @param alerts the alert system
     * @param conditions the committed-condition reader
     */
    public ShipAlertReplicationHook(
            MinecraftServer server,
            ReplicatedShips ships,
            StationProtocol stations,
            ShipAlertSystem alerts,
            ShipAlertConditions conditions) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.stations = Objects.requireNonNull(stations, "stations");
        this.alerts = Objects.requireNonNull(alerts, "alerts");
        this.conditions = Objects.requireNonNull(conditions, "conditions");
    }

    /**
     * Refreshes conditions when due and delivers change-only projections.
     *
     * @param activeShips every ship this tick simulated
     * @param tick the publishing tick
     * @return how many projections were delivered
     */
    public int publish(Iterable<ShipHandle> activeShips, TickStamp tick) {
        Objects.requireNonNull(activeShips, "activeShips");
        Objects.requireNonNull(tick, "tick");
        Set<ShipKey> active = new LinkedHashSet<>();
        for (ShipHandle handle : activeShips) {
            active.add(handle.ship());
            ships.engineIdFor(handle.ship()).ifPresent(id -> engineIds.put(handle.ship(), id));
        }
        alerts.retainOnly(active);
        conditions.retainOnly(active);
        Map<Long, ServerPlayer> players = new LinkedHashMap<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            players.put(ActorKeys.fromUuid(player.getUUID()).value(), player);
        }
        online = Map.copyOf(players);
        // ADR-0068: the book's held conditions are the ship condition's causes, handed over the tick
        // the shared condition changes, so this channel's level and the bridge readout's are one.
        // The condition itself is derived at most once per cadence interval however often it is read.
        for (ShipKey ship : active) {
            ShipCondition condition = conditions.condition(ship);
            if (handed.get(ship) != condition) {
                handed.put(ship, condition);
                alerts.replaceConditions(ship, condition.causes(), tick);
            }
        }
        handed.keySet().removeIf(ship -> !active.contains(ship));
        if (lastRefresh == Long.MIN_VALUE
                || BridgeReadoutCadence.pastInterval(lastRefresh, tick.tick())) {
            lastRefresh = tick.tick();
            Map<Long, ShipKey> standing = new LinkedHashMap<>();
            for (Map.Entry<Long, ServerPlayer> player : players.entrySet()) {
                ships.shipCarrying(player.getValue())
                        .filter(active::contains)
                        .ifPresent(ship -> standing.put(player.getKey(), ship));
            }
            aboard = Map.copyOf(standing);
        }
        Map<ShipKey, List<ShipAlertProjector.Observer>> frame =
                ShipAlertEntitlements.frame(stations, active, aboard, players::containsKey);
        int published = coordinator.publish(ship -> alerts.view(ship, tick), frame, tick.tick(), new FabricSink());
        // After publishing, not before, and only once no client still holds the ship: a ship that just
        // left the active set is cleared from its observers' clients by the call above, that clear
        // needs the engine id, and a refused clear is retried next tick rather than stranded.
        engineIds.keySet().removeIf(ship -> !active.contains(ship) && !coordinator.holds(ship));
        return published;
    }

    /** Connection teardown invalidates the delivery cursor; the client clears on disconnect too. */
    public void disconnect(ActorKey actor) {
        coordinator.disconnect(Objects.requireNonNull(actor, "actor").value());
    }

    /**
     * Hands every projection this hook delivers to the ship computer's tap too (ADR-0136 D5).
     *
     * @param tap the computer's per-seat record
     */
    public void useLumen(dev.voidcraft.bootstrap.computer.SeatProjections tap) {
        this.lumen = java.util.Objects.requireNonNull(tap, "tap");
    }

    private final class FabricSink implements ShipAlertCoordinator.Sink {

        @Override
        public boolean send(long observerId, ShipKey ship, ShipAlertProjection projection) {
            ServerPlayer player = online.get(observerId);
            Long engineId = engineIds.get(ship);
            boolean queued = player != null && engineId != null
                    && ShipAlertSend.projection(player, engineId, projection);
            if (queued && lumen != null) {
                lumen.alerts(observerId, ship, projection);
            }
            return queued;
        }

        @Override
        public boolean clear(long observerId, ShipKey ship) {
            ServerPlayer player = online.get(observerId);
            Long engineId = engineIds.get(ship);
            if (lumen != null) {
                lumen.clear(observerId, dev.voidcraft.bootstrap.computer.SeatProjections.Kind.ALERTS);
            }
            return player != null && engineId != null && ShipAlertSend.clear(player, engineId);
        }
    }
}
