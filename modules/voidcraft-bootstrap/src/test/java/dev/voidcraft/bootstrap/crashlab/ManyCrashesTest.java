package dev.voidcraft.bootstrap.crashlab;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.scenario.LabShips;
import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.TickResult;
import dev.voidcraft.engine.body.Activity;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.lab.Approach;
import dev.voidcraft.engine.lab.CrashLab;
import dev.voidcraft.engine.lab.CrashReport;
import dev.voidcraft.engine.lab.CrashRun;
import dev.voidcraft.engine.lab.LabBody;
import dev.voidcraft.engine.lab.LabFeet;
import dev.voidcraft.engine.lab.LabGround;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.Landing;
import dev.voidcraft.engine.lab.Meeting;
import dev.voidcraft.engine.lab.Scene;
import dev.voidcraft.engine.lab.Story;
import dev.voidcraft.engine.lab.Turn;
import dev.voidcraft.engine.rule.BreakRules;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * P2-8, P2-9 and P2-11: crashes with a limit on their work, the same crashes on more threads and at one steady speed,
 * and many ships at once.
 */
class ManyCrashesTest {

    private static final WorldVector AHEAD = new WorldVector(0, 0, 1);

    private static Scene pair(String one, String other, long seed) {
        return Approach.seeded(Crashes.ship(one), Crashes.ship(other), 60.0, seed, Crashes.TODAY);
    }

    // P2-8

    @Test
    void aCrashWithTooMuchWorkRunsSlowerAndSkipsNothing() {
        Scene scene = pair("halcyon", "endeavour3", 5);
        CrashRun free = CrashLab.run(scene.with(limits(Long.MAX_VALUE / 4, Integer.MAX_VALUE / 4)));
        Crashes.accepted(free);
        long most = free.ticks().stream().flatMap(List::stream).mapToLong(TickResult.GroupTick::solverWork).max()
                .orElseThrow(() -> new AssertionError("the crash counted no work"));
        CrashRun slow = CrashLab.run(scene.with(limits(Math.max(1, most / 10), Integer.MAX_VALUE / 4)));
        Crashes.accepted(slow);
        assertEquals(Optional.empty(), free.story().differsFrom(slow.story()));
        assertTrue(slow.slowMotion() > 1.5, () -> "a tenth of the work a tick, and slowed " + slow.slowMotion());
        keptToItsShare(slow);
        CrashRun fewWrites = CrashLab.run(scene.with(limits(Long.MAX_VALUE / 4, 10)));
        Crashes.accepted(fewWrites);
        assertEquals(Optional.empty(), free.story().differsFrom(fewWrites.story()));
        assertTrue(fewWrites.slowMotion() > 1.2, () -> "ten blocks a tick, and slowed " + fewWrites.slowMotion());
    }

    private static RegionConfig limits(long solverWork, int worldBlocks) {
        RegionConfig like = RegionConfig.STANDARD;
        return new RegionConfig(1, like.stepsPerTick(), like.forceFrameSteps(), like.cellsPerGroupStep(), solverWork,
                Long.MAX_VALUE / 4, worldBlocks, like.patchesPerGroup());
    }

    /** What a group used too much in one tick has to come off its next ticks, so the sum never runs ahead. */
    private static void keptToItsShare(CrashRun run) {
        RegionConfig config = run.scene().config();
        Map<Object, long[]> groups = new HashMap<>();
        for (List<TickResult.GroupTick> tick : run.ticks()) {
            for (TickResult.GroupTick group : tick) {
                long[] sums = groups.computeIfAbsent(group.group(), id -> new long[2]);
                // It may begin a step only while something of its share is left, and that step then finishes.
                assertTrue(group.steps() == 0 || sums[0] <= sums[1] + config.workPerGroupTick(),
                        () -> group + " began a step with nothing left");
                sums[0] += group.solverWork();
                sums[1] += config.workPerGroupTick();
            }
        }
    }

    @Test
    void aCrashIsTheSameAloneAndBesideElevenOthers() {
        beside(pair("halcyon", "endeavour3", 5), "halcyon", "endeavour3");
    }

