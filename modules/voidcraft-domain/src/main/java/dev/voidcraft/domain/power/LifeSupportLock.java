package dev.voidcraft.domain.power;

import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.combat.ShipCombatStatus;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerAllocator;
import dev.voidcraft.model.power.PowerAttachedLoad;
import dev.voidcraft.model.power.PowerBlockRatings;
import dev.voidcraft.model.power.PowerNetworkFlow;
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

/**
 * Per-network battery policy: once a ship is out of the fight, a network's plant is dead, or the ship is CRITICAL and
 * short of air, that network's stored energy feeds only life support. Only a network with life support on it is
 * locked. Nothing here is saved: after a restart the lock is judged again from scratch within a tick, and an off
 * order or a recovery timer in progress is forgotten.
 */
public final class LifeSupportLock {

    /** Why a ship's lock is on; the ordinals are the Engineering panel's wire values. */
    public enum Cause {
        NONE,
        OUT_OF_THE_FIGHT,
        NO_GENERATION,
        CRITICAL_AIR_SHORT
    }

    /**
     * @param active at least one network is locked
     * @param overridden an off order holds until power returns
     * @param recovering a locked network's plant is carrying its air and the recovery timer runs
     * @param stored watt-ticks on the whole ship
     * @param capacity watt-ticks on the whole ship
     * @param reserve watt-ticks of the capacity kept for life support alone (PowerBlockRatings.lifeSupportReserve):
     *     with the lock off, nothing else draws a battery below it
     * @param secondsLeft seconds the locked batteries feed life support at its full draw; 0 when off, and
     *     {@link #UNTIMED} when no locked battery would be drawn on, because a plant carries the air
     * @param lockedNetworks how many networks are locked
     * @param cause the strongest cause among the locked networks
     */
    public record Status(boolean active, boolean overridden, boolean recovering, long stored, long capacity,
            long reserve, int secondsLeft, int lockedNetworks, Cause cause) {
        /** The clock when the lock is on but no battery would feed the air. */
        public static final int UNTIMED = Integer.MAX_VALUE;
        public static final Status EMPTY = new Status(false, false, false, 0, 0, 0, 0, 0, Cause.NONE);
    }

    private static final int TICKS_PER_SECOND = 20;
    private final Map<ShipKey, State> states = new HashMap<>();

    private static final class State {
        final Map<PowerNetworkId, Cause> locked = new HashMap<>();
        final Map<PowerNetworkId, Long> recovering = new HashMap<>();
        boolean overridden;
        Status status = Status.EMPTY;
    }

    boolean hasBatteries(PowerPublishedView topology) {
        return topology.aggregates().values().stream().anyMatch(grid -> grid.storageCapacity() > 0);
    }

