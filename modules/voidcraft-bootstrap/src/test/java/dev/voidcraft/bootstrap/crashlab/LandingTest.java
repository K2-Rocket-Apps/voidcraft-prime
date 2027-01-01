package dev.voidcraft.bootstrap.crashlab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.scenario.LabShips;
import dev.voidcraft.engine.body.Activity;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyView;
import dev.voidcraft.engine.body.CellMask;
import dev.voidcraft.engine.contact.ContactPatch;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.lab.Approach;
import dev.voidcraft.engine.lab.CrashJudge;
import dev.voidcraft.engine.lab.CrashLab;
import dev.voidcraft.engine.lab.CrashReport;
import dev.voidcraft.engine.lab.CrashRun;
import dev.voidcraft.engine.lab.Fault;
import dev.voidcraft.engine.lab.LabDock;
import dev.voidcraft.engine.lab.LabFeet;
import dev.voidcraft.engine.lab.LabGround;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabKeel;
import dev.voidcraft.engine.lab.Landing;
import dev.voidcraft.engine.lab.Scene;
import dev.voidcraft.engine.lab.Seat;
import dev.voidcraft.engine.lab.Stack;
import dev.voidcraft.engine.lab.Turn;
import dev.voidcraft.engine.record.RecordedStep;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldVector;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * P2-5 and P2-6: a ship that is tipped over, docking, and landing on rock and on soil, alone and stacked. On every
 * build a few small ships do this for twenty seconds. The long run takes all 29, with and without the stone plate, and
 * leaves them lying there for ten minutes.
 */
class LandingTest {

    private static final int SECOND = 60;
    private static final int SHORT = 20 * SECOND;
    private static final int TEN_MINUTES = 600 * SECOND;
    /** By then a ship that was set down has to lie still. */
    private static final int SETTLED = 10 * SECOND;
    /**
     * So long after they touched, two ships that dock lie still against each other. The touch turns them a little, and
     * what they touch with has to take that up as well.
     */
    private static final int STOPPED = 15 * SECOND;
    /** The most a ship may move once she lies still, in blocks. */
    private static final double STILL = 1e-3;

    /** Refuses a ship that went through what was to stop her. Every landing test asks this first. */
    private static void stood(CrashReport report) {
        System.out.print(report.text());
        assertFalse(report.has(Fault.Kind.WENT_THROUGH), () -> "she went through what she touched\n"
                + report.text());
        assertTrue(report.meeting().touchedAt() >= 0, () -> "she never touched it\n" + report.text());
    }

    /** Refuses ships that do not lie still from some step on to the end. */
    private static void lieStill(CrashRun run, int from) {
        List<RecordedStep> steps = run.recording().steps();
        for (BodyView body : run.end().bodies().values()) {
            assertEquals(Activity.RESTING, body.activity(), () -> body.id() + " does not rest\n" + run.report().text());
            BodyMotion then = steps.get(from).poses().get(body.id());
            var centre = body.mass().centre();
            var start = then.toRegion(centre);
            for (RecordedStep step : steps.subList(from, steps.size())) {
                BodyMotion pose = step.poses().get(body.id());
                WorldVector moved = pose.toRegion(centre).minus(start);
                assertTrue(moved.length() <= STILL, () -> body.id() + " crept " + moved + " in step " + step.step()
                        + "\n" + run.report().text());
                assertEquals(then.rotation(), pose.rotation(), () -> body.id() + " turned in step " + step.step());
            }
        }
    }

    private static CrashRun leave(Scene scene) {
        CrashRun run = CrashLab.run(scene, CrashLab.Script.NONE, false);
        stood(run.report());
        assertEquals("[]", run.report().faults().toString(), run.report()::text);
        return run;
    }

    // P2-5

    static Stream<Arguments> tipped() {
        return Stream.of("rock", "soil").flatMap(ground -> Stream.of(Arguments.of("endeavour", ground, "rolled"),
                Arguments.of("endeavour", ground, "pitched"), Arguments.of("halcyon", ground, "rolled")));
    }

