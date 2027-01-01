package dev.voidcraft.engine.contact;

import static dev.voidcraft.engine.contact.Small.ARMOR;
import static dev.voidcraft.engine.contact.Small.ONE;
import static dev.voidcraft.engine.contact.Small.THREE;
import static dev.voidcraft.engine.contact.Small.TWO;
import static dev.voidcraft.engine.contact.Small.at;
import static dev.voidcraft.engine.contact.Small.box;
import static dev.voidcraft.engine.contact.Small.lost;
import static dev.voidcraft.engine.contact.Small.region;
import static dev.voidcraft.engine.contact.Small.speed;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.body.Activity;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.HeldReason;
import dev.voidcraft.engine.contact.Joint.Anchor;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.event.WakeCause;
import dev.voidcraft.engine.force.ForceFrame;
import dev.voidcraft.engine.force.Gravity;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.lab.LabGround;
import dev.voidcraft.engine.lab.LateGround;
import dev.voidcraft.engine.rule.BreakRules;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** Tow lines and docking clamps. Whoever is tied together is solved together. Every block weighs 1 t. */
class JointTest {

    private static final int SECOND = 60;

    private static Anchor anchor(BodyId body, int x, int y, int z, double px, double py, double pz) {
        return new Anchor(body, new BlockCell(x, y, z), new ModelPoint(px, py, pz));
    }

    @Test
    void aSaveAfterRemovingTheBargeDoesNotNeedHerOrHerLine() {
        EngineRegion region = tug(0);
        region.step(StepInput.NONE.with(List.of(line(1e6))));
        assertTrue(region.remember(ONE).values().stream().anyMatch(value -> value.what().equals("tied by")));
        region.remove(TWO);
        assertTrue(region.remember(ONE).values().stream().noneMatch(value -> value.what().equals("tied by")));
    }

    @Test
    void waitingForSoilAlsoPausesTheFixedEndOfASlackTow() {
        var soil = LabGround.wall(Small.TABLE, true);
        var reads = new int[1];
        var late = new LateGround(soil, z -> {
            assertTrue(++reads[0] < 100000, "the fixed end keeps reopening a held solve");
            return z >= 1;
        });
        var waiting = region(late);
        var ready = region(soil);
        for (var region : List.of(waiting, ready)) {
            Small.add(region, ONE, BodyKind.HULL, box(ARMOR, 1, 1, 9), at(0, -5, -9.01, 200));
            Small.add(region, TWO, BodyKind.FIXED, box(ARMOR, 1, 1, 1), at(10, -5, -10, 0));
        }
        Joint slack = Joint.tow(anchor(ONE, 0, 0, 0, 0.5, 0.5, 0.5),
                anchor(TWO, 0, 0, 0, 0.5, 0.5, 0.5), 100, 1e6);
        var tied = StepInput.NONE.with(List.of(slack));
        assertEquals(HeldReason.GROUND_UNKNOWN, waiting.step(tied).view().body(ONE).held());
        late.comes();
        var expected = ready.step(tied);
        var actual = waiting.step(tied);
        assertEquals(expected.view().body(ONE).motion(), actual.view().body(ONE).motion());
        assertEquals(expected.groups().get(0).ground(), actual.groups().get(0).ground());
    }

    @Test
    void aSlackTowDoesNotKeepAnOldImpactAlive() {
        EngineRegion region = region(GroundSource.space());
        Small.add(region, ONE, BodyKind.HULL, box(ARMOR, 1, 1, 1), at(0, 0, 0, 0));
        Small.add(region, TWO, BodyKind.HULL, box(ARMOR, 1, 1, 1), at(0, 0, -1.001, 1));
        Joint slack = Joint.tow(anchor(ONE, 0, 0, 0, 0.5, 0.5, 0.5),
                anchor(TWO, 0, 0, 0, 0.5, 0.5, 0.5), 10, 1e6);
        StepInput tied = StepInput.NONE.with(List.of(slack));
        assertEquals(List.of(1), contacts(Small.run(region, tied, 1)));
        region.step(StepInput.of(new ForceFrame(ONE, 1, WorldVector.ZERO, WorldVector.ZERO,
                new WorldVector(0, 0, 1000), WorldVector.ZERO)).with(List.of(slack)));
        Small.run(region, tied, 20);
        assertTrue(apart(region, slack) > 1.3);
        assertTrue(region.remember(ONE).values().stream().noneMatch(value -> value.what().equals("contact")
                || value.what().equals("steps apart")), "a tow line is not a contact");
        region.step(StepInput.of(new ForceFrame(ONE, 2, WorldVector.ZERO, WorldVector.ZERO,
                new WorldVector(0, 0, -2000), WorldVector.ZERO)).with(List.of(slack)));
        assertEquals(List.of(2), contacts(Small.run(region, tied, 30)));
    }

