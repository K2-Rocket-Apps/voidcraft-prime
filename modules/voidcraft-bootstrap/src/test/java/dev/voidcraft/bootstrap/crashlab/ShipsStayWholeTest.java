package dev.voidcraft.bootstrap.crashlab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.scenario.LabShips;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.lab.Approach;
import dev.voidcraft.engine.lab.AtRest;
import dev.voidcraft.engine.lab.CrashLab;
import dev.voidcraft.engine.lab.CrashRun;
import dev.voidcraft.engine.lab.LabBody;
import dev.voidcraft.engine.lab.LabFeet;
import dev.voidcraft.engine.lab.LabGround;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.Landing;
import dev.voidcraft.engine.lab.Scene;
import dev.voidcraft.engine.record.RecordedStep;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * P2-14: only a crash snaps a ship. She stays whole while she stands, lies, carries another one, is towed, docks and
 * lands at 2 m/s, and while she lies there as a wreck. On every build three small ships do this for twenty seconds. The
 * long run takes all 29: ten minutes for the small ones, and for the capital ships ten minutes towed and one minute of
 * everything else.
 */
class ShipsStayWholeTest {

    private static final int SECOND = 60;
    private static final int MINUTE = 60 * SECOND;

    private static Stream<Arguments> doing(List<String> names) {
        return names.stream().flatMap(name -> Stream.of(AtRest.Way.values()).map(way -> Arguments.of(name, way)));
    }

    static Stream<Arguments> sample() {
        return doing(List.of("shuttle", "endeavour3", "halcyon"));
    }

    @ParameterizedTest(name = "{0} {1}")
    @MethodSource("sample")
    void aShipThatDoesNotCrashStaysWhole(String name, AtRest.Way way) {
        staysWhole(name, way, 20 * SECOND);
    }

    static Stream<Arguments> everyShip() {
        return doing(LabShips.names());
    }

    @Tag(Crashes.LONG)
    @ParameterizedTest(name = "{0} {1}, for minutes")
    @MethodSource("everyShip")
    void everyShipStaysWholeForMinutes(String name, AtRest.Way way) {
        boolean ten = LabShips.small().contains(name) || way == AtRest.Way.TOWED;
        staysWhole(name, way, ten ? 10 * MINUTE : MINUTE);
    }

    private static void staysWhole(String name, AtRest.Way way, int steps) {
        AtRest.Stay stay = AtRest.of(way, Crashes.ship(name), Crashes.ship("tow_drone"), Crashes.ship("shuttle"),
                Crashes.TODAY).stay(steps);
        System.out.println(stay);
        assertEquals(List.of(), stay.broken(), stay::toString);
    }

    /** A ship that comes down on a ridge from so many blocks above it, her middle right over it. She lies across it. */
    private static Scene onARidge(String name, double above, double speed) {
        LabHull ship = Crashes.ship(name);
        WorldPoint pivot = Approach.centredAt(ship, Crashes.TODAY, Rotation.IDENTITY, new WorldPoint(0, 0, 0.5))
                .pivot();
        Scene scene = Landing.one(name + " on a ridge at " + speed + " m/s", LabFeet.none(ship), Rotation.IDENTITY,
                speed, LabGround.ridge(Crashes.TODAY, true, 0), Crashes.TODAY, 10 * SECOND);
        LabBody she = scene.bodies().get(0);
        WorldPoint start = new WorldPoint(pivot.x(), she.motion().pivot().y() + above, pivot.z());
        return new Scene(scene.title(), scene.table(), scene.config(), List.of(new LabBody(she.name(), she.kind(),
                she.hull(), new BodyMotion(start, Rotation.IDENTITY, she.motion().velocity(), WorldVector.ZERO),
                she.struts())), scene.meetings(), scene.ground(), scene.groundTop(), scene.outside(), scene.steps());
    }

    /** What these tests look for is there when a ship does crash. */
    @Test
    void aFallOnARidgeSnapsHer() {
        AtRest.Stay stay = new AtRest(onARidge("endeavour3", 0.0, 30.0), List.of(), WorldVector.ZERO).stay(5 * SECOND);
        System.out.println(stay);
        assertFalse(stay.broken().isEmpty(), stay::toString);
    }

    /**
     * The raider stands on legs of stone. Set down on a ridge at 1 m/s these are crushed, and she falls. No quarter of
     * her comes off, and before any part of a twentieth does she is more than four blocks lower. That is a fall at 9 m/s
     * and no landing.
     */
    @ParameterizedTest(name = "from {0} blocks above")
    @ValueSource(doubles = {0.0, 1.0})
    void whatBreaksTheRaiderOnARidgeIsAFall(double above) {
        CrashRun run = CrashLab.run(onARidge("raider", above, 1.0), CrashLab.Script.NONE, false);
        BodyId raider = run.end().bodies().firstKey();
        List<RecordedStep> steps = run.recording().steps();
        ModelPoint centre = run.end().bodies().get(raider).mass().centre();
        int whole = Crashes.ship("raider").count();
        double from = steps.get(0).poses().get(raider).toRegion(centre).y();
        double fell = 0.0;
        for (RecordedStep step : steps) {
            BodyMotion pose = step.poses().get(raider);
            fell = pose == null ? fell : Math.max(fell, from - pose.toRegion(centre).y());
            for (Change change : step.changes()) {
                if (change instanceof Change.Split split && 20 * split.cells().count() >= whole) {
                    double lower = fell;
                    System.out.printf(Locale.ROOT, "step %d: %.0f%% of the raider comes off, %.1f blocks lower%n",
                            split.step(), 100.0 * split.cells().count() / whole, lower);
                    assertTrue(4 * split.cells().count() < whole, () -> "a quarter of her came off: " + split);
                    assertTrue(lower > 4.0, () -> "she had fallen only " + lower + " blocks");
                }
            }
        }
        System.out.printf(Locale.ROOT, "the raider on a ridge from %.0f blocks above at 1 m/s: fell %.1f blocks%n",
                above, fell);
        assertTrue(fell > 4.0, "her legs did not give way, so this shows nothing");
    }
}
