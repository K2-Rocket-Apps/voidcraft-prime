package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One run of one scenario: its script, where it is in it, and what has happened.
 *
 * <p>Tick-driven and non-blocking. {@link #tick} is called once per server tick; it renews the
 * crews' seats, then enters and polls steps until one says {@link StepOutcome#CONTINUE}, a step
 * fails, or {@link #MAX_TRANSITIONS_PER_TICK} steps have finished this tick, whichever is first. A
 * step waiting past its watchdog fails the run with the step's own diagnosis. Nothing here sleeps
 * and nothing here waits on another thread.
 *
 * <p>A failed or completed run keeps its battlefield: the ships, pads and seats stay where they are
 * until the run is stopped, so a developer can inspect what happened with the rest of the suite.
 */
@CalledOn(ThreadRole.GAME)
public final class ScenarioRun {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft-scenario");

    /** How many steps may finish in one tick, so a script of instant steps cannot stall a tick. */
    static final int MAX_TRANSITIONS_PER_TICK = 16;

    /** A tick of the run's own work this long is logged with the steps it ran, so a stall can be named. */
    static final long SLOW_TICK_NANOS = 100_000_000L;

    /** How many beat lines are kept for status. */
    static final int MAX_BEATS = 256;

    private final ScenarioDefinition definition;
    private final ScenarioContext context;
    private final long startTick;
    private final ScenarioMetrics metrics = new ScenarioMetrics();
    private final List<String> beats = new ArrayList<>();
    private final List<java.util.function.Consumer<ScenarioRun>> monitors = new ArrayList<>();
    private final List<java.util.function.Consumer<ActuatorFrame>> actuatorObservers = new ArrayList<>();
    private List<ScenarioStep> steps = List.of();
    private ScenarioLifecycle lifecycle = ScenarioLifecycle.SETUP;
    private int index;
    private boolean entered;
    private long stepStartTick;
    private long lastTick;
    private String outcome = "";
    private String failure = "";
    private boolean startRequested;
    private final List<String> enteredThisTick = new ArrayList<>();

    public ScenarioRun(ScenarioDefinition definition, ScenarioContext context, long startTick) {
        this.definition = Objects.requireNonNull(definition, "definition");
        this.context = Objects.requireNonNull(context, "context");
        this.startTick = startTick;
        this.lastTick = startTick;
    }

    /** Asks the definition for this run's script and checks its shape. */
    public void begin() {
        List<ScenarioStep> script = List.copyOf(definition.script(this));
        boolean running = false;
        java.util.Set<String> labels = new java.util.HashSet<>();
        for (ScenarioStep step : script) {
            if (!labels.add(step.label())) {
                throw new IllegalStateException(definition.id() + " has two steps labelled " + step.label());
            }
            if (step.phase() == ScenarioLifecycle.RUNNING) {
                running = true;
            } else if (running) {
                throw new IllegalStateException(definition.id() + " has setup step " + step.label()
                        + " after the engagement began");
            }
        }
        if (script.isEmpty()) {
            throw new IllegalStateException(definition.id() + " has no steps");
        }
        steps = script;
    }

    public ScenarioDefinition definition() {
        return definition;
    }

    public ScenarioContext context() {
        return context;
    }

    public ScenarioLifecycle lifecycle() {
        return lifecycle;
    }

    /** @return the tick the run started on */
    public long startTick() {
        return startTick;
    }

    /** @return ticks since the run started, as of the last tick it saw */
    public long elapsedTicks() {
        return lastTick - startTick;
    }

    /** @return the step being waited on, while the run advances */
    public Optional<ScenarioStep> currentStep() {
        return lifecycle.advancing() && index < steps.size() ? Optional.of(steps.get(index)) : Optional.empty();
    }

    /** @return ticks the current step has waited */
    public long stepElapsedTicks() {
        return entered ? lastTick - stepStartTick : 0L;
    }

    /** @return the authoritative outcome once completed; empty before */
    public String outcome() {
        return outcome;
    }

    /** @return why the run failed or was cancelled; empty otherwise */
    public String failure() {
        return failure;
    }

    /** @return every beat announced, oldest first; bounded */
    public List<String> beats() {
        return List.copyOf(beats);
    }

    public ScenarioMetrics metrics() {
        return metrics;
    }

    /**
     * Announces a significant moment to the run's audience ({@link ScenarioContext#announce}), and records it.
     *
     * @param text the moment, in a watcher's words
     */
    public void beat(String text) {
        String line = "[" + definition.title() + "] " + text;
        beats.add(String.format(Locale.ROOT, "t+%.1fs %s", elapsedTicks() / 20.0, text));
        if (beats.size() > MAX_BEATS) {
            beats.remove(0);
        }
        context.announce(line);
    }

    /**
     * Puts words on the player's picture beside the chat (chasestage, 2026-12-30), for a view where chat cannot be
     * read.
     *
     * @param caption the words
     */
    public void caption(dev.voidcraft.contract.scenario.ScenarioCaption caption) {
        context.caption(caption);
    }

    /**
     * Records a beat in the run's own record and the server log, but not in the player's chat: for
     * news that comes and goes by the second, such as an alert raised and cleared, which the HUD's
     * alert panel already shows and which buried the view in chat (ADR-0094). {@code scenario status}
     * still lists it.
     *
     * @param text the beat
     */
    public void quietBeat(String text) {
        beats.add(String.format(Locale.ROOT, "t+%.1fs %s", elapsedTicks() / 20.0, text));
        if (beats.size() > MAX_BEATS) {
            beats.remove(0);
        }
        LOGGER.info("[{}] {}", definition.title(), text);
    }

    /**
     * Records a detail in the server log only.
     *
     * @param text the detail
     */
    public void note(String text) {
        LOGGER.info("[{}] {}", definition.title(), text);
    }

    /**
     * Adds something that watches committed state every tick the run advances, such as a narrator
     * that announces a shield collapsing whichever step is running. A monitor only reads and
     * announces; one that throws is logged and dropped rather than failing the run.
     *
     * @param monitor the monitor
     */
    public void monitor(java.util.function.Consumer<ScenarioRun> monitor) {
        monitors.add(Objects.requireNonNull(monitor, "monitor"));
    }

    /** Registers a game-thread observer called immediately before a P10 actuator frame is published. */
    public void beforeActuatorFrame(java.util.function.Consumer<ActuatorFrame> observer) {
        actuatorObservers.add(Objects.requireNonNull(observer, "observer"));
    }

    /** Gives the active scenario its frame before the physics bridge receives it. */
    public void observeActuatorFrame(ActuatorFrame frame) {
        if (lifecycle.advancing() || lifecycle.ended()) {
            for (var observer : List.copyOf(actuatorObservers)) {
                observer.accept(frame);
            }
        }
    }

    /**
     * Sets the authoritative outcome the run completes with.
     *
     * @param text what committed state shows
     */
    public void outcome(String text) {
        this.outcome = Objects.requireNonNull(text, "text");
    }

    /**
     * Advances the run by one server tick.
     *
     * @param tick the server tick
     */
    public void tick(long tick) {
        lastTick = tick;
        if (!lifecycle.advancing()) {
            // An ended run keeps its battlefield for inspection, seats and locks included, so its
            // crews stay seated until it is stopped.
            if (lifecycle.ended()) {
                context.crew().maintain(context.now());
            }
            return;
        }
        enteredThisTick.clear();
        long began = System.nanoTime();
        String stepAtStart = currentStep().map(ScenarioStep::label).orElse("-");
        boolean staging = currentStep().map(ScenarioStep::staging).orElse(false);
        try {
            context.crew().maintain(context.now());
            for (var monitor : List.copyOf(monitors)) {
                try {
                    monitor.accept(this);
                } catch (RuntimeException broken) {
                    LOGGER.error("[{}] a monitor threw and was dropped", definition.title(), broken);
                    monitors.remove(monitor);
                }
            }
            if (entered || !currentStep().map(definition::restsBefore).orElse(false)) {
                advance(tick);
            }
        } finally {
            long spent = System.nanoTime() - began;
            if (spent >= SLOW_TICK_NANOS) {
                LOGGER.info("[{}] slow tick: {} ms from step {} to {}", definition.title(),
                        String.format(Locale.ROOT, "%.1f", spent / 1e6), stepAtStart,
                        currentStep().map(ScenarioStep::label).orElse(lifecycle.name()));
            }
            if (staging || currentStep().map(ScenarioStep::staging).orElse(false)) {
                metrics.staging(spent);
            } else {
                metrics.controller(spent);
            }
            context.stage().lastServerTickNanos().ifPresent(metrics::server);
        }
    }

    private void advance(long tick) {
        if (lifecycle == ScenarioLifecycle.READY) {
            lifecycle = ScenarioLifecycle.RUNNING;
        }
        int transitions = 0;
        while (lifecycle.advancing() && index < steps.size() && transitions < MAX_TRANSITIONS_PER_TICK) {
            ScenarioStep step = steps.get(index);
            if (step.phase() == ScenarioLifecycle.RUNNING && lifecycle == ScenarioLifecycle.SETUP) {
                lifecycle = ScenarioLifecycle.READY;
                beat("Crews at stations. Phase: RUNNING");
                return;
            }
            if (!entered) {
                entered = true;
                enteredThisTick.add(step.label());
                stepStartTick = tick;
                note("step " + step.label() + ": " + step.description());
                try {
                    step.enter().accept(this);
                } catch (ScenarioException refused) {
                    fail(step, refused.getMessage());
                    return;
                } catch (RuntimeException broken) {
                    LOGGER.error("[{}] step {} threw", definition.title(), step.label(), broken);
                    fail(step, broken.getClass().getSimpleName() + ": " + broken.getMessage());
                    return;
                }
            }
            StepOutcome outcomeOfPoll;
            try {
                outcomeOfPoll = step.poll().apply(this);
            } catch (ScenarioException refused) {
                fail(step, refused.getMessage());
                return;
            } catch (RuntimeException broken) {
                LOGGER.error("[{}] step {} threw", definition.title(), step.label(), broken);
                fail(step, broken.getClass().getSimpleName() + ": " + broken.getMessage());
                return;
            }
            if (outcomeOfPoll instanceof StepOutcome.Progress) {
                // Moved forward: the watchdog measures time since the last progress, not since entry.
                stepStartTick = tick;
                return;
            }
            if (outcomeOfPoll instanceof StepOutcome.Continue) {
                if (step.gate()) {
                    if (lifecycle != ScenarioLifecycle.STAGED) {
                        lifecycle = ScenarioLifecycle.STAGED;
                        beat("STAGED: everything is built, powered and crewed, and nothing will fire until"
                                + " you start it");
                    }
                    return;
                }
                if (tick - stepStartTick >= step.timeoutTicks()) {
                    String diagnosis;
                    try {
                        diagnosis = step.diagnose().apply(this);
                    } catch (RuntimeException broken) {
                        diagnosis = "(the diagnosis itself threw " + broken + ")";
                    }
                    fail(step, "timed out after " + step.timeoutTicks() + " ticks waiting for "
                            + step.description() + (diagnosis.isEmpty() ? "" : "; " + diagnosis));
                }
                return;
            }
            if (outcomeOfPoll instanceof StepOutcome.Fail failed) {
                fail(step, failed.reason());
                return;
            }
            if (lifecycle == ScenarioLifecycle.STAGED) {
                // The player said start: back to setup, so the first engagement step takes the run
                // through READY to RUNNING exactly as an unstaged script does.
                lifecycle = ScenarioLifecycle.SETUP;
            }
            if (outcomeOfPoll instanceof StepOutcome.GoTo jump) {
                int target = indexOf(jump.label());
                if (target < 0) {
                    fail(step, "no step labelled " + jump.label());
                    return;
                }
                index = target;
            } else {
                index++;
            }
            entered = false;
            transitions++;
            if (step.staging() && definition.oneStagingStepPerTick()) {
                return;
            }
        }
        if (lifecycle.advancing() && index >= steps.size()) {
            lifecycle = ScenarioLifecycle.COMPLETED;
            beat("COMPLETED" + (outcome.isEmpty() ? "" : ": " + outcome));
            if (definition.keepsBattlefield()) {
                beat("The battlefield stays for inspection until the next scenario starts."
                        + " /voidcraftdev scenario stop removes it now.");
            }
        }
    }

    private int indexOf(String label) {
        for (int i = 0; i < steps.size(); i++) {
            if (steps.get(i).label().equals(label)) {
                return i;
            }
        }
        return -1;
    }

    private void fail(ScenarioStep step, String reason) {
        failWith("step " + step.label() + ": " + reason);
    }

    private void failWith(String reason) {
        lifecycle = ScenarioLifecycle.FAILED;
        failure = reason;
        LOGGER.warn("[{}] FAILED at {}", definition.title(), failure);
        beat("FAILED at " + failure);
        if (!context.ships().isEmpty() && definition.keepsBattlefield()) {
            beat("The battlefield stays for inspection until the next scenario starts."
                    + " /voidcraftdev scenario stop removes it now.");
        }
    }

    /**
     * Fails the run for something that went wrong outside any step.
     *
     * @param reason what
     */
    public void broke(String reason) {
        if (lifecycle.advancing()) {
            failWith(reason);
        }
    }

    /**
     * Stops advancing, whatever the run was doing.
     *
     * @param reason why
     */
    public void cancel(String reason) {
        if (lifecycle.advancing()) {
            lifecycle = ScenarioLifecycle.CANCELLED;
            failure = reason;
        }
    }

    /** @return whether the player has said start to a staged run */
    public boolean startRequested() {
        return startRequested;
    }

    /**
     * Says start to a run waiting at its gate. Only a {@link ScenarioLifecycle#STAGED} run takes it,
     * and only once: a second start, or a start before the battlefield is ready, changes nothing.
     *
     * @return whether this call started it
     */
    boolean requestStart() {
        if (lifecycle != ScenarioLifecycle.STAGED || startRequested) {
            return false;
        }
        startRequested = true;
        return true;
    }

    public void cleaningUp() {
        lifecycle = ScenarioLifecycle.CLEANUP;
    }

    public void cleaned() {
        lifecycle = ScenarioLifecycle.CLEANED;
    }

    /** @return the labels of the steps entered on the last tick the run advanced, in order */
    public List<String> enteredLastTick() {
        return List.copyOf(enteredThisTick);
    }

    /** @return the labels of every step, in order, for tests */
    List<String> labels() {
        return steps.stream().map(ScenarioStep::label).toList();
    }

    /** @return what each step says it does, in order */
    List<String> descriptions() {
        return steps.stream().map(ScenarioStep::description).toList();
    }
}
