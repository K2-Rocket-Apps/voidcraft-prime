package dev.voidcraft.engine.contact;

import static dev.voidcraft.engine.contact.Small.ARMOR;
import static dev.voidcraft.engine.contact.Small.ONE;
import static dev.voidcraft.engine.contact.Small.PLATE;
import static dev.voidcraft.engine.contact.Small.THREE;
import static dev.voidcraft.engine.contact.Small.TWO;
import static dev.voidcraft.engine.contact.Small.add;
import static dev.voidcraft.engine.contact.Small.box;
import static dev.voidcraft.engine.contact.Small.region;
import static dev.voidcraft.engine.contact.Small.run;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.body.Activity;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMass;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyView;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.event.WakeCause;
import dev.voidcraft.engine.force.DragTable;
import dev.voidcraft.engine.force.ForceFrame;
import dev.voidcraft.engine.force.Gravity;
import dev.voidcraft.engine.force.OutsideForce;
import dev.voidcraft.engine.force.OutsideLoad;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.ground.GroundState;
import dev.voidcraft.engine.lab.LabGround;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.Turn;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** Bodies that lie still go to sleep together, cost nothing then, and wake for a real cause and for nothing else. */
class RestTest {

    private static final int SECOND = 60;
    private static final WorldVector UP = new WorldVector(0, 1, 0);

    private static BodyMotion down(double x, double y, double z) {
        return BodyMotion.still(new WorldPoint(x, y, z), Rotation.IDENTITY).moving(UP.scaled(-0.5));
    }

    /** Three boxes on each other, on rock, all asleep. */
    private static EngineRegion pile() {
        EngineRegion region = region(LabGround.rock(Small.TABLE), Gravity.DOWN);
        add(region, ONE, BodyKind.HULL, box(PLATE, 8, 2, 8), down(0, 0.02, 0));
        add(region, TWO, BodyKind.HULL, box(PLATE, 4, 2, 4), down(3, 2.04, 1));
        add(region, THREE, BodyKind.HULL, box(PLATE, 2, 2, 2), down(4, 4.06, 2));
        run(region, StepInput.NONE, 6 * SECOND);
        for (BodyId id : List.of(ONE, TWO, THREE)) {
            assertEquals(Activity.RESTING, region.view().body(id).activity(), id + " does not rest after 6 seconds");
        }
        return region;
    }

    private static List<Change> told(List<StepResult> results, Class<? extends Change> kind) {
        return results.stream().flatMap(result -> result.changes().stream()).filter(kind::isInstance).toList();
    }

    private static List<WakeCause> causes(List<StepResult> results, BodyId body) {
        return told(results, Change.Woke.class).stream().map(Change.Woke.class::cast)
                .filter(woke -> woke.body().equals(body)).map(Change.Woke::cause).toList();
    }

    private static StepInput keepingAwake(BodyId body) {
        return new StepInput(List.of(), StepInput.NONE.rules(), List.of(), Set.of(),
                new TreeMap<>(Map.of(body, "her crew walks about")));
    }

    @Test
    void aBoxThatIsSetDownRestsAndSaysSoOnce() {
        EngineRegion region = region(LabGround.rock(Small.TABLE), Gravity.DOWN);
        add(region, ONE, BodyKind.HULL, box(PLATE, 4, 2, 4), down(0, 0.1, 0));
        List<StepResult> results = run(region, StepInput.NONE, 5 * SECOND);
        assertEquals(1, told(results, Change.CameToRest.class).size());
        BodyView asleep = region.view().body(ONE);
        assertEquals(Activity.RESTING, asleep.activity());
        assertEquals(WorldVector.ZERO, asleep.motion().velocity());
        assertEquals(WorldVector.ZERO, asleep.motion().spin());
        List<StepResult> later = run(region, StepInput.NONE, 60 * SECOND);
        assertEquals(asleep.motion(), region.view().body(ONE).motion());
        assertTrue(later.stream().allMatch(result -> result.groups().isEmpty() && result.changes().isEmpty()),
                "a body that rests is still worked on");
        assertEquals(65 * SECOND, region.view().body(ONE).finishedSteps());
    }