    @Tag(Crashes.LONG)
    @Test
    void theWorstCoscoCrashIsTheSameAloneAndBesideElevenOthers() {
        LabHull cosco = Crashes.ship("cosco");
        beside(Approach.noseToNose(cosco, cosco, 100.0, Crashes.TODAY), "cosco", "cosco (2)");
    }

    private static void beside(Scene scene, String... names) {
        CrashRun alone = CrashLab.run(scene);
        Crashes.accepted(alone);
        List<Scene> all = new ArrayList<>(List.of(scene));
        for (int other = 1; other < 12; other++) {
            all.add(pair("shuttle", "halcyon", other));
        }
        CrashRun among = CrashLab.run(Scene.together(scene.title() + " beside eleven others", all));
        System.out.printf(Locale.ROOT, "%s: %.1f times slower alone, %.1f beside eleven others%n", scene.title(),
                alone.slowMotion(), among.slowMotion());
        for (String name : names) {
            List<String> one = alone.story().bodies().get(name);
            List<String> other = among.story().bodies().get("0:" + name);
            int both = Math.min(one.size(), other.size());
            assertTrue(both > 60, () -> "only " + both + " steps to compare");
            for (int step = 0; step < both; step++) {
                int at = step;
                assertEquals(one.get(step), other.get(step).replace("0:", ""), () -> name + " in her step " + at);
            }
        }
    }

    @Tag(Crashes.LONG)
    @Test
    void theWorstCoscoCrashKeepsToItsShare() {
        LabHull cosco = Crashes.ship("cosco");
        CrashRun run = CrashLab.run(Approach.noseToNose(cosco, cosco, 100.0, Crashes.TODAY));
        Crashes.accepted(run);
        System.out.printf(Locale.ROOT, "FOR THE OWNER: Cosco into Cosco at 100 m/s runs %.1f times slower%n",
                run.slowMotion());
        keptToItsShare(run);
    }

    // At most so many cells a step

    @ParameterizedTest
    @ValueSource(doubles = {2.0, 40.0})
    void aFlatBellyOnSoilTakesNoMoreCellsAStepThanItMay(double speed) {
        flatOnSoil("endeavour3", speed, 40);
    }

    /** One layer under a Cosco is many thousands of cells. */
    @Tag(Crashes.LONG)
    @ParameterizedTest
    @ValueSource(doubles = {2.0, 40.0})
    void aCoscoFlatOnSoilTakesNoMoreThanTwoThousandCellsAStep(double speed) {
        flatOnSoil("cosco", speed, 2_000);
    }

    private static void flatOnSoil(String name, double speed, int cells) {
        RegionConfig like = RegionConfig.STANDARD;
        Scene scene = Landing.one(name + " flat on soil at " + speed + " m/s", LabFeet.none(Crashes.ship(name)),
                Rotation.IDENTITY, speed, LabGround.soil(Crashes.TODAY), Crashes.TODAY, 240);
        CrashRun run = CrashLab.run(scene.with(new RegionConfig(like.workers(), like.stepsPerTick(),
                like.forceFrameSteps(), cells, like.workPerGroupTick(), like.workPerTick(), like.worldBlocksPerTick(),
                like.patchesPerGroup())), CrashLab.Script.NONE, false);
        System.out.print(run.report().text());
        long most = run.recording().steps().stream().mapToLong(step -> step.changes().stream().filter(change ->
                change instanceof Change.CellLost || change instanceof Change.GroundLost).count()).max().orElse(0);
        System.out.printf(Locale.ROOT, "%s: at most %d cells in one step, %.1f times slower%n", scene.title(), most,
                run.slowMotion());
        assertEquals("[]", run.report().faults().toString(), run.report()::text);
        assertTrue(run.report().meeting().touchedAt() >= 0, () -> "she never touched it\n" + run.report().text());
        assertTrue(most <= cells, () -> most + " cells came off in one step");
        // At 2 m/s a ship may be stopped before anything breaks. At 40 the limit has to be what holds her up.
        assertTrue(speed < 40 || most == cells, () -> "only " + most + " cells came off in one step");
    }

