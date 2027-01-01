package dev.voidcraft.engine.contact;

import static dev.voidcraft.engine.contact.Small.ONE;
import static dev.voidcraft.engine.contact.Small.PLATE;
import static dev.voidcraft.engine.contact.Small.TABLE;
import static dev.voidcraft.engine.contact.Small.TWO;
import static dev.voidcraft.engine.contact.Small.at;
import static dev.voidcraft.engine.contact.Small.box;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.body.Activity;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyView;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.event.WakeCause;
import dev.voidcraft.engine.force.ForceFrame;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.lab.LabGround;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.lab.Turn;
import dev.voidcraft.engine.rule.BreakRules;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** Wrecks in space never come to rest. One that nobody is near flies on by a formula and costs nothing. */
class CoastTest {

    private static final int MINUTE = 60 * 60;

    /** Nobody is near any of the bodies there are. */
    private static StepInput alone(EngineRegion region, ForceFrame... frames) {
        return new StepInput(List.of(frames), BreakRules.ALL_BREAK, List.of(), region.view().bodies().keySet(),
                new TreeMap<>());
    }

    private static List<StepResult> run(EngineRegion region, int steps) {
        List<StepResult> results = new ArrayList<>();
        for (int step = 0; step < steps; step++) {
            results.add(region.step(alone(region)));
        }
        return results;
    }

    private static Activity activity(EngineRegion region, BodyId id) {
        return region.view().body(id).activity();
    }

    private static List<Change.Woke> woke(List<StepResult> results) {
        return results.stream().flatMap(result -> result.changes().stream())
                .filter(change -> change instanceof Change.Woke).map(change -> (Change.Woke) change).toList();
    }

    private static WorldPoint centre(BodyView body) {
        return body.motion().toRegion(body.mass().centre());
    }

    private static EngineRegion one(BodyMotion motion) {
        EngineRegion region = Small.region(GroundSource.space());
        Small.add(region, ONE, BodyKind.WRECK, box(PLATE, 3, 4, 9), motion);
        return region;
    }

    private static final BodyMotion TUMBLING = new BodyMotion(new WorldPoint(10, 20, 30), Turn.about(1, 2, 3, 40),
            new WorldVector(3, -2, 11), new WorldVector(0.5, 0.2, -0.3));

    @Test
    void theLastShipInACrashCanCoastAfterTheOtherLosesItsLastBlock() {
        EngineRegion region = Small.region(GroundSource.space());
        Small.add(region, ONE, BodyKind.HULL, box(Small.ARMOR, 5, 5, 5), at(0, 0, -5.1, 60));
        var dirt = LabTables.block("minecraft:dirt");
        Small.add(region, TWO, BodyKind.HULL, box(dirt, 1, 1, 1), at(2, 2, 0, 0));
        for (int tick = 0; tick < 60; tick++) {
            region.tick(alone(region));
        }
        assertEquals(1, region.view().bodies().size());
        assertEquals(Activity.COASTING, activity(region, ONE));
    }

    @Test
    void itFliesStraightOnAndTurnsAboutTheAxisItHad() {
        EngineRegion region = one(TUMBLING);
        run(region, 2);
        BodyView from = region.view().body(ONE);
        assertEquals(Activity.COASTING, from.activity());
        run(region, 10 * MINUTE);
        BodyView to = region.view().body(ONE);
        assertEquals(Activity.COASTING, to.activity());
        assertEquals(from.finishedSteps() + 10 * MINUTE, to.finishedSteps());
        assertEquals(from.motion().velocity(), to.motion().velocity());
        assertEquals(from.motion().spin(), to.motion().spin());
        assertTrue(centre(from).plus(from.motion().velocity().scaled(600.0)).minus(centre(to)).length() < 1e-9,
                () -> centre(from) + " to " + centre(to));
        WorldVector spin = from.motion().spin();
        double degrees = Math.toDegrees(spin.length() * 600.0) % 360.0;
        WorldVector was = from.motion().rotation().rotate(new ModelVector(1, 0, 0));
        WorldVector now = to.motion().rotation().rotate(new ModelVector(1, 0, 0));
        WorldVector right = turn(was, spin.scaled(1.0 / spin.length()), Math.toRadians(degrees));
        assertTrue(right.minus(now).length() < 1e-9, () -> right + " against " + now);
    }

