package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.RegionView;
import dev.voidcraft.engine.TickResult;
import dev.voidcraft.engine.body.BodyView;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.record.CrashRecording;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * One finished run.
 *
 * @param recording every step of it
 * @param story     a short sum of every step that names bodies by their names and not by their numbers, so that two
 *                  runs with the bodies in another order can be compared
 * @param ticks     what each contact group used in each server tick
 * @param end       every body as the last step left it
 */
public record CrashRun(Scene scene, CrashReport report, CrashRecording recording, Story story,
        List<List<TickResult.GroupTick>> ticks, RegionView end) {

    public CrashRun {
        Objects.requireNonNull(scene, "scene");
        Objects.requireNonNull(report, "report");
        Objects.requireNonNull(recording, "recording");
        Objects.requireNonNull(story, "story");
        ticks = List.copyOf(ticks);
        Objects.requireNonNull(end, "end");
    }

    /** Ticks of server time for each tick of the slowest crash: 1 is real time, 10 is ten times slower. */
    public double slowMotion() {
        long steps = Math.max(1, Math.min(report.steps(), slowest(end)));
        return ticks.size() * (double) scene.config().stepsPerTick() / steps;
    }

    /** How many blocks each piece had that came off, the biggest first: wrecks that fly on, and debris. */
    public String pieces() {
        List<Integer> wrecks = new ArrayList<>();
        List<Integer> debris = new ArrayList<>();
        recording.steps().stream().flatMap(step -> step.changes().stream()).forEach(change -> {
            if (change instanceof Change.Split split) {
                wrecks.add(split.cells().count());
            } else if (change instanceof Change.Debris fallen) {
                debris.add(fallen.cells().count());
            }
        });
        wrecks.sort(Comparator.reverseOrder());
        debris.sort(Comparator.reverseOrder());
        return wrecks.size() + " wrecks " + wrecks + ", " + debris.size() + " times debris " + debris;
    }

    /** How many steps the body finished that had to wait the most. When nobody is left nobody waits. */
    static long slowest(RegionView view) {
        return view.bodies().values().stream().mapToLong(BodyView::finishedSteps).min()
                .orElse(Long.MAX_VALUE);
    }

    /** The same run with a fault more. */
    CrashRun with(Fault fault) {
        return new CrashRun(scene, report.with(fault), recording, story, ticks, end);
    }
}
