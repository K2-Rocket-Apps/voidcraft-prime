package dev.voidcraft.adapter.fabric.drone;

import dev.voidcraft.model.drone.DroneConsoleReport;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.drone.DroneNavigationView;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/** Read-only geometry subscription. Fleet status remains available without subscribing to a route. */
final class DroneConsoleDetail {
    static final int REQUEST_INTERVAL = 5;
    static final int SUBSCRIPTION_TICKS = 60;
    static final int MAX_PENDING_PLAYERS = 128;

    private DroneConsoleDetail() {
    }

    record Request(int menu, long ship, int slot) {
        Request {
            if (menu < 0 || slot != -1 && (slot < 1 || slot >= DroneId.SLOTS)) {
                throw new IllegalArgumentException("Invalid drone route subscription");
            }
        }
    }

    /** Network threads replace one small request per player; they never enqueue unbounded server tasks. */
    static final class Inbox {
        private final Map<UUID, Request> pending = new HashMap<>();

        synchronized void offer(UUID player, Request request) {
            if (pending.containsKey(player) || pending.size() < MAX_PENDING_PLAYERS) {
                pending.put(player, request);
            }
        }

        synchronized Request peek(UUID player) {
            return pending.get(player);
        }

        synchronized Request take(UUID player) {
            return pending.remove(player);
        }

        synchronized Request takeDue(UUID player, long previous, long tick) {
            Request request = pending.get(player);
            return request != null && due(previous, tick, request.slot()) ? pending.remove(player) : null;
        }

        synchronized void retain(Set<UUID> connected) {
            pending.keySet().retainAll(connected);
        }

        synchronized void clear() {
            pending.clear();
        }

        synchronized int size() {
            return pending.size();
        }
    }

    static boolean due(long previous, long tick, int slot) {
        return slot == -1 || previous == Long.MIN_VALUE || tick - previous >= REQUEST_INTERVAL;
    }

    static boolean permitted(Request request, int currentMenu, Optional<ShipKey> attended) {
        return request.menu() == currentMenu && attended.filter(ship -> ship.value() == request.ship()).isPresent();
    }

    static DroneConsoleReport project(DroneConsoleReport report, int slot) {
        List<DroneConsoleReport.Unit> units = new ArrayList<>(report.units().size());
        for (var unit : report.units()) {
            var original = unit.navigation();
            boolean selected = unit.drone().id().slot() == slot;
            var view = new DroneNavigationView(original.status(), original.waitingTicks(), original.replans(),
                    original.returnTicks(), original.expandedNodes(),
                    selected ? original.obstruction() : Optional.empty(),
                    selected ? corners(original.route()) : List.of());
            units.add(new DroneConsoleReport.Unit(unit.drone(), unit.returnMarginSeconds(), unit.powered(),
                    unit.cargo(), unit.reserved(), unit.maintenanceTicks(), unit.maintenanceTotal(), unit.fault(),
                    view));
        }
        return new DroneConsoleReport(report.ship(), report.locked(), report.behavior(), report.capacity(),
                report.lockerCapacity(), report.locker(), report.bays(), units, report.tasks(), report.totalTasks(),
                report.observedCargo());
    }

    /** Only remove collinear, monotonic points. Corners, reversals, and the truncated prefix's endpoint survive. */
    static List<ModelPoint> corners(List<ModelPoint> route) {
        List<ModelPoint> result = new ArrayList<>(route.size());
        for (ModelPoint point : route) {
            while (result.size() >= 2
                    && straight(result.get(result.size() - 2), result.get(result.size() - 1), point)) {
                result.remove(result.size() - 1);
            }
            result.add(point);
        }
        return List.copyOf(result);
    }

    private static boolean straight(ModelPoint a, ModelPoint b, ModelPoint c) {
        return a.y() == b.y() && b.y() == c.y() && a.z() == b.z() && b.z() == c.z()
                && (b.x() - a.x()) * (c.x() - b.x()) >= 0
                || a.x() == b.x() && b.x() == c.x() && a.z() == b.z() && b.z() == c.z()
                && (b.y() - a.y()) * (c.y() - b.y()) >= 0
                || a.x() == b.x() && b.x() == c.x() && a.y() == b.y() && b.y() == c.y()
                && (b.z() - a.z()) * (c.z() - b.z()) >= 0;
    }
}