    private static List<Integer> contacts(List<StepResult> steps) {
        return steps.stream().flatMap(step -> step.groups().stream()).flatMap(group -> group.touches().stream())
                .map(touch -> touch.contact().number()).toList();
    }

    /** A tug of 125 t, and a barge of 27 t with its bow 10 m behind her stern. */
    private static EngineRegion tug(double barge) {
        EngineRegion region = region(GroundSource.space());
        Small.add(region, ONE, BodyKind.HULL, box(ARMOR, 5, 5, 5), at(0, 0, 0, 0));
        Small.add(region, TWO, BodyKind.HULL, box(ARMOR, 3, 3, 3), at(1, 1, -13, barge));
        return region;
    }

    private static Joint line(double strength) {
        return Joint.tow(anchor(ONE, 2, 2, 0, 2.5, 2.5, 0), anchor(TWO, 1, 1, 2, 1.5, 1.5, 3), 10.0, strength);
    }

    private static double apart(EngineRegion region, Joint joint) {
        return end(region, joint.first()).distanceTo(end(region, joint.second()));
    }

    private static WorldPoint end(EngineRegion region, Anchor anchor) {
        return region.view().body(anchor.body()).motion().toRegion(anchor.point());
    }

    private static List<StepResult> run(EngineRegion region, int steps, WorldVector push, WorldVector turn,
            List<Joint> joints) {
        List<StepResult> results = new ArrayList<>();
        for (int step = 0; step < steps; step++) {
            results.add(region.step(StepInput.of(new ForceFrame(ONE, region.view().step() + 1, push, turn,
                    WorldVector.ZERO, WorldVector.ZERO)).with(joints)));
        }
        return results;
    }

    private static double heat(List<StepResult> results) {
        return results.stream().flatMap(result -> result.groups().stream())
                .mapToDouble(group -> group.ledger().spent(EnergyLine.HEAT)).sum();
    }

    /** 1.52 MN on 152 t is 10 m/s each second, for both of them. The line carries 270 kN. */
    @Test
    void onlyTautLinesCostSolverWork() {
        var tow = StepInput.NONE.with(List.of(line(1_000_000)));
        var taut = tug(0).tick(tow).work().get(0);
        var slack = tug(1).tick(tow).work().get(0);
        assertTrue(taut.steps() > 0);
        assertEquals(taut.steps(), taut.solverWork());
        assertEquals(0, slack.solverWork());
    }

    @Test
    void eachSeatedClampHasTwoDirectionsOfContact() {
        var clamps = clamps(1_000_000);
        var tick = docked().tick(StepInput.NONE.with(clamps)).work().get(0);
        assertTrue(tick.steps() > 0);
        assertEquals(2L * clamps.size() * tick.steps(), tick.solverWork());
    }

    @Test
    void aTugTakesHerBargeAlong() {
        EngineRegion region = tug(0);
        Joint line = line(1e6);
        List<StepResult> results = run(region, 2 * SECOND, new WorldVector(0, 0, 1.52e6), WorldVector.ZERO,
                List.of(line));
        assertEquals(20.0, speed(region, ONE), 0.01);
        assertEquals(20.0, speed(region, TWO), 0.01);
        assertEquals(10.0, apart(region, line), 0.02);
        for (StepResult result : results) {
            assertEquals(List.of(ONE, TWO), result.groups().get(0).bodies());
            assertEquals(0.0, result.groups().get(0).ledger().energyResidual(), 1.0);
            assertEquals(0.0, result.groups().get(0).ledger().momentumResidual().length(), 1.0);
        }
    }

