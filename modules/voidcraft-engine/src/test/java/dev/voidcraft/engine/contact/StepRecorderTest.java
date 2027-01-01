package dev.voidcraft.engine.contact;

import static dev.voidcraft.engine.contact.Small.ONE;
import static dev.voidcraft.engine.contact.Small.PLATE;
import static dev.voidcraft.engine.contact.Small.TWO;
import static dev.voidcraft.engine.contact.Small.at;
import static dev.voidcraft.engine.contact.Small.box;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.live.CrashPatchBuilder.Grid;
import dev.voidcraft.engine.live.StepJudge;
import dev.voidcraft.engine.live.StepJudge.Fault;
import dev.voidcraft.engine.live.StepRecorder;
import dev.voidcraft.engine.live.StepRecorder.Frame;
import dev.voidcraft.engine.record.RecordedStep;
import dev.voidcraft.model.hull.CrashPatch;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class StepRecorderTest {

    private static final ShipId A = new ShipId(101, 202);
    private static final ShipId B = new ShipId(303, 404);
    private static final Grid GRID = new Grid(new BlockCell(0, 0, 0));
    private static final StepRecorder RECORDER = new StepRecorder(Map.of(ONE, A, TWO, B),
            Map.of(ONE, GRID, TWO, GRID), (byte) 0);

    private static List<StepResult> ram() {
        var region = Small.region(GroundSource.space());
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 6, 6, 8), at(0, 0, -9, 30));
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 6, 6, 8), at(0, 0, 0, 0));
        return Small.run(region, StepInput.NONE, 20);
    }

    private static void rejects(Fault expected, Frame solved, Frame drawn) {
        Set<Fault> faults = StepJudge.compare(solved, drawn);
        assertTrue(faults.contains(expected), () -> expected + " missing from " + faults);
    }

    @Test
    void sixPlantedFaultsAtTheFirstDamagingContact() {
        Frame before = null;
        for (var result : ram()) {
            Frame hit = RECORDER.capture(result);
            if (before == null || hit.changes().isEmpty() || hit.effects().isEmpty()
                    || hit.effects().get(A).patches().isEmpty()) {
                before = hit;
                continue;
            }
            assertEquals(Set.of(), StepJudge.compare(hit, hit));
            rejects(Fault.POSE, hit, new Frame(hit.step(), before.poses(), hit.changes(), hit.effects()));
            List<Change> missing = new ArrayList<>(hit.changes());
            assertTrue(missing.removeIf(change -> change instanceof Change.CellDamaged
                    || change instanceof Change.CellLost));
            rejects(Fault.CHANGES, hit, new Frame(hit.step(), hit.poses(), missing, hit.effects()));
            rejects(Fault.EFFECT_TIME, before,
                    new Frame(before.step(), before.poses(), before.changes(), hit.effects()));
            var all = hit.effects().get(A);
            var dropped = new CrashPatch.Group(hit.step(), all.patches().subList(1, all.patches().size()),
                    all.leftOut());
            rejects(Fault.PATCHES, hit, new Frame(hit.step(), hit.poses(), hit.changes(), Map.of(A, dropped)));
            var wrong = new StepRecorder(Map.of(ONE, B, TWO, A), Map.of(ONE, GRID, TWO, GRID), (byte) 0);
            var swapped = wrong.capture(result).effects().get(B);
            rejects(Fault.SHIP, hit, new Frame(hit.step(), hit.poses(), hit.changes(), Map.of(A, swapped)));
            rejects(Fault.STEP, hit, new Frame(hit.step() + 1, hit.poses(), hit.changes(), hit.effects()));
            return;
        }
        throw new AssertionError("the ram never damaged a cell");
    }

    @Test
    void twoShowsUseOneStepAndDifferentPositions() {
        WorldVector offset = new WorldVector(100, 0, -50);
        int contacts = 0;
        for (var result : ram()) {
            RecordedStep step = RecordedStep.of(result);
            Frame left = RECORDER.capture(result);
            Frame right = RECORDER.replay(step, offset);
            assertEquals(left.step(), right.step());
            assertEquals(left.changes(), right.changes());
            assertEquals(left.effects(), right.effects());
            for (var ship : left.poses().keySet()) {
                assertEquals(left.poses().get(ship).pivot().plus(offset), right.poses().get(ship).pivot());
            }
            contacts += left.effects().size();
        }
        assertTrue(contacts > 0);
    }

    private static final BodyId THREE = new BodyId(3);

    private static StepResult linked(BodyId other) {
        var region = Small.region(GroundSource.space());
        for (var body : List.of(ONE, TWO, THREE)) {
            Small.add(region, body, BodyKind.HULL, box(PLATE, 1, 1, 1), at(0, 0, body.value() * 20, 0));
        }
        var input = new StepInput(List.of(), StepInput.NONE.rules(), List.of(), Set.of(), new TreeMap<>(),
                List.of(), List.of(new StepInput.Link(ONE, other)));
        return region.step(input);
    }

    @Test
    void anInvisibleTowStillSetsTheGroupsClock() {
        StepResult ab = linked(TWO);
        StepResult ac = linked(THREE);
        assertEquals(ab.view().bodies().keySet(), ac.view().bodies().keySet());
        assertTrue(ab.groups().get(0).patches().isEmpty());
        assertEquals(List.of(ONE, TWO), ab.groups().get(0).bodies());
        assertEquals(List.of(ONE, THREE), ac.groups().get(0).bodies());
        assertNotEquals(RecordedStep.of(ab), RecordedStep.of(ac));
        var recorder = new StepRecorder(Map.of(ONE, A, TWO, B, THREE, new ShipId(505, 606)),
                Map.of(ONE, GRID, TWO, GRID, THREE, GRID), (byte) 0);
        assertEquals(Map.of(A, A, B, A), recorder.capture(ab).groupOf());
        rejects(Fault.GROUP, recorder.capture(ab), recorder.capture(ac));
        assertFalse(StepJudge.compare(recorder.capture(ab), recorder.capture(ac)).isEmpty());
    }

    @Test
    void aTranslatedReplayMovesGroundOnlyInWholeBlocks() {
        var pose = RecordedStep.of(ram().get(0));
        BlockCell cell = new BlockCell(0, -1, 0);
        var old = new Change.GroundLost(pose.step(), ONE, cell, PLATE, LossCause.CRUSHED, Optional.empty());
        var local = new Change.CellPlaced(pose.step(), ONE, cell, PLATE);
        var step = new RecordedStep(pose.step(), pose.poses(), List.of(old, local,
                new Change.OnGround(pose.step(), ONE, cell), new Change.OffGround(pose.step(), ONE, cell)), List.of());
        var offset = new WorldVector(100, 1, -40);
        var drawn = RECORDER.replay(step, offset);
        var target = new BlockCell(100, 0, -40);
        assertEquals(target, ((Change.GroundLost) drawn.changes().get(0)).cell());
        assertEquals(local, drawn.changes().get(1));
        assertEquals(target, ((Change.OnGround) drawn.changes().get(2)).cell());
        assertEquals(target, ((Change.OffGround) drawn.changes().get(3)).cell());
        assertThrows(IllegalArgumentException.class, () -> RECORDER.replay(step, offset.scaled(0.5)));
    }

    @Test
    void theTurnLimitIsInclusiveForEitherQuaternionSignAndIndependentOfNorm() {
        Frame first = RECORDER.capture(ram().get(0));
        for (double degrees : List.of(0.05, 0.0501)) {
            double angle = Math.toRadians(degrees) / 2;
            for (double norm : List.of(-1.0, 1.0, 1.0 + 8e-10)) {
                Rotation rotation = new Rotation(0, norm * Math.sin(angle), 0, norm * Math.cos(angle));
                var poses = new HashMap<>(first.poses());
                poses.put(A, BodyMotion.still(poses.get(A).pivot(), rotation));
                Frame frame = new Frame(first.step(), poses, first.changes(), first.effects());
                assertEquals(degrees > 0.05, StepJudge.compare(first, frame).contains(Fault.POSE));
            }
        }
    }

    @Test
    void aPoseCannotBeMissingBehindAPresentKey() {
        var poses = new HashMap<ShipId, BodyMotion>();
        poses.put(A, null);
        assertThrows(NullPointerException.class, () -> new Frame(1, poses, List.of(), Map.of()));
    }

    @Test
    void thePositionAndTurnTolerancesApplyIndependently() {
        Frame initial = RECORDER.capture(ram().get(0));
        for (double scale : List.of(0.999, 1.001)) {
            for (boolean turn : List.of(true, false)) {
                var poses = new HashMap<>(initial.poses());
                BodyMotion a = poses.get(A);
                Rotation rotation = Rotation.ofAxisAngle(0, 1, 0, Math.toRadians(turn ? 0.05 * scale : 0));
                poses.put(A, BodyMotion.still(a.pivot().plus(new WorldVector(turn ? 0 : 0.01 * scale, 0, 0)),
                        rotation));
                Frame drawn = new Frame(initial.step(), poses, initial.changes(), initial.effects());
                assertEquals(scale > 1, StepJudge.compare(initial, drawn).contains(Fault.POSE));
            }
        }
        assertFalse(initial.poses().isEmpty());
        assertThrows(UnsupportedOperationException.class, () -> initial.poses().clear());
    }
}