    // P2-9

    @ParameterizedTest
    @ValueSource(ints = {2, 4})
    void theSameBitsOnMoreThreads(int threads) {
        sameOnThreads(threads, 600).forEach(Crashes::accepted);
    }

    @Tag(Crashes.LONG)
    @ParameterizedTest
    @ValueSource(ints = {2, 4, 8})
    void theSameBitsOnMoreThreadsForTenThousandSteps(int threads) {
        sameOnThreads(threads, 10_000);
    }

    /** What the judge says of the same lots is a mark of its own and has nothing to do with threads. */
    @Tag(Crashes.LONG)
    @Test
    void theJudgeAcceptsEveryLotOfTheThreadTest() {
        List<Executable> lots = new ArrayList<>();
        int done = 0;
        for (long seed = 1; done < 10_000; seed++) {
            CrashRun run = CrashLab.run(lot(seed));
            lots.add(() -> Crashes.accepted(run));
            done += (int) run.report().steps();
        }
        assertAll(lots);
    }

    /** Four crashes at once. */
    private static Scene lot(long seed) {
        return Scene.together("lot " + seed, List.of(pair("shuttle", "halcyon", seed),
                pair("escape_pod", "tow_tug", seed), pair("survey_skiff", "capture_corvette", seed),
                pair("endeavour3", "fleet_corvette", seed)));
    }

    /** One lot after the other until there were enough steps. */
    private static List<CrashRun> sameOnThreads(int threads, int steps) {
        List<CrashRun> alone = new ArrayList<>();
        int done = 0;
        for (long seed = 1; done < steps; seed++) {
            Scene lot = lot(seed);
            var expected = new java.util.ArrayDeque<StepResult>();
            CrashRun one = CrashLab.run(lot.withWorkers(1), CrashLab.Script.NONE, true, expected::addLast);
            CrashRun more = CrashLab.run(lot.withWorkers(threads), CrashLab.Script.NONE, true, step -> {
                StepResult reference = expected.pollFirst();
                assertEquals(reference, step,
                        () -> lot.title() + ", step " + step.step() + ", " + threads + " workers");
            });
            assertTrue(expected.isEmpty(), lot.title());
            assertEquals(Optional.empty(), one.story().differsFrom(more.story()));
            assertEquals(one.ticks(), more.ticks(), lot.title());
            assertEquals(one.end(), more.end(), lot.title());
            assertEquals(one.report(), more.report(), lot.title());
            alone.add(one);
            done += (int) one.report().steps();
        }
        System.out.printf(Locale.ROOT, "%d lots, %d steps: the same bits on 1 and on %d threads%n", alone.size(), done,
                threads);
        return alone;
    }

    // At one steady speed

    @ParameterizedTest
    @CsvSource({"halcyon, endeavour3, 5", "endeavour3, fleet_corvette, 3"})
    void aCrashIsTheSameWhenAllOfItFliesAtOneSteadySpeed(String one, String other, long seed) {
        Scene scene = pair(one, other, seed);
        CrashReport still = accepted(CrashLab.run(scene));
        for (WorldVector speed : List.of(new WorldVector(24, -19.2, 25.6), new WorldVector(-120, 96, 128))) {
            CrashReport flying = accepted(CrashLab.run(scene.flying(speed)));
            System.out.printf(Locale.ROOT, "%s: %d blocks and %.3f MJ, standing still %d and %.3f: %.3f%%, %.3f%%%n",
                    flying.title(), flying.blocksLost(), flying.damage() / 1e6, still.blocksLost(),
                    still.damage() / 1e6, 100.0 * (flying.blocksLost() - still.blocksLost()) / still.blocksLost(),
                    100.0 * (flying.damage() - still.damage()) / still.damage());
            assertEquals(still.blocksLost(), flying.blocksLost(), Math.max(1.0, 0.01 * still.blocksLost()));
            assertEquals(still.damage(), flying.damage(), 0.01 * still.damage());
        }
    }