    @Test
    void whatIsLeftOfHerMotionIsInTheLedger() {
        EngineRegion region = region(LabGround.rock(Small.TABLE), Gravity.DOWN);
        add(region, ONE, BodyKind.HULL, box(PLATE, 4, 2, 4), down(0, 0.1, 0));
        List<StepResult> results = run(region, StepInput.NONE, 5 * SECOND);
        assertEquals(1, told(results, Change.CameToRest.class).size());
        for (StepResult result : results) {
            for (ContactGroup group : result.groups()) {
                assertEquals(0.0, group.ledger().energyResidual(), 1e-3, "in step " + result.step());
                assertEquals(0.0, group.ledger().momentumResidual().length(), 1e-3, "in step " + result.step());
            }
        }
    }

    @Test
    void aPileGoesToRestInOneStep() {
        EngineRegion region = region(LabGround.rock(Small.TABLE), Gravity.DOWN);
        add(region, ONE, BodyKind.HULL, box(PLATE, 8, 2, 8), down(0, 0.02, 0));
        add(region, TWO, BodyKind.HULL, box(PLATE, 4, 2, 4), down(3, 2.04, 1));
        add(region, THREE, BodyKind.HULL, box(PLATE, 2, 2, 2), down(4, 4.06, 2));
        List<Change> rests = told(run(region, StepInput.NONE, 6 * SECOND), Change.CameToRest.class);
        assertEquals(List.of(ONE, TWO, THREE), rests.stream()
                .map(change -> ((Change.CameToRest) change).body()).toList());
        assertEquals(1, rests.stream().map(Change::step).distinct().count());
    }

    @Test
    void aBodyThatHangsInTheAirForAMomentDoesNotRest() {
        EngineRegion region = region(LabGround.rock(Small.TABLE), Gravity.DOWN);
        add(region, ONE, BodyKind.HULL, box(PLATE, 2, 2, 2), BodyMotion.still(new WorldPoint(0, 50, 0),
                Rotation.IDENTITY).moving(UP.scaled(10)));
        assertEquals(0, told(run(region, StepInput.NONE, 2 * SECOND), Change.CameToRest.class).size());
    }

    /** A slab that stands on its narrow side and leans over by a hair more than it can bear. It needs seconds to go. */
    @Test
    void aBodyThatIsAboutToFallOverIsNotPutToSleep() {
        EngineRegion region = region(LabGround.rock(Small.TABLE), Gravity.DOWN);
        double lean = Math.toDegrees(Math.atan2(1, 12)) + 0.02;
        Rotation turn = Turn.about(0, 0, 1, -lean);
        // It stands on the edge at x = 1, and that edge is at the height of the ground.
        double low = -Math.sin(Math.toRadians(-lean));
        add(region, ONE, BodyKind.HULL, box(PLATE, 1, 12, 4), BodyMotion.still(new WorldPoint(0, low, 0), turn));
        run(region, StepInput.NONE, 20 * SECOND);
        BodyView end = region.view().body(ONE);
        assertEquals(90.0, Turn.degrees(Rotation.IDENTITY, end.motion().rotation()), 3.0, "she did not fall over");
        assertEquals(Activity.RESTING, end.activity());
    }

    @Test
    void enginesThatPushWakeHerAndEnginesThatDoNotLeaveHerAsleep() {
        EngineRegion region = pile();
        List<StepResult> idle = run(region, StepInput.of(ForceFrame.of(TWO, 1, WorldVector.ZERO)), SECOND);
        assertEquals(List.of(), causes(idle, TWO), "engines that push with nothing woke her");
        List<StepResult> pushed = run(region, StepInput.of(ForceFrame.of(TWO, 2, UP.scaled(1e6))), 5);
        assertEquals(List.of(WakeCause.FORCE), causes(pushed, TWO));
        assertEquals(List.of(WakeCause.CONTACT), causes(pushed, ONE), "what she lies on wakes with her");
        assertTrue(region.view().body(TWO).motion().velocity().y() > 0.0, "she does not rise");
    }

