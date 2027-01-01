package dev.voidcraft.domain.drone;

import static dev.voidcraft.domain.drone.DroneRig.PLATING;
import static dev.voidcraft.domain.drone.DroneRig.SHIP;
import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.drone.DroneAirframeBounds;
import dev.voidcraft.model.drone.DroneBayId;
import dev.voidcraft.model.drone.DroneBaySite;
import dev.voidcraft.model.drone.DroneCommand;
import dev.voidcraft.model.drone.DroneFleetSnapshot;
import dev.voidcraft.model.drone.DroneId;
import dev.voidcraft.model.drone.DroneNavigationStatus;
import dev.voidcraft.model.drone.DroneSnapshot;
import dev.voidcraft.model.drone.DroneState;
import dev.voidcraft.model.drone.DroneView;
import dev.voidcraft.model.repair.RepairMaterial;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Who goes first where repair drones meet (ADR-0172 D8, Amendment 4). Whatever the meeting, every drone must get where
 * it is going in a time its distance explains, and none may keep coming back to the one it gave way to.
 */
class DroneRightOfWayTest {
    /** One second look at a blocker that has gone by the time a new route is flown is no dance; a third is. */
    private static final int MOST_LAPS = 2;
    /** A capital bay's door stroke and pump one way, with the pump times the fleet cases use. */
    private static final int BAY_PASSAGE = 1_550;
    /** Out to the farthest plate and home, 45 blocks each way at a fifth of a block a tick, with the work. */
    private static final int FLIGHT = 2 * 45 * 5 + 100;
    /** Charging from the reserve, a quarter, to the least charge a second launch needs. */
    private static final int CHARGE = 750;
    /** One checked sidestep of a drone's own width and back, at the slow step it is flown with. */
    private static final int SIDESTEP = 2 * 50;

    /** Where the live run that failed in CI had its drones when the dance began: along z or x, charge, plate. */
    private record Outbound(double x, double z, int batteryPercent, int plate, double alongX, double alongZ) {
    }

    private static final List<Outbound> SLOW_RUN = List.of(new Outbound(14.5, -83.48, 87, 4, 0, 1),
            new Outbound(9.10, -82.5, 98, 2, 1, 0), new Outbound(13.5, -80.12, 89, 3, 0, -1),
            new Outbound(2.30, -87.5, 86, 5, 1, 0), new Outbound(-4.30, -82.3, 99, 0, 1, 0),
            new Outbound(6.10, -77.5, 98, 1, 1, 0));

    @Test
    @DisplayName("the fleet of the failed live run repairs on its first trip, however its start is shaken")
    void theFleetOfTheFailedLiveRunFliesWithoutDancing() {
        // One trip is under way; then two more at most, because a drone called home on its reserve flies once more.
        int limit = FLIGHT + BAY_PASSAGE + 2 * (CHARGE + BAY_PASSAGE + FLIGHT + BAY_PASSAGE);
        judge("live run start", 140, seed -> liveRunStart(seed), limit);
    }

    @Test
    @DisplayName("a fleet from its bays repairs twelve plates on one trip each, however full its batteries are")
    void aFleetFromItsBaysFliesOneTripEach() {
        // Every drone may step aside once for each of the other five, out and home.
        judge("bay start", 60, seed -> bayStart(seed), 2 * BAY_PASSAGE + FLIGHT + 2 * 5 * SIDESTEP);
    }

    private interface FleetCase {
        BastionFleet at(int seed);
    }

    private static void judge(String name, int cases, FleetCase fleet, int limit) {
        List<String> failures = new ArrayList<>();
        Map<Integer, Integer> laps = new TreeMap<>();
        List<Integer> ticks = new ArrayList<>();
        IntStream.range(0, cases).parallel().forEach(seed -> {
            BastionFleet flown = fleet.at(seed);
            BastionFleet.Result result = flown.fly(limit, MOST_LAPS);
            boolean sound = result.finished() && result.repairs() == BastionFleet.PLATES.size()
                    && result.worst().count() <= MOST_LAPS && result.timeouts() == 0 && result.adrift() == 0
                    && !result.overlapped() && result.busiest() <= DroneNavigator.SHIP_NODES_PER_TICK
                    && flown.materials() == BastionFleet.MATERIALS - BastionFleet.PLATES.size();
            synchronized (failures) {
                laps.merge(result.worst().count(), 1, Integer::sum);
                ticks.add(result.ticks());
                if (!sound) {
                    failures.add("seed " + seed + ": " + result + " materials " + flown.materials());
                }
            }
        });
        ticks.sort(null);
        String all = name + ": " + cases + " cases, ticks " + ticks.get(0) + ".." + ticks.get(cases - 1) + ", median "
                + ticks.get(cases / 2) + ", limit " + limit + ", most returns to one blocker " + laps;
        System.out.println(all);
        assertTrue(failures.isEmpty(), () -> all + "; " + failures.size() + " failed, first " + failures.get(0));
    }