    /** Two that coast apart wake when a line ties them, stay awake, and are held together by it. */
    @Test
    void whoIsTiedDoesNotCoast() {
        EngineRegion region = tug(-0.5);
        Joint line = Joint.tow(line(1e6).first(), line(1e6).second(), 11.0, 1e6);
        StepInput nobodyNear = new StepInput(List.of(), BreakRules.ALL_BREAK, List.of(), Set.of(ONE, TWO),
                new TreeMap<>());
        for (int step = 0; step < 10; step++) {
            region.step(nobodyNear);
        }
        assertEquals(Activity.COASTING, region.view().body(TWO).activity());
        StepResult tied = region.step(nobodyNear.with(List.of(line)));
        long at = region.view().step();
        assertEquals(List.of(new Change.Woke(at, ONE, WakeCause.CHANGED),
                new Change.Woke(at, TWO, WakeCause.CHANGED)), tied.changes());
        for (int step = 0; step < 4 * SECOND; step++) {
            region.step(nobodyNear.with(List.of(line)));
            assertEquals(Activity.AWAKE, region.view().body(TWO).activity());
        }
        assertEquals(11.0, apart(region, line), 0.02);
        assertEquals(speed(region, ONE), speed(region, TWO), 1e-3);
    }

    @Test
    void aLineThatHangsLooseDoesNothing() {
        EngineRegion region = tug(1.0);
        run(region, SECOND, WorldVector.ZERO, WorldVector.ZERO, List.of(line(1e6)));
        assertEquals(1.0, speed(region, TWO));
        assertEquals(0.0, speed(region, ONE));
        assertEquals(9.0, apart(region, line(1e6)), 1e-9);
    }

    /** 54 kN give the barge 2 m/s each second and no more, and the line runs out. */
    @Test
    void aLineThatIsTooWeakSlips() {
        EngineRegion region = tug(0);
        List<StepResult> results = run(region, 2 * SECOND, new WorldVector(0, 0, 1.25e6 + 54e3), WorldVector.ZERO,
                List.of(line(54e3)));
        assertEquals(20.0, speed(region, ONE), 0.15);
        assertEquals(4.0, speed(region, TWO), 0.05);
        double out = apart(region, line(54e3)) - 10.0;
        assertEquals(16.0, out, 0.2);
        assertEquals(54e3 * out, heat(results), 0.02 * 54e3 * out);
    }

    /** Two hulls side by side, a hand apart, with four clamps between them. */
    private static List<Joint> clamps(double strength) {
        List<Joint> clamps = new ArrayList<>();
        for (int y : new int[] {0, 4}) {
            for (int z : new int[] {0, 4}) {
                clamps.add(Joint.clamp(anchor(ONE, 4, y, z, 5.05, y + 0.5, z + 0.5),
                        anchor(TWO, 0, y, z, -0.05, y + 0.5, z + 0.5), strength));
            }
        }
        return clamps;
    }

    private static EngineRegion docked() {
        EngineRegion region = region(GroundSource.space());
        Small.add(region, ONE, BodyKind.HULL, box(ARMOR, 5, 5, 5), at(0, 0, 0, 0));
        Small.add(region, TWO, BodyKind.HULL, box(ARMOR, 5, 5, 5), at(5.1, 0, 0, 0));
        return region;
    }

    /**
     * 250 kN on the middle of one of them: together they get 1 m/s each second. Their middle is 2.55 m beside it, and
     * about that they turn as one body of 250 t.
     */
    @Test
    void clampedShipsMoveAsOne() {
        EngineRegion region = docked();
        double own = region.view().body(ONE).mass().inertia().iyy();
        run(region, SECOND, new WorldVector(0, 0, 250e3), WorldVector.ZERO, clamps(5e6));
        double inertia = 2.0 * own + 2.0 * 125e3 * 2.55 * 2.55;
        assertEquals(250e3 * 2.55 / inertia, spin(region, ONE).y(), 0.02 * 250e3 * 2.55 / inertia);
        assertEquals(spin(region, ONE).y(), spin(region, TWO).y(), 1e-3);
        run(region, 60 * SECOND, WorldVector.ZERO, WorldVector.ZERO, clamps(5e6));
        assertEquals(250e3 * 2.55 / inertia, spin(region, ONE).y(), 0.02 * 250e3 * 2.55 / inertia);
        for (Joint clamp : clamps(5e6)) {
            assertEquals(0.0, apart(region, clamp), 0.01, "after a minute of turning");
        }
    }

    private static WorldVector spin(EngineRegion region, BodyId body) {
        return region.view().body(body).motion().spin();
    }

    /**
     * One pulls away with 2 MN and the four clamps hold 125 kN each: she gets 12 m/s each second and the other one 4.
     * They slip until the ends are a metre apart, and then they are off.
     */
    @Test
    void aClampThatIsPulledTooHardSlipsAndLetsGo() {
        EngineRegion region = docked();
        List<StepResult> results = run(region, 3 * SECOND, new WorldVector(-2e6, 0, 0), WorldVector.ZERO,
                clamps(125e3));
        assertEquals(500e3 * 1.0, heat(results), 0.1 * 500e3);
        assertTrue(apart(region, clamps(1).get(0)) > 20.0);
    }

