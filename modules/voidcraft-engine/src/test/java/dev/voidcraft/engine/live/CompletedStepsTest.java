package dev.voidcraft.engine.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.RegionView;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.TickResult;
import dev.voidcraft.engine.body.Activity;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.body.BodyView;
import dev.voidcraft.engine.body.CellDepth;
import dev.voidcraft.engine.body.CellMask;
import dev.voidcraft.engine.body.HeldReason;
import dev.voidcraft.engine.contact.ContactGroup;
import dev.voidcraft.engine.contact.ContactId;
import dev.voidcraft.engine.contact.LossCause;
import dev.voidcraft.engine.contact.PatchSum;
import dev.voidcraft.engine.contact.StepLedger;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.ground.GroundWork;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class CompletedStepsTest {

    private static final BodyId A = new BodyId(1);
    private static final BodyId B = new BodyId(2);
    private static final BodyId C = new BodyId(3);
    private static final BlockCell CELL = new BlockCell(0, 0, 0);
    private final CompletedSteps buffer = new CompletedSteps(2);
    private final EngineRegion region = new EngineRegion(RegionConfig.STANDARD, LabTables.named("today"),
            GroundSource.space(), List.of());

    CompletedStepsTest() {
        var hull = LabHull.box("plate", LabTables.block("voidcraft:hull_plating"), 2, 1, 1);
        for (BodyId id : List.of(A, B, C)) {
            region.add(BodyStart.hull(id, hull.with(region.table()),
                    BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY)));
        }
    }

    private BodyView body(BodyId id, Activity activity, long finished, HeldReason held) {
        var source = region.view().body(id);
        return new BodyView(id, source.kind(), source.motion(), source.mass(), source.cells(), activity, finished,
                List.of(), List.of(), List.of(), held);
    }

    private RegionView view(long step, BodyView... poses) {
        var map = new TreeMap<BodyId, BodyView>();
        for (var pose : poses) {
            map.put(pose.id(), pose);
        }
        return new RegionView(step, map);
    }

    @Test
    void aPublishedHookUsesOnlyTheCurrentVisibleOwners() {
        var ab = new ContactId(A, Optional.of(B), 1);
        var ac = new ContactId(A, Optional.of(C), 1);
        var known = new RegionView(1, region.view().bodies(), List.of(ab, ac));
        var done = slice(region.view(), known, Set.of(), List.of());
        assertEquals(List.of(ab, ac), done.view().hooked());
        var pending = slice(known, known, Set.of(C), List.of());
        assertEquals(List.of(ab), pending.view().hooked());
        assertEquals(List.of(ab), buffer.visible(known).hooked());
        assertEquals(List.of(ab), buffer.reconcile(known, pending.view()).hooked());
        var finished = slice(pending.view(), known, Set.of(), List.of());
        assertEquals(List.of(ab, ac), finished.view().hooked());
    }

    private static ContactGroup group(GroundWork ground, BodyId... ids) {
        var zero = WorldVector.ZERO;
        var ledger = new StepLedger(0, 0, 0, Map.of(), 0, zero, zero, zero, zero);
        return new ContactGroup(List.of(ids), ledger, List.of(), PatchSum.NONE, List.of(), List.of(), ground);
    }

    private StepResult slice(RegionView before, RegionView now, Set<BodyId> pending, List<Change> changes,
            ContactGroup... groups) {
        var raw = new StepResult(now, changes, List.of(groups), List.of(), pending);
        return buffer.collect(before, new TickResult(List.of(raw), List.of())).steps().get(0);
    }

    @Test
    void aConsumedParentWaitsThroughTheNextLossInTheChain() {
        var before = region.view();
        var first = slice(before, view(1, before.body(B), before.body(C)), Set.of(B),
                List.of(new Change.Removed(1, A)), group(GroundWork.NONE, A, B));
        var second = slice(first.view(), view(2, before.body(C)), Set.of(C),
                List.of(new Change.Removed(2, B)), group(GroundWork.NONE, B, C));
        assertTrue(second.changes().isEmpty());
        assertEquals(Set.of(A, B, C), second.view().bodies().keySet());
        var third = slice(second.view(), view(3, before.body(C)), Set.of(), List.of());
        assertEquals(List.of(new Change.Removed(3, A), new Change.Removed(3, B)), third.changes());
        assertEquals(List.of(A, B, C), third.groups().get(0).bodies());
    }

    @Test
    void aHeldChildInheritsItsParentsClockAfterTheParentIsGone() {
        var original = new ShipTime(3, 0, 9);
        var start = EngineClock.begin(view(0, body(A, Activity.AWAKE, 9, HeldReason.NONE)), Map.of(A, original));
        var child = body(B, Activity.AWAKE, 9, HeldReason.NONE);
        var split = new Change.Split(1, A, B, Optional.empty(), CellMask.of(List.of(CELL)), CellMask.EMPTY,
                WorldVector.ZERO, WorldVector.ZERO);
        var first = slice(start.view(), view(1, start.view().body(A), child), Set.of(A, B), List.of(split),
                group(GroundWork.NONE, A));
        var second = slice(first.view(), view(2, child), Set.of(B), List.of(new Change.Removed(2, A)));
        assertTrue(second.changes().isEmpty());
        var middle = start.next(second.view(), new TickResult(List.of(first, second), List.of()));
        assertEquals(original, middle.time(A));
        var last = slice(second.view(), view(3, body(B, Activity.AWAKE, 10, HeldReason.NONE)), Set.of(), List.of());
        var next = middle.next(last.view(), new TickResult(List.of(last), List.of()));
        assertEquals(new ShipTime(3, 1, 10), next.time(B));
    }

    @Test
    void wakingIntoAPartialStepDoesNotEarnATickWhileWaitingForGround() {
        var start = EngineClock.begin(view(0, body(A, Activity.RESTING, 3, HeldReason.NONE)), Map.of());
        var hit = slice(start.view(), view(1, body(A, Activity.AWAKE, 3, HeldReason.NONE)), Set.of(A), List.of());
        var clock = start.next(hit.view(), new TickResult(List.of(hit), List.of()));
        assertEquals(start.time(A), clock.time(A));
        var held = slice(hit.view(), view(2, body(A, Activity.AWAKE, 3, HeldReason.GROUND_UNKNOWN)), Set.of(),
                List.of());
        assertEquals(HeldReason.GROUND_UNKNOWN, held.view().body(A).held());
        assertEquals(clock.time(A), clock.next(held.view(), new TickResult(List.of(held), List.of())).time(A));
    }

    @Test
    void anotherShipCanBreakThePackedCellBeforeTheFirstOneFinishes() {
        var before = region.view();
        var dent = new Change.GroundDamaged(1, A, CELL, 0.5, CellDepth.NONE);
        var first = slice(before, before, Set.of(A), List.of(dent),
                group(new GroundWork(List.of(), List.of(CELL)), A));
        var gone = new Change.GroundLost(2, B, CELL, LabTables.block("voidcraft:hull_plating"),
                LossCause.CRUSHED, Optional.empty());
        var second = slice(first.view(), view(2, before.body(A), before.body(B)), Set.of(A), List.of(gone),
                group(new GroundWork(List.of(CELL), List.of()), B));
        assertEquals(List.of(gone), second.changes());
        var third = slice(second.view(), view(3, before.body(A), before.body(B)), Set.of(), List.of());
        assertTrue(third.changes().isEmpty());
        assertTrue(third.groups().get(0).ground().packed().isEmpty());
    }

    @Test
    void theGameRecorderRejectsUnfinishedRawSlices() {
        StepResult raw = new StepResult(view(1, region.view().body(A)), List.of(), List.of(), List.of(), Set.of(A));
        var recorder = new StepRecorder(Map.of(A, new ShipId(2, 3)), Map.of(A, new CrashPatchBuilder.Grid(CELL)),
                (byte) 0);
        assertThrows(IllegalArgumentException.class, () -> recorder.capture(raw));
    }

    @Test
    void aDelayedImpactCannotBreakTheBlockPlacedWhileItWaited() {
        var before = region.view();
        var dent = new Change.GroundDamaged(1, A, CELL, 0.75, CellDepth.NONE);
        var raw = new StepResult(view(1, before.body(A)), List.of(dent), List.of(), List.of(), Set.of(A));
        var first = buffer.collect(before, new TickResult(List.of(raw), List.of()), 9);
        var resumed = new CompletedSteps(2);
        resumed.restore(first.steps().get(0).view(), buffer.snapshot(raw.view()));
        var finish = new StepResult(view(2, before.body(A)), List.of(), List.of(), List.of());
        var ready = resumed.collect(first.steps().get(0).view(), new TickResult(List.of(finish), List.of()), 10);
        var writes = new DamageWrites(1);
        writes.enqueue(10, ready);
        var result = writes.apply(new DamageWrites.Blocks() {
            @Override
            public boolean unchanged(long seal, DamageBatch.Edit edit) {
                assertEquals(9, seal);
                return seal >= 10;
            }

            @Override
            public boolean allowed(DamageBatch.Edit edit) {
                throw new AssertionError("checked a replacement");
            }

            @Override
            public void write(DamageBatch.Edit edit) {
                throw new AssertionError("changed a replacement");
            }
        });
        assertEquals(1, result.stale().size());
        assertEquals(0, result.written());
    }

    @Test
    void aChildLossReadsTheParentSnapshotEvenIfTheSplitWasAlreadyPublished() {
        var before = view(0, region.view().body(A));
        var split = new Change.Split(1, A, B, Optional.empty(), CellMask.of(List.of(CELL)), CellMask.EMPTY,
                WorldVector.ZERO, WorldVector.ZERO);
        var both = view(1, before.body(A), region.view().body(B));
        var gone = new Change.CellLost(2, B, CELL, LabTables.block("voidcraft:hull_plating"),
                LossCause.CRUSHED, Optional.empty(), Optional.empty());
        var started = new StepResult(both, List.of(split), List.of(), List.of());
        var partial = new StepResult(view(2, both.body(A), both.body(B)), List.of(gone),
                List.of(), List.of(), Set.of(B));
        var tick = buffer.collect(before, new TickResult(List.of(started, partial), List.of()), 23);
        var prior = tick.steps().get(1).view();
        var restored = new CompletedSteps(2);
        restored.restore(prior, buffer.snapshot(partial.view()));
        var done = new StepResult(view(3, both.body(A), both.body(B)), List.of(), List.of(), List.of());
        var ready = restored.collect(prior, new TickResult(List.of(done), List.of()), 24);
        var writes = new DamageWrites(1);
        writes.enqueue(24, ready);
        var result = writes.apply(new DamageWrites.Blocks() {
            @Override
            public boolean unchanged(long seal, DamageBatch.Edit edit) {
                return seal == 23 && edit.body().equals(A);
            }

            @Override
            public boolean allowed(DamageBatch.Edit edit) {
                return edit.body().equals(B);
            }

            @Override
            public void write(DamageBatch.Edit edit) {
                assertEquals(B, edit.body());
            }
        });
        assertEquals(1, result.written());
    }
}
