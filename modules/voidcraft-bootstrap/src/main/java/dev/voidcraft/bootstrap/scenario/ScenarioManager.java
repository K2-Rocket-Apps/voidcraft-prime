package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.application.scenario.ScenarioStage;
import dev.voidcraft.application.scenario.ScenarioStageException;
import dev.voidcraft.model.station.CommandAcknowledgement;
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
 * Starts, advances, reports and stops developer scenarios: at most one at a time per server.
 *
 * <p>Composed by {@code VoidcraftBootstrap} only when {@code -Dvoidcraft.devCommands=true}, and
 * reached only through the permission-level-4 {@code /voidcraftdev scenario} commands. It is advanced
 * once per server tick in P3, after the station drain, so a script reads last tick's committed state
 * and its crews' presses are drained on the next tick, as a console's are.
 *
 * <p><b>One battlefield at a time.</b> A run that ends keeps its ships and seats for inspection;
 * starting another is refused until the first is stopped, so two scenarios never share a sky, a
 * claim or a crew. Stopping cancels the run if it is still advancing, stands its crews down, and
 * gives back everything it took from the world, newest first.
 */
@CalledOn(ThreadRole.GAME)
public final class ScenarioManager {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft-scenario");

    private final ScenarioRegistry registry;
    private final ScenarioSystems systems;
    private final ScenarioStage stage;
    private ScenarioRun active;
    private int runs;
    private List<String> lastCleanup = List.of();

    public ScenarioManager(ScenarioRegistry registry, ScenarioSystems systems, ScenarioStage stage) {
        this.registry = Objects.requireNonNull(registry, "registry");
        this.systems = Objects.requireNonNull(systems, "systems");
        this.stage = Objects.requireNonNull(stage, "stage");
    }

    /** @return one line per scenario this server offers */
    public List<String> list() {
        List<String> lines = new ArrayList<>();
        lines.add("scenarios (start one with /voidcraftdev scenario <name>):");
        for (ScenarioDefinition definition : registry.all()) {
            lines.add("  " + definition.id() + " - " + definition.summary());
        }
        return lines;
    }

    /** @return every scenario's command-line name */
    public List<String> names() {
        return registry.all().stream().map(ScenarioDefinition::id).toList();
    }

