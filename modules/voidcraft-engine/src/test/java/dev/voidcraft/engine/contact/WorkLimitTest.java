package dev.voidcraft.engine.contact;

import static dev.voidcraft.engine.contact.Small.AHEAD;
import static dev.voidcraft.engine.contact.Small.ARMOR;
import static dev.voidcraft.engine.contact.Small.ONE;
import static dev.voidcraft.engine.contact.Small.PLATE;
import static dev.voidcraft.engine.contact.Small.THREE;
import static dev.voidcraft.engine.contact.Small.TWO;
import static dev.voidcraft.engine.contact.Small.at;
import static dev.voidcraft.engine.contact.Small.box;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.TickResult;
import dev.voidcraft.engine.TickResult.GroupTick;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyView;
import dev.voidcraft.engine.body.HeldReason;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.force.ForceFrame;
import dev.voidcraft.engine.force.Gravity;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.lab.CrashLab;
import dev.voidcraft.engine.lab.CrashRun;
import dev.voidcraft.engine.lab.LabBody;
import dev.voidcraft.engine.lab.LabGround;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LateGround;
import dev.voidcraft.engine.lab.Meeting;
import dev.voidcraft.engine.lab.Scene;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * A crash with more work than its share of a tick runs in slow motion. It gives the same result as if it had all the
 * time in the world, and nobody else notices.
 */
class WorkLimitTest {

    private static final long NO_LIMIT = Long.MAX_VALUE / 4;
    private static final int NO_LIMIT_ON_BLOCKS = 1_000_000;

    private static RegionConfig limits(int cells, long groupWork, long allWork, int worldBlocks) {
        RegionConfig like = RegionConfig.STANDARD;
        return new RegionConfig(1, like.stepsPerTick(), like.forceFrameSteps(), cells, groupWork, allWork, worldBlocks,
                like.patchesPerGroup());
    }

    private static RegionConfig cells(int cells) {
        return limits(cells, NO_LIMIT, NO_LIMIT, NO_LIMIT_ON_BLOCKS);
    }

    private static RegionConfig work(long groupWork) {
        return limits(2_000, groupWork, NO_LIMIT, NO_LIMIT_ON_BLOCKS);
    }

    /** 20 x 20 columns of ten plates each fly flat into armor. Each column has 8 MJ, enough for two plates. */
    private static Scene slab() {
        return Small.into("slab flat into armor", box(PLATE, 20, 20, 10), at(0, 0, -10.2, 40), BodyKind.FIXED,
                box(ARMOR, 24, 24, 2), at(-2, -2, 0, 0));
    }

    private static Scene bars() {
        return Small.into("bar into bar", box(PLATE, 3, 3, 12), at(0, 0, -12.2, 60), BodyKind.HULL,
                box(PLATE, 3, 3, 12), at(0.3, 0.4, 0, 0));
    }

    private static EngineRegion region(Scene scene, RegionConfig config) {
        EngineRegion region = new EngineRegion(config, scene.table(), scene.ground(), scene.outside());
        long id = 1;
        for (LabBody body : scene.bodies()) {
            Small.add(region, new BodyId(id++), body.kind(), body.hull(), body.motion());
        }
        return region;
    }

    // At most so many blocks in one step

    @Test
    void aStepTakesOffOnlySoManyBlocksOfOneCrash() {
        CrashRun free = Small.clean(slab().with(cells(100_000)));
        assertEquals(400, Collections.max(free.report().lostByStep()), "the whole layer goes at once");
        CrashRun run = Small.clean(slab().with(cells(100)));
        assertEquals(100, Collections.max(run.report().lostByStep()));
        assertEquals(free.report().blocksLost(), run.report().blocksLost());
        assertEquals(free.end().body(ONE).motion().velocity().z(), run.end().body(ONE).motion().velocity().z(), 0.1);
    }

    @Test
    void anOverfullAttemptAlsoSpendsItsContactsBeforeTheCarefulRetry() {
        Scene ram = Small.into("four plates abreast", box(PLATE, 2, 2, 3), at(0, 0, -3.1, 100), BodyKind.FIXED,
                box(ARMOR, 6, 6, 2), at(-1, -1, 0, 0));
        EngineRegion region = region(ram, limits(1, 500, NO_LIMIT, NO_LIMIT_ON_BLOCKS));
        GroupTick tick = region.tick(StepInput.NONE).work().get(0);
        // The first solve visits 144 contacts before it runs out of room. The careful solve
        // visits another 484 and changes four cells. The first attempt publishes no writes.
        assertEquals(144 + 484 + 4, tick.solverWork());
        assertEquals(1, tick.steps());
        assertEquals(4, tick.worldBlocks());
    }