    /** A vector turned about an axis, by the formula of Rodrigues. */
    private static WorldVector turn(WorldVector vector, WorldVector axis, double angle) {
        return vector.scaled(Math.cos(angle)).plus(axis.cross(vector).scaled(Math.sin(angle)))
                .plus(axis.scaled(axis.dot(vector) * (1.0 - Math.cos(angle))));
    }

    @Test
    void whoIsNearSomebodyOrIsPushedOrIsWantedAwakeDoesNotCoast() {
        EngineRegion region = one(TUMBLING);
        Small.run(region, StepInput.NONE, 10);
        assertEquals(Activity.AWAKE, activity(region, ONE));

        run(region, 10);
        assertEquals(Activity.COASTING, activity(region, ONE));
        StepResult near = region.step(StepInput.NONE);
        assertEquals(List.of(new Change.Woke(near.step(), ONE, WakeCause.ASKED)), near.changes());
        assertEquals(Activity.AWAKE, activity(region, ONE));

        run(region, 10);
        ForceFrame push = ForceFrame.of(ONE, 1, new WorldVector(1e5, 0, 0));
        StepResult pushed = region.step(alone(region, push));
        assertEquals(List.of(new Change.Woke(pushed.step(), ONE, WakeCause.FORCE)), pushed.changes());
        double before = region.view().body(ONE).motion().velocity().x();
        run(region, 5);
        assertEquals(Activity.AWAKE, activity(region, ONE));
        assertTrue(region.view().body(ONE).motion().velocity().x() > before);
        run(region, 30);
        assertEquals(Activity.COASTING, activity(region, ONE));

        TreeMap<BodyId, String> awake = new TreeMap<>();
        awake.put(ONE, "somebody aboard");
        for (int step = 0; step < 5; step++) {
            region.step(new StepInput(List.of(), BreakRules.ALL_BREAK, List.of(), Set.of(ONE), awake));
            assertEquals(Activity.AWAKE, activity(region, ONE));
        }

        run(region, 5);
        region.removeCell(ONE, new BlockCell(0, 0, 0));
        assertEquals(Activity.AWAKE, activity(region, ONE));
        StepResult changed = region.step(alone(region));
        assertTrue(changed.changes().contains(new Change.Woke(changed.step(), ONE, WakeCause.CHANGED)));
    }

    /** What a crash looks like must not depend on whether the two coasted on their way to it. */
    @Test
    void twoOnTheirWayIntoEachOtherWakeInTime() {
        List<Long> lost = new ArrayList<>();
        for (boolean coasts : new boolean[] {false, true}) {
            EngineRegion region = Small.region(GroundSource.space());
            Small.add(region, ONE, BodyKind.WRECK, box(PLATE, 5, 5, 8), at(0, 0, -208, 40));
            Small.add(region, TWO, BodyKind.WRECK, box(PLATE, 5, 5, 8), at(0.3, 0.4, 200, -30));
            List<StepResult> results = coasts ? run(region, 600) : Small.run(region, StepInput.NONE, 600);
            // They are 400 blocks apart and close at 70 m/s: 5.7 seconds.
            if (coasts) {
                assertEquals(Activity.COASTING, results.get(3 * 60).view().body(ONE).activity());
                assertEquals(Activity.COASTING, results.get(3 * 60).view().body(TWO).activity());
                assertEquals(Activity.AWAKE, results.get(5 * 60).view().body(ONE).activity());
                assertEquals(Activity.AWAKE, results.get(5 * 60).view().body(TWO).activity());
                assertEquals(Set.of(WakeCause.CONTACT), new HashSet<>(woke(results).stream().map(Change.Woke::cause)
                        .toList()));
            }
            lost.add(Small.lost(results, ONE) + Small.lost(results, TWO));
        }
        assertTrue(lost.get(0) >= 40, "only " + lost.get(0) + " blocks broke");
        assertEquals(lost.get(0), lost.get(1));
    }

