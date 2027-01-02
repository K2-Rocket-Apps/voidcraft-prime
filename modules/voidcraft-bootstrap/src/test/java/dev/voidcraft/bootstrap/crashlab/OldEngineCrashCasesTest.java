package dev.voidcraft.bootstrap.crashlab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.body.Activity;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.body.BodyView;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.force.ForceFrame;
import dev.voidcraft.engine.force.Gravity;
import dev.voidcraft.engine.lab.Approach;
import dev.voidcraft.engine.lab.CrashJudge;
import dev.voidcraft.engine.lab.CrashLab;
import dev.voidcraft.engine.lab.CrashRun;
import dev.voidcraft.engine.lab.LabBody;
import dev.voidcraft.engine.lab.LabGround;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.lab.Meeting;
import dev.voidcraft.engine.lab.MeetingReport;
import dev.voidcraft.engine.lab.Scene;
import dev.voidcraft.engine.lab.Turn;
import dev.voidcraft.engine.record.RecordedStep;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * P2-10: the seven crashes the old engine got wrong. Each has the number of its GitHub issue, and the speed that was
 * measured there.
 */
class OldEngineCrashCasesTest {

    private static final WorldVector AHEAD = new WorldVector(0, 0, 1);
    private static final WorldVector UP = new WorldVector(0, 1, 0);
    /**
     * Three quarters of a second after the start of under-hit the two ships are done with each other. A script is asked
     * once a tick, so this is the first step of a tick: 1, 4, 7 and so on.
     */
    private static final long AFTER_THE_HIT = 46;

    /** Issues 995 and 1005: one block each while closing, and apart again at 9 m/s. */
    @Test
    void ram30() {
        LabHull ship = Crashes.ship("endeavour");
        CrashRun run = CrashLab.run(Approach.noseToNose(ship, ship, 30.469, Crashes.TODAY));
        Crashes.accepted(run);
        workWhileClosing(run.report().meeting());
    }

    /** Issues 995 and 1005: 5 of 6,332 MJ while closing, and a thousand blocks each afterwards. */
    @Test
    void ram100() {
        LabHull ship = Crashes.ship("endeavour");
        CrashRun run = CrashLab.run(Approach.noseToNose(ship, ship, 101.012, Crashes.TODAY));
        Crashes.accepted(run);
        workWhileClosing(run.report().meeting());
        assertTrue(run.report().meeting().depth() >= 25.0, run.report()::text);
    }

    private static void workWhileClosing(MeetingReport meeting) {
        assertTrue(meeting.damageClosing() > 0.5 * meeting.damage(), meeting::toString);
        assertTrue(meeting.separationSpeed() <= CrashJudge.SEPARATION * meeting.closingSpeed(), meeting::toString);
    }

    /** Issue 1006: the upper ship shot up and flipped, and neither hull had a scratch. */
    @Test
    void underHit() {
        CrashRun run = CrashLab.run(fromBelow());
        Crashes.accepted(run);
        bothDamagedWhereTheyTouch(run);
        assertTrue(run.end().body(new BodyId(2)).motion().spin().length() > 0.05, () -> "the upper ship does not turn\n"
                + run.report().text());
    }

    /** The fifth Endeavour climbs nose up into the belly of a hovering one, 8 blocks ahead of her centre. */
    private static Scene fromBelow() {
        LabHull lower = Crashes.ship("endeavour5");
        LabHull upper = Crashes.ship("endeavour");
        BodyMotion climbing = Approach.centredAt(lower, Crashes.TODAY, Turn.about(1, 0, 0, -90),
                new WorldPoint(0, 0, 8));
        BodyMotion hovering = Approach.centredAt(upper, Crashes.TODAY, Rotation.IDENTITY, WorldPoint.ORIGIN);
        return Approach.ram("under-hit", lower, climbing, upper, hovering, UP, 77.15, Crashes.TODAY);
    }

    private static void bothDamagedWhereTheyTouch(CrashRun run) {
        List<BlockCell> upper = new ArrayList<>();
        List<BlockCell> lower = new ArrayList<>();
        for (RecordedStep step : run.recording().steps()) {
            for (Change change : step.changes()) {
                if (change instanceof Change.CellLost gone) {
                    (gone.body().value() == 1 ? lower : upper).add(gone.cell());
                }
            }
        }
        assertTrue(!upper.isEmpty() && !lower.isEmpty(), () -> "only one of them lost blocks\n" + run.report().text());
        // The nose of the lower ship is at high z, and the belly of the upper one is under her centre, ahead of it.
        LabHull climber = run.scene().bodies().get(0).hull();
        double noseOf = lower.stream().mapToInt(BlockCell::z).average().orElseThrow();
        double middleOf = 0;
        for (int index = 0; index < climber.count(); index++) {
            middleOf += climber.cell(index).z() / (double) climber.count();
        }
        double middle = middleOf;
        assertTrue(noseOf > middle, () -> "the lower ship broke at " + noseOf + " and not at her nose, past " + middle);
        BlockCell first = upper.get(0);
        assertTrue(first.y() <= 4, () -> "the upper ship broke first at " + first + ", which is not her belly");
    }

