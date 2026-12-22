package dev.voidcraft.bootstrap.match;

import dev.voidcraft.application.match.MatchControl;
import dev.voidcraft.application.match.MatchParticipantPort;
import dev.voidcraft.application.match.MatchRefusedException;
import dev.voidcraft.application.match.KitItem;
import dev.voidcraft.application.match.MatchRole;
import dev.voidcraft.application.scenario.ScenarioStage;
import dev.voidcraft.bootstrap.scenario.ScenarioReadouts;
import dev.voidcraft.model.space.ShipFrame;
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
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.combat.ShipCombatRecord;
import dev.voidcraft.model.combat.ShipCombatStatus;
import dev.voidcraft.model.combat.ShipCombatStatusChange;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.alert.ShipAlertKind;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.persistence.match.MatchRecordCodec;
import java.util.ArrayList;
import java.util.Arrays;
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
 * <p><b>Cost.</b> Idle, a tick is one field read, once the ticks after the last reset have been measured. Live, it
 * reads at most four ships' statuses and each participant's connection; it scans no ship.
 */
@CalledOn(ThreadRole.GAME)
public final class MatchRuntime implements MatchControl {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft-match");

    /**
     * Match runs are numbered from here, clear of scenario runs (from 1), spawns (500,000), hangar runs, shells and
     * captures (1,000,000 to 3,000,000), whose plan ids are all {@code ScenarioBuild.PLAN_ID} less their run number.
     */
    public static final int RUN_BASE = 4_000_000;

    /**
     * The scoreboard tag every entity a match owns carries (Issue #315): the NPC crew #336 seats are tagged with it and
     * with {@link #crewTag()}, so a reset removes them and the crash sweep, and the entity guard as their chunks load,
     * finds every one a dead server left behind.
     */
    public static final String CREW_TAG = "voidcraft.match.crew";
    /** The name prefix of every ship a match builds ({@code ScenarioBuild} names her {@code voidcraft-<scope>-...}). */
    public static final String SHIP_PREFIX = "voidcraft-match-";
    /** How many times the reset asks the engine to delete a ship before it names her as left behind. */
    static final int DELETE_ATTEMPTS = 3;
    /** How long the crash sweep keeps looking for tagged entities as the listed chunks' entities load. */
    static final int SWEEP_ENTITY_GRACE_TICKS = 100;
    /** How often a deleted ship's saved shipyard is tried for a purge while one of its chunks is still loaded. */
    static final int PURGE_PERIOD_TICKS = 20;
    /** How often the reset, and the crash sweep while it waits, look over the whole world for what is left. */
    static final int RESET_CHECK_TICKS = 10;
    /** The game mode participants hold during a match (ADR-0120 D8). */
    static final String MATCH_GAME_MODE = "adventure";
    /** The shortest and longest time limit an operator may set. */
    static final int MIN_TIME_LIMIT_SECONDS = 10;
    static final int MAX_TIME_LIMIT_SECONDS = 3_600;
    /**
     * How long the ticks after a reset are measured for when no match follows. The adapter lets go of the deleted
     * ships' shipyards in steps after a grace of its own (ADR-0030). For the largest match that takes about 320 ticks,
     * and longer when some start late.
     */
    static final int AFTER_RESET_TICKS = 600;
    /** Slack every state's watchdog allows past its own length. */
    static final int WATCHDOG_SLACK_TICKS = 200;

    /**
     * One ship slot of a match: her name, side and hull, where on the arena her plate is assembled (blocks from the
     * arena's centre), which way her bow points, and the world blocks she will cover (Issue #315's spawn layout).
     */
    public record Slot(String name, MatchSide side, MatchHull hull, int index, int dx, int dz, BlockFacing bow,
            BlockRegion footprint) {
        public Slot {
            Objects.requireNonNull(name, "name");
            Objects.requireNonNull(side, "side");
            Objects.requireNonNull(hull, "hull");
            Objects.requireNonNull(bow, "bow");
            Objects.requireNonNull(footprint, "footprint");
        }
    }

    /**
     * The steps that stage a match, given its arena and slots: by default, take the fixed arena and build every
     * slot's ship at her spawn. A seam for tests that inject a fault.
     */
    @FunctionalInterface
    public interface Staging {
        /**
         * @param run the staging run
         * @param definition the match
         * @param arena the fixed arena
         * @param slots every ship to build
         * @return the setup steps, the arena first
         */
        List<ScenarioStep> steps(ScenarioRun run, MatchDefinition definition, MatchArena arena, List<Slot> slots);
    }

    /**
     * The most blocks of a hull a match commits in one tick (Issue #473). At the 0.38 ms a block that a cold, slow CI
     * machine took it is about 100 ms. An Endeavour takes 10 ticks and a Strake about 40.
     */
    static final int HULL_BLOCKS_PER_TICK = 256;

    /** How the steps of {@link ScenarioBuild#ship} end that begin a piece of world work. */
    private static final List<String> WORLD_WORK = List.of("-assemble", "-turn", "-fit");

    /** None of them begins in the tick after one this long: five times what a tick may take. */
    private static final long LONG_TICK_NANOS = 250_000_000L;

    /** The most ticks one is put off, so that a match is staged on a server whose every tick is long too. */
    private static final int MOST_RESTS = 4;

    /**
     * Issue #315's staging: take the fixed arena and check each spawn is clear, then build every slot's ship at her
     * spawn with no pad, turned so her bow faces the other side's.
     */
    public static final Staging STANDARD_STAGING = (run, definition, arena, slots) -> {
        List<ScenarioStep> steps = new ArrayList<>();
        steps.add(ScenarioBuild.fixedArena(arena.dimension(), arena.centreCell(), planOf(arena),
                slots.stream().map(Slot::footprint).toList()));
        for (Slot slot : slots) {
            steps.addAll(slot.hull().build(new CrewedShip(slot.name()), "slot-" + slot.side().name().toLowerCase(
                    Locale.ROOT) + slot.index(), slot.dx(), slot.dz(), slot.bow()));
        }
        return steps;
    };

