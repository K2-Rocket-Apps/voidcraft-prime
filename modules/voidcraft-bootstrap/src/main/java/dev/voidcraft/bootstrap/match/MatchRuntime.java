package dev.voidcraft.bootstrap.match;

import dev.voidcraft.application.match.MatchControl;
import dev.voidcraft.application.match.MatchParticipantPort;
import dev.voidcraft.application.match.MatchRefusedException;
import dev.voidcraft.application.scenario.ScenarioStage;
import dev.voidcraft.bootstrap.scenario.ArenaPlan;
import dev.voidcraft.bootstrap.scenario.CrewedShip;
import dev.voidcraft.bootstrap.scenario.ScenarioBuild;
import dev.voidcraft.bootstrap.scenario.ScenarioContext;
import dev.voidcraft.bootstrap.scenario.ScenarioDefinition;
import dev.voidcraft.bootstrap.scenario.ScenarioLifecycle;
import dev.voidcraft.bootstrap.scenario.ScenarioRun;
import dev.voidcraft.bootstrap.scenario.ScenarioShip;
import dev.voidcraft.bootstrap.scenario.ScenarioStartRequest;
import dev.voidcraft.bootstrap.scenario.ScenarioStep;
import dev.voidcraft.bootstrap.scenario.ScenarioSystems;
import dev.voidcraft.bootstrap.scenario.StepOutcome;
import dev.voidcraft.domain.combat.ShipCombatStatusListener;
import dev.voidcraft.domain.match.MatchSideRegistry;
import dev.voidcraft.domain.match.MatchLedger;
import dev.voidcraft.model.match.MatchResults;
import dev.voidcraft.contract.match.MatchResultsProjection;
import dev.voidcraft.domain.match.SideId;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.combat.ShipCombatRecord;
import dev.voidcraft.model.combat.ShipCombatStatus;
import dev.voidcraft.model.combat.ShipCombatStatusChange;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.function.IntFunction;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The server's one match (Issue #313, ADR-0122): a production object, composed whether or not
 * {@code -Dvoidcraft.devCommands} is set, that takes a match from {@link MatchState#STAGING} through
 * {@link MatchState#COUNTDOWN}, {@link MatchState#LIVE} and {@link MatchState#ENDED} to {@link MatchState#RESETTING}
 * and back to {@link MatchState#IDLE} by itself.
 *
 * <p><b>What it reuses.</b> Staging is a {@link ScenarioRun}: the arena survey, pads, plates, blueprints and
 * discovery of ADR-0058's framework, with its per-step watchdogs, and with everything the run takes recorded in its
 * {@code ScenarioResources} to give back newest first. The match never touches a developer scenario's manager, its
 * run counter, its observer or its arena guard: its runs are numbered from {@link #RUN_BASE}.
 *
 * <p><b>Who it answers to.</b> Its participants, not whoever typed the command: every announcement goes to each of
 * them, each is put in Adventure for the match and given their own game mode back after it (ADR-0120 D8), and
 * nobody is ever put in Creative. The operator gets the command's reply lines.
 *
 * <p><b>Faults.</b> A step that throws or stalls past its watchdog, a state that outlives its own watchdog, and an
 * exception anywhere in this runtime's tick all move the match to {@code RESETTING} with the cause logged; an
 * exception during the reset ends it in {@code IDLE} with the problem recorded. Nothing here throws into the server
 * tick, and nothing here is left half-alive.
 *
 * <p><b>Sides and crew</b> (Issue #314, ADR-0123). Each ship is put on her slot's side in {@link MatchSideRegistry}
 * the tick she first stands, and each participant is made the crew of the ship their slot assignment names, so IFF,
 * damage protection, station access and ENGAGE ALL all read the match's allegiance from the moment a ship exists. The
 * reset empties the registry before it deletes a ship.
 *
 * <p><b>Cost.</b> Idle, a tick is one field read. Live, it reads at most four ships' statuses and each participant's
 * connection; it scans no ship.
 */
@CalledOn(ThreadRole.GAME)
public final class MatchRuntime implements MatchControl {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft-match");

    /**
     * Match runs are numbered from here, clear of scenario runs (from 1), spawns (500,000), hangar runs, shells and
     * captures (1,000,000 to 3,000,000), whose plan ids are all {@code ScenarioBuild.PLAN_ID} less their run number.
     */
    public static final int RUN_BASE = 4_000_000;

    /** Blocks between slots on one side, along x. */
    static final int SLOT_SPACING = 80;
    /** Blocks between the two sides' lines, along z. */
    static final int SIDE_SEPARATION = 240;
    /** The game mode participants hold during a match (ADR-0120 D8). */
    static final String MATCH_GAME_MODE = "adventure";
    /** The shortest and longest time limit an operator may set. */
    static final int MIN_TIME_LIMIT_SECONDS = 10;
    static final int MAX_TIME_LIMIT_SECONDS = 3_600;
    /** Slack every state's watchdog allows past its own length. */
    static final int WATCHDOG_SLACK_TICKS = 200;

    /** One ship slot of a match: her name, side and hull, and where on the arena she stands. */
    public record Slot(String name, MatchSide side, MatchHull hull, int index, int dx, int dz) {
        public Slot {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(side, "side");
            Objects.requireNonNull(hull, "hull");
        }
    }

    /**
     * The steps that stage a match, given its slots: the arena survey and each ship's build by default. A seam for
     * a later arena (#315) and for tests that inject a fault.
     */
    @FunctionalInterface
    public interface Staging {
        /**
         * @param run the staging run
         * @param definition the match
         * @param slots every ship to build
         * @return the setup steps, survey first
         */
        List<ScenarioStep> steps(ScenarioRun run, MatchDefinition definition, List<Slot> slots);
    }

    /** ADR-0122's staging: survey an empty arena, then build every slot's ship on its pad. */
    public static final Staging STANDARD_STAGING = (run, definition, slots) -> {
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.survey());
        for (Slot slot : slots) {
            steps.addAll(slot.hull().build(new CrewedShip(slot.name()), "slot-" + slot.side().name().toLowerCase(
                    Locale.ROOT) + slot.index(), slot.dx(), slot.dz()));
        }
        return steps;
    };

    private final ScenarioSystems systems;
    private final ScenarioStage stage;
    private final MatchParticipantPort participants;
    private final MatchArena arena;
    private final Staging staging;
    private final IntFunction<MatchDefinition> definitions;
    private Match match;
    private int matches;
    private String last = "";
    private List<String> lastProblems = List.of();
    private long faults;
    private MatchLedger ledger = new MatchLedger();
    private java.util.function.Consumer<MatchResults> resultSink = ignored -> { };
    private IntFunction<List<String>> history = count -> List.of("No match records yet");
    private Runnable liveObserver = () -> { };

    /** Composes results before the next match, without involving developer tooling. */
    public void resultsSink(java.util.function.Consumer<MatchResults> sink, IntFunction<List<String>> retained) {
        if (match != null) {
            throw new IllegalStateException("results are composed before a match starts");
        }
        resultSink = Objects.requireNonNull(sink, "sink");
        history = Objects.requireNonNull(retained, "retained");
    }

    /** Registers the same observer with production damage, shot, repair and station owners. */
    public void observeWith(MatchLedger observer, Runnable onLive) {
        if (match != null) {
            throw new IllegalStateException("observers are composed before a match starts");
        }
        ledger = Objects.requireNonNull(observer, "observer");
        liveObserver = Objects.requireNonNull(onLive, "onLive");
    }

    public MatchLedger ledger() {
        return ledger;
    }

    @Override
    public List<String> history(int count) {
        if (count < 1 || count > 100) {
            throw new MatchRefusedException("history count must be 1 to 100");
        }
        return history.apply(count);
    }
    private java.util.function.Supplier<Optional<String>> otherRun = Optional::empty;

    /**
     * @param systems the production systems a match acts through
     * @param stage the world operations no Voidcraft system owns
     * @param participants the players taking part
     * @param arena where the survey looks for the arena
     * @param staging how a match is staged
     * @param definitions the definition for a number of ships a side
     */
    public MatchRuntime(ScenarioSystems systems, ScenarioStage stage, MatchParticipantPort participants,
            MatchArena arena, Staging staging, IntFunction<MatchDefinition> definitions) {
        this.systems = Objects.requireNonNull(systems, "systems");
        this.stage = Objects.requireNonNull(stage, "stage");
        this.participants = Objects.requireNonNull(participants, "participants");
        this.arena = Objects.requireNonNull(arena, "arena");
        this.staging = Objects.requireNonNull(staging, "staging");
        this.definitions = Objects.requireNonNull(definitions, "definitions");
        systems.combat().addListener(statusListener());
    }

    /**
     * The production runtime: ADR-0122's staging and the alpha fleet battle.
     *
     * @param systems the production systems
     * @param stage the world
     * @param participants the players
     * @param arena where to stage
     */
    public MatchRuntime(ScenarioSystems systems, ScenarioStage stage, MatchParticipantPort participants,
            MatchArena arena) {
        this(systems, stage, participants, arena, STANDARD_STAGING, MatchDefinition::alphaFleetBattle);
    }

    /**
     * Names what else holds a battlefield on this server, such as a developer scenario or a spawned ship, so a match
     * never stages beside one (ADR-0120 D7). Composed only when the developer suite is.
     *
     * @param other what is running, or empty when nothing is
     */
    public void exclusiveWith(java.util.function.Supplier<Optional<String>> other) {
        this.otherRun = Objects.requireNonNull(other, "other");
    }

    /** @return why another battlefield may not start now: the match holds the server; empty while IDLE */
    public Optional<String> holding() {
        Match current = match;
        return current == null ? Optional.empty()
                : Optional.of("match " + current.number + " is " + current.state + " (/vcmatch abort ends it)");
    }

    // ------------------------------------------------------------------ the one match

    /** One match: its definition, participants, staging run, ships, and where it is. */
    private final class Match {
        final int number;
        final UUID id = UUID.randomUUID();
        final long started;
        final long[] wholeTicks = new long[16_384];
        long tickSamples;
        long maxTick;
        MatchResults report;
        long resetSince;
        final java.util.Set<UUID> resultsSent = new LinkedHashSet<>();
        final MatchDefinition definition;
        final List<UUID> people;
        final List<Slot> slots;
        final ScenarioRun run;
        final Map<String, Slot> byName = new LinkedHashMap<>();
        final List<String> problems = new ArrayList<>();
        final java.util.Set<UUID> heldModes = new LinkedHashSet<>();
        /** Each participant's slot (Issue #314): the ship they crew once she stands. */
        final Map<UUID, Slot> crewOf;
        /** The ships already put on their side. */
        final java.util.Set<ShipKey> sided = new LinkedHashSet<>();
        MatchState state = MatchState.STAGING;
        long stateSince;
        boolean staged;
        MatchOutcomeRule rule;
        long liveSince;
        long lastConnected;
        MatchResult result;
        String resetCause = "";
        boolean released;
        /** Whether this tick began in STAGING, so its whole-tick time is staging's. */
        boolean stagingTick;
        int stagingTicks;
        long worstStagingTickNanos;
        /** The worst staging tick that entered no Valkyrien Skies plate assembly, and the worst that did. */
        long worstOwnTickNanos;
        long worstAssemblyTickNanos;
        String worstAssemblyStep = "";

        Match(int number, MatchDefinition definition, List<UUID> people, List<Slot> slots, ScenarioRun run, long now) {
            this.number = number;
            this.started = now;
            this.definition = definition;
            this.people = List.copyOf(people);
            this.slots = List.copyOf(slots);
            this.run = run;
            this.stateSince = now;
            slots.forEach(slot -> byName.put(slot.name(), slot));
            this.crewOf = assignCrew(this.people, definition, this.slots);
        }

        String title() {
            return definition.title() + " " + number;
        }
    }

    // ------------------------------------------------------------------ operator surface

    @Override
    public List<String> start(List<UUID> who, OptionalInt shipsPerSide, OptionalInt timeLimitSeconds,
            String operator) {
        Objects.requireNonNull(who, "participants");
        Objects.requireNonNull(shipsPerSide, "shipsPerSide");
        Objects.requireNonNull(timeLimitSeconds, "timeLimitSeconds");
        Objects.requireNonNull(operator, "operator");
        if (who.size() > MatchResults.MAX_PARTICIPANTS) {
            throw new MatchRefusedException("at most 32 match participants, including spectators");
        }
        if (match != null) {
            throw new MatchRefusedException("match " + match.number + " is " + match.state
                    + " and holds the server (one match per server, ADR-0120 D7); /vcmatch abort ends it");
        }
        Optional<String> other = otherRun.get();
        if (other.isPresent()) {
            throw new MatchRefusedException(other.orElseThrow() + " holds a battlefield on this server; a match"
                    + " stages only once it is gone (one battlefield per server, ADR-0120 D7)");
        }
        MatchDefinition definition;
        try {
            definition = definitions.apply(shipsPerSide.orElse(1));
        } catch (IllegalArgumentException refused) {
            throw new MatchRefusedException(refused.getMessage());
        }
        if (timeLimitSeconds.isPresent()) {
            int seconds = timeLimitSeconds.getAsInt();
            if (seconds < MIN_TIME_LIMIT_SECONDS || seconds > MAX_TIME_LIMIT_SECONDS) {
                throw new MatchRefusedException("a time limit is " + MIN_TIME_LIMIT_SECONDS + " to "
                        + MAX_TIME_LIMIT_SECONDS + " s, not " + seconds);
            }
            definition = definition.withTimeLimitTicks(seconds * 20);
        }
        List<UUID> people = List.copyOf(new LinkedHashSet<>(who));
        int number = ++matches;
        List<Slot> slots = slots(definition);
        long now = systems.now().tick();
        ScenarioContext context = new ScenarioContext(RUN_BASE + number, "match-" + number, systems, stage,
                new ScenarioStartRequest(arena.dimension(), arena.origin(), 0f, Optional.empty()), 0);
        MatchDefinition settled = definition;
        ScenarioRun run = new ScenarioRun(new StagingRun(settled, slots, staging), context, now);
        Match started = new Match(number, settled, people, slots, run, now);
        context.audience(this::announceRaw);
        try {
            run.begin();
        } catch (RuntimeException broken) {
            matches--;
            throw new MatchRefusedException("the match could not be staged: " + broken.getMessage());
        }
        match = started;
        ledger.begin(started.id, started.people, now);
        for (UUID person : started.people) {
            ledger.registerActor(ActorKeys.fromUuid(person), Optional.of(person), participants.name(person),
                    false, null);
        }
        LOGGER.info("match {}: IDLE -> STAGING ({}, {} ship(s) a side, time limit {} s, {} participant(s), arena {},"
                + " started by {})", number, settled.id(), settled.shipsPerSide(), settled.timeLimitTicks() / 20,
                people.size(), arena, operator);
        holdConnected(started);
        announce(started, "STAGING: building " + slots.size() + " ships (" + settled.seats() + " seats) for "
                + people.size() + " participant(s). Everyone is in Adventure for the match.");
        List<String> lines = new ArrayList<>();
        lines.add("Match " + number + " (" + settled.title() + ") is STAGING: " + settled.shipsPerSide()
                + " ship(s) a side, " + settled.timeLimitTicks() / 20 + " s time limit, " + people.size()
                + " participant(s), arena " + arena + ".");
        lines.add("It runs to its end and resets by itself; /vcmatch status follows it, /vcmatch abort ends it.");
        return lines;
    }

    @Override
    public List<String> abort(String operator) {
        Objects.requireNonNull(operator, "operator");
        Match current = match;
        if (current == null) {
            return List.of("no match to abort; the runtime is IDLE");
        }
        MatchState from = current.state;
        LOGGER.info("match {}: abort by {} in {}", current.number, operator, from);
        if (from == MatchState.RESETTING) {
            List<String> left = remainingShips(current);
            if (!left.isEmpty()) {
                current.problems.add("not yet gone when the reset was aborted: " + String.join(", ", left));
            }
            finishReset(current, "aborted by " + operator + " while resetting");
            return List.of("Match " + current.number + " was RESETTING; aborted to IDLE"
                    + (current.problems.isEmpty() ? "." : " with: " + String.join("; ", current.problems)));
        }
        if (current.result == null) {
            current.result = new MatchResult(MatchResult.Kind.ABORTED, Optional.empty(),
                    "aborted by " + operator + " in " + from, systems.now().tick());
        }
        beginReset(current, "aborted by " + operator + " in " + from);
        return List.of("Match " + current.number + " aborted from " + from + "; it is RESETTING and returns to IDLE"
                + " once its ships are gone.");
    }

    @Override
    public List<String> status() {
        Match current = match;
        List<String> lines = new ArrayList<>();
        if (current == null) {
            lines.add("Match: IDLE (" + matches + " match(es) run since the server started)");
            lines.add("Active ships: " + systems.directory().activeShips().size());
            if (!last.isEmpty()) {
                lines.add("Last: " + last);
            }
            if (!lastProblems.isEmpty()) {
                lines.add("Last reset left: " + String.join("; ", lastProblems));
            }
            return lines;
        }
        long now = systems.now().tick();
        lines.add(String.format(Locale.ROOT, "Match %d (%s): %s for %.1f s", current.number,
                current.definition.title(), current.state, (now - current.stateSince) / 20.0));
        long online = current.people.stream().filter(this::online).count();
        lines.add("Participants: " + online + " of " + current.people.size() + " connected");
        for (ScenarioShip ship : current.run.context().ships()) {
            Slot slot = current.byName.get(ship.name());
            long crew = slot == null ? 0 : current.crewOf.values().stream().filter(slot::equals).count();
            lines.add("  " + (slot == null ? "?" : slot.side().title()) + " " + ship + " " + standing(ship).status()
                    + ", crew " + crew + (current.sided.contains(ship.key()) ? "" : " (side not yet assigned)"));
        }
        if (current.state == MatchState.STAGING) {
            current.run.currentStep().ifPresent(step -> lines.add("Staging: " + step.label() + " - "
                    + step.description()));
        }
        if (current.state == MatchState.LIVE && current.rule != null) {
            long left = current.definition.timeLimitTicks() - (now - current.liveSince);
            lines.add(String.format(Locale.ROOT, "Time left: %.1f s", Math.max(0, left) / 20.0));
            for (MatchSide side : MatchSide.values()) {
                current.rule.windowSince(side).ifPresent(since -> lines.add(String.format(Locale.ROOT,
                        "%s repair window: %.1f s left", side.title(),
                        Math.max(0, current.definition.repairWindowTicks() - (now - since)) / 20.0)));
            }
        }
        if (current.result != null) {
            lines.add("Result: " + current.result.describe());
        }
        if (!current.resetCause.isEmpty()) {
            lines.add("Reset: " + current.resetCause);
        }
        return lines;
    }

    // ------------------------------------------------------------------ the tick

    /**
     * Advances the match by one Voidcraft tick, in P3 after the station drain (where scenarios advance).
     *
     * @param drained this tick's station drain answers, which a setup engineer's presses read
     */
    public void tick(List<CommandAcknowledgement> drained) {
        Match current = match;
        if (current == null) {
            return;
        }
        try {
            advance(current, drained);
        } catch (RuntimeException broken) {
            faults++;
            LOGGER.error("match {}: {} threw", current.number, current.state, broken);
            String cause = "fault in " + current.state + ": " + broken.getClass().getSimpleName() + ": "
                    + broken.getMessage();
            try {
                if (current.state == MatchState.RESETTING) {
                    current.problems.add(cause);
                    finishReset(current, cause);
                } else {
                    fail(current, cause);
                }
            } catch (RuntimeException again) {
                // Even the reset failed: the match is dropped here rather than left half-alive or thrown into the
                // server tick. What it still held is reported, not retried.
                LOGGER.error("match {}: the reset after a fault threw too; dropped to IDLE", current.number, again);
                last = "match " + current.number + " dropped after a fault: " + cause;
                List<String> problems = new ArrayList<>(current.problems);
                problems.add("reset threw: " + again);
                lastProblems = List.copyOf(problems);
                match = null;
            }
        }
    }

    private void advance(Match current, List<CommandAcknowledgement> drained) {
        long now = systems.now().tick();
        current.stagingTick = current.state == MatchState.STAGING;
        if (current.state != MatchState.RESETTING) {
            current.run.context().crew().observe(drained);
            current.run.tick(now);
            if (current.run.lifecycle() == ScenarioLifecycle.FAILED) {
                fail(current, current.run.failure());
                return;
            }
        }
        if (current.state != MatchState.RESETTING) {
            holdConnected(current);
            assignSides(current);
        }
        long inState = now - current.stateSince;
        switch (current.state) {
            case STAGING -> {
                if (current.staged) {
                    toCountdown(current, now);
                } else if (inState >= current.definition.stagingWatchdogTicks()) {
                    fail(current, "staging stalled: still " + current.run.currentStep().map(step -> step.label()
                            + " (" + step.description() + ")").orElse("unfinished") + " after "
                            + current.definition.stagingWatchdogTicks() + " ticks");
                }
            }
            case COUNTDOWN -> {
                if (!shipsStand(current, "before the match went live")) {
                    return;
                }
                long left = current.definition.countdownTicks() - inState;
                if (left <= 0) {
                    goLive(current, now);
                    return;
                } else if (left % 20 == 0 && (left <= 100 || left % 200 == 0)) {
                    announce(current, "The match goes LIVE in " + left / 20 + " s.");
                }
                watchdog(current, inState, current.definition.countdownTicks());
            }
            case LIVE -> {
                if (ledger.problem().isPresent()) {
                    fail(current, ledger.problem().orElseThrow());
                    return;
                }
                if (current.people.stream().anyMatch(this::online)) {
                    current.lastConnected = now;
                }
                List<MatchOutcomeRule.Standing> ships = standings(current);
                Optional<MatchResult> decided = current.rule.evaluate(now, ships);
                if (decided.isEmpty() && now - current.lastConnected >= current.definition.abandonTicks()) {
                    decided = Optional.of(new MatchResult(MatchResult.Kind.ABANDONED, Optional.empty(),
                            "no participant was connected for " + current.definition.abandonTicks() / 20 + " s",
                            now));
                }
                if (decided.isPresent()) {
                    end(current, decided.orElseThrow(), now);
                } else {
                    watchdog(current, inState, current.definition.timeLimitTicks()
                            + current.definition.repairWindowTicks());
                }
            }
            case ENDED -> {
                sendResults(current);
                if (inState >= current.definition.resultsTicks()) {
                    beginReset(current, "results shown for " + current.definition.resultsTicks() / 20 + " s");
                }
            }
            case RESETTING -> {
                List<String> left = remainingShips(current);
                if (left.isEmpty()) {
                    finishReset(current, current.resetCause);
                } else if (inState >= current.definition.resetWatchdogTicks()) {
                    current.problems.add("still present after " + current.definition.resetWatchdogTicks()
                            + " ticks: " + String.join(", ", left));
                    finishReset(current, current.resetCause);
                }
            }
            case IDLE -> throw new IllegalStateException("an IDLE runtime holds no match");
        }
    }

    private void watchdog(Match current, long inState, long length) {
        if (inState >= length + WATCHDOG_SLACK_TICKS) {
            fail(current, current.state + " outlived its watchdog (" + (length + WATCHDOG_SLACK_TICKS) + " ticks)");
        }
    }

    private void toCountdown(Match current, long now) {
        if (!shipsStand(current, "before the countdown")) {
            return;
        }
        transition(current, MatchState.COUNTDOWN, now, "every ship is built");
        // ADR-0122: staging's own work per tick (the run's series) is logged here; the whole server tick is logged
        // once the transition tick has been measured too (recordWholeTick).
        LOGGER.info("match {} staging work: {}", current.number, current.run.metrics().summary());
        announce(current, String.format(Locale.ROOT, "COUNTDOWN: %d ships stand. The match goes LIVE in %d s.",
                current.run.context().ships().size(), current.definition.countdownTicks() / 20));
    }

    private void goLive(Match current, long now) {
        // ADR-0121 D1: each ship starts the match on a fresh record, whatever staging did to her.
        for (ScenarioShip ship : current.run.context().ships()) {
            systems.combat().reset(ship.key(), now);
        }
        current.liveSince = now;
        ledger.live(now);
        liveObserver.run();
        current.lastConnected = now;
        current.rule = new MatchOutcomeRule(now, current.definition.timeLimitTicks(),
                current.definition.repairWindowTicks());
        transition(current, MatchState.LIVE, now, "countdown complete");
        announce(current, String.format(Locale.ROOT, "LIVE: the last side with a ship in the fight wins."
                + " Time limit %d s; a side with no ship operational has %d s to repair one.",
                current.definition.timeLimitTicks() / 20, current.definition.repairWindowTicks() / 20));
    }

    private void end(Match current, MatchResult result, long now) {
        current.result = result;
        transition(current, MatchState.ENDED, now, result.kind().name());
        publishResults(current);
        LOGGER.info("match {} result: {} (verdicts {})", current.number, result.describe(), result.verdicts());
        announce(current, "ENDED: " + publicSummary(current) + ". The arena resets in "
                + current.definition.resultsTicks() / 20 + " s.");
    }

    private void publishResults(Match current) {
        if (current.result == null || current.report != null) {
            return;
        }
        MatchResult result = current.result;
        long liveTicks = current.rule == null ? 0 : Math.max(0, result.tick() - current.liveSince);
        String definition = current.definition.id() + "; hulls=" + current.definition.sides()
                + "; countdown=" + current.definition.countdownTicks() + "; limit="
                + current.definition.timeLimitTicks() + "; repair=" + current.definition.repairWindowTicks()
                + "; results=" + current.definition.resultsTicks() + "; abandon="
                + current.definition.abandonTicks() + "; staging=" + current.definition.stagingWatchdogTicks()
                + "; reset=" + current.definition.resetWatchdogTicks();
        current.report = ledger.snapshot(boundedText(definition, 256), result.kind().name(),
                boundedText(result.cause(), 1024), result.winner().map(Enum::ordinal).orElse(-1), result.tick(),
                new MatchResults.Timings(current.rule == null ? Math.max(0, result.tick() - current.started)
                        : current.liveSince - current.started, liveTicks, 0), tickStats(current));
        guard(current, "write ended match record", () -> resultSink.accept(current.report));
        // This fallback is public statistics, never the operator's detailed status cause.
        announce(current, "RESULTS: " + publicSummary(current));
        for (MatchResults.Award award : current.report.awards()) {
            announce(current, award.title() + ": " + current.report.actors().get(award.actorIndex()).name());
        }
        sendResults(current);
    }

    private String publicSummary(Match current) {
        MatchResultsProjection view = MatchResultsProjection.fromResults(current.report);
        return view.outcome() + (view.winner() < 0 ? "" : " for Side " + (view.winner() == 0 ? "A" : "B"))
                + ": " + view.cause();
    }

    private void sendResults(Match current) {
        if (current.report == null) {
            return;
        }
        MatchResultsProjection view = MatchResultsProjection.fromResults(current.report);
        for (UUID player : current.people) {
            if (!current.resultsSent.contains(player) && online(player)) {
                guard(current, "send results to " + player, () -> {
                    if (participants.sendResults(player, view)) {
                        current.resultsSent.add(player);
                    }
                });
            }
        }
    }

    private MatchResults.TickStats tickStats(Match current) {
        int count = (int) Math.min(current.wholeTicks.length, current.tickSamples);
        if (count == 0) {
            return new MatchResults.TickStats(0, 0, 0, 0, 0);
        }
        long[] sorted = java.util.Arrays.copyOf(current.wholeTicks, count);
        java.util.Arrays.sort(sorted);
        return new MatchResults.TickStats(current.tickSamples, percentile(sorted, 50), percentile(sorted, 95),
                percentile(sorted, 99), current.maxTick);
    }

    private static long percentile(long[] sorted, int percentile) {
        return sorted[Math.max(0, (int) Math.ceil(sorted.length * percentile / 100.0) - 1)];
    }

    private static String boundedText(String text, int bytes) {
        int end = text.length();
        while (text.substring(0, end).getBytes(java.nio.charset.StandardCharsets.UTF_8).length > bytes) {
            end = text.offsetByCodePoints(end, -1);
        }
        return text.substring(0, end);
    }

    private void fail(Match current, String cause) {
        LOGGER.warn("match {}: FAILED in {}: {}", current.number, current.state, cause);
        if (current.result == null) {
            current.result = new MatchResult(MatchResult.Kind.FAILED, Optional.empty(), cause,
                    systems.now().tick());
        }
        announce(current, "The match failed and resets: " + cause);
        beginReset(current, "failed in " + current.state + ": " + cause);
    }

    private void transition(Match current, MatchState to, long now, String why) {
        LOGGER.info("match {}: {} -> {} ({})", current.number, current.state, to, why);
        current.state = to;
        current.stateSince = now;
    }

    // ------------------------------------------------------------------ the reset

    /**
     * Gives back everything the match took, at once and every part of it whatever another part does: its crews'
     * seats, its scoped claims, its ships, pads and force-loads newest first, and its participants' game modes.
     * The match then waits in {@code RESETTING} until its ships are gone from the directory.
     */
    private void beginReset(Match current, String cause) {
        long now = systems.now().tick();
        publishResults(current);
        if (current.state != MatchState.RESETTING) {
            current.resetSince = now;
            transition(current, MatchState.RESETTING, now, cause);
        }
        current.resetCause = cause;
        release(current);
    }

    private void release(Match current) {
        if (current.released) {
            return;
        }
        current.released = true;
        ScenarioRun run = current.run;
        ScenarioContext ctx = run.context();
        guard(current, "cancel the staging run", () -> {
            if (run.lifecycle().advancing()) {
                run.cancel(current.resetCause);
            }
            run.cleaningUp();
        });
        // Issue #314: the match's sides and crew go first, before any of its ships is deleted, so nothing is left
        // judged by a match that no longer holds the ship.
        guard(current, "clear the match's sides and crew", () -> systems.sides().clear());
        current.sided.clear();
        guard(current, "stand the crews down", () -> ctx.crew().standDown(systems.now()));
        guard(current, "revoke scoped claims", () -> systems.protection().scoped().revokeScope(ctx.scope()));
        current.problems.addAll(ctx.resources().releaseAll());
        guard(current, "close the staging run", run::cleaned);
        for (UUID person : current.heldModes) {
            guard(current, "give " + person + " their game mode back", () -> {
                if (!participants.restoreGameMode(person)) {
                    LOGGER.info("match {}: {} is offline; their game mode is given back when they rejoin",
                            current.number, person);
                }
            });
        }
        current.heldModes.clear();
    }

    private void guard(Match current, String what, Runnable work) {
        try {
            work.run();
        } catch (RuntimeException failed) {
            LOGGER.error("match {}: could not {}", current.number, what, failed);
            current.problems.add(what + ": " + failed.getMessage());
        }
    }

    private void finishReset(Match current, String cause) {
        try {
            release(current);
        } finally {
            transition(current, MatchState.IDLE, systems.now().tick(), cause);
            last = "match " + current.number + " " + (current.result == null ? "reset" : current.result.describe());
            if (current.report != null) {
                MatchResults report = current.report;
                MatchResults finalRecord = new MatchResults(report.matchId(), report.definition(), report.outcome(),
                        report.cause(), report.winner(), report.participants(), report.ships(), report.actors(),
                        report.sides(), report.awards(), new MatchResults.Timings(report.timings().setupTicks(),
                                report.timings().liveTicks(), Math.max(0, systems.now().tick() - current.resetSince)),
                        tickStats(current));
                guard(current, "write final reset timing", () -> resultSink.accept(finalRecord));
            }
            lastProblems = List.copyOf(current.problems);
            ledger.clear();
            match = null;
            if (lastProblems.isEmpty()) {
                announce(current, "Reset complete; the server is ready for the next match.");
            } else {
                LOGGER.warn("match {}: reset left {}", current.number, lastProblems);
                announce(current, "Reset finished with " + lastProblems.size() + " problem(s): "
                        + String.join("; ", lastProblems));
            }
        }
    }

    /** Gives back everything because the server is stopping. Best effort: the world is saving. */
    public void shutdown() {
        Match current = match;
        if (current == null) {
            return;
        }
        if (current.result == null) {
            current.result = new MatchResult(MatchResult.Kind.ABORTED, Optional.empty(), "the server stopped",
                    systems.now().tick());
        }
        current.resetCause = "the server stopped";
        if (current.state != MatchState.RESETTING) {
            current.resetSince = systems.now().tick();
        }
        publishResults(current);
        finishReset(current, "the server stopped");
    }

    // ------------------------------------------------------------------ reading the ships

    private List<MatchOutcomeRule.Standing> standings(Match current) {
        List<MatchOutcomeRule.Standing> ships = new ArrayList<>(current.slots.size());
        for (ScenarioShip ship : current.run.context().ships()) {
            Slot slot = current.byName.get(ship.name());
            if (slot != null) {
                MatchOutcomeRule.Standing read = standing(ship);
                ships.add(new MatchOutcomeRule.Standing(ship.name(), slot.side(), read.status(), read.cause()));
            }
        }
        return ships;
    }

    private MatchOutcomeRule.Standing standing(ScenarioShip ship) {
        if (gone(ship.key())) {
            return new MatchOutcomeRule.Standing(ship.name(), MatchSide.A, ShipCombatStatus.DESTROYED,
                    "her hull is gone");
        }
        Optional<ShipCombatRecord> record = systems.combat().record(ship.key());
        ShipCombatStatus status = record.map(ShipCombatRecord::status).orElse(ShipCombatStatus.OPERATIONAL);
        String cause = status == ShipCombatStatus.OPERATIONAL ? ""
                : record.map(held -> held.cause().describe()).orElse("");
        return new MatchOutcomeRule.Standing(ship.name(), MatchSide.A, status, cause);
    }

    /** Fails the match, and answers false, unless every slot's ship stands. */
    private boolean shipsStand(Match current, String when) {
        if (current.run.context().ships().size() != current.slots.size()) {
            fail(current, current.run.context().ships().size() + " of " + current.slots.size() + " ships stand "
                    + when);
            return false;
        }
        for (ScenarioShip ship : current.run.context().ships()) {
            if (gone(ship.key())) {
                fail(current, ship.name() + " was lost " + when);
                return false;
            }
        }
        return true;
    }

    /**
     * The match's ships still in the loaded world. The stage deleted each one and verified the engine no longer has
     * it (a deletion it could not verify is already one of the reset's problems), so what is waited for here is
     * Voidcraft's directory letting go of her. Valkyrien Skies publishes no disassembly event, so a deleted ship
     * leaves the loaded set as {@code SUSPENDED} and is retired only after the adapter's retention window: waiting
     * for {@code RETIRED} would wait hours.
     */
    private List<String> remainingShips(Match current) {
        List<String> left = new ArrayList<>();
        for (ScenarioShip ship : current.run.context().ships()) {
            if (stillLoaded(ship.key())) {
                left.add(ship.toString());
            }
        }
        return left;
    }

    private boolean stillLoaded(ShipKey ship) {
        ShipResult<ShipLifecycleState> state = systems.directory().stateOf(ship);
        if (!state.isAvailable()) {
            return false;
        }
        return switch (state.orElseThrow()) {
            case DISCOVERED, ACTIVE, QUIESCING, RECONCILING -> true;
            case UNTRACKED, SUSPENDED, MISSING, RETIRED -> false;
        };
    }

    /** Whether a ship is gone for good: retired, or no longer known. A ship merely unloaded is not gone. */
    private boolean gone(ShipKey ship) {
        ShipResult<ShipLifecycleState> state = systems.directory().stateOf(ship);
        if (state.isAvailable()) {
            return state.orElseThrow() == ShipLifecycleState.RETIRED;
        }
        return state.fault().map(fault -> fault.code() == FaultCode.SHIP_UNKNOWN).orElse(false);
    }

    private ShipCombatStatusListener statusListener() {
        return change -> {
            Match current = match;
            if (current == null || current.state != MatchState.LIVE) {
                return;
            }
            ledger.onCombatStatusChanged(change);
            Optional<ScenarioShip> ship = current.run.context().ships().stream()
                    .filter(each -> each.key().equals(change.after().ship())).findFirst();
            if (ship.isEmpty()) {
                return;
            }
            announce(current, describe(ship.orElseThrow(), current.byName.get(ship.orElseThrow().name()), change));
        };
    }

    private static String describe(ScenarioShip ship, Slot slot, ShipCombatStatusChange change) {
        String who = (slot == null ? "" : slot.side().title() + "'s ") + ship.name();
        return switch (change.after().status()) {
            case OPERATIONAL -> who + " is BACK in the fight";
            case MISSION_KILLED -> who + " is OUT of the fight: MISSION_KILLED, " + change.after().cause().describe();
            case DESTROYED -> who + " is DESTROYED: " + change.after().cause().describe();
        };
    }

    /**
     * The wall time of one whole server tick, from its start to the end of Voidcraft's end-of-tick work, as the
     * composition root measures it. A tick that began in STAGING counts toward #313's budget of 1,000 ms for every
     * staging tick, and the worst is logged on the tick staging ends.
     *
     * @param nanos the tick's wall time
     */
    public void recordWholeTick(long nanos) {
        Match current = match;
        if (current != null) {
            current.wholeTicks[(int) (current.tickSamples++ % current.wholeTicks.length)] = Math.max(0, nanos);
            current.maxTick = Math.max(current.maxTick, nanos);
        }
        if (current == null || !current.stagingTick) {
            return;
        }
        current.stagingTick = false;
        current.stagingTicks++;
        current.worstStagingTickNanos = Math.max(current.worstStagingTickNanos, nanos);
        // A plate is assembled by the engine's own assembler as its step is entered (ScenarioBuild.ship): one call
        // Voidcraft cannot split across ticks, so it is reported apart from the work Voidcraft schedules.
        Optional<String> assembly = current.run.enteredLastTick().stream()
                .filter(label -> label.endsWith("-assemble")).findFirst();
        if (assembly.isPresent()) {
            if (nanos > current.worstAssemblyTickNanos) {
                current.worstAssemblyTickNanos = nanos;
                current.worstAssemblyStep = assembly.orElseThrow();
            }
        } else {
            current.worstOwnTickNanos = Math.max(current.worstOwnTickNanos, nanos);
        }
        if (current.state != MatchState.STAGING) {
            LOGGER.info(String.format(Locale.ROOT, "match %d staging whole server tick: n=%d max=%.3fms;"
                    + " without a plate assembly max=%.3fms; with one max=%.3fms (%s)", current.number,
                    current.stagingTicks, current.worstStagingTickNanos / 1e6, current.worstOwnTickNanos / 1e6,
                    current.worstAssemblyTickNanos / 1e6, current.worstAssemblyStep));
        }
    }

    // ------------------------------------------------------------------ sides and crew (Issue #314)

    /**
     * Each participant's slot until the queue and crew assignment (#322, #316) choose them: dealt in the order the
     * match was started with, side A then side B, and within a side to each of its ships in turn, so the sides differ
     * by at most one participant and so do a side's ships.
     */
    static Map<UUID, Slot> assignCrew(List<UUID> people, MatchDefinition definition, List<Slot> slots) {
        Map<UUID, Slot> crew = new LinkedHashMap<>();
        MatchSide[] sides = MatchSide.values();
        int perSide = definition.shipsPerSide();
        for (int i = 0; i < people.size(); i++) {
            MatchSide side = sides[i % sides.length];
            int index = (i / sides.length) % perSide + 1;
            UUID person = people.get(i);
            slots.stream().filter(slot -> slot.side() == side && slot.index() == index).findFirst()
                    .ifPresent(slot -> crew.put(person, slot));
        }
        return crew;
    }

    /**
     * Puts every ship that now stands on her side, and her crew aboard her, the first tick she stands: a ship is a
     * match ship, with her consoles offered only to her crew, from the moment she exists. At most four ships, each
     * a set lookup once she is sided.
     */
    private void assignSides(Match current) {
        for (ScenarioShip ship : current.run.context().ships()) {
            if (current.sided.contains(ship.key())) {
                continue;
            }
            Slot slot = current.byName.get(ship.name());
            if (slot == null) {
                continue;
            }
            systems.sides().assignShip(ship.key(), sideId(slot.side()));
            ledger.watchShip(ship.key(), slot.name(), slot.side().ordinal());
            current.sided.add(ship.key());
            for (Map.Entry<UUID, Slot> member : current.crewOf.entrySet()) {
                if (member.getValue().equals(slot)) {
                    systems.sides().assignCrew(ActorKeys.fromUuid(member.getKey()), ship.key());
                    ledger.registerActor(ActorKeys.fromUuid(member.getKey()), Optional.of(member.getKey()),
                            participants.name(member.getKey()), false, ship.key());
                    tellOne(current, member.getKey(), "[" + current.title() + "] You crew " + slot.name() + " ("
                            + slot.side().title() + "). Her consoles are yours; the other side's are not.");
                }
            }
            LOGGER.info("match {}: {} is on {} (ship#{})", current.number, slot.name(), slot.side().title(),
                    ship.key().value());
        }
    }

    /** @return the registry's name for a match side */
    public static SideId sideId(MatchSide side) {
        return new SideId(side.name());
    }

    /**
     * Whether a world block is part of the match's battlefield: inside its surveyed arena, while there is a match.
     * The Fabric block guard asks this, and separately whether the block belongs to a match ship (Issue #314).
     *
     * @param dimension the block's dimension
     * @param cell the block
     * @return true inside the arena of a match that holds the server
     */
    public boolean guardsArena(DimensionKey dimension, BlockCell cell) {
        Match current = match;
        if (current == null) {
            return false;
        }
        return current.run.context().site()
                .filter(site -> site.dimension().equals(dimension))
                .map(site -> site.volume().contains(cell))
                .orElse(false);
    }

    /**
     * @param person a participant
     * @return the slot they crew, while there is a match
     */
    public Optional<Slot> crewSlotOf(UUID person) {
        Match current = match;
        return current == null ? Optional.empty() : Optional.ofNullable(current.crewOf.get(person));
    }

    // ------------------------------------------------------------------ participants

    /**
     * Holds every connected participant not yet held in the match's game mode: at the start, and every tick after
     * it, so one who was offline at the start, or who left and came back, is in Adventure like everyone else.
     */
    private void holdConnected(Match current) {
        for (UUID person : current.people) {
            if (current.heldModes.contains(person)) {
                continue;
            }
            try {
                if (participants.online(person)
                        && participants.holdGameMode(person, MATCH_GAME_MODE).isPresent()) {
                    current.heldModes.add(person);
                }
            } catch (RuntimeException broken) {
                LOGGER.error("match {}: could not set {}'s game mode", current.number, person, broken);
            }
        }
    }

    private boolean online(UUID person) {
        return participants.online(person);
    }

    private void announce(Match current, String text) {
        announceTo(current, "[" + current.title() + "] " + text);
    }

    /** What a staging run's beats are told to: already titled by the run. */
    private void announceRaw(String line) {
        Match current = match;
        if (current == null) {
            LOGGER.info("{}", line);
            return;
        }
        announceTo(current, line);
    }

    private void tellOne(Match current, UUID person, String line) {
        try {
            participants.tell(person, line);
        } catch (RuntimeException broken) {
            LOGGER.error("match {}: could not tell {}", current.number, person, broken);
        }
    }

    private void announceTo(Match current, String line) {
        LOGGER.info("{}", line);
        for (UUID person : current.people) {
            try {
                participants.tell(person, line);
            } catch (RuntimeException broken) {
                LOGGER.error("match {}: could not tell {}", current.number, person, broken);
            }
        }
    }

    // ------------------------------------------------------------------ the staging run

    /** Dispatches a P10 frame to the staging run before the physics bridge consumes it. */
    public void beforeActuatorFrame(ActuatorFrame frame) {
        Match current = match;
        if (current != null && current.state != MatchState.RESETTING) {
            current.run.observeActuatorFrame(frame);
        }
    }

    private static List<Slot> slots(MatchDefinition definition) {
        List<Slot> slots = new ArrayList<>();
        for (MatchSide side : MatchSide.values()) {
            List<MatchHull> hulls = definition.sides().get(side);
            for (int i = 0; i < hulls.size(); i++) {
                MatchHull hull = hulls.get(i);
                slots.add(new Slot(hull.title() + " " + side.name() + (i + 1), side, hull, i + 1, i * SLOT_SPACING,
                        side == MatchSide.A ? 0 : SIDE_SEPARATION));
            }
        }
        return slots;
    }

    /** The room a definition's arena needs: each side's line of slots, and the gap between the lines. */
    static ArenaPlan arenaFor(MatchDefinition definition) {
        int last = (definition.shipsPerSide() - 1) * SLOT_SPACING;
        return new ArenaPlan(-40, last + 40, -60, SIDE_SEPARATION + 60, 28);
    }

    /** A match's staging as a scenario run: the build, then a hold the runtime watches over. */
    private final class StagingRun implements ScenarioDefinition {
        private final MatchDefinition definition;
        private final List<Slot> slots;
        private final Staging staging;

        StagingRun(MatchDefinition definition, List<Slot> slots, Staging staging) {
            this.definition = definition;
            this.slots = slots;
            this.staging = staging;
        }

        @Override
        public String id() {
            return "match-" + definition.id();
        }

        @Override
        public String title() {
            return definition.title();
        }

        @Override
        public String summary() {
            return "a match's arena and ships";
        }

        @Override
        public ArenaPlan arena() {
            return arenaFor(definition);
        }

        /** The match guards no one player's hands: Adventure does that for every participant (ADR-0120 D8). */
        @Override
        public boolean guardsArena() {
            return false;
        }

        @Override
        public boolean keepsBattlefield() {
            return false;
        }

        /** Each piece of world work in a tick of its own, for #313's 1,000 ms staging budget (ADR-0122 D2). */
        @Override
        public boolean oneStagingStepPerTick() {
            return true;
        }

        @Override
        public List<ScenarioStep> script(ScenarioRun run) {
            List<ScenarioStep> steps = new ArrayList<>(staging.steps(run, definition, slots));
            steps.add(ScenarioBuild.keepGroundLoaded());
            steps.add(ScenarioStep.act(ScenarioLifecycle.SETUP, "match-staged", "hand the battlefield to the match",
                    r -> {
                        Match current = match;
                        if (current != null && current.run == r) {
                            current.staged = true;
                        }
                    }));
            // The battlefield stands until the runtime resets it: a SETUP step that renews itself before its own
            // watchdog, so the run keeps its crews seated and its monitors running and never announces a phase.
            int hold = ScenarioStep.MAX_TIMEOUT_TICKS - 1;
            steps.add(new ScenarioStep("match-holds", "the match to run on this battlefield",
                    ScenarioLifecycle.SETUP, ScenarioStep.MAX_TIMEOUT_TICKS, r -> { },
                    r -> r.stepElapsedTicks() >= hold ? StepOutcome.goTo("match-holds") : StepOutcome.CONTINUE,
                    r -> "the match holds this battlefield", false));
            return steps;
        }
    }

    // ------------------------------------------------------------------ for tests and diagnostics

    /** @return the match's state */
    public MatchState state() {
        Match current = match;
        return current == null ? MatchState.IDLE : current.state;
    }

    /** @return the match's result once it has one */
    public Optional<MatchResult> result() {
        Match current = match;
        return current == null ? Optional.empty() : Optional.ofNullable(current.result);
    }

    /** @return the last finished match in one line, empty before the first */
    public String last() {
        return last;
    }

    /** @return what the last reset could not give back */
    public List<String> lastProblems() {
        return lastProblems;
    }

    /** @return the match's staging run, while there is a match */
    public Optional<ScenarioRun> run() {
        Match current = match;
        return current == null ? Optional.empty() : Optional.of(current.run);
    }

    /** @return the match's slots, while there is a match */
    public List<Slot> slots() {
        Match current = match;
        return current == null ? List.of() : current.slots;
    }

    /**
     * @param name a match ship's name
     * @return her side, while there is a match
     */
    public Optional<MatchSide> sideOf(String name) {
        Match current = match;
        return current == null ? Optional.empty()
                : Optional.ofNullable(current.byName.get(name)).map(Slot::side);
    }

    /** @return how many exceptions the runtime's tick has caught */
    public long faults() {
        return faults;
    }

    /** @return the tick the current state began, while there is a match */
    public OptionalLong stateSince() {
        Match current = match;
        return current == null ? OptionalLong.empty() : OptionalLong.of(current.stateSince);
    }
}