    /** Two on a rock floor beside each other sleep. When the clamp between them goes both wake, and sleep again. */
    @Test
    void whoIsClampedSleepsAndWakesWithTheOther() {
        EngineRegion region = region(LabGround.rock(Small.TABLE), Gravity.DOWN);
        Small.add(region, ONE, BodyKind.HULL, box(ARMOR, 5, 5, 5), at(0, 0, 0, 0));
        Small.add(region, TWO, BodyKind.HULL, box(ARMOR, 5, 2, 5), at(5.1, 3, 0, 0));
        // The second one hangs three blocks above the floor.
        List<Joint> clamps = new ArrayList<>();
        for (int y : new int[] {0, 1}) {
            for (int z : new int[] {0, 4}) {
                clamps.add(Joint.clamp(anchor(ONE, 4, y + 3, z, 5.05, y + 3.5, z + 0.5),
                        anchor(TWO, 0, y, z, -0.05, y + 0.5, z + 0.5), 20e6));
            }
        }
        for (int step = 0; step < 10 * SECOND; step++) {
            region.step(StepInput.NONE.with(clamps));
        }
        assertEquals(Activity.RESTING, region.view().body(ONE).activity());
        assertEquals(Activity.RESTING, region.view().body(TWO).activity());
        assertEquals(3.0, region.view().body(TWO).motion().pivot().y(), 0.05);
        StepResult result = region.step(StepInput.NONE);
        assertEquals(List.of(new Change.Woke(result.step(), ONE, WakeCause.CHANGED),
                new Change.Woke(result.step(), TWO, WakeCause.CHANGED)), result.changes().stream()
                .filter(change -> change instanceof Change.Woke).toList());
        List<StepResult> results = Small.run(region, StepInput.NONE, 5 * SECOND);
        assertEquals(0.0, region.view().body(TWO).motion().pivot().y(), 0.1);
        assertEquals(0, lost(results, TWO));
        assertEquals(Activity.RESTING, region.view().body(TWO).activity());
    }

    /** The barge is hit by a third ship: the tug feels it through the line, although she is ten blocks away. */
    @Test
    void whoIsTiedIsInOneGroupAndNobodyElse() {
        EngineRegion region = tug(0);
        Small.add(region, THREE, BodyKind.HULL, box(ARMOR, 3, 3, 3), at(30, 0, 0, 0));
        StepResult result = region.step(StepInput.NONE.with(List.of(line(1e6))));
        assertEquals(1, result.groups().size());
        assertEquals(List.of(ONE, TWO), result.groups().get(0).bodies());
    }

    /** The block the line is fixed to goes, and the line holds nothing any more. */
    @Test
    void aJointGoesWithItsBlock() {
        EngineRegion region = tug(-1.0);
        region.removeCell(TWO, new BlockCell(1, 1, 2));
        run(region, SECOND, WorldVector.ZERO, WorldVector.ZERO, List.of(line(1e6)));
        assertEquals(-1.0, speed(region, TWO));
    }

    @Test
    void itMakesNoDifferenceWhoHasTheLowerNumber() {
        EngineRegion one = tug(-3.0);
        EngineRegion other = region(GroundSource.space());
        Small.add(other, ONE, BodyKind.HULL, box(ARMOR, 3, 3, 3), at(1, 1, -13, -3.0));
        Small.add(other, TWO, BodyKind.HULL, box(ARMOR, 5, 5, 5), at(0, 0, 0, 0));
        Joint line = Joint.tow(anchor(ONE, 1, 1, 2, 1, 1, 3), anchor(TWO, 2, 2, 0, 3, 2, 0), 9.0, 1e6);
        Joint same = Joint.tow(anchor(TWO, 1, 1, 2, 1, 1, 3), anchor(ONE, 2, 2, 0, 3, 2, 0), 9.0, 1e6);
        for (int step = 0; step < SECOND; step++) {
            other.step(StepInput.NONE.with(List.of(line)));
            one.step(StepInput.NONE.with(List.of(same)));
        }
        assertEquals(one.view().body(ONE).motion(), other.view().body(TWO).motion());
        assertEquals(one.view().body(TWO).motion(), other.view().body(ONE).motion());
        assertTrue(new ModelVector(0, 0, speed(one, ONE)).z() < -0.4, "she was pulled along");
    }
}
