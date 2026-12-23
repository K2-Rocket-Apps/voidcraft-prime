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
import dev.voidcraft.engine.lab.Turn;
import dev.voidcraft.engine.rule.BreakRules;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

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
        assertTrue(lost.get(0) > 50, "only " + lost.get(0) + " blocks broke");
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
        EngineRegion region = Small.region(LabGround.rock(TABLE));
        Small.add(region, ONE, BodyKind.WRECK, box(PLATE, 5, 5, 5), new BodyMotion(new WorldPoint(0.3, 200, 0.4),
                Turn.about(0, 0, 1, 0), new WorldVector(5, -40, 0), WorldVector.ZERO));
        List<StepResult> results = run(region, 2 * 60);
        assertEquals(Activity.COASTING, activity(region, ONE));
        results.addAll(run(region, 2 * 60));
        assertEquals(Activity.AWAKE, activity(region, ONE));
        assertTrue(region.view().body(ONE).motion().pivot().y() > 1.0);
        results.addAll(run(region, 2 * 60));
        assertEquals(WakeCause.CONTACT, woke(results).get(0).cause());
        assertTrue(Small.lost(results, ONE) >= 25);
    }

    /** Ten rams and then ten minutes. In the end nobody is stepped, and nobody has to be asked about anybody. */
    @Test
    void afterTenRamsNobodyIsSteppedForEver() {
        EngineRegion region = Small.region(GroundSource.space());
        for (int ram = 0; ram < 10; ram++) {
            Small.add(region, new BodyId(1 + 2 * ram), BodyKind.HULL, box(PLATE, 5, 5, 12), new BodyMotion(
                    new WorldPoint(1000 * ram, 2, -20), Turn.about(1, 0, 0, 7 * ram),
                    new WorldVector(0, 0, 60 + 4 * ram), WorldVector.ZERO));
            Small.add(region, new BodyId(2 + 2 * ram), BodyKind.HULL, box(PLATE, 5, 5, 12),
                    at(1000 * ram + 0.4 * ram, 0.3 * ram, 0, 0));
        }
        List<StepResult> results = run(region, MINUTE);
        assertTrue(results.stream().flatMap(result -> result.changes().stream())
                .filter(change -> change instanceof Change.CellLost).count() > 500);
        int still = 0;
        for (StepResult result : run(region, 10 * MINUTE)) {
            boolean quiet = result.groups().isEmpty() && result.view().bodies().values().stream()
                    .allMatch(body -> body.activity() == Activity.COASTING);
            still = quiet ? still + 1 : 0;
        }
        int steps = still;
        assertTrue(steps > 9 * MINUTE, () -> "nobody was stepped only in the last " + steps + " steps: "
                + region.view().bodies().values().stream().filter(body -> body.activity() != Activity.COASTING)
                .map(BodyView::id).toList());
    }
}