    /** Seed 0 is the live run itself; the others start up to six ticks and three tenths of a block away from it. */
    private static BastionFleet liveRunStart(int seed) {
        Random random = new Random(seed);
        BastionFleet fleet = new BastionFleet(1_245 + random.nextInt(41));
        BastionFleet.Start[] starts = new BastionFleet.Start[SLOW_RUN.size() + 1];
        do {
            for (int slot = 1; slot < starts.length; slot++) {
                Outbound out = SLOW_RUN.get(slot - 1);
                double along = seed == 0 ? 0 : (random.nextInt(13) - 6) * .17;
                double aside = seed == 0 ? 0 : (random.nextInt(7) - 3) * .1;
                starts[slot] = new BastionFleet.Start(DroneState.HOLDING, out.batteryPercent,
                        new ModelPoint(out.x + along * out.alongX + aside * Math.abs(out.alongZ), 41.5,
                                out.z + along * out.alongZ + aside * Math.abs(out.alongX)), out.plate);
            }
        } while (tooClose(starts));
        fleet.place(slot -> starts[slot]);
        fleet.stock();
        fleet.order(slot -> starts[slot]);
        return fleet;
    }

    private static boolean tooClose(BastionFleet.Start[] starts) {
        for (int a = 1; a < starts.length; a++) {
            for (int b = a + 1; b < starts.length; b++) {
                if (meets(starts[a].pose(), starts[a].pose(), starts[b].pose())) {
                    return true;
                }
            }
        }
        return false;
    }

    private static BastionFleet bayStart(int seed) {
        Random random = new Random(seed);
        BastionFleet fleet = new BastionFleet(1_245 + random.nextInt(41));
        int[] battery = IntStream.rangeClosed(0, 6).map(slot -> 74 + random.nextInt(27)).toArray();
        fleet.place(slot -> new BastionFleet.Start(battery[slot] == 100 ? DroneState.DOCKED_IDLE
                : DroneState.DOCKED_CHARGING, battery[slot], null, -1));
        fleet.stock();
        return fleet;
    }

    @Test
    void twoReturnersHeadOnPassOnce() {
        Sky sky = new Sky(home(-6.5, .5, 14, 0), home(6.5, .5, -14, 0));
        sky.allHomeWithin(flight(22) + SIDESTEP);
    }

    @Test
    void threeReturnersInARingAllGetHome() {
        // Each stands in the next one's way: along x, along z, and across both.
        Sky sky = new Sky(home(-3.5, .5, 16, 0), home(.5, -3.0, 0, 16), home(.5, 4.0, -16, 0));
        sky.allHomeWithin(flight(22) + 2 * SIDESTEP);
    }

    @Test
    void fourReturnersAcrossOneCrossingAllGetHome() {
        Sky sky = new Sky(home(-5.5, .5, 16, 0), home(5.5, .5, -16, 0), home(.5, -5.5, 0, 16),
                home(.5, 5.5, 0, -16));
        sky.allHomeWithin(flight(24) + 3 * SIDESTEP);
    }

    @Test
    void aReturnerGoesRoundAPausedDroneThatNobodyCanMove() {
        Sky sky = new Sky(home(.5, .5, 0, 14), home(-8.5, .5, 14, 0));
        sky.pause(1);
        sky.homeWithin(2, flight(30) + SIDESTEP);
        assertEquals(new ModelPoint(.5, 10.5, .5), sky.view(1).pose(), "the paused drone keeps its place");
    }

