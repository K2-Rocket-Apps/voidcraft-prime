package dev.voidcraft.engine.contact;

import static dev.voidcraft.engine.contact.Small.ARMOR;
import static dev.voidcraft.engine.contact.Small.PLATE;
import static dev.voidcraft.engine.contact.Small.TABLE;
import static dev.voidcraft.engine.contact.Small.at;
import static dev.voidcraft.engine.contact.Small.box;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.RegionView;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.TickResult;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.ground.GroundState;
import dev.voidcraft.engine.lab.LabGround;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Crashes that have nothing to do with each other are solved on several threads, and that changes no result. */
class SeveralThreadsTest {

    /** Soil that remembers who asked, and that can fail at one of the next questions. */
    private static final class Soil implements GroundSource {

        private final GroundSource soil = LabGround.soil(TABLE);
        final Set<Thread> asked = ConcurrentHashMap.newKeySet();
        /** The question that fails, counted down; at 0 and below none does. */
        final AtomicLong fails = new AtomicLong();

        @Override
        public GroundState state(int x, int y, int z) {
            asked.add(Thread.currentThread());
            if (fails.get() > 0 && fails.decrementAndGet() == 0) {
                throw new IllegalStateException("no ground at " + x + ", " + y + ", " + z);
            }
            return soil.state(x, y, z);
        }

        @Override
        public int material(int x, int y, int z) {
            return soil.material(x, y, z);
        }
    }

    private static RegionConfig threads(int workers) {
        return RegionConfig.STANDARD.withWorkers(workers);
    }

    /** Six crashes far apart: three boxes of armor into soil, two rams that break, and one box that falls on two. */
    private static void addCrashes(EngineRegion region, long first, double height) {
        WorldVector down = new WorldVector(0, -30, 0);
        for (int at = 0; at < 3; at++) {
            Small.add(region, new BodyId(first + at), BodyKind.HULL, box(ARMOR, 3 + at, 3, 3),
                    at(100 * at + 0.3, height + 0.1, 0.4, 0).moving(down));
        }
        for (int at = 0; at < 2; at++) {
            Small.add(region, new BodyId(first + 3 + 2 * at), BodyKind.HULL, box(PLATE, 3, 3, 6),
                    at(100 * at, height + 60, 193.8, 50 + 10 * at));
            Small.add(region, new BodyId(first + 4 + 2 * at), BodyKind.HULL, box(PLATE, 3, 3, 6),
                    at(100 * at + 0.3, height + 60.4, 200, 0));
        }
        Small.add(region, new BodyId(first + 7), BodyKind.HULL, box(PLATE, 3, 3, 3),
                at(0, height + 100, 400, 0));
        Small.add(region, new BodyId(first + 8), BodyKind.HULL, box(PLATE, 3, 3, 3),
                at(3.05, height + 100, 400, 0));
        Small.add(region, new BodyId(first + 9), BodyKind.HULL, box(ARMOR, 5, 2, 2),
                at(0.7, height + 103.2, 400.5, 0).moving(down));
    }

    /** All a step tells, without the cells of the views. */
    private static List<Object> told(StepResult result) {
        List<Object> told = new ArrayList<>(List.of(result.step(), result.changes(), result.groups()));
        told.addAll(poses(result.view()));
        return told;
    }

    private static List<Object> poses(RegionView view) {
        List<Object> poses = new ArrayList<>();
        view.bodies().values().forEach(body -> poses.addAll(List.of(body.id(), body.motion(), body.activity(),
                body.finishedSteps(), body.outside(), body.fromContacts())));
        return poses;
    }

    @Test
    void crashesAreSolvedOnSeveralThreads() {
        Soil soil = new Soil();
        EngineRegion region = new EngineRegion(threads(4), TABLE, soil, List.of());
        addCrashes(region, 1, 0);
        region.step(StepInput.NONE);
        // Which thread takes which crash is chance, so give the others some steps to be quick enough.
        for (int step = 0; step < 2_000 && soil.asked.size() < 2; step++) {
            region.step(StepInput.NONE);
        }
        assertTrue(soil.asked.size() > 1, "only one thread ever asked for the ground");
        assertTrue(soil.asked.size() <= 4, soil.asked.size() + " threads asked for the ground");
        assertTrue(soil.asked.stream().allMatch(thread -> thread == Thread.currentThread() || thread.isDaemon()),
                "a thread that keeps the program alive");
    }

    @Test
    void oneWorkerIsTheCallerAlone() {
        Soil soil = new Soil();
        EngineRegion region = new EngineRegion(threads(1), TABLE, soil, List.of());
        addCrashes(region, 1, 0);
        Small.run(region, StepInput.NONE, 30);
        assertEquals(Set.of(Thread.currentThread()), soil.asked);
    }

