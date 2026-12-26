package dev.voidcraft.domain.drone;

import static dev.voidcraft.domain.drone.DroneRig.PLATING;
import static dev.voidcraft.domain.drone.DroneRig.SHIP;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.drone.DroneCommand;
import dev.voidcraft.model.drone.DroneFaultCode;
import dev.voidcraft.model.drone.DroneFleetSnapshot;
import dev.voidcraft.model.drone.DroneSnapshot;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.drone.DroneView;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntFunction;

/**
 * The live Bastion exercise without Minecraft: her six shafts, her solid roof and the twelve broken plates of
 * {@code scripts/repair-drone-smoke.py}, in the order its shots break them. It also watches what the fleet loses to
 * traffic, from the outside: where drones stop, who they stop for, and how often they come back to the same place.
 */
final class BastionFleet {
    /** Broken plates in the order of the live run's task numbers: 13 to 18 on her starboard side, 19 to 24 to port. */
    static final List<BlockCell> PLATES = List.of(new BlockCell(14, 39, -89), new BlockCell(13, 39, -89),
            new BlockCell(14, 39, -83), new BlockCell(13, 39, -83), new BlockCell(14, 39, -77),
            new BlockCell(13, 39, -77), new BlockCell(-14, 39, -89), new BlockCell(-15, 39, -89),
            new BlockCell(-14, 39, -83), new BlockCell(-15, 39, -83), new BlockCell(-14, 39, -77),
            new BlockCell(-15, 39, -77));

    /** Plating at the start, in the fleet's locker and in the holds of drones already under way. */
    static final int MATERIALS = 512;

    final DroneBayTrafficTest.MechanicalBays doors = new DroneBayTrafficTest.MechanicalBays();
    final DroneRig rig = new DroneRig(doors);
    final List<DroneBaySite> bays = DroneBayTrafficTest.bastionBays();
    final List<RepairTask> tasks = new ArrayList<>();
    final DroneTrafficWatch watch = new DroneTrafficWatch(rig);

    BastionFleet(int pressureTicks) {
        doors.pressureTicks = pressureTicks;
        rig.fit(bays, 2048);
        for (DroneBaySite bay : bays) {
            rig.drones.commission(SHIP.ship(), bay.id(), ComponentGrade.CAPITAL, "BAY-" + bay.id().value(), true);
        }
        doors.units = this::units;
        for (int x = -25; x <= 25; x++) {
            for (int z = -99; z <= -65; z++) {
                for (int y = 35; y <= 39; y++) {
                    rig.airspace.block(new BlockCell(x, y, z));
                }
            }
        }
        for (BlockCell plate : PLATES) {
            tasks.add(rig.destroy(PLATING, plate));
        }
    }

    void stock() {
        rig.stockLocker(PLATING, MATERIALS - units().stream().mapToInt(u -> rig.drones.holdCount(u.id(), PLATING))
                .sum());
    }

    /** All plating the fleet has, in its locker and in its holds. */
    int materials() {
        return rig.drones.lockerCount(SHIP.ship(), PLATING)
                + units().stream().mapToInt(unit -> rig.drones.holdCount(unit.id(), PLATING)).sum();
    }

    List<DroneView> units() {
        return rig.drones.fleet(SHIP.ship()).orElseThrow().drones();
    }

    /** Rewrites every drone's saved state, as a load would. */
    void place(IntFunction<Start> starts) {
        DroneFleetSnapshot saved = rig.drones.snapshot(SHIP.ship()).orElseThrow();
        List<DroneSnapshot> placed = saved.drones().stream().map(drone -> {
            Start start = starts.apply(drone.id().slot());
            return new DroneSnapshot(drone.id(), drone.bay(), drone.grade(), drone.designation(), start.state(),
                    drone.health(), drone.battery() * start.batteryPercent() / 100,
                    start.pose() == null ? drone.pose() : start.pose(),
                    start.task() < 0 ? List.of() : tasks.get(start.task()).recipe().materials(), List.of(), false);
        }).toList();
        rig.drones.install(new DroneFleetSnapshot(saved.ship(), saved.behavior(), saved.locker(),
                saved.lockerCapacity(), saved.bays(), placed, saved.nextActionSequence()));
        for (DroneBaySite bay : bays) {
            // An airborne drone left its bay open behind it; a docked one sits at the start of the stroke.
            boolean away = starts.apply((int) bay.id().value()).state().away();
            doors.strokes.put(bay.id().value(), away ? DroneBayTravel.end(bay) : 0);
        }
    }

    /** Sends every airborne drone to the plate it started with. */
    void order(IntFunction<Start> starts) {
        for (DroneView unit : units()) {
            Start start = starts.apply(unit.id().slot());
            if (start.task() >= 0) {
                DroneFaultCode refused = rig.drones.command(SHIP.ship(),
                        new DroneCommand.AssignTask(unit.id(), tasks.get(start.task()).id())).orElse(null);
                if (refused != null) {
                    throw new IllegalStateException(unit.id() + " refused its order: " + refused);
                }
            }
        }
    }

    /** One drone's saved state; a task of -1 leaves it to the scheduler. */
    record Start(DroneState state, int batteryPercent, ModelPoint pose, int task) {
    }

    void step() {
        rig.step();
        watch.look();
    }

    boolean settled() {
        return units().stream().allMatch(unit -> unit.state() == DroneState.DOCKED_IDLE
                || unit.state() == DroneState.DOCKED_CHARGING);
    }

    boolean finished() {
        return rig.drones.repairsCompleted() == PLATES.size() && settled();
    }

    /**
     * Flies until all plates stand again and every drone is in its cradle, or the limit is up. A fleet that has
     * already come back to one blocker too often, timed out or touched ends there: it has failed.
     */
    Result fly(int limit, int mostLaps) {
        int first = -1;
        int tick = 0;
        boolean sound = true;
        while (tick < limit && sound && !finished()) {
            step();
            tick++;
            sound = watch.worst().count() <= mostLaps && watch.timeouts() == 0 && !watch.overlapped();
            if (first < 0 && rig.drones.repairsCompleted() > 0) {
                first = tick;
            }
        }
        int adrift = (int) units().stream().filter(unit -> unit.state() == DroneState.DISABLED_ADRIFT).count();
        return new Result(finished(), tick, first, (int) rig.drones.repairsCompleted(), (int) rig.drones.launches(),
                watch.waiting(), watch.timeouts(), adrift, watch.worst(), watch.busiest(), watch.overlapped());
    }

    record Result(boolean finished, int ticks, int firstRepair, int repairs, int launches, int waiting, int timeouts,
            int adrift, DroneTrafficWatch.Lap worst, int busiest, boolean overlapped) {
    }
}