    @ParameterizedTest(name = "{0} {2} by 30 degrees, on {1}")
    @MethodSource("tipped")
    void aTippedShipFallsOverAndLiesStill(String name, String ground, String how) {
        LabHull ship = Crashes.ship(name);
        Rotation tipped = how.equals("rolled") ? Turn.about(0, 0, 1, 30) : Turn.about(1, 0, 0, 30);
        CrashRun run = leave(Landing.one(name + " " + how + " by 30 degrees on " + ground, LabFeet.none(ship), tipped,
                0.0, ground(ground), Crashes.TODAY, 3 * SHORT));
        BodyView end = run.end().bodies().get(run.end().bodies().firstKey());
        double fell = Turn.degrees(tipped, end.motion().rotation());
        assertTrue(fell >= 20.0, () -> "she turned by " + fell + " degrees only\n" + run.report().text());
        lieStill(run, 2 * SHORT);
    }

    private static LabGround ground(String name) {
        return name.equals("rock") ? LabGround.rock(Crashes.TODAY) : LabGround.soil(Crashes.TODAY);
    }

    // P2-6, docking

    static Stream<Arguments> docking() {
        return Stream.of("halcyon", "endeavour3", "shuttle").flatMap(name -> Stream.of(0.5, 1.0, 2.0)
                .map(speed -> Arguments.of(name, speed)));
    }

    @ParameterizedTest(name = "{0} docks at {1} m/s")
    @MethodSource("docking")
    void dockingLosesNoBlock(String name, double speed) {
        LabHull ship = Crashes.ship(name);
        dock(name, speed, Approach.noseToNose(ship, ship, speed, Crashes.TODAY));
    }

    static Stream<Arguments> dockingAll() {
        return LabShips.names().stream().flatMap(name -> Stream.of(0.5, 1.0, 2.0)
                .map(speed -> Arguments.of(name, speed)));
    }

    @Tag(Crashes.LONG)
    @ParameterizedTest(name = "{0} docks at {1} m/s")
    @MethodSource("dockingAll")
    void dockingLosesNoBlockForAnyShip(String name, double speed) {
        LabHull ship = Crashes.ship(name);
        Scene scene = LabDock.together(ship, speed, Crashes.TODAY);
        int pads = scene.bodies().get(0).struts().size();
        int gear = scene.bodies().get(0).hull().count() - ship.count();
        int touched = (int) Math.ceil(SECOND * (Approach.GAP + 1.0) / speed);
        Scene bare = Approach.noseToNose(ship, ship, speed, Crashes.TODAY);
        CrashReport bump = CrashLab.run(bare.lasting(touched + STOPPED + 5 * SECOND), CrashLab.Script.NONE, false)
                .report();
        System.out.printf(Locale.ROOT, "BARE BUMP: %s at %.1f m/s lost %d blocks. Docking on %d pads (%d gear "
                + "blocks in addition to %d ship blocks per ship)%n", name, speed, bump.blocksLost(), pads, gear,
                ship.count());
        dock(name, speed, scene);
    }

    /**
     * Docking may dent both, and how deep is printed for the owner. It may not break a block, and once the two lie
     * against each other they go no further into each other.
     */
    private static void dock(String name, double speed, Scene scene) {
        int touched = (int) Math.ceil(SECOND * (Approach.GAP + 1.0) / speed);
        CrashRun run = CrashLab.run(scene.lasting(touched + STOPPED + 5 * SECOND), CrashLab.Script.NONE, false);
        CrashReport report = run.report();
        stood(report);
        System.out.printf(Locale.ROOT, "FOR THE OWNER: %s docks at %.1f m/s, dents of %.2f blocks, both together%n",
                name, speed, report.meeting().depth());
        assertEquals(0, report.blocksLost(), () -> "docking broke something\n" + report.text());
        assertTrue(report.meeting().separationShare() <= CrashJudge.SEPARATION, report::text);
        double sank = sank(run.recording().steps(), (int) report.meeting().touchedAt() + STOPPED);
        assertTrue(sank <= STILL, () -> "they went on into each other by " + sank + "\n" + report.text());
        assertEquals("[]", report.faults().toString(), report::text);
    }

    /**
     * How much further two ships go into each other after some step, at the places where they touched just before it.
     * They hang on nothing, so they may turn round such a place and slide along each other. Both leave it as deep as it
     * was, or open it.
     */
    private static double sank(List<RecordedStep> steps, int stopped) {
        double most = 0.0;
        for (RecordedStep then : steps.subList(stopped - SECOND / 6, stopped)) {
            for (ContactPatch patch : then.patches()) {
                BodyMotion one = then.poses().get(patch.contact().first());
                BodyMotion other = then.poses().get(patch.contact().second().orElseThrow());
                ModelPoint onOne = one.toBody(patch.place());
                ModelPoint onOther = other.toBody(patch.place());
                ModelVector out = one.rotation().unrotate(patch.direction());
                for (RecordedStep now : steps.subList(stopped, steps.size())) {
                    BodyMotion moved = now.poses().get(patch.contact().first());
                    WorldVector apart = moved.toRegion(onOne).minus(now.poses().get(patch.contact().second()
                            .orElseThrow()).toRegion(onOther));
                    most = Math.max(most, -apart.dot(moved.rotation().rotate(out)));
                }
            }
        }
        return most;
    }