    @Test
    void aDestroyedDroneReleasesTheApproachToAnotherBay() {
        Sky sky = new Sky(new Place(DroneState.RETURN_APPROACH, new ModelPoint(14.5, 12.5, .5), 50,
                new BlockCell(0, 10, 14)), home(-8.5, .5, 14, 0));
        sky.pause(1);
        for (int i = 0; i < 250; i++) {
            sky.step();
        }
        assertFalse(sky.home(2), "the paused drone covers the mouth");
        sky.rig.drones.damage(DroneId.of(SHIP.ship(), 1), 1_000_000);
        assertEquals(DroneState.DESTROYED, sky.view(1).state());
        for (int i = 0; i < 400 && !sky.home(2); i++) {
            sky.step();
        }
        assertTrue(sky.home(2), "the empty approach must be usable without waiting for a traffic timeout");
        assertEquals(1, sky.rig.drones.lockerCount(SHIP.ship(), PLATING), "the survivor brought its plate home");
    }

    @Test
    void anUnknownEscapeRouteDoesNotGiveTheLowerDronePriority() {
        Sky sky = new Sky(new Place(DroneState.RETURN_APPROACH, new ModelPoint(-4.5, 10.5, .5), 50,
                new BlockCell(1, 10, 0), new BlockCell(-1, 10, 0)),
                new Place(DroneState.RETURN_APPROACH, new ModelPoint(.5, 10.5, .5), 50,
                        new BlockCell(-16, 10, 0), new BlockCell(-14, 10, 0)));
        sky.tunnel(-1, 1);
        for (int y = 9; y <= 11; y++) {
            for (int z = -2; z <= 2; z++) {
                sky.rig.airspace.unknown.add(new BlockCell(3, y, z));
            }
        }
        for (int i = 0; i < 65; i++) {
            sky.step();
        }
        assertEquals(10.5, sky.view(1).pose().y(), "uncertainty cannot make the priority drone retreat");
        sky.rig.airspace.unknown.clear();
        sky.rig.airspace.revision++;
        sky.allHomeWithin(flight(24) + 3 * SIDESTEP);
    }

    @Test
    void aConvoyBacksOutOfASingleLaneTunnel() {
        Sky sky = new Sky(home(6.5, .5, -24, 0), home(2.5, .5, -16, 0), home(-1.5, .5, 16, 0));
        sky.tunnel(-6, 6);
        sky.allHomeWithin(flight(40) + 4 * SIDESTEP);
        assertEquals(0, sky.watch.timeouts());
    }

    @Test
    void aReturnerGoesRoundAWallOfThreeThatStand() {
        Sky sky = new Sky(home(.5, .5, 0, 24), home(.5, 4.2, 0, 30), home(.5, -3.2, 0, 36), home(-8.5, .5, 14, 0));
        for (int slot = 1; slot <= 3; slot++) {
            sky.pause(slot);
        }
        sky.homeWithin(4, flight(34) + SIDESTEP);
    }

    @Test
    void aReturnerGoesRoundADroneWhoseBatteryIsDead() {
        Sky sky = new Sky(new Place(DroneState.DISABLED_ADRIFT, new ModelPoint(.5, 10.5, .5), 0, new BlockCell(0, 10,
                14)), home(-8.5, .5, 14, 0));
        sky.rig.power.unpoweredBay = new DroneBayId(1);
        sky.homeWithin(2, flight(30) + SIDESTEP);
    }

    @Test
    void aReturnerAndADamagedOneHeadOnBothGetHome() {
        Sky sky = new Sky(home(-6.5, .5, 14, 0), new Place(DroneState.DAMAGED, new ModelPoint(6.5, 10.5, .5), 50,
                new BlockCell(-14, 10, 0)));
        // A damaged drone limps at half speed.
        sky.allHomeWithin(2 * flight(22) + 2 * SIDESTEP);
    }

    @Test
    void aReturnerGoesRoundOneThatHasNoRouteHome() {
        Sky sky = new Sky(home(.5, .5, 0, 24), home(-8.5, .5, 14, 0));
        BlockCell bay = sky.bays.get(0).mouth();
        for (int x = -6; x <= 6; x++) {
            for (int z = -6; z <= 6; z++) {
                for (int y = -6; y <= 6; y++) {
                    if (Math.max(Math.abs(x), Math.max(Math.abs(y), Math.abs(z))) == 6) {
                        sky.rig.airspace.block(bay.offset(x, y, z));
                    }
                }
            }
        }
        sky.homeWithin(2, flight(30) + SIDESTEP);
    }

