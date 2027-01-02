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
import java.util.function.Consumer;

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
        return run(scene, script, stopWhenOver, step -> { });
    }

    /**
     * Runs the same simulation, delivering each complete result in order on the calling thread. The caller
     * can compare results from several worker counts without keeping every lot in memory.
     *
     * @param scene the bodies, materials and limits
     * @param script the input for the next tick
     * @param stopWhenOver whether to stop when contacts are quiet
     * @param finished called exactly once for each result included in the recording
     * @return the judged run
     */
    public static CrashRun run(Scene scene, Script script, boolean stopWhenOver, Consumer<StepResult> finished) {
        Objects.requireNonNull(finished, "finished");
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
                finished.accept(result);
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
        var different = one.story().differsFrom(other.story());
        if (different.isPresent()) {
            return one.with(different.orElseThrow());
        }
        CrashReport a = one.report();
        CrashReport b = other.report();
        // Swapping reverses meeting names and signs, even when the impact is identical.
        // A passing forward run must still fail for any refusal in reverse.
        if (!a.faults().stream().map(Fault::kind).toList().equals(b.faults().stream().map(Fault::kind).toList())
                || a.steps() != b.steps() || a.marked() != b.marked() || a.groundLost() != b.groundLost()
                || !a.lost().equals(b.lost()) || !a.lostByStep().equals(b.lostByStep())
                || a.meetings().size() != b.meetings().size()) {
            return one.with(new Fault(Fault.Kind.ORDER, b.steps(), "different result in reverse order: " + b.text()));
        }
        for (int i = 0; i < a.meetings().size(); i++) {
            MeetingReport forward = a.meetings().get(i);
            MeetingReport reverse = b.meetings().get(i);
            if (!forward.meeting().swapped().equals(reverse.meeting()) || forward.touchedAt() != reverse.touchedAt()) {
                return one.with(new Fault(Fault.Kind.ORDER, b.steps(), "different first touch: " + reverse));
            }
        }
        return one;
    }
}
