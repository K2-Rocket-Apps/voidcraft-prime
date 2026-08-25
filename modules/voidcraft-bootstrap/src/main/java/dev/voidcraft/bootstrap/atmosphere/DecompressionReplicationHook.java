package dev.voidcraft.bootstrap.atmosphere;

import dev.voidcraft.adapter.fabric.atmosphere.DecompressionStateSend;
import dev.voidcraft.adapter.vs.VsShipAdapter;
import dev.voidcraft.contract.atmosphere.DecompressionShipProjection;
import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.domain.atmosphere.DecompressionViewSource;
import dev.voidcraft.domain.hazard.HazardViewSource;
import dev.voidcraft.model.atmosphere.DecompressionShipView;
import dev.voidcraft.model.atmosphere.DecompressionDegradeReason;
import dev.voidcraft.model.atmosphere.DamageControlTask;
import dev.voidcraft.model.hazard.HazardShipView;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.replication.atmosphere.DecompressionReplicationCoordinator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Composition-root P9 bridge from station entitlements to the real Fabric play channel. */
public final class DecompressionReplicationHook {

    private final MinecraftServer server;
    private final VsShipAdapter ships;
    private final StationProtocol stations;
    private final DecompressionViewSource decompression;
    private final HazardViewSource hazards;
    private final DecompressionReplicationCoordinator coordinator =
            new DecompressionReplicationCoordinator();
    private final Map<ShipKey, Long> engineIds = new LinkedHashMap<>();
    private Map<Long, ServerPlayer> online = Map.of();

    public DecompressionReplicationHook(
            MinecraftServer server,
            VsShipAdapter ships,
            StationProtocol stations,
            DecompressionViewSource decompression,
            HazardViewSource hazards) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.stations = Objects.requireNonNull(stations, "stations");
        this.decompression = Objects.requireNonNull(decompression, "decompression");
        this.hazards = Objects.requireNonNull(hazards, "hazards");
    }

    /** Build the complete current role frame and deliver change-only projections after P8. */
    public void publish(Iterable<ShipHandle> activeShips) {
        Objects.requireNonNull(activeShips, "activeShips");
        Map<Long, ServerPlayer> players = new LinkedHashMap<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            players.put(ActorKeys.fromUuid(player.getUUID()).value(), player);
        }
        online = Map.copyOf(players);
        Map<ShipKey, List<DecompressionReplicationCoordinator.Observer>> frame =
                new LinkedHashMap<>();
        Set<ShipKey> active = new LinkedHashSet<>();
        for (ShipHandle handle : activeShips) {
            ShipKey ship = handle.ship();
            active.add(ship);
            ships.engineIdFor(ship).ifPresent(id -> engineIds.put(ship, id));
            List<DecompressionReplicationCoordinator.Observer> observers = new ArrayList<>();
            for (StationSession session : stations.sessionsOf(ship)) {
                if (session.state() != SessionState.OPEN
                        || !stations.permissions().allows(
                                session.role(), CommandDomain.DAMAGE_CONTROL)
                        || !players.containsKey(session.actor().value())) {
                    continue;
                }
                observers.add(new DecompressionReplicationCoordinator.Observer(
                        session.actor().value(), ObserverRelation.OWNER, true));
            }
            frame.put(ship, observers);
        }
        coordinator.publish(this::mergedView, frame, new FabricSink());
        engineIds.keySet().removeIf(ship -> !active.contains(ship));
    }

    /** Connection teardown invalidates the delivery cursor; the client clears on disconnect too. */
    public void disconnect(ActorKey actor) {
        coordinator.disconnect(Objects.requireNonNull(actor, "actor").value());
    }

    int retainedPairs() {
        return coordinator.retainedPairs();
    }

    /**
     * Issue #32's hazard tasks use the existing Damage Control payload and entitlement path rather
     * than a parallel packet that can drift from the station role. The client receives only the
     * task hook — never an unscoped fire inventory — and the projector's existing list cap reports
     * any omission.
     */
    private java.util.Optional<DecompressionShipView> mergedView(ShipKey ship) {
        return merge(decompression.last(ship), hazards.last(ship));
    }

    static java.util.Optional<DecompressionShipView> merge(
            java.util.Optional<DecompressionShipView> decompressionView,
            java.util.Optional<HazardShipView> hazardView) {
        Objects.requireNonNull(decompressionView, "decompressionView");
        Objects.requireNonNull(hazardView, "hazardView");
        if (decompressionView.isEmpty() && hazardView.isEmpty()) {
            return java.util.Optional.empty();
        }
        if (decompressionView.isEmpty()) {
            HazardShipView activeHazards = hazardView.orElseThrow();
            return java.util.Optional.of(new DecompressionShipView(
                    activeHazards.ship(),
                    activeHazards.tick(),
                    0L,
                    compositeVersion(0L, activeHazards.stateVersion()),
                    DecompressionDegradeReason.NONE,
                    List.of(),
                    List.of(),
                    List.of(),
                    activeHazards.tasks(),
                    0,
                    false,
                    false,
                    activeHazards.activeBudgetExhausted()));
        }
        DecompressionShipView base = decompressionView.orElseThrow();
        HazardShipView activeHazards = hazardView.orElse(null);
        List<DamageControlTask> tasks = new ArrayList<>(base.tasks());
        if (activeHazards != null) {
            tasks.addAll(activeHazards.tasks());
        }
        tasks.sort(Comparator.comparingDouble(DamageControlTask::severity)
                .reversed()
                .thenComparing(task -> task.kind().name())
                .thenComparingInt(task -> task.cell().x())
                .thenComparingInt(task -> task.cell().y())
                .thenComparingInt(task -> task.cell().z()));
        long version = compositeVersion(base.stateVersion(),
                activeHazards == null ? 0L : activeHazards.stateVersion());
        return java.util.Optional.of(new DecompressionShipView(
                base.ship(),
                base.tick(),
                base.topologyVersion(),
                version,
                base.degrade(),
                base.sources(),
                base.entityEffects(),
                base.bulkheads(),
                tasks,
                base.candidatesExamined(),
                base.sourceBudgetExhausted(),
                base.entityBudgetExhausted(),
                base.bulkheadBudgetExhausted()
                        || (activeHazards != null && activeHazards.activeBudgetExhausted())));
    }

    private static long compositeVersion(long decompressionVersion, long hazardVersion) {
        if (decompressionVersion < 0L || hazardVersion < 0L) {
            throw new IllegalArgumentException("authoritative state versions must not be negative");
        }
        return Math.addExact(Math.multiplyExact(decompressionVersion, 65L), hazardVersion);
    }

    private final class FabricSink implements DecompressionReplicationCoordinator.Sink {

        @Override
        public boolean send(
                long observerId,
                ShipKey ship,
                DecompressionShipProjection projection) {
            ServerPlayer player = online.get(observerId);
            Long engineId = engineIds.get(ship);
            return player != null && engineId != null
                    && DecompressionStateSend.state(player, engineId, projection);
        }

        @Override
        public boolean clear(long observerId, ShipKey ship) {
            ServerPlayer player = online.get(observerId);
            Long engineId = engineIds.get(ship);
            return player != null && engineId != null
                    && DecompressionStateSend.clear(player, engineId);
        }
    }
}