    @Test
    @DisplayName("head-on in a passage one body wide, one of the two backs out and both get home")
    void onePassageOneBodyWideLetsBothThrough() {
        Sky sky = new Sky(home(-3.5, .5, 18, 0), home(3.5, .5, -18, 0));
        sky.tunnel(-8, 8);
        // Backing out costs the length of the passage twice at the slow step, then both still have their own way.
        sky.allHomeWithin(2 * flight(30) + 2 * (int) Math.ceil(20 / .08) + SIDESTEP);
    }

    @Test
    @DisplayName("a drone shut in behind goes first out of a dead end")
    void theOneInTheDeadEndGoesFirst() {
        // The lower slot is outside and its bay is at the closed end; the other one is inside, with no side at all.
        Sky sky = new Sky(new Place(DroneState.RETURN_APPROACH, new ModelPoint(9.5, 10.5, .5), 50,
                new BlockCell(-6, 10, 0), new BlockCell(-4, 10, 0)), home(-1.5, .5, 18, 0));
        sky.tunnel(-8, 6);
        sky.plug(-9);
        // It tries the end of the passage first, and the one outside backs off its length and comes in after it.
        sky.allHomeWithin(flight(24) + flight(30) + 2 * (int) Math.ceil(20 / .08) + 2 * SIDESTEP);
    }

    @Test
    void aCarrierThatTurnsUnderAMeetingDoesNotLeaveADebtBehind() {
        Sky sky = new Sky(home(-6.5, .5, 14, 0), home(6.5, .5, -14, 0));
        for (int tick = 0; tick < 200; tick++) {
            // Two ticks in five the hull turns away under both drones.
            double drift = tick % 5 < 2 ? .02 : 0;
            sky.rig.airspace.carrierDrift = pose -> new ModelPoint(pose.x(), pose.y(), pose.z() + drift);
            sky.step();
        }
        sky.rig.airspace.carrierDrift = pose -> pose;
        sky.allHomeWithin(flight(22) + SIDESTEP);
    }

    @Test
    @DisplayName("a way round that uses up the search budget for many ticks is still found from the hold")
    void aMeetingEndsWhenTheSearchUsesUpItsBudgetForManyTicks() {
        Sky sky = new Sky(home(.5, .5, 0, 34), home(-8.5, .5, 14, 0));
        sky.tunnel(-2, 2);
        sky.pause(1);
        // The near way is shut by the paused drone; the other leads round the end of a wall 25 cells wide.
        sky.homeWithin(2, flight(24 + 2 * 14) + SIDESTEP + 200);
        assertTrue(sky.searching >= 10, "the search must really wait for its nodes of the next tick, again and again");
    }

    @Test
    @DisplayName("two to six drones that meet anywhere, among pillars or beside paused ones, all get home")
    void meetingsAnywhereEnd() {
        // The last five once hung for ever: exactly the gap apart, and a hold pressed in between two docked bodies.
        int[] seeds = IntStream.concat(IntStream.range(0, 400), IntStream.of(430, 535, 720, 755, 20_573)).toArray();
        // The farthest bay is 72 blocks of axis moves away, a damaged drone needs twice the time, and every drone may
        // step aside once for each of the other five.
        int limit = 2 * flight(72) + 5 * SIDESTEP;
        List<String> failed = new ArrayList<>();
        IntStream.of(seeds).parallel().forEach(seed -> {
            Meeting meeting = meeting(seed);
            try {
                meeting.sky.homeWithin(meeting.flying, limit);
            } catch (AssertionError late) {
                synchronized (failed) {
                    failed.add("seed " + seed + ": " + late.getMessage());
                }
            }
        });
        assertTrue(failed.isEmpty(), () -> failed.size() + " of " + seeds.length + " meetings failed, one is "
                + failed.get(0));
    }

    private record Meeting(Sky sky, int[] flying) {
    }

