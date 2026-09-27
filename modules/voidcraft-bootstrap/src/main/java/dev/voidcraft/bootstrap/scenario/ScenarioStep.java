package dev.voidcraft.bootstrap.scenario;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * One step of a scenario script: something to do, then a condition to wait for, with a watchdog.
 *
 * <p>A step never blocks. It is entered once, then polled once per tick until it answers something
 * other than {@link StepOutcome#CONTINUE}, and a step still waiting after {@link #timeoutTicks()}
 * fails the run with its own {@link #diagnose} line — which is what turns "the scenario hung" into
 * "the Resolute's gunner held no contact on the Raider after 600 ticks; the array was served 0 W".
 *
 * <p>The waits are on authoritative state, not on time. A step that says "wait until the lock is
 * LOCKED" reads the lock registry; it does not assume the lock after a delay. The few fixed delays
 * a script has — holding Forward long enough to see the ship move — say so in their description.
 *
 * @param label a short unique name, used by {@link StepOutcome#goTo} and in status
 * @param description what the step is waiting for, in words a watcher understands
 * @param phase the lifecycle bucket the step belongs to: setup or the engagement
 * @param timeoutTicks how long the step may wait before the run fails
 * @param enter run once when the step starts
 * @param poll run every tick while the step waits
 * @param diagnose what to report when the watchdog fires
 * @param staging whether the step builds the stage — surveying, laying pads, assembling and fitting
 *     ships — whose one-off world work is measured apart from the engagement's per-tick cost
 * @param gate whether this is the step a staged scenario waits at for the player to say start
 *     ({@link #gate}): it has no watchdog, and the run reports {@link ScenarioLifecycle#STAGED}
 *     while it waits
 */
public record ScenarioStep(
        String label,
        String description,
        ScenarioLifecycle phase,
        int timeoutTicks,
        Consumer<ScenarioRun> enter,
        Function<ScenarioRun, StepOutcome> poll,
        Function<ScenarioRun, String> diagnose,
        boolean staging,
        boolean gate) {

    /** The longest any single step may wait: five minutes of server time. */
    public static final int MAX_TIMEOUT_TICKS = 6_000;

    public ScenarioStep {
        Objects.requireNonNull(label, "label");
        Objects.requireNonNull(description, "description");
        Objects.requireNonNull(phase, "phase");
        Objects.requireNonNull(enter, "enter");
        Objects.requireNonNull(poll, "poll");
        Objects.requireNonNull(diagnose, "diagnose");
        if (label.isBlank()) {
            throw new IllegalArgumentException("a step needs a label");
        }
        if (phase != ScenarioLifecycle.SETUP && phase != ScenarioLifecycle.RUNNING) {
            throw new IllegalArgumentException("a step belongs to SETUP or RUNNING, not " + phase);
        }
        if (timeoutTicks < 1 || timeoutTicks > MAX_TIMEOUT_TICKS) {
            throw new IllegalArgumentException("timeout must be 1.." + MAX_TIMEOUT_TICKS + " ticks, got "
                    + timeoutTicks);
        }
        if (gate && phase != ScenarioLifecycle.SETUP) {
            throw new IllegalArgumentException("a gate holds the engagement back, so it belongs to SETUP");
        }
    }

    /** A step that is not a gate. */
    public ScenarioStep(String label, String description, ScenarioLifecycle phase, int timeoutTicks,
            Consumer<ScenarioRun> enter, Function<ScenarioRun, StepOutcome> poll,
            Function<ScenarioRun, String> diagnose, boolean staging) {
        this(label, description, phase, timeoutTicks, enter, poll, diagnose, staging, false);
    }

    /**
     * The step a staged scenario waits at: the battlefield is built, powered and crewed, and nothing
     * happens until the player says start ({@link ScenarioRun#requestStart}). It has no watchdog —
     * a player looking round a staged ship for an hour is not a hung script — and the run reports
     * {@link ScenarioLifecycle#STAGED} for as long as it waits.
     *
     * @param label its label
     * @param description what it waits for
     * @param enter run once when the battlefield is ready, such as walking the player aboard
     * @return the step
     */
    public static ScenarioStep gate(String label, String description, Consumer<ScenarioRun> enter) {
        return new ScenarioStep(label, description, ScenarioLifecycle.SETUP, 1, enter,
                run -> run.startRequested() ? StepOutcome.DONE : StepOutcome.CONTINUE, run -> "", false, true);
    }

    /**
     * A step that does one thing and is done.
     *
     * @param phase setup or running
     * @param label its label
     * @param description what it does
     * @param action the thing; a {@link ScenarioException} fails the run with its message
     * @return the step
     */
    public static ScenarioStep act(
            ScenarioLifecycle phase, String label, String description, Consumer<ScenarioRun> action) {
        return new ScenarioStep(label, description, phase, 1, action, run -> StepOutcome.DONE, run -> "", false);
    }

    /**
     * A step that waits for a condition.
     *
     * @param phase setup or running
     * @param label its label
     * @param description what it waits for
     * @param timeoutTicks its watchdog
     * @param condition true when done
     * @param diagnose the watchdog's report
     * @return the step
     */
    public static ScenarioStep await(
            ScenarioLifecycle phase,
            String label,
            String description,
            int timeoutTicks,
            Predicate<ScenarioRun> condition,
            Function<ScenarioRun, String> diagnose) {
        return new ScenarioStep(label, description, phase, timeoutTicks, run -> { },
                run -> condition.test(run) ? StepOutcome.DONE : StepOutcome.CONTINUE, diagnose, false);
    }

    /**
     * A step that does something and then waits.
     *
     * @param phase setup or running
     * @param label its label
     * @param description what it does and waits for
     * @param timeoutTicks its watchdog
     * @param enter the thing done first
     * @param poll the wait
     * @param diagnose the watchdog's report
     * @return the step
     */
    public static ScenarioStep of(
            ScenarioLifecycle phase,
            String label,
            String description,
            int timeoutTicks,
            Consumer<ScenarioRun> enter,
            Function<ScenarioRun, StepOutcome> poll,
            Function<ScenarioRun, String> diagnose) {
        return new ScenarioStep(label, description, phase, timeoutTicks, enter, poll, diagnose, false);
    }

    /** @return this step, marked as building the stage */
    public ScenarioStep asStaging() {
        return new ScenarioStep(label, description, phase, timeoutTicks, enter, poll, diagnose, true, gate);
    }
}