    // P2-6, landing on rock

    static Stream<Arguments> landing() {
        return Stream.of("shuttle", "survey_skiff", "endeavour3", "shield_gunboat").flatMap(name ->
                Stream.of(1.0, 2.0).map(speed -> Arguments.of(name, false, speed)));
    }

    @ParameterizedTest(name = "{0}, plate {1}, set down at {2} m/s")
    @MethodSource("landing")
    void aShipSetDownOnRockLiesStillAndLosesNothing(String name, boolean plate, double speed) {
        setDownOnRock(name, plate, speed, 1, SHORT);
    }

    @Test
    void feetUnderAnOffsetCargoCanStopBothShipsWithoutTipping() {
        LabHull ship = Crashes.ship("concordance");
        double speed = 2.0;
        Stack stack = Stack.with(ship, List.of(ship), Crashes.ship("shuttle"), Crashes.TODAY, speed);
        assertEquals(ship, stack.upper());
        Seat.Load load = stack.seat().load();
        double work = load.weight() * (LabFeet.GIVE + 0.5 * speed * speed / LabKeel.GRAVITY);
        assertTrue(load.support() * LabFeet.GIVE >= LabKeel.SPARE * work,
                () -> "balanced support must stop both ships within one stroke: " + load);
    }

    @Test
    void aBroadDeckTakesTheImpactWithoutLeaningOnTheFin() {
        LabHull she = Crashes.ship("strake");
        Seat nearest = Seat.find(she, she, Crashes.TODAY).orElseThrow();
        Stack stack = Stack.with(she, List.of(she), Crashes.ship("shuttle"), Crashes.TODAY, 2.0);
        assertTrue(stack.lowest().feet().isEmpty() && stack.riding().feet().isEmpty());
        assertEquals(she, stack.upper());
        assertTrue(stack.seat().load().deck() > nearest.load().deck(),
                () -> "the nearest static seat leaves the bow overloaded: " + stack.seat());
        setDownOnRock("strake", false, 2.0, 2, SHORT);
    }

    @Test
    void anOffsetLoadNeedsFeetEvenWhenTheKeelWouldHoldBothShipsAtItsCentre() {
        for (String name : List.of("endeavour4", "endeavour5")) {
            LabHull she = Crashes.ship(name);
            LabKeel keel = LabKeel.onRock(she, Crashes.TODAY);
            assertTrue(keel.carries(2 * keel.kilograms()));
            Stack stack = Stack.with(she, List.of(she), Crashes.ship("shuttle"), Crashes.TODAY, 2.0);
            assertEquals(she, stack.upper());
            assertFalse(stack.lowest().feet().isEmpty(), name);
            assertFalse(stack.riding().feet().isEmpty(), name);
            assertTrue(stack.riding().hull().count() > she.count());
            assertTrue(stack.seat().load().support() >= LabKeel.SPARE * stack.seat().load().weight());
        }
    }

    @Test
    void anUnevenBackDoesNotSubstituteADroneForASisterShipWithHerPlate() {
        for (String name : List.of("endeavour4", "endeavour5")) {
            LabHull she = Crashes.withPlate(name);
            assertTrue(she.plate().count() > 0);
            Stack stack = Stack.with(she, List.of(she, Crashes.ship("tow_drone")), Crashes.ship("shuttle"),
                    Crashes.TODAY, 2.0);
            assertEquals(she, stack.upper());
            assertEquals(she.plate().count(), stack.riding().hull().plate().count());
            assertEquals(she.plate().count(), stack.lowest().hull().plate().count());
        }
    }

    static Stream<Arguments> stacks() {
        return Stream.of("shuttle", "endeavour3", "endeavour2", "shield_gunboat").map(name -> Arguments.of(name, false,
                1.0));
    }