    private static CrashReport accepted(CrashRun run) {
        Crashes.accepted(run);
        return run.report();
    }

    // P2-11

    private static final List<String> PILE = List.of("endeavour", "halcyon", "tender", "endeavour5", "shuttle",
            "resolute", "survey_skiff", "endeavour3");

    @ParameterizedTest
    @ValueSource(ints = {3, 8})
    void smallShipsInOnePile(int count) {
        // The first lies still. The others come one behind the other, each a little to one side.
        Random random = new Random(1049);
        List<LabBody> ships = new ArrayList<>();
        List<Meeting> meetings = new ArrayList<>();
        double z = 0;
        for (int index = 0; index < count; index++) {
            LabHull ship = Crashes.ship(PILE.get(index));
            Rotation turn = Turn.about(0, 1, 0, 40 * random.nextDouble() - 20);
            WorldPoint middle = new WorldPoint(4 * random.nextDouble() - 2, 2 * random.nextDouble() - 1, 0);
            BodyMotion at = Approach.centredAt(ship, Crashes.TODAY, turn, middle);
            if (index > 0) {
                z -= Approach.reach(ship, Crashes.TODAY, turn, AHEAD) + 2;
                meetings.add(new Meeting(ship.name(), Optional.of(PILE.get(index - 1)), AHEAD));
            }
            ships.add(LabBody.ship(ship.name(), ship, new BodyMotion(new WorldPoint(at.pivot().x(), at.pivot().y(), z),
                    turn, AHEAD.scaled(index == 0 ? 0 : 60), WorldVector.ZERO)));
            z -= Approach.reach(ship, Crashes.TODAY, turn, AHEAD.scaled(-1));
        }
        Crashes.accepted(CrashLab.runBothWays(Scene.inSpace(count + " ships in one pile", Crashes.TODAY, ships,
                meetings, 600)));
    }

    @Test
    void twelveCrashesAtOnce() {
        List<Scene> scenes = new ArrayList<>();
        for (int seed = 1; seed <= 12; seed++) {
            scenes.add(pair("shuttle", "halcyon", seed));
        }
        Crashes.accepted(CrashLab.run(Scene.together("twelve crashes at once", scenes)));
    }

    @Test
    void fortyShipsFlyPastACrashAndDoNotNoticeIt() {
        LabHull shuttle = Crashes.ship("shuttle");
        Random random = new Random(40);
        List<LabBody> flying = new ArrayList<>();
        for (int index = 0; index < 40; index++) {
            WorldPoint at = new WorldPoint(200 + 20 * (index % 8), 20 * (index / 8), -100);
            WorldVector spin = new WorldVector(random.nextDouble(), random.nextDouble(), random.nextDouble());
            flying.add(LabBody.ship("shuttle " + index, shuttle, new BodyMotion(at, Turn.any(random),
                    AHEAD.scaled(80), spin)));
        }
        Scene crash = pair("halcyon", "endeavour3", 5);
        CrashRun with = CrashLab.run(crash.and(flying), CrashLab.Script.NONE, false);
        Crashes.accepted(with);
        Story without = CrashLab.run(Scene.inSpace("forty ships alone", Crashes.TODAY, flying, List.of(),
                crash.steps()), CrashLab.Script.NONE, false).story();
        for (LabBody ship : flying) {
            assertEquals(Optional.empty(), without.differsFrom(with.story(), ship.name()));
        }
    }

    @Tag(Crashes.LONG)
    @ParameterizedTest
    @ValueSource(strings = {"cosco", "tempest"})
    void coscoRamsACapitalShip(String other) {
        Crashes.accepted(CrashLab.run(Approach.noseToNose(Crashes.ship("cosco"), Crashes.ship(other), 60.0,
                Crashes.TODAY)));
    }