    @Test
    void sheRestsUnderASteadyPushAndWakesWhenItStops() {
        EngineRegion region = region(LabGround.rock(Small.TABLE), Gravity.DOWN);
        add(region, ONE, BodyKind.HULL, box(PLATE, 4, 2, 4), down(0, 0.02, 0));
        for (int step = 1; step <= 6 * SECOND; step++) {
            region.step(StepInput.of(ForceFrame.of(ONE, step, UP.scaled(1e5))));
        }
        assertEquals(Activity.RESTING, region.view().body(ONE).activity());
        // The last frame is held for fifteen steps.
        assertEquals(List.of(WakeCause.FORCE), causes(run(region, StepInput.NONE, 20), ONE));
    }

    @Test
    void aBodyThatFallsOnThemWakesThePile() {
        EngineRegion region = pile();
        BodyId four = new BodyId(4);
        add(region, four, BodyKind.HULL, box(PLATE, 1, 1, 1), down(4, 7, 2).moving(UP.scaled(-5)));
        // A block on a single block rocks for some seconds before it lies still.
        List<StepResult> results = run(region, StepInput.NONE, 15 * SECOND);
        for (BodyId id : List.of(ONE, TWO, THREE)) {
            assertEquals(List.of(WakeCause.CONTACT), causes(results, id), id + " woke for another cause");
            assertEquals(Activity.RESTING, region.view().body(id).activity(), id + " does not rest again");
        }
        long hit = results.stream().filter(result -> !result.groups().isEmpty()).findFirst().orElseThrow().step();
        assertTrue(told(results, Change.Woke.class).stream().allMatch(change -> change.step() == hit),
                "they did not wake in the step of the hit");
    }

    @Test
    void aBodyThatFliesPastLeavesThemAsleep() {
        EngineRegion region = pile();
        BodyId four = new BodyId(4);
        add(region, four, BodyKind.HULL, box(PLATE, 1, 1, 1), new BodyMotion(new WorldPoint(-60, 40, 2),
                Rotation.IDENTITY, new WorldVector(60, 0, 0), WorldVector.ZERO));
        assertEquals(0, told(run(region, StepInput.NONE, 2 * SECOND), Change.Woke.class).size());
    }

    @Test
    void aBlockThatComesOrGoesWakesHer() {
        EngineRegion region = pile();
        region.placeCell(THREE, new BlockCell(0, 2, 0), PLATE);
        assertEquals(List.of(WakeCause.CHANGED), causes(run(region, StepInput.NONE, 6 * SECOND), THREE));
        assertEquals(Activity.RESTING, region.view().body(THREE).activity());
        region.removeCell(THREE, new BlockCell(0, 2, 0));
        assertEquals(List.of(WakeCause.CHANGED), causes(run(region, StepInput.NONE, 6 * SECOND), THREE));
        region.loads(THREE, List.of());
        assertEquals(List.of(WakeCause.CHANGED), causes(run(region, StepInput.NONE, 6 * SECOND), THREE));
    }

    @Test
    void whatSheLayOnIsTakenAway() {
        EngineRegion region = pile();
        region.remove(TWO);
        List<StepResult> results = run(region, StepInput.NONE, 6 * SECOND);
        assertEquals(List.of(WakeCause.SUPPORT_LOST), causes(results, THREE));
        assertEquals(2.0, region.view().body(THREE).motion().pivot().y(), 0.3, "she did not fall on the lowest one");
    }