    Set<PowerNetworkId> select(ShipKey ship, long tick, PowerPublishedView topology, PowerAllocator.Index index,
            PowerAllocationView normal, List<PowerAttachedLoad> loads, ShipCombatStatus combat, AlertLevel level,
            Supplier<PowerAllocationView> generationOnly) {
        State state = states.computeIfAbsent(ship, ignored -> new State());
        Set<PowerNetworkId> air = airNetworks(index, loads);
        Set<PowerNetworkId> batteries = new HashSet<>();
        topology.aggregates().forEach((grid, value) -> {
            if (value.storageCapacity() > 0 && air.contains(grid)) {
                batteries.add(grid);
            }
        });
        state.locked.keySet().retainAll(batteries);
        state.recovering.keySet().retainAll(batteries);
        boolean outOfTheFight = !combat.inTheFight();
        boolean critical = level == AlertLevel.CRITICAL;
        Set<PowerNetworkId> shortOfAir = shortOnAir(index, normal, loads);
        boolean allRecovered = !outOfTheFight;
        Set<PowerNetworkId> generationShort = null;
        for (PowerNetworkId grid : batteries) {
            int generation = normal.flow(grid).map(PowerNetworkFlow::generation).orElse(0);
            Cause cause = outOfTheFight ? Cause.OUT_OF_THE_FIGHT
                    : generation == 0 ? Cause.NO_GENERATION
                    : critical && shortOfAir.contains(grid) ? Cause.CRITICAL_AIR_SHORT : Cause.NONE;
            if (cause != Cause.NONE && !state.overridden) {
                state.locked.put(grid, cause);
            }
            boolean recovering = !outOfTheFight && generation > 0;
            if (recovering && (state.overridden || state.locked.containsKey(grid))) {
                if (generationShort == null) {
                    generationShort = shortOnAir(index, generationOnly.get(), loads);
                }
                recovering = !generationShort.contains(grid);
            }
            if (!recovering) {
                state.recovering.remove(grid);
                allRecovered = false;
            } else if (state.overridden || state.locked.containsKey(grid)) {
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
        return Set.copyOf(state.locked.keySet());
    }

    private static Set<PowerNetworkId> airNetworks(PowerAllocator.Index index, List<PowerAttachedLoad> loads) {
        Set<PowerNetworkId> grids = new HashSet<>();
        for (PowerAttachedLoad load : loads) {
            var grid = load.lifeSupport() ? index.attached(load.cell()) : null;
            if (grid != null) {
                grids.add(grid);
            }
        }
        return grids;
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

    /**
     * Records the status the panel and Lumen read. The clock is how long each locked network's batteries would feed
     * every working life support unit on it at the unit's full draw, after what its plant still gives them, as fast
     * as the batteries can discharge; the ship's clock is the shortest. It does not depend on whether the rooms need
     * air this tick.
     *
     * @param allocation this tick's solve, whose stored energy is counted
     * @param atFullDraw the same solve with every working life support unit asking its full draw
     */
    void measure(ShipKey ship, PowerPublishedView topology, PowerAllocationView allocation,
            Supplier<PowerAllocationView> atFullDraw) {
        State state = states.get(ship);
        if (state == null) {
            return;
        }
        long stored = 0;
        long capacity = 0;
        long reserve = 0;
        Map<PowerNetworkId, Long> lockedEnergy = new HashMap<>();
        for (var entry : allocation.storedEnergy().entrySet()) {
            var node = topology.contributions().get(entry.getKey());
            if (node != null && node.role() == PowerNodeRole.STORAGE) {
                stored += entry.getValue();
                capacity += node.declaredCapacity();
                reserve += PowerBlockRatings.lifeSupportReserve(node.declaredCapacity());
                var grid = topology.networkOf().get(entry.getKey());
                if (state.locked.containsKey(grid)) {
                    lockedEnergy.merge(grid, (long) entry.getValue(), Long::sum);
                }
            }
        }
        PowerAllocationView full = state.locked.isEmpty() ? allocation : atFullDraw.get();
        long seconds = Long.MAX_VALUE;
        Cause cause = Cause.NONE;
        for (var locked : state.locked.entrySet()) {
            PowerNetworkId grid = locked.getKey();
            long drain = full.flow(grid).map(PowerNetworkFlow::storageDischarge).orElse(0);
            if (drain > 0) {
                seconds = Math.min(seconds, lockedEnergy.getOrDefault(grid, 0L) / (drain * TICKS_PER_SECOND));
            }
            if (cause == Cause.NONE || locked.getValue().ordinal() < cause.ordinal()) {
                cause = locked.getValue();
            }
        }
        boolean recovering = state.recovering.keySet().stream()
                .anyMatch(grid -> state.overridden || state.locked.containsKey(grid));
        int clock = state.locked.isEmpty() ? 0 : (int) Math.min(seconds, Status.UNTIMED);
        state.status = new Status(!state.locked.isEmpty(), state.overridden, recovering, stored, capacity, reserve,
                clock, state.locked.size(), cause);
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