    /** Issue 1007: the same upper ship then falls, and hardly a block of her keel broke. */
    @ParameterizedTest(name = "she falls at {0} m/s")
    @ValueSource(doubles = {34.26, 55.12})
    void fallAfterHit(double speed) {
        LabGround rock = LabGround.rock(Crashes.TODAY);
        Scene hit = fromBelow().renamed("", new WorldVector(0, 60, 0));
        String upper = hit.bodies().get(1).name();
        List<Meeting> meetings = new ArrayList<>(hit.meetings());
        meetings.add(new Meeting(upper, Optional.empty(), UP.scaled(-1)));
        // Everything falls alike, so gravity changes nothing about the hit.
        Scene scene = new Scene("fall-after-hit, " + speed + " m/s", Crashes.TODAY, hit.config(), hit.bodies(),
                meetings, rock, rock.top(), List.of(Gravity.DOWN), 1200);
        int whole = hit.bodies().get(1).hull().count();
        int[] left = new int[1];
        // Once the hit is over the lower ship is gone, and the upper one is on her way down.
        CrashRun run = CrashLab.run(scene, (region, ids, step) -> {
            if (step != AFTER_THE_HIT) {
                return StepInput.NONE;
            }
            region.remove(ids.get(hit.bodies().get(0).name()));
            BodyView ship = region.view().body(ids.get(upper));
            left[0] = ship.cells();
            WorldVector change = UP.scaled(-speed).minus(ship.motion().velocity());
            WorldVector turning = ship.motion().rotation().rotate(ship.mass().inertia().times(
                    ship.motion().rotation().unrotate(ship.motion().spin())));
            return StepInput.of(new ForceFrame(ship.id(), step, WorldVector.ZERO, WorldVector.ZERO,
                    change.scaled(ship.mass().kilograms()), turning.scaled(-1)));
        }, false);
        Crashes.accepted(run);
        MeetingReport fall = run.report().meetings().get(1);
        assertTrue(left[0] > 0, () -> "the second hit was never given\n" + run.report().text());
        assertTrue(left[0] < whole, () -> "the first hit cost her nothing\n" + run.report().text());
        assertTrue(fall.touchedAt() > AFTER_THE_HIT, () -> "she never came down\n" + run.report().text());
        assertTrue(fall.closingSpeed() >= speed, () -> "she did not fall\n" + run.report().text());
        workWhileClosing(fall);
        BodyView end = run.end().body(new BodyId(2));
        double motion = 0.5 * end.mass().kilograms() * fall.closingSpeed() * fall.closingSpeed();
        assertTrue(fall.damage() > 0.5 * motion, () -> "the second hit counted for little\n" + run.report().text());
        assertTrue(end.cells() < left[0], () -> "the second hit broke none of her blocks\n" + run.report().text());
        assertEquals(Activity.RESTING, end.activity(), run.report()::text);
    }

    /** Issue 1008: into natural rock and out again backwards, with seven blocks lost and the rock whole. */
    @Test
    void mountain130() {
        LabHull ship = Crashes.ship("endeavour5");
        LabGround mountain = LabGround.mountain(Crashes.TODAY);
        BodyMotion start = Approach.centredAt(ship, Crashes.TODAY, Rotation.IDENTITY, new WorldPoint(0, 60, 0));
        // Thirty blocks up the slope is at z = 30, and her nose starts just short of where she meets it.
        double nose = Approach.reach(ship, Crashes.TODAY, Rotation.IDENTITY, AHEAD);
        BodyMotion flying = new BodyMotion(new WorldPoint(start.pivot().x(), start.pivot().y(), 24 - nose),
                Rotation.IDENTITY, AHEAD.scaled(129.93), WorldVector.ZERO);
        CrashRun run = CrashLab.run(new Scene("mountain-130", Crashes.TODAY,
                RegionConfig.STANDARD, List.of(LabBody.ship(ship.name(), ship, flying)),
                List.of(new Meeting(ship.name(), Optional.empty(), AHEAD)), mountain, mountain.top(),
                List.of(Gravity.DOWN), 180));
        Crashes.accepted(run);
        workWhileClosing(run.report().meeting());
        assertTrue(run.report().blocksLost() > 0, () -> "the hull lost nothing\n" + run.report().text());
        assertTrue(run.report().groundLost() > 0, () -> "the rock lost nothing\n" + run.report().text());
    }