    /**
     * Starts a scenario.
     *
     * @param id its command-line name
     * @param request who asked, and from where
     * @return the lines to show them
     * @throws ScenarioException when the name is unknown or another run holds the battlefield
     */
    public List<String> start(String id, ScenarioStartRequest request) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(request, "request");
        ScenarioDefinition definition = registry.find(id).orElseThrow(() -> new ScenarioException(
                "no scenario called " + id + "; /voidcraftdev scenario list"));
        if (active != null) {
            throw new ScenarioException("scenario " + active.definition().id() + " is "
                    + active.lifecycle() + " and holds the battlefield; /voidcraftdev scenario stop first");
        }
        int size = definition.size().map(allowed -> allowed.resolve(definition.id(), request.size()))
                .orElseGet(() -> {
                    if (request.size().isPresent()) {
                        throw new ScenarioException(definition.id() + " takes no number after its name");
                    }
                    return 0;
                });
        runs++;
        ScenarioContext context = new ScenarioContext(
                runs, "scenario-" + runs + "-" + definition.id(), systems, stage, request, size);
        ScenarioRun run = new ScenarioRun(definition, context, systems.now().tick());
        run.begin();
        active = run;
        request.player().ifPresent(player -> stage.secureObserver(player).ifPresent(before ->
                context.resources().hold("observer game mode (" + before.gameMode() + ")", () -> {
                    if (!stage.restoreObserverGameMode(before)) {
                        throw new ScenarioStageException("the observer is offline; their game mode will be put"
                                + " back to " + before.gameMode() + " when they rejoin");
                    }
                })));
        LOGGER.info("starting scenario {} as run {} for {}", definition.id(), runs,
                request.player().map(Object::toString).orElse("the console"));
        List<String> lines = new ArrayList<>();
        lines.add("Starting scenario: " + definition.title()
                + definition.size().map(allowed -> " (" + size + " " + allowed.noun() + ")").orElse(""));
        lines.add(definition.summary());
        lines.add("Phase: " + run.lifecycle() + ". Progress is announced as it happens;"
                + " /voidcraftdev scenario status for detail, /voidcraftdev scenario stop to end it.");
        return lines;
    }

    /**
     * Advances the active run by one tick.
     *
     * @param drained this tick's station drain answers, which the run's crews read
     */
    public void tick(List<CommandAcknowledgement> drained) {
        Objects.requireNonNull(drained, "drained");
        ScenarioRun run = active;
        if (run == null) {
            return;
        }
        try {
            run.context().crew().observe(drained);
            run.tick(systems.now().tick());
        } catch (RuntimeException broken) {
            // A scenario is developer tooling: whatever it trips over fails the run, never the tick.
            LOGGER.error("scenario {} threw outside a step", run.definition().id(), broken);
            run.broke(broken.getClass().getSimpleName() + ": " + broken.getMessage());
        }
        if (run.lifecycle() == ScenarioLifecycle.FAILED && run.context().ships().isEmpty()) {
            // No ship was discovered, so there is no battlefield to inspect: give back what the run
            // held — the survey's chunks, a plate the engine assembled — and free the slot, so the
            // next attempt is not refused for this one. Say what could not be given back.
            List<String> lines;
            try {
                lines = cleanUp(run);
            } catch (RuntimeException broken) {
                LOGGER.error("scenario {} auto-cleanup threw", run.definition().id(), broken);
                lines = List.of("Cleanup finished with 1 problem(s):", "  " + broken);
                active = null;
            }
            boolean clean = lines.stream().noneMatch(line -> line.startsWith("Cleanup finished with"));
            run.context().stage().announce(run.context().request().player(), "[" + run.definition().title() + "] "
                    + (clean ? "Nothing was left standing; the next scenario can start now."
                            : "The next scenario can start now, but cleanup left something behind: "
                                    + String.join(" ", lines.subList(1, lines.size())).trim()));
            lines.forEach(line -> LOGGER.info("scenario auto-cleanup: {}", line));
        }
    }

    /**
     * Stops the active run and gives back what it took.
     *
     * @return the lines to show
     */
    public List<String> stop() {
        ScenarioRun run = active;
        if (run == null) {
            return List.of("no scenario is running" + (lastCleanup.isEmpty() ? "" : "; last cleanup: "
                    + String.join("; ", lastCleanup)));
        }
        List<String> lines = new ArrayList<>();
        lines.add("Stopping scenario " + run.definition().title() + " (" + run.lifecycle() + ")");
        run.cancel("stopped by /voidcraftdev scenario stop");
        lines.addAll(cleanUp(run));
        return lines;
    }

    /**
     * Stops whatever is running because the server is stopping. Best effort: the world is saving.
     */
    public void shutdown() {
        ScenarioRun run = active;
        if (run != null) {
            run.cancel("the server stopped");
            cleanUp(run).forEach(line -> LOGGER.info("scenario shutdown: {}", line));
        }
    }

    private List<String> cleanUp(ScenarioRun run) {
        run.cleaningUp();
        List<String> lines = new ArrayList<>();
        int seats = run.context().crew().standDown(systems.now());
        int claims = systems.protection().scoped().revokeScope(run.context().scope());
        List<String> failures = run.context().resources().releaseAll();
        run.cleaned();
        active = null;
        lines.add("Crew stood down: " + seats + " seats closed; " + claims + " scoped damage claims revoked");
        if (failures.isEmpty()) {
            lines.add("Cleanup complete: ships, pads, force-loads and the observer were returned.");
        } else {
            lines.add("Cleanup finished with " + failures.size() + " problem(s):");
            failures.forEach(failure -> lines.add("  " + failure));
        }
        lastCleanup = List.copyOf(failures);
        lines.forEach(line -> LOGGER.info("[{}] {}", run.definition().title(), line));
        return lines;
    }

    /** @return the status lines of the active run, or of nothing */
    public List<String> status() {
        ScenarioRun run = active;
        if (run == null) {
            return List.of("no scenario is running; /voidcraftdev scenario list");
        }
        ScenarioContext ctx = run.context();
        List<String> lines = new ArrayList<>();
        lines.add("Scenario " + run.definition().title() + " (" + run.definition().id() + ", run "
                + ctx.runNumber() + "): " + run.lifecycle()
                + String.format(Locale.ROOT, ", %d ticks (%.1f s)", run.elapsedTicks(), run.elapsedTicks() / 20.0));
        ctx.site().ifPresent(site -> lines.add("Arena: " + site));
        if (!ctx.ships().isEmpty()) {
            lines.add("Ships: " + String.join(", ", ctx.ships().stream().map(ScenarioShip::toString).toList()));
            ScenarioReadouts read = new ScenarioReadouts(systems);
            for (ScenarioShip ship : ctx.ships()) {
                lines.add("  " + ship.name() + " shields: " + read.shieldSummary(ship.key()));
            }
        }
        for (CrewSeat seat : ctx.crew().seats()) {
            lines.add("  crew " + seat + (ctx.crew().seated(seat) ? " seated" : " NOT SEATED")
                    + (seat.leased() ? ", lease" : ""));
        }
        run.currentStep().ifPresent(step -> lines.add("Waiting on: " + step.label() + " - " + step.description()
                + " (" + run.stepElapsedTicks() + "/" + step.timeoutTicks() + " ticks)"));
        if (!run.outcome().isEmpty()) {
            lines.add("Outcome: " + run.outcome());
        }
        if (!run.failure().isEmpty()) {
            lines.add("Failure: " + run.failure());
        }
        List<String> beats = run.beats();
        lines.add("Recent beats:");
        beats.subList(Math.max(0, beats.size() - 8), beats.size()).forEach(beat -> lines.add("  " + beat));
        lines.add("Cost: " + run.metrics().summary());
        return lines;
    }

    /** @return the active run, if any */
    public Optional<ScenarioRun> active() {
        return Optional.ofNullable(active);
    }
}
