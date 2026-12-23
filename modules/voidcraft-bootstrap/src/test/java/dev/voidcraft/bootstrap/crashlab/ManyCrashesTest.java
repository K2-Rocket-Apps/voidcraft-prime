package dev.voidcraft.bootstrap.crashlab;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.bootstrap.scenario.LabShips;
import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.TickResult;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.lab.Approach;
import dev.voidcraft.engine.lab.CrashLab;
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
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * P2-8, P2-9 and P2-11: crashes with a limit on their work, the same crashes on more threads, and many ships at once.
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

    // P2-9

    @ParameterizedTest
    @ValueSource(ints = {2, 4})
    void theSameBitsOnMoreThreads(int threads) {
        sameOnThreads(threads, 600);
    }

    @Tag(Crashes.LONG)
    @ParameterizedTest
    @ValueSource(ints = {2, 4, 8})
    void theSameBitsOnMoreThreadsForTenThousandSteps(int threads) {
        sameOnThreads(threads, 10_000);
    }

    /** Four crashes at a time, one lot after the other, until there were enough steps. */
    private static void sameOnThreads(int threads, int steps) {
        int done = 0;
        for (long seed = 1; done < steps; seed++) {
            Scene lot = Scene.together("lot " + seed, List.of(pair("shuttle", "halcyon", seed),
                    pair("escape_pod", "tow_tug", seed), pair("survey_skiff", "capture_corvette", seed),
                    pair("endeavour3", "fleet_corvette", seed)));
            CrashRun one = CrashLab.run(lot);
            Crashes.accepted(one);
            Story more = CrashLab.run(lot.withWorkers(threads)).story();
            assertEquals(Optional.empty(), one.story().differsFrom(more));
            done += (int) one.report().steps();
        }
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
