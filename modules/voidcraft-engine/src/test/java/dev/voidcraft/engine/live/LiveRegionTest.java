package dev.voidcraft.engine.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.TickResult;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.body.CarriedLoad;
import dev.voidcraft.engine.body.CellDepth;
import dev.voidcraft.engine.body.CellMask;
import dev.voidcraft.engine.contact.LossCause;
import dev.voidcraft.engine.contact.Strut;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.force.ForceFrame;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.lab.LabGround;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.rule.BreakRules;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

class LiveRegionTest {

    private static final BodyId SHIP = new BodyId(1);
    private final EngineRegion region = new EngineRegion(RegionConfig.STANDARD, LabTables.named("today"),
            GroundSource.space(), List.of());
    private final ArrayDeque<Runnable> jobs = new ArrayDeque<>();
    private final LiveRegion live;

    LiveRegionTest() {
        LabHull plate = LabHull.box("plate", LabTables.block("voidcraft:hull_plating"), 1, 1, 1);
        region.add(BodyStart.hull(SHIP, plate.with(region.table()),
                BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY)));
        live = new LiveRegion(region, jobs::add);
    }

    private static StepInput impulse(long number, double x) {
        ForceFrame frame = new ForceFrame(SHIP, number, WorldVector.ZERO, WorldVector.ZERO,
                new WorldVector(x, 0, 0), WorldVector.ZERO);
        return new StepInput(List.of(frame), BreakRules.ALL_BREAK, List.of(), Set.of(), new TreeMap<>());
    }

    @Test
    void aDifferentLabCadenceCannotAdvanceTheLiveWorld() {
        for (int steps : List.of(1, 4)) {
            var config = new RegionConfig(1, steps, 15, 2000, 200000, 800000, 4000, 24);
            var other = new EngineRegion(config, region.table(), GroundSource.space(), List.of());
            assertThrows(IllegalArgumentException.class, () -> new LiveRegion(other, jobs::add));
        }
    }

    @Test
    void theTimeAndPoseOfAShipPublishTogetherOnlyOnAnAdvancingTick() {
        EngineClock start = live.clock();
        assertEquals(new ShipTime(0, 0, 0), start.time(SHIP));
        live.seal(impulse(1, 40), false);
        assertTrue(live.open().isEmpty());
        assertEquals(start, live.clock());
        live.seal(impulse(2, 1000), true);
        jobs.remove().run();
        live.open(tick -> assertEquals(start, live.clock()));
        EngineClock next = live.clock();
        assertEquals(new ShipTime(1, 0, 3), next.time(SHIP));
        assertEquals(next.view(), live.view());
        assertEquals(start.view().step() + 3, next.view().step());
        assertEquals(new ShipTime(0, 0, 0), start.time(SHIP));
        assertThrows(UnsupportedOperationException.class, () -> next.times().clear());
    }

    @Test
    void restoringTheTimeDoesNotLoseAStepOrChargeANewShipForTheOldOne() {
        ShipTime old = new ShipTime(14, 2, 0);
        LiveRegion restored = new LiveRegion(region, jobs::add, Map.of(SHIP, old));
        assertEquals(old, restored.clock().time(SHIP));
        restored.seal(impulse(1, 1000), true);
        restored.open();
        assertEquals(new ShipTime(15, 2, 3), restored.clock().time(SHIP));
        var plate = region.start(SHIP);
        region.remove(SHIP);
        BodyId replacement = region.nextId();
        region.add(BodyStart.hull(replacement, plate.cells(), plate.motion()));
        restored.seal(StepInput.NONE, true);
        restored.open();
        assertThrows(IllegalArgumentException.class, () -> restored.clock().time(SHIP));
        assertEquals(1, restored.clock().time(replacement).tick());
    }

    private BodyId bringBack() {
        var prior = new EngineRegion(RegionConfig.STANDARD, region.table(), GroundSource.space(), List.of());
        var id = new BodyId(2);
        prior.add(BodyStart.hull(id, region.start(SHIP).cells(),
                BodyMotion.still(new WorldPoint(200, 0, 0), Rotation.IDENTITY)));
        prior.tick(StepInput.NONE);
        prior.tick(StepInput.NONE);
        region.add(prior.start(id));
        region.recall(prior.remember(id));
        return id;
    }

    @Test
    void aRecalledBodyCanJoinAnAlreadyRunningRegionBetweenTicks() {
        live.seal(StepInput.NONE, true);
        live.open();
        BodyId id = bringBack();
        assertEquals(6, region.view().body(id).finishedSteps());
        live.seal(StepInput.NONE, true);
        live.open();
        assertEquals(new ShipTime(1, 0, 9), live.clock().time(id));
        assertEquals(new ShipTime(2, 0, 6), live.clock().time(SHIP));
    }

    @Test
    void aRecalledShipKeepsTheSavedFractionUntilTheFirstRealTick() {
        BodyId ship = bringBack();
        assertThrows(IllegalArgumentException.class, () -> live.restoreTime(ship, new ShipTime(20, 2, 5)));
        live.restoreTime(ship, new ShipTime(20, 2, 6));
        live.seal(StepInput.NONE, false);
        assertTrue(live.open().isEmpty());
        live.seal(StepInput.NONE, true);
        live.open();
        assertEquals(new ShipTime(21, 2, 9), live.clock().time(ship));
    }

    @Test
    void aSplitInheritsTheParentClockBeforeChargingThisTickOnce() {
        EngineRegion ships = new EngineRegion(RegionConfig.STANDARD, LabTables.named("today"),
                GroundSource.space(), List.of());
        LabHull bar = LabHull.box("bar", LabTables.block("voidcraft:hull_plating"), 1, 1, 31);
        ships.add(BodyStart.hull(SHIP, bar.with(ships.table()),
                BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY)));
        var game = new LiveRegion(ships, Runnable::run, Map.of(SHIP, new ShipTime(10, 2, 0)));
        for (int i = 0; i < 2; i++) {
            game.seal(StepInput.NONE, true);
            game.open();
        }
        ships.removeCell(SHIP, new BlockCell(0, 0, 10));
        game.seal(StepInput.NONE, true);
        game.open();
        assertEquals(2, game.clock().times().size());
        game.clock().times().values().forEach(time -> assertEquals(new ShipTime(13, 2, 9), time));
        game.seal(StepInput.NONE, true);
        game.open();
        game.clock().times().values().forEach(time -> assertEquals(new ShipTime(14, 2, 12), time));
    }

    @Test
    void anInvalidClockCannotCommitEvenOneWorldWrite() {
        var game = new LiveRegion(region, Runnable::run, Map.of(SHIP, new ShipTime(Long.MAX_VALUE, 2, 0)));
        game.seal(StepInput.NONE, true);
        assertThrows(ArithmeticException.class, () -> game.open(tick -> {
            throw new AssertionError("wrote before checking the new clock");
        }));
        assertEquals(0, game.view().step());
    }

    @Test
    void persistedClocksMustBelongToTheLoadedBodiesAtTheirSavedStep() {
        var late = new ShipTime(17, 2, 7);
        assertThrows(IllegalArgumentException.class, () -> new LiveRegion(region, jobs::add, Map.of(SHIP, late)));
        assertThrows(IllegalArgumentException.class, () -> new LiveRegion(region, jobs::add,
                Map.of(new BodyId(2), new ShipTime(17, 2, 0))));
        assertThrows(IllegalArgumentException.class, () -> new EngineClock(region.view(), Map.of()));
    }

    @Test
    void aWorkerFinishesThreeStepsAndOneOpeningConsumesThemOnce() throws Exception {
        var executor = Executors.newSingleThreadExecutor();
        try {
            assertTrue(live.open().isEmpty());
            live.seal(impulse(1, 1000), true);
            assertEquals(0, region.view().step(), "sealing must only enqueue the solve");
            executor.submit(jobs.remove()).get(15, TimeUnit.SECONDS);
            assertEquals(3, region.view().step());
            assertEquals(3, live.open().orElseThrow().steps().size());
            assertTrue(live.open().isEmpty());
        } finally {
            executor.shutdownNow();
        }
    }

    @Test
    void aWorkerCannotPublishBeforeTheOwnerHasAppliedTheTick() {
        live.seal(impulse(1, 1000), true);
        jobs.remove().run();
        assertEquals(3, region.view().step());
        assertEquals(0, live.view().step());
        live.open(result -> {
            assertEquals(0, live.view().step());
            assertEquals(List.of(1L, 2L, 3L), result.steps().stream().map(step -> step.step()).toList());
        }).orElseThrow();
        assertEquals(3, live.view().step());
        assertTrue(live.open(unexpected -> {
            throw new AssertionError("the same tick was applied twice");
        }).isEmpty());
    }

    @Test
    void aRejectedSkippedTickCannotLeaveTheFirstFramesKickBehind() {
        ForceFrame unknown = ForceFrame.of(new BodyId(2), 1, WorldVector.ZERO);
        StepInput batch = StepInput.of(impulse(1, 1000).forces().get(0), unknown);
        assertThrows(IllegalArgumentException.class, () -> live.seal(batch, false));
        live.seal(StepInput.NONE, true);
        live.open();
        assertEquals(WorldVector.ZERO, live.view().body(SHIP).motion().velocity());
    }

    @Test
    void nineSkippedTicksPerAdvanceDoNotAgeAForceOrHoldItPastFifteenSteps() {
        live.seal(StepInput.of(ForceFrame.of(SHIP, 1, new WorldVector(60000, 0, 0))), false);
        for (int tick = 1; tick <= 6; tick++) {
            for (int pause = 0; pause < 9; pause++) {
                live.seal(StepInput.NONE, false);
                assertTrue(live.open().isEmpty());
            }
            live.seal(StepInput.NONE, true);
            live.open();
            assertEquals(Math.min(15, 3 * tick), live.view().body(SHIP).motion().velocity().x(), 1e-9);
        }
    }

    @Test
    void whenTheWorkerIsLateTheOpeningThreadCanTakeTheJobOnce() {
        live.seal(impulse(1, 1000), true);
        assertEquals(1, jobs.size());
        assertEquals(3, live.open().orElseThrow().steps().size());
        jobs.remove().run();
        assertEquals(3, region.view().step());
    }

    @Test
    void aSkippedTickKeepsUnreadPushesButDoesNotAgeOrRepeatThem() {
        live.seal(impulse(1, 1000), false);
        assertTrue(live.open().isEmpty());
        live.seal(impulse(1, 1000), false);
        assertTrue(live.open().isEmpty());
        live.seal(impulse(2, 2000), false);
        assertTrue(live.open().isEmpty());
        assertEquals(0, jobs.size());
        assertEquals(0, region.view().step());
        live.seal(impulse(3, 4000), true);
        assertEquals(3, live.open().orElseThrow().steps().size());
        assertEquals(7, region.view().body(SHIP).motion().velocity().x(), 1e-9);
        live.seal(impulse(3, 4000), true);
        live.open();
        assertEquals(7, region.view().body(SHIP).motion().velocity().x(), 1e-9);
    }

    @Test
    void partiallyWrittenChangesCanNeitherPublishNorStartTheNextTick() {
        live.seal(StepInput.NONE, true);
        assertThrows(IllegalArgumentException.class, () -> live.open(tick -> {
            assertThrows(IllegalStateException.class, live::open);
            throw new IllegalArgumentException("world write refused");
        }));
        assertEquals(0, live.view().step());
        assertThrows(IllegalStateException.class, () -> live.seal(StepInput.NONE, true));
    }

    @Test
    void aSecondSealCannotOverwriteAnUnpublishedTick() {
        live.seal(StepInput.NONE, true);
        assertThrows(IllegalStateException.class, () -> live.seal(StepInput.NONE, true));
        assertThrows(IllegalStateException.class, () -> live.seal(StepInput.NONE, false));
    }

    @Test
    void aRefusedLossIsBackInTheVisibleHullAtPublication() {
        var cell = new BlockCell(0, 0, 1);
        var plate = LabTables.block("voidcraft:hull_plating");
        region.placeCell(SHIP, cell, plate);
        live.seal(StepInput.NONE, true);
        live.open();
        region.removeCell(SHIP, cell);
        live.seal(StepInput.NONE, true);
        var actual = live.open(tick -> assertTrue(region.giveBack(SHIP, cell, plate))).orElseThrow();
        assertEquals(region.view().body(SHIP).cells(), actual.steps().get(actual.steps().size() - 1)
                .view().body(SHIP).cells());
        assertEquals(region.view().body(SHIP).cells(), live.view().body(SHIP).cells());
        assertEquals(region.view().body(SHIP).mass(), live.view().body(SHIP).mass());
    }

    private static DamageWrites.Blocks refuse(BlockCell denied) {
        return new DamageWrites.Blocks() {
            @Override
            public boolean unchanged(long seal, DamageBatch.Edit edit) {
                return true;
            }

            @Override
            public boolean allowed(DamageBatch.Edit edit) {
                return !edit.cell().equals(denied);
            }

            @Override
            public void write(DamageBatch.Edit edit) {
                assertTrue(allowed(edit));
            }
        };
    }

    @Test
    void restoringTheOnlyBlockRetainsItsCargoAndLandingFoot() {
        var wall = LabGround.wall(region.table(), false);
        var ships = new EngineRegion(RegionConfig.STANDARD, region.table(), wall, List.of());
        var motion = new BodyMotion(new WorldPoint(9, -5, -1.01), Rotation.IDENTITY,
                new WorldVector(0, 0, 200), WorldVector.ZERO);
        var mass = region.view().body(SHIP).mass();
        var cargo = new CarriedLoad("equipment", 5, mass.centre(), mass.inertia());
        var cell = new BlockCell(0, 0, 0);
        var foot = new Strut(cell, BlockFacing.DOWN, 0.1, 10000, 1);
        var plate = BodyStart.hull(SHIP, region.start(SHIP).cells(), motion);
        ships.add(new BodyStart(SHIP, plate.kind(), plate.cells(), motion, List.of(cargo), List.of(foot)));
        var game = new LiveRegion(ships, Runnable::run);
        var loadedMass = game.view().body(SHIP).mass();
        game.seal(7, StepInput.NONE, true);
        game.openWorld(refuse(cell), batch -> assertEquals(1, batch.refused().size())).orElseThrow();
        var saved = game.snapshot().restore(region.table(), wall, List.of(), Runnable::run);
        assertEquals(loadedMass, saved.view().body(SHIP).mass());
        var retained = saved.snapshot().solver().bodies().get(0);
        assertEquals(List.of(cargo), retained.loads());
        assertEquals(List.of(foot), retained.struts());
    }

    @Test
    void aPartlyDeniedFragmentKeepsTheOtherWriteAcrossRestart() {
        var config = new RegionConfig(1, 3, 15, 1000, 100000, 1000000, 1, 32);
        var hull = new EngineRegion(config, region.table(), GroundSource.space(), List.of());
        hull.add(region.start(SHIP));
        var first = new BlockCell(1, 0, 0);
        var second = new BlockCell(2, 0, 0);
        var plate = LabTables.block("voidcraft:hull_plating");
        var debris = new Change.Debris(0, SHIP, Optional.empty(), CellMask.of(List.of(first, second)),
                WorldVector.ZERO, WorldVector.ZERO);
        var step = new StepResult(hull.view(), List.of(debris), List.of(), List.of());
        var tick = new TickResult(List.of(step), List.of());
        var writes = new DamageWrites(1);
        writes.enqueue(7, tick);
        var next = EngineClock.begin(hull.view(), Map.of());
        var delivery = new LiveRegion.Delivery(tick, next, next);
        var lost = new EngineRegion.LostCell(hull.view().body(SHIP), second, plate, CellDepth.NONE, 0.2,
                Optional.empty(), List.of());
        var pending = new LiveRegion.Snapshot(hull.snapshot(), next, live.snapshot().deferred(),
                Map.of(), 7, writes.snapshot(), Optional.of(delivery),
                Map.of(new DamageBatch.Address(SHIP, second), lost));
        var one = pending.restore(region.table(), GroundSource.space(), List.of(), Runnable::run);
        assertTrue(one.openWorld(refuse(second), batch -> assertEquals(1, batch.written())).isEmpty());
        var two = one.snapshot().restore(region.table(), GroundSource.space(), List.of(), Runnable::run);
        var delivered = two.openWorld(refuse(second), batch -> assertEquals(1, batch.refused().size())).orElseThrow();
        var fragment = (Change.Debris) delivered.steps().get(0).changes().get(0);
        assertEquals(List.of(first), fragment.cells().cells());
        assertEquals(2, two.view().body(SHIP).cells());
        var restored = two.snapshot().solver().restore(region.table(), GroundSource.space(), List.of());
        assertEquals(0.2, restored.wear(SHIP, second), 1e-6);
        assertTrue(two.snapshot().removed().isEmpty());
    }

    @Test
    void rejectingALaterWriteCannotExposeAnEarlierDentAfterRestart() {
        var other = new BodyId(2);
        var cell = new BlockCell(1, 0, 0);
        var kept = new Change.CellDamaged(0, SHIP, new BlockCell(0, 0, 0), 0.5, CellDepth.NONE);
        var plate = LabTables.block("voidcraft:hull_plating");
        var split = new Change.Split(0, SHIP, other, Optional.empty(), CellMask.of(List.of(cell)), CellMask.EMPTY,
                WorldVector.ZERO, WorldVector.ZERO);
        var first = new StepResult(region.view(), List.of(
                new Change.CellDamaged(0, SHIP, cell, 0.1, CellDepth.NONE),
                new Change.GroundDamaged(0, SHIP, cell, 0.1, CellDepth.NONE), kept, split), List.of(), List.of(),
                Set.of(), Map.of(2, new StepResult.Origin(4, SHIP)));
        var last = new StepResult(region.view(), List.of(
                new Change.CellLost(0, other, cell, plate, LossCause.CRUSHED, Optional.empty(), Optional.empty()),
                new Change.GroundDamaged(0, other, cell, 0.5, CellDepth.NONE)), List.of(), List.of());
        var tick = new TickResult(List.of(first, last), List.of());
        var writes = new DamageWrites(region.config().worldBlocksPerTick());
        writes.enqueue(7, tick);
        var delivery = new LiveRegion.Delivery(tick, live.clock(), live.clock());
        var snap = new LiveRegion.Snapshot(region.snapshot(), live.clock(), live.snapshot().deferred(),
                Map.of(), 7, writes.snapshot(), Optional.of(delivery), Map.of());
        var loaded = snap.restore(region.table(), GroundSource.space(), List.of(), Runnable::run);
        var accepted = loaded.openWorld(new DamageWrites.Blocks() {
            @Override
            public boolean unchanged(long seal, DamageBatch.Edit edit) {
                return !edit.cell().equals(cell);
            }

            @Override
            public boolean allowed(DamageBatch.Edit edit) {
                return true;
            }

            @Override
            public void write(DamageBatch.Edit edit) {
                assertEquals(kept, edit.change());
            }
        }, batch -> assertEquals(2, batch.stale().size())).orElseThrow();
        assertEquals(List.of(new DamageBatch.Edit(SHIP, kept.cell(), kept)), DamageBatch.from(accepted).edits());
        assertEquals(List.of(kept, split), accepted.steps().get(0).changes());
        assertEquals(Map.of(0, new StepResult.Origin(4, SHIP)), accepted.steps().get(0).origins());
    }

    @Test
    void anUnrelatedLaterStepCannotLeaveADeniedCellOutOfTheEarlierHullView() {
        var cell = new BlockCell(1, 0, 0);
        var plate = LabTables.block("voidcraft:hull_plating");
        var loss = new Change.CellLost(0, SHIP, cell, plate, LossCause.CRUSHED, Optional.empty(), Optional.empty());
        var hit = new StepResult(region.view(), List.of(loss), List.of(), List.of());
        var later = new StepResult(region.view(), List.of(), List.of(), List.of());
        var tick = new TickResult(List.of(hit, later), List.of());
        var writes = new DamageWrites(region.config().worldBlocksPerTick());
        writes.enqueue(7, tick);
        var delivery = new LiveRegion.Delivery(tick, live.clock(), live.clock());
        var removed = new EngineRegion.LostCell(region.view().body(SHIP), cell, plate, CellDepth.NONE, 0,
                Optional.empty(), List.of());
        var snap = new LiveRegion.Snapshot(region.snapshot(), live.clock(), live.snapshot().deferred(),
                Map.of(), 7, writes.snapshot(), Optional.of(delivery),
                Map.of(new DamageBatch.Address(SHIP, cell), removed));
        var loaded = snap.restore(region.table(), GroundSource.space(), List.of(), Runnable::run);
        var accepted = loaded.openWorld(refuse(cell), batch -> assertEquals(1, batch.refused().size())).orElseThrow();
        assertEquals(2, accepted.steps().size());
        for (var step : accepted.steps()) {
            var hull = step.view().body(SHIP);
            assertEquals(2, hull.cells());
            assertEquals(loaded.view().body(SHIP).mass().kilograms(), hull.mass().kilograms());
            assertEquals(loaded.view().body(SHIP).mass().centre(), hull.mass().centre());
            assertEquals(loaded.view().body(SHIP).mass().inertia().iyy(), hull.mass().inertia().iyy(), 1e-9);
            assertTrue(step.changes().isEmpty());
        }
    }

    @Test
    void aDeniedLossIsAddressedToTheParentButBelongsToTheSurvivingChild() {
        BodyId child = new BodyId(2);
        BlockCell lost = new BlockCell(1, 0, 0);
        BlockCell intact = new BlockCell(2, 0, 0);
        var plate = LabTables.block("voidcraft:hull_plating");
        var cells = dev.voidcraft.engine.body.BodyCells.builder()
                .put(2, 0, 0, region.table().number(plate, dev.voidcraft.engine.material.Place.HULL)).build();
        region.add(BodyStart.hull(child, cells, BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY)));
        var mask = CellMask.of(List.of(lost, intact));
        var split = new Change.Split(0, SHIP, child, Optional.empty(), mask, CellMask.EMPTY,
                WorldVector.ZERO, WorldVector.ZERO);
        var loss = new Change.CellLost(0, child, lost, plate, LossCause.CRUSHED, Optional.empty(), Optional.empty());
        var step = new StepResult(region.view(), List.of(split, loss), List.of(), List.of());
        var tick = new TickResult(List.of(step), List.of());
        var writes = new DamageWrites(region.config().worldBlocksPerTick());
        writes.enqueue(7, tick);
        var next = EngineClock.begin(region.view(), Map.of());
        var delivery = new LiveRegion.Delivery(tick, next, live.clock());
        var snap = new LiveRegion.Snapshot(region.snapshot(), live.clock(), live.snapshot().deferred(),
                Map.of(), 7, writes.snapshot(), Optional.of(delivery), Map.of());
        var loaded = snap.restore(region.table(), GroundSource.space(), List.of(), Runnable::run);
        loaded.openWorld(refuse(lost), batch -> assertEquals(SHIP, batch.refused().get(0).body())).orElseThrow();
        assertEquals(1, loaded.view().body(SHIP).cells());
        assertEquals(2, loaded.view().body(child).cells());
    }

    @Test
    void aRefusedLastBlockKeepsItsShipNumberMassAndClockAfterRestart() {
        var wall = LabGround.wall(region.table(), false);
        var config = new RegionConfig(1, 3, 15, 1000, 100000, 1000000, 1, 32);
        var ships = new EngineRegion(config, region.table(), wall, List.of());
        var plate = LabHull.box("target", LabTables.block("voidcraft:hull_plating"), 1, 1, 1);
        var second = new BodyId(2);
        for (var id : List.of(SHIP, second)) {
            var motion = new BodyMotion(new WorldPoint(9 * id.value(), -5, -1.01), Rotation.IDENTITY,
                    new WorldVector(0, 0, 200), WorldVector.ZERO);
            ships.add(BodyStart.hull(id, plate.with(region.table()), motion));
        }
        var saved = new ShipTime(19, 2, 0);
        var game = new LiveRegion(ships, Runnable::run, Map.of(second, saved));
        var before = game.view().body(second);
        var blocks = new DamageWrites.Blocks() {
            @Override
            public boolean unchanged(long seal, DamageBatch.Edit edit) {
                return seal == 23;
            }

            @Override
            public boolean allowed(DamageBatch.Edit edit) {
                return edit.body().equals(SHIP);
            }

            @Override
            public void write(DamageBatch.Edit edit) {
                assertEquals(SHIP, edit.body());
            }
        };
        game.seal(23, StepInput.NONE, true);
        assertTrue(game.openWorld(blocks, ignored -> { }).isEmpty());
        assertTrue(ships.view().bodies().isEmpty());
        game.seal(24, impulse(1, 1000), false);
        var loaded = game.snapshot().restore(region.table(), wall, List.of(), Runnable::run);
        var result = loaded.openWorld(blocks, batch -> assertEquals(1, batch.refused().size())).orElseThrow();
        assertEquals(Set.of(second), loaded.view().bodies().keySet());
        assertEquals(before.mass(), loaded.view().body(second).mass());
        assertEquals(saved, loaded.clock().time(second));
        assertEquals(loaded.view(), result.steps().get(result.steps().size() - 1).view());
        assertTrue(result.steps().stream().flatMap(step -> step.changes().stream()).noneMatch(change ->
                change.body().equals(second)
                        && (change instanceof Change.CellLost || change instanceof Change.Removed)));
        assertEquals(1, loaded.snapshot().solver().givenBack());
        var again = loaded.snapshot().restore(region.table(), wall, List.of(), Runnable::run);
        assertEquals(saved, again.clock().time(second));
        assertEquals(before.mass(), again.view().body(second).mass());
        again.seal(25, StepInput.NONE, true);
    }

    @Test
    void aThreeCellHitWithOneWritePerTickRestartsBeforePublishingItsClock() {
        var wall = LabGround.wall(region.table(), true);
        var config = new RegionConfig(1, 3, 15, 1000, 100000, 1000000, 1, 32);
        var ships = new EngineRegion(config, region.table(), wall, List.of());
        var column = LabHull.box("bar", LabTables.block("voidcraft:capital_armor"), 1, 1, 9);
        var motion = new BodyMotion(new WorldPoint(0, -5, -9.01), Rotation.IDENTITY, new WorldVector(0, 0, 200),
                WorldVector.ZERO);
        ships.add(BodyStart.hull(SHIP, column.with(region.table()), motion));
        var game = new LiveRegion(ships, Runnable::run);
        var seen = new HashSet<DamageBatch.Edit>();
        var blocks = new DamageWrites.Blocks() {
            @Override
            public boolean unchanged(long seal, DamageBatch.Edit edit) {
                assertEquals(23, seal);
                return true;
            }

            @Override
            public boolean allowed(DamageBatch.Edit edit) {
                return true;
            }

            @Override
            public void write(DamageBatch.Edit edit) {
                assertTrue(seen.add(edit), "wrote the same edit twice");
            }
        };
        game.seal(23, StepInput.NONE, true);
        var first = game.openWorld(blocks, ignored -> { });
        assertTrue(first.isEmpty());
        assertEquals(1, seen.size());
        assertEquals(0, game.view().step());
        assertThrows(IllegalStateException.class, game::open);
        assertThrows(IllegalStateException.class, () -> game.seal(StepInput.NONE, true));
        var loaded = game.snapshot().restore(region.table(), wall, List.of(), Runnable::run);
        assertEquals(0, loaded.view().step());
        assertTrue(loaded.openWorld(blocks, ignored -> { }).isEmpty());
        assertEquals(2, seen.size());
        assertEquals(0, loaded.view().step());
        var result = loaded.openWorld(blocks, ignored -> { }).orElseThrow();
        assertEquals(3, seen.size());
        assertEquals(Set.copyOf(DamageBatch.from(result).edits()), seen);
        assertEquals(ships.view().step(), loaded.view().step());
        assertTrue(loaded.openWorld(blocks, ignored -> { }).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> loaded.seal(23, StepInput.NONE, true));
        long previous = loaded.view().body(SHIP).finishedSteps();
        loaded.seal(24, StepInput.NONE, true);
        loaded.openWorld(new DamageWrites.Blocks() {
            @Override
            public boolean unchanged(long seal, DamageBatch.Edit edit) {
                assertEquals(24, seal);
                return true;
            }

            @Override
            public boolean allowed(DamageBatch.Edit edit) {
                return true;
            }

            @Override
            public void write(DamageBatch.Edit edit) {
                assertTrue(seen.add(edit));
            }
        }, ignored -> { });
        assertTrue(loaded.writing() || loaded.view().body(SHIP).finishedSteps() > previous,
                "admitted writes cannot delay the next solver tick a second time");
    }
}