    @Test
    void theLastOnesInCellOrderWaitAndMeanwhileNoTimeGoesBy() {
        RegionConfig like = cells(100);
        // One step a tick, so that the time of each step can be read.
        EngineRegion region = region(slab(), new RegionConfig(1, 1, like.forceFrameSteps(), 100, NO_LIMIT, NO_LIMIT,
                NO_LIMIT_ON_BLOCKS, like.patchesPerGroup()));
        List<List<BlockCell>> lost = new ArrayList<>();
        List<BodyMotion> poses = new ArrayList<>();
        double seconds = 0.0;
        for (int ticks = 0; ticks < 40 && lost.size() < 4; ticks++) {
            TickResult tick = region.tick(StepInput.NONE);
            if (lost.size() < 3) {
                seconds += tick.work().stream().mapToDouble(GroupTick::seconds).sum();
            }
            for (StepResult step : tick.steps()) {
                List<BlockCell> now = step.changes().stream().filter(change -> change instanceof Change.CellLost)
                        .map(change -> ((Change.CellLost) change).cell()).toList();
                if (!now.isEmpty()) {
                    lost.add(now);
                    poses.add(step.view().body(ONE).motion());
                }
            }
        }
        for (int hundred = 0; hundred < 4; hundred++) {
            List<BlockCell> now = lost.get(hundred);
            assertEquals(100, now.size());
            for (int at = 0; at < 100; at++) {
                assertEquals(new BlockCell(at % 20, 5 * hundred + at / 20, 9), now.get(at));
            }
        }
        assertEquals(poses.get(0).pivot(), poses.get(1).pivot());
        assertEquals(poses.get(0).pivot(), poses.get(2).pivot());
        // 9.75 plates were left of ten after not quite 1.2 blocks at 40 to 33 m/s.
        assertEquals(1.2 / 37, seconds, 0.01);
    }

    /** Ground waits as well, and she comes to rest as deep as without a limit. */
    /** Between two hulls that close at 200 m/s a small wreck may lose its last block to make room. */
    @ParameterizedTest
    @ValueSource(ints = {2, 20})
    void aSmallWreckMayBeUsedUpInACrashThatWaits(int cells) {
        for (int place = 0; place < 60; place++) {
            EngineRegion region = new EngineRegion(cells(cells), Small.TABLE, GroundSource.space(), List.of());
            Small.add(region, ONE, BodyKind.HULL, box(PLATE, 5, 5, 4), at(0, 0, -4.05, 100));
            Small.add(region, TWO, BodyKind.HULL, box(PLATE, 5, 5, 4), at(0, 0, 2.1, -100));
            Small.add(region, THREE, BodyKind.WRECK, box(PLATE, 1, 1, 1 + place % 3),
                    at(2 + 0.09 * (place % 11), 2 + 0.13 * (place % 7), 0.5, 0));
            for (StepResult step : assertDoesNotThrow(() -> Small.run(region, StepInput.NONE, 60), "place " + place)) {
                for (ContactGroup group : step.groups()) {
                    // 1,000 MJ are at stake.
                    assertEquals(0.0, group.ledger().energyResidual(), 0.1e6, "place " + place);
                    assertEquals(0.0, group.ledger().momentumResidual().length(), 1.0, "place " + place);
                }
            }
            // The wrecks of one block are used up, all 20 of them, and the longer ones are not.
            assertEquals(place % 3 != 0, region.view().bodies().containsKey(THREE), "place " + place);
        }
    }

    @Test
    void groundThatHasToGoWaitsToo() {
        LabGround soil = LabGround.soil(Small.TABLE);
        WorldVector down = new WorldVector(0, -1, 0);
        Scene scene = new Scene("slab flat into soil", Small.TABLE, RegionConfig.STANDARD, List.of(new LabBody("slab",
                BodyKind.HULL, box(ARMOR, 20, 5, 20), new BodyMotion(new WorldPoint(0.3, soil.top() + 0.1, 0.4),
                Rotation.IDENTITY, down.scaled(30), WorldVector.ZERO), List.of())),
                List.of(new Meeting("slab", Optional.empty(), down)), soil, soil.top(), List.of(), 300);
        CrashRun free = Small.clean(scene.with(cells(100_000)));
        assertTrue(free.report().groundLost() > 800, () -> free.report().toString());
        CrashRun run = Small.clean(scene.with(cells(90)));
        assertEquals(90, Collections.max(run.report().lostByStep()));
        assertEquals(free.report().groundLost(), run.report().groundLost(), 0.05 * free.report().groundLost());
        assertEquals(free.end().body(ONE).motion().pivot().y(), run.end().body(ONE).motion().pivot().y(), 0.2);
    }