    private final ScenarioSystems systems;
    /** The server's own stage: the crash sweep and the reset's checks read it. */
    private final ScenarioStage stage;
    /** The stage a match stages through, which writes the ledger as it goes. */
    private final ScenarioStage ledgered;
    private final MatchParticipantPort participants;
    private final MatchArena arena;
    private final Staging staging;
    private final IntFunction<MatchDefinition> definitions;
    private final MatchArenaLedger ledger;
    private final MatchShipRecords records;
    /** This runtime's own token, so a crew tag from a match of an earlier server run never matches one of this. */
    private final String session = Long.toHexString(new java.security.SecureRandom().nextLong() & 0xffffffffL);
    /** Why the arena cannot hold a match, once checked; empty while it can, null before the check. */
    private Optional<String> arenaRefusal;
    private CrashSweep sweep;
    private String sweepSummary = "";
    private int purgeTicks;
    private int shipyardsPurged;
    private int regionFilesPurged;
    private long bytesPurged;
    /** Record files the composition root removed for the dead match before any store loaded (ADR-0124 D5). */
    private int recordsPrunedAtBoot;
    private Match match;
    private int defaultShipsPerSide = 1;
    private int matches;
    private String last = "";
    /** What the last staging's whole server ticks cost; empty before the first. */
    private String stagingCost = "";
    /** The match whose reset {@link #afterReset} measures the ticks since. */
    private int resetMatch;
    /** The ticks since the last reset began, while they are being measured; null the rest of the time. */
    private TickCosts afterReset;
    /** What the ticks after the last measured reset cost; empty before the first. */
    private String afterResetCost = "";
    private List<String> lastProblems = List.of();
    private long faults;
    private long lastOverloadWarning;
    private MatchLedger resultsLedger = new MatchLedger();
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
        resultsLedger = Objects.requireNonNull(observer, "observer");
        liveObserver = Objects.requireNonNull(onLive, "onLive");
    }

    public MatchLedger ledger() {
        return resultsLedger;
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
        this(systems, stage, participants, arena, staging, definitions,
                new MatchArenaLedger(new MatchArenaLedger.InMemory()), MatchShipRecords.NONE);
    }

    /**
     * @param systems the production systems a match acts through
     * @param stage the world operations no Voidcraft system owns
     * @param participants the players taking part
     * @param arena the fixed arena
     * @param staging how a match is staged
     * @param definitions the definition for a number of ships a side
     * @param ledger the durable record of what a match holds of the world, read by the crash sweep
     * @param records the durable per-ship records, which the reset and the crash sweep must leave none of
     */
    public MatchRuntime(ScenarioSystems systems, ScenarioStage stage, MatchParticipantPort participants,
            MatchArena arena, Staging staging, IntFunction<MatchDefinition> definitions, MatchArenaLedger ledger,
            MatchShipRecords records) {
        this.systems = Objects.requireNonNull(systems, "systems");
        this.stage = Objects.requireNonNull(stage, "stage");
        this.participants = Objects.requireNonNull(participants, "participants");
        this.arena = Objects.requireNonNull(arena, "arena");
        this.staging = Objects.requireNonNull(staging, "staging");
        this.definitions = Objects.requireNonNull(definitions, "definitions");
        this.ledger = Objects.requireNonNull(ledger, "ledger");
        this.records = Objects.requireNonNull(records, "records");
        this.ledgered = new LedgeredStage(stage, ledger);
        this.sweep = new CrashSweep(ledger.left());
        systems.combat().addListener(statusListener());
        participants.onRespawn(this::respawned);
    }

    /**
     * The production runtime: Issue #315's staging and the alpha fleet battle.
     *
     * @param systems the production systems
     * @param stage the world
     * @param participants the players
     * @param arena the fixed arena
     * @param ledger the durable ledger
     * @param records the durable per-ship records
     */
    public MatchRuntime(ScenarioSystems systems, ScenarioStage stage, MatchParticipantPort participants,
            MatchArena arena, MatchArenaLedger ledger, MatchShipRecords records) {
        this(systems, stage, participants, arena, STANDARD_STAGING, MatchDefinition::alphaFleetBattle, ledger,
                records);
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
        final long startedNanos = System.nanoTime();
        long setupNanos = -1;
        long resetStartedNanos;
        long[] liveTickNanos = new long[1024];
        int tickSamples;
        long cantKeepUpCount;
        List<String> leftoverFindings = List.of();
        MatchResults report;
        long resetSince;
        final java.util.Set<UUID> resultsSent = new LinkedHashSet<>();
        final MatchDefinition definition;
        final List<UUID> originalPeople;
        final List<UUID> people;
        final List<Slot> slots;
        final ScenarioRun run;
        final Map<String, Slot> byName = new LinkedHashMap<>();
        final List<String> problems = new ArrayList<>();
        final java.util.Set<UUID> heldModes = new LinkedHashSet<>();
        /** Each participant's slot (Issue #314): the ship they crew once she stands. */
        final Map<UUID, Slot> crewOf;
        /** Each participant's seat on that ship (Issue #316); a role request changes it. */
        final Map<UUID, MatchRole> roleOf;
        /** Where each participant stood before they were first boarded, to go back to after the match. */
        final Map<UUID, ScenarioStage.ObserverSnapshot> boardedFrom = new LinkedHashMap<>();
        /** Who stands at their console now; one who leaves, or changes seat, is boarded again. */
        final java.util.Set<UUID> aboard = new LinkedHashSet<>();
        /** Who holds their seat's kit in place of their own inventory. */
        final java.util.Set<UUID> heldKits = new LinkedHashSet<>();
        /** Whose inventory could not be stored: no kit, and no retry until they reconnect. */
        final java.util.Set<UUID> kitRefused = new LinkedHashSet<>();
        /** Who died and respawned: boarded again, and issued a whole kit again (a death destroys it). */
        final java.util.Set<UUID> respawned = new LinkedHashSet<>();
        /** How many of each kit item each participant has been issued, so a seat change never refills a kit. */
        final Map<UUID, Map<String, Integer>> issued = new LinkedHashMap<>();
        /** When each participant last asked for a seat, for the rate limit. */
        final Map<UUID, Long> lastRoleRequest = new LinkedHashMap<>();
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
        /** The wall time of the last whole server tick. */
        long lastTickNanos;
        /** For how many ticks the next piece of world work has been put off. */
        int rests;
        /** The staging ticks that entered no Valkyrien Skies plate assembly, and those that did. */
        final TickCosts ownTicks = new TickCosts();
        final TickCosts assemblyTicks = new TickCosts();
        /** Issue #315: where each ship stands against the play volume. */
        final MatchBounds bounds;
        /** How many times the reset has asked the engine to delete each ship it still lists. */
        final Map<Long, Integer> deleteAttempts = new LinkedHashMap<>();
        /** The crew entities the reset removed. */
        int crewRemoved;

        Match(int number, MatchDefinition definition, List<UUID> people, List<Slot> slots, ScenarioRun run, long now,
                Map<UUID, MatchCrew.Post> posts) {
            this.number = number;
            this.started = now;
            this.definition = definition;
            this.originalPeople = List.copyOf(people);
            this.people = new ArrayList<>(people);
            this.slots = List.copyOf(slots);
            this.run = run;
            this.stateSince = now;
            slots.forEach(slot -> byName.put(slot.name(), slot));
            this.crewOf = new LinkedHashMap<>();
            this.roleOf = new LinkedHashMap<>();
            posts.forEach((person, post) -> {
                crewOf.put(person, post.slot());
                roleOf.put(person, post.role());
            });
            this.bounds = new MatchBounds(arena);
        }

        String title() {
            return definition.title() + " " + number;
        }
    }

    // ------------------------------------------------------------------ operator surface

    /** Selects the configured fleet when the operator does not give a ship count. */
    public void defaultShipsPerSide(int shipsPerSide) {
        if (shipsPerSide < 1 || shipsPerSide > MatchDefinition.MAX_SHIPS_PER_SIDE) {
            throw new IllegalArgumentException("default ships per side must be 1 or 2");
        }
        defaultShipsPerSide = shipsPerSide;
    }

    int seatCapacity(int shipsPerSide) {
        return definition(shipsPerSide).seats();
    }

    private MatchDefinition definition(int shipsPerSide) {
        try {
            return definitions.apply(shipsPerSide);
        } catch (IllegalArgumentException refused) {
            throw new MatchRefusedException(refused.getMessage());
        }
    }

    @Override
    public List<String> start(List<UUID> who, Map<UUID, MatchRole> preferred, OptionalInt shipsPerSide,
            OptionalInt timeLimitSeconds, String operator) {
        Objects.requireNonNull(who, "participants");
        Objects.requireNonNull(preferred, "preferred");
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
        if (!sweep.done()) {
            throw new MatchRefusedException("the crash sweep has not finished removing what an earlier match left"
                    + " (Issue #315); try again in a few seconds");
        }
        if (arenaRefusal == null) {
            throw new MatchRefusedException("the arena has not been checked yet; try again in a moment");
        }
        if (arenaRefusal.isPresent()) {
            throw new MatchRefusedException("the arena cannot hold a match: " + arenaRefusal.orElseThrow());
        }
        if (!stage.withinWorldBorder(arena.dimension(), arena.volume())) {
            throw new MatchRefusedException("ARENA_OUTSIDE_WORLD_BORDER: the arena must fit the current border");
        }
        Optional<String> other = otherRun.get();
        if (other.isPresent()) {
            throw new MatchRefusedException(other.orElseThrow() + " holds a battlefield on this server; a match"
                    + " stages only once it is gone (one battlefield per server, ADR-0120 D7)");
        }
        MatchDefinition definition = definition(shipsPerSide.orElse(defaultShipsPerSide));
        if (timeLimitSeconds.isPresent()) {
            int seconds = timeLimitSeconds.getAsInt();
            if (seconds < MIN_TIME_LIMIT_SECONDS || seconds > MAX_TIME_LIMIT_SECONDS) {
                throw new MatchRefusedException("a time limit is " + MIN_TIME_LIMIT_SECONDS + " to "
                        + MAX_TIME_LIMIT_SECONDS + " s, not " + seconds);
            }
            definition = definition.withTimeLimitTicks(seconds * 20);
        }
        List<UUID> people = List.copyOf(new LinkedHashSet<>(who));
        List<Slot> slots = slots(definition);
        Map<UUID, MatchCrew.Post> posts;
        try {
            posts = MatchCrew.assign(people, preferred, definition, slots);
        } catch (IllegalArgumentException refused) {
            throw new MatchRefusedException(people.size() + " participants do not fit " + definition.seats()
                    + " seats: " + refused.getMessage());
        }
        int number = ++matches;
        long now = systems.now().tick();
        ScenarioContext context = new ScenarioContext(RUN_BASE + number, "match-" + number, systems, ledgered,
                new ScenarioStartRequest(arena.dimension(), arena.centre(), 0f, Optional.empty()), 0);
        MatchDefinition settled = definition;
        ScenarioRun run = new ScenarioRun(new StagingRun(settled, slots, staging), context, now);
        Match started = new Match(number, settled, people, slots, run, now, posts);
        context.audience(this::announceRaw);
        ledger.begin(number);
        try {
            run.begin();
        } catch (RuntimeException broken) {
            matches--;
            throw new MatchRefusedException("the match could not be staged: " + broken.getMessage());
        }
        match = started;
        resultsLedger.begin(started.id, started.originalPeople, now);
        for (UUID person : started.people) {
            resultsLedger.registerActor(ActorKeys.fromUuid(person), Optional.of(person), participants.name(person),
                    false, null);
        }
        logTransition(started, MatchState.IDLE, MatchState.STAGING, now, String.format(Locale.ROOT,
                "%s, %d ship(s) a side, time limit %d s, %d participant(s), arena %s, started by %s",
                settled.id(), settled.shipsPerSide(), settled.timeLimitTicks() / 20, people.size(), arena, operator));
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
            arenaLines(lines);
            if (!last.isEmpty()) {
                lines.add("Last: " + last);
            }
            tickCostLines(lines);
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
        lines.add("Arena: " + arena + "; crew tag " + crewTag());
        for (ScenarioShip ship : current.run.context().ships()) {
            Slot slot = current.byName.get(ship.name());
            long crew = slot == null ? 0 : current.crewOf.values().stream().filter(slot::equals).count();
            double depth = current.bounds.depth(ship.name());
            lines.add("  " + (slot == null ? "?" : slot.side().title()) + " " + ship + " " + standing(current, ship)
                    .status() + ", crew " + crew
                    + (current.sided.contains(ship.key()) ? "" : " (side not yet assigned)")
                    + (Double.isNaN(depth) ? "" : String.format(Locale.ROOT, ", %s %.0f m %s",
                            current.bounds.zone(ship.name()), Math.abs(depth), depth < 0 ? "outside" : "inside"))
                    + position(ship).map(at -> String.format(Locale.ROOT, ", at %.1f %.1f %.1f", at.x(), at.y(),
                            at.z())).orElse(""));
        }
        if (current.state == MatchState.STAGING) {
            current.run.currentStep().ifPresent(step -> lines.add("Staging: " + step.label() + " - "
                    + step.description()));
        }
        if (current.state == MatchState.LIVE && current.rule != null) {
            long left = current.rule.timeLimitTicks() - (now - current.liveSince);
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
        tickCostLines(lines);
        return lines;
    }

    private void tickCostLines(List<String> lines) {
        for (String cost : List.of(stagingCost, afterResetCost)) {
            if (!cost.isEmpty()) {
                lines.add(cost);
            }
        }
    }

    /** Extends the running match without changing repair windows or abandonment. */
    public List<String> extend(int seconds, String operator) {
        Match current = match;
        if (current == null || current.state != MatchState.LIVE || current.rule == null) {
            throw new MatchRefusedException("only a LIVE match can be extended");
        }
        long totalTicks = current.rule.timeLimitTicks() + seconds * 20L;
        if (seconds < 1 || totalTicks > MAX_TIME_LIMIT_SECONDS * 20L) {
            throw new MatchRefusedException("the extension must be at least 1 s and leave the total time limit at "
                    + "or below " + MAX_TIME_LIMIT_SECONDS + " s");
        }
        current.rule.extend(seconds * 20);
        LOGGER.info("match {}: {} extended the time limit by {} s to {} s", current.number, operator, seconds,
                totalTicks / 20);
        announce(current, "The operator extended the match by " + seconds + " s.");
        return List.of("Match " + current.number + " extended by " + seconds + " s.");
    }

    /** Whether the current match still owns the player's assignment. */
    public boolean hasParticipant(UUID player) {
        Match current = match;
        return current != null && current.people.contains(player);
    }

    /** Removes a player from the active roster and releases only their match-owned state. */
    public List<String> kick(UUID player, String operator) {
        Match current = match;
        if (current == null || current.state == MatchState.RESETTING || !current.people.remove(player)) {
            throw new MatchRefusedException("the player is not in a match that can remove them");
        }
        ActorKey actor = ActorKeys.fromUuid(player);
        TickStamp now = systems.now();
        current.crewOf.remove(player);
        current.roleOf.remove(player);
        current.aboard.remove(player);
        current.kitRefused.remove(player);
        current.respawned.remove(player);
        current.issued.remove(player);
        current.lastRoleRequest.remove(player);
        resultsLedger.alive(actor, false, now.tick());
        systems.sides().dismissCrew(actor);
        int problemsBefore = current.problems.size();
        guard(current, "close " + player + "'s station sessions", () -> systems.gateway().disconnect(actor, now));
        ScenarioStage.ObserverSnapshot before = current.boardedFrom.get(player);
        if (before != null) {
            guard(current, "return " + player + " to where they stood", () -> {
                returnPlayer(current, before);
                current.boardedFrom.remove(player);
            });
        }
        if (current.heldKits.contains(player)) {
            guard(current, "interrupt " + player + "'s repairs", () -> interruptRepairs(player));
            guard(current, "give " + player + " their inventory back", () -> {
                restoreInventory(current, player);
                current.heldKits.remove(player);
            });
        }
        if (current.heldModes.contains(player)) {
            guard(current, "give " + player + " their game mode back", () -> {
                restoreMode(current, player);
                current.heldModes.remove(player);
            });
        }
        String name = participants.name(player);
        LOGGER.info("match {}: {} removed {} from the active roster", current.number, operator, name);
        tellOne(current, player, "An operator removed you from " + current.title() + ".");
        String removed = name + " was removed from match " + current.number + ".";
        return current.problems.size() == problemsBefore ? List.of(removed)
                : List.of(removed, "Some player state could not be restored. Check the server log.");
    }

    /** Rechecks the configured arena while it is idle, or reports the last check during a match. */
    public List<String> arenaCheck() {
        if (match == null && sweep.done()) {
            arenaRefusal = checkArena();
        }
        List<String> lines = new ArrayList<>();
        arenaLines(lines);
        return lines;
    }

    /** Live stable ship IDs for operator completion. */
    public List<String> activeShipIds() {
        return systems.directory().activeShips().stream()
                .map(handle -> Long.toString(handle.ship().value())).toList();
    }

    // ------------------------------------------------------------------ the tick

    /**
     * Advances the match by one Voidcraft tick, in P3 after the station drain (where scenarios advance).
     *
     * @param drained this tick's station drain answers, which a setup engineer's presses read
     */
    public void tick(List<CommandAcknowledgement> drained) {
        Match current = match;
        // The storage flush can block on every dirty region in the dimension. Do not compete with ship
        // assembly or interrupt a countdown or a live battle to reclaim an earlier match's disk space.
        if (ledger.purging() && (current == null || current.state == MatchState.ENDED
                || current.state == MatchState.RESETTING)) {
            try {
                purgeShipyards();
            } catch (RuntimeException broken) {
                // The ledger could not be written: logged, and the purge is tried again; never thrown into the tick.
                faults++;
                LOGGER.error("match: the shipyard purge failed; it is tried again", broken);
            }
        }
        if (current == null) {
            if (!sweep.done() || arenaRefusal == null) {
                prepare();
            }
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
                // Best effort cleanup after a second fault. Return to IDLE with any leftover findings.
                LOGGER.error("match {}: the reset after a fault threw too", current.number, again);
                current.problems.add("reset threw: " + again);
                enterReset(current, systems.now().tick(), cause);
                finishReset(current, cause);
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
        if (current.state == MatchState.COUNTDOWN || current.state == MatchState.LIVE) {
            board(current);
        }
        if (current.state == MatchState.COUNTDOWN || current.state == MatchState.LIVE) {
            watchBounds(current, now);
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
                if (resultsLedger.problem().isPresent()) {
                    fail(current, resultsLedger.problem().orElseThrow());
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
                    watchdog(current, inState, current.rule.timeLimitTicks()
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
                retryDeletions(current);
                List<String> left = remainingShips(current);
                // The world-wide checks (every engine ship, every loaded entity) run once the ships are gone, and then
                // at most every RESET_CHECK_TICKS, not every tick.
                boolean check = left.isEmpty() && (inState % RESET_CHECK_TICKS == 0
                        || inState >= current.definition.resetWatchdogTicks());
                if (check) {
                    tidy(current);
                }
                if (check && leftovers(current, false).isEmpty()) {
                    finishReset(current, current.resetCause);
                } else if (inState >= current.definition.resetWatchdogTicks()) {
                    if (!left.isEmpty()) {
                        current.problems.add("still present after " + current.definition.resetWatchdogTicks()
                                + " ticks: " + String.join(", ", left));
                    }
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
        // Issue #664 (B6): the countdown starts every match ship clean. Whatever she touched while she was built and
        // settled ends with an explicit terminal state, and she settles from here as recovery, not as a crash.
        for (ShipKey ship : List.copyOf(current.sided)) {
            guard(current, "end the contact episodes of " + ship + " at the countdown",
                    () -> dev.voidcraft.bootstrap.collision.SoftContactGrants.matchStaged(ship));
        }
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
        resultsLedger.live(now);
        liveObserver.run();
        current.lastConnected = now;
        current.rule = new MatchOutcomeRule(now, current.definition.timeLimitTicks(),
                current.definition.repairWindowTicks());
        current.setupNanos = elapsedSince(current.startedNanos);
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
        int limit = current.rule == null ? current.definition.timeLimitTicks() : current.rule.timeLimitTicks();
        String definition = current.definition.id() + "; hulls=" + current.definition.sides()
                + "; countdown=" + current.definition.countdownTicks() + "; limit="
                + limit + "; repair=" + current.definition.repairWindowTicks()
                + "; results=" + current.definition.resultsTicks() + "; abandon="
                + current.definition.abandonTicks() + "; staging=" + current.definition.stagingWatchdogTicks()
                + "; reset=" + current.definition.resetWatchdogTicks();
        MatchResults frozen = resultsLedger.snapshot(boundedText(definition, 256), result.kind().name(),
                boundedText(result.cause(), 1024), result.winner().map(Enum::ordinal).orElse(-1), result.tick(),
                resultTimings(current, result.tick()), tickStats(current));
        // Arena eligibility is already authoritative match state; it is not a physical mission kill.
        List<MatchResults.ShipRow> ships = frozen.ships().stream().map(row ->
                row.status().equals("OPERATIONAL") && current.bounds.countedOut(row.name())
                        ? new MatchResults.ShipRow(row.index(), row.name(), row.side(), "OUT_OF_BOUNDS", row.totals())
                        : row).toList();
        current.report = new MatchResults(frozen.matchId(), frozen.definition(), frozen.outcome(), frozen.cause(),
                frozen.winner(), frozen.participants(), ships, frozen.actors(), frozen.sides(), frozen.awards(),
                frozen.timings(), frozen.ticks());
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

    private static MatchResults.Timings resultTimings(Match current, long endTick) {
        long setupTicks = (current.rule == null ? endTick : current.liveSince) - current.started;
        long liveTicks = current.rule == null ? 0 : endTick - current.liveSince;
        return new MatchResults.Timings(Math.max(0, setupTicks), Math.max(0, liveTicks), 0);
    }

    private static MatchResults.TickStats tickStats(Match current) {
        int count = current.tickSamples;
        if (count == 0) {
            return new MatchResults.TickStats(0, 0, 0, 0, 0);
        }
        long[] sorted = current.liveTickNanos;
        Arrays.sort(sorted, 0, count);
        return new MatchResults.TickStats(count, percentile(sorted, count, 50), percentile(sorted, count, 95),
                percentile(sorted, count, 99), sorted[count - 1]);
    }

    private static long percentile(long[] sorted, int count, int percentile) {
        int rank = (int) ((count * (long) percentile + 99) / 100);
        return sorted[rank - 1];
    }

    private static long elapsedSince(long startedNanos) {
        return Math.max(0, System.nanoTime() - startedNanos);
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
        logTransition(current, current.state, to, now, why);
        current.state = to;
        current.stateSince = now;
    }

    private static void logTransition(Match current, MatchState from, MatchState to, long now, String why) {
        LOGGER.info("match {}: {} -> {} ({}) event=match_state matchId={} from={} to={} tick={}",
                current.number, from, to, why.replace('\r', ' ').replace('\n', ' '), current.id, from, to, now);
    }

    // ------------------------------------------------------------------ the reset

    /**
     * Gives back everything the match took, at once and every part of it whatever another part does: its crews'
     * seats, its scoped claims, its ships, pads and force-loads newest first, and its participants' game modes.
     * The match then waits in {@code RESETTING} until its ships are gone from the directory.
     */
    private void beginReset(Match current, String cause) {
        long now = systems.now().tick();
        guard(current, "freeze match results", () -> publishResults(current));
        enterReset(current, now, cause);
        release(current);
    }

    private void enterReset(Match current, long now, String cause) {
        if (current.state != MatchState.RESETTING) {
            long began = System.nanoTime();
            if (current.setupNanos < 0) {
                current.setupNanos = Math.max(0, began - current.startedNanos);
            }
            current.resetSince = now;
            current.resetStartedNanos = began;
            transition(current, MatchState.RESETTING, now, cause);
            // Issue #473: the deleted ships' chunks unload in the ticks that follow, whoever they then belong to.
            resetMatch = current.number;
            afterReset = new TickCosts();
        }
        current.resetCause = cause;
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
        // Issue #664 (B6): the reset ends every open contact episode of the match's ships with an explicit terminal
        // state before they are deleted, so nothing is charged for the cleanup.
        for (ShipKey ship : List.copyOf(current.sided)) {
            guard(current, "end the contact episodes of " + ship,
                    () -> dev.voidcraft.bootstrap.collision.SoftContactGrants.matchStaged(ship));
        }
        current.sided.clear();
        dev.voidcraft.bootstrap.ownership.SurvivalOwnershipHost.matchEnded();
        guard(current, "stand the crews down", () -> ctx.crew().standDown(systems.now()));
        guard(current, "revoke scoped claims", () -> systems.protection().scoped().revokeScope(ctx.scope()));
        current.problems.addAll(ctx.resources().releaseAll());
        guard(current, "close the staging run", run::cleaned);
        // Issue #315: every entity the match owns (#336's crew) goes with it.
        guard(current, "remove the match's crew entities",
                () -> current.crewRemoved += stage.removeTaggedEntities(CREW_TAG, Optional.empty()));
        // Issue #316: everyone goes back where they stood before they were boarded, with their own inventory and
        // without one match item.
        for (Map.Entry<UUID, ScenarioStage.ObserverSnapshot> boarded : current.boardedFrom.entrySet()) {
            guard(current, "return " + boarded.getKey() + " to where they stood",
                    () -> returnPlayer(current, boarded.getValue()));
        }
        current.boardedFrom.clear();
        current.aboard.clear();
        // A repair in flight is refunded now, into the kit, so the refund is taken back with it rather than landing in
        // the inventory given back.
        for (UUID person : current.heldKits) {
            guard(current, "interrupt " + person + "'s repairs", () -> interruptRepairs(person));
        }
        for (UUID person : current.heldKits) {
            guard(current, "give " + person + " their inventory back", () -> restoreInventory(current, person));
        }
        current.heldKits.clear();
        for (UUID person : current.heldModes) {
            guard(current, "give " + person + " their game mode back", () -> restoreMode(current, person));
        }
        current.heldModes.clear();
    }

    private void returnPlayer(Match current, ScenarioStage.ObserverSnapshot snapshot) {
        if (!stage.returnPlayerAcross(snapshot)) {
            LOGGER.info("match {}: {} could not be returned immediately", current.number, snapshot.player());
        }
    }

    private void interruptRepairs(UUID person) {
        systems.repairs().interruptActor(ActorKeys.fromUuid(person),
                dev.voidcraft.model.repair.RepairFaultCode.INTERRUPTED);
    }

    private void restoreInventory(Match current, UUID person) {
        if (!participants.restoreInventory(person)) {
            LOGGER.info("match {}: {}'s inventory is given back when they rejoin or respawn", current.number, person);
        }
    }

    private void restoreMode(Match current, UUID person) {
        if (!participants.restoreGameMode(person)) {
            LOGGER.info("match {}: {}'s game mode is given back when they rejoin", current.number, person);
        }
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
        guard(current, "release match resources", () -> release(current));
        verifyClean(current);
        long now = systems.now().tick();
        long resetNanos = elapsedSince(current.resetStartedNanos);
        transition(current, MatchState.IDLE, now, cause);
        last = "match " + current.number + " " + (current.result == null ? "reset" : current.result.describe());
        writeFinalRecord(current, now, resetNanos);
        lastProblems = List.copyOf(current.problems);
        resultsLedger.clear();
        match = null;
        if (lastProblems.isEmpty()) {
            announce(current, "Reset complete; the arena is clean and the server is ready for the next match.");
        } else {
            LOGGER.warn("match {}: reset left {}", current.number, lastProblems);
            announce(current, "Reset finished with " + lastProblems.size() + " problem(s): "
                    + String.join("; ", lastProblems));
        }
    }

    private void writeFinalRecord(Match current, long now, long resetNanos) {
        MatchResults report = current.report;
        if (report == null) {
            // A broken combat ledger still leaves an operator a match ID, outcome and health measurements.
            MatchResult result = current.result == null
                    ? new MatchResult(MatchResult.Kind.FAILED, Optional.empty(), current.resetCause, now)
                    : current.result;
            report = new MatchResults(current.id, boundedText(current.definition.id(), 256), result.kind().name(),
                    boundedText(result.cause(), 1024), result.winner().map(Enum::ordinal).orElse(-1),
                    current.originalPeople, List.of(), List.of(), List.of(), List.of(),
                    resultTimings(current, result.tick()), tickStats(current));
        }
        MatchResults.Health health = new MatchResults.Health(current.setupNanos, resetNanos,
                current.cantKeepUpCount, report.participants().size(), current.leftoverFindings);
        MatchResults.Timings timings = new MatchResults.Timings(report.timings().setupTicks(),
                report.timings().liveTicks(), Math.max(0, now - current.resetSince));
        MatchResults finalRecord = new MatchResults(report.matchId(), report.definition(), report.outcome(),
                report.cause(), report.winner(), report.participants(), report.ships(), report.actors(),
                report.sides(), report.awards(), timings, report.ticks(), Optional.of(health));
        guard(current, "write final match record", () -> resultSink.accept(finalRecord));
        LOGGER.info("match_health {}", MatchRecordCodec.healthSummary(finalRecord));
    }

    /** Gives back everything because the server is stopping. Best effort: the world is saving. */
    public void shutdown() {
        closeAfterReset();
        Match current = match;
        if (current == null) {
            return;
        }
        if (current.result == null) {
            current.result = new MatchResult(MatchResult.Kind.ABORTED, Optional.empty(), "the server stopped",
                    systems.now().tick());
        }
        guard(current, "freeze match results", () -> publishResults(current));
        enterReset(current, systems.now().tick(), "the server stopped");
        finishReset(current, "the server stopped");
    }

    // ------------------------------------------------------------------ the arena and the crash sweep (Issue #315)

    /**
     * The idle tick's work until the first match may start: the crash sweep, then the arena's one check. Neither
     * runs again once done, so an idle runtime's tick is back to one field read.
     */
    private void prepare() {
        try {
            if (!sweep.done()) {
                sweep.tick();
                return;
            }
            if (arenaRefusal == null) {
                arenaRefusal = checkArena();
                if (arenaRefusal.isPresent()) {
                    LOGGER.error("match arena refused: {} ({}); /vcmatch start is refused until it is fixed", arena,
                            arenaRefusal.orElseThrow());
                } else {
                    LOGGER.info("match arena ready: {}", arena);
                }
            }
        } catch (RuntimeException broken) {
            faults++;
            LOGGER.error("match: preparing the arena threw", broken);
            sweep.finishAfterFault(broken);
            if (arenaRefusal == null) {
                arenaRefusal = Optional.of("checking it threw " + broken);
            }
        }
    }

    /**
     * Checks the fixed arena once (ADR-0124 D1): its dimension is loaded, its volume fits the build height, no space
     * content and no shipyard lies in it, and every definition's ships fit inside it, clear of its edge warning and of
     * each other.
     */
    private Optional<String> checkArena() {
        Optional<ScenarioStage.BuildLimits> limits = stage.buildLimits(arena.dimension());
        if (limits.isEmpty()) {
            return Optional.of("ARENA_DIMENSION_MISSING: " + arena.dimension() + " is not loaded on this server");
        }
        BlockRegion volume = arena.volume();
        if (!stage.withinWorldBorder(arena.dimension(), volume)) {
            return Optional.of("ARENA_OUTSIDE_WORLD_BORDER: the arena must fit the current border");
        }
        if (volume.min().y() < limits.orElseThrow().minY() + 4 || volume.max().y() >= limits.orElseThrow().maxY() - 4) {
            return Optional.of("ARENA_OUTSIDE_BUILD_HEIGHT: y " + volume.min().y() + " to " + volume.max().y()
                    + " leaves " + arena.dimension() + "'s build range " + limits.orElseThrow().minY() + " to "
                    + (limits.orElseThrow().maxY() - 1) + " less a 4 m margin");
        }
        if (stage.touchesShipyard(arena.dimension(), volume.min().x(), volume.min().z(), volume.max().x(),
                volume.max().z())) {
            return Optional.of("ARENA_IN_SHIPYARD: the volume reaches into the physics engine's shipyard");
        }
        Optional<String> content = stage.reservedContent(arena.dimension(), volume);
        if (content.isPresent()) {
            return Optional.of("ARENA_HOLDS_CONTENT: " + content.orElseThrow() + " would be built inside it");
        }
        for (int perSide = 1; perSide <= MatchDefinition.MAX_SHIPS_PER_SIDE; perSide++) {
            MatchDefinition definition;
            try {
                definition = definitions.apply(perSide);
            } catch (IllegalArgumentException notOffered) {
                continue;
            }
            Optional<String> misfit = MatchSpawnLayout.misfit(arena, MatchSpawnLayout.of(arena, definition));
            if (misfit.isPresent()) {
                return Optional.of("ARENA_TOO_SMALL for " + perSide + " ship(s) a side: " + misfit.orElseThrow());
            }
        }
        return Optional.empty();
    }

    private void arenaLines(List<String> lines) {
        lines.add("Arena: " + arena + (arenaRefusal == null ? " (not yet checked)"
                : arenaRefusal.map(why -> " REFUSED: " + why).orElse(" (ready)")));
        lines.add("Crash sweep: " + (sweep.done() ? sweepSummary : "running"));
        int engine = stage.engineShipCount();
        lines.add("Engine ships: " + (engine < 0 ? "?" : Integer.toString(engine)) + ", named " + SHIP_PREFIX + "*: "
                + stage.engineShipsNamedWithPrefix(SHIP_PREFIX).size() + "; crew entities: "
                + stage.countTaggedEntities(CREW_TAG));
        MatchArenaLedger.Snapshot held = ledger.snapshot();
        lines.add("Ledger: " + held.ships().size() + " ship(s), " + held.chunkCount() + " forced chunk(s), "
                + held.keys().size() + " key(s)");
        lines.add("Shipyards: " + held.purges().size() + " to purge; " + shipyardsPurged + " purged since start ("
                + regionFilesPurged + " region file(s), " + bytesPurged + " bytes)");
    }

    /**
     * Deletes the saved chunks of every deleted match ship's shipyard the ledger lists (ADR-0124 D7), at most once a
     * second while idle, ended or resetting: Valkyrien Skies never reuses a shipyard claim, so without this the
     * save grows by each deleted ship's region files. Claims stay in the ledger during staging, countdown and live
     * play. A claim with a chunk still loaded waits for the next try; one the stage cannot purge is dropped with a
     * warning rather than tried for ever.
     */
    private void purgeShipyards() {
        if (++purgeTicks < PURGE_PERIOD_TICKS) {
            return;
        }
        purgeTicks = 0;
        for (ScenarioStage.ShipyardClaim claim : ledger.pendingPurges()) {
            ScenarioStage.Purge purge;
            try {
                purge = stage.purgeShipyard(claim);
            } catch (RuntimeException broken) {
                faults++;
                LOGGER.error("match: purging the saved shipyard {} threw; it is tried again", claim, broken);
                continue;
            }
            switch (purge.status()) {
                case PURGED -> {
                    shipyardsPurged++;
                    regionFilesPurged += purge.files();
                    bytesPurged += purge.bytes();
                    LOGGER.info("match: purged the deleted ship's saved shipyard {}: {}", claim, purge.detail());
                    ledger.purged(claim);
                }
                case UNSUPPORTED -> {
                    LOGGER.warn("match: the saved shipyard {} cannot be purged ({}); it is left in the save", claim,
                            purge.detail());
                    ledger.purged(claim);
                }
                case WAITING -> { }
            }
        }
    }

    /**
     * Tells the crash sweep how many per-ship record files the composition root removed for a dead match's ships
     * before any store loaded them, for its summary line.
     *
     * @param files how many
     */
    public void recordsPrunedAtBoot(int files) {
        this.recordsPrunedAtBoot = files;
    }

    /**
     * The tag the current match's crew carry beside {@link #CREW_TAG}; entities with the generic tag and not this one
     * belong to no match that is running, and the entity guard removes them as they load.
     *
     * @return the tag, while a match holds the server; the session's own otherwise, which no entity carries
     */
    public String crewTag() {
        Match current = match;
        // A resetting match owns no crew any more: its tag stops sparing them, so the entity guard removes any that
        // load while it resets.
        return "voidcraft.match." + session + "." + (current == null || current.state == MatchState.RESETTING ? 0
                : current.number);
    }

    /**
     * What the crash sweep does on the first ticks of a server (ADR-0124 D5), before any match may start: deletes
     * every ship the ledger lists and every ship named with {@link #SHIP_PREFIX}, retrying each a bounded number of
     * times; removes every entity carrying {@link #CREW_TAG}, again each tick for a grace while the listed chunks'
     * entities load; removes the durable records of the listed keys no live ship holds; releases the listed chunks
     * still forced; logs what it removed in one line; and empties the ledger.
     */
    private final class CrashSweep {
        private final Optional<MatchArenaLedger.Snapshot> left;
        private final Map<Long, Integer> attempts = new LinkedHashMap<>();
        private final List<String> undeletable = new ArrayList<>();
        private final List<String> deleted = new ArrayList<>();
        private final List<Long> stillThere = new ArrayList<>();
        private boolean started;
        private boolean done;
        private int ticks;
        private int entities;
        private int chunks;

        CrashSweep(Optional<MatchArenaLedger.Snapshot> left) {
            this.left = left;
        }

        boolean done() {
            return done;
        }

        void tick() {
            if (!started) {
                started = true;
                left.ifPresent(found -> LOGGER.warn("match crash sweep: the last server stopped holding match {}: {}"
                        + " ship(s), {} forced chunk(s), {} key(s)", found.match(), found.ships().size(),
                        found.chunkCount(), found.keys().size()));
                left.ifPresent(found -> found.ships().keySet().forEach(id -> attempts.put(id, 0)));
                for (long id : stage.engineShipsNamedWithPrefix(SHIP_PREFIX)) {
                    attempts.putIfAbsent(id, 0);
                }
            }
            ticks++;
            for (Map.Entry<Long, Integer> each : List.copyOf(attempts.entrySet())) {
                long id = each.getKey();
                ScenarioStage.PlateTicket ticket = new ScenarioStage.PlateTicket(id, 0, 0, 0);
                Optional<ScenarioStage.ShipyardClaim> claim = stage.shipyardOf(ticket);
                boolean gone = stage.deleteShip(ticket);
                if (gone) {
                    claim.ifPresent(ledger::purge);
                    attempts.remove(id);
                    deleted.add("engine ship " + id + left.map(found -> found.ships().get(id)).filter(Objects::nonNull)
                            .map(name -> " (" + name + ")").orElse(""));
                } else if (each.getValue() + 1 >= DELETE_ATTEMPTS) {
                    attempts.remove(id);
                    stillThere.add(id);
                    undeletable.add("MATCH_SHIP_UNDELETABLE: engine ship " + id + " is still present after "
                            + DELETE_ATTEMPTS + " deletions");
                } else {
                    attempts.put(id, each.getValue() + 1);
                }
            }
            if (ticks == 1 || ticks % (2 * RESET_CHECK_TICKS) == 0) {
                entities += stage.removeTaggedEntities(CREW_TAG, Optional.empty());
            }
            boolean grace = left.isPresent() && ticks < SWEEP_ENTITY_GRACE_TICKS;
            if (!attempts.isEmpty() || grace) {
                return;
            }
            entities += stage.removeTaggedEntities(CREW_TAG, Optional.empty());
            left.ifPresent(found -> {
                for (Map.Entry<DimensionKey, java.util.Set<Long>> listed : found.chunks().entrySet()) {
                    java.util.Set<Long> stillForced = new LinkedHashSet<>(stage.forcedChunks(listed.getKey()));
                    List<Long> release = listed.getValue().stream().filter(stillForced::contains).toList();
                    if (!release.isEmpty()) {
                        stage.release(new ScenarioStage.ForcedChunks(listed.getKey(), release));
                        chunks += release.size();
                    }
                }
            });
            finish();
        }

        void finishAfterFault(RuntimeException broken) {
            if (!done) {
                undeletable.add("the sweep threw " + broken);
                finish();
            }
        }

        private void finish() {
            done = true;
            sweepSummary = String.format(Locale.ROOT, "%s: deleted %d ship(s)%s, released %d forced chunk(s),"
                    + " removed %d crew entit%s and %d per-ship record file(s)%s",
                    left.isPresent() ? "match " + left.orElseThrow().match() + " was left by the last server"
                            : "nothing was left by the last server", deleted.size(),
                    deleted.isEmpty() ? "" : " [" + String.join(", ", deleted) + "]", chunks, entities,
                    entities == 1 ? "y" : "ies", recordsPrunedAtBoot,
                    undeletable.isEmpty() ? "" : "; LEFT: " + String.join("; ", undeletable));
            try {
                // The ledger keeps only what is still there, so the next reset and the next boot's sweep try again.
                ledger.swept(stillThere);
            } catch (RuntimeException unwritable) {
                LOGGER.error("match crash sweep: could not rewrite the ledger", unwritable);
            }
            if (undeletable.isEmpty()) {
                LOGGER.info("match crash sweep: {}", sweepSummary);
            } else {
                LOGGER.error("match crash sweep: {}", sweepSummary);
            }
        }
    }

    // ------------------------------------------------------------------ bounds (Issue #315)

    /**
     * Reads where every match ship stands against the play volume, at most four frame reads a tick, and tells her
     * crew (and only her crew) as she nears the edge or leaves it; outside past the grace, she is out of the fight
     * until she is back ({@link #standing(Match, ScenarioShip)}), which everyone is told.
     */
    private void watchBounds(Match current, long now) {
        for (ScenarioShip ship : current.run.context().ships()) {
            Optional<WorldPoint> at = position(ship);
            if (at.isEmpty()) {
                continue;
            }
            MatchBounds.Change change = current.bounds.read(ship.name(), at.orElseThrow(), now);
            Slot slot = current.byName.get(ship.name());
            switch (change) {
                case NEARING_EDGE -> tellCrew(current, slot, ship.name() + " is within " + arena.edgeWarning()
                        + " m of the arena's edge.");
                case LEFT -> {
                    LOGGER.info("match {}: {} left the arena at {}", current.number, ship.name(), at.orElseThrow());
                    tellCrew(current, slot, ship.name() + " has LEFT the arena: back inside within "
                            + arena.outOfBoundsTicks() / 20 + " s or she is out of the fight.");
                }
                case COUNTED_OUT -> {
                    LOGGER.info("match {}: {} counted out after {} ticks outside the arena", current.number,
                            ship.name(), arena.outOfBoundsTicks());
                    announce(current, (slot == null ? "" : slot.side().title() + "'s ") + ship.name()
                            + " is OUT of the fight: outside the arena for " + arena.outOfBoundsTicks() / 20 + " s");
                }
                case RETURNED -> {
                    LOGGER.info("match {}: {} is back inside the arena", current.number, ship.name());
                    tellCrew(current, slot, ship.name() + " is back inside the arena.");
                }
                case NONE -> { }
            }
            MatchBounds.Zone zone = current.bounds.zone(ship.name());
            if (zone != MatchBounds.Zone.INSIDE && (change != MatchBounds.Change.NONE || now % 20 == 0)) {
                systems.alerts().raise(ship.key(), ShipAlertKind.ARENA_BOUNDARY, Optional.empty(),
                        zone == MatchBounds.Zone.OUTSIDE ? AlertLevel.CRITICAL : AlertLevel.CAUTION, systems.now());
            }
        }
    }

    /** A match ship's plate centre in the world, which every match hull is built round. */
    private Optional<WorldPoint> position(ScenarioShip ship) {
        var handle = systems.directory().resolve(ship.key());
        if (!handle.isAvailable()) {
            return Optional.empty();
        }
        var frame = systems.state().frameOf(handle.orElseThrow());
        return frame.isAvailable() ? Optional.of(frame.orElseThrow().toWorld(ship.plateCentre().centreInModel()))
                : Optional.empty();
    }

    private void tellCrew(Match current, Slot slot, String line) {
        LOGGER.info("[{}] to {}'s crew: {}", current.title(), slot == null ? "?" : slot.name(), line);
        for (Map.Entry<UUID, Slot> member : current.crewOf.entrySet()) {
            if (member.getValue().equals(slot)) {
                tellOne(current, member.getKey(), "[" + current.title() + "] " + line);
            }
        }
    }

    // ------------------------------------------------------------------ the reset's checks (Issue #315)

    /**
     * Asks the engine again to delete every ship the ledger still lists, one ask a tick, up to {@link #DELETE_ATTEMPTS}
     * times each; one still there after that is named as left behind, and stays in the ledger for the crash sweep.
     */
    private void retryDeletions(Match current) {
        for (Map.Entry<Long, String> listed : ledger.snapshot().ships().entrySet()) {
            long id = listed.getKey();
            int tried = current.deleteAttempts.getOrDefault(id, 0);
            if (tried >= DELETE_ATTEMPTS) {
                continue;
            }
            current.deleteAttempts.put(id, tried + 1);
            boolean gone;
            try {
                gone = ledgered.deleteShip(new ScenarioStage.PlateTicket(id, 0, 0, 0));
            } catch (RuntimeException broken) {
                LOGGER.error("match {}: deleting engine ship {} threw", current.number, id, broken);
                gone = false;
            }
            if (gone) {
                LOGGER.info("match {}: engine ship {} ({}) deleted on attempt {}", current.number, id,
                        listed.getValue(), tried + 1);
                // The first deletion's problem is answered: she is gone.
                current.problems.removeIf(problem -> problem.contains("@v[id=" + id + "]"));
            } else if (tried + 1 >= DELETE_ATTEMPTS) {
                current.problems.add("MATCH_SHIP_UNDELETABLE: engine ship " + id + " (" + listed.getValue()
                        + ") is still present after " + DELETE_ATTEMPTS + " deletions; the next boot's sweep tries"
                        + " again");
            }
        }
    }

    /**
     * What the reset can still give back by itself once its ships are gone: crew entities that loaded since it began,
     * and chunks the ledger lists that are still forced (a release that failed, or an earlier match's).
     */
    private void tidy(Match current) {
        guard(current, "remove crew entities that loaded during the reset",
                () -> current.crewRemoved += stage.removeTaggedEntities(CREW_TAG, Optional.empty()));
        guard(current, "release the chunks the ledger still lists", () -> {
            for (Map.Entry<DimensionKey, java.util.Set<Long>> listed : ledger.snapshot().chunks().entrySet()) {
                java.util.Set<Long> forcedNow = new LinkedHashSet<>(stage.forcedChunks(listed.getKey()));
                List<Long> still = listed.getValue().stream().filter(forcedNow::contains).toList();
                if (!still.isEmpty()) {
                    ledgered.release(new ScenarioStage.ForcedChunks(listed.getKey(), still));
                }
                List<Long> gone = listed.getValue().stream().filter(chunk -> !forcedNow.contains(chunk)).toList();
                if (!gone.isEmpty()) {
                    ledger.released(listed.getKey(), gone);
                }
            }
        });
    }

    /**
     * What the match still holds of the world: ships named for it, chunks it forced, crew entities, and durable
     * records of its ships.
     *
     * @param current the match
     * @param verbose whether to name each leftover, or only say there is one
     * @return one line per kind of leftover, empty when the world is clean
     */
    private List<String> leftovers(Match current, boolean verbose) {
        List<String> left = new ArrayList<>();
        List<Long> named = stage.engineShipsNamedWithPrefix(SHIP_PREFIX + current.number + "-");
        if (!named.isEmpty()) {
            left.add(named.size() + " engine ship(s) still named for the match: " + named);
        }
        MatchArenaLedger.Snapshot held = ledger.snapshot();
        for (Map.Entry<DimensionKey, java.util.Set<Long>> chunks : held.chunks().entrySet()) {
            java.util.Set<Long> forcedNow = new LinkedHashSet<>(stage.forcedChunks(chunks.getKey()));
            long still = chunks.getValue().stream().filter(forcedNow::contains).count();
            if (still > 0) {
                left.add(still + " chunk(s) the match forced are still forced in " + chunks.getKey());
            }
        }
        int crew = stage.countTaggedEntities(CREW_TAG);
        if (crew > 0) {
            left.add(crew + " crew entit" + (crew == 1 ? "y" : "ies") + " still in the world");
        }
        for (ScenarioShip ship : current.run.context().ships()) {
            List<String> files = records.recordsOf(ship.key());
            if (!files.isEmpty()) {
                left.add(ship.name() + " (" + ship.key() + ") still has " + files.size() + " per-ship record(s)"
                        + (verbose ? ": " + files : ""));
            }
        }
        return left;
    }

    /**
     * Asserts the arena is clean before the match returns to IDLE (ADR-0124 D5): no ship, no forced chunk, no crew
     * entity and no per-ship record of the match is left. What is left is one of the reset's problems, logged and
     * shown by {@code /vcmatch status}; the ledger is emptied only when nothing is, so a crash after an unclean reset
     * still finds it.
     */
    private void verifyClean(Match current) {
        List<String> left;
        try {
            left = leftovers(current, true);
        } catch (RuntimeException broken) {
            current.problems.add("could not check the arena is clean: " + broken);
            return;
        }
        int heldShips = ledger.snapshot().ships().size();
        if (heldShips != 0) {
            left.add("arena ledger still tracks " + heldShips + " ship(s)");
        }
        current.leftoverFindings = left.stream().limit(MatchResults.Health.MAX_LEFTOVER_FINDINGS)
                .map(finding -> boundedText(finding, MatchResults.Health.MAX_FINDING_BYTES)).toList();
        if (left.isEmpty()) {
            try {
                ledger.clear();
            } catch (RuntimeException unwritable) {
                current.problems.add("could not empty the arena ledger: " + unwritable.getMessage());
                return;
            }
            LOGGER.info("match {}: reset verified clean: 0 ships, 0 forced chunks, 0 crew entities ({} removed),"
                    + " 0 per-ship records", current.number, current.crewRemoved);
        } else {
            left.forEach(line -> current.problems.add("ARENA_NOT_CLEAN: " + line));
        }
    }

    // ------------------------------------------------------------------ reading the ships

    private List<MatchOutcomeRule.Standing> standings(Match current) {
        List<MatchOutcomeRule.Standing> ships = new ArrayList<>(current.slots.size());
        for (ScenarioShip ship : current.run.context().ships()) {
            Slot slot = current.byName.get(ship.name());
            if (slot != null) {
                MatchOutcomeRule.Standing read = standing(current, ship);
                ships.add(new MatchOutcomeRule.Standing(ship.name(), slot.side(), read.status(), read.cause()));
            }
        }
        return ships;
    }

    /**
     * A ship's standing in the match: her ADR-0121 status, except that an operational ship counted out for being
     * outside the arena (Issue #315) stands as mission-killed until she is back inside.
     */
    private MatchOutcomeRule.Standing standing(Match current, ScenarioShip ship) {
        MatchOutcomeRule.Standing read = standing(ship);
        if (read.status() == ShipCombatStatus.OPERATIONAL && current.bounds.countedOut(ship.name())) {
            return new MatchOutcomeRule.Standing(ship.name(), read.side(), ShipCombatStatus.MISSION_KILLED,
                    "outside the arena for more than " + arena.outOfBoundsTicks() / 20 + " s");
        }
        return read;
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
            resultsLedger.onCombatStatusChanged(change);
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
     * Observes vanilla's last overload-warning marker at the start of every server tick. Vanilla advances the marker
     * when the run loop emits its "Can't keep up!" warning, so one warning counts once across all match phases.
     */
    public void recordOverloadWarning(long warningMarker) {
        if (warningMarker != lastOverloadWarning && match != null) {
            match.cantKeepUpCount++;
        }
        lastOverloadWarning = warningMarker;
    }

    /**
     * The wall time of one whole server tick from its start to the end of Voidcraft's end-of-tick work. Ticks that
     * end in LIVE go into the match health distribution. A tick that began in STAGING also counts toward #313's
     * budget of 1,000 ms for every staging tick, and the worst is logged on the tick staging ends. The ticks from a
     * reset to the next match have that budget too (Issue #473), and their worst is logged when it starts, when the
     * server stops, or after {@value #AFTER_RESET_TICKS} of them.
     *
     * @param cost what the tick cost
     */
    public void recordWholeTick(ServerTickCost cost) {
        long nanos = cost.wallNanos();
        Match current = match;
        if (current != null) {
            current.lastTickNanos = nanos;
        }
        if (current != null && current.state == MatchState.LIVE) {
            // Preserve every LIVE sample, including an operator-extended match, using one primitive per tick.
            if (current.tickSamples == current.liveTickNanos.length) {
                current.liveTickNanos = Arrays.copyOf(current.liveTickNanos, current.liveTickNanos.length * 2);
            }
            current.liveTickNanos[current.tickSamples++] = Math.max(0, nanos);
        }
        if (afterReset != null) {
            measureAfterReset(current, cost);
        }
        if (current == null || !current.stagingTick) {
            return;
        }
        current.stagingTick = false;
        // A plate is assembled by the engine's own assembler as its step is entered (ScenarioBuild.ship): one call
        // Voidcraft cannot split across ticks, so it is reported apart from the work Voidcraft schedules.
        List<String> entered = current.run.enteredLastTick();
        boolean assembly = entered.stream().anyMatch(label -> label.endsWith("-assemble"));
        (assembly ? current.assemblyTicks : current.ownTicks).add(cost, systems.now().tick(),
                () -> entered.isEmpty()
                        ? "in " + current.run.currentStep().map(step -> step.label()).orElse(current.state.name())
                        : "entering " + String.join(",", entered));
        if (current.state != MatchState.STAGING) {
            stagingCost = "match " + current.number + " staging whole server tick: n="
                    + (current.ownTicks.count() + current.assemblyTicks.count()) + " max="
                    + TickCosts.milliseconds(Math.max(current.ownTicks.worstNanos(),
                            current.assemblyTicks.worstNanos()))
                    + "; without a plate assembly " + current.ownTicks.describeWorst()
                    + "; with one " + current.assemblyTicks.describeWorst();
            LOGGER.info(stagingCost);
        }
    }

    private void measureAfterReset(Match current, ServerTickCost cost) {
        if (current != null && current.stagingTick) {
            // The next match started between two ticks, and this one is wholly its own.
            closeAfterReset();
            return;
        }
        afterReset.add(cost, systems.now().tick(),
                () -> "in " + (current == null ? MatchState.IDLE : current.state).name());
        boolean nextMatch = current != null && current.number != resetMatch;
        if (nextMatch || afterReset.count() >= AFTER_RESET_TICKS) {
            closeAfterReset();
        }
    }

    private void closeAfterReset() {
        TickCosts ticks = afterReset;
        afterReset = null;
        if (ticks != null && ticks.count() > 0) {
            afterResetCost = "match " + resetMatch + " after its reset whole server tick: n=" + ticks.count() + " "
                    + ticks.describeWorst();
            LOGGER.info(afterResetCost);
        }
    }

    // ------------------------------------------------------------------ sides and crew (Issue #314)

    // ------------------------------------------------------------------ seats, boarding and kits (Issue #316)

    /**
     * Puts every connected participant who is not at their console there: their console's standing cell, a blueprint
     * cell, made ship-local by her hull origin and a world point by her frame this tick (ADR-0143 D3), so a moving hull
     * takes them with her. Only those not yet aboard are looked at, so once everyone is boarded a tick reads nothing.
     */
    private void board(Match current) {
        if (current.aboard.size() == current.crewOf.size()) {
            return;
        }
        ScenarioReadouts readouts = new ScenarioReadouts(systems);
        for (Map.Entry<UUID, Slot> member : current.crewOf.entrySet()) {
            UUID person = member.getKey();
            if (current.aboard.contains(person) || !online(person)) {
                continue;
            }
            try {
                boardOne(current, readouts, person, member.getValue());
            } catch (RuntimeException broken) {
                // One participant who cannot be boarded is logged and tried again; the match goes on.
                LOGGER.error("match {}: could not board {}", current.number, person, broken);
            }
        }
    }

    private void boardOne(Match current, ScenarioReadouts readouts, UUID person, Slot slot) {
        ScenarioShip ship = current.run.context().ships().stream()
                .filter(candidate -> candidate.name().equals(slot.name())).findFirst().orElse(null);
        if (ship == null) {
            return;
        }
        Optional<ShipFrame> frame = readouts.frame(ship);
        if (frame.isEmpty()) {
            return;
        }
        MatchRole role = current.roleOf.get(person);
        MatchSeats.Seat seat = MatchSeats.seat(slot.hull(), role);
        WorldPoint feet = MatchSeats.feet(frame.orElseThrow(), ship, seat);
        WorldPoint console = MatchSeats.console(frame.orElseThrow(), ship, seat);
        Optional<ScenarioStage.ObserverSnapshot> before = stage.boardPlayerAcross(person, arena.dimension(), feet,
                console);
        if (before.isEmpty()) {
            return;
        }
        current.boardedFrom.putIfAbsent(person, before.orElseThrow());
        current.aboard.add(person);
        // The kit is issued aboard, never where they stood: nothing of it is ever outside the arena (ADR-0143 D4).
        issueKit(current, person, role);
        LOGGER.info(String.format(Locale.ROOT, "match %d: %s boarded %s at her %s console: feet %.2f %.2f %.2f,"
                + " console %.2f %.2f %.2f", current.number, person, slot.name(), role.title(), feet.x(), feet.y(),
                feet.z(), console.x(), console.y(), console.z()));
        tellOne(current, person, "[" + current.title() + "] You are at " + slot.name() + "'s " + role.title()
                + " console. /crew role <seat> moves you to a free one.");
    }

    /**
     * Issues a participant their seat's kit: the whole kit the first time and after a respawn, in place of their own
     * inventory; after a seat change, only what the new seat carries that they were never issued, so a change never
     * refills what they used.
     */
    private void issueKit(Match current, UUID person, MatchRole role) {
        if (current.kitRefused.contains(person)) {
            return;
        }
        List<KitItem> kit = MatchKit.of(role);
        boolean whole = !current.heldKits.contains(person) | current.respawned.remove(person);
        if (whole) {
            if (participants.holdInventory(person, kit)) {
                current.heldKits.add(person);
                Map<String, Integer> given = new LinkedHashMap<>();
                kit.forEach(item -> given.merge(item.id(), item.count(), Math::max));
                current.issued.put(person, given);
            } else {
                current.kitRefused.add(person);
                LOGGER.warn("match {}: {}'s inventory could not be held; no kit until they reconnect", current.number,
                        person);
            }
            return;
        }
        Map<String, Integer> given = current.issued.computeIfAbsent(person, key -> new LinkedHashMap<>());
        List<KitItem> more = new ArrayList<>();
        for (KitItem item : kit) {
            int owed = item.count() - given.getOrDefault(item.id(), 0);
            if (owed > 0) {
                more.add(new KitItem(item.id(), owed));
                given.merge(item.id(), owed, Integer::sum);
            }
        }
        if (!more.isEmpty()) {
            participants.issueKitItems(person, more);
        }
    }

    /** A participant respawned (the participant port's hook): boarded again, with a whole kit. */
    private void respawned(UUID person) {
        Match current = match;
        if (current != null && current.crewOf.containsKey(person) && current.state != MatchState.RESETTING) {
            current.aboard.remove(person);
            current.respawned.add(person);
        }
    }

    /** The shortest gap between one participant's seat requests (the rate limit). */
    static final int ROLE_REQUEST_TICKS = 20;

    @Override
    public List<String> requestRole(UUID person, String typed) {
        Objects.requireNonNull(person, "person");
        Match current = match;
        if (current == null) {
            throw new MatchRefusedException("there is no match on this server");
        }
        Slot slot = current.crewOf.get(person);
        if (slot == null) {
            throw new MatchRefusedException("you are not crew in " + current.title());
        }
        if (current.state != MatchState.STAGING && current.state != MatchState.COUNTDOWN
                && current.state != MatchState.LIVE) {
            throw new MatchRefusedException(current.title() + " is " + current.state + "; seats are fixed now");
        }
        long now = systems.now().tick();
        Long last = current.lastRoleRequest.get(person);
        if (last != null && now - last < ROLE_REQUEST_TICKS) {
            throw new MatchRefusedException("one seat request a second; try again in a moment");
        }
        current.lastRoleRequest.put(person, now);
        MatchRole role = MatchRole.parse(typed).orElseThrow(() -> new MatchRefusedException(
                "there is no seat called '" + sanitize(typed) + "'; the seats are " + seatNames()));
        MatchRole held = current.roleOf.get(person);
        if (role == held) {
            return List.of("You already hold " + slot.name() + "'s " + role.title() + " seat.");
        }
        for (Map.Entry<UUID, Slot> other : current.crewOf.entrySet()) {
            if (!other.getKey().equals(person) && other.getValue().equals(slot)
                    && current.roleOf.get(other.getKey()) == role) {
                throw new MatchRefusedException(participants.name(other.getKey()) + " holds " + slot.name() + "'s "
                        + role.title() + " seat");
            }
        }
        current.roleOf.put(person, role);
        // Boarded at the new console on this tick's board pass, while the ship stands, and issued there whatever of
        // the new seat's kit they were never issued.
        current.aboard.remove(person);
        LOGGER.info("match {}: {} moved from {} to {} on {}", current.number, person, held.title(), role.title(),
                slot.name());
        return List.of("You hold " + slot.name() + "'s " + role.title() + " seat now"
                + (current.state == MatchState.STAGING ? "; you are put at it once she stands." : "."));
    }

    @Override
    public List<String> post(UUID person) {
        return crewPostOf(person).map(post -> List.of("You crew " + post.slot().name() + " (" + post.slot().side()
                .title() + ") at her " + post.role().title() + " seat. Seats: " + seatNames() + "."))
                .orElseGet(() -> List.of("You are not crew in a match."));
    }

    /**
     * @param person a participant
     * @return their ship and seat, while there is a match
     */
    public Optional<MatchCrew.Post> crewPostOf(UUID person) {
        Match current = match;
        if (current == null || !current.crewOf.containsKey(person)) {
            return Optional.empty();
        }
        return Optional.of(new MatchCrew.Post(current.crewOf.get(person), current.roleOf.get(person)));
    }

    private static String seatNames() {
        return String.join(", ", java.util.Arrays.stream(MatchRole.values()).map(MatchRole::id).toList());
    }

    private static String sanitize(String typed) {
        if (typed == null) {
            return "";
        }
        String shown = typed.length() > 32 ? typed.substring(0, 32) + "..." : typed;
        return shown.replaceAll("[^A-Za-z0-9 _.-]", "?");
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
            dev.voidcraft.bootstrap.ownership.SurvivalOwnershipHost.created(ship.key(),
                    dev.voidcraft.domain.ownership.ShipOrigin.MATCH);
            resultsLedger.watchShip(ship.key(), slot.name(), slot.side().ordinal());
            current.sided.add(ship.key());
            // Issue #664 (B6): a ship staged for the match settles onto her place as recovery, not as a crash.
            dev.voidcraft.bootstrap.collision.SoftContactGrants.matchStaged(ship.key());
            ledger.key(ship.key());
            for (Map.Entry<UUID, Slot> member : current.crewOf.entrySet()) {
                if (member.getValue().equals(slot)) {
                    systems.sides().assignCrew(ActorKeys.fromUuid(member.getKey()), ship.key());
                    resultsLedger.registerActor(ActorKeys.fromUuid(member.getKey()), Optional.of(member.getKey()),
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
        return current != null && arena.dimension().equals(dimension) && arena.volume().contains(cell);
    }

    /** @return the fixed arena every match of this runtime is fought in (Issue #315) */
    public MatchArena fixedArena() {
        return arena;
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
            // A port that cannot say who is connected is a fault of the tick (it resets the match), not swallowed.
            if (!participants.online(person)) {
                // Boarded again at their console when they come back (Issue #316), and a store that failed is tried
                // again then.
                current.aboard.remove(person);
                current.kitRefused.remove(person);
                continue;
            }
            if (!current.heldModes.contains(person)) {
                try {
                    if (participants.holdGameMode(person, MATCH_GAME_MODE).isPresent()) {
                        current.heldModes.add(person);
                    }
                } catch (RuntimeException broken) {
                    LOGGER.error("match {}: could not set {}'s game mode", current.number, person, broken);
                }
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

    /** Every ship's slot, laid out by {@link MatchSpawnLayout} on the fixed arena. */
    private List<Slot> slots(MatchDefinition definition) {
        BlockCell centre = arena.centreCell();
        List<Slot> slots = new ArrayList<>();
        for (MatchSpawnLayout.Spawn spawn : MatchSpawnLayout.of(arena, definition)) {
            slots.add(new Slot(spawn.hull().title() + " " + spawn.side().name() + spawn.index(), spawn.side(),
                    spawn.hull(), spawn.index(), spawn.plate().x() - centre.x(), spawn.plate().z() - centre.z(),
                    spawn.bow(), spawn.footprint()));
        }
        return slots;
    }

    /** The arena's play volume as offsets from its centre, as a scenario run reads an arena. */
    static ArenaPlan planOf(MatchArena arena) {
        return new ArenaPlan(-arena.halfX(), arena.halfX(), -arena.halfZ(), arena.halfZ(),
                Math.max(8, Math.min(ArenaPlan.MAX_HEIGHT, 2 * arena.halfY())));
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
            return planOf(arena);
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
        public OptionalInt hullBlocksPerTick() {
            return OptionalInt.of(HULL_BLOCKS_PER_TICK);
        }

        /**
         * Only before a plate, a turn or a hull. Between a hull that is whole and the engineer who caps her warp cores
         * nothing may wait: they overheat.
         */
        @Override
        public boolean restsBefore(ScenarioStep step) {
            Match current = match;
            boolean rests = current != null && WORLD_WORK.stream().anyMatch(step.label()::endsWith)
                    && current.lastTickNanos >= LONG_TICK_NANOS && current.rests < MOST_RESTS;
            if (current != null) {
                current.rests = rests ? current.rests + 1 : 0;
            }
            return rests;
        }

        @Override
        public List<ScenarioStep> script(ScenarioRun run) {
            List<ScenarioStep> steps = new ArrayList<>(staging.steps(run, definition, arena, slots));
            steps.add(ScenarioBuild.releaseSpawns());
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
