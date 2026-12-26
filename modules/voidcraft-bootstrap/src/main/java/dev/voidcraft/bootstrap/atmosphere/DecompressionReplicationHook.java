package dev.voidcraft.bootstrap.atmosphere;

import dev.voidcraft.adapter.fabric.atmosphere.DecompressionStateSend;
import dev.voidcraft.bootstrap.engine.EngineShipIds;
import dev.voidcraft.contract.atmosphere.DecompressionShipProjection;
import dev.voidcraft.domain.atmosphere.DecompressionViewSource;
import dev.voidcraft.domain.hazard.HazardViewSource;
import dev.voidcraft.domain.repair.RepairTaskSource;
import dev.voidcraft.model.atmosphere.DecompressionShipView;
import dev.voidcraft.model.atmosphere.DecompressionDegradeReason;
import dev.voidcraft.model.atmosphere.DamageControlTask;
import dev.voidcraft.model.hazard.HazardShipView;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.replication.atmosphere.DecompressionEntitlements;
import dev.voidcraft.replication.atmosphere.DecompressionReplicationCoordinator;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** Composition-root P9 bridge from station entitlements to the real Fabric play channel. */
public final class DecompressionReplicationHook {

    private final MinecraftServer server;
    private final EngineShipIds ships;
    private final StationProtocol stations;
    private final DecompressionViewSource decompression;
    private final HazardViewSource hazards;
    private final Optional<RepairTaskSource> repairs;
    private final DecompressionReplicationCoordinator coordinator =
            new DecompressionReplicationCoordinator();
    private final Map<ShipKey, Long> engineIds = new LinkedHashMap<>();
    private Map<Long, ServerPlayer> online = Map.of();

    public DecompressionReplicationHook(
            MinecraftServer server,
            EngineShipIds ships,
            StationProtocol stations,
            DecompressionViewSource decompression,
            HazardViewSource hazards) {
        this(server, ships, stations, decompression, hazards, Optional.empty());
    }

    public DecompressionReplicationHook(
            MinecraftServer server,
            EngineShipIds ships,
            StationProtocol stations,
            DecompressionViewSource decompression,
            HazardViewSource hazards,
            Optional<RepairTaskSource> repairs) {
        this.server = Objects.requireNonNull(server, "server");
        this.ships = Objects.requireNonNull(ships, "ships");
        this.stations = Objects.requireNonNull(stations, "stations");
        this.decompression = Objects.requireNonNull(decompression, "decompression");
        this.hazards = Objects.requireNonNull(hazards, "hazards");
        this.repairs = Objects.requireNonNull(repairs, "repairs");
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
            frame.put(ship, DecompressionEntitlements.observersOf(
                    stations, ship, players::containsKey));
        }
        coordinator.publish(this::mergedView, frame, new FabricSink());
        pruneRetiredEngineIds(engineIds, active, coordinator);
    }

    static void pruneRetiredEngineIds(
            Map<ShipKey, Long> engineIds,
            Set<ShipKey> active,
            DecompressionReplicationCoordinator coordinator) {
        if (active.containsAll(engineIds.keySet())) {
            return;
        }
        // A retired hull can still have a rejected or byte-budget-deferred erase. Its last
        // engine id is required to retry that erase for every observer who received state.
        Set<ShipKey> retained = coordinator.retainedShips();
        engineIds.keySet().removeIf(ship -> !active.contains(ship) && !retained.contains(ship));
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
        return merge(
                decompression.last(ship),
                hazards.last(ship),
                repairs.map(source -> source.damageControlTasks(ship)).orElse(List.of()),
                repairs.map(source -> source.taskVersion(ship)).orElse(0L));
    }

    static java.util.Optional<DecompressionShipView> merge(
            java.util.Optional<DecompressionShipView> decompressionView,
            java.util.Optional<HazardShipView> hazardView) {
        return merge(decompressionView, hazardView, List.of(), 0L);
    }

    static java.util.Optional<DecompressionShipView> merge(
            java.util.Optional<DecompressionShipView> decompressionView,
            java.util.Optional<HazardShipView> hazardView,
            List<DamageControlTask> repairTasks,
            long repairTaskVersion) {
        Objects.requireNonNull(decompressionView, "decompressionView");
        Objects.requireNonNull(hazardView, "hazardView");
        repairTasks = List.copyOf(Objects.requireNonNull(repairTasks, "repairTasks"));
        if (repairTaskVersion < 0L) {
            throw new IllegalArgumentException("repair task version must not be negative");
        }
        if (decompressionView.isEmpty() && hazardView.isEmpty()) {
            return java.util.Optional.empty();
        }
        if (decompressionView.isEmpty()) {
            HazardShipView activeHazards = hazardView.orElseThrow();
            return java.util.Optional.of(new DecompressionShipView(
                    activeHazards.ship(),
                    activeHazards.tick(),
                    0L,
                    Math.max(activeHazards.stateVersion(), repairTaskVersion),
                    DecompressionDegradeReason.NONE,
                    List.of(),
                    List.of(),
                    List.of(),
                    mergeTasks(activeHazards.tasks(), repairTasks),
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
        tasks.addAll(repairTasks);
        tasks = mergeTasks(tasks, List.of());
        long version = Math.max(base.stateVersion(),
                Math.max(activeHazards == null ? 0L : activeHazards.stateVersion(), repairTaskVersion));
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

    private static List<DamageControlTask> mergeTasks(
            List<DamageControlTask> first, List<DamageControlTask> second) {
        List<DamageControlTask> tasks = new ArrayList<>(first);
        tasks.addAll(second);
        // ADR-0068: the bridge readout's Damage Control list is merged and ordered by the same rule.
        tasks.sort(dev.voidcraft.domain.repair.DamageControlWork.ORDER);
        return List.copyOf(tasks);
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
