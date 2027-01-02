package dev.voidcraft.bootstrap.scenario;

import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.application.scenario.ScenarioStage;
import dev.voidcraft.application.scenario.ScenarioStageException;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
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
    private java.util.function.Supplier<Optional<String>> otherBattlefield = Optional::empty;

    /**
     * Names a battlefield something else holds (Issue #313's match), so no scenario stages beside it.
     *
     * @param other what holds one, or empty when nothing does
     */
    public void exclusiveWith(java.util.function.Supplier<Optional<String>> other) {
        this.otherBattlefield = Objects.requireNonNull(other, "other");
    }

    /** @return the active scenario, named, while one holds the battlefield */
    public Optional<String> holding() {
        ScenarioRun run = active;
        return run == null ? Optional.empty() : Optional.of("scenario " + run.definition().id());
    }

    /** Dispatches a P10 frame before the physics bridge can consume it. */
    public void beforeActuatorFrame(ActuatorFrame frame) {
        ScenarioRun run = active;
        if (run != null) {
            run.observeActuatorFrame(frame);
        }
    }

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
        lines.addAll(tractorFilms());
        return lines;
    }

    /**
     * The tractor films' lines to type, for {@code scenario tractor} alone (the owner, 2027-01-02, typed it and was
     * told the command was incomplete) and the end of {@link #list()}.
     *
     * @return the lines, empty when this server offers no tractor film
     */
    public List<String> tractorFilms() {
        List<String> lines = new ArrayList<>();
        for (TractorFilmScenario.Film film : TractorFilmScenario.Film.values()) {
            registry.find(film.id()).ifPresent(definition -> lines.add("  " + ScenarioNames.line(film.id()) + " - "
                    + definition.summary()));
        }
        if (lines.isEmpty()) {
            return List.of();
        }
        lines.add(0, "tractor films (type one of these lines):");
        String last = TractorFilmScenario.Film.values()[TractorFilmScenario.Film.values().length - 1].id();
        if (registry.find(last + "-watch").isPresent()) {
            lines.add("  " + ScenarioNames.line(last + "-watch")
                    + " - any film with watch after it: you watch from above the Tug, her emitters cold");
        }
        registry.find("tow").ifPresent(tow -> lines.add("  " + ScenarioNames.line("tow") + " - " + tow.summary()));
        return lines;
    }

    /**
     * The refusal of a name that is no scenario: the closest real names and the exact line for the closest, or the
     * list command when nothing is near.
     */
    private String unknown(String id) {
        List<String> closest = ScenarioNames.closest(id, names());
        if (closest.isEmpty()) {
            return "no scenario called " + id + "; /voidcraftdev scenario list";
        }
        return "no scenario called " + id + "; did you mean: " + String.join(", ", closest) + "; type "
                + ScenarioNames.line(closest.get(0));
    }

    /** @return every scenario's command-line name */
    public List<String> names() {
        return registry.all().stream().map(ScenarioDefinition::id).toList();
    }

    /**
     * The ships a scenario offers to command, the default first.
     *
     * @param id the scenario's name
     * @return the choices, empty when it offers none
     * @throws ScenarioException when there is no scenario of that name
     */
    public List<ShipOption> ships(String id) {
        return registry.find(Objects.requireNonNull(id, "id")).map(ScenarioDefinition::ships)
                .orElseThrow(() -> new ScenarioException(unknown(id)));
    }

    /**
     * The parts a scenario casts a ship in, each with its choices, the default first (ADR-0138).
     *
     * @param id the scenario's name
     * @return the roles, empty when it casts none
     * @throws ScenarioException when there is no scenario of that name
     */
    public List<ScenarioRole> roles(String id) {
        return registry.find(Objects.requireNonNull(id, "id")).map(ScenarioDefinition::roles)
                .orElseThrow(() -> new ScenarioException(unknown(id)));
    }

    /**
     * Checks a named cast against what the scenario offers and gives every role it left out its default.
     *
     * @param definition the scenario
     * @param named the ship named for each role, by role id
     * @return the ship playing each role, in the scenario's role order
     */
    static Map<String, ShipOption> chosenCast(ScenarioDefinition definition, Map<String, String> named) {
        List<ScenarioRole> roles = definition.roles();
        if (roles.isEmpty()) {
            if (!named.isEmpty()) {
                throw new ScenarioException(definition.id() + " has no cast to choose"
                        + (definition.ships().isEmpty() ? "" : "; name its ship with ship <id>"));
            }
            return Map.of();
        }
        for (String role : named.keySet()) {
            if (roles.stream().noneMatch(each -> each.id().equals(role))) {
                throw new ScenarioException("no role called " + role + " in " + definition.id() + "; roles: "
                        + String.join(", ", roles.stream().map(ScenarioRole::id).toList()));
            }
        }
        Map<String, ShipOption> cast = new LinkedHashMap<>();
        for (ScenarioRole role : roles) {
            String ship = named.get(role.id());
            cast.put(role.id(), ship == null ? role.defaultOption() : role.option(ship).orElseThrow(() ->
                    new ScenarioException("no ship called " + ship + " for " + definition.id() + "'s " + role.id()
                            + "; choose " + String.join(" or ", role.options().stream().map(ShipOption::id)
                                    .toList()))));
        }
        return cast;
    }

    /**
     * The cast as one line: {@code Cast: tower Tug (default), towed Drone (default), ...}.
     *
     * @param definition the scenario
     * @param cast the ship playing each role, by role id
     * @return the line, or empty for a scenario that casts nothing
     */
    static Optional<String> castLine(ScenarioDefinition definition, Map<String, String> cast) {
        if (definition.roles().isEmpty()) {
            return Optional.empty();
        }
        List<String> parts = new ArrayList<>();
        for (ScenarioRole role : definition.roles()) {
            ShipOption ship = role.option(cast.getOrDefault(role.id(), role.defaultOption().id()))
                    .orElse(role.defaultOption());
            parts.add(role.id() + " " + ship.name() + (ship.equals(role.defaultOption()) ? " (default)" : ""));
        }
        return Optional.of("Cast: " + String.join(", ", parts));
    }

    private static Optional<ShipOption> chosenShip(ScenarioDefinition definition, Optional<String> named) {
        List<ShipOption> offered = definition.ships();
        if (offered.isEmpty()) {
            if (named.isPresent()) {
                throw new ScenarioException(definition.id() + " has no ship to choose"
                        + (definition.roles().isEmpty() ? "" : "; name its cast with cast <role>=<ship> ..."));
            }
            return Optional.empty();
        }
        if (named.isEmpty()) {
            return Optional.of(offered.get(0));
        }
        return Optional.of(offered.stream().filter(option -> option.id().equals(named.orElseThrow())).findFirst()
                .orElseThrow(() -> new ScenarioException("no ship called " + named.orElseThrow() + " in "
                        + definition.id() + "; choose " + String.join(" or ",
                        offered.stream().map(ShipOption::id).toList()))));
    }

    /**
     * Why a start of this scenario would be refused now, for a caller that asks before it shows the player anything
     * (the cast and ship pickers): an unknown name, a run still going, or something else holding this server. A run
     * that is over (COMPLETED, FAILED or CANCELLED) refuses nothing: the start clears it first.
     *
     * @param id the scenario's name
     * @return the refusal, empty when a start would go ahead
     */
    public Optional<String> startRefusal(String id) {
        Objects.requireNonNull(id, "id");
        if (registry.find(id).isEmpty()) {
            return Optional.of(unknown(id));
        }
        ScenarioRun run = active;
        if (run != null && !run.lifecycle().ended()) {
            return Optional.of("scenario " + run.definition().id() + " is " + run.lifecycle()
                    + " and holds the battlefield; /voidcraftdev scenario stop first");
        }
        return otherBattlefield.get().map(other -> other + " holds this server; no scenario starts beside it");
    }

    /**
     * Starts a scenario.
     *
     * @param id its command-line name
     * @param asked who asked, and from where
     * @return the lines to show them
     * @throws ScenarioException when the name is unknown or another run holds the battlefield
     */
    public List<String> start(String id, ScenarioStartRequest asked) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(asked, "request");
        ScenarioDefinition definition = registry.find(id).orElseThrow(() -> new ScenarioException(unknown(id)));
        ScenarioStartRequest request = definition.settle(asked);
        Optional<String> refused = startRefusal(id);
        if (refused.isPresent()) {
            throw new ScenarioException(refused.orElseThrow());
        }
        int size = definition.size().map(allowed -> allowed.resolve(definition.id(), request.size()))
                .orElseGet(() -> {
                    if (request.size().isPresent()) {
                        throw new ScenarioException(definition.id() + " takes no number after its name");
                    }
                    return 0;
                });
        Optional<ShipOption> ship = chosenShip(definition, request.ship());
        Map<String, ShipOption> cast = chosenCast(definition, request.cast());
        Map<String, String> castIds = new LinkedHashMap<>();
        cast.forEach((role, chosen) -> castIds.put(role, chosen.id()));
        ScenarioStartRequest settled = ship.map(chosen -> request.withShip(chosen.id())).orElse(request)
                .withCast(castIds);
        // Everything the start could refuse has been checked: only now is a finished battlefield given back, by the
        // ordinary stop, so its ships, seats, claims, force-loads and the observer's game mode are returned before
        // the next run takes any of them.
        Optional<ScenarioStage.ObserverSnapshot> stood = asked.player().flatMap(stage::standing);
        List<String> cleared = clearFinished();
        Optional<ScenarioStartRequest> moved = putBack(asked, stood);
        if (moved.isPresent()) {
            // The run cleared carried him back where he stood before it (a chase's or an ambush's space): the next
            // is staged where he stands now, as it is after an ordinary stop, not in the space he asked from.
            ScenarioStartRequest again = definition.settle(moved.orElseThrow());
            settled = ship.map(chosen -> again.withShip(chosen.id())).orElse(again).withCast(castIds);
            LOGGER.info("starting {} where the cleared run put {} back: {} {}", definition.id(),
                    asked.player().orElseThrow(), settled.dimension(), settled.origin());
        }
        runs++;
        ScenarioContext context = new ScenarioContext(
                runs, "scenario-" + runs + "-" + definition.id(), systems, stage, settled, size);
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
        List<String> lines = new ArrayList<>(cleared);
        lines.add("Starting scenario: " + definition.title()
                + definition.size().map(allowed -> " (" + size + " " + allowed.noun() + ")").orElse(""));
        lines.add(definition.summary());
        ship.ifPresent(chosen -> lines.add("Your ship: " + chosen.name() + " - " + chosen.description()));
        castLine(definition, castIds).ifPresent(lines::add);
        if (definition.staged()) {
            lines.add("State: STAGING. Everything is built and crewed first and nothing fires; once it says STAGED,"
                    + " /voidcraftdev scenario " + definition.id() + " start begins the fight ("
                    + definition.id() + " status, " + definition.id() + " stop).");
        } else {
            lines.add("Phase: " + run.lifecycle() + ". Progress is announced as it happens;"
                    + " /voidcraftdev scenario status for detail, /voidcraftdev scenario stop to end it.");
        }
        return lines;
    }

    /**
     * Where a start asked from where its player stood is to be staged once clearing the run before it has moved them.
     *
     * @param asked the start as asked
     * @param before where its player stood before the clearing
     * @return the start asked from where they stand now; empty when it was not asked from where they stood (the
     *     console, coordinates typed), or nothing moved them
     */
    private Optional<ScenarioStartRequest> putBack(ScenarioStartRequest asked,
            Optional<ScenarioStage.ObserverSnapshot> before) {
        if (asked.player().isEmpty() || before.isEmpty() || !before.get().dimension().equals(asked.dimension())
                || !before.get().position().equals(asked.origin())) {
            return Optional.empty();
        }
        Optional<ScenarioStage.ObserverSnapshot> now = stage.standing(asked.player().orElseThrow());
        if (now.isEmpty() || now.get().dimension().equals(asked.dimension())
                && now.get().position().equals(asked.origin())) {
            return Optional.empty();
        }
        return Optional.of(new ScenarioStartRequest(now.get().dimension(), now.get().position(), now.get().yaw(),
                asked.player(), asked.size(), asked.ship(), asked.cast()));
    }

    /**
     * Stops a run that is over, as {@link #stop()} does, for a start about to take its place.
     *
     * @return one line that says so, and after it every problem the cleanup met; empty when nothing was held
     */
    private List<String> clearFinished() {
        ScenarioRun run = active;
        if (run == null) {
            return List.of();
        }
        if (!run.lifecycle().ended()) {
            throw new IllegalStateException(run.definition().id() + " is " + run.lifecycle());
        }
        ScenarioLifecycle was = run.lifecycle();
        LOGGER.info("[{}] cleared by the next start ({})", run.definition().title(), was);
        List<String> cleanup = cleanUp(run);
        List<String> problems = cleanup.stream().filter(line -> line.startsWith("  ")).toList();
        String first = "Cleared the finished " + run.definition().title() + " (" + was + ") first: ";
        if (problems.isEmpty()) {
            return List.of(first + "crew stood down, ships, pads, force-loads and the observer returned.");
        }
        List<String> lines = new ArrayList<>();
        lines.add(first + "its cleanup met " + problems.size() + " problem(s):");
        lines.addAll(problems);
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
     * Says start to a staged scenario: {@code STAGED -> ACTIVE}. The engagement begins on the next
     * tick through the run's own script, so a second start — or a start typed before the battlefield
     * is ready — is refused rather than starting anything twice.
     *
     * @param id the scenario the player named, such as {@code fleet}
     * @return the lines to show
     * @throws ScenarioException when there is nothing staged under that name to start
     */
    public List<String> startStaged(String id) {
        Objects.requireNonNull(id, "id");
        ScenarioDefinition definition = registry.find(id).orElseThrow(() -> new ScenarioException(unknown(id)));
        if (!definition.staged()) {
            throw new ScenarioException(id + " starts as soon as it is built; there is nothing to start by hand");
        }
        ScenarioRun run = active;
        if (run == null) {
            throw new ScenarioException("no " + id + " is staged; /voidcraftdev scenario " + id
                    + " [count] stages one first");
        }
        if (!run.definition().id().equals(id)) {
            throw new ScenarioException("scenario " + run.definition().id() + " holds the battlefield, not " + id
                    + "; /voidcraftdev scenario stop first");
        }
        String phase = phaseOf(run);
        if (run.lifecycle() == ScenarioLifecycle.SETUP) {
            throw new ScenarioException(id + " is still being built (" + run.currentStep()
                    .map(ScenarioStep::description).orElse("setup") + "); start it once status says STAGED");
        }
        if (!run.requestStart()) {
            throw new ScenarioException(id + " is already " + phase + "; nothing was started twice");
        }
        LOGGER.info("scenario {} run {}: start requested; STAGED -> ACTIVE", id, run.context().runNumber());
        return List.of("Starting " + definition.title() + ": STAGED -> ACTIVE. The enemy engages on the next tick.");
    }

    /**
     * The status of a scenario the player named, refusing when another holds the battlefield.
     *
     * @param id the scenario named
     * @return the lines to show
     */
    public List<String> status(String id) {
        ScenarioRun run = active;
        if (run != null && !run.definition().id().equals(id)) {
            throw new ScenarioException("no " + id + " is running; scenario " + run.definition().id()
                    + " holds the battlefield (/voidcraftdev scenario status)");
        }
        return run == null ? List.of("no " + id + " is running; /voidcraftdev scenario " + id + " [count] stages one")
                : status();
    }

    /**
     * Stops a scenario the player named, refusing when another holds the battlefield.
     *
     * @param id the scenario named
     * @return the lines to show
     */
    public List<String> stop(String id) {
        ScenarioRun run = active;
        if (run != null && !run.definition().id().equals(id)) {
            throw new ScenarioException("no " + id + " is running; scenario " + run.definition().id()
                    + " holds the battlefield (/voidcraftdev scenario stop ends it)");
        }
        return stop();
    }

    /**
     * What a staged scenario's player calls the run's state: {@code STAGING} while it is built,
     * {@code STAGED} while it waits for start, {@code ACTIVE} once the enemy engages, and
     * {@code ENDED} once it has an outcome.
     *
     * @param run the run
     * @return the state's name
     */
    static String phaseOf(ScenarioRun run) {
        return switch (run.lifecycle()) {
            case SETUP -> "STAGING";
            case STAGED -> "STAGED";
            case READY, RUNNING -> "ACTIVE";
            case COMPLETED, FAILED, CANCELLED -> "ENDED";
            case CLEANUP, CLEANED -> "STOPPED";
        };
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
        castLine(run.definition(), ctx.request().cast()).ifPresent(lines::add);
        if (run.definition().staged()) {
            lines.add("State: " + phaseOf(run) + switch (run.lifecycle()) {
                case SETUP -> " - building; /voidcraftdev scenario " + run.definition().id()
                        + " start is accepted once it is STAGED";
                case STAGED -> " - nothing fires until /voidcraftdev scenario " + run.definition().id() + " start";
                case READY, RUNNING -> " - the enemy is engaging";
                default -> "";
            });
        }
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