    /** She flies past and turns into the wreck under full power, which no look ahead can know. */
    @Test
    void somebodyWhoSwervesIntoItFindsItThere() {
        EngineRegion region = Small.region(GroundSource.space());
        Small.add(region, ONE, BodyKind.WRECK, box(PLATE, 5, 5, 8), at(0, 0, 0, 0));
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 5, 5, 8), at(20, 0.4, 0.3, 0));
        run(region, 30);
        assertEquals(Activity.COASTING, activity(region, ONE));
        List<StepResult> results = new ArrayList<>();
        for (int step = 0; step < 180; step++) {
            StepInput input = new StepInput(List.of(new ForceFrame(TWO, 1 + step, WorldVector.ZERO, WorldVector.ZERO,
                    step == 0 ? new WorldVector(-200_000 * 60.0, 0, 0) : WorldVector.ZERO, WorldVector.ZERO)),
                    BreakRules.ALL_BREAK, List.of(), Set.of(ONE), new TreeMap<>());
            results.add(region.step(input));
        }
        assertEquals(1, woke(results).stream().filter(change -> change.body().equals(ONE)).count());
        assertTrue(Small.lost(results, ONE) + Small.lost(results, TWO) > 20);
        assertTrue(results.stream().flatMap(result -> result.groups().stream()).allMatch(group ->
                group.marked().isEmpty()), "she was inside the wreck before it woke");
    }

    @Test
    void itWakesBeforeItHitsTheGround() {
        List<Long> lost = new ArrayList<>();
        for (boolean coasts : new boolean[] {false, true}) {
            EngineRegion region = Small.region(LabGround.rock(TABLE));
            Small.add(region, ONE, BodyKind.WRECK, box(PLATE, 5, 5, 5), new BodyMotion(new WorldPoint(0.3, 200, 0.4),
                    Turn.about(0, 0, 1, 0), new WorldVector(5, -40, 0), WorldVector.ZERO));
            List<StepResult> results = new ArrayList<>();
            for (int second = 0; second < 6; second++) {
                results.addAll(coasts ? run(region, 60) : Small.run(region, StepInput.NONE, 60));
                if (second == 1 && coasts) {
                    assertEquals(Activity.COASTING, activity(region, ONE));
                } else if (second == 3) {
                    assertEquals(Activity.AWAKE, activity(region, ONE));
                    assertTrue(region.view().body(ONE).motion().pivot().y() > 1.0);
                }
            }
            assertEquals(coasts ? WakeCause.CONTACT : null, woke(results).stream().map(Change.Woke::cause).findFirst()
                    .orElse(null));
            lost.add(Small.lost(results, ONE));
        }
        assertTrue(lost.get(0) > 10, "only " + lost.get(0) + " blocks broke");
        assertEquals(lost.get(0), lost.get(1));
    }

    /** Two hulls that stay hooked in each other never come apart. When their hooks hold, they fly on as one body. */
    @Test
    void twoThatHangOnEachOtherCoastAsOne() {
        EngineRegion region = Small.region(GroundSource.space());
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 5, 5, 12), at(0.4, 0.3, -14, 45));
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 5, 5, 12), at(0, 0, 0, 0));
        run(region, 10 * 60);
        assertEquals(Activity.COASTING, activity(region, ONE));
        assertEquals(Activity.COASTING, activity(region, TWO));
        BodyView one = region.view().body(ONE);
        BodyView two = region.view().body(TWO);
        assertTrue(one.motion().spin().length() > 0.1);
        List<StepResult> results = run(region, 5 * MINUTE);
        assertTrue(results.stream().allMatch(result -> result.groups().isEmpty() && result.changes().isEmpty()));
        BodyView oneThen = region.view().body(ONE);
        BodyView twoThen = region.view().body(TWO);
        ModelVector moved = apart(one, two).minus(apart(oneThen, twoThen));
        assertTrue(Math.abs(moved.x()) + Math.abs(moved.y()) + Math.abs(moved.z()) < 1e-9, () -> "moved " + moved);
        assertTrue(middle(one, two).plus(momentum(one, two).scaled(300.0 / mass(one, two)))
                .minus(middle(oneThen, twoThen)).length() < 1e-9);
        assertTrue(momentum(one, two).minus(momentum(oneThen, twoThen)).length() < 1e-9 * mass(one, two));

        StepResult pushed = region.step(alone(region, ForceFrame.of(ONE, 1, new WorldVector(1e4, 0, 0))));
        assertEquals(Set.of(new Change.Woke(pushed.step(), ONE, WakeCause.FORCE),
                new Change.Woke(pushed.step(), TWO, WakeCause.CONTACT)), new HashSet<>(pushed.changes()));
        assertEquals(1, pushed.groups().size());
        run(region, 5 * 60);
        assertEquals(Activity.COASTING, activity(region, ONE));
        assertEquals(Activity.COASTING, activity(region, TWO));
    }

    /**
     * Two that hang together and turn cost each other a little speed in every step, and that wears their hooks. When
     * they have turned as one for two seconds the hooks hold, and the two fly on as one body.
     */
    @ParameterizedTest
    @CsvSource({"5, 5, 12, 0.4, 1.1, 60", "5, 5, 12, 1.3, 1.1, 60", "5, 5, 12, 2.2, 0.3, 60", "3, 3, 4, 2.2, 1.1, 60",
        "3, 3, 4, 0.4, 0.3, 60"})
    void twoThatHangOnEachOtherAndTurnCoastToo(int x, int y, int z, double aside, double up, double speed) {
        EngineRegion region = Small.region(GroundSource.space());
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, x, y, z), at(aside, up, -z - 2, speed));
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 5, 5, 12), at(0, 0, 0, 0));
        run(region, 10 * 60);
        assertEquals(Activity.COASTING, activity(region, ONE));
        assertEquals(Activity.COASTING, activity(region, TWO));
        BodyView one = region.view().body(ONE);
        BodyView two = region.view().body(TWO);
        double spin = one.motion().spin().length();
        assertTrue(spin > 0.2, () -> "they turn by only " + spin);
        List<StepResult> results = run(region, 5 * MINUTE);
        assertTrue(results.stream().allMatch(CoastTest::quiet));
        ModelVector moved = apart(one, two).minus(apart(region.view().body(ONE), region.view().body(TWO)));
        assertTrue(Math.abs(moved.x()) + Math.abs(moved.y()) + Math.abs(moved.z()) < 1e-9, () -> "moved " + moved);
    }

    /** It came slowly, so nothing is dented and no hook holds it. Nothing pushes it away either. */
    @Test
    void whoLiesAgainstAnotherWithoutAHookCoastsWithIt() {
        EngineRegion region = Small.region(GroundSource.space());
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 9, 9, 20), at(0, 0, 0, 0));
        Small.add(region, TWO, BodyKind.WRECK, box(PLATE, 3, 3, 3), at(3, 3, -3.2, 0.2));
        List<StepResult> first = run(region, 5 * 60);
        assertTrue(first.stream().allMatch(step -> step.changes().stream()
                .noneMatch(change -> change instanceof Change.CellDamaged)), "a block was dented");
        assertEquals(Activity.COASTING, activity(region, ONE));
        assertEquals(Activity.COASTING, activity(region, TWO));
        BodyView one = region.view().body(ONE);
        BodyView two = region.view().body(TWO);
        assertTrue(one.motion().velocity().length() > 0.001, "nobody was pushed");
        run(region, 5 * MINUTE);
        ModelVector moved = apart(one, two).minus(apart(region.view().body(ONE), region.view().body(TWO)));
        assertTrue(Math.abs(moved.x()) + Math.abs(moved.y()) + Math.abs(moved.z()) < 1e-9, () -> "moved " + moved);
    }

    /** A hull that turns once in twenty seconds throws off what only lies on it. */
    @Test
    void whoLiesOnAHullThatTurnsIsNotGluedToIt() {
        EngineRegion region = Small.region(GroundSource.space());
        double spin = 0.3;
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 9, 9, 20), new BodyMotion(new WorldPoint(-4.5, -4.5, -10),
                Rotation.IDENTITY, WorldVector.ZERO, new WorldVector(0, spin, 0)));
        // It lies on her end, 11.5 blocks from her middle, and goes round with her.
        Small.add(region, TWO, BodyKind.WRECK, box(PLATE, 3, 3, 3), new BodyMotion(new WorldPoint(-1.5, -1.5, 10),
                Rotation.IDENTITY, new WorldVector(spin * 11.5, 0, 0), new WorldVector(0, spin, 0)));
        BodyView one = region.view().body(ONE);
        BodyView two = region.view().body(TWO);
        double before = centre(two).distanceTo(centre(one));
        run(region, 30 * 60);
        double after = centre(region.view().body(TWO)).distanceTo(centre(region.view().body(ONE)));
        assertTrue(after > before + 50, () -> "it was " + before + " away and is " + after);
    }

    /** Where the centre of the second is, seen from the first. */
    private static ModelPoint apart(BodyView one, BodyView two) {
        return one.motion().toBody(centre(two));
    }

    private static double mass(BodyView one, BodyView two) {
        return one.mass().kilograms() + two.mass().kilograms();
    }

    private static WorldPoint middle(BodyView one, BodyView two) {
        return centre(one).plus(centre(two).minus(centre(one)).scaled(two.mass().kilograms() / mass(one, two)));
    }

    private static WorldVector momentum(BodyView one, BodyView two) {
        return one.motion().velocity().scaled(one.mass().kilograms())
                .plus(two.motion().velocity().scaled(two.mass().kilograms()));
    }

    /**
     * Five rams, of which one leaves two hulls that tear out of each other for three minutes. In the end nobody is
     * stepped any more.
     */
    @Test
    void afterFiveRamsNobodyIsSteppedForEver() {
        EngineRegion region = Small.region(GroundSource.space());
        int[] rams = {0, 1, 3, 4, 5};
        for (int at = 0; at < rams.length; at++) {
            int ram = rams[at];
            Small.add(region, new BodyId(1 + 2 * at), BodyKind.HULL, box(PLATE, 5, 5, 12), new BodyMotion(
                    new WorldPoint(1000 * ram, 2, -20), Turn.about(1, 0, 0, 7 * ram),
                    new WorldVector(0, 0, 60 + 4 * ram), WorldVector.ZERO));
            Small.add(region, new BodyId(2 + 2 * at), BodyKind.HULL, box(PLATE, 5, 5, 12),
                    at(1000 * ram + 0.4 * ram, 0.3 * ram, 0, 0));
        }
        long lost = 0;
        int steps = 0;
        boolean quiet = false;
        while (!quiet && steps < 5 * MINUTE) {
            StepResult result = region.step(alone(region));
            lost += result.changes().stream().filter(change -> change instanceof Change.CellLost).count();
            quiet = quiet(result);
            steps++;
        }
        assertTrue(quiet, "somebody is still stepped after five minutes");
        assertTrue(lost > 200, "only " + lost + " blocks broke");
        // Two of them may meet once more, far out. Then they are awake for a moment.
        int busy = 0;
        for (StepResult result : run(region, 10 * MINUTE)) {
            busy += quiet(result) ? 0 : 1;
        }
        assertTrue(busy < 10 * 60, "somebody was stepped in " + busy + " steps");
    }

    private static boolean quiet(StepResult result) {
        return result.groups().isEmpty() && result.view().bodies().values().stream()
                .allMatch(body -> body.activity() == Activity.COASTING);
    }
}
