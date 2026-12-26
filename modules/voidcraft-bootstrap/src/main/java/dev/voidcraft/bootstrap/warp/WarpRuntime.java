package dev.voidcraft.bootstrap.warp;

import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.bootstrap.engine.EngineShipIds;
import dev.voidcraft.bootstrap.engine.ShipMoves;
import dev.voidcraft.bootstrap.shipmove.ShipCrewCarrier;
import dev.voidcraft.domain.combat.ShipCombatStatusSystem;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.condition.ShipConditionSystem;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.navigation.NavigationService;
import dev.voidcraft.domain.navigation.RouteOrigin;
import dev.voidcraft.domain.navigation.RoutePlanBook;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.warp.WarpAudience;
import dev.voidcraft.domain.warp.WarpCoilTypes;
import dev.voidcraft.domain.warp.WarpCrew;
import dev.voidcraft.domain.warp.WarpDriveModel;
import dev.voidcraft.domain.warp.WarpEffect;
import dev.voidcraft.domain.warp.WarpFacts;
import dev.voidcraft.domain.warp.WarpHulls;
import dev.voidcraft.domain.warp.WarpJournal;
import dev.voidcraft.domain.warp.WarpLeg;
import dev.voidcraft.domain.warp.WarpMachine;
import dev.voidcraft.domain.warp.WarpOnlookers;
import dev.voidcraft.domain.warp.WarpRecord;
import dev.voidcraft.domain.warp.WarpRecovery;
import dev.voidcraft.domain.warp.WarpTuning;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.combat.ShipCombatStatus;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.navigation.LegMode;
import dev.voidcraft.model.navigation.Lane;
import dev.voidcraft.model.navigation.PlanStatus;
import dev.voidcraft.model.navigation.RouteLeg;
import dev.voidcraft.model.navigation.RoutePlan;
import dev.voidcraft.model.planet.PlanetFrames.Motion;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ReactorStatus;
import dev.voidcraft.model.power.ThermalAlarmLevel;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.Intent;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
import dev.voidcraft.persistence.warp.FileWarpStore;
import dev.voidcraft.persistence.warp.WarpSaveCodec;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Issue #43's warp drive on a live server (ADR-0171): the {@link WarpMachine} fed from committed state and its effects
 * carried out against the engine, the power allocator and the players aboard. Server thread only.
 *
 * <p>Per tick: P3 {@link #declareDemand} reserves the coils' watts the machine asked for; P6 {@link #step} reads what
 * P5 served and advances each ship's drive; P8 {@link #p8} enters each move whose journal entry is durable, settles
 * moves the engine has finished, places the bubble's crew, checks who left the bubble, and recovers what a restart
 * left; P10 {@link #p10} saves what changed and advances the warp clock.
 *
 * <p>The hull is moved twice, both times within {@code voidcraft:space} by one fenced native call
 * ({@link ShipMoves#beginWarpMove}): into her subspace-corridor slot at ENGAGE, and to her lane point at drop-out.
 * Each move is entered only once the journal entry naming it is acknowledged on disk, so a crash is resolved by
 * observing where the engine holds her ({@link WarpRecovery}), never by moving her a second time blindly.
 */
public final class WarpRuntime implements dev.voidcraft.domain.warp.WarpCommands {

    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/warp");
    private static final TicketType<ChunkPos> TICKET = TicketType.create("voidcraft_warp",
            Comparator.comparingLong(ChunkPos::toLong));

    /** The sector whose cells are the subspace corridor (ADR-0171 D2): no content, no charts, no routes. */
    public static final double CORRIDOR_X = 5_600_000.5;
    /** The corridor's first slot's z. */
    public static final double CORRIDOR_Z = 5_600_000.5;
    /** The corridor's slots' height. */
    public static final double CORRIDOR_Y = 128.5;
    /** Metres between corridor slots. */
    public static final double SLOT_SPACING = 20_000;
    /** Slots a corridor row holds. */
    public static final int SLOTS_PER_ROW = 40;
    /** Corridor slots in all. */
    public static final int MAX_SLOTS = SLOTS_PER_ROW * SLOTS_PER_ROW;
    /** The bubble's margin round the hull's block extent, blocks ({@link WarpCrew} decides who is inside it). */
    public static final int BUBBLE_MARGIN = WarpCrew.MARGIN;
    /** The most players a bubble carries. */
    public static final int MAX_PLAYERS = 32;
    /** The most other entities a bubble carries. */
    public static final int MAX_ENTITIES = 64;
    /** The speed a drop-out leaves her at, m/s, along the lane. */
    public static final double DROP_OUT_SPEED = 40;
    /** The shortest transit an in-system jump has, ticks: {@code RoutePlanner.SYSTEM_WARP_TRANSIT_SECONDS}. */
    public static final long SYSTEM_TRANSIT_TICKS =
            dev.voidcraft.domain.navigation.RoutePlanner.SYSTEM_WARP_TRANSIT_SECONDS * 20L;
    /**
     * Where an in-system jump drops out, as a share of the body's arrival radius from its centre: inside its approach
     * (so the star map and the planet runtime count her as there) and well within a bound planet's rendezvous range.
     */
    public static final double SYSTEM_ARRIVAL_SHARE = 0.9;
    /** Ticks the engine has to finish a move before she is resumed wherever it holds her. */
    public static final int SETTLE_TICKS = 200;
    /** Ticks a move waits for its journal entry to be on disk before the journal is saved again. */
    public static final int SAVE_RETRY_TICKS = 100;
    /**
     * Test-only fault point ({@code -Dvoidcraft.warp.faultPause=corridor|arrival}, honoured only with the developer
     * commands flag): a move of that kind whose journal entry is on disk is held, not made, and said so once
     * ({@code WARP-FAULTPAUSE}), so a crash test can kill the server between the journal and the move. Both moves are
     * otherwise made on the tick their entry is acknowledged, and the arrival settles in the same tick.
     */
    private final String faultPause = Boolean.getBoolean("voidcraft.devCommands")
            ? System.getProperty("voidcraft.warp.faultPause", "").trim() : "";
    private final java.util.Set<ShipKey> faultPaused = new java.util.HashSet<>();
    /** An in-system jump that has arrived, waiting for its crew to be placed before the arrival hook is told. */
    private record Arrival(ShipKey ship, WarpLeg leg, long at) { }
    private final List<Arrival> arrivals = new ArrayList<>();
    /** Ticks after an in-system arrival settles before the arrival hook runs: her crew are on her deck by then. */
    public static final long ARRIVAL_ENTRY_DELAY_TICKS = 10L;
    private BiConsumer<ShipKey, WarpLeg> arrivalHook = (ship, leg) -> { };
    /** ADR-0181: where each enterable body's capture line lies in space; empty for the others. */
    private java.util.function.Function<CelestialKey, java.util.OptionalDouble> captureRadius =
            body -> java.util.OptionalDouble.empty();
    /** How far ahead of the body's capture line, in seconds of its own travel, an in-system jump drops out. */
    public static final double CAPTURE_LEAD_SECONDS = 20;
    /** And at least this far, for a body that barely moves. */
    public static final double CAPTURE_LEAD_METRES = 2_000;
    /** Ticks between sweeps for ships that are no longer active. */
    public static final int SWEEP_INTERVAL = 200;
    /** Metres within which an observed anchor is "at" a journalled target. */
    public static final double AT_TARGET_METRES = 2_000;
    /** Candidate arrival points tried before an arrival goes ahead anyway. */
    public static final int CLEARANCE_CANDIDATES = 16;
    /** Metres between candidate arrival points, sideways off the lane. */
    public static final double CLEARANCE_STEP = 400;

    /** What the runtime reads from the other systems; every one is committed state. */
    public record Sources(
            ComponentRegistry registry,
            PowerAllocationSystem allocation,
            ReactorThermalSystem reactors,
            ShipConditionSystem condition,
            ShipCombatStatusSystem combatStatus,
            Supplier<Optional<NavigationService>> navigation,
            HelmSystem helm,
            Function<ShipKey, List<String>> blockers,
            Predicate<ShipKey> policyHold,
            Function<ShipKey, List<dev.voidcraft.model.station.StationSession>> sessions,
            java.util.function.Consumer<ShipKey> overboardAlert,
            BiConsumer<ShipKey, dev.voidcraft.model.alert.ShipAlertKind> alarm,
            Predicate<ShipKey> hidden) {
        public Sources {
            Objects.requireNonNull(registry, "registry");
            Objects.requireNonNull(allocation, "allocation");
            Objects.requireNonNull(reactors, "reactors");
            Objects.requireNonNull(condition, "condition");
            Objects.requireNonNull(combatStatus, "combatStatus");
            Objects.requireNonNull(navigation, "navigation");
            Objects.requireNonNull(helm, "helm");
            Objects.requireNonNull(blockers, "blockers");
            Objects.requireNonNull(policyHold, "policyHold");
            Objects.requireNonNull(sessions, "sessions");
            Objects.requireNonNull(overboardAlert, "overboardAlert");
            Objects.requireNonNull(alarm, "alarm");
            Objects.requireNonNull(hidden, "hidden");
        }
    }

    /** One rider in a bubble: a player or another entity, where on her deck they stood and which way they faced. */
    private record Rider(UUID id, boolean player, String name, ModelPoint local, ShipCrewCarrier.Look look) { }

    /** A move whose journal entry has been queued for saving, waiting for it to be acknowledged. */
    private record PendingMove(ShipKey ship, long request, long generation, Motion target, boolean corridor,
            Warp.DropCause cause) { }

    /** A move the engine is carrying out. */
    private static final class Settling {
        final ShipKey ship;
        final long request;
        final ShipHandle fenced;
        final boolean corridor;
        final Motion target;
        final List<ChunkPos> tickets;
        final WorldPoint source;
        int ticks;

        Settling(ShipKey ship, long request, ShipHandle fenced, boolean corridor, Motion target,
                List<ChunkPos> tickets, WorldPoint source) {
            this.ship = ship;
            this.request = request;
            this.fenced = fenced;
            this.corridor = corridor;
            this.target = target;
            this.tickets = tickets;
            this.source = source;
        }
    }

    /** Someone who fell out of a bubble: where, and on which ship's lane, for the crew and the star map. */
    public record Overboard(ShipKey ship, String name, CelestialKey lane, CelestialKey from, int permille,
            WorldPoint at, long clock) { }

    private final MinecraftServer server;
    private final Path worldDirectory;
    /**
     * Ships recovery has asked the engine to load from their saved pose, and the warp clock it asked at; empty value
     * when her saved pose could not be read (Issue #43: after a restart nobody near her, so the engine never loaded her
     * and recovery took her for gone).
     */
    private final Map<ShipKey, Optional<Long>> recoveryLoads = new HashMap<>();
    /** Ticks recovery waits for a hull it has ticketed to load before it takes her for gone. */
    public static final int RECOVERY_LOAD_TICKS = 2_400;
    private final ShipMoves ships;
    private final EngineShipIds engineIds;
    private final Sources sources;
    private final FileWarpStore store;
    private final WarpMachine machine = new WarpMachine(WarpTuning.standard());
    private final ShipCrewCarrier crew;
    private final dev.voidcraft.bootstrap.presentation.WarpCoilProjection coilLooks;
    private WarpConfig config;

    private final Map<ShipKey, WarpRecord> records = new LinkedHashMap<>();
    private final Map<ShipKey, WarpJournal> journals = new LinkedHashMap<>();
    private final Map<UUID, WarpJournal.CrewRecord> crewRecords = new LinkedHashMap<>();
    private final Map<ShipKey, Long> demands = new HashMap<>();
    private final Map<ShipKey, List<Rider>> rosters = new HashMap<>();
    private final Map<ShipKey, PendingMove> pendingMoves = new LinkedHashMap<>();
    private final Map<ShipKey, Settling> settling = new LinkedHashMap<>();
    private final Map<ShipKey, Boolean> recovering = new LinkedHashMap<>();
    /** The engine's id of each ship this run lost in transit, so it can be asked whether it still has her at all. */
    private final Map<ShipKey, Long> lostIds = new HashMap<>();
    private final Map<UUID, ShipKey> placeOnJoin = new LinkedHashMap<>();
    private final List<Overboard> overboard = new ArrayList<>();
    private final Map<ShipKey, WarpFacts> lastFacts = new HashMap<>();
    /** The warp clock each ship's last move settled at: her riders are not judged until the frames catch up. */
    private final Map<ShipKey, Long> settledAt = new HashMap<>();
    /** Destination preparation (ADR-0171 D2): chunk tickets held for a ship's corridor slot and her arrival. */
    private final Map<ShipKey, Map<String, Held>> prepared = new HashMap<>();
    /** One purpose's tickets and the chunk they were centred on: a different centre is a different destination. */
    private record Held(ChunkPos centre, List<ChunkPos> tickets) { }
    /**
     * How many purposes hold each ticketed chunk. Tickets are not counted by the chunk system, so a chunk two purposes
     * (or two ships) hold is ticketed once and given back only when the last of them lets it go; a queued release
     * no longer takes away a ticket held again since (Issue #43 review).
     */
    private final Map<ChunkPos, Integer> ticketCounts = new HashMap<>();
    /** Ticks each pending move has waited for its journal entry to be acknowledged on disk. */
    private final Map<ShipKey, Integer> waitingForSave = new HashMap<>();
    /** Lane moves that could not be worked out yet (no published pose), tried again each tick. */
    private final Map<ShipKey, WarpEffect.MoveToLanePoint> laneRetry = new LinkedHashMap<>();
    /** Where each ship left normal space for the corridor this run: where she is put back if her lane is lost. */
    private final Map<ShipKey, WorldPoint> departedFrom = new HashMap<>();
    /** The warp clock at which a ship's arrival tickets are let go. */
    private final Map<ShipKey, Long> arrivalReleaseAt = new HashMap<>();
    /** Ticks each pending move has waited for its destination's chunk. */
    private final Map<ShipKey, Integer> waitingForChunk = new HashMap<>();
    /** The most a move waits for its destination chunk before it goes ahead and says so. */
    public static final int CHUNK_WAIT_TICKS = 200;
    /** Chunks of margin ticketed round a destination beyond the hull's own radius. */
    public static final int PREPARE_MARGIN_CHUNKS = 1;
    /** Seconds of a drop-out's coast whose chunks are built before she is placed. */
    public static final double TRACK_SECONDS = 4;
    /** The most chunks one destination is ticketed for, square and track together. */
    public static final int PREPARE_MAX_CHUNKS = 256;
    /**
     * The most warp tickets given back a tick. Seen live (2026-11-22): every ticketed chunk holds a halo of partly
     * built chunks about twelve chunks round it, and in {@code voidcraft:space} each is 64 sections tall; giving a few
     * hundred tickets back in one tick had the server save thousands of fresh chunks on its own thread at once, and
     * the watchdog stopped it. Given back a few a tick, the unloads spread out.
     */
    public static final int RELEASES_PER_TICK = 16;
    /** Tickets waiting to be given back, a few a tick. */
    private final java.util.ArrayDeque<ChunkPos> releasing = new java.util.ArrayDeque<>();
    /** The most chunks of radius a destination is ticketed for, whatever the hull. */
    public static final int PREPARE_MAX_RADIUS_CHUNKS = 8;
    /** Ticks an arrival's chunks stay ticketed after she is placed. */
    public static final int ARRIVAL_HOLD_TICKS = 100;
    /** Ticks after a move before the bubble's riders are judged, while the published frame catches up. */
    public static final int BUBBLE_GRACE_TICKS = 40;
    /**
     * Ticks after a move for which the players it placed are kept aboard (ADR-0171 Amendment 3). Seen live: a second
     * after an arrival, a client that had lost her transform dragged its player 85 km back along the lane, and the
     * server took that position; for this long, a player the server finds off her hull is put back where they stood.
     */
    public static final int PLACEMENT_WATCH_TICKS = 200;
    /** The most times one player is put back aboard after one move, and the fewest ticks between two. */
    public static final int PLACEMENT_WATCH_TRIES = 5;
    public static final int PLACEMENT_WATCH_SPACING = 10;
    /** One move's placed players, watched until {@code until}: how often each was put back, and when last. */
    private record Watch(List<Rider> riders, long until, Map<UUID, long[]> tries) { }
    private final Map<ShipKey, Watch> watches = new HashMap<>();
    /** The warp clock at which each rider was first seen outside her bubble, while she still is. */
    private final Map<UUID, Long> outsideSince = new HashMap<>();
    /** Riders whose first in-bubble sighting after a move has been logged (diagnostic, cleared each move). */
    private final java.util.Set<UUID> driftLogged = new java.util.HashSet<>();
    /** What each player's client was last told, so whoever stops being aboard is told so (ADR-0171 Amendment 7). */
    private final WarpAudience audience = new WarpAudience();
    private final WarpHulls hulls = new WarpHulls();
    private final WarpOnlookers onlookers = new WarpOnlookers(SpaceDimension.KEY,
            new java.security.SecureRandom()::nextLong);
    private final List<Announced> announced = new ArrayList<>();
    private final Map<ShipKey, Opening> openings = new HashMap<>();
    /** The hull round each player as last looked up, once a second: she may be one no drive record names yet. */
    private final Map<UUID, ShipKey> carried = new HashMap<>();
    /** The id clients know each ship by, kept while the engine moves her and cannot be asked. */
    private final Map<ShipKey, Long> clientIds = new HashMap<>();
    /** Half of each side of the box a hull is seen as when her blocks cannot be read, metres. */
    private static final float UNREAD_HALF = 8;
    private static final double MILLISECONDS_PER_TICK = 50;
    /** Ticks between assessments of a crewed ship whose drive is at rest (ADR-0171 Amendment 5). */
    public static final int ASSESS_INTERVAL = 20;
    /** Issue #43, ADR-0171 D7: the hazards the server knows, jar and operator overlay. */
    private List<dev.voidcraft.domain.warp.WarpHazards.Spec> hazards = List.of();
    private long clock;
    private long saveGeneration;
    private boolean dirty;
    private String loadOutcome = "not loaded";

    private WarpRuntime(MinecraftServer server, ShipMoves ships, EngineShipIds engineIds,
            dev.voidcraft.bootstrap.presentation.WarpCoilProjection coilLooks, Sources sources, FileWarpStore store,
            WarpConfig config, Path worldDirectory) {
        this.server = server;
        this.worldDirectory = worldDirectory;
        this.ships = ships;
        this.engineIds = engineIds;
        this.crew = new ShipCrewCarrier(ships);
        this.sources = sources;
        this.store = store;
        this.config = config;
        this.coilLooks = coilLooks;
    }

    /**
     * Loads {@code <world>/voidcraft/warp/warp.dat} and starts the runtime. Every warp the file names is recovered from
     * observation before it acts again.
     *
     * @param server the server
     * @param ships the ships, and the moves a warp makes with them
     * @param engineIds the number a client knows each ship by
     * @param coilLooks what writes the drive onto her coils
     * @param sources what the drive reads
     * @param worldDirectory the world's root directory
     * @param config the operator's switches
     * @return the runtime
     */
    public static WarpRuntime start(MinecraftServer server, ShipMoves ships, EngineShipIds engineIds,
            dev.voidcraft.bootstrap.presentation.WarpCoilProjection coilLooks, Sources sources, Path worldDirectory,
            WarpConfig config) {
        FileWarpStore store = new FileWarpStore(worldDirectory.resolve("voidcraft").resolve("warp"));
        WarpRuntime runtime = new WarpRuntime(Objects.requireNonNull(server, "server"),
                Objects.requireNonNull(ships, "ships"), Objects.requireNonNull(engineIds, "engineIds"),
                Objects.requireNonNull(coilLooks, "coilLooks"), Objects.requireNonNull(sources, "sources"), store,
                Objects.requireNonNull(config, "config"), Objects.requireNonNull(worldDirectory, "worldDirectory"));
        runtime.hazards = WarpHazardCatalog.load(worldDirectory.resolve("voidcraft"));
        FileWarpStore.Load load = store.load();
        runtime.loadOutcome = load.outcome() + ": " + load.detail();
        load.saved().ifPresent(runtime::restore);
        if (load.outcome() == FileWarpStore.Outcome.SET_ASIDE || load.outcome() == FileWarpStore.Outcome.KEPT_UNREAD
                || load.outcome() == FileWarpStore.Outcome.NEWER_SCHEMA_KEPT) {
            runtime.config = new WarpConfig(false, config.secondsPerLightYear(), config.arrivalStandoffMetres(),
                    config.arrivalSpeed(), config.origin() + "; held: " + load.detail());
            LOGGER.error("WARP-LOAD {}; warp cannot be armed this run", load.detail());
        } else {
            LOGGER.info("WARP-LOAD {} ({} ships, {} crew records, clock {})", load.detail(), runtime.records.size(),
                    runtime.crewRecords.size(), runtime.clock);
        }
        return runtime;
    }

    private void restore(WarpSaveCodec.Saved saved) {
        clock = saved.clock();
        for (WarpSaveCodec.ShipEntry entry : saved.ships()) {
            records.put(entry.record().ship(), entry.record());
            journals.put(entry.record().ship(), entry.journal());
            if (entry.record().state().inWarp() || entry.journal().stage() != WarpJournal.Stage.NONE) {
                recovering.put(entry.record().ship(), true);
            }
        }
        for (WarpJournal.CrewRecord record : saved.crew()) {
            crewRecords.put(record.player(), record);
        }
    }

    // -------------------------------------------------------------------------------------------------- reading

    /**
     * What is told, a few ticks after it has settled, when an in-system jump arrives at a body (the owner's
     * 2026-11-23 request): the composition root carries a route that goes on into the body's orbit through the Helm.
     *
     * @param hook the ship and the leg she flew
     */
    public void useArrivalHook(BiConsumer<ShipKey, WarpLeg> hook) {
        this.arrivalHook = Objects.requireNonNull(hook, "hook");
    }

    /**
     * ADR-0181: the capture radius in space of each body a ship can enter the orbit of (empty for any other), so an
     * in-system jump to it drops out on the body's own track just outside that line, and the orbit entry that follows
     * is flown and crossed, never begun already inside it.
     *
     * @param capture a body's capture radius in world metres
     */
    public void useCaptureRadius(java.util.function.Function<CelestialKey, java.util.OptionalDouble> capture) {
        this.captureRadius = Objects.requireNonNull(capture, "capture");
    }

    /** @return the operator's switches now in force */
    public WarpConfig config() {
        return config;
    }

    /** @return how the save file was found at boot */
    public String loadOutcome() {
        return loadOutcome;
    }

    /** @return the warp clock */
    public long clock() {
        return clock;
    }

    /**
     * @param ship a ship
     * @return her drive, never armed when the runtime has never seen her
     */
    public WarpRecord recordOf(ShipKey ship) {
        return records.getOrDefault(ship, WarpRecord.idle(ship));
    }

    /**
     * @param ship a ship
     * @return her move journal
     */
    public WarpJournal journalOf(ShipKey ship) {
        return journals.getOrDefault(ship, WarpJournal.none(ship));
    }

    /** @return every ship the runtime holds a drive record for */
    public Set<ShipKey> ships() {
        return Set.copyOf(records.keySet());
    }

    /**
     * @param ship a ship
     * @return whether she is in warp now (spinning up, in transit, or being placed), so ordinary actions are held
     */
    public boolean inWarp(ShipKey ship) {
        WarpRecord record = records.get(ship);
        return record != null && (record.state().inWarp() || record.state() == State.RECOVERING
                || record.state() == State.QUARANTINED);
    }

    /**
     * The station bus's domain hold (ADR-0171 D3): a ship in warp takes no FLIGHT, WEAPONS, TRACTOR or TRANSPORTER
     * command; navigation (the drive's own abort), power, shields, damage control and the rest go on.
     *
     * @param ship a ship
     * @param domain a command's domain
     * @return whether the domain is held on her now
     */
    public boolean holds(ShipKey ship, CommandDomain domain) {
        if (!inWarp(ship)) {
            return false;
        }
        return domain == CommandDomain.FLIGHT || domain == CommandDomain.WEAPONS || domain == CommandDomain.TRACTOR
                || domain == CommandDomain.TRANSPORTER;
    }

    /**
     * @param ship a ship
     * @return the facts her drive was last stepped with, for the crew's checklist
     */
    public Optional<WarpFacts> lastFacts(ShipKey ship) {
        return Optional.ofNullable(lastFacts.get(ship));
    }

    /** @return the warp machine, for its checklist */
    public WarpMachine machine() {
        return machine;
    }

    /** @return everyone who fell out of a bubble this run, oldest first */
    public List<Overboard> overboard() {
        return List.copyOf(overboard);
    }

    /**
     * Where she is for navigation while her hull is in a corridor slot (Issue #43): the point she has reached along her
     * lane, so the star map shows her gliding down it and nothing plans from the corridor sector. Empty when her hull
     * is where she is.
     *
     * @param ship the ship
     * @return her place on the lane, while in the corridor
     */
    public Optional<WorldPoint> lanePositionOf(ShipKey ship) {
        WarpRecord record = recordOf(ship);
        WarpJournal journal = journalOf(ship);
        boolean inCorridor = journal.stage() == WarpJournal.Stage.IN_CORRIDOR
                || journal.stage() == WarpJournal.Stage.PLACE_INTENT;
        if (!inCorridor || record.leg().isEmpty()) {
            return Optional.empty();
        }
        int reached = record.state() == State.TRANSIT ? WarpMachine.reachedAt(record, clock) : record.reachedPermille();
        return lanePoint(ship, record.leg().get(), Math.min(1000, reached), false);
    }

    /**
     * @param ship a ship
     * @return the progress her crew is told
     */
    public Warp.Progress progressOf(ShipKey ship) {
        WarpRecord r = recordOf(ship);
        WarpFacts facts = lastFacts.get(ship);
        if (r.state() == State.IDLE && r.request() == 0 && facts == null) {
            return Warp.Progress.idle();
        }
        long required = facts == null ? 0 : Math.max(1, facts.drive().requiredWattTicks());
        int charge = facts == null ? 0 : (int) Math.min(1000, r.chargeWattTicks() * 1000 / required);
        long eta = 0;
        if (r.state() == State.TRANSIT) {
            eta = WarpMachine.ticksLeft(r, clock);
        } else if ((r.state() == State.CHARGING || r.state() == State.VALIDATING) && facts != null
                && facts.drive().servedWatts() > 0) {
            eta = Math.max(0, required - r.chargeWattTicks()) / facts.drive().servedWatts();
        }
        // The checklist is the arming checklist: what stops her going to warp. Once she is going (ENGAGING onward)
        // it has nothing to say, and a failed "no route" or "field not full" under way read live as an alarm.
        boolean arming = r.state() == State.IDLE || r.state() == State.VALIDATING || r.state() == State.CHARGING
                || r.state() == State.READY;
        List<Warp.Check> checks = facts == null || !arming ? List.of() : machine.checklist(r, facts);
        int reached = r.state() == State.TRANSIT ? WarpMachine.reachedAt(r, clock) : r.reachedPermille();
        Optional<WorldVector> heading = r.leg().flatMap(l -> direction(r.ship(), l));
        // ADR-0171 Amendment 5: what the emergency override would do, from the same facts the checklist reads.
        int coils = facts == null ? 0 : Math.min(Warp.Progress.MAX_COILS, facts.drive().coils());
        int functional = facts == null ? 0 : Math.min(coils, facts.drive().functional());
        Refusal block = facts == null ? Refusal.UNAVAILABLE : machine.emergencyBlock(r, facts);
        List<Refusal> overridden = facts == null || !arming ? List.of() : WarpMachine.overridden(r, facts);
        return new Warp.Progress(r.request(), r.state(), r.refusal(), r.dropCause(),
                clip(r.leg().map(WarpLeg::fromName).orElse("")), clip(r.leg().map(WarpLeg::toName).orElse("")),
                charge, (int) Math.min(Warp.Progress.MAX_HEAT_PERMILLE, r.heatMicro() / 1000),
                Math.min(1000, reached), eta, r.confirmed(), heading.map(h -> (float) h.x()).orElse(0f),
                heading.map(h -> (float) h.z()).orElse(0f), checks.size() > Warp.Progress.MAX_CHECKS
                        ? checks.subList(0, Warp.Progress.MAX_CHECKS) : checks, r.emergency(), coils, functional,
                block, overridden.size() > Warp.Progress.MAX_OVERRIDES
                        ? overridden.subList(0, Warp.Progress.MAX_OVERRIDES) : overridden);
    }

    /**
     * ADR-0171 Amendment 5: her progress judged from facts gathered now, so a reader (Lumen's ship_system_status, the
     * developer inspection) can say whether an emergency warp is physically possible and what it would override even
     * for a drive nobody has armed. One gather, on the server thread, read only: it changes no record and draws no
     * power.
     *
     * @param ship a ship
     * @return her progress, with the emergency fields from this tick's facts when she is loaded
     */
    public Warp.Progress assess(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        if (!recovering.containsKey(ship)) {
            ships.directory().resolve(ship).value().ifPresent(handle -> gather(handle, recordOf(ship)));
        }
        return progressOf(ship);
    }

    private static String clip(String name) {
        return name.length() <= Warp.Progress.MAX_NAME ? name : name.substring(0, Warp.Progress.MAX_NAME);
    }

    // -------------------------------------------------------------------------------------------------- commands

    /**
     * One crew command, from the station pipeline (it has decided identity, role, lease and replay).
     *
     * @param ship the ship's incarnation
     * @param intent what was asked
     * @param actor who asked
     * @param tick the tick
     * @return why it was refused, or {@link Refusal#NONE}
     */
    @Override
    public Refusal command(ShipHandle ship, Intent intent, WarpMachine.Actor actor, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        if (recovering.containsKey(ship.ship())) {
            return Refusal.UNAVAILABLE;
        }
        WarpRecord record = recordOf(ship.ship());
        WarpFacts facts = gather(ship, record);
        boolean helmConfirms = !hasStation(ship.ship());
        // ADR-0171 Amendment 5: the Helm authorises an emergency warp only on a ship with nobody in the Captain's
        // chair (a one-seat ship, a ship flown short-handed); with a Captain seated it is the Captain's decision.
        boolean helmCommands = !hasSeated(ship.ship(), dev.voidcraft.model.station.StationRoles.CAPTAIN);
        WarpMachine.Step step = machine.command(record, intent, actor,
                new WarpMachine.Authority(helmConfirms, helmCommands || helmConfirms), facts, clock);
        LOGGER.info("WARP-COMMAND ship={} intent={} actor={} state={} answer={}", ship.ship(), intent, actor,
                record.state(), step.refusal());
        if (step.accepted()) {
            apply(ship, step, tick, false);
        }
        return step.refusal();
    }

    /**
     * Whether a crew member sits at an Engineering console or in the Captain's chair: when one does, the confirmation
     * is theirs; when nobody does (a one-seat ship, a ship flown short-handed), the Helm confirms her own warp.
     */
    private boolean hasStation(ShipKey ship) {
        return hasSeated(ship, dev.voidcraft.model.station.StationRoles.ENGINEERING)
                || hasSeated(ship, dev.voidcraft.model.station.StationRoles.CAPTAIN);
    }

    /** Whether a crew member (not a server seat) holds an open session of this role on her. */
    private boolean hasSeated(ShipKey ship, dev.voidcraft.model.station.StationRole role) {
        for (dev.voidcraft.model.station.StationSession session : sources.sessions().apply(ship)) {
            if (session.state() == dev.voidcraft.model.station.SessionState.OPEN && !session.serverSeat()
                    && session.role().equals(role)) {
                return true;
            }
        }
        return false;
    }

    // -------------------------------------------------------------------------------------------------- P3

    /**
     * P3, before the power solve: reserves the coils' watts the drive asked for on its last step, shared over her
     * healthy coils by their rated draw.
     *
     * @param ship the incarnation
     */
    public void declareDemand(ShipHandle ship) {
        Long demand = demands.get(ship.ship());
        if (demand == null || demand <= 0) {
            return;
        }
        List<ComponentRecord> coils = healthyCoils(ship.ship());
        long rated = coils.stream().mapToLong(c -> WarpCoilTypes.tuningOf(c).orElseThrow().chargeWatts()).sum();
        if (rated == 0) {
            return;
        }
        for (ComponentRecord coil : coils) {
            long share = demand * WarpCoilTypes.tuningOf(coil).orElseThrow().chargeWatts() / rated;
            if (share > 0) {
                sources.allocation().reserveTransient(ship, coil.key(), (int) Math.min(Integer.MAX_VALUE, share));
            }
        }
    }

    // -------------------------------------------------------------------------------------------------- P6

    /**
     * P6, after the power solve: one tick of one ship's drive.
     *
     * @param ship the incarnation
     * @param tick the tick
     */
    public void step(ShipHandle ship, TickStamp tick) {
        ShipKey key = ship.ship();
        if (recovering.containsKey(key)) {
            return;
        }
        WarpRecord record = records.get(key);
        if (record == null) {
            return;
        }
        if (record.state() == State.IDLE && record.chargeWattTicks() == 0 && record.heatMicro() == 0) {
            demands.remove(key);
            projectCoils(ship, record);
            return;
        }
        WarpFacts facts = gather(ship, record);
        // Where her run stood before this tick: the transit tick moves it on, and a hazard fires as it is crossed.
        int before = record.state() == State.TRANSIT ? record.reachedPermille() : -1;
        apply(ship, machine.tick(record, facts, clock), tick, true);
        if (before >= 0) {
            meetHazards(ship, before, tick);
        }
        projectCoils(ship, recordOf(key));
    }

    /**
     * Issue #43, ADR-0171 D7: fires each hazard of her lane her run crossed on this tick, in order. Her run is in her
     * record and saved with it, and so is each hazard's effect, so a hazard fires exactly once against what is saved:
     * a crash before the save replays the crossing from the record before it.
     */
    private void meetHazards(ShipHandle ship, int before, TickStamp tick) {
        ShipKey key = ship.ship();
        WarpRecord record = recordOf(key);
        if (record.state() != State.TRANSIT || record.leg().isEmpty() || hazards.isEmpty()) {
            return;
        }
        WarpLeg leg = record.leg().get();
        int now = record.reachedPermille();
        List<dev.voidcraft.domain.warp.WarpHazards.Planned> crossed = dev.voidcraft.domain.warp.WarpHazards.crossed(
                dev.voidcraft.domain.warp.WarpHazards.plan(record.request(), leg.lane().toString(),
                        leg.startPermille(), hazards), before, now);
        for (dev.voidcraft.domain.warp.WarpHazards.Planned hazard : crossed) {
            fireHazard(ship, hazard.spec(), hazard.atPermille(), tick);
            if (recordOf(key).state() != State.TRANSIT) {
                return;
            }
        }
        if (!crossed.isEmpty()) {
            dirty = true;
        }
    }

    private void fireHazard(ShipHandle ship, dev.voidcraft.domain.warp.WarpHazards.Spec spec, int at,
            TickStamp tick) {
        ShipKey key = ship.ship();
        WarpRecord record = recordOf(key);
        LOGGER.info("WARP-HAZARD ship={} request={} id={} kind={} magnitude={} at={}", key, record.request(),
                spec.id(), spec.kind(), spec.magnitude(), at);
        switch (spec.kind()) {
            case TURBULENCE -> {
                apply(ship, machine.turbulence(record, spec.magnitude()), tick, false);
                crewEvent(key, Warp.EventKind.TURBULENCE, record);
                tellCrew(key, String.format(Locale.ROOT, "Turbulence in the lane. The coils took"
                        + " a heat spike of %d%%.", spec.magnitude() / 10_000));
            }
            case DRAG -> {
                apply(ship, machine.drag(record, spec.magnitude(), clock), tick, false);
                tellCrew(key, String.format(Locale.ROOT, "The lane is dragging at the field."
                        + " The rest of the transit will take %d%% longer.", spec.magnitude()));
            }
            case INTERDICTION -> {
                tellCrew(key, "Interdiction! Something has pulled us out of warp.");
                apply(ship, machine.interdict(record, clock), tick, false);
            }
            case DISCLOSE -> {
                dev.voidcraft.model.celestial.CelestialKey lane = record.leg().orElseThrow().lane();
                boolean raised = sources.navigation().get().map(nav -> {
                    boolean changed = nav.knowledge().raise(key, lane,
                            dev.voidcraft.model.navigation.ChartLevel.SURVEYED);
                    nav.plans().revalidate(nav.catalog(), nav.knowledge());
                    return changed;
                }).orElse(false);
                tellCrew(key, raised ? "Sensors map the lane as we pass: our charts are"
                        + " updated." : "Sensors sweep the lane; our charts already hold what they see.");
            }
        }
        dirty = true;
    }

    /** A warp event told to her own crew only, where the shared events are told to everyone else nearby. */
    private void crewEvent(ShipKey ship, Warp.EventKind kind, WarpRecord record) {
        Optional<ShipHandle> handle = ships.directory().resolve(ship).value();
        Optional<ShipFrame> frame = handle.flatMap(h -> ships.state().frameOf(h).value());
        if (frame.isEmpty()) {
            return;
        }
        WorldPoint at = frame.get().worldAnchor();
        WorldVector heading = record.leg().flatMap(l -> direction(ship, l)).orElse(new WorldVector(0, 0, 1));
        Warp.Event event = new Warp.Event(kind, at.x(), at.y(), at.z(), 32f, (float) heading.x(),
                (float) heading.z());
        for (ServerPlayer player : crewOf(ship)) {
            dev.voidcraft.adapter.fabric.warp.WarpPackets.send(player, event);
        }
    }

    /**
     * A hazard ordered by an operator (Issue #43's {@code voidcraftdev warp <ship> hazard <kind> [magnitude]}): fired
     * now, as if her run had crossed it, while she is in transit.
     *
     * @param ship the ship
     * @param kind what it does
     * @param magnitude how much
     * @return what happened
     */
    public String fireHazardNow(ShipKey ship, dev.voidcraft.domain.warp.WarpHazards.Kind kind, int magnitude) {
        WarpRecord record = recordOf(ship);
        if (record.state() != State.TRANSIT || record.leg().isEmpty()) {
            return "warp " + ship + " is " + record.state() + ", not in transit";
        }
        Optional<ShipHandle> handle = ships.directory().resolve(ship).value();
        if (handle.isEmpty()) {
            return "ship " + ship + " is not active";
        }
        dev.voidcraft.domain.warp.WarpHazards.Spec spec = new dev.voidcraft.domain.warp.WarpHazards.Spec(
                "operator-" + kind.name().toLowerCase(Locale.ROOT), record.leg().get().lane().toString(), kind,
                magnitude, java.util.OptionalInt.empty());
        fireHazard(handle.get(), spec, WarpMachine.reachedAt(record, clock), new TickStamp(clock));
        return "fired " + kind + " on " + ship + ": now " + recordOf(ship).state();
    }

    /** Writes her coils' glow from her drive's committed state (ADR-0171 D9). */
    private void projectCoils(ShipHandle ship, WarpRecord record) {
        Optional<ShipFrame> frame = ships.state().frameOf(ship).value();
        if (frame.isEmpty()) {
            return;
        }
        List<dev.voidcraft.model.space.BlockCell> healthy = new ArrayList<>();
        List<dev.voidcraft.model.space.BlockCell> faulted = new ArrayList<>();
        for (ComponentRecord coil : sources.registry().byCapability(ship.ship(), WarpCoilTypes.COIL_CAPABILITY)) {
            if (!WarpCoilTypes.intact(coil)) {
                continue;
            }
            (WarpCoilTypes.healthy(coil) ? healthy : faulted).add(coil.placement().cell());
        }
        if (healthy.isEmpty() && faulted.isEmpty()) {
            return;
        }
        WarpFacts facts = lastFacts.get(ship.ship());
        long required = facts == null ? 0 : Math.max(1, facts.drive().requiredWattTicks());
        int quarters = required == 0 ? 0 : (int) Math.min(4, record.chargeWattTicks() * 4 / required);
        dev.voidcraft.adapter.fabric.warp.WarpCoilGlow glow = switch (record.state()) {
            case IDLE -> record.chargeWattTicks() > 0 ? dev.voidcraft.adapter.fabric.warp.WarpCoilGlow.CHARGING
                    : dev.voidcraft.adapter.fabric.warp.WarpCoilGlow.IDLE;
            case VALIDATING, CHARGING -> record.refusal() == Refusal.NONE
                    ? dev.voidcraft.adapter.fabric.warp.WarpCoilGlow.CHARGING
                    : dev.voidcraft.adapter.fabric.warp.WarpCoilGlow.FAULT;
            case READY -> dev.voidcraft.adapter.fabric.warp.WarpCoilGlow.READY;
            case ENGAGING, TRANSIT, ARRIVING, DROPPING_OUT -> dev.voidcraft.adapter.fabric.warp.WarpCoilGlow.ENGAGED;
            case COOLDOWN -> dev.voidcraft.adapter.fabric.warp.WarpCoilGlow.VENTING;
            case RECOVERING, QUARANTINED -> dev.voidcraft.adapter.fabric.warp.WarpCoilGlow.FAULT;
        };
        coilLooks.project(ship.ship(), frame.get(), healthy, faulted,
                new dev.voidcraft.bootstrap.presentation.WarpCoilProjection.Look(glow,
                        glow == dev.voidcraft.adapter.fabric.warp.WarpCoilGlow.READY ? 4 : quarters));
    }

    /**
     * Carries out one step of the machine.
     *
     * @param fromTick whether the step is the drive's own tick, which names the power it wants every tick; a command
     *     or a move's settling names none, and must not take the coils' power away for the next solve (Issue #43
     *     review: an accepted CONFIRM left the coils unserved for a tick, and a READY field fell back to CHARGING)
     */
    private void apply(ShipHandle ship, WarpMachine.Step step, TickStamp tick, boolean fromTick) {
        ShipKey key = ship.ship();
        WarpRecord before = records.get(key);
        records.put(key, step.record());
        if (!step.record().equals(before)) {
            dirty = true;
        }
        prepareFor(ship, before, step.record());
        boolean demanded = false;
        for (WarpEffect effect : step.effects()) {
            if (effect instanceof WarpEffect.DemandPower demand) {
                demands.put(key, demand.watts());
                demanded = true;
            } else if (effect instanceof WarpEffect.BeginEngage) {
                beginEngage(ship, step.record(), tick);
            } else if (effect instanceof WarpEffect.MoveToCorridor) {
                // The machine names the corridor move on every tick from the end of the spin-up until she departs,
                // so a tick missed is not a spin-up lost; it is queued once.
                if (!pendingMoves.containsKey(key) && !settling.containsKey(key)
                        && journalOf(key).stage() == WarpJournal.Stage.NONE) {
                    queueCorridorMove(ship, step.record());
                }
            } else if (effect instanceof WarpEffect.MoveToLanePoint move) {
                queueLaneMove(ship, step.record(), move);
            } else if (effect instanceof WarpEffect.Alert alert) {
                tellCrew(key, alert.text());
            } else if (effect instanceof WarpEffect.Alarm alarm) {
                sources.alarm().accept(key, alarm.kind());
            }
        }
        State now = step.record().state();
        boolean powered = now == State.VALIDATING || now == State.CHARGING || now == State.READY
                || now == State.TRANSIT;
        if (!demanded && (fromTick || !powered)) {
            demands.remove(key);
        }
        // Aborted during the spin-up: the hull the spin-up held still is let go and the bubble's roster dropped.
        if (before != null && before.state() == State.ENGAGING && now != State.ENGAGING && now != State.TRANSIT
                && !pendingMoves.containsKey(key) && !settling.containsKey(key)) {
            ships.holdStill(key, false);
            // Issue #664 (B6): a hull the warp held, let go where she was moved, settles as recovery.
            dev.voidcraft.bootstrap.collision.SoftContactGrants.recovery(key,
                    dev.voidcraft.model.collision.ContactAuthorization.Cause.TELEPORTED);
            rosters.remove(key);
            LOGGER.info("WARP-SPINDOWN ship={} request={} state={}: hull released", key, before.request(), now);
        }
    }

    /**
     * Destination preparation (ADR-0171 D2): a drive that starts charging reserves her corridor slot and tickets its
     * chunks, so they are generated and loaded long before the bubble carries her there; a drive that stands down
     * before transit gives the slot and the tickets back.
     */
    private void prepareFor(ShipHandle ship, WarpRecord before, WarpRecord after) {
        ShipKey key = ship.ship();
        WarpJournal journal = journalOf(key);
        boolean charging = after.state() == State.VALIDATING || after.state() == State.CHARGING
                || after.state() == State.READY || after.state() == State.ENGAGING;
        if (charging && journal.slot() < 0 && journal.stage() == WarpJournal.Stage.NONE) {
            int slot = freeSlot();
            if (slot >= 0) {
                journals.put(key, new WarpJournal(key, after.request(), WarpJournal.Stage.NONE, slot, Optional.empty(),
                        journal.moveGeneration()));
                prepare(key, "corridor", slotPoint(slot));
                dirty = true;
            }
        } else if (!charging && !after.state().inWarp() && journal.stage() == WarpJournal.Stage.NONE
                && journal.slot() >= 0 && (before == null || before.state() != State.ENGAGING
                || after.state() != State.TRANSIT)) {
            journals.put(key, new WarpJournal(key, journal.request(), WarpJournal.Stage.NONE, -1, Optional.empty(),
                    journal.moveGeneration()));
            release(key, "corridor");
            dirty = true;
        }
    }

    /**
     * Tickets every chunk the hull and her riders will stand in at {@code at}: her bounding radius and a margin of
     * {@link #PREPARE_MARGIN_CHUNKS} chunks, capped at {@link #PREPARE_MAX_RADIUS_CHUNKS}. Seen live (2026-11-21): a
     * rider's own movement packets ran collision checks against chunks still being built, and the server thread waited
     * on them for seconds; a chunk of {@code voidcraft:space} is 64 sections tall, so building one is not cheap. The
     * tickets load the chunks off the server thread, and {@link #prepared} says when all of them are built.
     */
    private void prepare(ShipKey ship, String purpose, WorldPoint at) {
        prepare(ship, purpose, at, 0, 0);
    }

    /**
     * As {@link #prepare(ShipKey, String, WorldPoint)}, and along the track she coasts down after a drop-out: every
     * chunk within the same radius of where she will be over her first {@link #TRACK_SECONDS} seconds at this
     * velocity, at most {@link #PREPARE_MAX_CHUNKS} in all. Seen live (2026-11-22): a hull dropping out at speed into
     * space nobody had visited carried her riders out of the ticketed square within seconds, and their movement
     * packets waited on the server thread for chunks still being built until the watchdog stopped the server.
     */
    private void prepare(ShipKey ship, String purpose, WorldPoint at, double velocityX, double velocityZ) {
        ServerLevel level = server.getLevel(SpaceDimension.LEVEL);
        if (level == null) {
            return;
        }
        ChunkPos centre = new ChunkPos(net.minecraft.core.BlockPos.containing(at.x(), 0, at.z()));
        Held already = prepared.getOrDefault(ship, Map.of()).get(purpose);
        if (already != null && already.centre().equals(centre)) {
            return;
        }
        if (already != null) {
            // A different destination than the one prepared (a drop-out short of the lane's end, an arrival stepped
            // clear of another hull): the old tickets go back and the new place is built (Issue #43 review).
            release(ship, purpose);
        }
        Map<String, Held> held = prepared.computeIfAbsent(ship, ignored -> new HashMap<>());
        int reach = prepareRadiusChunks(ships.directory().resolve(ship).value()
                .flatMap(handle -> ships.blocks().extentOf(handle).value()).map(WarpRuntime::radiusOf).orElse(48f));
        java.util.LinkedHashSet<ChunkPos> wanted = new java.util.LinkedHashSet<>();
        for (ChunkPos step : trackChunks(at.x(), at.z(), velocityX, velocityZ)) {
            for (int dx = -reach; dx <= reach && wanted.size() < PREPARE_MAX_CHUNKS; dx++) {
                for (int dz = -reach; dz <= reach && wanted.size() < PREPARE_MAX_CHUNKS; dz++) {
                    wanted.add(new ChunkPos(step.x + dx, step.z + dz));
                }
            }
        }
        List<ChunkPos> tickets = new ArrayList<>(wanted);
        for (ChunkPos pos : tickets) {
            if (ticketCounts.merge(pos, 1, Integer::sum) == 1) {
                level.getChunkSource().addRegionTicket(TICKET, pos, 1, pos);
            }
        }
        held.put(purpose, new Held(centre, tickets));
        LOGGER.info("WARP-PREPARE ship={} {} {} chunks round {}", ship, purpose, tickets.size(), centre);
    }

    /**
     * @return the chunks her centre passes over in {@link #TRACK_SECONDS} at this velocity, from {@code (x, z)},
     *     the first being the one she starts in
     */
    static List<ChunkPos> trackChunks(double x, double z, double velocityX, double velocityZ) {
        List<ChunkPos> track = new ArrayList<>();
        track.add(new ChunkPos(net.minecraft.core.SectionPos.blockToSectionCoord(x),
                net.minecraft.core.SectionPos.blockToSectionCoord(z)));
        double speed = Math.hypot(velocityX, velocityZ);
        if (!(speed > 0)) {
            return track;
        }
        double length = speed * TRACK_SECONDS;
        for (double d = 8; d <= length; d += 8) {
            ChunkPos step = new ChunkPos(net.minecraft.core.SectionPos.blockToSectionCoord(x + velocityX / speed * d),
                    net.minecraft.core.SectionPos.blockToSectionCoord(z + velocityZ / speed * d));
            if (!step.equals(track.get(track.size() - 1))) {
                track.add(step);
            }
        }
        return track;
    }

    /** @return the chunk radius ticketed round a destination for a hull of this bounding radius, in metres */
    static int prepareRadiusChunks(float radiusMetres) {
        int hull = (int) Math.ceil(Math.max(0f, radiusMetres) / 16.0);
        return Math.min(PREPARE_MAX_RADIUS_CHUNKS, hull + PREPARE_MARGIN_CHUNKS);
    }

    /**
     * Whether every chunk ticketed for a purpose is built, read without waiting: {@code getChunkNow} never blocks,
     * where {@code hasChunk} on the server thread waits for a chunk that is scheduled but not yet built.
     */
    private boolean prepared(ShipKey ship, String purpose) {
        ServerLevel level = server.getLevel(SpaceDimension.LEVEL);
        Held held = prepared.getOrDefault(ship, Map.of()).get(purpose);
        if (level == null || held == null) {
            return false;
        }
        for (ChunkPos pos : held.tickets()) {
            if (level.getChunkSource().getChunkNow(pos.x, pos.z) == null) {
                return false;
            }
        }
        return true;
    }

    private void release(ShipKey ship, String purpose) {
        Map<String, Held> held = prepared.get(ship);
        if (held == null) {
            return;
        }
        Held tickets = held.remove(purpose);
        if (tickets != null) {
            releaseTickets(tickets.tickets());
        }
        if (held.isEmpty()) {
            prepared.remove(ship);
        }
    }

    private void beginEngage(ShipHandle ship, WarpRecord record, TickStamp tick) {
        // Her key must survive a crash for recovery to find her: written before the spin-up's moves.
        ships.persistIdentities();
        sources.helm().releaseForWarp(ship.ship(), tick);
        ships.holdStill(ship.ship(), true);
        // Counted for the log only. Whoever steps off or aboard before she moves changes it, so nothing is told or
        // decided by it: enter() takes the roster as the move is made (ADR-0171 Amendment 7).
        LOGGER.info("WARP-ENGAGE ship={} request={} spent={} riders={}", ship.ship(), record.request(),
                record.spentWattTicks(), takeRoster(ship).size());
    }

    private void queueCorridorMove(ShipHandle ship, WarpRecord record) {
        int reserved = journalOf(ship.ship()).slot();
        int slot = reserved >= 0 ? reserved : freeSlot();
        Optional<ShipFrame> frame = ships.state().frameOf(ship).value();
        WarpLeg leg = record.leg().orElseThrow();
        if (slot < 0 || frame.isEmpty()) {
            LOGGER.error("WARP-MOVE ship={} has no corridor slot or pose; the spin-up is aborted", ship.ship());
            fail(ship, record, "no corridor slot was free");
            return;
        }
        WorldPoint at = slotPoint(slot);
        Rotation heading = headingAlong(ship.ship(), leg).orElse(frame.get().rotation());
        Motion target = new Motion(new ShipFrame(frame.get().dimension(), frame.get().modelAnchor(), at, heading,
                frame.get().scale()), WorldVector.ZERO, WorldVector.ZERO);
        WarpJournal journal = journalOf(ship.ship());
        journals.put(ship.ship(), new WarpJournal(ship.ship(), record.request(), WarpJournal.Stage.CORRIDOR_INTENT,
                slot, Optional.of(at), journal.moveGeneration() + 1));
        long generation = saveNow();
        pendingMoves.put(ship.ship(), new PendingMove(ship.ship(), record.request(), generation, target, true,
                Warp.DropCause.NONE));
    }

    private void queueLaneMove(ShipHandle ship, WarpRecord record, WarpEffect.MoveToLanePoint move) {
        WarpLeg leg = record.leg().orElseThrow();
        Optional<ShipFrame> frame = ships.state().frameOf(ship).value();
        if (frame.isEmpty()) {
            // No pose published this tick: tried again next tick, never dropped (Issue #43 review).
            if (laneRetry.put(ship.ship(), move) == null) {
                LOGGER.warn("WARP-MOVE ship={} has no pose yet; her placement is tried again each tick", ship.ship());
            }
            return;
        }
        laneRetry.remove(ship.ship());
        Optional<WorldPoint> point = lanePoint(ship.ship(), leg, move.reachedPermille(), move.arrival());
        if (point.isEmpty()) {
            // Her lane can no longer be worked out (its systems are gone from the charts): she is put back where she
            // left normal space, or at the space dimension's default arrival, never left in the corridor.
            WorldPoint fallback = departedFrom.getOrDefault(ship.ship(),
                    dev.voidcraft.bootstrap.shipmove.SpaceRelocationPlanner.DEFAULT_ARRIVAL);
            LOGGER.error("WARP-MOVE ship={} has no lane point for {}; she is placed at {}", ship.ship(), leg.lane(),
                    fallback);
            point = Optional.of(new WorldPoint(fallback.x(), CORRIDOR_Y, fallback.z()));
        }
        Optional<BlockRegion> extent = ships.blocks().extentOf(ship).value();
        Rotation heading = headingAlong(ship.ship(), leg).orElse(frame.get().rotation());
        WorldPoint clear = clearArrival(ship.ship(), frame.get(), extent, point.get(), heading, leg);
        WorldVector velocity = direction(ship.ship(), leg).map(d -> new WorldVector(d.x() * speedFor(move),
                d.y() * speedFor(move), d.z() * speedFor(move))).orElse(WorldVector.ZERO);
        Motion target = new Motion(new ShipFrame(frame.get().dimension(), frame.get().modelAnchor(), clear, heading,
                frame.get().scale()), velocity, WorldVector.ZERO);
        WarpJournal journal = journalOf(ship.ship());
        journals.put(ship.ship(), new WarpJournal(ship.ship(), record.request(), WarpJournal.Stage.PLACE_INTENT,
                journal.slot(), Optional.of(clear), journal.moveGeneration() + 1));
        long generation = saveNow();
        pendingMoves.put(ship.ship(), new PendingMove(ship.ship(), record.request(), generation, target, false,
                move.cause()));
    }

    /**
     * The motion a hull is put at her lane point with. With anyone aboard she drops out at rest: seen live (owner
     * playtest, 2026-11-22), a hull put there at 40 m/s (an emergency drop-out) or 120 m/s (an arrival) left every
     * player she carried behind, because the crew are placed at her settled pose with their drag state forgotten for
     * {@link ShipCrewCarrier#SETTLE_TICKS} ticks, and a weightless player is carried by nothing in between: she was
     * 6 m away the next tick and gone in seconds. ADR-0170 Amendment 1 found the same of a planet crossing and delivers
     * a crewed hull at rest the same way. With nobody aboard she keeps the lane's velocity.
     */
    static Motion laneMotion(Motion target, List<?> aboard) {
        if (aboard.isEmpty()) {
            return target;
        }
        return new Motion(target.frame(), WorldVector.ZERO, WorldVector.ZERO);
    }

    private double speedFor(WarpEffect.MoveToLanePoint move) {
        return move.arrival() ? config.arrivalSpeed() : DROP_OUT_SPEED;
    }

    /** The spin-up could not take her into the corridor: she is let go where she is and the field has vented. */
    private void fail(ShipHandle ship, WarpRecord record, String why) {
        ships.holdStill(ship.ship(), false);
        // Issue #664 (B6): a hull the warp held, let go where she was moved, settles as recovery.
        dev.voidcraft.bootstrap.collision.SoftContactGrants.recovery(ship.ship(),
                dev.voidcraft.model.collision.ContactAuthorization.Cause.TELEPORTED);
        cleanUp(ship.ship());
        records.put(ship.ship(), settled(record, State.COOLDOWN, Warp.DropCause.DESTINATION_LOST));
        tellCrew(ship.ship(), "Warp drive failed to engage: " + why + ". The field vented.");
        dirty = true;
    }

    // -------------------------------------------------------------------------------------------------- P8

    /**
     * P8: recovery, moves whose journal entries are durable, moves the engine has finished, the bubble's riders,
     * and players placed back aboard on rejoin.
     *
     * @param tick the tick
     */
    public void p8(TickStamp tick) {
        noticeLost();
        recover();
        for (Map.Entry<ShipKey, WarpEffect.MoveToLanePoint> retry : List.copyOf(laneRetry.entrySet())) {
            Optional<ShipHandle> handle = ships.directory().resolve(retry.getKey()).value();
            WarpRecord record = recordOf(retry.getKey());
            if (handle.isEmpty() || (record.state() != State.DROPPING_OUT && record.state() != State.ARRIVING)) {
                laneRetry.remove(retry.getKey());
                continue;
            }
            queueLaneMove(handle.get(), record, retry.getValue());
        }
        long acknowledged = store.acknowledged();
        for (PendingMove move : List.copyOf(pendingMoves.values())) {
            if (move.generation() > acknowledged && !store.savesRefused()) {
                // A write that failed is never retried by the store: past a while, the journal is saved again
                // under a new generation and the move waits for that one (Issue #43 review).
                if (waitingForSave.merge(move.ship(), 1, Integer::sum) >= SAVE_RETRY_TICKS) {
                    waitingForSave.remove(move.ship());
                    LOGGER.warn("WARP-MOVE ship={} journal entry not on disk after {} ticks ({}); saving again",
                            move.ship(), SAVE_RETRY_TICKS, store.lastFailure().map(Throwable::getMessage)
                                    .orElse("no failure reported"));
                    pendingMoves.put(move.ship(), new PendingMove(move.ship(), move.request(), saveNow(),
                            move.target(), move.corridor(), move.cause()));
                }
                continue;
            }
            waitingForSave.remove(move.ship());
            if (!faultPause.isEmpty() && faultPause.equals(move.corridor() ? "corridor" : "arrival")) {
                if (faultPaused.add(move.ship())) {
                    LOGGER.warn("WARP-FAULTPAUSE ship={} request={} move={} journalled and acknowledged; held",
                            move.ship(), move.request(), faultPause);
                }
                continue;
            }
            // Destination preparation: every chunk she and her riders will stand in is built before the hull is
            // moved into it, so the engine, the server's collision checks and every client meet her there; past the
            // wait, she goes anyway and the log says so.
            WorldPoint at = move.target().frame().worldAnchor();
            String purpose = move.corridor() ? "corridor" : "arrival";
            prepare(move.ship(), purpose, at, move.corridor() ? 0 : move.target().linearVelocity().x(),
                    move.corridor() ? 0 : move.target().linearVelocity().z());
            int waited = waitingForChunk.merge(move.ship(), 1, Integer::sum);
            boolean ready = prepared(move.ship(), purpose);
            if (!ready && waited < CHUNK_WAIT_TICKS) {
                continue;
            }
            if (!ready) {
                LOGGER.warn("WARP-MOVE ship={} {} chunks not built after {} ticks; moving anyway", move.ship(),
                        purpose, CHUNK_WAIT_TICKS);
            } else if (waited > 1) {
                LOGGER.info("WARP-MOVE ship={} waited {} ticks for her {} chunks", move.ship(), waited, purpose);
            }
            waitingForChunk.remove(move.ship());
            pendingMoves.remove(move.ship());
            enter(move);
        }
        for (Map.Entry<ShipKey, Long> entry : List.copyOf(arrivalReleaseAt.entrySet())) {
            if (clock >= entry.getValue()) {
                arrivalReleaseAt.remove(entry.getKey());
                release(entry.getKey(), "arrival");
            }
        }
        for (Settling s : List.copyOf(settling.values())) {
            settle(s, tick);
        }
        keepAboard();
        checkBubbles();
        placeRejoined();
        crew.settle(server);
    }

    /**
     * A ship in transit, or being taken out of it, whom the engine no longer has active and is not moving (deleted by a
     * command, or by her last block) is recovered as after a crash, from where she is found. Until she is, nobody is
     * aboard her: her riders are told so in this tick (ADR-0171 Amendment 7).
     */
    private void noticeLost() {
        for (WarpRecord record : List.copyOf(records.values())) {
            ShipKey ship = record.ship();
            if (!record.state().inWarp() || recovering.containsKey(ship)) {
                continue;
            }
            boolean answered = settling.containsKey(ship) || pendingMoves.containsKey(ship)
                    || ships.directory().resolve(ship).value().flatMap(h -> ships.state().frameOf(h).value())
                            .isPresent();
            if (hulls.lost(ship, server.getTickCount(), record.state(), answered)) {
                engineIds.engineIdFor(ship).or(() -> Optional.ofNullable(clientIds.get(ship)))
                        .ifPresent(id -> lostIds.put(ship, id));
                recovering.put(ship, true);
                LOGGER.warn("WARP-LOST ship={} state={} engine_ship={}: the engine has no pose for her", ship,
                        record.state(), lostIds.get(ship));
            }
        }
    }

    private void enter(PendingMove move) {
        Optional<ShipHandle> handle = ships.directory().resolve(move.ship()).value();
        if (handle.isEmpty()) {
            LOGGER.warn("WARP-MOVE ship={} is not active; her move waits for recovery", move.ship());
            recovering.put(move.ship(), true);
            return;
        }
        // The bubble carries whoever is aboard as the move is made, where they stand now: not who stood where at
        // ENGAGE (Issue #43 review: a rider who walked aft in transit was put back on the bridge, one who stepped off
        // in the spin-up was carried into the corridor, and a restart or a rejoin left people behind).
        standUpInBubble(handle.get());
        List<Rider> aboard = takeRoster(handle.get());
        rosters.put(move.ship(), aboard);
        LOGGER.info("WARP-ROSTER ship={} into={} riders={}", move.ship(), move.corridor() ? "corridor" : "lane",
                aboard.size());
        for (Rider rider : aboard) {
            ServerPlayer player = rider.player() ? server.getPlayerList().getPlayer(rider.id()) : null;
            if (player != null && !player.isPassenger()) {
                crew.release(player);
            }
        }
        List<ChunkPos> tickets = List.of();
        Motion target = move.target();
        if (!move.corridor()) {
            // She is let go before the placement, so the engine rebuilds her body at the velocity she is given.
            ships.holdStill(move.ship(), false);
            // Issue #664 (B6): a hull the warp held, let go where she was moved, settles as recovery.
            dev.voidcraft.bootstrap.collision.SoftContactGrants.recovery(move.ship(),
                    dev.voidcraft.model.collision.ContactAuthorization.Cause.TELEPORTED);
            target = laneMotion(move.target(), aboard);
        }
        Optional<ShipFrame> before = ships.state().frameOf(handle.get()).value();
        WorldPoint source = before.map(ShipFrame::worldAnchor).orElse(move.target().frame().worldAnchor());
        Warp.Sighting leaving = seen(handle.get(), before.orElse(move.target().frame()), velocityOf(handle.get()));
        try {
            ShipHandle fenced = ships.beginWarpMove(handle.get(), target);
            settling.put(move.ship(), new Settling(move.ship(), move.request(), fenced, move.corridor(), target,
                    tickets, source));
            lastMoveClock = clock;
            if (move.corridor()) {
                // Now, not when the engine has settled her: whoever watches sees her vanish from here this tick.
                announce(move.ship(), Warp.EventKind.DEPART, leaving);
            }
            LOGGER.info("WARP-MOVE ship={} request={} into={} at={} velocity={} riders={}", move.ship(),
                    move.request(), move.corridor() ? "corridor" : "lane", target.frame().worldAnchor(),
                    target.linearVelocity(), aboard.size());
        } catch (RuntimeException refused) {
            LOGGER.error("WARP-MOVE ship={} was refused by the engine: {}", move.ship(), refused.getMessage());
            releaseTickets(tickets);
            recovering.put(move.ship(), true);
        }
    }

    /**
     * Whoever in her bubble rides something that is not a ship's seat, a boat or a horse on her deck, is stood up from
     * it before she is moved, as a planet crossing does. The move carries people and vehicles one by one, a rider
     * cannot be placed while it rides, and a boat with a player in it is not an entity the bubble counts: apart, both
     * go with her (ADR-0171 Amendment 7).
     */
    private void standUpInBubble(ShipHandle ship) {
        ServerLevel level = server.getLevel(SpaceDimension.LEVEL);
        Optional<ShipFrame> frame = ships.state().frameOf(ship).value();
        Optional<BlockRegion> extent = ships.blocks().extentOf(ship).value();
        if (level == null || frame.isEmpty() || extent.isEmpty()) {
            return;
        }
        WarpCrew.Bubble bubble = bubbleRound(ship.ship(), frame.get(), extent.get());
        for (ServerPlayer player : level.players()) {
            if (player.isPassenger() && WarpCrew.aboard(personOf(player), bubble)) {
                standUp(ship.ship(), player);
            }
        }
    }

    /** Stands a player up from a loose vehicle. A ship's seat keeps them: it is part of its ship and goes with her. */
    private void standUp(ShipKey ship, ServerPlayer player) {
        if (player.isPassenger() && ships.shipMountedBy(player).isEmpty()) {
            LOGGER.info("WARP-STOOD-UP ship={} rider={}", ship, player.getGameProfile().getName());
            player.stopRiding();
        }
    }

    private void settle(Settling s, TickStamp tick) {
        s.ticks++;
        Optional<ShipFrame> frame;
        try {
            frame = ships.settleWarpMove(s.fenced, SpaceDimension.KEY);
        } catch (IllegalStateException lost) {
            LOGGER.error("WARP-MOVE ship={} was lost on her way: {}", s.ship, lost.getMessage());
            settling.remove(s.ship);
            releaseTickets(s.tickets);
            recovering.put(s.ship, true);
            return;
        }
        if (frame.isEmpty()) {
            if (s.ticks == SETTLE_TICKS) {
                LOGGER.warn("WARP-MOVE ship={} has not settled after {} ticks", s.ship, SETTLE_TICKS);
            }
            return;
        }
        settling.remove(s.ship);
        hulls.forget(s.ship);
        ShipHandle handle = ships.directory().resolve(s.ship).value().orElse(null);
        if (handle == null) {
            recovering.put(s.ship, true);
            releaseTickets(s.tickets);
            return;
        }
        driftLogged.clear();
        placeRiders(s.ship, frame.get());
        settledAt.put(s.ship, clock);
        WarpRecord record = recordOf(s.ship);
        WarpJournal journal = journalOf(s.ship);
        if (s.corridor) {
            ships.holdStill(s.ship, true);
            journals.put(s.ship, new WarpJournal(s.ship, s.request, WarpJournal.Stage.IN_CORRIDOR, journal.slot(),
                    journal.target(), journal.moveGeneration()));
            apply(handle, machine.departed(record, s.request, clock), tick, false);
            departedFrom.put(s.ship, s.source);
            record.leg().ifPresent(leg -> lanePoint(s.ship, leg, 1000, true).ifPresent(at -> {
                WorldVector along = direction(s.ship, leg).orElse(new WorldVector(0, 0, 0));
                prepare(s.ship, "arrival", at, along.x() * config.arrivalSpeed(), along.z() * config.arrivalSpeed());
            }));
            LOGGER.info("WARP-DEPART ship={} request={} slot={}", s.ship, s.request, journal.slot());
        } else {
            ships.holdStill(s.ship, false);
            // Issue #664 (B6): a hull the warp held, let go where she was moved, settles as recovery.
            dev.voidcraft.bootstrap.collision.SoftContactGrants.recovery(s.ship,
                    dev.voidcraft.model.collision.ContactAuthorization.Cause.TELEPORTED);
            journals.put(s.ship, new WarpJournal(s.ship, s.request, WarpJournal.Stage.NONE, -1, Optional.empty(),
                    journal.moveGeneration()));
            Warp.State was = record.state();
            Optional<WarpLeg> flown = record.leg();
            announce(s.ship, was == State.ARRIVING ? Warp.EventKind.ARRIVE : Warp.EventKind.DROP_OUT,
                    seen(handle, frame.get(), s.target.linearVelocity()));
            apply(handle, machine.placed(record, s.request, clock), tick, false);
            if (was == State.ARRIVING && flown.filter(WarpLeg::inSystem).isPresent()) {
                arrivals.add(new Arrival(s.ship, flown.get(), clock + ARRIVAL_ENTRY_DELAY_TICKS));
            }
            rosters.remove(s.ship);
            departedFrom.remove(s.ship);
            release(s.ship, "corridor");
            release(s.ship, "recover");
            arrivalReleaseAt.put(s.ship, clock + ARRIVAL_HOLD_TICKS);
            LOGGER.info("WARP-{} ship={} request={} reached={} at={}", was == State.ARRIVING ? "ARRIVE" : "DROPOUT",
                    s.ship, s.request, record.reachedPermille(), frame.get().worldAnchor());
        }
        dirty = true;
        releaseTickets(s.tickets);
    }

    private void placeRiders(ShipKey ship, ShipFrame frame) {
        ServerLevel level = server.getLevel(SpaceDimension.LEVEL);
        if (level == null) {
            return;
        }
        List<Rider> players = rosters.getOrDefault(ship, List.of()).stream().filter(Rider::player).toList();
        if (!players.isEmpty()) {
            watches.put(ship, new Watch(players, clock + PLACEMENT_WATCH_TICKS, new HashMap<>()));
        }
        for (Rider rider : rosters.getOrDefault(ship, List.of())) {
            WorldPoint at = frame.toWorld(rider.local());
            if (rider.player()) {
                ServerPlayer player = server.getPlayerList().getPlayer(rider.id());
                if (player != null) {
                    // Back in the boat while the engine moved her: neither would be placed.
                    standUp(ship, player);
                }
                if (player != null && !player.isPassenger()) {
                    LOGGER.info("WARP-PLACE ship={} rider={} local={} at={} frame={} from=({}, {}, {})", ship,
                            rider.name(), rider.local(), at, frame.worldAnchor(), Math.round(player.getX()),
                            Math.round(player.getY()), Math.round(player.getZ()));
                    crew.place(player, level, frame, rider.local(), rider.look());
                    player.resetFallDistance();
                }
            } else {
                Entity entity = level.getEntity(rider.id());
                if (entity != null && !entity.isPassenger()) {
                    float yaw = (float) ShipCrewCarrier.lookOut(frame, rider.look()).yaw();
                    entity.setYRot(yaw);
                    entity.setYHeadRot(yaw);
                    entity.setYBodyRot(yaw);
                    entity.teleportTo(at.x(), at.y(), at.z());
                    entity.setDeltaMovement(0, 0, 0);
                }
            }
        }
    }

    /**
     * For {@link #PLACEMENT_WATCH_TICKS} after a move, a player it placed whom the server finds off her hull is put
     * back where they stood (ADR-0171 Amendment 3): the server decides where her crew are, not a client's drag.
     */
    private void keepAboard() {
        if (watches.isEmpty()) {
            return;
        }
        ServerLevel level = server.getLevel(SpaceDimension.LEVEL);
        for (Map.Entry<ShipKey, Watch> entry : List.copyOf(watches.entrySet())) {
            ShipKey ship = entry.getKey();
            Watch watch = entry.getValue();
            if (level == null || clock > watch.until()) {
                watches.remove(ship);
                continue;
            }
            if (settling.containsKey(ship) || pendingMoves.containsKey(ship)) {
                continue;
            }
            Optional<ShipHandle> handle = ships.directory().resolve(ship).value();
            Optional<ShipFrame> frame = handle.flatMap(h -> ships.state().frameOf(h).value());
            Optional<BlockRegion> extent = handle.flatMap(h -> ships.blocks().extentOf(h).value());
            if (frame.isEmpty() || extent.isEmpty()) {
                continue;
            }
            for (Rider rider : watch.riders()) {
                ServerPlayer player = server.getPlayerList().getPlayer(rider.id());
                if (player == null || player.isPassenger() || !player.isAlive() || player.level() != level) {
                    continue;
                }
                WorldPoint now = new WorldPoint(player.getX(), player.getY(), player.getZ());
                if (ShipCrewCarrier.inside(extent.get(), ShipCrewCarrier.feetOf(frame.get(), now,
                        player.getEyeHeight()))) {
                    continue;
                }
                long[] tried = watch.tries().computeIfAbsent(rider.id(),
                        ignored -> new long[] {0, -PLACEMENT_WATCH_SPACING});
                if (tried[0] >= PLACEMENT_WATCH_TRIES || clock - tried[1] < PLACEMENT_WATCH_SPACING) {
                    continue;
                }
                tried[0]++;
                tried[1] = clock;
                LOGGER.warn("WARP-REPLACE ship={} rider={} was {} m from her after the move; put back aboard ({}/{})",
                        ship, rider.name(), Math.round(distance(now, frame.get().toWorld(rider.local()))), tried[0],
                        PLACEMENT_WATCH_TRIES);
                crew.place(player, level, frame.get(), rider.local());
                player.resetFallDistance();
            }
        }
    }

    /** Everyone in a transit bubble who has left it falls out of warp at the lane point the drive has reached. */
    private void checkBubbles() {
        ServerLevel level = server.getLevel(SpaceDimension.LEVEL);
        if (level == null) {
            return;
        }
        for (Map.Entry<ShipKey, List<Rider>> entry : rosters.entrySet()) {
            ShipKey ship = entry.getKey();
            WarpRecord record = recordOf(ship);
            if (record.state() != State.TRANSIT || settling.containsKey(ship)) {
                continue;
            }
            Optional<ShipHandle> handle = ships.directory().resolve(ship).value();
            if (handle.isEmpty()) {
                continue;
            }
            if (clock - settledAt.getOrDefault(ship, Long.MIN_VALUE / 2) < BUBBLE_GRACE_TICKS) {
                continue;
            }
            Optional<ShipFrame> frame = ships.state().frameOf(handle.get()).value();
            Optional<BlockRegion> extent = ships.blocks().extentOf(handle.get()).value();
            if (frame.isEmpty() || extent.isEmpty()) {
                continue;
            }
            // The published frame must already be the one in her slot: a rider is never judged against the pose
            // she left (the state port can lag the engine's move by a tick or two).
            WarpJournal held = journalOf(ship);
            if (held.slot() < 0 || distance(frame.get().worldAnchor(), slotPoint(held.slot())) > AT_TARGET_METRES) {
                continue;
            }
            List<Rider> kept = new ArrayList<>();
            Map<Rider, Entity> fallen = new LinkedHashMap<>();
            for (Rider rider : entry.getValue()) {
                Entity entity = rider.player() ? server.getPlayerList().getPlayer(rider.id())
                        : level.getEntity(rider.id());
                if (entity == null) {
                    kept.add(rider);
                    continue;
                }
                Optional<ShipKey> seat = entity instanceof ServerPlayer player ? ships.shipMountedBy(player)
                        : Optional.empty();
                if (entity.level() != level || !entity.isAlive() || entity.isRemoved()
                        || seat.filter(sat -> !sat.equals(ship)).isPresent()) {
                    // Died, left the dimension, or took another ship's seat: not overboard, and not this bubble's to
                    // carry any more.
                    outsideSince.remove(rider.id());
                    LOGGER.info("WARP-LEFT ship={} rider={} alive={} dimension={} seat={}", ship, rider.name(),
                            entity.isAlive(), entity.level().dimension().location(),
                            seat.map(ShipKey::toString).orElse("none"));
                    continue;
                }
                boolean outside = !WarpCrew.inside(extent.get(),
                        frame.get().toModel(new WorldPoint(entity.getX(), entity.getY(), entity.getZ())), 0);
                // Her own seat holds a player wherever they read. A boat does not: whoever rides it off her is off her.
                if (!outside || seat.isPresent() || !rider.player() && entity.isPassenger()) {
                    if (outsideSince.remove(rider.id()) == null && driftLogged.add(rider.id())) {
                        ModelPoint now = frame.get().toModel(new WorldPoint(entity.getX(), entity.getY(),
                                entity.getZ()));
                        LOGGER.info("WARP-ABOARD ship={} rider={} placed={} now={}", ship, rider.name(),
                                rider.local(), now);
                    }
                    kept.add(rider);
                    continue;
                }
                // A rider falls out only after standing outside for a whole grace: one stale position, a client a
                // tick behind its own placement, is not a step off the deck.
                if (!outsideSince.containsKey(rider.id())) {
                    LOGGER.info("WARP-OUTSIDE ship={} rider={} world=({}, {}, {}) local={} frame={}", ship,
                            rider.name(), Math.round(entity.getX()), Math.round(entity.getY()),
                            Math.round(entity.getZ()), frame.get().toModel(new WorldPoint(entity.getX(),
                                    entity.getY(), entity.getZ())), frame.get().worldAnchor());
                }
                long since = outsideSince.computeIfAbsent(rider.id(), ignored -> clock);
                if (clock - since < BUBBLE_GRACE_TICKS) {
                    kept.add(rider);
                    continue;
                }
                outsideSince.remove(rider.id());
                fallen.put(rider, entity);
            }
            // Off her roster first: what the crew are told next is not told to whoever just stopped being one of them.
            entry.setValue(kept);
            fallen.forEach((rider, entity) -> fallOut(ship, record, rider, entity, level));
        }
    }

    private void fallOut(ShipKey ship, WarpRecord record, Rider rider, Entity entity, ServerLevel level) {
        int reached = WarpMachine.reachedAt(record, clock);
        WarpLeg leg = record.leg().orElseThrow();
        Optional<WorldPoint> point = putOnLane(ship, leg, reached, entity, level);
        if (point.isEmpty()) {
            return;
        }
        WorldPoint at = point.get();
        overboard.add(new Overboard(ship, rider.name(), leg.lane(), leg.from(), reached, at, clock));
        // Issue #43: MAN OVERBOARD, for everyone still aboard, and the star map marks where.
        sources.overboardAlert().accept(ship);
        tellCrew(ship, String.format(Locale.ROOT, "MAN OVERBOARD: %s fell out of the bubble %d%%"
                + " of the way from %s to %s. Their position is marked on the star map.", rider.name(), reached / 10,
                leg.fromName(), leg.toName()));
        if (overboard.size() > 256) {
            overboard.remove(0);
        }
        LOGGER.info("WARP-OVERBOARD ship={} rider={} reached={} at={}", ship, rider.name(), reached, at);
    }

    /**
     * Whom a ship that no longer exists had with her: they are at rest in a corridor nothing else ever enters, so they
     * are put out on her lane as if they had fallen from her bubble. She has no crew left to tell.
     */
    private void leaveOnLane(ShipKey ship, WarpRecord record) {
        ServerLevel level = server.getLevel(SpaceDimension.LEVEL);
        if (level == null || record.leg().isEmpty()) {
            return;
        }
        int reached = record.state() == State.TRANSIT ? WarpMachine.reachedAt(record, clock)
                : record.reachedPermille();
        for (Rider rider : rosters.getOrDefault(ship, List.of())) {
            Entity entity = rider.player() ? server.getPlayerList().getPlayer(rider.id())
                    : level.getEntity(rider.id());
            // A rider goes with what it rides, but her own seats went with her.
            boolean held = entity instanceof ServerPlayer player
                    ? ships.shipMountedBy(player).filter(seat -> !seat.equals(ship)).isPresent()
                    : entity != null && entity.isPassenger();
            if (entity == null || held || entity.level() != level || !entity.isAlive()
                    || entity.getX() < CORRIDOR_X - AT_TARGET_METRES
                    || entity.getZ() < CORRIDOR_Z - AT_TARGET_METRES) {
                continue;
            }
            putOnLane(ship, record.leg().get(), reached, entity, level).ifPresent(at -> LOGGER.info(
                    "WARP-STRANDED ship={} rider={} reached={} at={}", ship, rider.name(), reached, at));
        }
    }

    /** Puts someone out of the corridor at a point of her lane, at rest, and tells them where they are. */
    private Optional<WorldPoint> putOnLane(ShipKey ship, WarpLeg leg, int reached, Entity entity, ServerLevel level) {
        Optional<WorldPoint> point = lanePoint(ship, leg, Math.min(999, reached), false);
        if (point.isEmpty()) {
            return point;
        }
        WorldPoint at = point.get();
        if (entity instanceof ServerPlayer player) {
            crew.release(player);
            player.teleportTo(level, at.x(), at.y(), at.z(), player.getYRot(), player.getXRot());
            player.setDeltaMovement(0, 0, 0);
            dev.voidcraft.adapter.fabric.warp.WarpChat.tell(player, String.format(Locale.ROOT,
                    "You fell out of the warp bubble %d%% of the way from %s to %s. You are alone between the"
                            + " stars.", reached / 10, leg.fromName(), leg.toName()));
        } else {
            entity.teleportTo(at.x(), at.y(), at.z());
            entity.setDeltaMovement(0, 0, 0);
        }
        return point;
    }

    /** A player as the crew rule sees them this tick. */
    private WarpCrew.Person personOf(ServerPlayer player) {
        net.minecraft.resources.ResourceLocation level = player.level().dimension().location();
        return new WarpCrew.Person(player.getUUID(), new DimensionKey(level.getNamespace(), level.getPath()),
                new WorldPoint(player.getX(), player.getY(), player.getZ()), player.isAlive(),
                ships.shipMountedBy(player), player.latency / MILLISECONDS_PER_TICK);
    }

    /** Exactly what her bubble would take if she moved now: who stands in it, and nobody on any other ground. */
    private WarpCrew.Bubble bubbleRound(ShipKey ship, ShipFrame frame, BlockRegion extent) {
        return new WarpCrew.Bubble(ship, recordOf(ship).state(), frame.dimension(), Set.of(),
                Optional.of(new WarpCrew.Hull(frame, extent, 0)));
    }

    /**
     * Every ship a player might be aboard, as her bubble is this tick: the ones with a drive record, and the hull round
     * each player as last looked up (ADR-0171 Amendment 7).
     */
    private List<WarpCrew.Bubble> bubbles() {
        Set<ShipKey> considered = new java.util.LinkedHashSet<>(records.keySet());
        considered.addAll(carried.values());
        List<WarpCrew.Bubble> bubbles = new ArrayList<>(considered.size());
        for (ShipKey ship : considered) {
            State state = recordOf(ship).state();
            boolean moving = settling.containsKey(ship);
            Set<UUID> riders = WarpCrew.ridersOf(state, moving, recovering.containsKey(ship),
                    playersIn(rosters.getOrDefault(ship, List.of())), justPlaced(ship));
            Optional<WarpCrew.Hull> hull = moving ? Optional.empty() : hullOf(ship);
            if (moving) {
                hulls.forget(ship);
            }
            if (!riders.isEmpty() || hull.isPresent()) {
                bubbles.add(new WarpCrew.Bubble(ship, state,
                        hull.map(h -> h.frame().dimension()).orElse(SpaceDimension.KEY), riders, hull));
            }
        }
        return bubbles;
    }

    private Optional<WarpCrew.Hull> hullOf(ShipKey ship) {
        Optional<ShipHandle> handle = ships.directory().resolve(ship).value();
        Optional<ShipFrame> frame = handle.flatMap(h -> ships.state().frameOf(h).value());
        Optional<BlockRegion> extent = handle.flatMap(h -> ships.blocks().extentOf(h).value());
        WarpJournal held = journalOf(ship);
        if (recordOf(ship).state().inWarp() && held.stage() == WarpJournal.Stage.IN_CORRIDOR && held.slot() >= 0
                && frame.filter(f -> distance(f.worldAnchor(), slotPoint(held.slot())) > AT_TARGET_METRES)
                        .isPresent()) {
            // The published pose is still the one she left (it can lag the engine's move by a tick or two).
            return Optional.empty();
        }
        double speed = handle.flatMap(h -> ships.state().kinematicsOf(h).value())
                .map(k -> length(k.linearVelocityMetresPerSecond())).orElse(0.0);
        return hulls.observe(ship, server.getTickCount(),
                frame.flatMap(f -> extent.map(e -> new WarpCrew.Hull(f, e, 0))), speed);
    }

    /** The players her last move put on her deck, while the positions the server reads may still be the old ones. */
    private Set<UUID> justPlaced(ShipKey ship) {
        Watch watch = watches.get(ship);
        return watch == null || clock - settledAt.getOrDefault(ship, Long.MIN_VALUE / 2) >= BUBBLE_GRACE_TICKS
                ? Set.of() : playersIn(watch.riders());
    }

    private static Set<UUID> playersIn(List<Rider> riders) {
        Set<UUID> players = new java.util.HashSet<>();
        for (Rider rider : riders) {
            if (rider.player()) {
                players.add(rider.id());
            }
        }
        return players;
    }

    /**
     * A ship's crew, for everything her warp drive tells them: whoever {@link WarpCrew} says is aboard her now.
     *
     * @param ship the ship
     * @return the players
     */
    public List<ServerPlayer> crewOf(ShipKey ship) {
        List<WarpCrew.Bubble> bubbles = bubbles();
        List<ServerPlayer> crew = new ArrayList<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (WarpCrew.shipOf(personOf(player), bubbles).filter(ship::equals).isPresent()) {
                crew.add(player);
            }
        }
        return crew;
    }

    /**
     * Tells a ship's crew what her warp drive did (ADR-0171 D7), in chat: everyone aboard her and nobody else, so the
     * drive's every transition is visible to the crew and to no one outside. It is also the text alternative to the
     * HUD's warp strip.
     *
     * @param ship the ship
     * @param text the line
     */
    public void tellCrew(ShipKey ship, String text) {
        for (ServerPlayer player : crewOf(ship)) {
            dev.voidcraft.adapter.fabric.warp.WarpChat.tell(player, text);
        }
    }

    private List<Rider> takeRoster(ShipHandle ship) {
        List<Rider> riders = new ArrayList<>();
        ServerLevel level = server.getLevel(SpaceDimension.LEVEL);
        Optional<ShipFrame> frame = ships.state().frameOf(ship).value();
        Optional<BlockRegion> extent = ships.blocks().extentOf(ship).value();
        if (level == null || frame.isEmpty() || extent.isEmpty()) {
            return riders;
        }
        WarpCrew.Bubble bubble = bubbleRound(ship.ship(), frame.get(), extent.get());
        for (ServerPlayer player : level.players()) {
            WarpCrew.Person person = personOf(player);
            if (WarpCrew.aboard(person, bubble) && riders.size() < MAX_PLAYERS) {
                riders.add(new Rider(player.getUUID(), true, player.getGameProfile().getName(),
                        frame.get().toModel(person.at()),
                        ShipCrewCarrier.lookAboard(frame.get(), player.getYRot(), player.getXRot())));
            }
        }
        AABB box = worldBox(frame.get(), extent.get());
        int others = 0;
        for (Entity entity : level.getEntities((Entity) null, box, e -> !(e instanceof ServerPlayer))) {
            ModelPoint local = frame.get().toModel(new WorldPoint(entity.getX(), entity.getY(), entity.getZ()));
            if (WarpCrew.inside(extent.get(), local, 0) && !entity.isPassenger() && entity.shouldBeSaved()
                    && others < MAX_ENTITIES) {
                // Named by its type's key, not getName(): that returns a chat Component, which the composition root
                // may not reference (ADR-0002; checkArchitectureBytecode sees it where the source check cannot).
                riders.add(new Rider(entity.getUUID(), false,
                        net.minecraft.world.entity.EntityType.getKey(entity.getType()).getPath(), local,
                        ShipCrewCarrier.lookAboard(frame.get(), entity.getYRot(), entity.getXRot())));
                others++;
            }
        }
        return riders;
    }

    private int bubbleCount(ShipHandle ship, boolean players) {
        ServerLevel level = server.getLevel(SpaceDimension.LEVEL);
        Optional<ShipFrame> frame = ships.state().frameOf(ship).value();
        Optional<BlockRegion> extent = ships.blocks().extentOf(ship).value();
        if (level == null || frame.isEmpty() || extent.isEmpty()) {
            return 0;
        }
        int count = 0;
        if (players) {
            WarpCrew.Bubble bubble = bubbleRound(ship.ship(), frame.get(), extent.get());
            for (ServerPlayer player : level.players()) {
                if (WarpCrew.aboard(personOf(player), bubble)) {
                    count++;
                }
            }
            return count;
        }
        for (Entity entity : level.getEntities((Entity) null, worldBox(frame.get(), extent.get()),
                e -> !(e instanceof ServerPlayer) && !e.isPassenger() && e.shouldBeSaved())) {
            if (WarpCrew.inside(extent.get(), frame.get().toModel(new WorldPoint(entity.getX(), entity.getY(),
                    entity.getZ())), 0)) {
                count++;
            }
        }
        return count;
    }

    private static AABB worldBox(ShipFrame frame, BlockRegion extent) {
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, minZ = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        for (int corner = 0; corner < 8; corner++) {
            WorldPoint p = frame.toWorld(new ModelPoint(
                    (corner & 1) == 0 ? extent.min().x() - BUBBLE_MARGIN : extent.max().x() + 1 + BUBBLE_MARGIN,
                    (corner & 2) == 0 ? extent.min().y() - BUBBLE_MARGIN : extent.max().y() + 1 + 2 * BUBBLE_MARGIN,
                    (corner & 4) == 0 ? extent.min().z() - BUBBLE_MARGIN : extent.max().z() + 1 + BUBBLE_MARGIN));
            minX = Math.min(minX, p.x()); minY = Math.min(minY, p.y()); minZ = Math.min(minZ, p.z());
            maxX = Math.max(maxX, p.x()); maxY = Math.max(maxY, p.y()); maxZ = Math.max(maxZ, p.z());
        }
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    // -------------------------------------------------------------------------------------------------- recovery

    private void recover() {
        for (ShipKey ship : List.copyOf(recovering.keySet())) {
            WarpRecord record = recordOf(ship);
            WarpJournal journal = journalOf(ship);
            WarpRecovery.Seen seen = observe(ship, journal);
            WarpRecovery.Decision decision = WarpRecovery.decide(record, Optional.of(journal), seen);
            if (decision.action() == WarpRecovery.Action.WAIT) {
                continue;
            }
            recovering.remove(ship);
            // The tickets that loaded her stay until her warp ends (a resumed transit or a placement needs her
            // loaded until she is moved); every ending releases them.
            recoveryLoads.remove(ship);
            lostIds.remove(ship);
            LOGGER.info("WARP-RECOVER ship={} state={} stage={} seen={} action={}: {}", ship, record.state(),
                    journal.stage(), seen, decision.action(), decision.reason());
            Optional<ShipHandle> handle = ships.directory().resolve(ship).value();
            switch (decision.action()) {
                case NOTHING -> release(ship, "recover");
                case RESUME_TRANSIT -> {
                    handle.ifPresent(h -> ships.holdStill(ship, true));
                    // Whoever is aboard her in the corridor now (after a boot, nobody yet: rejoining crew are added
                    // as they are put back aboard) is her bubble's.
                    handle.ifPresent(h -> rosters.put(ship, takeRoster(h)));
                    if (journal.slot() >= 0) {
                        prepare(ship, "corridor", slotPoint(journal.slot()));
                    }
                    journals.put(ship, new WarpJournal(ship, record.request(), WarpJournal.Stage.IN_CORRIDOR,
                            journal.slot(), journal.target(), journal.moveGeneration()));
                    if (record.state() == State.ENGAGING) {
                        handle.ifPresent(h -> records.put(ship, machine.departed(record, record.request(), clock)
                                .record()));
                    }
                }
                case CANCEL_ENGAGE -> {
                    ships.holdStill(ship, false);
                    // Issue #664 (B6): a hull the warp held, let go where she was moved, settles as recovery.
                    dev.voidcraft.bootstrap.collision.SoftContactGrants.recovery(ship,
                            dev.voidcraft.model.collision.ContactAuthorization.Cause.TELEPORTED);
                    cleanUp(ship);
                    records.put(ship, settled(record, State.COOLDOWN, decision.cause()));
                    journals.put(ship, new WarpJournal(ship, record.request(), WarpJournal.Stage.NONE, -1,
                            Optional.empty(), journal.moveGeneration()));
                    tellCrew(ship, "The warp drive was restarted before the bubble formed. The"
                            + " field vented.");
                }
                case PLACE_AGAIN -> handle.ifPresent(h -> {
                    WarpRecord placing = record.state() == State.TRANSIT || record.state() == State.ENGAGING
                            ? machine.interdict(record, clock).record() : record;
                    records.put(ship, placing);
                    queueLaneMove(h, placing, new WarpEffect.MoveToLanePoint(placing.request(),
                            Math.min(1000, placing.reachedPermille()), placing.state() == State.ARRIVING,
                            placing.dropCause()));
                });
                case COMPLETE -> handle.ifPresent(h -> {
                    ships.holdStill(ship, false);
                    // Issue #664 (B6): a hull the warp held, let go where she was moved, settles as recovery.
                    dev.voidcraft.bootstrap.collision.SoftContactGrants.recovery(ship,
                            dev.voidcraft.model.collision.ContactAuthorization.Cause.TELEPORTED);
                    ships.state().frameOf(h).value().ifPresent(frame -> placeRiders(ship, frame));
                    cleanUp(ship);
                    journals.put(ship, new WarpJournal(ship, record.request(), WarpJournal.Stage.NONE, -1,
                            Optional.empty(), journal.moveGeneration()));
                    records.put(ship, machine.placed(record, record.request(), clock).record());
                });
                case SETTLE_WHERE_SHE_IS -> {
                    ships.holdStill(ship, false);
                    // Issue #664 (B6): a hull the warp held, let go where she was moved, settles as recovery.
                    dev.voidcraft.bootstrap.collision.SoftContactGrants.recovery(ship,
                            dev.voidcraft.model.collision.ContactAuthorization.Cause.TELEPORTED);
                    cleanUp(ship);
                    records.put(ship, settled(record, State.COOLDOWN, decision.cause()));
                    journals.put(ship, new WarpJournal(ship, record.request(), WarpJournal.Stage.NONE, -1,
                            Optional.empty(), journal.moveGeneration()));
                }
                case QUARANTINE -> {
                    if (seen == WarpRecovery.Seen.GONE) {
                        leaveOnLane(ship, record);
                    }
                    cleanUp(ship);
                    records.put(ship, settled(record, State.QUARANTINED, decision.cause()));
                }
                case WAIT -> { }
            }
            dirty = true;
        }
    }

    /**
     * Everything a ship's warp held in memory for a move, let go: her destinations' tickets, her roster, a move still
     * waiting, and where she left from. Every way a warp ends goes through here (Issue #43 review: recovery's endings
     * kept a stale corridor preparation that the next ARM then mistook for its own).
     */
    private void cleanUp(ShipKey ship) {
        release(ship, "corridor");
        release(ship, "arrival");
        release(ship, "recover");
        rosters.remove(ship);
        pendingMoves.remove(ship);
        waitingForChunk.remove(ship);
        waitingForSave.remove(ship);
        laneRetry.remove(ship);
        departedFrom.remove(ship);
        arrivalReleaseAt.remove(ship);
    }

    /**
     * A ship that is no longer active while she arms gives back her slot and its tickets and stands down; one that is
     * gone and idle is forgotten, so the records do not grow with every ship that ever armed (Issue #43 review).
     */
    private void sweepRetired() {
        for (ShipKey ship : List.copyOf(records.keySet())) {
            WarpRecord record = records.get(ship);
            // A quarantined drive is the operator's to release, and one cooling down settles by itself.
            if (recovering.containsKey(ship) || record.state().inWarp() || record.state() == State.QUARANTINED
                    || record.state() == State.RECOVERING || record.state() == State.COOLDOWN
                    || ships.directory().resolve(ship).value().isPresent()
                    || ships.transfers().handleOf(ship).isPresent()) {
                continue;
            }
            WarpJournal journal = journalOf(ship);
            if (journal.stage() != WarpJournal.Stage.NONE) {
                continue;
            }
            boolean arming = record.state() == State.VALIDATING || record.state() == State.CHARGING
                    || record.state() == State.READY;
            if (arming || journal.slot() >= 0) {
                cleanUp(ship);
                journals.put(ship, new WarpJournal(ship, journal.request(), WarpJournal.Stage.NONE, -1,
                        Optional.empty(), journal.moveGeneration()));
                records.put(ship, settled(record, State.IDLE, Warp.DropCause.NONE));
                demands.remove(ship);
                dirty = true;
                LOGGER.info("WARP-RETIRED ship={} is not active; her drive stood down from {}", ship, record.state());
            } else if (record.state() == State.IDLE) {
                records.remove(ship);
                journals.remove(ship);
                lastFacts.remove(ship);
                demands.remove(ship);
                dirty = true;
            }
        }
    }

    private WarpRecord settled(WarpRecord record, State state, Warp.DropCause cause) {
        return new WarpRecord(record.ship(), state, record.request(), clock, record.leg(), 0,
                record.servedWattTicks(), record.spentWattTicks(), record.heatMicro(), false, record.transitStartTick(),
                record.transitTicks(), record.reachedPermille(), cause, Refusal.NONE, 0, record.interrupted());
    }

    /**
     * After a restart Valkyrien Skies loads a ship only while a player is near her or her chunks hold tickets, and a
     * hull in a corridor slot, or one whose crew are offline, has neither: recovery would wait for her, then take her
     * for gone. Her saved pose and shipyard extent are read from the engine's own save (read only, as the planet
     * transfer's recovery does), and her chunks are ticketed so the engine loads her where she was saved. Bounded by
     * her extent's chunk columns and the preparation cap; released when her warp ends.
     *
     * @return the warp clock the load was asked at, or empty when her saved pose could not be read
     */
    private Optional<Long> loadForRecovery(ShipKey ship) {
        Optional<String> binding = ships.savedBindingOf(ship);
        if (binding.isEmpty()) {
            LOGGER.warn("WARP-RECOVER ship={} has no saved binding; she is loaded when a player comes near", ship);
            return Optional.empty();
        }
        var saved = ships.savedTransfers().inspect(worldDirectory, binding.get());
        if (saved.ship().isEmpty()) {
            LOGGER.warn("WARP-RECOVER ship={} saved pose unreadable ({}: {}); she is loaded when a player comes near",
                    ship, saved.state(), saved.diagnostic());
            return Optional.empty();
        }
        ServerLevel level = server.getLevel(SpaceDimension.LEVEL);
        if (level == null) {
            return Optional.empty();
        }
        var hull = saved.ship().get();
        java.util.LinkedHashSet<ChunkPos> wanted = new java.util.LinkedHashSet<>();
        BlockRegion extent = hull.extent();
        for (int cx = extent.min().x() >> 4; cx <= extent.max().x() >> 4 && wanted.size() < PREPARE_MAX_CHUNKS; cx++) {
            for (int cz = extent.min().z() >> 4; cz <= extent.max().z() >> 4 && wanted.size() < PREPARE_MAX_CHUNKS;
                    cz++) {
                wanted.add(new ChunkPos(cx, cz));
            }
        }
        WorldPoint at = hull.motion().frame().worldAnchor();
        wanted.add(new ChunkPos(net.minecraft.core.SectionPos.blockToSectionCoord(at.x()),
                net.minecraft.core.SectionPos.blockToSectionCoord(at.z())));
        List<ChunkPos> tickets = new ArrayList<>(wanted);
        for (ChunkPos pos : tickets) {
            if (ticketCounts.merge(pos, 1, Integer::sum) == 1) {
                level.getChunkSource().addRegionTicket(TICKET, pos, 1, pos);
            }
        }
        release(ship, "recover");
        prepared.computeIfAbsent(ship, ignored -> new HashMap<>()).put("recover", new Held(tickets.get(0), tickets));
        LOGGER.info("WARP-RECOVER ship={} not loaded; ticketed {} chunks for her hull saved at {}", ship,
                tickets.size(), at);
        return Optional.of(clock);
    }

    private WarpRecovery.Seen observe(ShipKey ship, WarpJournal journal) {
        Optional<ShipHandle> handle = ships.directory().resolve(ship).value();
        if (handle.isEmpty()) {
            Long lostId = lostIds.get(ship);
            if (lostId != null && !engineIds.knownEngineIds().contains(lostId)) {
                return WarpRecovery.Seen.GONE;
            }
            if (ships.transfers().handleOf(ship).isPresent()) {
                return WarpRecovery.Seen.UNKNOWN;
            }
            Optional<Long> asked = recoveryLoads.computeIfAbsent(ship, this::loadForRecovery);
            if (asked.isPresent()) {
                // Her saved hull is ticketed: she is not gone until the engine has had time to load her.
                return clock - asked.get() > RECOVERY_LOAD_TICKS ? WarpRecovery.Seen.GONE : WarpRecovery.Seen.UNKNOWN;
            }
            return server.getTickCount() > 600 ? WarpRecovery.Seen.GONE : WarpRecovery.Seen.UNKNOWN;
        }
        Optional<ShipFrame> frame = ships.state().frameOf(handle.get()).value();
        if (frame.isEmpty()) {
            return WarpRecovery.Seen.UNKNOWN;
        }
        WorldPoint at = frame.get().worldAnchor();
        if (journal.target().isPresent() && distance(at, journal.target().get()) <= AT_TARGET_METRES) {
            return journal.stage() == WarpJournal.Stage.PLACE_INTENT ? WarpRecovery.Seen.AT_TARGET
                    : WarpRecovery.Seen.IN_SLOT;
        }
        if (journal.slot() >= 0 && distance(at, slotPoint(journal.slot())) <= AT_TARGET_METRES) {
            return WarpRecovery.Seen.IN_SLOT;
        }
        return WarpRecovery.Seen.ELSEWHERE;
    }

    // -------------------------------------------------------------------------------------------------- crew

    /**
     * A player leaving: if they were aboard a ship this runtime knows, remember where on her deck, so a warp she makes
     * while they are away puts them back aboard when they rejoin.
     *
     * @param player the player
     */
    public void onDisconnect(ServerPlayer player) {
        WarpCrew.Person person = personOf(player);
        List<WarpCrew.Bubble> bubbles = bubbles();
        Optional<WarpCrew.Bubble> aboard = WarpCrew.shipOf(person, bubbles)
                .flatMap(ship -> bubbles.stream().filter(bubble -> bubble.ship().equals(ship)).findFirst());
        audience.forget(player.getUUID());
        carried.remove(player.getUUID());
        if (aboard.isEmpty() || !records.containsKey(aboard.get().ship())) {
            return;
        }
        ShipKey ship = aboard.get().ship();
        // Around a move, her pose and where the player is read need not agree: where they stood as the move was made is
        // then where on her deck they are.
        Optional<ModelPoint> stood = WarpCrew.stoodAt(person, aboard.get(), aboard.get().riders()
                .contains(player.getUUID()) ? carriedAt(ship, player.getUUID()) : Optional.empty());
        if (stood.isEmpty()) {
            return;
        }
        ModelPoint local = stood.get();
        crewRecords.put(player.getUUID(), new WarpJournal.CrewRecord(player.getUUID(), ship, local.x(), local.y(),
                local.z(), journalOf(ship).moveGeneration()));
        dirty = true;
    }

    /** Where on her deck a player stood when her last move was made. */
    private Optional<ModelPoint> carriedAt(ShipKey ship, UUID player) {
        Watch watch = watches.get(ship);
        return java.util.stream.Stream.concat(rosters.getOrDefault(ship, List.of()).stream(),
                        watch == null ? java.util.stream.Stream.<Rider>empty() : watch.riders().stream())
                .filter(rider -> rider.id().equals(player)).map(Rider::local).findFirst();
    }

    /**
     * A player joining: if their ship made a warp move while they were away, they are put back aboard her.
     *
     * @param player the player
     */
    public void onJoin(ServerPlayer player) {
        audience.forget(player.getUUID());
        WarpJournal.CrewRecord record = crewRecords.get(player.getUUID());
        if (record != null && journalOf(record.ship()).moveGeneration() != record.moveGeneration()) {
            placeOnJoin.put(player.getUUID(), record.ship());
        } else if (record != null) {
            crewRecords.remove(player.getUUID());
            dirty = true;
        }
    }

    private void placeRejoined() {
        ServerLevel level = server.getLevel(SpaceDimension.LEVEL);
        for (Map.Entry<UUID, ShipKey> entry : List.copyOf(placeOnJoin.entrySet())) {
            ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
            WarpJournal.CrewRecord record = crewRecords.get(entry.getKey());
            if (player == null || record == null || level == null) {
                placeOnJoin.remove(entry.getKey());
                continue;
            }
            if (settling.containsKey(record.ship()) || pendingMoves.containsKey(record.ship())) {
                continue;
            }
            Optional<ShipFrame> frame = ships.directory().resolve(record.ship()).value()
                    .flatMap(h -> ships.state().frameOf(h).value());
            if (frame.isEmpty()) {
                continue;
            }
            ModelPoint local = new ModelPoint(record.localX(), record.localY(), record.localZ());
            crew.place(player, level, frame.get(), local);
            if (recordOf(record.ship()).state().inWarp()) {
                // In transit she carries them on, and they can fall out of her bubble like anyone aboard.
                List<Rider> riders = new ArrayList<>(rosters.getOrDefault(record.ship(), List.of()));
                riders.removeIf(rider -> rider.id().equals(player.getUUID()));
                riders.add(new Rider(player.getUUID(), true, player.getGameProfile().getName(), local,
                        ShipCrewCarrier.lookAboard(frame.get(), player.getYRot(), player.getXRot())));
                rosters.put(record.ship(), riders);
            }
            placeOnJoin.remove(entry.getKey());
            crewRecords.remove(entry.getKey());
            dirty = true;
            LOGGER.info("WARP-REJOIN player={} placed aboard ship={}", player.getGameProfile().getName(),
                    record.ship());
        }
    }

    // -------------------------------------------------------------------------------------------------- P10

    /** P10: saves what changed and advances the warp clock. */
    public void p10() {
        if (dirty) {
            saveNow();
        }
        if (clock % SWEEP_INTERVAL == 0) {
            sweepRetired();
        }
        sendProgress();
        releaseSome();
        chunkDiagnostics();
        tellArrivals();
        clock++;
    }

    private void tellArrivals() {
        for (java.util.Iterator<Arrival> it = arrivals.iterator(); it.hasNext();) {
            Arrival arrival = it.next();
            if (arrival.at() > clock) {
                continue;
            }
            it.remove();
            try {
                arrivalHook.accept(arrival.ship(), arrival.leg());
            } catch (RuntimeException failure) {
                LOGGER.error("WARP-ARRIVAL-HOOK ship={} failed", arrival.ship(), failure);
            }
        }
    }

    /** The warp clock of the last move, for {@link #chunkDiagnostics}. */
    private long lastMoveClock = Long.MIN_VALUE / 2;

    /**
     * For a minute after each move, once a second: the space level's loaded chunks and pending chunk tasks
     * ({@code WARP-CHUNKS}), so a stall after a warp can be put on the chunk system or cleared of it.
     */
    private void chunkDiagnostics() {
        long since = clock - lastMoveClock;
        if (since < 0 || since > 1_200 || since % 20 != 0) {
            return;
        }
        ServerLevel level = server.getLevel(SpaceDimension.LEVEL);
        if (level != null) {
            LOGGER.info("WARP-CHUNKS +{}t loaded={} pending={} tickets={}", since,
                    level.getChunkSource().getLoadedChunksCount(), level.getChunkSource().getPendingTasksCount(),
                    ticketCounts.size());
        }
    }

    /**
     * Each ship's progress to her own crew (ADR-0171 D8): at once to whoever is newly aboard, on any change, four times
     * a second while her drive is busy, and once more when it falls idle, so the HUD and the tunnel follow committed
     * state and nothing else. Whoever is no longer aboard is told that in the same tick (Amendment 7): everything the
     * client draws from inside her ends with that record.
     *
     * <p>ADR-0171 Amendment 5: a drive at rest is not stepped, so nothing else gathers her facts. Once a second each
     * ship that carries a player and whose drive is not busy is assessed (one read-only gather a ship), and her crew
     * are sent it when what the warp panel shows (the checklist, the working coils, what blocks or would be overridden
     * by an emergency warp) has changed, so the panel never reports a stale reason she can or cannot leave.
     */
    private void sendProgress() {
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        long now = server.getTickCount();
        if (players.isEmpty()) {
            tellOnlookers(now, List.of(), Map.of(), List.of());
            return;
        }
        boolean assessing = clock % ASSESS_INTERVAL == 0;
        if (assessing) {
            carried.clear();
            for (ServerPlayer player : players) {
                ships.shipCarrying(player).ifPresent(ship -> carried.put(player.getUUID(), ship));
            }
            hulls.sweep(now);
            clientIds.keySet().removeIf(ship -> !records.containsKey(ship) && !carried.containsValue(ship));
        }
        Map<UUID, ServerPlayer> online = new LinkedHashMap<>();
        List<WarpCrew.Person> people = new ArrayList<>(players.size());
        for (ServerPlayer player : players) {
            online.put(player.getUUID(), player);
            people.add(personOf(player));
        }
        List<WarpCrew.Bubble> bubbles = bubbles();
        for (WarpAudience.Message message : audience.tick(now, people, bubbles, ship -> reportOf(ship, assessing))) {
            ServerPlayer player = online.get(message.player());
            if (!dev.voidcraft.adapter.fabric.warp.WarpPackets.send(player, message.report())) {
                // Their client has not opened the channel yet (they are still joining): they have been told nothing.
                audience.forget(message.player());
            }
            if (!message.report().aboard()) {
                LOGGER.info("WARP-CREW-LEFT engine_ship={} player={} at=({}, {}, {}) tick={}", message.report().ship(),
                        player.getGameProfile().getName(), Math.round(player.getX()), Math.round(player.getY()),
                        Math.round(player.getZ()), now);
            }
        }
        tellOnlookers(now, people, online, bubbles);
    }

    private Optional<WarpAudience.Report> reportOf(ShipKey ship, boolean assessing) {
        engineIds.engineIdFor(ship).ifPresent(id -> clientIds.put(ship, id));
        Long id = clientIds.get(ship);
        if (id == null) {
            return Optional.empty();
        }
        boolean assessed = assessing && !WarpAudience.busy(recordOf(ship).state());
        return Optional.of(new WarpAudience.Report(id, assessed ? assess(ship) : progressOf(ship), assessed));
    }

    /**
     * What everyone outside sees of ships that go to warp and come out of it (ADR-0171 Amendment 9): {@link
     * WarpOnlookers} says who is told what. A cloaked or camouflaged ship is in none of it.
     */
    private void tellOnlookers(long now, List<WarpCrew.Person> people, Map<UUID, ServerPlayer> online,
            List<WarpCrew.Bubble> bubbles) {
        List<WarpOnlookers.Message> sent = new ArrayList<>();
        for (WarpOnlookers.Message message : onlookers.tick(now, people, bubbles, waitingOutside(),
                sources.hidden())) {
            if (dev.voidcraft.adapter.fabric.warp.WarpPackets.send(online.get(message.player()), message.event())) {
                sent.add(message);
            } else {
                onlookers.unsent(message);
            }
        }
        for (Announced shot : announced) {
            LOGGER.info("WARP-EVENT ship={} kind={} at={} radius={} told={}", shot.ship(), shot.kind(),
                    new WorldPoint(shot.seen().x(), shot.seen().y(), shot.seen().z()), shot.seen().radius(),
                    sent.stream().filter(m -> m.event().kind() == shot.kind()
                            && m.event().ship().equals(shot.seen())).count());
        }
        announced.clear();
    }

    /** Every ship whose cage, spin-up or door can be seen from outside now. */
    private List<WarpOnlookers.Waiting> waitingOutside() {
        List<WarpOnlookers.Waiting> waiting = new ArrayList<>();
        Set<ShipKey> opening = new java.util.HashSet<>();
        for (Map.Entry<ShipKey, WarpRecord> entry : records.entrySet()) {
            ShipKey ship = entry.getKey();
            WarpRecord record = entry.getValue();
            Settling moving = settling.get(ship);
            WarpFacts facts = lastFacts.get(ship);
            int charge = facts == null ? 0 : (int) Math.min(1000, record.chargeWattTicks() * 1000
                    / Math.max(1, facts.drive().requiredWattTicks()));
            Optional<WarpOnlookers.Stage> stage = recovering.containsKey(ship) ? Optional.empty()
                    : WarpOnlookers.stage(record, clock, charge, moving != null && moving.corridor);
            Optional<ShipHandle> handle = stage.flatMap(s -> ships.directory().resolve(ship).value());
            Optional<ShipFrame> frame = handle.flatMap(h -> ships.state().frameOf(h).value());
            if (stage.isEmpty() || handle.isEmpty()) {
                continue;
            }
            Optional<Warp.Sighting> seen;
            if (stage.get().kind() == Warp.EventKind.OPENING) {
                opening.add(ship);
                seen = frame.map(f -> openings.computeIfAbsent(ship, key -> new Opening(f)))
                        .or(() -> Optional.ofNullable(openings.get(ship)))
                        .flatMap(o -> comingOut(handle.get(), o, record));
            } else {
                seen = frame.filter(f -> f.dimension().equals(SpaceDimension.KEY))
                        .map(f -> seen(handle.get(), f, velocityOf(handle.get())));
            }
            seen.ifPresent(s -> waiting.add(new WarpOnlookers.Waiting(ship, stage.get().kind(), s,
                    record.emergency(), stage.get().moment())));
        }
        openings.keySet().retainAll(opening);
        return waiting;
    }

    /** Where she is about to come out, and how she will lie there: found once, and again when her move is written. */
    private Optional<Warp.Sighting> comingOut(ShipHandle ship, Opening opening, WarpRecord record) {
        WarpJournal journal = journalOf(ship.ship());
        boolean placed = journal.stage() == WarpJournal.Stage.PLACE_INTENT && journal.target().isPresent();
        if (opening.seen.isEmpty() || placed && !opening.placed) {
            opening.placed = placed;
            WarpLeg leg = record.leg().orElseThrow();
            Rotation heading = headingAlong(ship.ship(), leg).orElse(opening.frame.rotation());
            Optional<WorldPoint> point = placed ? journal.target()
                    : lanePoint(ship.ship(), leg, 1000, true, WarpMachine.ticksLeft(record, clock))
                            .map(at -> clearArrival(ship.ship(), opening.frame,
                                    ships.blocks().extentOf(ship).value(), at, heading, leg));
            opening.seen = point.map(at -> seen(ship, new ShipFrame(opening.frame.dimension(),
                    opening.frame.modelAnchor(), at, heading, opening.frame.scale()), WorldVector.ZERO));
        }
        return opening.seen;
    }

    /** A door that is open for a ship still on her way: the hull's own frame, and where she will be seen. */
    private static final class Opening {
        final ShipFrame frame;
        Optional<Warp.Sighting> seen = Optional.empty();
        boolean placed;

        Opening(ShipFrame frame) {
            this.frame = frame;
        }
    }

    /** A shot told this tick, for the log. */
    private record Announced(ShipKey ship, Warp.EventKind kind, Warp.Sighting seen) { }

    /** A ship goes or comes now: whoever can see it is told at the end of the tick. */
    private void announce(ShipKey ship, Warp.EventKind kind, Warp.Sighting seen) {
        boolean emergency = kind == Warp.EventKind.DROP_OUT || recordOf(ship).emergency();
        onlookers.shot(server.getTickCount(), ship, kind, seen, emergency, sources.hidden().test(ship));
        announced.add(new Announced(ship, kind, seen));
    }

    private Warp.Sighting seen(ShipHandle ship, ShipFrame frame, WorldVector velocity) {
        return ships.blocks().extentOf(ship).value().map(extent -> WarpOnlookers.seen(frame, extent, velocity))
                .orElseGet(() -> new Warp.Sighting(frame.worldAnchor().x(), frame.worldAnchor().y(),
                        frame.worldAnchor().z(), UNREAD_HALF, UNREAD_HALF, UNREAD_HALF, frame.rotation(), 0, 0, 0));
    }

    private WorldVector velocityOf(ShipHandle ship) {
        return ships.state().kinematicsOf(ship).value().map(ShipKinematics::linearVelocityMetresPerSecond)
                .orElse(WorldVector.ZERO);
    }

    private static float radiusOf(BlockRegion extent) {
        double dx = extent.max().x() - extent.min().x() + 1;
        double dy = extent.max().y() - extent.min().y() + 1;
        double dz = extent.max().z() - extent.min().z() + 1;
        return (float) (0.5 * Math.sqrt(dx * dx + dy * dy + dz * dz) + BUBBLE_MARGIN);
    }

    private long saveNow() {
        dirty = false;
        List<WarpSaveCodec.ShipEntry> entries = new ArrayList<>();
        for (Map.Entry<ShipKey, WarpRecord> entry : records.entrySet()) {
            entries.add(new WarpSaveCodec.ShipEntry(entry.getValue(), journalOf(entry.getKey())));
        }
        long generation = ++saveGeneration;
        try {
            store.save(WarpSaveCodec.encode(new WarpSaveCodec.Saved(clock, entries,
                    List.copyOf(crewRecords.values()))), generation);
        } catch (IllegalArgumentException tooLarge) {
            LOGGER.error("WARP-SAVE refused: {}", tooLarge.getMessage());
        }
        return generation;
    }

    /** Writes whatever is pending and stops the writer. */
    public void shutdown() {
        saveNow();
        store.close();
    }

    // -------------------------------------------------------------------------------------------------- facts

    private WarpFacts gather(ShipHandle ship, WarpRecord record) {
        ShipKey key = ship.ship();
        Optional<ShipFrame> frame = ships.state().frameOf(ship).value();
        Optional<ShipKinematics> kinematics = ships.state().kinematicsOf(ship).value();
        double mass = kinematics.map(k -> k.mass().massKg()).orElse(WarpDriveModel.REFERENCE_MASS_KILOGRAMS);
        double speed = kinematics.map(k -> length(k.linearVelocityMetresPerSecond())).orElse(0.0);
        boolean inSpace = frame.map(f -> f.dimension().equals(SpaceDimension.KEY)).orElse(false);
        Optional<NavigationService> nav = sources.navigation().get();
        WarpFacts.RouteFact route = nav.map(n -> routeFact(n, key)).orElse(WarpFacts.RouteFact.none());
        Optional<WarpLeg> leg = record.leg().or(route::warpLeg);
        WarpDriveModel drive = driveOf(key, mass);
        WarpFacts.CoreFacts core = coreOf(key);
        long served = 0;
        for (ComponentRecord coil : sources.registry().byCapability(key, WarpCoilTypes.COIL_CAPABILITY)) {
            served += sources.allocation().last(key).map(view -> view.attached().get(coil.key()))
                    .map(share -> (long) share.served()).orElse(0L);
        }
        double remaining = leg.map(WarpLeg::remainingMetres).orElse(0.0);
        boolean inSystem = leg.map(WarpLeg::inSystem).orElse(false);
        long transit = leg.isPresent() ? drive.transitTicks(remaining) : 0;
        if (inSystem) {
            // However short the jump, the tunnel lasts long enough to be seen and the arrival to be prepared.
            transit = Math.max(transit, SYSTEM_TRANSIT_TICKS);
        }
        WarpFacts.DriveFacts driveFacts = new WarpFacts.DriveFacts(drive.coils(), drive.damaged(),
                drive.chargeWatts(), drive.sustainWatts(), served, drive.coolingMicroPerTick(core.coolingFailed()),
                WarpDriveModel.HEAT_AT_RATED_MICRO, leg.isPresent() ? drive.requiredWattTicks(remaining) : 0,
                transit);
        // A gravity well holds an interstellar departure; an in-system jump is how a ship leaves one body for another,
        // so it may start inside a body's approach (the owner's 2026-11-23 request).
        boolean inWell = !inSystem && nav.flatMap(n -> n.originOf(key)).map(origin -> origin
                instanceof RouteOrigin.InSpace space && space.atBody().isPresent()).orElse(false);
        boolean destination = leg.map(l -> systemPoint(l.to()).isPresent()).orElse(false)
                && (record.state().inWarp() || freeSlot() >= 0);
        boolean bubbleFull = record.state() == State.READY
                && (bubbleCount(ship, true) > MAX_PLAYERS || bubbleCount(ship, false) > MAX_ENTITIES);
        ShipCombatStatus combat = sources.combatStatus().status(key);
        WarpFacts facts = new WarpFacts(config.enabled() || record.state().inWarp(), route, driveFacts, core,
                navigationOk(key),
                // ADR-0180: heat and radiation are why a ship flees, so they never hold her warp.
                dev.voidcraft.model.condition.ShipCondition.levelIgnoringEnvironment(
                        sources.condition().current(key).causes()) == AlertLevel.CRITICAL,
                combat != ShipCombatStatus.OPERATIONAL, speed, inSpace, inWell,
                sources.blockers().apply(key), sources.policyHold().test(key), destination, bubbleFull,
                // ADR-0171 Amendment 5: an ordinary warp is refused out of the fight either way; an emergency warp
                // tells the two apart, and only ADR-0121's terminal DESTROYED holds it.
                combat == ShipCombatStatus.MISSION_KILLED);
        lastFacts.put(key, facts);
        return facts;
    }

    private WarpFacts.RouteFact routeFact(NavigationService nav, ShipKey ship) {
        Optional<RoutePlanBook.Confirmed> confirmed = nav.plans().of(ship);
        if (confirmed.isEmpty()) {
            return WarpFacts.RouteFact.none();
        }
        RoutePlan plan = confirmed.get().plan();
        if (confirmed.get().status() == PlanStatus.STALE) {
            return new WarpFacts.RouteFact(WarpFacts.RouteStatus.STALE, Optional.empty(), true);
        }
        Optional<RouteOrigin> origin = nav.originOf(ship);
        Optional<CelestialKey> here = origin.flatMap(o -> o instanceof RouteOrigin.InSpace space
                ? Optional.of(space.system()) : Optional.empty());
        Optional<CelestialKey> atBody = origin.flatMap(o -> o instanceof RouteOrigin.InSpace space
                ? space.atBody() : Optional.empty());
        boolean any = false;
        for (RouteLeg leg : plan.legs()) {
            if (leg.mode() == LegMode.SYSTEM_WARP) {
                // The owner's 2026-11-23 request: a short jump to a body of the system she is in, from wherever she
                // is in it. Done once she is at that body.
                any = true;
                Optional<CelestialKey> system = nav.catalog().systemOf(leg.to());
                if (here.isPresent() && system.equals(here) && atBody.filter(leg.to()::equals).isEmpty()) {
                    CelestialKey from = atBody.orElse(here.get());
                    double scale = nav.space().system(here.get()).map(d -> (double) d.metresPerWorldMetre())
                            .orElse(1.0);
                    return new WarpFacts.RouteFact(WarpFacts.RouteStatus.CURRENT, Optional.of(new WarpLeg(
                            WarpLeg.IN_SYSTEM_LANE, from, leg.to(), plan.digest(),
                            Math.max(1.0, leg.distanceMetres() * scale), 0, name(nav, from), name(nav, leg.to()))),
                            true);
                }
                continue;
            }
            if (leg.mode() != LegMode.WARP || leg.lane().isEmpty()) {
                continue;
            }
            any = true;
            Optional<Lane> lane = nav.catalog().lane(leg.lane().get());
            if (lane.isEmpty()) {
                continue;
            }
            CelestialKey from = lane.get().otherEnd(leg.to());
            if (here.isPresent() && here.get().equals(from)) {
                return new WarpFacts.RouteFact(WarpFacts.RouteStatus.CURRENT, Optional.of(new WarpLeg(lane.get().key(),
                        from, leg.to(), plan.digest(), leg.distanceMetres(), 0, name(nav, from), name(nav, leg.to()))),
                        true);
            }
        }
        return new WarpFacts.RouteFact(WarpFacts.RouteStatus.CURRENT, Optional.empty(), any);
    }

    private static String name(NavigationService nav, CelestialKey key) {
        return clip(nav.catalog().destination(key).map(d -> d.name()).orElse(key.path()));
    }

    /**
     * A ship's own route costs (ADR-0169 D5's hook): her drive, at her mass, when she has warp coils.
     *
     * @param ship a ship
     * @return her drive model, or null for a ship with no coils (the standard model then)
     */
    public dev.voidcraft.domain.navigation.RouteCostModel costsOf(ShipKey ship) {
        if (sources.registry().byCapability(ship, WarpCoilTypes.COIL_CAPABILITY).isEmpty()) {
            return null;
        }
        double mass = ships.directory().resolve(ship).value()
                .flatMap(handle -> ships.state().kinematicsOf(handle).value())
                .map(k -> k.mass().massKg()).orElse(WarpDriveModel.REFERENCE_MASS_KILOGRAMS);
        WarpDriveModel drive = driveOf(ship, mass);
        return drive.chargeWatts() == 0 ? null : drive;
    }

    private WarpDriveModel driveOf(ShipKey ship, double mass) {
        return WarpDriveModel.of(sources.registry().byCapability(ship, WarpCoilTypes.COIL_CAPABILITY), mass,
                config.secondsPerLightYear());
    }

    private List<ComponentRecord> healthyCoils(ShipKey ship) {
        List<ComponentRecord> coils = new ArrayList<>();
        for (ComponentRecord coil : sources.registry().byCapability(ship, WarpCoilTypes.COIL_CAPABILITY)) {
            if (WarpCoilTypes.tuningOf(coil).isPresent() && WarpCoilTypes.healthy(coil)) {
                coils.add(coil);
            }
        }
        return coils;
    }

    private WarpFacts.CoreFacts coreOf(ShipKey ship) {
        boolean producing = false;
        boolean overheated = false;
        boolean coolingFailed = false;
        boolean scrammed = false;
        var view = sources.reactors().last(ship);
        if (view.isEmpty()) {
            return WarpFacts.CoreFacts.offline();
        }
        for (ReactorStatus reactor : view.get().reactors().values()) {
            ReactorMode mode = reactor.state().mode();
            producing |= mode == ReactorMode.RUNNING && reactor.state().ceilingWatts() > 0;
            overheated |= reactor.alarmLevel().compareTo(ThermalAlarmLevel.WARNING) >= 0;
            coolingFailed |= reactor.state().coolingDamagePermille() > 0;
            scrammed |= mode == ReactorMode.SCRAMMED;
        }
        return new WarpFacts.CoreFacts(producing, overheated, coolingFailed, scrammed);
    }

    /** Navigation needs her sensors: a ship with no intact search or survey array cannot hold a lane. */
    private boolean navigationOk(ShipKey ship) {
        for (ComponentRecord array : sources.registry().byCapability(ship, SensorTypes.SENSOR_ARRAY)) {
            if (array.operatingState() != ComponentOperatingState.DESTROYED
                    && array.operatingState() != ComponentOperatingState.INOPERATIVE) {
                return true;
            }
        }
        return false;
    }

    // -------------------------------------------------------------------------------------------------- geometry

    private Optional<WorldPoint> systemPoint(CelestialKey system) {
        return sources.navigation().get().flatMap(nav -> nav.space().worldPositionOf(system, nav.tick()));
    }

    /** The world point a leg starts from: for an in-system jump, where she left normal space when that is known. */
    private Optional<WorldPoint> startOf(ShipKey ship, WarpLeg leg) {
        if (leg.inSystem() && departedFrom.containsKey(ship)) {
            return Optional.of(departedFrom.get(ship));
        }
        return systemPoint(leg.from());
    }

    /**
     * The world point a leg ends at: the far star's root for a lane, and for an in-system jump to a body, the point
     * just ahead of it on its orbit ({@link #systemArrival}); a jump back to a system's root ends at its root.
     */
    private Optional<WorldPoint> endOf(ShipKey ship, WarpLeg leg) {
        return endOf(ship, leg, 0);
    }

    /** The same, {@code ahead} ticks from now: a planet does not wait for whoever is on her way to it. */
    private Optional<WorldPoint> endOf(ShipKey ship, WarpLeg leg, long ahead) {
        if (!leg.inSystem()) {
            return systemPoint(leg.to());
        }
        Optional<NavigationService> nav = sources.navigation().get();
        if (nav.isEmpty()) {
            return Optional.empty();
        }
        Optional<dev.voidcraft.model.navigation.Destination> body = nav.get().catalog().destination(leg.to())
                .filter(d -> d.tier() == dev.voidcraft.model.navigation.DestinationTier.BODY);
        Optional<WorldPoint> now = nav.get().space().worldPositionOf(leg.to(), nav.get().tick() + ahead);
        if (body.isEmpty() || now.isEmpty()) {
            return now;
        }
        Optional<WorldPoint> later = nav.get().space().worldPositionOf(leg.to(), nav.get().tick() + ahead + 20);
        double distance = SYSTEM_ARRIVAL_SHARE * body.get().arrivalRadiusMetres();
        java.util.OptionalDouble capture = captureRadius.apply(leg.to());
        double speed = later.map(l -> Math.hypot(l.x() - now.get().x(), l.z() - now.get().z())).orElse(0.0);
        if (capture.isPresent()) {
            // ADR-0181: outside the capture line, on the body's own predicted track, so it sweeps over her. The line
            // is a turning cube whose corners stand sqrt(3) times its inscribed radius from the centre: beyond them
            // she cannot drop out already inside it, whichever way the body has turned (found by review).
            distance = captureDropDistance(distance, capture.getAsDouble(), speed);
            if (speed > 1e-3) {
                long lead = Math.round(distance / speed * 20);
                Optional<WorldPoint> onTrack = nav.get().space()
                        .worldPositionOf(leg.to(), nav.get().tick() + ahead + lead);
                if (onTrack.isPresent()) {
                    return Optional.of(new WorldPoint(onTrack.get().x(), CORRIDOR_Y, onTrack.get().z()));
                }
            }
        }
        return Optional.of(systemArrival(now.get(), later.orElse(now.get()),
                startOf(ship, leg).orElse(now.get()), distance));
    }

    /**
     * How far ahead of a body an in-system jump drops out when its orbit can be entered (ADR-0181 D6): beyond the
     * corners of its turning capture cube ({@code sqrt(3)} times the inscribed capture radius), then a lead of the
     * body's own travel, so she is never already inside the line and has time to arm and fence before it reaches her;
     * never nearer than the chart's arrival distance.
     *
     * @param chartDistance the chart's arrival distance, metres
     * @param captureRadius the body's inscribed capture radius in space, metres
     * @param bodySpeed the body's speed now, m/s
     * @return the distance ahead of the body's centre, metres
     */
    static double captureDropDistance(double chartDistance, double captureRadius, double bodySpeed) {
        return Math.max(chartDistance, captureRadius * Math.sqrt(3)
                + Math.max(CAPTURE_LEAD_METRES, CAPTURE_LEAD_SECONDS * bodySpeed));
    }

    /**
     * Where an in-system jump drops out (the owner's 2026-11-23 request): {@code distance} ahead of the body on its
     * orbit, so it comes towards her and she stays in its rendezvous range for longest (a planet moves several km/s
     * through {@code voidcraft:space}, which no hull can match: ADR-0170 A4). A body that is not moving is approached
     * from where she started.
     *
     * @param body the body's centre now
     * @param bodyLater its centre a second later
     * @param start where the jump started
     * @param distance how far from its centre, world metres
     * @return the drop-out point, at the corridor's height
     */
    static WorldPoint systemArrival(WorldPoint body, WorldPoint bodyLater, WorldPoint start, double distance) {
        double vx = bodyLater.x() - body.x();
        double vz = bodyLater.z() - body.z();
        double speed = Math.hypot(vx, vz);
        double ux;
        double uz;
        if (speed > 1e-3) {
            ux = vx / speed;
            uz = vz / speed;
        } else {
            double bx = start.x() - body.x();
            double bz = start.z() - body.z();
            double back = Math.hypot(bx, bz);
            ux = back > 1e-3 ? bx / back : 1.0;
            uz = back > 1e-3 ? bz / back : 0.0;
        }
        return new WorldPoint(body.x() + ux * distance, CORRIDOR_Y, body.z() + uz * distance);
    }

    private Optional<WorldVector> direction(ShipKey ship, WarpLeg leg) {
        Optional<WorldPoint> from = startOf(ship, leg);
        Optional<WorldPoint> to = leg.inSystem() ? endOf(ship, leg) : systemPoint(leg.to());
        if (from.isEmpty() || to.isEmpty()) {
            return Optional.empty();
        }
        double dx = to.get().x() - from.get().x();
        double dz = to.get().z() - from.get().z();
        double length = Math.hypot(dx, dz);
        return length < 1 ? Optional.empty() : Optional.of(new WorldVector(dx / length, 0, dz / length));
    }

    private Optional<Rotation> headingAlong(ShipKey ship, WarpLeg leg) {
        return direction(ship, leg).map(d -> Rotation.ofAxisAngle(0, 1, 0, Math.atan2(d.x(), d.z())));
    }

    /**
     * The world point a permille along a leg's lane names: the two system roots, interpolated, and short of the far
     * star by the arrival standoff at the lane's end. An in-system jump runs from where she started to her drop-out
     * point beside the body, with no standoff.
     */
    Optional<WorldPoint> lanePoint(ShipKey ship, WarpLeg leg, int permille, boolean arrival) {
        return lanePoint(ship, leg, permille, arrival, 0);
    }

    private Optional<WorldPoint> lanePoint(ShipKey ship, WarpLeg leg, int permille, boolean arrival, long ahead) {
        Optional<WorldPoint> from = startOf(ship, leg);
        Optional<WorldPoint> to = leg.inSystem() ? endOf(ship, leg, ahead) : systemPoint(leg.to());
        Optional<WorldVector> dir = direction(ship, leg);
        if (from.isEmpty() || to.isEmpty() || dir.isEmpty()) {
            return leg.inSystem() && arrival ? to : Optional.empty();
        }
        double length = Math.hypot(to.get().x() - from.get().x(), to.get().z() - from.get().z());
        if (leg.inSystem()) {
            boolean toBody = sources.navigation().get().flatMap(n -> n.catalog().destination(leg.to()))
                    .map(d -> d.tier() == dev.voidcraft.model.navigation.DestinationTier.BODY).orElse(false);
            double standoff = toBody ? 0.0 : Math.min(length, config.arrivalStandoffMetres());
            double along = arrival ? length - standoff
                    : Math.min(length - standoff, Math.max(0.0, length * permille / 1000.0));
            return Optional.of(new WorldPoint(from.get().x() + dir.get().x() * along, CORRIDOR_Y,
                    from.get().z() + dir.get().z() * along));
        }
        double along = arrival ? length - config.arrivalStandoffMetres()
                : Math.min(length - config.arrivalStandoffMetres(),
                        Math.max(config.arrivalStandoffMetres(), length * permille / 1000.0));
        return Optional.of(new WorldPoint(from.get().x() + dir.get().x() * along, CORRIDOR_Y,
                from.get().z() + dir.get().z() * along));
    }

    /** Steps the arrival sideways off the lane until no other hull's box overlaps hers. */
    private WorldPoint clearArrival(ShipKey ship, ShipFrame frame, Optional<BlockRegion> extent, WorldPoint point,
            Rotation heading, WarpLeg leg) {
        if (extent.isEmpty()) {
            return point;
        }
        WorldVector side = direction(ship, leg).map(d -> new WorldVector(-d.z(), 0, d.x()))
                .orElse(new WorldVector(1, 0, 0));
        for (int i = 0; i < CLEARANCE_CANDIDATES; i++) {
            double offset = (i % 2 == 0 ? 1 : -1) * CLEARANCE_STEP * ((i + 1) / 2);
            WorldPoint candidate = new WorldPoint(point.x() + side.x() * offset, point.y(),
                    point.z() + side.z() * offset);
            ShipFrame there = new ShipFrame(frame.dimension(), frame.modelAnchor(), candidate, heading, frame.scale());
            AABB box = worldBox(there, extent.get());
            WorldAabb aabb = new WorldAabb(frame.dimension(), new WorldPoint(box.minX, box.minY, box.minZ),
                    new WorldPoint(box.maxX, box.maxY, box.maxZ));
            List<ShipHandle> found = ships.locator().shipsIntersecting(aabb).value().orElse(List.of());
            if (found.isEmpty()) {
                return candidate;
            }
        }
        LOGGER.warn("WARP-ARRIVAL no clear point in {} candidates near {}; she arrives there anyway",
                CLEARANCE_CANDIDATES, point);
        return point;
    }

    /** @return the corridor slot's anchor */
    static WorldPoint slotPoint(int slot) {
        return new WorldPoint(CORRIDOR_X + (slot % SLOTS_PER_ROW) * SLOT_SPACING, CORRIDOR_Y,
                CORRIDOR_Z + (slot / SLOTS_PER_ROW) * SLOT_SPACING);
    }

    private int freeSlot() {
        boolean[] used = new boolean[MAX_SLOTS];
        for (WarpJournal journal : journals.values()) {
            if (journal.slot() >= 0 && journal.slot() < MAX_SLOTS) {
                used[journal.slot()] = true;
            }
        }
        for (int slot = 0; slot < MAX_SLOTS; slot++) {
            if (!used[slot]) {
                return slot;
            }
        }
        return -1;
    }

    private static double length(WorldVector v) {
        return Math.sqrt(v.x() * v.x() + v.y() * v.y() + v.z() * v.z());
    }

    private static double distance(WorldPoint a, WorldPoint b) {
        return Math.sqrt((a.x() - b.x()) * (a.x() - b.x()) + (a.y() - b.y()) * (a.y() - b.y())
                + (a.z() - b.z()) * (a.z() - b.z()));
    }

    private void releaseTickets(List<ChunkPos> tickets) {
        ServerLevel level = server.getLevel(SpaceDimension.LEVEL);
        if (level == null) {
            return;
        }
        releasing.addAll(tickets);
        if (!tickets.isEmpty()) {
            LOGGER.info("WARP-RELEASE {} chunk tickets queued ({} waiting)", tickets.size(), releasing.size());
        }
    }

    /** Gives back at most {@link #RELEASES_PER_TICK} queued tickets. Called once a tick. */
    private void releaseSome() {
        ServerLevel level = server.getLevel(SpaceDimension.LEVEL);
        if (level == null) {
            releasing.clear();
            ticketCounts.clear();
            return;
        }
        for (int i = 0; i < RELEASES_PER_TICK && !releasing.isEmpty(); i++) {
            ChunkPos pos = releasing.poll();
            Integer holders = ticketCounts.get(pos);
            if (holders == null) {
                continue;
            }
            if (holders > 1) {
                ticketCounts.put(pos, holders - 1);
            } else {
                ticketCounts.remove(pos);
                level.getChunkSource().removeRegionTicket(TICKET, pos, 1, pos);
            }
        }
    }

    /** @return a one-line summary of every ship with a drive record, for the operator */
    public List<String> status() {
        List<String> lines = new ArrayList<>();
        lines.add(String.format(Locale.ROOT, "warp: %s; config %s; clock %d; save %s; %d ships, %d moves pending, %d"
                        + " settling, %d recovering, %d overboard", config.enabled() ? "enabled" : "disabled",
                config.origin(), clock, loadOutcome, records.size(), pendingMoves.size(), settling.size(),
                recovering.size(), overboard.size()));
        for (WarpRecord r : records.values()) {
            WarpJournal j = journalOf(r.ship());
            lines.add(String.format(Locale.ROOT, "  %s %s req=%d leg=%s charge=%d spent=%d heat=%d%% reached=%d"
                            + " journal=%s slot=%d gen=%d refusal=%s drop=%s", r.ship(), r.state(), r.request(),
                    r.leg().map(l -> l.fromName() + "->" + l.toName()).orElse("-"), r.chargeWattTicks(),
                    r.spentWattTicks(), r.heatMicro() / 10_000, r.reachedPermille(), j.stage(), j.slot(),
                    j.moveGeneration(), r.refusal(), r.dropCause()));
        }
        return lines;
    }
}