    @Test
    void theGroundUnderHerIsDugAway() {
        boolean[] dug = new boolean[1];
        LabGround rock = LabGround.rock(Small.TABLE);
        GroundSource source = new Digging(rock, dug);
        EngineRegion region = region(source, Gravity.DOWN);
        add(region, ONE, BodyKind.HULL, box(PLATE, 1, 2, 1), down(0, 0.02, 0));
        run(region, StepInput.NONE, 5 * SECOND);
        assertEquals(Activity.RESTING, region.view().body(ONE).activity());
        region.groundChanged(List.of(new BlockCell(30, -1, 0)));
        assertEquals(List.of(), causes(run(region, StepInput.NONE, 5), ONE), "she woke for a hole far away");
        dug[0] = true;
        region.groundChanged(List.of(new BlockCell(0, -1, 0)));
        assertEquals(List.of(WakeCause.SUPPORT_LOST), causes(run(region, StepInput.NONE, 5 * SECOND), ONE));
        assertEquals(-1.0, region.view().body(ONE).motion().pivot().y(), 0.2, "she did not fall into the hole");
    }

    /** Ground in which the cell (0, -1, 0) can be dug away. */
    private record Digging(LabGround rock, boolean[] dug) implements GroundSource {

        @Override
        public GroundState state(int x, int y, int z) {
            return dug[0] && x == 0 && y == -1 && z == 0 ? GroundState.EMPTY
                    : rock.state(x, y, z);
        }

        @Override
        public int material(int x, int y, int z) {
            return state(x, y, z) == GroundState.EMPTY ? 0 : rock.material(x, y, z);
        }
    }

    @Test
    void theCallerWakesHerOrForbidsHerToSleep() {
        EngineRegion region = pile();
        region.wake(THREE, "a player presses a key");
        assertEquals(List.of(WakeCause.ASKED), causes(run(region, StepInput.NONE, 6 * SECOND), THREE));
        assertEquals(Activity.RESTING, region.view().body(THREE).activity());
        assertEquals(List.of(WakeCause.ASKED), causes(run(region, keepingAwake(THREE), 20 * SECOND), THREE));
        assertEquals(Activity.AWAKE, region.view().body(THREE).activity());
        assertEquals(Activity.AWAKE, region.view().body(ONE).activity(), "she cannot sleep under one that may not");
        run(region, StepInput.NONE, 3 * SECOND);
        assertEquals(Activity.RESTING, region.view().body(THREE).activity());
    }

    /** Water that bears a body up by how deep it lies and brakes it. */
    private record Water(double carries) implements OutsideForce {

        @Override
        public String name() {
            return "water";
        }

        @Override
        public boolean supports() {
            return true;
        }

        @Override
        public OutsideLoad on(BodyMotion motion, BodyMass mass) {
            double deep = Math.max(0.0, -motion.pivot().y());
            return new OutsideLoad(UP.scaled(carries * deep), WorldVector.ZERO, new DragTable(
                    new ModelVector(2e5, 2e5, 2e5), new ModelVector(2e5, 2e5, 2e5), Double.POSITIVE_INFINITY));
        }
    }

    @Test
    void waterThatBearsHerUpCanBeRest() {
        OutsideForce[] forces = {Gravity.DOWN, new Water(4e5)};
        EngineRegion region = region(GroundSource.space(), forces);
        LabHull hull = box(ARMOR, 4, 2, 4);
        add(region, ONE, BodyKind.HULL, hull, BodyMotion.still(new WorldPoint(0, 0, 0), Rotation.IDENTITY));
        List<StepResult> results = run(region, StepInput.NONE, 30 * SECOND);
        BodyView end = region.view().body(ONE);
        assertEquals(Activity.RESTING, end.activity());
        assertEquals(1, told(results, Change.CameToRest.class).size());
        // 32 t against 400 kN for each metre of depth.
        assertEquals(-0.8, end.motion().pivot().y(), 0.05);
        assertFalse(told(run(region, StepInput.of(ForceFrame.of(ONE, 1, UP.scaled(1e4))), 5), Change.Woke.class)
                .isEmpty(), "engines do not wake a ship that floats");
    }
}
