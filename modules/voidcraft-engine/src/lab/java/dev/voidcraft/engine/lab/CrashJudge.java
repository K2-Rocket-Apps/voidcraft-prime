package dev.voidcraft.engine.lab;

import dev.voidcraft.engine.StepResult;
import java.util.List;
import java.util.TreeMap;

/**
 * Watches a run and refuses what cannot be true. It gets only what any caller of the engine gets: the start, and after
 * every step the view and the list of changes.
 *
 * <p>So far it looks at nothing and accepts every run.
 */
public final class CrashJudge {

    /** The most two blocks may overlap after a step, beyond what is visibly crushed: a quarter of a block. */
    public static final double OVERLAP = 0.25;
    /** The most speed they may come apart with, as a share of the closing speed. */
    public static final double SEPARATION = 0.05;
    /** The most damage that may have slowed nobody, as a share. */
    public static final double UNPAID = 0.05;
    /** The most energy or momentum that may be missing, as a share of what is at stake. */
    public static final double RESIDUAL = 0.01;

    private final Scene scene;
    private long step;

    public CrashJudge(Scene scene) {
        this.scene = scene;
    }

    /** Whether going on can only show more of the same: one body went through another, or a number is gone. */
    public boolean hopeless() {
        return false;
    }

    /** Whether every pair that was to meet has met and none closes any more. */
    public boolean over() {
        return false;
    }

    /** Looks at one finished step. */
    public void step(StepResult result) {
        step = result.step();
    }

    /** What happened, step by step, by the names of the bodies. */
    public Story story() {
        return new Story(List.of(), new TreeMap<>());
    }

    /** Settles what can only be said at the end, and gives the report. */
    public CrashReport finish() {
        List<MeetingReport> meetings = scene.meetings().stream().map(meeting -> new MeetingReport(meeting, -1, 0, 0,
                0, 0, 0)).toList();
        return new CrashReport(scene.title(), scene.table().label(), step, meetings, new TreeMap<>(), List.of(), 0,
                0, 0, 0, 0, 0, 0, 0, 0, List.of());
    }
}