    @ParameterizedTest(name = "{0} with another ship on her back, plate {1}, set down at {2} m/s")
    @MethodSource("stacks")
    void stackedShipsLieStillAndLoseNothing(String name, boolean plate, double speed) {
        setDownOnRock(name, plate, speed, 2, SHORT);
    }

    static Stream<Arguments> everyLanding() {
        return LabShips.names().stream().flatMap(name -> (Crashes.withPlate(name).plate().count() == 0
                ? Stream.of(false) : Stream.of(false, true)).flatMap(plate -> Stream.of(0.5, 1.0, 2.0)
                        .map(speed -> Arguments.of(name, plate, speed))));
    }

    @Tag(Crashes.LONG)
    @ParameterizedTest(name = "{0}, plate {1}, set down at {2} m/s, for ten minutes")
    @MethodSource("everyLanding")
    void everyShipLiesStillOnRockForTenMinutes(String name, boolean plate, double speed) {
        setDownOnRock(name, plate, speed, 1, SETTLED + TEN_MINUTES);
        setDownOnRock(name, plate, speed, 2, SETTLED + TEN_MINUTES);
    }

    /**
     * Her keel has to carry her and whatever stands on her. A ship whose keel does not is put on lab feet, and the
     * owner is told. On her back stands another of her kind, or a tow drone where her back has no place for one. A ship
     * whose back has no place for either stands on the back of a shuttle.
     */
    private static void setDownOnRock(String name, boolean plate, double speed, int ships, int steps) {
        LabHull she = plate ? Crashes.withPlate(name) : Crashes.ship(name);
        Scene scene;
        LabFeet lowest;
        if (ships == 1) {
            lowest = LabFeet.standing(she, Crashes.TODAY, speed, 0.0).orElseThrow();
            scene = Landing.one(title(lowest.hull(), plate, speed), lowest, Rotation.IDENTITY, speed, ground("rock"),
                    Crashes.TODAY, steps);
        } else {
            Stack stack = Stack.with(she, List.of(she, Crashes.ship("tow_drone")), Crashes.ship("shuttle"),
                    Crashes.TODAY, speed);
            lowest = stack.lowest();
            stack.bare().ifPresent(load -> System.out.printf(Locale.ROOT,
                    "%s under %s, combined centre (%.2f, %.2f): keel holds %.2f MN, weight %.2f MN,"
                            + " deck holds %.2f MN, cargo %.2f MN, %d feet below and %d between%n",
                    name, stack.upper().name(), load.x(), load.z(), load.support() / 1e6, load.weight() / 1e6,
                    load.deck() / 1e6, load.cargo() / 1e6, stack.lowest().feet().size(), stack.riding().feet().size()));
            if (stack.bare().isEmpty()) {
                System.out.printf(Locale.ROOT, "%s under %s, no bare seat, %d feet below and %d between%n", name,
                        stack.upper().name(), lowest.feet().size(), stack.riding().feet().size());
            }
            scene = Landing.stack(title(lowest.hull(), plate, speed) + " with " + stack.upper().name()
                    + " on her back", stack, speed, ground("rock"), Crashes.TODAY, steps);
        }
        if (!lowest.feet().isEmpty()) {
            LabKeel keel = LabKeel.onRock(she, Crashes.TODAY);
            System.out.printf(Locale.ROOT, "FOR THE OWNER: %s, plate %s, %d in the stack: %d blocks hold %.2f of her"
                    + " own weight, so she lands on %d lab feet%n", name, plate, ships, keel.cells(), keel.share(),
                    lowest.feet().size());
        }
        CrashRun run = leave(scene);
        assertEquals(0, run.report().blocksLost(), () -> "landing broke something\n" + run.report().text());
        lieStill(run, SETTLED);
    }

    private static String title(LabHull lowest, boolean plate, double speed) {
        return lowest.name() + (plate ? " with her plate" : "") + " on rock at " + speed + " m/s";
    }

    // P2-6, landing on soil

    static Stream<Arguments> soil() {
        return Stream.of(Arguments.of("halcyon", false, 1.0), Arguments.of("endeavour3", false, 1.0),
                Arguments.of("shield_gunboat", false, 1.0), Arguments.of("shuttle", false, 2.0));
    }

    @ParameterizedTest(name = "{0}, plate {1}, set down on soil at {2} m/s")
    @MethodSource("soil")
    void aShipSetDownOnSoilStopsAndLiesStill(String name, boolean plate, double speed) {
        setDownOnSoil(name, plate, speed, SHORT);
    }