    /** New crashes all the time, over ground that gets worse. */
    @Test
    void theSameBitsOnEveryNumberOfThreads() {
        List<List<List<Object>>> runs = new ArrayList<>();
        for (int workers : new int[] {1, 2, 4, 8}) {
            EngineRegion region = new EngineRegion(threads(workers), TABLE, new Soil(), List.of());
            List<List<Object>> run = new ArrayList<>();
            long changes = 0;
            for (int round = 0; round < 10; round++) {
                region.view().bodies().keySet().forEach(region::remove);
                addCrashes(region, 1 + 1_000L * round, 0);
                for (int tick = 0; tick < 10; tick++) {
                    for (StepResult step : region.tick(StepInput.NONE).steps()) {
                        run.add(told(step));
                        changes += step.changes().stream().filter(change -> change instanceof Change.CellLost
                                || change instanceof Change.GroundLost).count();
                    }
                }
            }
            assertTrue(changes > 1_000, "only " + changes + " blocks broke");
            runs.add(run);
        }
        for (int at = 1; at < runs.size(); at++) {
            assertEquals(runs.get(0).size(), runs.get(at).size());
            for (int step = 0; step < runs.get(0).size(); step++) {
                assertEquals(runs.get(0).get(step), runs.get(at).get(step), "step " + step + " of run " + at);
            }
        }
    }

    /** The ground fails somewhere in the middle of a step. Nothing of that step is kept, and it can be done again. */
    @ParameterizedTest
    @ValueSource(ints = {1, 4})
    void aStepThatFailsIsThrownAwayAndDoneAgain(int workers) {
        EngineRegion clean = new EngineRegion(threads(workers), TABLE, new Soil(), List.of());
        Soil soil = new Soil();
        EngineRegion region = new EngineRegion(threads(workers), TABLE, soil, List.of());
        addCrashes(clean, 1, 0);
        addCrashes(region, 1, 0);
        int failed = 0;
        for (int step = 0; step < 40; step++) {
            StepResult right = clean.step(StepInput.NONE);
            for (long question = 1; ; question = question * 3 / 2 + 1) {
                RegionView before = region.view();
                List<Object> poses = poses(before);
                soil.fails.set(question);
                StepResult result;
                try {
                    result = region.step(StepInput.NONE);
                } catch (IllegalStateException thrown) {
                    failed++;
                    assertTrue(thrown.getMessage().startsWith("no ground at"), thrown.getMessage());
                    assertSame(before, region.view());
                    assertEquals(poses, poses(region.view()));
                    continue;
                }
                assertEquals(told(right), told(result), "step " + step + " after some that failed");
                break;
            }
            soil.fails.set(0);
        }
        assertTrue(failed > 200, "only " + failed + " steps failed");
    }

    /** A tick hands out the steps it finished. The one that failed is the first of the next tick. */
    @Test
    void aTickKeepsTheStepsBeforeTheOneThatFailed() {
        EngineRegion clean = new EngineRegion(threads(1), TABLE, new Soil(), List.of());
        Soil soil = new Soil();
        EngineRegion region = new EngineRegion(threads(1), TABLE, soil, List.of());
        addCrashes(clean, 1, 0);
        addCrashes(region, 1, 0);
        List<List<Object>> right = new ArrayList<>();
        for (int tick = 0; tick < 20; tick++) {
            clean.tick(StepInput.NONE).steps().forEach(step -> right.add(told(step)));
        }
        List<List<Object>> run = new ArrayList<>();
        int shorter = 0;
        for (int tick = 0; run.size() < right.size() && tick < 200; tick++) {
            soil.fails.set(tick % 2 == 0 ? 2_000 + 700L * tick : 0);
            TickResult result;
            try {
                result = region.tick(StepInput.NONE);
            } catch (IllegalStateException first) {
                continue;
            }
            shorter += result.steps().size() < 3 ? 1 : 0;
            result.steps().forEach(step -> run.add(told(step)));
        }
        assertTrue(shorter > 0, "no tick was cut short");
        for (int step = 0; step < right.size(); step++) {
            assertEquals(right.get(step), run.get(step), "step " + step);
        }
    }

    @Test
    void theFailureOfTheFirstCrashIsTold() {
        Soil soil = new Soil();
        EngineRegion region = new EngineRegion(threads(4), TABLE, soil, List.of());
        addCrashes(region, 1, 0);
        soil.fails.set(1);
        assertThrows(IllegalStateException.class, () -> region.step(StepInput.NONE));
    }
}