    // The share of a crash in the work of a tick

    @Test
    void aCrashOverItsShareRunsSlowerAndSkipsNothing() {
        CrashRun free = Small.fault(CrashLab.run(bars().with(work(NO_LIMIT))));
        long most = free.ticks().stream().flatMap(List::stream).mapToLong(GroupTick::solverWork).max().orElse(0);
        assertTrue(most > 50, "the crash counted " + most + " of work in its busiest tick");
        assertEquals(1.0, free.slowMotion(), 0.05);
        CrashRun slow = Small.fault(CrashLab.run(bars().with(work(most / 10))));
        assertEquals(Optional.empty(), free.story().differsFrom(slow.story()));
        assertTrue(slow.slowMotion() > 1.5, () -> "slowed " + slow.slowMotion());
        Map<Object, long[]> groups = new HashMap<>();
        for (List<GroupTick> tick : slow.ticks()) {
            for (GroupTick group : tick) {
                long[] sums = groups.computeIfAbsent(group.group(), id -> new long[2]);
                assertTrue(group.steps() == 0 || sums[0] <= sums[1] + most / 10, () -> group + " had nothing left");
                sums[0] += group.solverWork();
                sums[1] += most / 10;
            }
        }
    }

    /** What the whole region may do is shared by the crashes that go on, and never by who came first. */
    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void oneUnitOfRegionalWorkCannotBeGrantedToTwoCrashes(int steps) {
        var limits = new RegionConfig(1, steps, 15, 2000, 10, 1, 100, 24);
        var region = new EngineRegion(limits, Small.TABLE, LabGround.soil(Small.TABLE), List.of(Gravity.DOWN));
        var plate = box(PLATE, 1, 1, 1);
        Small.add(region, ONE, BodyKind.HULL, plate, at(0, 0, 0, 0));
        Small.add(region, TWO, BodyKind.HULL, plate, at(16, 0, 0, 0));
        for (int tick = 1; tick <= 10; tick++) {
            var result = region.tick(StepInput.NONE);
            assertEquals(1, result.work().stream().mapToLong(GroupTick::solverWork).sum(), "tick " + tick);
        }
        assertEquals(5, region.view().body(ONE).finishedSteps());
        assertEquals(5, region.view().body(TWO).finishedSteps());
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void aMissingGroundColumnCannotKeepTheOnlyWorkUnitForever(int steps) {
        var limits = new RegionConfig(1, steps, 15, 2000, 10, 1, 100, 24);
        for (BodyId ready : List.of(ONE, TWO)) {
            var waiting = ready.equals(ONE) ? TWO : ONE;
            var ground = new LateGround(LabGround.soil(Small.TABLE), z -> z == 0);
            var region = new EngineRegion(limits, Small.TABLE, ground, List.of(Gravity.DOWN));
            for (BodyId id : List.of(ONE, TWO)) {
                if (id.equals(waiting)) {
                    Small.add(region, id, BodyKind.HULL, box(PLATE, 1, 1, 2), at(0, 0, 0, 0));
                } else {
                    Small.add(region, id, BodyKind.HULL, box(PLATE, 1, 1, 1), at(16, 0, 16, 0));
                }
            }
            for (int tick = 1; tick <= 20; tick++) {
                var result = region.tick(StepInput.NONE);
                assertTrue(result.work().stream().mapToLong(GroupTick::solverWork).sum() <= 1);
                assertEquals(0, region.view().body(waiting).finishedSteps());
                assertTrue(region.view().body(ready).finishedSteps() >= tick / 2, "ready " + ready + ", tick " + tick);
            }
            ground.comes();
            for (int tick = 0; tick < 4; tick++) {
                region.tick(StepInput.NONE);
            }
            assertTrue(region.view().body(waiting).finishedSteps() > 0);
        }
    }

    @Test
    void aWaitingShipKeepsHerTurnWhenTheRegionIsReloaded() {
        var limits = new RegionConfig(1, 1, 15, 2000, 10, 1, 100, 24);
        var ground = new LateGround(LabGround.soil(Small.TABLE), z -> z == 0);
        var region = new EngineRegion(limits, Small.TABLE, ground, List.of(Gravity.DOWN));
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 1, 1, 2), at(0, 0, 0, 0));
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 1, 1, 1), at(16, 0, 16, 0));
        region.tick(StepInput.NONE);
        assertEquals(HeldReason.GROUND_UNKNOWN, region.view().body(ONE).held());
        assertEquals(HeldReason.WORK_LIMIT, region.view().body(TWO).held());
        var copy = new EngineRegion(limits, Small.TABLE, ground, List.of(Gravity.DOWN));
        copy.add(region.start(ONE));
        copy.add(region.start(TWO));
        copy.recall(region.remember(ONE));
        copy.recall(region.remember(TWO));
        copy.tick(StepInput.NONE);
        assertEquals(1, copy.view().body(TWO).finishedSteps());
        assertEquals(0, copy.view().body(ONE).finishedSteps());
    }

    @Test
    void crashesShareTheWorkOfTheRegion() {
        CrashRun alone = Small.fault(CrashLab.run(bars().with(limits(2_000, NO_LIMIT, 300, NO_LIMIT_ON_BLOCKS))));
        CrashRun among = Small.fault(CrashLab.run(Scene.together("four at once", Collections.nCopies(4, bars()))
                .with(limits(2_000, NO_LIMIT, 300, NO_LIMIT_ON_BLOCKS))));
        assertTrue(among.slowMotion() > 2 * alone.slowMotion(),
                () -> alone.slowMotion() + " alone and " + among.slowMotion() + " among four");
        sameSteps(alone, among, 4);
    }

    private static void sameSteps(CrashRun alone, CrashRun among, int count) {
        for (int crash = 0; crash < count; crash++) {
            for (String name : List.of("rammer", "target")) {
                List<String> one = alone.story().bodies().get(name);
                List<String> other = among.story().bodies().get(crash + ":" + name);
                int both = Math.min(one.size(), other.size());
                assertTrue(both > 30, () -> name + " took only " + both + " steps");
                if (crash == 0) {
                    assertEquals(one.subList(0, both), other.subList(0, both));
                }
            }
        }
    }

    // World blocks

    /** Nobody may begin a step before the blocks of her last one are written, and one may be written in a tick. */
    @Test
    void worldBlocksAreSharedAndNobodyWaitsForEver() {
        RegionConfig one = limits(2_000, NO_LIMIT, NO_LIMIT, 1);
        CrashRun alone = Small.fault(CrashLab.run(bars().with(one)));
        CrashRun among = Small.fault(CrashLab.run(Scene.together("five at once", Collections.nCopies(5, bars()))
                .with(one)));
        sameSteps(alone, among, 5);
        assertEquals(Optional.empty(), Small.fault(CrashLab.run(bars().with(cells(2_000)))).story()
                .differsFrom(alone.story()));
        assertTrue(alone.slowMotion() > 1.2, () -> "slowed " + alone.slowMotion());
        Map<BodyId, Integer> last = new HashMap<>();
        long written = 0;
        long blocks = 0;
        for (int tick = 0; tick < among.ticks().size(); tick++) {
            for (GroupTick group : among.ticks().get(tick)) {
                if (group.steps() > 0) {
                    written += last.getOrDefault(group.group(), 0);
                    last.put(group.group(), group.worldBlocks());
                    blocks += group.worldBlocks();
                }
            }
            assertTrue(written <= tick + 1, "in " + (tick + 1) + " ticks " + written + " blocks were written");
        }
        assertTrue(blocks > 100, "only " + blocks + " blocks changed");
    }

    // Others

    @Test
    void aBodyThatOnlyFliesIsNotHeld() {
        EngineRegion region = region(bars(), work(1));
        Small.add(region, THREE, BodyKind.HULL, box(PLATE, 2, 2, 2), at(50, 0, 0, 30));
        long waited = 0;
        for (int tick = 1; tick <= 40; tick++) {
            long before = region.view().body(ONE).finishedSteps();
            region.tick(StepInput.NONE);
            BodyView ram = region.view().body(ONE);
            BodyView flyer = region.view().body(THREE);
            assertEquals(3L * tick, flyer.finishedSteps());
            assertEquals(HeldReason.NONE, flyer.held());
            assertEquals(ram.held(), region.view().body(TWO).held());
            if (ram.finishedSteps() == before) {
                waited++;
                assertEquals(HeldReason.WORK_LIMIT, ram.held());
            }
        }
        assertEquals(60.0, region.view().body(THREE).motion().pivot().z(), 1e-9);
        assertTrue(waited > 10, "the crash waited only in " + waited + " ticks");
    }

    @Test
    void whenEverybodyWaitsThereIsNoStep() {
        EngineRegion region = region(bars(), work(1));
        long steps = 0;
        int empty = 0;
        for (int tick = 0; tick < 40; tick++) {
            TickResult result = region.tick(StepInput.NONE);
            for (StepResult step : result.steps()) {
                assertEquals(++steps, step.step());
            }
            if (result.steps().isEmpty()) {
                empty++;
                assertEquals(List.of(new GroupTick(ONE, 0, 0, result.work().get(0).worldBlocks(), 0.0)),
                        result.work());
            }
        }
        assertTrue(empty > 10, "only " + empty + " ticks went by without a step");
    }

    /** A third ship comes while two of them wait. She does not go through them, and she waits with them. */
    @Test
    void whoMeetsACrashThatWaitsWaitsWithIt() {
        LabHull bar = box(PLATE, 3, 3, 12);
        Scene scene = Scene.inSpace("a third one comes", Small.TABLE, List.of(
                LabBody.ship("first", bar, at(0, 0, -12.2, 60)), LabBody.ship("second", bar, at(0, 0, 0, 0)),
                LabBody.ship("third", bar, at(0, 0, 20, -60))), List.of(
                new Meeting("first", Optional.of("second"), AHEAD),
                new Meeting("third", Optional.of("second"), AHEAD.scaled(-1))), 600);
        Small.clean(scene.with(work(NO_LIMIT)));
        CrashRun run = Small.clean(scene.with(work(20)));
        assertTrue(run.slowMotion() > 2, () -> "slowed " + run.slowMotion());
    }

    /** One push of 1 MN s, and 2 MN for the 15 steps a force frame lasts, however long the crash has to wait. */
    @Test
    void enginesPushInHerOwnTime() {
        EngineRegion region = region(bars(), work(20));
        WorldVector ahead = new WorldVector(0, 0, 1);
        StepInput input = StepInput.of(new ForceFrame(ONE, 1, ahead.scaled(2e6), WorldVector.ZERO,
                ahead.scaled(1e6), WorldVector.ZERO));
        double before = momentum(region);
        double away = 0.0;
        for (int tick = 0; tick < 400; tick++) {
            for (StepResult step : region.tick(input).steps()) {
                for (ContactGroup group : step.groups()) {
                    away += group.ledger().momentumAway().z();
                }
            }
        }
        assertTrue(region.view().body(ONE).finishedSteps() < 600, "nobody had to wait");
        assertEquals(before + 1e6 + 15.0 / 60.0 * 2e6, momentum(region) + away, 10.0);
    }

    private static double momentum(EngineRegion region) {
        double sum = 0.0;
        for (BodyView body : region.view().bodies().values()) {
            sum += body.motion().velocity().z() * body.mass().kilograms();
        }
        return sum;
    }

    /** The limits belong to the region, not to the program. */
    @Test
    void twoRegionsWithDifferentLimitsDoWhatEachDoesAlone() {
        List<RegionConfig> configs = List.of(work(20), limits(5, NO_LIMIT, NO_LIMIT, 4));
        List<List<TickResult>> alone = new ArrayList<>();
        for (RegionConfig config : configs) {
            EngineRegion region = region(bars(), config);
            List<TickResult> ticks = new ArrayList<>();
            for (int tick = 0; tick < 100; tick++) {
                ticks.add(region.tick(StepInput.NONE));
            }
            alone.add(ticks);
        }
        EngineRegion one = region(bars(), configs.get(0));
        EngineRegion other = region(bars(), configs.get(1));
        for (int tick = 0; tick < 100; tick++) {
            assertEquals(alone.get(0).get(tick), one.tick(StepInput.NONE));
            assertEquals(alone.get(1).get(tick), other.tick(StepInput.NONE));
        }
        assertTrue(!alone.get(0).equals(alone.get(1)), "the two limits made no difference");
    }
}