    /**
     * A Cosco goes through ten ships in a row. Then two hours go by with nobody near the wrecks. A wreck that is slower
     * than she is can still bump along her, and that wakes both for a moment. So the rams are over when everybody has
     * coasted for a minute.
     */
    @Tag(Crashes.LONG)
    @Test
    void twoHoursAfterTenCoscoRamsNobodyCostsAnything() {
        EngineRegion region = new EngineRegion(RegionConfig.STANDARD, Crashes.TODAY, GroundSource.space(), List.of());
        LabHull cosco = Crashes.ship("cosco");
        LabHull other = Crashes.ship("endeavour3");
        Rotation level = Rotation.IDENTITY;
        add(region, 1, cosco, Approach.centredAt(cosco, Crashes.TODAY, level, WorldPoint.ORIGIN).moving(
                AHEAD.scaled(60)));
        // Far enough for a second of flight before the first of them.
        double bow = 60 + Approach.reach(cosco, Crashes.TODAY, level, AHEAD);
        for (int index = 0; index < 10; index++) {
            bow += 40 + Approach.reach(other, Crashes.TODAY, level, AHEAD.scaled(-1));
            add(region, 2 + index, other, Approach.centredAt(other, Crashes.TODAY, level,
                    new WorldPoint(7 * (index % 3) - 7, 5 * (index % 2), bow)));
            bow += Approach.reach(other, Crashes.TODAY, level, AHEAD);
        }
        double before = median(region, 60, StepInput.NONE);
        Set<BodyId> hit = new HashSet<>();
        long calm = 0;
        long steps = 0;
        while (calm < 60 * RegionConfig.STEPS_PER_SECOND) {
            StepResult step = region.step(nobodyNear(region));
            step.groups().forEach(group -> hit.addAll(group.bodies()));
            calm = region.view().bodies().values().stream().allMatch(body -> body.activity() == Activity.COASTING)
                    ? calm + 1 : 0;
            steps++;
            assertTrue(steps < 60 * 60 * 30, () -> "after half an hour somebody does not coast yet: " + region.view());
        }
        assertTrue(hit.size() > 10, () -> "only " + hit.size() + " bodies touched anybody");
        int bodies = region.view().bodies().size();
        for (int step = 0; step < 2 * 60 * 60 * 60; step++) {
            StepResult result = region.step(nobodyNear(region));
            assertEquals(List.of(), result.groups());
            assertEquals(List.of(), result.changes());
        }
        assertTrue(region.view().bodies().values().stream().allMatch(body ->
                body.activity() == Activity.COASTING));
        System.out.printf(Locale.ROOT, "eleven ships cost %.1f us a step before they met. All coast %d steps later."
                + " After two hours %d bodies cost %.1f us a step%n", before, steps, bodies,
                median(region, 600, nobodyNear(region)));
    }

    private static void add(EngineRegion region, long id, LabHull ship, BodyMotion motion) {
        region.add(new BodyStart(new BodyId(id), BodyKind.HULL, ship.with(Crashes.TODAY), motion, List.of(),
                List.of()));
    }

    private static StepInput nobodyNear(EngineRegion region) {
        return new StepInput(List.of(), BreakRules.ALL_BREAK, List.of(), region.view().bodies().keySet(),
                new TreeMap<>());
    }

    /** Microseconds of the middle one of so many steps. */
    private static double median(EngineRegion region, int steps, StepInput input) {
        long[] nanos = new long[steps];
        for (int step = 0; step < steps; step++) {
            long from = System.nanoTime();
            region.step(input);
            nanos[step] = System.nanoTime() - from;
        }
        Arrays.sort(nanos);
        return nanos[steps / 2] / 1e3;
    }

    static Stream<String> names() {
        return LabShips.names().stream();
    }

    @Tag(Crashes.LONG)
    @ParameterizedTest
    @MethodSource("names")
    void everyShipIntoTheGroundAt200(String name) {
        LabHull ship = Crashes.ship(name);
        Rotation noseDown = Turn.about(1, 0, 0, 90);
        for (LabGround ground : List.of(LabGround.rock(Crashes.TODAY), LabGround.soil(Crashes.TODAY))) {
            Crashes.accepted(CrashLab.run(Landing.one(name + " nose first into " + ground + " at 200 m/s",
                    LabFeet.none(ship), noseDown, 200.0, ground, Crashes.TODAY, 1200)));
        }
    }
}
