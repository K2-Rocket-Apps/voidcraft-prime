package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.RegionView;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.TickResult;
import dev.voidcraft.engine.body.BodyCells;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.record.CrashRecording;
import dev.voidcraft.engine.record.RecordedBody;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Runs a scene in a region of its own, records it and has it judged. */
public final class CrashLab {

    /** A crash is over when nothing has changed for this many steps and nobody closes any more. */
    private static final int QUIET = 30;
    /** How many steps longer it goes on for two that hang together and turn: ten seconds, or until they let go. */
    private static final int HANGING = 600;
    /** In slow motion a tick may take no step at all. After so many of them in a row a group is waiting for ever. */
    private static final int EMPTY_TICKS = 10_000;

    /** What a run does besides the crash itself: engines, phasers, ground that arrives late. */
    @FunctionalInterface
    public interface Script {

        /** Nothing. */
        Script NONE = (region, ids, step) -> StepInput.NONE;

        /**
         * Called between two steps.
         *
         * @param ids  the number of each body by its name
         * @param step the number of the step that comes next
         */
        StepInput before(EngineRegion region, Map<String, BodyId> ids, long step);
    }

    private CrashLab() {
    }

    /** Runs a scene until it is over. */
    public static CrashRun run(Scene scene) {
        return run(scene, Script.NONE, true);
    }

    /**
     * Runs a scene.
     *
     * @param stopWhenOver whether to stop once the crash is over. Without it the run takes all its steps, unless the
     *                     judge has seen something that no later step can put right
     */
    public static CrashRun run(Scene scene, Script script, boolean stopWhenOver) {
        Objects.requireNonNull(script, "script");
        EngineRegion region = new EngineRegion(scene.config(), scene.table(), scene.ground(), scene.outside());
        CrashRecording.Recorder recorder = new CrashRecording.Recorder(scene.title(), region);
        CrashJudge judge = new CrashJudge(scene);
        Map<String, BodyId> ids = new LinkedHashMap<>();
        Map<LabHull, BodyCells> known = new HashMap<>();
        long next = 1;
        for (LabBody body : scene.bodies()) {
            BodyCells cells = known.computeIfAbsent(body.hull(), hull -> hull.with(scene.table()));
            BodyStart start = new BodyStart(new BodyId(next++), body.kind(), cells, body.motion(), List.of(),
                    body.struts());
            region.add(start);
            recorder.body(new RecordedBody(body.name(), start));
            ids.put(body.name(), start.id());
        }
        List<List<TickResult.GroupTick>> ticks = new ArrayList<>();
        int quiet = 0;
        int empty = 0;
        long steps = 0;
        RegionView end = region.view();
        boolean over = CrashRun.slowest(end) >= scene.steps();
        while (!judge.hopeless() && !over) {
            TickResult tick = region.tick(script.before(region, ids, steps + 1));
            empty = tick.steps().isEmpty() ? empty + 1 : 0;
            if (empty > EMPTY_TICKS) {
                throw new IllegalStateException(empty + " ticks in a row took no step after step " + steps);
            }
            ticks.add(tick.work());
            // It ends with a step and not with a tick, or a slow run would not end where a fast one does.
            for (Iterator<StepResult> left = tick.steps().iterator(); left.hasNext() && !over;) {
                StepResult result = left.next();
                steps++;
                recorder.step(result);
                judge.step(result);
                end = result.view();
                quiet = judge.over() && result.changes().isEmpty() ? quiet + 1 : 0;
                over = stopWhenOver && quiet >= QUIET
                        || CrashRun.slowest(end) >= scene.steps() + (stopWhenOver && judge.hangs() ? HANGING : 0);
            }
        }
        return new CrashRun(scene, judge.finish(), recorder.finish(), judge.story(), ticks, end);
    }

    /**
     * Runs a scene and then the same scene with the bodies named in the other order. The second must tell the same
     * story; if it does not, the first report gets a fault of the kind {@link Fault.Kind#ORDER}.
     */
    public static CrashRun runBothWays(Scene scene) {
        CrashRun one = run(scene);
        CrashRun other = run(scene.swapped());
        return compare(one, other);
    }

    static CrashRun compare(CrashRun one, CrashRun other) {
        return one.story().differsFrom(other.story()).map(one::with).orElse(one);
    }
}