    private static Meeting meeting(int seed) {
        Random random = new Random(seed);
        int count = 2 + random.nextInt(5);
        int size = 5 + random.nextInt(8);
        Set<BlockCell> walls = walls(random, size);
        List<Place> places = new ArrayList<>();
        List<Integer> paused = new ArrayList<>();
        for (int tries = 0; places.size() < count && tries < 5_000; tries++) {
            ModelPoint pose = new ModelPoint(random.nextInt(20 * size) / 10.0 - size, 9.8 + random.nextInt(6) / 10.0,
                    random.nextInt(20 * size) / 10.0 - size);
            BlockCell bay = new BlockCell(random.nextInt(4 * size) - 2 * size, 10,
                    random.nextInt(4 * size) - 2 * size);
            boolean waits = !places.isEmpty() && random.nextInt(5) == 0;
            if (fits(pose, bay, waits, places, paused, walls)) {
                places.add(new Place(random.nextInt(6) == 0 ? DroneState.DAMAGED : DroneState.RETURN_APPROACH, pose, 70,
                        bay, bay.offset(2, 0, 0)));
                if (waits) {
                    paused.add(places.size());
                }
            }
        }
        Sky sky = new Sky(places.toArray(Place[]::new));
        walls.forEach(sky.rig.airspace::block);
        paused.forEach(sky::pause);
        return new Meeting(sky, IntStream.rangeClosed(1, places.size()).filter(slot -> !paused.contains(slot))
                .toArray());
    }

    private static Set<BlockCell> walls(Random random, int size) {
        int kind = random.nextInt(4);
        Set<BlockCell> walls = new HashSet<>();
        for (int pillar = 0; kind == 1 && pillar < 6; pillar++) {
            int x = random.nextInt(2 * size) - size, z = random.nextInt(2 * size) - size;
            IntStream.range(0, 22).forEach(y -> walls.add(new BlockCell(x, y, z)));
        }
        for (int x = -30; kind >= 2 && x <= 30; x++) {
            for (int z = -30; z <= 30; z++) {
                walls.add(new BlockCell(x, 7, z));
                if (kind == 2) {
                    walls.add(new BlockCell(x, 12, z));
                }
            }
        }
        return walls;
    }

    /** No body or bay starts in another or in a wall, and nobody is paused in a mouth another drone has to reach. */
    private static boolean fits(ModelPoint pose, BlockCell bay, boolean waits, List<Place> places,
            List<Integer> paused, Set<BlockCell> walls) {
        for (int slot = 1; slot <= places.size(); slot++) {
            Place other = places.get(slot - 1);
            if (meets(pose, pose, other.pose) || Math.abs(other.bay.x() - bay.x()) < 7
                            && Math.abs(other.bay.z() - bay.z()) < 4
                    || paused.contains(slot) && meets(bay.offset(2, 0, 0).centreInModel(), bay.centreInModel(),
                            other.pose)
                    || waits && meets(other.mouth.centreInModel(), other.bay.centreInModel(), pose)) {
                return false;
            }
        }
        return walls.stream().noneMatch(wall -> Math.abs(wall.x() + .5 - pose.x()) < 2.8
                && Math.abs(wall.z() + .5 - pose.z()) < 2.8 && wall.y() < pose.y() + 1.2 && wall.y() + 1 > pose.y() - 1
                || wall.y() >= 9 && wall.y() <= 11 && Math.abs(wall.x() - bay.x()) < 5
                        && Math.abs(wall.z() - bay.z()) < 5);
    }

    private static boolean meets(ModelPoint from, ModelPoint to, ModelPoint standing) {
        DroneAirframeBounds body = DroneAirframeBounds.of(ComponentGrade.CAPITAL, false);
        return DroneTraffic.conflicts(from, to, body, standing, standing, body);
    }

    private static int flight(int blocks) {
        // A ramp up, the way, the approach to the mouth at the slow step, and the undoored cradle.
        return 20 + blocks * 5 + 60 + 120;
    }

    private record Place(DroneState state, ModelPoint pose, int batteryPercent, BlockCell bay, BlockCell mouth) {
        Place(DroneState state, ModelPoint pose, int batteryPercent, BlockCell bay) {
            this(state, pose, batteryPercent, bay, bay.offset(0, 2, 0));
        }
    }

    private static Place home(double x, double z, int bayX, int bayZ) {
        return new Place(DroneState.RETURN_APPROACH, new ModelPoint(x, 10.5, z), 50, new BlockCell(bayX, 10, bayZ));
    }

