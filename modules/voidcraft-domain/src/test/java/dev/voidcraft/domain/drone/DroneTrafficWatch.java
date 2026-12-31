package dev.voidcraft.domain.drone;

import static dev.voidcraft.domain.drone.DroneRig.SHIP;

import dev.voidcraft.model.drone.DroneAirframeBounds;
import dev.voidcraft.model.drone.DroneFaultCode;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.drone.DroneNavigationStatus;
import dev.voidcraft.model.drone.DroneNavigationView;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.drone.DroneView;
import dev.voidcraft.model.repair.RepairTaskId;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * An onlooker beside one fleet. It reads only what a console shows, so it judges any traffic rule by the same marks:
 * whether two bodies ever overlap, how long drones wait for each other, and whether one keeps coming back to a place
 * where it had already stopped for the same other drone.
 */
final class DroneTrafficWatch {
    private final DroneRig rig;
    private final Map<DroneId, Watch> watches = new HashMap<>();
    private int busiest;

    DroneTrafficWatch(DroneRig rig) {
        this.rig = rig;
    }

    /** Looks once; call it after every tick. */
    void look() {
        busiest = Math.max(busiest, rig.navigator.used(SHIP.ship()));
        var units = rig.drones.consoleReport(SHIP.ship()).orElseThrow().units();
        List<DroneView> drones = units.stream().map(unit -> unit.drone()).toList();
        units.forEach(unit -> watches.computeIfAbsent(unit.drone().id(), id -> new Watch())
                .see(unit.drone(), unit.navigation(), drones));
    }

    /** Most search nodes the ship used in one tick. */
    int busiest() {
        return busiest;
    }

    /** Drone-ticks spent waiting for or stepping aside from traffic. */
    int waiting() {
        return watches.values().stream().mapToInt(watch -> watch.waiting).sum();
    }

    int timeouts() {
        return watches.values().stream().mapToInt(watch -> watch.timeouts).sum();
    }

    boolean overlapped() {
        return watches.values().stream().anyMatch(watch -> watch.overlapped);
    }

    Lap worst() {
        return watches.values().stream().map(watch -> watch.worst)
                .max(java.util.Comparator.comparingInt(Lap::count)).orElseThrow();
    }

    /** How often one drone came back to a place where it had already stopped for the same other drone. */
    record Lap(int count, DroneId drone, DroneId blocker, ModelPoint place) {
    }

    /** One drone as an onlooker sees it. */
    private static final class Watch {
        private static final double SAME_PLACE = .5;
        private static final double AWAY = 1.5;
        private final List<Stop> stops = new ArrayList<>();
        private Object leg;
        private boolean stopped;
        private boolean timedOut;
        private int waiting;
        private int timeouts;
        private boolean overlapped;
        private Lap worst = new Lap(0, null, null, null);

        void see(DroneView unit, DroneNavigationView navigation, List<DroneView> units) {
            boolean out = unit.fault().filter(DroneFaultCode.NAVIGATION_TIMEOUT::equals).isPresent();
            timeouts += out && !timedOut ? 1 : 0;
            timedOut = out;
            for (DroneView other : units) {
                overlapped |= other.id().value() > unit.id().value() && other.state() != DroneState.DESTROYED
                        && unit.state() != DroneState.DESTROYED && overlap(unit, other);
            }
            Object now = List.of(unit.state(), unit.task().map(RepairTaskId::value).orElse(0L));
            if (!now.equals(leg)) {
                leg = now;
                stops.clear();
                stopped = false;
            }
            for (Stop stop : stops) {
                stop.left |= unit.pose().minus(stop.place).length() > AWAY;
            }
            boolean waits = unit.state().flying() && navigation.status() == DroneNavigationStatus.WAITING_TRAFFIC;
            waiting += waits ? 1 : 0;
            boolean stops = waits && navigation.waitingTicks() > 0 && navigation.obstruction().isPresent();
            if (stops && !stopped) {
                stop(unit, navigation.obstruction().orElseThrow(), units);
            }
            stopped = stops;
        }

        private void stop(DroneView unit, ModelPoint obstruction, List<DroneView> units) {
            DroneId blocker = null;
            double nearest = Double.MAX_VALUE;
            for (DroneView other : units) {
                double distance = other.pose().minus(obstruction).length();
                if (!other.id().equals(unit.id()) && distance < nearest) {
                    nearest = distance;
                    blocker = other.id();
                }
            }
            for (Stop stop : stops) {
                if (stop.blocker.equals(blocker) && stop.place.minus(unit.pose()).length() <= SAME_PLACE) {
                    if (stop.left) {
                        stop.left = false;
                        if (++stop.laps > worst.count()) {
                            worst = new Lap(stop.laps, unit.id(), blocker, stop.place);
                        }
                    }
                    return;
                }
            }
            stops.add(new Stop(blocker, unit.pose()));
        }

        private static boolean overlap(DroneView a, DroneView b) {
            DroneAirframeBounds first = DroneAirframeBounds.of(a.grade(), a.state() == DroneState.DAMAGED);
            DroneAirframeBounds second = DroneAirframeBounds.of(b.grade(), b.state() == DroneState.DAMAGED);
            double reach = first.radius() + second.radius();
            return Math.abs(a.pose().x() - b.pose().x()) < reach && Math.abs(a.pose().z() - b.pose().z()) < reach
                    && a.pose().y() - first.below() < b.pose().y() + second.above()
                    && b.pose().y() - second.below() < a.pose().y() + first.above();
        }

        private static final class Stop {
            private final DroneId blocker;
            private final ModelPoint place;
            private boolean left;
            private int laps;

            Stop(DroneId blocker, ModelPoint place) {
                this.blocker = blocker;
                this.place = place;
            }
        }
    }
}
