package dev.voidcraft.bootstrap.crashlab;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.RegionView;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.lab.Approach;
import dev.voidcraft.engine.lab.CrashJudge;
import dev.voidcraft.engine.lab.CrashLab;
import dev.voidcraft.engine.lab.Fault;
import org.junit.jupiter.api.Test;

/** On breaking off, a piece takes the hooks of its own faces with it, even before their next pull. */
class SplitContactTest {

    @Test
    void theSameMotionWithoutTheInheritedHooksIsStillABounce() {
        var scene = Approach.seeded(Crashes.ship("halcyon"), Crashes.ship("shuttle"), 60, 98, Crashes.TODAY);
        var free = new CrashJudge(scene);
        CrashLab.run(scene, CrashLab.Script.NONE, true, result -> {
            if (result.changes().stream().anyMatch(Change.Split.class::isInstance)) {
                RegionView view = new RegionView(result.step(), result.view().bodies());
                free.step(new StepResult(view, result.changes(), result.groups(), result.faces()));
            } else {
                free.step(result);
            }
        });
        var report = free.finish();
        assertTrue(report.faults().stream().anyMatch(f -> f.kind() == Fault.Kind.BOUNCED), report::text);
        assertTrue(report.meeting().separationSpeed() > 3, report::text);
    }

    @Test
    void aPieceStillHeldOnTheStepItBreaksOffKeepsTheSharedTurn() {
        var scene = Approach.seeded(Crashes.ship("halcyon"), Crashes.ship("shuttle"), 60, 98, Crashes.TODAY);
        var report = CrashLab.run(scene).report();
        assertTrue(report.meeting().centresApart() > 3, report::text);
        assertTrue(report.meeting().separationSpeed() <= 3, report::text);
        assertTrue(report.faults().isEmpty(), report::text);
    }
}
