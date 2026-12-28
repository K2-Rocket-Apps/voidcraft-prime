package dev.voidcraft.domain.power;

import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.condition.ShipCondition;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerAllocator;
import dev.voidcraft.model.power.PowerAttachedLoad;
import dev.voidcraft.model.power.PowerNetworkId;
import dev.voidcraft.model.power.PowerNodeRole;
import dev.voidcraft.model.power.PowerPublishedView;
import dev.voidcraft.model.ship.ShipKey;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/** Per-network battery policy driven by the ship's committed condition and its own P5 allocation. */
public final class LifeSupportLock {
    public record Status(boolean active, boolean overridden, long stored, long capacity, int secondsLeft) {
        public static final Status EMPTY = new Status(false, false, 0, 0, 0);
    }

    private static final int TICKS_PER_SECOND = 20;
    private final Map<ShipKey, State> states = new HashMap<>();

    private static final class State {
        final Set<PowerNetworkId> locked = new HashSet<>();
        final Map<PowerNetworkId, Long> recovering = new HashMap<>();
        boolean overridden;
        Status status = Status.EMPTY;
    }

    boolean hasBatteries(PowerPublishedView topology) {
        return topology.aggregates().values().stream().anyMatch(grid -> grid.storageCapacity() > 0);
    }

    Set<PowerNetworkId> select(ShipKey ship, long tick, PowerPublishedView topology, PowerAllocator.Index index,
            PowerAllocationView normal, List<PowerAttachedLoad> loads, ShipCondition condition,
            Supplier<PowerAllocationView> generationOnly) {
        State state = states.computeIfAbsent(ship, ignored -> new State());
        Set<PowerNetworkId> batteries = new HashSet<>();
        topology.aggregates().forEach((grid, value) -> {
            if (value.storageCapacity() > 0) {
                batteries.add(grid);
            }
        });
        state.locked.retainAll(batteries);
        state.recovering.keySet().retainAll(batteries);
        boolean missionKilled = condition.causes().stream().anyMatch(cause ->
                cause.kind() == ShipAlertKind.MISSION_KILLED || cause.kind() == ShipAlertKind.SHIP_DESTROYED);
        boolean critical = condition.level() == AlertLevel.CRITICAL;
        Set<PowerNetworkId> shortOfAir = shortOnAir(index, normal, loads);
        boolean allRecovered = !missionKilled;
        Set<PowerNetworkId> generationShort = null;
        for (PowerNetworkId grid : batteries) {
            int generation = normal.flows().get(grid).generation();
            boolean emergency = missionKilled || generation == 0 || critical && shortOfAir.contains(grid);
            if (emergency && !state.overridden) {
                state.locked.add(grid);
            }
            boolean recovering = !missionKilled && generation > 0;
            if (recovering && (state.overridden || state.locked.contains(grid))) {
                if (generationShort == null) {
                    generationShort = shortOnAir(index, generationOnly.get(), loads);
                }
                recovering = !generationShort.contains(grid);
            }
            if (!recovering) {
                state.recovering.remove(grid);
                allRecovered = false;
            } else if (state.overridden || state.locked.contains(grid)) {
                long since = state.recovering.computeIfAbsent(grid, key -> tick);
                if (tick - since >= EmergencyPowerController.RECOVERY_TICKS) {
                    state.locked.remove(grid);
                } else {
                    allRecovered = false;
                }
            }
        }
        if (allRecovered) {
            state.overridden = false;
        }
        return Set.copyOf(state.locked);
    }

    private static Set<PowerNetworkId> shortOnAir(PowerAllocator.Index index, PowerAllocationView allocation,
            List<PowerAttachedLoad> loads) {
        Set<PowerNetworkId> shortfall = new HashSet<>();
        for (PowerAttachedLoad load : loads) {
            var grid = index.attached(load.cell());
            var share = allocation.attached().get(load.key());
            if (load.lifeSupport() && grid != null && share != null && share.served() < share.demand()) {
                shortfall.add(grid);
            }
        }
        return shortfall;
    }

    void measure(ShipKey ship, PowerPublishedView topology, PowerAllocationView allocation,
            PowerAllocator.Index index, List<PowerAttachedLoad> loads) {
        State state = states.get(ship);
        long stored = 0;
        long capacity = 0;
        Map<PowerNetworkId, Long> lockedEnergy = new HashMap<>();
        for (var entry : allocation.storedEnergy().entrySet()) {
            var node = topology.contributions().get(entry.getKey());
            if (node != null && node.role() == PowerNodeRole.STORAGE) {
                stored += entry.getValue();
                capacity += node.declaredCapacity();
                var grid = topology.networkOf().get(entry.getKey());
                if (state.locked.contains(grid)) {
                    lockedEnergy.merge(grid, (long) entry.getValue(), Long::sum);
                }
            }
        }
        Map<PowerNetworkId, Long> airDemand = new HashMap<>();
        for (PowerAttachedLoad load : loads) {
            if (load.lifeSupport() && load.demandWatts() > 0) {
                airDemand.merge(index.attached(load.cell()), (long) load.demandWatts(), Long::sum);
            }
        }
        int seconds = Integer.MAX_VALUE;
        for (PowerNetworkId grid : state.locked) {
            long watts = airDemand.getOrDefault(grid, 0L);
            if (watts > 0) {
                long energy = lockedEnergy.getOrDefault(grid, 0L);
                seconds = (int) Math.min(seconds, energy / (watts * TICKS_PER_SECOND));
            }
        }
        state.status = new Status(!state.locked.isEmpty(), state.overridden, stored, capacity,
                seconds == Integer.MAX_VALUE ? 0 : seconds);
    }

    Status status(ShipKey ship) {
        State state = states.get(ship);
        return state == null ? Status.EMPTY : state.status;
    }

    boolean release(ShipKey ship) {
        State state = states.get(ship);
        if (state == null || state.locked.isEmpty()) {
            return false;
        }
        state.locked.clear();
        state.recovering.clear();
        state.overridden = true;
        return true;
    }

    void forget(ShipKey ship) {
        states.remove(ship);
    }
}
