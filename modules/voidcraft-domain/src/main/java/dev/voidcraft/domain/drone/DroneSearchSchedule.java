package dev.voidcraft.domain.drone;

import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/** Bounded rounds: arrivals cannot displace an already waiting request, even with a fixed caller order. */
final class DroneSearchSchedule {
    static final int QUANTUM = 256;

    private final ArrayDeque<DroneNavigator.Request> round = new ArrayDeque<>();
    private final Set<DroneNavigator.Request> queued = new HashSet<>();
    private final Map<DroneNavigator.Request, Integer> grants = new HashMap<>();
    private final Map<DroneNavigator.Request, Integer> used = new HashMap<>();
    private final Map<ShipKey, Integer> reserved = new HashMap<>();
    private int serverReserved;

    void begin(Collection<DroneNavigator.Request> active) {
        Set<DroneNavigator.Request> live = new HashSet<>(active);
        round.removeIf(request -> !live.contains(request));
        queued.retainAll(live);
        grants.clear();
        used.clear();
        reserved.clear();
        serverReserved = 0;
        if (round.isEmpty()) {
            round.addAll(active);
            queued.addAll(active);
        }
        int count = round.size();
        for (int i = 0; i < count; i++) {
            DroneNavigator.Request request = round.removeFirst();
            if (reserve(request)) {
                queued.remove(request);
            } else {
                round.addLast(request);
            }
        }
    }

    int available(DroneNavigator.Request request) {
        if (!grants.containsKey(request) && !queued.contains(request)) {
            if (!reserve(request)) {
                round.addLast(request);
                queued.add(request);
            }
        }
        return grants.getOrDefault(request, 0) - used.getOrDefault(request, 0);
    }

    void charge(DroneNavigator.Request request, int amount) {
        used.merge(request, amount, Integer::sum);
    }

    void cancel(DroneNavigator.Request request) {
        round.remove(request);
        queued.remove(request);
        Integer grant = grants.remove(request);
        int spent = used.getOrDefault(request, 0);
        used.remove(request);
        if (grant != null) {
            int refund = grant - spent;
            reserved.merge(request.ship(), -refund, Integer::sum);
            serverReserved -= refund;
        }
    }

    private boolean reserve(DroneNavigator.Request request) {
        int ship = DroneNavigator.SHIP_NODES_PER_TICK - reserved.getOrDefault(request.ship(), 0);
        int server = DroneNavigator.SERVER_NODES_PER_TICK - serverReserved;
        int allowance = Math.min(QUANTUM, Math.min(ship, server));
        if (allowance < DroneNavigator.BOX_COST + 1) {
            return false;
        }
        grants.put(request, allowance);
        reserved.merge(request.ship(), allowance, Integer::sum);
        serverReserved += allowance;
        return true;
    }
}