    static Stream<Arguments> everySoil() {
        return everyLanding().filter(landing -> LabShips.small().contains((String) landing.get()[0])
                || landing.get()[2].equals(1.0));
    }

    @Tag(Crashes.LONG)
    @ParameterizedTest(name = "{0}, plate {1}, set down on soil at {2} m/s, for ten minutes")
    @MethodSource("everySoil")
    void everyShipLiesStillOnSoilForTenMinutes(String name, boolean plate, double speed) {
        setDownOnSoil(name, plate, speed, SETTLED + TEN_MINUTES);
    }

    private static void setDownOnSoil(String name, boolean plate, double speed, int steps) {
        LabHull hull = plate ? Crashes.withPlate(name) : Crashes.ship(name);
        LabFeet ship = LabFeet.none(hull);
        String title = name + (plate ? " with her plate" : "") + " on soil at " + speed + " m/s";
        // The plate under her is not a part of her, so it does not make her a ship that stands on stone.
        if (LabFeet.standsOnStone(Crashes.ship(name))) {
            CrashReport own = CrashLab.run(Landing.one(title + ", on her own stone legs", ship, Rotation.IDENTITY,
                    speed, ground("soil"), Crashes.TODAY, SHORT), CrashLab.Script.NONE, false).report();
            System.out.printf(Locale.ROOT, "FOR THE OWNER: %s stands on stone; she loses %d blocks on soil%n", name,
                    own.blocksLost());
            ship = LabFeet.onSoil(hull, Crashes.TODAY, speed);
        }
        double byHand = LabKeel.onRock(ship.hull(), Crashes.TODAY).depthInSoil(Crashes.TODAY, speed).orElse(
                Double.NaN);
        CrashRun run = leave(Landing.one(title, ship, Rotation.IDENTITY, speed, ground("soil"), Crashes.TODAY,
                steps));
        BodyMotion end = run.end().bodies().get(run.end().bodies().firstKey()).motion();
        System.out.printf(Locale.ROOT, "%s: %.2f blocks deep, %.1f degrees off level, by hand %.2f%n", title,
                deepest(run, ship.hull()), Turn.degrees(Rotation.IDENTITY, end.rotation()), byHand);
        lieStill(run, SETTLED);
        long stones = lostOf(run, hull.plate());
        if (stones > 0) {
            System.out.printf(Locale.ROOT, "FOR THE OWNER: %s breaks %d of the %d stones of her plate%n", title, stones,
                    hull.plate().count());
        }
        if (LabShips.small().contains(name)) {
            assertEquals(0, run.report().blocksLost() - stones, () -> "her hull lost blocks\n" + run.report().text());
        }
    }

    /** How far the lowest block that is still hers lies under the top of the ground. A ship that leans lies deeper. */
    private static double deepest(CrashRun run, LabHull hull) {
        BodyId first = run.end().bodies().firstKey();
        Set<BlockCell> gone = new HashSet<>();
        for (RecordedStep step : run.recording().steps()) {
            for (Change change : step.changes()) {
                if (change instanceof Change.CellLost lost && lost.body().equals(first)) {
                    gone.add(lost.cell());
                } else if (change instanceof Change.Debris debris && debris.parent().equals(first)) {
                    gone.addAll(debris.cells().cells());
                } else if (change instanceof Change.Split split && split.parent().equals(first)) {
                    gone.addAll(split.cells().cells());
                }
            }
        }
        BodyMotion end = run.end().bodies().get(first).motion();
        double lowest = Double.POSITIVE_INFINITY;
        for (int i = 0; i < hull.count(); i++) {
            BlockCell cell = hull.cell(i);
            for (int corner = 0; corner < 8 && !gone.contains(cell); corner++) {
                lowest = Math.min(lowest, end.toRegion(new ModelPoint(cell.x() + (corner & 1),
                        cell.y() + (corner >> 1 & 1), cell.z() + (corner >> 2))).y());
            }
        }
        return -lowest;
    }

    /** How many of these cells of the first ship are gone at the end. */
    private static long lostOf(CrashRun run, CellMask cells) {
        BodyId first = run.end().bodies().firstKey();
        return run.recording().steps().stream().flatMap(step -> step.changes().stream())
                .filter(change -> change instanceof Change.CellLost lost && lost.body().equals(first)
                        && cells.contains(lost.cell())).count();
    }
}