    /** Capital drones on their way to bays of their own in open space, one plate in each hold. */
    private static final class Sky {
        private final DroneRig rig = new DroneRig();
        private final List<DroneBaySite> bays = new ArrayList<>();
        private final DroneTrafficWatch watch = new DroneTrafficWatch(rig);
        private int searching;

        Sky(Place... places) {
            for (Place place : places) {
                bays.add(new DroneBaySite(new DroneBayId(bays.size() + 1), ComponentGrade.CAPITAL, place.bay,
                        place.mouth, Optional.empty()));
            }
            rig.fit(bays, 64);
            for (DroneBaySite bay : bays) {
                rig.drones.commission(SHIP.ship(), bay.id(), ComponentGrade.CAPITAL, "HOME-" + bay.id().value(), true);
            }
            DroneFleetSnapshot saved = rig.drones.snapshot(SHIP.ship()).orElseThrow();
            List<DroneSnapshot> flying = saved.drones().stream().map(drone -> {
                Place place = places[drone.id().slot() - 1];
                return new DroneSnapshot(drone.id(), drone.bay(), drone.grade(), drone.designation(), place.state,
                        place.state == DroneState.DAMAGED ? 1 : drone.health(),
                        drone.battery() * place.batteryPercent / 100, place.pose,
                        List.of(new RepairMaterial(PLATING, 1)), List.of(), false);
            }).toList();
            rig.drones.install(new DroneFleetSnapshot(saved.ship(), saved.behavior(), saved.locker(),
                    saved.lockerCapacity(), saved.bays(), flying, saved.nextActionSequence()));
        }

        DroneView view(int slot) {
            return rig.drones.drone(DroneId.of(SHIP.ship(), slot)).orElseThrow();
        }

        void pause(int slot) {
            assertTrue(rig.drones.command(SHIP.ship(),
                    new DroneCommand.Pause(DroneId.of(SHIP.ship(), slot))).isEmpty());
        }

        /** A passage along x at z 0, five cells wide inside for a body 3.26 wide, and three high for one of 1.84. */
        void tunnel(int fromX, int toX) {
            for (int x = fromX; x <= toX; x++) {
                for (int z = -12; z <= 12; z++) {
                    for (int y = -4; y <= 24; y++) {
                        if (Math.abs(z) > 2 || y < 9 || y > 11) {
                            rig.airspace.block(new BlockCell(x, y, z));
                        }
                    }
                }
            }
        }

        void plug(int x) {
            for (int z = -12; z <= 12; z++) {
                for (int y = -4; y <= 24; y++) {
                    rig.airspace.block(new BlockCell(x, y, z));
                }
            }
        }

        void step() {
            rig.step();
            watch.look();
            searching += rig.drones.consoleReport(SHIP.ship()).orElseThrow().units().stream()
                    .anyMatch(unit -> unit.navigation().status() == DroneNavigationStatus.WAITING_BUDGET) ? 1 : 0;
            assertFalse(watch.overlapped(), "two bodies overlap");
        }

        void allHomeWithin(int limit) {
            homeWithin(IntStream.rangeClosed(1, bays.size()).toArray(), limit);
        }

        void homeWithin(int slot, int limit) {
            homeWithin(new int[] {slot}, limit);
        }

        private void homeWithin(int[] slots, int limit) {
            int tick = 0;
            while (tick < limit && !IntStream.of(slots).allMatch(slot -> home(slot))) {
                step();
                tick++;
            }
            assertAll(() -> assertTrue(IntStream.of(slots).allMatch(slot -> home(slot)),
                            () -> "not home in " + limit + " ticks: " + rig.drones.consoleReport(SHIP.ship())
                                    .orElseThrow().units()),
                    () -> assertTrue(watch.worst().count() <= MOST_LAPS, () -> "danced: " + watch.worst()),
                    () -> assertEquals(bays.size(), rig.drones.lockerCount(SHIP.ship(), PLATING)
                            + IntStream.rangeClosed(1, bays.size()).map(slot -> rig.drones.holdCount(
                                    DroneId.of(SHIP.ship(), slot), PLATING)).sum(), "no plate is lost on the way"));
        }

        private boolean home(int slot) {
            DroneState state = view(slot).state();
            return state == DroneState.DOCKED_CHARGING || state == DroneState.DOCKED_IDLE;
        }
    }
}