    /** Issue 1015: a whole hull bounced off one loose block at 60 m/s. */
    @Test
    void looseMount() {
        LabHull ship = Crashes.ship("endeavour");
        LabHull mount = LabHull.box("mount", LabTables.block("voidcraft:beam_mount"), 1, 1, 1);
        LabGround rock = LabGround.rock(Crashes.TODAY);
        Rotation noseDown = Turn.about(1, 0, 0, 90);
        WorldVector falling = UP.scaled(-60.6);
        double nose = Approach.reach(ship, Crashes.TODAY, noseDown, UP.scaled(-1));
        BlockCell first = lowestWhenNoseDown(ship);
        // The block falls ahead of the first block of her nose, seven blocks further down.
        BodyMotion hull = new BodyMotion(new WorldPoint(0, nose + 9.0, 0), noseDown, falling, WorldVector.ZERO);
        WorldPoint tip = hull.toRegion(new ModelPoint(first.x(), first.y(), first.z() + 1));
        BodyMotion loose = BodyMotion.still(new WorldPoint(tip.x(), 1.0, tip.z()), Rotation.IDENTITY)
                .moving(falling);
        Scene scene = new Scene("loose-mount", Crashes.TODAY, RegionConfig.STANDARD,
                List.of(LabBody.ship(ship.name(), ship, hull), LabBody.ship("mount", mount, loose)),
                List.of(new Meeting(ship.name(), Optional.empty(), UP.scaled(-1))), rock, rock.top(),
                List.of(Gravity.DOWN), 600);
        CrashRun run = CrashLab.run(scene);
        Crashes.accepted(run);
        workWhileClosing(run.report().meeting());
        // Until her nose is at the rock she may lose no more speed than one block can take from her.
        double slowest = run.recording().steps().stream().map(step -> step.poses().get(new BodyId(1)))
                .filter(pose -> pose.pivot().y() > nose + 0.5).mapToDouble(pose -> -pose.velocity().y()).min()
                .orElseThrow();
        assertTrue(slowest > 60.4, () -> "one loose block slowed her to " + slowest + "\n" + run.report().text());
    }

    /** A block at the very tip of the nose, the most forward one with the lowest number. */
    private static BlockCell lowestWhenNoseDown(LabHull ship) {
        BlockCell best = ship.cell(0);
        for (int index = 1; index < ship.count(); index++) {
            if (ship.cell(index).z() > best.z()) {
                best = ship.cell(index);
            }
        }
        return best;
    }

    /** The push comes in the first step, so the ships may not touch before that step is over. */
    private static Scene furtherApart(Scene scene) {
        LabBody first = scene.bodies().get(0);
        BodyMotion motion = first.motion();
        BodyMotion back = new BodyMotion(motion.pivot().plus(AHEAD.scaled(-5.0)), motion.rotation(), motion.velocity(),
                motion.spin());
        return new Scene(scene.title(), scene.table(), scene.config(), List.of(LabBody.ship(first.name(), first.hull(),
                back), scene.bodies().get(1)), scene.meetings(), scene.ground(), scene.groundTop(), scene.outside(),
                scene.steps());
    }

    /** Issue 1020: the server said the same thing twice, and a sixth of the damage came late. */
    @Test
    void movingPoseStall() {
        Scene scene = furtherApart(Approach.noseToNose(Crashes.ship("endeavour5"), Crashes.ship("endeavour3"), 90.36,
                Crashes.TODAY));
        double kilograms = new EngineBody(BodyStart.hull(new BodyId(1), scene.bodies().get(0).hull().with(
                Crashes.TODAY), scene.bodies().get(0).motion()), Crashes.TODAY).mass().kilograms();
        ForceFrame once = new ForceFrame(new BodyId(1), 1, WorldVector.ZERO, WorldVector.ZERO,
                AHEAD.scaled(10 * kilograms), WorldVector.ZERO);
        CrashRun onTime = CrashLab.run(scene, (region, ids, step) -> step == 1 ? StepInput.of(once) : StepInput.NONE,
                true);
        CrashRun late = CrashLab.run(scene, (region, ids, step) -> {
            assertEquals(region.view(), region.view());
            return StepInput.of(once);
        }, true);
        Crashes.accepted(onTime);
        assertEquals(100.36, onTime.report().meeting().closingSpeed(), 0.01, onTime.report()::text);
        assertEquals(Optional.empty(), onTime.story().differsFrom(late.story()));
        Set<String> gone = new HashSet<>();
        for (RecordedStep step : late.recording().steps()) {
            for (Change change : step.changes()) {
                assertEquals(step.step(), change.step(), () -> "told late: " + change);
                if (change instanceof Change.CellLost lost) {
                    assertTrue(gone.add(lost.body() + " " + lost.cell()), () -> "lost twice: " + change);
                }
            }
        }
    }
}
