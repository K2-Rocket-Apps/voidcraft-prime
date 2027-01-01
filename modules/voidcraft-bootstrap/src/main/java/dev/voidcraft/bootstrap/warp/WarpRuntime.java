package dev.voidcraft.bootstrap.warp;

import dev.voidcraft.adapter.fabric.space.SpaceDimension;
import dev.voidcraft.adapter.fabric.warp.WarpPackets;
import dev.voidcraft.bootstrap.engine.ShipMoves;
import dev.voidcraft.bootstrap.planet.PlanetRuntime;
import dev.voidcraft.bootstrap.shipmove.ShipCrewCarrier;
import dev.voidcraft.domain.combat.ShipCombatStatusSystem;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.condition.ShipConditionSystem;
import dev.voidcraft.domain.gravity.CrewFooting;
import dev.voidcraft.domain.helm.HelmSystem;
import dev.voidcraft.domain.navigation.NavigationService;
import dev.voidcraft.domain.navigation.RouteOrigin;
import dev.voidcraft.domain.navigation.RoutePlanBook;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.warp.WarpCoilTypes;
import dev.voidcraft.domain.warp.WarpDriveCoreTypes;
import dev.voidcraft.domain.warp.WarpDriveModel;
import dev.voidcraft.domain.warp.WarpEffect;
import dev.voidcraft.domain.warp.WarpFacts;
import dev.voidcraft.domain.warp.WarpJournal;
import dev.voidcraft.domain.warp.WarpLeg;
import dev.voidcraft.domain.warp.WarpMachine;
import dev.voidcraft.domain.warp.WarpTurn;
import dev.voidcraft.domain.warp.WarpRecord;
import dev.voidcraft.domain.warp.WarpWakes;
import dev.voidcraft.domain.warp.WarpIntercept;
import dev.voidcraft.domain.warp.WarpRecovery;
import dev.voidcraft.domain.warp.WarpStorms;
import dev.voidcraft.domain.warp.WarpTurbulence;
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
import dev.voidcraft.model.physics.TeleportTurn;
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
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.CommandDomain;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.warp.ChaseBerths;
import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.Intent;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
import dev.voidcraft.model.warp.WarpDriveRatings;
import dev.voidcraft.model.warp.WarpFactors;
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
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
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
    public static final double CORRIDOR_X = dev.voidcraft.model.warp.WarpCorridor.X;
    /** The corridor's first slot's z. */
    public static final double CORRIDOR_Z = dev.voidcraft.model.warp.WarpCorridor.Z;
    /** The corridor's slots' height. */
    public static final double CORRIDOR_Y = dev.voidcraft.model.warp.WarpCorridor.Y;
    /** Metres between corridor slots. */
    public static final double SLOT_SPACING = dev.voidcraft.model.warp.WarpCorridor.SLOT_SPACING;
    /** Slots a corridor row holds. */
    public static final int SLOTS_PER_ROW = dev.voidcraft.model.warp.WarpCorridor.SLOTS_PER_ROW;
    /** Corridor slots in all. */
    public static final int MAX_SLOTS = SLOTS_PER_ROW * SLOTS_PER_ROW;
    /** The bubble's margin round the hull's block extent, blocks. */
    public static final int BUBBLE_MARGIN = 4;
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
     * Test-only fault point ({@code -Dvoidcraft.warp.faultPause=corridor|arrival|join|bubble}, honoured only with the
     * developer commands flag): a move of that kind whose journal entry is on disk is held, not made, and said so once
     * ({@code WARP-FAULTPAUSE}), so a crash test can kill the server between the journal and the move. Both moves are
     * otherwise made on the tick their entry is acknowledged, and the arrival settles in the same tick. {@code bubble}
     * (ADR-0187 C8) holds a join after its move, before her place in the bubble is saved.
     */
    private final String faultPause = Boolean.getBoolean("voidcraft.devCommands")
            ? System.getProperty("voidcraft.warp.faultPause", "").trim() : "";
    private final Set<ShipKey> faultPaused = new java.util.HashSet<>();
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

    private Predicate<UUID> planetOwes = id -> false;
    private PlanetRuntime.CrewPlaced crewReturned = (player, ship, feet) -> { };

    /** @param returned keeps a player placed aboard at login until the client has caught up */
    public void useCrewReturn(PlanetRuntime.CrewPlaced returned) {
        this.crewReturned = Objects.requireNonNull(returned, "returned");
    }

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
            BiConsumer<ShipKey, String> crewMessage,
            java.util.function.Consumer<ShipKey> overboardAlert,
            BiConsumer<ShipKey, dev.voidcraft.model.alert.ShipAlertKind> alarm,
            Function<ServerPlayer, Optional<CrewFooting>> footing) {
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
            Objects.requireNonNull(crewMessage, "crewMessage");
            Objects.requireNonNull(overboardAlert, "overboardAlert");
            Objects.requireNonNull(alarm, "alarm");
            Objects.requireNonNull(footing, "footing");
        }
    }

    /** One rider in a bubble: a player, or another entity, and where on her deck they stood. */
    private record Rider(UUID id, boolean player, String name, ModelPoint local) { }

    /** A move whose journal entry has been queued for saving, waiting for it to be acknowledged. */
    private record PendingMove(ShipKey ship, long request, long generation, Motion target, boolean corridor,
            Warp.DropCause cause, Optional<WarpRecord.Bubble> join, long notBefore) {
        PendingMove(ShipKey ship, long request, long generation, Motion target, boolean corridor,
                Warp.DropCause cause) {
            this(ship, request, generation, target, corridor, cause, Optional.empty(), 0);
        }

        /** @return the purpose her destination's tickets are held under */
        String purpose() {
            return join.isPresent() ? "join" : corridor ? "corridor" : "arrival";
        }
    }

    /** A move the engine is carrying out. */
    private static final class Settling {
        final ShipKey ship;
        final long request;
        final ShipHandle fenced;
        final boolean corridor;
        final Motion target;
        final List<ChunkPos> tickets;
        final WorldPoint source;
        final float radius;
        /** The frame to which a player's look belonged before this move. */
        final Rotation before;
        /** ADR-0187: the bubble a join puts her in; empty for every other move. */
        final Optional<WarpRecord.Bubble> join;
        int ticks;

        Settling(ShipKey ship, long request, ShipHandle fenced, boolean corridor, Motion target,
                List<ChunkPos> tickets, WorldPoint source, float radius, Rotation before,
                Optional<WarpRecord.Bubble> join) {
            this.join = join;
            this.before = before;
            this.ship = ship;
            this.request = request;
            this.fenced = fenced;
            this.corridor = corridor;
            this.target = target;
            this.tickets = tickets;
            this.source = source;
            this.radius = radius;
        }
    }

    /** Someone who fell out of a bubble: where, and on which ship's lane, for the crew and the star map. */
    public record Overboard(ShipKey ship, String name, CelestialKey lane, CelestialKey from, int permille,
            WorldPoint at, long clock) { }

    private final MinecraftServer server;
    private boolean stopped;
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
    private final Sources sources;
    private final FileWarpStore store;
    private final WarpMachine machine = new WarpMachine(WarpTuning.standard());
    private final ShipCrewCarrier crew;
    private final dev.voidcraft.bootstrap.presentation.WarpCoilProjection coilLooks;
    /** ADR-0185: the drive cores' {@code phase}, at most 32 writes a tick across the server. */
    private final dev.voidcraft.bootstrap.presentation.WarpCoreProjection coreLooks;
    /** ADR-0186: the warp scanners' {@code phase}, written once a scan, at most 32 writes a tick across the server. */
    private final dev.voidcraft.bootstrap.presentation.WarpScannerProjection scannerLooks;
    private WarpConfig config;

    private final Map<ShipKey, WarpRecord> records = new LinkedHashMap<>();
    private final Map<ShipKey, WarpJournal> journals = new LinkedHashMap<>();
    private final Map<UUID, WarpJournal.CrewRecord> crewRecords = new LinkedHashMap<>();
    private final Map<ShipKey, Long> demands = new HashMap<>();
    private final Map<ShipKey, List<Rider>> rosters = new HashMap<>();
    private final Map<ShipKey, PendingMove> pendingMoves = new LinkedHashMap<>();
    private final Map<ShipKey, Settling> settling = new LinkedHashMap<>();
    private final Map<ShipKey, Boolean> recovering = new LinkedHashMap<>();
    private final Map<UUID, ShipKey> placeOnJoin = new LinkedHashMap<>();
    private final List<Overboard> overboard = new ArrayList<>();
    private final Map<ShipKey, WarpFacts> lastFacts = new HashMap<>();
    /**
     * ADR-0187 D18: each ship's drive's answer to the last order given her (command, factor, INTERCEPT, SLIPSTREAM)
     * and its tick, so a follow through warp whose press the station pipeline folded to a coarser fault reads the
     * drive's own reason. In memory only, bounded by the ships ordered.
     */
    private final Map<ShipKey, Answer> lastAnswers = new HashMap<>();

    private record Answer(Refusal refusal, long tick) {
    }
    /** The warp clock each ship's last move settled at: her riders are not judged until the frames catch up. */
    private final Map<ShipKey, Long> settledAt = new HashMap<>();
    /** Destination preparation (ADR-0171 D2): chunk tickets held for a ship's corridor slot and her arrival. */
    private final Map<ShipKey, Map<String, Held>> prepared = new HashMap<>();
    /** One purpose's tickets and the chunk they were centred on: a different centre is a different destination. */
    private record Held(ChunkPos centre, List<ChunkPos> tickets) { }
    /**
     * How many purposes hold each ticketed chunk. Tickets are not counted by the chunk system, so a chunk two purposes
     * (or two ships) hold is ticketed once and given back only when the last of them lets it go; a queued release
     * no longer takes away a ticket held again since (Issue #43 review). Put down {@link #PLACES_PER_TICK} and taken
     * up {@link #RELEASES_PER_TICK} a tick.
     */
    private final ChunkTicketMeter tickets = new ChunkTicketMeter();
    /** Ticks each pending move has waited for its journal entry to be acknowledged on disk. */
    private final Map<ShipKey, Integer> waitingForSave = new HashMap<>();
    /** Lane moves that could not be worked out yet (no published pose), tried again each tick. */
    private final Map<ShipKey, WarpEffect.MoveToLanePoint> laneRetry = new LinkedHashMap<>();
    /** Where each ship left normal space for the corridor this run: where she is put back if her lane is lost. */
    private final Map<ShipKey, WorldPoint> departedFrom = new HashMap<>();
    /** The warp clock at which a ship's arrival tickets are let go. */
    private final Map<ShipKey, Long> arrivalReleaseAt = new HashMap<>();
    /** Where each ship left for her lane, and the places at the far end already chosen (several ships on one lane). */
    private final WarpArrivals arrivalPlaces = new WarpArrivals();
    /** How long each pending move has waited for its ground, and what that wait says (exacthull finding 4). */
    private final MoveWaits moveWaits = new MoveWaits();
    /**
     * How often a move still waiting for its destination's chunks says so. It never goes before they are built (the
     * Cosco hang, 2026-12-29): she must not arrive where the world is not there.
     */
    public static final int CHUNK_WAIT_TICKS = 200;
    /** Chunks of margin ticketed round a destination beyond the hull's own radius. */
    public static final int PREPARE_MARGIN_CHUNKS = 1;
    /** Seconds of a drop-out's coast whose chunks are built before she is placed. */
    public static final double TRACK_SECONDS = 4;
    /** The most chunks a hull recovered after a restart is ticketed for. */
    public static final int PREPARE_MAX_CHUNKS = 256;
    /**
     * The most warp tickets put down a tick. The Cosco hang (2026-12-29): the chunk system schedules every chunk a
     * ticket reaches in the tick the ticket is put down, and her residency's 1,600 at once made a 4.4 s tick. Her
     * whole footprint ({@link WarpFootprint}) is put down a few a tick from ARM for her corridor place and from
     * DEPART for her arrival, and her move waits for it.
     */
    public static final int PLACES_PER_TICK = 32;
    /**
     * The most warp tickets given back a tick. Seen live (2026-11-22): every ticketed chunk holds a halo of partly
     * built chunks about twelve chunks round it, and in {@code voidcraft:space} each is 64 sections tall; giving a few
     * hundred tickets back in one tick had the server save thousands of fresh chunks on its own thread at once, and
     * the watchdog stopped it. Given back a few a tick, the unloads spread out.
     */
    public static final int RELEASES_PER_TICK = 16;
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
    public static final int PLACEMENT_WATCH_TICKS = WarpPlacementWatch.TICKS;
    /** The most times one player is put back aboard after one move, and the fewest ticks between two. */
    public static final int PLACEMENT_WATCH_TRIES = WarpPlacementWatch.TRIES;
    public static final int PLACEMENT_WATCH_SPACING = WarpPlacementWatch.SPACING;
    /** Each move's placed players, and whom the server itself has put off her since (see WarpPlacementWatch). */
    private final WarpPlacementWatch<Rider> watches = new WarpPlacementWatch<>();

    /**
     * How long after a player is put back aboard her blocks are sent to them again, server ticks. While the server had
     * them far from her, Valkyrien Skies told their client to drop her chunks, and they do not come back by themselves:
     * her crew were left standing in open space. More than once, because a stalling server may tell
     * it late.
     */
    static final int[] RESEND_AFTER_TICKS = {6, 12, 40};

    /** Her blocks, owed to one player at a tick. */
    private record Resend(UUID player, ShipKey ship, long at) {
    }

    private final List<Resend> resends = new ArrayList<>();
    /** The warp clock at which each rider was first seen outside her bubble, while she still is. */
    private final Map<UUID, Long> outsideSince = new HashMap<>();
    /** Riders whose first in-bubble sighting after a move has been logged (diagnostic, cleared each move). */
    private final Set<UUID> driftLogged = new java.util.HashSet<>();
    private final Map<ShipKey, Warp.Progress> lastSent = new HashMap<>();
    private final WarpLostShips lostShips = new WarpLostShips();
    /** Who was told each ship's warp was under way: every one of them is told when it is no longer theirs. */
    private final WarpAudience audience = new WarpAudience();
    /** Ships the engine has retired since the last P8, by the adapter's lifecycle event; their warps end there. */
    private final java.util.LinkedHashSet<ShipKey> retiredShips = new java.util.LinkedHashSet<>();
    /** Players whose ship was lost at warp while they were offline: where on her lane to put them when they rejoin. */
    private final Map<UUID, Optional<WorldPoint>> strandedOnJoin = new HashMap<>();
    /** Players who have just joined, to be looked at once: one who logs in in an empty corridor slot is stranded. */
    private final Set<UUID> joined = new java.util.LinkedHashSet<>();
    /** When each rejoining player's ship was first waited for, warp clock. */
    private final Map<UUID, Long> rejoinSince = new HashMap<>();
    /** How long a rejoining player is kept waiting for a ship that does not load before they are let be, ticks. */
    public static final int REJOIN_WAIT_TICKS = 1_200;
    /** Where each ship began to spin up, while she does: those watching are told there if it comes to nothing. */
    private final Map<ShipKey, Warp.Event> spinningUp = new HashMap<>();
    /** Who was told each ship's spin-up, while she spins up: they are told how it ended, cloaked since or not. */
    private final Map<ShipKey, Set<UUID>> spinUpTold = new HashMap<>();
    /** Whether a ship's stealth field hides her from a player (ADR-0148 D5); nobody until the bootstrap says. */
    private java.util.function.BiPredicate<ShipKey, UUID> hiddenFrom = (ship, player) -> false;

    /** ADR-0186: how often each crew's warp scanner is read, ticks (once a second). */
    public static final int SCAN_INTERVAL = 20;
    /** ADR-0186: each crew's warp scanner picture, and the handles it names fields by. */
    private final WarpScanService scans = new WarpScanService();

    /**
     * The star map's warp layer for one ship (ADR-0186, the master plan's section 8): what her own warp scanner
     * read in its latest pass, as her crew were shown it.
     *
     * @param ship the ship whose map
     * @return her traces; empty when she reads nothing
     */
    public List<dev.voidcraft.replication.navigation.NavMapProjector.WarpTrace> warpTraces(ShipKey ship) {
        return scans.traces(ship);
    }
    /** ADR-0186 B3: the wakes ships leave where they go to warp and come out of it; a restart clears them. */
    private final WarpWakes wakes = new WarpWakes();
    /** ADR-0186 B4: how full each forming field is, as of her last step, for the emission profile's warp term. */
    private volatile Map<ShipKey, Integer> fieldLoudness = Map.of();
    /** The last picture each player was sent, so an unchanged one is not sent again. */
    private final Map<UUID, byte[]> scanSent = new HashMap<>();
    private final dev.voidcraft.contract.warp.WarpScanCodec scanCodec = new dev.voidcraft.contract.warp.WarpScanCodec();
    /** ADR-0187 C9: the Helm chase page each player was last sent. */
    private final Map<UUID, byte[]> chaseSent = new HashMap<>();
    private final dev.voidcraft.contract.warp.WarpChaseCodec chaseCodec =
            new dev.voidcraft.contract.warp.WarpChaseCodec();
    /**
     * How near her corridor slot someone must be to be in it, metres: one farther away has been taken somewhere else
     * (a teleport, a scenario putting its player back), and is neither carried by her nor put out on her lane.
     */
    static final double IN_CORRIDOR_METRES = 1_000;
    /** The ship each player was aboard at the last look, so that one who comes aboard is told how her drive stands. */
    private final Map<UUID, ShipKey> carriedBy = new HashMap<>();
    /** Metres within which an observer is told of a warp event. */
    public static final double EVENT_RANGE = 16_000;
    /** Ticks between progress records while a drive is busy (4 a second). */
    public static final int PROGRESS_INTERVAL = 5;

    /** Ticks between assessments of a crewed ship whose drive is at rest (ADR-0171 Amendment 5). */
    public static final int ASSESS_INTERVAL = 20;
    /** Issue #43, ADR-0171 D7: the hazards the server knows, jar and operator overlay. */
    private List<dev.voidcraft.domain.warp.WarpHazards.Spec> hazards = List.of();
    private long clock;
    private long saveGeneration;
    private boolean dirty;
    private String loadOutcome = "not loaded";

    private WarpRuntime(MinecraftServer server, ShipMoves ships,
            dev.voidcraft.bootstrap.presentation.WarpCoilProjection coilLooks,
            dev.voidcraft.bootstrap.presentation.WarpCoreProjection coreLooks,
            dev.voidcraft.bootstrap.presentation.WarpScannerProjection scannerLooks, Sources sources,
            FileWarpStore store, WarpConfig config, Path worldDirectory) {
        this.server = server;
        this.worldDirectory = worldDirectory;
        this.ships = ships;
        this.crew = new ShipCrewCarrier(ships);
        this.sources = sources;
        this.store = store;
        this.config = config;
        this.coilLooks = coilLooks;
        this.coreLooks = coreLooks;
        this.scannerLooks = scannerLooks;
    }

    /**
     * Loads {@code <world>/voidcraft/warp/warp.dat} and starts the runtime. Every warp the file names is recovered from
     * observation before it acts again.
     *
     * @param server the server
     * @param ships the ships, and the moves a warp makes with them
     * @param coilLooks what writes the drive onto her coils
     * @param coreLooks what writes the selected drive state onto its cores
     * @param scannerLooks what writes onto the warp scanners whether they read
     * @param sources what the drive reads
     * @param worldDirectory the world's root directory
     * @param config the operator's switches
     * @return the runtime
     */
    public static WarpRuntime start(MinecraftServer server, ShipMoves ships,
            dev.voidcraft.bootstrap.presentation.WarpCoilProjection coilLooks,
            dev.voidcraft.bootstrap.presentation.WarpCoreProjection coreLooks,
            dev.voidcraft.bootstrap.presentation.WarpScannerProjection scannerLooks, Sources sources,
            Path worldDirectory, WarpConfig config) {
        FileWarpStore store = new FileWarpStore(worldDirectory.resolve("voidcraft").resolve("warp"));
        WarpRuntime runtime = new WarpRuntime(Objects.requireNonNull(server, "server"),
                Objects.requireNonNull(ships, "ships"), Objects.requireNonNull(coilLooks, "coilLooks"),
                Objects.requireNonNull(coreLooks, "coreLooks"), Objects.requireNonNull(scannerLooks, "scannerLooks"),
                Objects.requireNonNull(sources, "sources"), store,
                Objects.requireNonNull(config, "config"), Objects.requireNonNull(worldDirectory, "worldDirectory"));
        runtime.hazards = WarpHazardCatalog.load(worldDirectory.resolve("voidcraft"));
        FileWarpStore.Load load = store.load();
        runtime.loadOutcome = load.outcome() + ": " + load.detail();
        load.saved().ifPresent(runtime::restore);
        if (load.outcome() == FileWarpStore.Outcome.SET_ASIDE || load.outcome() == FileWarpStore.Outcome.KEPT_UNREAD
                || load.outcome() == FileWarpStore.Outcome.NEWER_SCHEMA_KEPT) {
            runtime.config = new WarpConfig(false, config.secondsPerLightYear(), config.arrivalStandoffMetres(),
                    config.arrivalSpeed(), config.halfTurnSeconds(), config.turnBankDegrees(),
                    config.origin() + "; held: " + load.detail(), config.chase(), config.chaseMaxShips());
            LOGGER.error("WARP-LOAD {}; warp cannot be armed this run", load.detail());
        } else {
            LOGGER.info("WARP-LOAD {} ({} ships, {} crew records, clock {})", load.detail(), runtime.records.size(),
                    runtime.crewRecords.size(), runtime.clock);
        }
        return runtime;
    }

    private void restore(WarpSaveCodec.Saved saved) {
        clock = saved.clock();
        // A turbulence warned of on or before the saved tick is never met again: a restart cannot strike twice.
        storms.loaded(saved.clock());
        for (WarpSaveCodec.ShipEntry entry : saved.ships()) {
            records.put(entry.record().ship(), entry.record());
            journals.put(entry.record().ship(), entry.journal());
            if (entry.record().state().busy()) {
                restoredMidWarp.add(entry.record().ship());
            }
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
        return pendingMoves.containsKey(ship) || settling.containsKey(ship) || recovering.containsKey(ship)
                || record != null && (record.state().inWarp() || record.state() == State.RECOVERING
                || record.state() == State.QUARANTINED);
    }

    /**
     * The station bus's domain hold (ADR-0171 D3): a ship in warp takes no FLIGHT, WEAPONS, TRACTOR or TRANSPORTER
     * command; navigation (the drive's own abort), power, shields, damage control and the rest go on. In a bubble with
     * another ship in it her weapons are hers, and a guest past her break-in has her Helm (the master plan's section
     * 9, step 5; {@link BubbleFlight}).
     *
     * @param ship a ship
     * @param domain a command's domain
     * @return whether the domain is held on her now
     */
    public boolean holds(ShipKey ship, CommandDomain domain) {
        if (!inWarp(ship)) {
            return false;
        }
        return BubbleFlight.held(domain, placeOf(ship));
    }

    /** @return where she is in her bubble, for what she may do there: alone but in transit in the corridor */
    BubbleFlight.Place placeOf(ShipKey ship) {
        WarpRecord record = records.get(ship);
        if (record == null || record.state() != State.TRANSIT || pendingMoves.containsKey(ship)
                || settling.containsKey(ship) || journalOf(ship).stage() != WarpJournal.Stage.IN_CORRIDOR) {
            return BubbleFlight.Place.ALONE;
        }
        if (record.bubble().isPresent()) {
            return flying.contains(ship) ? BubbleFlight.Place.FREE : BubbleFlight.Place.LED;
        }
        return groups.of(ship).map(g -> g.members().size()).orElse(1) > 1 ? BubbleFlight.Place.WITH_OTHERS
                : BubbleFlight.Place.ALONE;
    }

    /**
     * Tells her crew, in words, why a command the hold refused cannot act in her bubble (a tractor beam, a transport,
     * her Helm while the slipstream still leads her in): once in {@link BubbleFlight#TELL_TICKS} a domain.
     *
     * @param ship the ship whose command was held
     * @param domain its domain
     */
    public void tellHeld(ShipKey ship, CommandDomain domain) {
        Optional<String> words = BubbleFlight.words(domain, placeOf(ship));
        if (words.isEmpty() || server == null) {
            return;
        }
        String key = ship.value() + "/" + domain;
        Long last = heldTold.get(key);
        if (last != null && clock - last < BubbleFlight.TELL_TICKS) {
            return;
        }
        if (heldTold.size() >= 256) {
            heldTold.clear();
        }
        heldTold.put(key, clock);
        LOGGER.info("WARP-HELD ship={} domain={}: {}", ship, domain, words.get());
        crewOf(ship, server.getPlayerList().getPlayers()).forEach(player ->
                dev.voidcraft.adapter.fabric.warp.WarpChat.tell(player, words.get()));
    }

    /**
     * Tells her crew what a PURSUE or ENGAGE ALL follow through warp does or why it does not (ADR-0187 D18), and logs
     * it as {@code WARP-FOLLOW}. The words name no ship, place or route; the caller says each once.
     *
     * @param ship the following ship
     * @param words the follow's words
     */
    public void tellFollow(ShipKey ship, String words) {
        LOGGER.info("WARP-FOLLOW ship={} {}", ship, words);
        if (server == null) {
            return;
        }
        crewOf(ship, server.getPlayerList().getPlayers()).forEach(player ->
                dev.voidcraft.adapter.fabric.warp.WarpChat.tell(player, words));
    }

    /**
     * The keep-out's push on a flying guest, for the actuator frame (the master plan's section 9): taken once, on the
     * frame it is asked for, in her own axes. Stale pushes are dropped.
     *
     * @param ship a ship
     * @param tick the frame's tick
     * @return the impulse, newton seconds; empty when none is staged
     */
    public Optional<dev.voidcraft.domain.propulsion.ExternalWrenchSource.ExternalWrench> keepOutImpulse(
            ShipHandle ship, TickStamp tick) {
        Push push = keepOut.remove(ship.ship());
        if (push == null || clock - push.at() > 2) {
            return Optional.empty();
        }
        return ships.state().frameOf(ship).value().map(frame ->
                new dev.voidcraft.domain.propulsion.ExternalWrenchSource.ExternalWrench(ship, tick,
                        new dev.voidcraft.model.physics.Wrench(frame.toModel(push.impulse()), ModelVector.ZERO)));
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
     * ADR-0187: the handle a ship's own warp scanner showed another under in its latest pass, for a server seat that
     * reads its picture as a crew would (a scenario's crew): her field while it forms, else (D20) her departed wake.
     *
     * @param observer the reading ship
     * @param target the ship read
     * @return the handle; empty when her scanner did not read that ship in its latest pass
     */
    public java.util.OptionalInt scanHandle(ShipKey observer, ShipKey target) {
        return scans.chaseHandle(observer, target);
    }

    /**
     * ADR-0187 D18: what PURSUE's or ENGAGE ALL's follow through warp sees of the ship it follows, from her own
     * scanner's latest picture only, and her own drive. Her drive is judged from facts gathered now while it is at rest
     * and the picture shows the other ship going (so her top factor is known before she is armed), else as her crew
     * are told it.
     *
     * @param ship the following ship
     * @param target the ship followed
     * @param answeredSince the tick of the follow's last press: an answer older than it is not that press's
     * @return the sight
     */
    public dev.voidcraft.application.automation.WarpPursuit.Sight followSight(ShipKey ship, ShipKey target,
            long answeredSince) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(target, "target");
        Optional<WarpScanService.Seen> seen = scans.seenOf(ship, target);
        boolean going = seen.map(s -> s.field().isPresent() || s.wake().isPresent()).orElse(false);
        Warp.Progress progress = going && recordOf(ship).state() == State.IDLE ? assess(ship) : progressOf(ship);
        Answer answer = lastAnswers.get(ship);
        Refusal last = answer != null && answer.tick() >= answeredSince ? answer.refusal() : Refusal.NONE;
        return WarpFollowSights.of(seen, progress, chaseOf(ship), chaseWhy(ship), last);
    }

    /**
     * @param chaser a ship
     * @return where her pursuit stands, {@link Warp.ChaseJoin#NONE} without one
     */
    public Warp.ChaseJoin chaseOf(ShipKey chaser) {
        return chases.of(chaser).map(WarpChases.Pursuit::join).orElse(Warp.ChaseJoin.NONE);
    }

    /**
     * @param ship a ship
     * @return {@code inspect}'s line of what a chase holds of her ({@link WarpInspection#chaseLine})
     */
    String chaseLine(ShipKey ship) {
        List<ShipKey> chasedBy = chases.all().stream().filter(p -> p.chased().equals(ship))
                .map(WarpChases.Pursuit::chaser).toList();
        return WarpInspection.chaseLine(chases.of(ship), chases.closingToldOf(ship), breakIns.stageOf(ship),
                recordOf(ship).bubble(), joining(ship), chasedBy);
    }

    /**
     * @param chaser a ship
     * @return why her pursuit failed, {@link Refusal#NONE} unless it did
     */
    public Refusal chaseWhy(ShipKey chaser) {
        return chases.of(chaser).map(WarpChases.Pursuit::why).orElse(Refusal.NONE);
    }

    /**
     * @param chaser a ship
     * @return what her pursuit's latest solve says while she pursues and cannot catch her
     *     ({@link WarpChaseRules#outrunAtEnd}); {@link Refusal#NONE} otherwise
     */
    public Refusal chaseOutrun(ShipKey chaser) {
        return chases.of(chaser).flatMap(WarpChaseRules::outrunAtEnd).orElse(Refusal.NONE);
    }

    /**
     * @param from a system
     * @param to another
     * @return the celestial metres between their origins, as a lane between them is flown; empty when either is not
     *     known
     */
    public java.util.OptionalDouble laneMetres(CelestialKey from, CelestialKey to) {
        Optional<NavigationService> nav = sources.navigation().get();
        Optional<dev.voidcraft.model.celestial.CelestialPoint> a = nav.flatMap(n -> n.space().system(from))
                .map(d -> d.origin());
        Optional<dev.voidcraft.model.celestial.CelestialPoint> b = nav.flatMap(n -> n.space().system(to))
                .map(d -> d.origin());
        if (a.isEmpty() || b.isEmpty()) {
            return java.util.OptionalDouble.empty();
        }
        double dx = (double) a.get().x() - (double) b.get().x();
        double dy = (double) a.get().y() - (double) b.get().y();
        double dz = (double) a.get().z() - (double) b.get().z();
        return java.util.OptionalDouble.of(Math.sqrt(dx * dx + dy * dy + dz * dz));
    }

    /** @return this server's {@code seconds_per_light_year} */
    public double secondsPerLightYear() {
        return config.secondsPerLightYear();
    }

    /** A scenario's own pace for one of its ships, seconds a light-year ({@link #flyAt}); not saved. */
    private final Map<ShipKey, Double> paces = new HashMap<>();

    /**
     * A scenario's own pace for one of its ships: her warps are reckoned at it, and no other ship's are, until it is
     * put back. Not saved: after a restart she flies at the server's pace.
     *
     * @param ship a ship of the scenario's
     * @param secondsPerLightYear her pace, 1 to 600 seconds a light-year as {@code seconds_per_light_year} is; empty
     *     to put her back to the server's
     */
    public void flyAt(ShipKey ship, java.util.OptionalDouble secondsPerLightYear) {
        Objects.requireNonNull(ship, "ship");
        if (secondsPerLightYear.isEmpty()) {
            if (paces.remove(ship) != null) {
                LOGGER.info("WARP-PACE ship={} back to the server's {} s a light-year", ship,
                        config.secondsPerLightYear());
            }
            return;
        }
        double seconds = secondsPerLightYear.getAsDouble();
        if (!(seconds >= 1.0 && seconds <= 600.0)) {
            throw new IllegalArgumentException("a pace is 1 to 600 s a light-year, not " + seconds);
        }
        paces.put(ship, seconds);
        LOGGER.info("WARP-PACE ship={} flies at {} s a light-year (the server's is {})", ship, seconds,
                config.secondsPerLightYear());
    }

    /** @return the pace her warps are reckoned at: a scenario's for her, else the server's */
    private double paceOf(ShipKey ship) {
        return paces.getOrDefault(ship, config.secondsPerLightYear());
    }

    /**
     * @param chaser a ship
     * @return ticks to her own tear while it is staged and her pursuit stands, as CLOSING tells her crew; empty
     *     otherwise
     */
    public java.util.OptionalInt chaseTearIn(ShipKey chaser) {
        Warp.ChaseJoin join = chaseOf(chaser);
        if (join != Warp.ChaseJoin.PURSUING && join != Warp.ChaseJoin.BREAKING_IN) {
            return java.util.OptionalInt.empty();
        }
        return chases.tearOf(chaser).map(tear -> java.util.OptionalInt.of((int) Math.max(0, tear.tickOf(chaser)
                - clock))).orElse(java.util.OptionalInt.empty());
    }

    /**
     * @param ship a ship with a leg in hand
     * @return where the end of that leg brings her out, before she is stepped clear of anything there
     */
    public Optional<WorldPoint> arrivalOf(ShipKey ship) {
        return recordOf(ship).leg().flatMap(leg -> lanePoint(ship, leg, 1000, true)
                .map(at -> arrivalPlaces.formationPoint(ship, leg.lane().toString(), at)));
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
                        ? overridden.subList(0, Warp.Progress.MAX_OVERRIDES) : overridden,
                r.leg().map(WarpLeg::distanceMetres).filter(d -> Double.isFinite(d) && d > 0).orElse(0.0),
                r.way(), facts == null ? 0 : WarpMachine.effectiveFactor(r, facts),
                facts == null ? 0 : facts.topFactor(r.way()), facts == null ? 1 : facts.driveCores().drives())
                .waitingFor(pendingMoves.containsKey(ship) ? moveWaits.waiting(ship) : Warp.Waiting.NONE);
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
        lastAnswers.put(ship.ship(), new Answer(step.refusal(), tick.tick()));
        if (step.accepted()) {
            apply(ship, step, tick, false);
        }
        return step.refusal();
    }

    /**
     * ADR-0185: the warp factor her crew ask for, from the station pipeline.
     *
     * @param ship the ship's incarnation
     * @param factor the factor, 1 to 9
     * @param actor who asked
     * @param tick the tick
     * @return why it was refused, or {@link Refusal#NONE}
     */
    @Override
    public Refusal factor(ShipHandle ship, int factor, WarpMachine.Actor actor, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        if (recovering.containsKey(ship.ship())) {
            return Refusal.UNAVAILABLE;
        }
        WarpRecord record = recordOf(ship.ship());
        WarpMachine.Step step = machine.factor(record, factor, actor, gather(ship, record), clock);
        LOGGER.info("WARP-FACTOR ship={} factor={} actor={} state={} answer={}", ship.ship(), factor, actor,
                record.state(), step.refusal());
        lastAnswers.put(ship.ship(), new Answer(step.refusal(), tick.tick()));
        if (step.accepted()) {
            apply(ship, step, tick, false);
        }
        return step.refusal();
    }

    /**
     * ADR-0186: INTERCEPT, from the station pipeline. The handle is resolved against the scan her crew were last sent;
     * a route to the end of the lane it read is planned from her own charts and confirmed, and her warp is armed for it
     * by the ordinary ARM, so her cores, factor, power and group decide it as for any warp. Her crew are shown the
     * answer, with how much sooner (at least) or later she would arrive going now at full power, over every warp of
     * the route, and how many stops it has on the way, which nothing can time.
     *
     * @param ship the ship's incarnation
     * @param handle the field's handle in her crew's picture
     * @param actor who asked
     * @param tick the tick
     * @return why it was refused, or {@link Refusal#NONE}
     */
    @Override
    public Refusal intercept(ShipHandle ship, int handle, WarpMachine.Actor actor, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Refusal refusal = planIntercept(ship, handle, actor, tick);
        LOGGER.info("WARP-INTERCEPT ship={} handle={} actor={} answer={}", ship.ship(), handle, actor, refusal);
        lastAnswers.put(ship.ship(), new Answer(refusal, tick.tick()));
        return refusal;
    }

    private Refusal planIntercept(ShipHandle ship, int handle, WarpMachine.Actor actor, TickStamp tick) {
        if (recovering.containsKey(ship.ship())) {
            return answer(ship.ship(), handle, WarpIntercept.Solve.refusedFor(Refusal.UNAVAILABLE), "");
        }
        if (recordOf(ship.ship()).state() != State.IDLE) {
            return answer(ship.ship(), handle, WarpIntercept.Solve.refusedFor(Refusal.BUSY), "");
        }
        Optional<WarpScanService.Read> read = scans.resolve(ship.ship(), handle);
        if (read.isEmpty()) {
            return answer(ship.ship(), handle, WarpIntercept.Solve.refusedFor(Refusal.NO_WARP_READING), "");
        }
        dev.voidcraft.model.warp.WarpFieldReading her = read.get().reading();
        Optional<NavigationService> nav = sources.navigation().get();
        if (nav.isEmpty()) {
            return answer(ship.ship(), handle, WarpIntercept.Solve.refusedFor(Refusal.UNAVAILABLE), her.toName());
        }
        Optional<CelestialKey> here = nav.get().originOf(ship.ship()).flatMap(o -> o instanceof RouteOrigin.InSpace
                space ? Optional.of(space.system()) : Optional.empty());
        Optional<WarpIntercept.Solve> refused = WarpIntercept.refuse(her, here);
        if (refused.isPresent()) {
            return answer(ship.ship(), handle, refused.get(), her.toName());
        }
        CelestialKey to = her.to().orElseThrow();
        Optional<RoutePlanBook.Confirmed> before = nav.get().plans().of(ship.ship());
        dev.voidcraft.domain.navigation.RoutePlanner.Result planned = nav.get().plan(ship.ship(), to,
                dev.voidcraft.model.navigation.RoutePreference.FASTEST);
        if (planned.plan().isEmpty() || !nav.get().plans().confirm(planned.plan().get(), nav.get().tick(),
                nav.get().knowledge().revision(ship.ship()))) {
            return answer(ship.ship(), handle, WarpIntercept.Solve.refusedFor(Refusal.NO_INTERCEPT_ROUTE),
                    her.toName());
        }
        // Her ordinary ARM, after the route it needs: cores, factor, power and her group all decide it here.
        Refusal armed = command(ship, Intent.ARM, actor, tick);
        if (armed != Refusal.NONE) {
            // Refused, she keeps the course her crew had, not one she was never armed for.
            putBackRoute(nav.get().plans(), ship.ship(), before);
            return answer(ship.ship(), handle, WarpIntercept.Solve.refusedFor(armed), her.toName());
        }
        int spinUp = machine.tuning().spinUpTicks(recordOf(ship.ship()).way());
        WarpIntercept.Her hers;
        if (her.etaTicks() != dev.voidcraft.model.warp.WarpFieldReading.UNKNOWN || !read.get().inSystem()) {
            double left = Math.max(1.0, read.get().laneMetres());
            hers = WarpIntercept.her(her, left, Math.max(left, read.get().wholeLaneMetres()),
                    machine.tuning().spinUpTicks(her.kind().orElse(Warp.Kind.NORMAL)), config.secondsPerLightYear());
        } else {
            // A jump within one system lasts its floor however short it is.
            hers = new WarpIntercept.Her((her.spinningUp() ? 0
                    : machine.tuning().spinUpTicks(her.kind().orElse(Warp.Kind.NORMAL))) + SYSTEM_TRANSIT_TICKS,
                    false);
        }
        // Her own time, going now at full power: her coils' rated draw, not what her plant serves them, which before
        // they draw is not known (the screen says "at full power"). ARM's gather made these facts for the leg it took.
        WarpRecord drive = recordOf(ship.ship());
        WarpFacts facts = lastFacts.get(ship.ship());
        long charge = 0;
        long transit = 0;
        if (facts != null) {
            long left = Math.max(0, facts.drive().requiredWattTicks() - drive.chargeWattTicks());
            long rate = Math.max(1, facts.drive().chargeWatts());
            // VALIDATING holds one tick before the coils draw anything.
            charge = 1 + (left + rate - 1) / rate;
            transit = facts.drive().transitTicks();
        }
        NavigationService charts = nav.get();
        Later rest = later(planned.plan().get().legs(), drive.leg().map(WarpLeg::to).orElse(to),
                leg -> charts.catalog().systemOf(leg.to()).flatMap(system -> charts.space().system(system))
                        .map(d -> (double) d.metresPerWorldMetre()).orElse(1.0));
        long laterTicks = WarpIntercept.laterWarpTicks(flownDrive(ship, drive), spinUp, SYSTEM_TRANSIT_TICKS,
                rest.warps());
        // Over the speed a bubble forms at, her field charges as her crew slow her, but she cannot spin up until they
        // have: nothing times that, so her time is only the soonest and no lead is claimed.
        boolean slowFirst = facts != null && WarpIntercept.mustSlowFirst(facts.speedMetresPerSecond(),
                machine.tuning().maxEngageSpeed());
        return answer(ship.ship(), handle, WarpIntercept.solve(hers, to, here, charge, spinUp, transit, laterTicks,
                rest.stops(), slowFirst), her.toName());
    }

    /**
     * Puts back the course a ship had before an INTERCEPT whose ARM was refused confirmed its own.
     *
     * @param plans the route book
     * @param ship the ship
     * @param before her confirmed plan before the INTERCEPT, if she had one
     */
    static void putBackRoute(RoutePlanBook plans, ShipKey ship, Optional<RoutePlanBook.Confirmed> before) {
        if (before.isPresent()) {
            plans.restore(List.of(before.get()));
        } else {
            plans.clear(ship);
        }
    }

    /**
     * Her route past the warp she was armed for.
     *
     * @param warps the later warps her drive times, in order
     * @param stops every leg but the armed one: where her crew slow her and arm again, or fly her, which nothing times
     */
    record Later(List<WarpIntercept.LaterWarp> warps, int stops) {
    }

    /**
     * ADR-0186: what of an INTERCEPT's route lies past the warp her ARM took, read as her drive will fly it.
     *
     * @param legs the confirmed route's legs, in order
     * @param armedTo where the warp her ARM took ends
     * @param systemScale the celestial metres a world metre stands for in a jump's system (for a jump within one)
     * @return the later warps and the stops
     */
    static Later later(List<RouteLeg> legs, CelestialKey armedTo,
            java.util.function.ToDoubleFunction<RouteLeg> systemScale) {
        int armed = -1;
        for (int i = 0; i < legs.size() && armed < 0; i++) {
            if (legs.get(i).mode().warp() && legs.get(i).to().equals(armedTo)) {
                armed = i;
            }
        }
        List<WarpIntercept.LaterWarp> warps = new ArrayList<>();
        for (int i = armed + 1; i < legs.size(); i++) {
            RouteLeg leg = legs.get(i);
            if (leg.mode() == LegMode.WARP) {
                warps.add(new WarpIntercept.LaterWarp(Math.max(1.0, leg.distanceMetres()), false));
            } else if (leg.mode() == LegMode.SYSTEM_WARP) {
                // As her drive reads a jump within one system: its world metres at that system's scale.
                warps.add(new WarpIntercept.LaterWarp(Math.max(1.0, leg.distanceMetres()
                        * systemScale.applyAsDouble(leg)), true));
            }
        }
        // Every leg but the one she is armed for has her stop and go on; with none found, every leg does.
        return new Later(List.copyOf(warps), armed < 0 ? legs.size() : legs.size() - 1);
    }

    /**
     * Forgets the picture a player was last sent: their client let go of it on leaving or joining, so the next scan
     * sends it again however little it changed.
     *
     * @param sent what each player was last sent
     * @param player the player
     */
    static void forgetScans(Map<UUID, byte[]> sent, UUID player) {
        sent.remove(player);
    }

    /** Shows her crew the answer, and returns its refusal. */
    private Refusal answer(ShipKey ship, int handle, WarpIntercept.Solve solve, String toName) {
        scans.answered(ship, new dev.voidcraft.contract.warp.WarpScanProjection.Intercept(handle, solve.refusal(),
                toName, solve.yourArrivalTicks(), solve.herArrivalTicks(), solve.marginTicks(), solve.exact(),
                Math.min(solve.stops(), dev.voidcraft.contract.warp.WarpScanProjection.Intercept.MAX_STOPS),
                solve.slowFirst()), clock);
        return solve.refusal();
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
     * healthy coils by their rated draw, and (ADR-0185) her drive core's rating while an attempt armed with one is in
     * hand.
     *
     * @param ship the incarnation
     */
    public void declareDemand(ShipHandle ship) {
        WarpRecord record = records.get(ship.ship());
        if (record != null && reservesCore(record) && !recovering.containsKey(ship.ship())) {
            // ADR-0185: the core of the drive in hand draws its rating for as long as the attempt lasts.
            WarpDriveCoreTypes.capabilityOf(record.kind())
                    .flatMap(capability -> WarpDriveCoreTypes.working(
                            sources.registry().byCapability(ship.ship(), capability)))
                    .ifPresent(core -> sources.allocation()
                            .reserveTransient(ship, core.key(), WarpDriveRatings.coreWatts(core.grade())));
        }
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
            // ADR-0185: a ship that never armed, or whose record was set aside, still shows what her cores are
            // (dormant, or damaged), never a phase her blocks kept from a drive record she no longer has.
            ships.state().frameOf(ship).value().ifPresent(frame -> projectCores(ship, frame, WarpRecord.idle(key)));
            return;
        }
        if (record.state() == State.IDLE && record.chargeWattTicks() == 0 && record.heatMicro() == 0) {
            steer(ship, record, tick);
            demands.remove(key);
            projectCoils(ship, record);
            return;
        }
        WarpFacts facts = gather(ship, record);
        // Where her run stood before this tick: the transit tick moves it on, and a hazard fires as it is crossed.
        int before = record.state() == State.TRANSIT ? record.reachedPermille() : -1;
        apply(ship, machine.tick(record, facts, clock), tick, true);
        keepGroupTime(ship, tick);
        if (before >= 0) {
            meetHazards(ship, before, tick);
            turbulence(ship, tick);
            open(ship);
            if (recordOf(key).state() != State.TRANSIT) {
                storms.ended(key);
            }
        }
        steer(ship, recordOf(key), tick);
        projectCoils(ship, recordOf(key));
    }

    /** How long before she comes out of transwarp or Riptide those at the far end are told: space opens for her. */
    private static final int OPENING_TICKS = 48;
    /** The last warp each ship's opening was told for, so it is told once. */
    private final Map<ShipKey, Long> opened = new HashMap<>();

    /**
     * Tells those where she is about to come out that she is coming, when that is something they can see. Not while a
     * hazard still lies ahead of her on her lane that can change her coming out: told before a drag, the far end saw
     * space open for her and close again, empty, and her arrival later had no opening; told before an interdiction or
     * a coil-heating turbulence, she might never come (review, 2026-12-28). Her lane's hazards are planned for each
     * warp before she meets them, so the last one is known; once she has passed it the opening is told, late if it is
     * late.
     */
    private void open(ShipHandle ship) {
        ShipKey key = ship.ship();
        WarpRecord record = recordOf(key);
        if (record.state() != State.TRANSIT || record.way() == Warp.Kind.NORMAL
                || WarpMachine.ticksLeft(record, clock) > OPENING_TICKS
                || Long.valueOf(record.request()).equals(opened.get(key))
                || record.leg().map(leg -> changesHerComingOutAhead(withoutTurbulence(
                        dev.voidcraft.domain.warp.WarpHazards.plan(timedBy(key).request(), leg.lane().toString(),
                                leg.startPermille(), hazards)), record.reachedPermille())).orElse(false)
                || storms.ahead(key, timedBy(key), lastSnap(key), turbulencePlan(key))) {
            return;
        }
        float radius = ships.blocks().extentOf(ship).value().map(WarpRuntime::radiusOf).orElse(16f);
        Optional<ShipFrame> frame = ships.state().frameOf(ship).value();
        if (frame.isEmpty()) {
            return;
        }
        record.leg().flatMap(leg -> arrivalPlaces.opening(key, leg.lane().toString(),
                WarpMachine.ticksLeft(record, clock), ahead -> lanePoint(key, leg, 1000, true, ahead),
                ahead -> direction(key, leg, ahead))).ifPresent(door -> {
                    WorldVector along = door.along();
                    Rotation heading = dev.voidcraft.model.warp.WarpHeading.alongLane(along.x(), along.z());
                    WorldPoint clear = clearPoint(key, frame.get(), ships.blocks().extentOf(ship).value(), door.at(),
                            heading, new WorldVector(-along.z(), 0, along.x()));
                    opened.put(key, record.request());
                    announce(key, Warp.EventKind.OPENING, clear, radius, record, along);
                });
    }

    /**
     * @param planned the hazards planned on her lane for this warp
     * @param reached how far along her leg she has come, permille
     * @return whether one still ahead of her can slow her, or bring her out somewhere else: a drag, an interdiction,
     *     or turbulence, whose heat can drop her out
     */
    static boolean changesHerComingOutAhead(List<dev.voidcraft.domain.warp.WarpHazards.Planned> planned, int reached) {
        return planned.stream().anyMatch(hazard -> hazard.atPermille() > reached
                && hazard.spec().kind() != dev.voidcraft.domain.warp.WarpHazards.Kind.DISCLOSE);
    }

    /** Her swing onto her lane, and what has come of it. */
    private static final class Swing {
        private WarpTurn turn;
        /** The warp was called off: she is only stopping her turn. */
        private boolean braking;
        /** Her hull does not answer the field (a clamp or a scenario holds her still): the engine turns her instead. */
        private boolean stuck;
        private final dev.voidcraft.domain.warp.WarpTurnAnswer answer;

        private Swing(WarpTurn turn, Rotation attitude) {
            this.turn = turn;
            this.answer = new dev.voidcraft.domain.warp.WarpTurnAnswer(attitude, turn.startTick());
        }
    }

    private final Map<ShipKey, Swing> swings = new HashMap<>();
    private final Map<ShipKey, dev.voidcraft.domain.propulsion.ExternalWrenchSource.ExternalWrench> swingForces =
            new HashMap<>();

    /**
     * What her warp coils' field turns her with this tick, for the one actuator frame propulsion publishes.
     *
     * @param ship the incarnation being published
     * @return the stamped torque, or empty when her drive is not turning her
     */
    public Optional<dev.voidcraft.domain.propulsion.ExternalWrenchSource.ExternalWrench> swingForce(ShipHandle ship) {
        return Optional.ofNullable(swingForces.get(ship.ship()));
    }

    /**
     * Swings her onto her lane while her field charges, and keeps her there until she goes: the Movie's ship getting
     * ready. The Helm does not have her heading meanwhile. A warp called off stops the swing gently and gives the
     * heading back.
     */
    private void steer(ShipHandle ship, WarpRecord record, TickStamp stamp) {
        ShipKey key = ship.ship();
        Swing swing = swings.get(key);
        State state = record.state();
        boolean preparing = state == State.VALIDATING || state == State.CHARGING || state == State.READY
                || state == State.ENGAGING;
        if (swing == null && !preparing) {
            return;
        }
        Optional<ShipKinematics> motion = ships.state().kinematicsOf(ship).value();
        if (motion.isEmpty() || !motion.get().frame().dimension().equals(SpaceDimension.KEY)
                || ships.fencedForMove(key) || (state.inWarp() && state != State.ENGAGING)) {
            endSwing(key);
            return;
        }
        long now = stamp.tick();
        double yaw = yawOf(motion.get().frame());
        double rate = WarpTurn.yawRate(motion.get());
        Optional<Double> lane = preparing ? record.leg().flatMap(l -> direction(key, l)).map(d ->
                dev.voidcraft.model.warp.WarpHeading.yawDegrees(
                        dev.voidcraft.model.warp.WarpHeading.alongLane(d.x(), d.z()))) : Optional.empty();
        if (lane.isEmpty()) {
            if (swing == null) {
                return;
            }
            if (!swing.braking) {
                swing.braking = true;
                swing.turn = WarpTurn.braking(yaw, rate, now, config.turnBankDegrees())
                        .levelling(motion.get().frame().rotation());
            } else if (swing.turn.stopped(motion.get(), now)) {
                endSwing(key);
                return;
            }
        } else if (swing == null || swing.braking) {
            double off = dev.voidcraft.model.warp.WarpHeading.turnDegrees(yaw, lane.get());
            Rotation lies = motion.get().frame().rotation();
            swing = new Swing(WarpTurn.onto(yaw, rate, lane.get(), now,
                    swingTicks(key, record, Math.max(Math.abs(off), WarpTurn.tiltDegrees(lies))),
                    config.turnBankDegrees()).levelling(lies), lies);
            swings.put(key, swing);
            sources.helm().holdHeadingForWarp(key, true);
            int crowd = crowding(ship);
            if (crowd > 0) {
                // The 2026-12-30 Cosco: swung in place, her 523 m hull ran through the corvette 58 m off her beam
                // and was knocked to 40 m/s, so her engage was refused TOO_FAST with nobody at her Helm. Crowded, she
                // is not turned here at all: the corridor move carries her onto her lane's heading.
                swing.stuck = true;
                LOGGER.warn("WARP-TURN ship={} request={} turn={} not swung: {} other ship(s) in her turning circle;"
                        + " the corridor move turns her", key, record.request(), Math.round(off), crowd);
                if (Math.abs(off) > dev.voidcraft.model.warp.WarpHeading.ALIGN_TOLERANCE_DEGREES) {
                    sources.crewMessage().accept(key, "Too close to other ships to come about: we go on this heading"
                            + " and come onto our lane in the corridor.");
                }
            } else {
                LOGGER.info("WARP-TURN ship={} request={} turn={} ticks={}", key, record.request(), Math.round(off),
                        swing.turn.ticks());
            }
            if (crowd == 0 && Math.abs(off) > dev.voidcraft.model.warp.WarpHeading.ALIGN_TOLERANCE_DEGREES) {
                sources.crewMessage().accept(key, "The warp field has the helm: coming about onto our lane.");
            }
        } else {
            // A lane that has moved since she began (a new route, or a body going round its orbit): she carries on from
            // the heading, rate and tilt she has, onto the new one.
            double moved = Math.abs(dev.voidcraft.model.warp.WarpHeading.turnDegrees(swing.turn.lane(), lane.get()));
            boolean over = swing.turn.over(now);
            if (moved > (over ? 0.2 : 2.0)) {
                double from = swing.turn.yawAt(now);
                swing.turn = WarpTurn.onto(from, swing.turn.rateAt(now), lane.get(), now, Math.max(swing.turn.left(now),
                        swingTicks(key, record, moved)), config.turnBankDegrees()).tilted(swing.turn.tiltAt(now));
            }
            if (swing.answer.silent(motion.get().frame().rotation(), WarpTurn.linedUp(motion.get(), lane.get()), now)
                    && !swing.stuck) {
                swing.stuck = true;
                LOGGER.warn("WARP-TURN ship={} does not answer the field; she is turned as she engages", key);
            }
            if (state == State.ENGAGING && (swing.stuck || WarpTurn.linedUp(motion.get(), lane.get()))) {
                // She points down her lane: held still there for the rest of the spin-up.
                ships.holdStill(key, true);
                swingForces.remove(key);
                return;
            }
        }
        if (swing.stuck) {
            swingForces.remove(key);
            return;
        }
        swingForces.put(key, new dev.voidcraft.domain.propulsion.ExternalWrenchSource.ExternalWrench(ship, stamp,
                swing.turn.torque(motion.get(), now)));
    }

    private int swingTicks(ShipKey ship, WarpRecord record, double degrees) {
        if (record.emergency() || record.state() == State.ENGAGING) {
            return WarpTurn.HARD_TICKS;
        }
        WarpFacts facts = lastFacts.get(ship);
        long left = facts == null ? Long.MAX_VALUE / 4 : Math.max(0, facts.drive().requiredWattTicks()
                - record.chargeWattTicks()) / Math.max(1, facts.drive().chargeWatts());
        return WarpTurn.ticksFor(degrees, config.halfTurnSeconds(), left);
    }

    private void endSwing(ShipKey ship) {
        swingForces.remove(ship);
        if (swings.remove(ship) != null) {
            sources.helm().holdHeadingForWarp(ship, false);
        }
    }

    /** Whether her bow is on her lane and still, or she cannot be turned by the field at all. */
    private boolean linedUp(ShipKey ship, WarpLeg leg, ShipKinematics motion) {
        Swing swing = swings.get(ship);
        if (swing != null && swing.stuck) {
            return true;
        }
        return direction(ship, leg).map(d -> WarpTurn.linedUp(motion, dev.voidcraft.model.warp.WarpHeading.yawDegrees(
                dev.voidcraft.model.warp.WarpHeading.alongLane(d.x(), d.z())))).orElse(true);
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
        // A group meets the hazards planned for its leader's warp, each ship as her own run crosses them.
        List<dev.voidcraft.domain.warp.WarpHazards.Planned> crossed = dev.voidcraft.domain.warp.WarpHazards.crossed(
                dev.voidcraft.domain.warp.WarpHazards.plan(timedBy(key).request(), leg.lane().toString(),
                        leg.startPermille(), hazards), before, now);
        crossed = withoutTurbulence(crossed);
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
                // Turbulence is met by its own timeline (turbulence()), warned of before it strikes; an operator's
                // goes through turbulenceNow. Fired here, its heat lands at once, all of it, as before.
                apply(ship, machine.turbulence(record, spec.magnitude()), tick, false);
            }
            case DRAG -> {
                apply(ship, machine.drag(record, spec.magnitude(), clock), tick, false);
                sources.crewMessage().accept(key, String.format(Locale.ROOT, "The lane is dragging at the field."
                        + " The rest of the transit will take %d%% longer.", spec.magnitude()));
            }
            case INTERDICTION -> {
                sources.crewMessage().accept(key, "Interdiction! Something has pulled us out of warp.");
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
                sources.crewMessage().accept(key, raised ? "Sensors map the lane as we pass: our charts are"
                        + " updated." : "Sensors sweep the lane; our charts already hold what they see.");
            }
        }
        dirty = true;
    }

    // -------------------------------------------------------------------------------------------------- groups

    /** Ships that go to warp together, as one (the owner's order of 2026-12-29). */
    private final WarpGroups groups = new WarpGroups();
    /** ADR-0194: a developer's shortened trips, for looking only; not saved. */
    private final WarpTripScale trips = new WarpTripScale();
    /** What each grouped ship's crew were last told of her group, so leaving it is told once. */
    private final Map<ShipKey, Warp.Group> groupTold = new HashMap<>();
    /** How often a group is looked at for a change to tell its crews, ticks. */
    private static final int GROUP_TELL_TICKS = 10;
    /** How often a group that has not changed is told again, for a crew member who came aboard since, ticks. */
    static final int GROUP_REFRESH_TICKS = 40;
    /** How long a ship of a group waits past her own spin-up for her leader to snap before she goes alone, ticks. */
    private static final int GROUP_WAIT_TICKS = 100;

    /** She engaged: she goes with the ships she engaged beside, or leads a group of her own. */
    private void joinGroup(ShipHandle ship, WarpRecord record, ShipFrame frame) {
        if (record.leg().isEmpty()) {
            return;
        }
        ShipKey key = ship.ship();
        double[] size = sizeOf(ship);
        armedBeside.left(key);
        WarpGroups.Group group = groups.engaged(key, record.leg().get().lane().toString(), record.way(),
                frame.worldAnchor(), size[0], size[1], clock, other -> apart(key, other));
        LOGGER.info("WARP-GROUP ship={} request={} place={} of {} leader={} unit={}m", key, record.request(),
                group.place(key), group.members().size(), group.leader(), Math.round(group.unit()));
        WarpJournal journal = journalOf(key);
        if (group.place(key) == 0 && journal.stage() == WarpJournal.Stage.NONE && journal.slot() >= 0
                && slotHeldByOthers(key, journal.slot(), journals, other -> groups.of(other)
                        .filter(theirs -> theirs != group).isPresent())) {
            // Foreseen at ARM in another's slot, she leads a group of her own: a slot of her own, never theirs.
            int slot = freeSlot();
            if (slot >= 0) {
                journals.put(key, new WarpJournal(key, journal.request(), WarpJournal.Stage.NONE, slot,
                        Optional.empty(), journal.moveGeneration()));
                prepare(key, "corridor", slotPoint(slot));
                dirty = true;
                LOGGER.info("WARP-GROUP ship={} leads her own group: slot {} for her, not {}", key, slot,
                        journal.slot());
            }
        }
        // Placed once all of this tick's ships have engaged: every one who joins widens the places, and placing her
        // at each re-made every place in between (seen live, 2026-12-29: a place made, given back and made again).
        toPlace.add(group);
    }

    /** Groups an engage changed this tick, placed once at its end. */
    private final Set<WarpGroups.Group> toPlace = new java.util.LinkedHashSet<>();

    /** Places every group an engage changed: before a corridor move is asked for, and at the end of each tick. */
    private void placeGroups() {
        for (WarpGroups.Group group : List.copyOf(toPlace)) {
            toPlace.remove(group);
            if (!group.members().isEmpty()) {
                placeGroup(group);
            }
        }
    }

    /**
     * @return her block extent along her own axes, as she lies in the corridor (her bow, model +z, down the lane):
     *     breadth, height and length, metres, as {@link ChaseBerths} takes a ship
     */
    private double[] dimsOf(ShipHandle ship) {
        Optional<BlockRegion> extent = ships.blocks().extentOf(ship).value();
        return new double[] {extent.map(e -> e.max().x() - e.min().x() + 1.0).orElse(16.0),
            extent.map(e -> e.max().y() - e.min().y() + 1.0).orElse(16.0),
            extent.map(e -> e.max().z() - e.min().z() + 1.0).orElse(16.0)};
    }

    /** @return her length as the Movie measures it and half her bounding box's diagonal, metres */
    private double[] sizeOf(ShipHandle ship) {
        Optional<BlockRegion> extent = ships.blocks().extentOf(ship).value();
        double dx = extent.map(e -> e.max().x() - e.min().x() + 1.0).orElse(16.0);
        double dy = extent.map(e -> e.max().y() - e.min().y() + 1.0).orElse(16.0);
        double dz = extent.map(e -> e.max().z() - e.min().z() + 1.0).orElse(16.0);
        // The Movie's length: her longest way across, breadth and height counted larger, along whichever axis is hers.
        double length = Math.max(Math.max(dx, dz), Math.max(Math.min(dx, dz) * 1.3, dy * 1.7));
        return new double[] {length, 0.5 * Math.sqrt(dx * dx + dy * dy + dz * dz)};
    }

    /**
     * Ships armed side by side on one lane, foreseen as the group they will be when they engage, by the same rules
     * ({@link WarpGroups}): each one's place in the first one's slot is made from ARM.
     */
    private final WarpGroups armedBeside = new WarpGroups();

    /** @return the group she is foreseen in as she starts charging; empty without a leg or a pose */
    private Optional<WarpGroups.Group> foresee(ShipHandle ship, WarpRecord record) {
        Optional<ShipFrame> frame = ships.state().frameOf(ship).value();
        if (record.leg().isEmpty() || frame.isEmpty()) {
            return Optional.empty();
        }
        double[] size = sizeOf(ship);
        return Optional.of(armedBeside.engaged(ship.ship(), record.leg().get().lane().toString(), record.way(),
                frame.get().worldAnchor(), size[0], size[1], clock, other -> apart(ship.ship(), other)));
    }

    /** @return whether these two may not go as one group: either chases, or both were restored mid-warp */
    private boolean apart(ShipKey one, ShipKey other) {
        return WarpChaseRules.apart(one, other, this::pursues, restoredMidWarp::contains);
    }

    /** @return the ship she pursues, or is being armed to pursue on this order; empty for none */
    private Optional<ShipKey> pursues(ShipKey ship) {
        if (ship.equals(armingChaser)) {
            return Optional.ofNullable(armingChased);
        }
        return chases.of(ship).map(WarpChases.Pursuit::chased);
    }

    /**
     * Ships restored by a restart in the middle of a warp (armed, charging or in warp), until it is over: a restart
     * forgets every pursuit, so these are kept apart from each other ({@link WarpChaseRules#apart}).
     */
    private final Set<ShipKey> restoredMidWarp = new java.util.HashSet<>();

    /** The chaser a SLIPSTREAM order is arming, and whom for, while it arms: her pursuit is recorded only after. */
    private ShipKey armingChaser;
    private ShipKey armingChased;

    /**
     * Once a tick, after every ship's step: each ship foreseen in another's slot has her place there made, measured
     * once all of that tick's ships have armed, so seven armed on one tick are ticketed once each.
     */
    private void prepareForeseen() {
        for (WarpGroups.Group forming : armedBeside.all()) {
            if (!forming.takeChanged()) {
                continue;
            }
            ShipKey first = forming.leader();
            Optional<WarpLeg> leg = recordOf(first).leg();
            int slot = journalOf(first).slot();
            if (leg.isEmpty() || slot < 0) {
                continue;
            }
            WorldVector forward = direction(first, leg.get()).orElse(new WorldVector(0, 0, 1));
            for (ShipKey member : forming.members()) {
                WarpJournal journal = journalOf(member);
                int place = forming.place(member);
                if (place > 0 && journal.slot() == slot && journal.stage() == WarpJournal.Stage.NONE
                        && groups.of(member).isEmpty()) {
                    prepare(member, "corridor", WarpGroups.at(slotPoint(slot), forward, forming.offset(place, 1)));
                }
            }
        }
    }

    /**
     * @param ship a ship about to lead a group of her own
     * @param slot the slot her journal names
     * @param journals every ship's journal
     * @param inAnotherGroup whether a ship has engaged in a group not hers
     * @return whether another ship uses that slot apart from her group: one already moving through it, or one engaged
     *     in another group; one only charging beside her is not, and goes with her or is moved when she engages
     */
    static boolean slotHeldByOthers(ShipKey ship, int slot, Map<ShipKey, WarpJournal> journals,
            java.util.function.Predicate<ShipKey> inAnotherGroup) {
        for (WarpJournal other : journals.values()) {
            if (!other.ship().equals(ship) && other.slot() == slot
                    && (other.stage() != WarpJournal.Stage.NONE || inAnotherGroup.test(other.ship()))) {
                return true;
            }
        }
        return false;
    }

    /**
     * Every ship of a group in her place: her corridor place in the leader's slot, ticketed there (chunks two ships
     * stand in are ticketed once), and her place at the far end.
     */
    private void placeGroup(WarpGroups.Group group) {
        ShipKey leader = group.leader();
        Optional<WarpLeg> leg = recordOf(leader).leg();
        int slot = journalOf(leader).slot();
        if (group.place(leader) != 0 || leg.isEmpty() || slot < 0) {
            return;
        }
        WorldVector forward = direction(leader, leg.get()).orElse(new WorldVector(0, 0, 1));
        for (ShipKey member : group.members()) {
            int place = group.place(member);
            WorldPoint out = WarpGroups.at(new WorldPoint(0, 0, 0), forward,
                    group.offset(place, WarpGroups.ARRIVAL_SPREAD));
            arrivalPlaces.inGroup(member, leg.get().lane().toString(), new WorldVector(out.x(), out.y(), out.z()));
            WarpJournal journal = journalOf(member);
            if (place == 0 || journal.stage() != WarpJournal.Stage.NONE) {
                continue;
            }
            if (journal.slot() != slot) {
                journals.put(member, new WarpJournal(member, journal.request(), WarpJournal.Stage.NONE, slot,
                        Optional.empty(), journal.moveGeneration()));
                dirty = true;
            }
            // A different centre is a different destination: her own slot's tickets are given back.
            prepare(member, "corridor", WarpGroups.at(slotPoint(slot), forward, group.offset(place, 1)));
        }
    }

    /** @return where she snaps to in the corridor: her slot, or her place in her group's */
    private WorldPoint groupPlace(ShipKey ship, int slot, WarpLeg leg) {
        Optional<WarpGroups.Group> group = groups.of(ship);
        if (group.isEmpty() || group.get().place(ship) <= 0) {
            return slotPoint(slot);
        }
        WorldVector forward = direction(ship, leg).orElse(new WorldVector(0, 0, 1));
        return WarpGroups.at(slotPoint(slot), forward, group.get().offset(group.get().place(ship), 1));
    }

    /**
     * @return whether her spin-up done, she snaps now: the leader at once, every other ship on her beat after the
     *     leader's real snap (the tick she has gone, not the tick her move was asked for), or without her once she has
     *     waited {@link #groupWaitLimit} for a leader who has not gone
     */
    private boolean onHerBeat(ShipKey ship, WarpRecord record) {
        Optional<WarpGroups.Group> group = groups.of(ship);
        if (group.isEmpty()) {
            return true;
        }
        long ready = record.sinceTick() + machine.tuning().spinUpTicks(record.way());
        ShipKey leader = group.get().leader();
        boolean leaderMoving = !leader.equals(ship) && (pendingMoves.containsKey(leader)
                || settling.containsKey(leader));
        WarpGroups.Go go = group.get().go(ship, clock, clock - ready, groupWaitLimit(leaderMoving));
        if (go == WarpGroups.Go.WAIT) {
            return false;
        }
        if (go == WarpGroups.Go.WITHOUT_LEADER) {
            // Still in her place in the group's slot, so she never snaps to where the leader is to go.
            LOGGER.warn("WARP-GROUP ship={} waited {} ticks for her leader {} to go; she goes without her", ship,
                    clock - ready, leader);
        }
        // One who goes before the leader has gone sets the beat the rest keep; the leader's own is set when she goes.
        group.get().goes(ship, clock);
        return true;
    }

    /**
     * @param leaderMoving whether the leader's move into the corridor is asked for, waiting for her chunks or settling
     * @return how long one of her group waits for a leader who has not gone: while the leader's move is under way, as
     *     long as it can take ({@link #CHUNK_WAIT_TICKS} for her chunks, then as long as they take) and the usual wait
     *     beyond it, so nobody goes before her; otherwise the usual wait, so a held leader holds nobody for ever
     */
    static long groupWaitLimit(boolean leaderMoving) {
        return leaderMoving ? GROUP_WAIT_TICKS + CHUNK_WAIT_TICKS : GROUP_WAIT_TICKS;
    }

    /** The leader sets the group's end; every other ship is timed to drop out on her beat after it. */
    private void keepGroupTime(ShipHandle ship, TickStamp tick) {
        ShipKey key = ship.ship();
        Optional<WarpGroups.Group> group = groups.of(key);
        WarpRecord record = recordOf(key);
        if (group.isEmpty() || record.state() != State.TRANSIT) {
            return;
        }
        if (group.get().place(key) == 0) {
            group.get().ends(record.transitStartTick() + Math.max(1, record.transitTicks()));
            group.get().timing(record);
            return;
        }
        java.util.OptionalLong end = group.get().endFor(key);
        if (end.isPresent()) {
            apply(ship, machine.retime(record, end.getAsLong(), clock), tick, false);
        }
    }

    /** She leaves her group (her warp ended, or she went alone); the others keep their places. */
    private void leaveGroup(ShipKey ship) {
        if (groups.of(ship).isPresent()) {
            LOGGER.info("WARP-GROUP ship={} leaves her group", ship);
            groups.left(ship);
        }
    }

    /** Tells each grouped ship's crew her group, and a crew whose ship has left hers that she goes alone. */
    private void tellGroups() {
        // Told at once when one of a group has gone, so a crew still to go reads her mates' real beats before her own
        // transit is told; otherwise every GROUP_TELL_TICKS.
        boolean news = false;
        for (WarpGroups.Group group : groups.all()) {
            news |= group.takeChanged();
        }
        if ((clock % GROUP_TELL_TICKS != 0 && !news) || (groupTold.isEmpty() && records.isEmpty())) {
            return;
        }
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        Set<ShipKey> grouped = new java.util.HashSet<>();
        for (ShipKey ship : records.keySet()) {
            Optional<WarpGroups.Group> group = groups.of(ship);
            Optional<Long> engineId = ships.engineIdFor(ship);
            if (group.isEmpty() || group.get().members().size() < 2 || engineId.isEmpty()) {
                continue;
            }
            List<Warp.Mate> mates = new ArrayList<>();
            for (ShipKey member : group.get().members()) {
                int place = group.get().place(member);
                int side = group.get().side(member).map(Enum::ordinal).orElse(Warp.Mate.FORMATION);
                ships.engineIdFor(member).ifPresent(id -> mates.add(new Warp.Mate(id, place,
                        group.get().beatTicks(member) / 20.0, side)));
            }
            grouped.add(ship);
            Warp.Group told = new Warp.Group(engineId.get(), mates);
            Warp.Group was = groupTold.put(ship, told);
            if (retellGroup(was, told, clock)) {
                crewOf(ship, players).forEach(player -> WarpPackets.send(player, told));
            }
        }
        for (java.util.Iterator<Map.Entry<ShipKey, Warp.Group>> it = groupTold.entrySet().iterator(); it.hasNext();) {
            Map.Entry<ShipKey, Warp.Group> was = it.next();
            if (!grouped.contains(was.getKey())) {
                Warp.Group alone = new Warp.Group(was.getValue().ship(), List.of());
                crewOf(was.getKey(), players).forEach(player -> WarpPackets.send(player, alone));
                it.remove();
            }
        }
    }

    /**
     * Whether a grouped ship's crews are sent her group now: when it changed, and otherwise every
     * {@value #GROUP_REFRESH_TICKS} ticks for whoever came aboard since. Re-sending it unchanged every 10 ticks was
     * a client log line twice a second for each crew member (the 2026-12-29 chase).
     *
     * @param was what her crews were last told, or null
     * @param now her group now
     * @param clock the warp clock, ticks
     * @return whether it is sent
     */
    static boolean retellGroup(Warp.Group was, Warp.Group now, long clock) {
        return was == null || !was.equals(now) || clock % GROUP_REFRESH_TICKS == 0;
    }

    // ------------------------------------------------------------------------------------------- ADR-0187 chase

    /** The slipstream chases in hand. */
    private final WarpChases chases = new WarpChases();
    /** ADR-0187 D20: chasers holding station beside the ship they chase, and ships chased whose arrival waits. */
    private final ChasePacer pacer = new ChasePacer();
    /** Chasers who came level with her since the last solve: their catch is a fact, solved on the next tick. */
    private final Set<ShipKey> levelled = new java.util.LinkedHashSet<>();
    /** ADR-0187: each break-in as far as it has been told, for the far hulls the ships' crews are shown. */
    private final WarpBreakIns breakIns = new WarpBreakIns();
    /** Guests recovered in their host's slot, to be taken back into his group once both are known. */
    private final Set<ShipKey> reboarding = new java.util.LinkedHashSet<>();
    /** The master plan's section 9: when each guest's break-in began to lead her, server ticks. */
    private final Map<ShipKey, Long> joinedAt = new HashMap<>();
    /** Guests let go to fly inside their host's bubble. */
    private final Set<ShipKey> flying = new java.util.HashSet<>();
    /** A keep-out push staged for a flying guest's actuator frame, world newton seconds, and when it was. */
    private record Push(WorldVector impulse, long at) {
    }

    private final Map<ShipKey, Push> keepOut = new HashMap<>();
    /** The physics observation each flying guest's keep-out was last judged from. */
    private final Map<ShipKey, Long> keepOutJudged = new HashMap<>();
    /** When each crew was last told a held domain's words: "ship/domain" to tick, at most 256. */
    private final Map<String, Long> heldTold = new HashMap<>();
    /** Each hull's occupied blocks as counted for a shared bubble, once a warp. */
    private final WarpChaseRules.BlockCounts chaseBlocks = new WarpChaseRules.BlockCounts();
    /** The most blocks the hulls of one shared bubble hold together: six of 4,096, so no capital hull shares one. */
    public static final int CHASE_MAX_BLOCKS = 6 * 4_096;

    /**
     * ADR-0187: SLIPSTREAM, from the station pipeline. The handle names a field or a wake in her crew's own scanner
     * picture; the ship it is (never told to them) is pursued, and the break-in is decided on both ships' true runs.
     * A ship at rest is first armed for the end of that lane by the ordinary ARM, as INTERCEPT arms her.
     *
     * @param ship the ship's incarnation
     * @param handle the field's or wake's handle
     * @param side the side she breaks in on
     * @param actor who asked
     * @param tick the tick
     * @return why it was refused, or {@link Refusal#NONE}
     */
    @Override
    public Refusal slipstream(ShipHandle ship, int handle, dev.voidcraft.domain.warp.BubbleSlots.Side side,
            WarpMachine.Actor actor, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(side, "side");
        Refusal refusal = orderChase(ship, handle, side, actor, tick);
        LOGGER.info("WARP-SLIPSTREAM ship={} handle={} side={} actor={} answer={}{}", ship.ship(), handle, side, actor,
                refusal, words(refusal));
        lastAnswers.put(ship.ship(), new Answer(refusal, tick.tick()));
        return refusal;
    }

    /**
     * ADR-0187: her crew call off the chase before the break-in.
     *
     * @param ship the ship's incarnation
     * @param actor who asked
     * @param tick the tick
     * @return why it was refused, or {@link Refusal#NONE}
     */
    @Override
    public Refusal cancelSlipstream(ShipHandle ship, WarpMachine.Actor actor, TickStamp tick) {
        Optional<WarpChases.Pursuit> pursuit = chases.of(ship.ship());
        Refusal refusal;
        if (pursuit.isEmpty()) {
            refusal = Refusal.NOTHING_TO_ABORT;
        } else if (pursuit.get().join() == Warp.ChaseJoin.IN_BUBBLE || joining(ship.ship())) {
            // In, or going in: she leaves the bubble by aborting her warp, as any ship of it does.
            refusal = Refusal.TOO_LATE;
        } else {
            chases.cancel(ship.ship());
            tellChaseEndings();
            refusal = Refusal.NONE;
        }
        LOGGER.info("WARP-SLIPSTREAM ship={} cancel actor={} answer={}{}", ship.ship(), actor, refusal,
                words(refusal));
        lastAnswers.put(ship.ship(), new Answer(refusal, tick.tick()));
        return refusal;
    }

    private Refusal orderChase(ShipHandle ship, int handle, dev.voidcraft.domain.warp.BubbleSlots.Side side,
            WarpMachine.Actor actor, TickStamp tick) {
        boolean enabled = config.enabled() && config.chase();
        Optional<WarpScanService.Read> field = enabled ? scans.resolve(ship.ship(), handle) : Optional.empty();
        Optional<WarpWakes.Wake> wake = !enabled || field.isPresent() ? Optional.empty()
                : scans.resolveWake(ship.ship(), handle).filter(w -> w.end() == WarpWakes.End.DEPARTED);
        Optional<ShipKey> chased = field.map(WarpScanService.Read::ship).or(() -> wake.map(WarpWakes.Wake::ship));
        WarpRecord mine = recordOf(ship.ship());
        WarpChaseRules.Order order = WarpChaseRules.order(new WarpChaseRules.OrderFacts(enabled,
                recovering.containsKey(ship.ship()), ship.ship(), chased,
                chased.map(c -> recordOf(c).state().busy()).orElse(false), field.isPresent(),
                field.map(f -> f.reading().lane().isPresent()).orElse(false), mine.bubble().isPresent(),
                joining(ship.ship()), mine.state()));
        if (order.refusal() != Refusal.NONE) {
            return order.refusal();
        }
        // Armed as the chaser she is about to be, so that she is not foreseen in her quarry's group at ARM.
        armingChaser = ship.ship();
        armingChased = chased.orElseThrow();
        Refusal armed;
        try {
            armed = switch (order.arm()) {
                case INTERCEPT -> intercept(ship, handle, actor, tick);
                case LANE_END -> armFor(ship, wake.orElseThrow().leg().to(), actor, tick);
                case NONE -> Refusal.NONE;
            };
        } finally {
            armingChaser = null;
            armingChased = null;
        }
        if (armed != Refusal.NONE) {
            return armed;
        }
        chases.pursue(ship.ship(), chased.orElseThrow(), handle, side, clock);
        // A chaser goes in no group (WarpChaseRules.apart): a formation leader who orders SLIPSTREAM leaves hers now,
        // as she would at her tear, and her guests ride on with the next of it; one foreseen beside others at ARM
        // leaves that too.
        armedBeside.left(ship.ship());
        Optional<WarpGroups.Group> formation = groups.of(ship.ship());
        if (formation.isPresent()) {
            LOGGER.info("WARP-GROUP ship={} leaves her group: she chases {}", ship.ship(), chased.orElseThrow());
            groups.left(ship.ship());
            rehost(ship.ship(), formation.get());
        }
        // A pursuit she had is replaced: a warning it gave the crew it chased is called off.
        tellChaseEndings();
        return Refusal.NONE;
    }

    /** @return whether her move into a bubble is journalled and held for its tear, or under way */
    private boolean joining(ShipKey ship) {
        PendingMove pending = pendingMoves.get(ship);
        Settling moving = settling.get(ship);
        return (pending != null && pending.join().isPresent()) || (moving != null && moving.join.isPresent());
    }

    /** A route to the end of a lane, confirmed from her own charts, and her ordinary ARM for it. */
    private Refusal armFor(ShipHandle ship, CelestialKey to, WarpMachine.Actor actor, TickStamp tick) {
        Optional<NavigationService> nav = sources.navigation().get();
        if (nav.isEmpty()) {
            return Refusal.UNAVAILABLE;
        }
        Optional<RoutePlanBook.Confirmed> before = nav.get().plans().of(ship.ship());
        dev.voidcraft.domain.navigation.RoutePlanner.Result planned = nav.get().plan(ship.ship(), to,
                dev.voidcraft.model.navigation.RoutePreference.FASTEST);
        if (planned.plan().isEmpty() || !nav.get().plans().confirm(planned.plan().get(), nav.get().tick(),
                nav.get().knowledge().revision(ship.ship()))) {
            return Refusal.NO_INTERCEPT_ROUTE;
        }
        Refusal armed = command(ship, Intent.ARM, actor, tick);
        if (armed != Refusal.NONE) {
            putBackRoute(nav.get().plans(), ship.ship(), before);
        }
        return armed;
    }

    /** @return the bubble a ship flies in: her group's leader, or herself */
    private ShipKey hostOf(ShipKey ship) {
        return groups.of(ship).map(WarpGroups.Group::leader).orElse(ship);
    }

    /** @return the tick a ship in transit arrives, or null when she is not in transit */
    private Long arrivalTickOf(ShipKey ship) {
        WarpRecord record = recordOf(ship);
        return record.state() == State.TRANSIT ? record.transitStartTick() + Math.max(1, record.transitTicks())
                : null;
    }

    /** @return her run on her lane: where she was on its start tick and how fast she goes; empty out of transit */
    static Optional<dev.voidcraft.domain.warp.SlipstreamSolve.Run> runOf(WarpRecord record) {
        if (record.state() != State.TRANSIT || record.leg().isEmpty()) {
            return Optional.empty();
        }
        int start = record.leg().get().startPermille();
        double rate = (1000.0 - start) / Math.max(1, record.transitTicks());
        return rate > 0 ? Optional.of(new dev.voidcraft.domain.warp.SlipstreamSolve.Run(record.transitStartTick(),
                start, rate)) : Optional.empty();
    }

    /** @return the factor she flies at, her group's when it is slower */
    private int flownFactor(ShipKey ship, WarpRecord record) {
        WarpFacts facts = lastFacts.get(ship);
        int own = facts != null ? WarpMachine.effectiveFactor(record, facts)
                : record.factor() == 0 ? dev.voidcraft.model.warp.WarpFactors.MAX : record.factor();
        int flown = groups.of(ship).map(g -> g.flownAt(ship, own)).orElse(own);
        return Math.max(dev.voidcraft.model.warp.WarpFactors.MIN, Math.min(dev.voidcraft.model.warp.WarpFactors.MAX,
                flown));
    }

    /**
     * Once a tick, after recovery: guests recovered in their host's slot are taken back into his group; every
     * {@link dev.voidcraft.domain.warp.SlipstreamSolve#RESOLVE_TICKS} each pursuit is solved from both ships' true
     * runs; break-ins are told {@link WarpChases#NOTICE_TICKS} ahead and made on their tick.
     */
    private void chase() {
        tellChaseEndings();
        reboard();
        endRides();
        flyGuests();
        boolean every = clock % dev.voidcraft.domain.warp.SlipstreamSolve.RESOLVE_TICKS == 0;
        if (every || !levelled.isEmpty()) {
            for (WarpChases.Pursuit pursuit : chases.all()) {
                if (pursuit.join() == Warp.ChaseJoin.PURSUING && (every || levelled.contains(pursuit.chaser()))) {
                    solve(pursuit);
                }
            }
            levelled.clear();
            // One outrun is told she got away on the tick it was decided.
            tellChaseEndings();
        }
        WarpChases.Planned planned = chases.plan(chaseLanes, clock);
        for (WarpChases.Tear tear : planned.staged()) {
            LOGGER.info("WARP-CHASE host={} staged tear={} in={} kind={} chasers={}", tear.host(), tear.tick(),
                    tear.tick() - clock, tear.kind(), seatsOf(tear));
        }
        // ADR-0187 as the Movie has it: CLOSING from the moment the catch is solved, 17 s before the tear, to every
        // crew of the tear; told again whenever her own tick moves by more than two ticks.
        for (WarpChases.Tear tear : chases.staged()) {
            tellClosing(tear);
        }
        for (WarpChases.Tear tear : planned.locked()) {
            LOGGER.info("WARP-CHASE host={} tear={} in={} chasers={}", tear.host(), tear.tick(), tear.tick() - clock,
                    seatsOf(tear));
            // ADR-0187 C7: each join is saved and its chunks built now, 100 ticks ahead, and the move is held for her
            // own tick, so the film's q = 0 is the move.
            queueJoins(tear);
        }
        // A tear whose last tick has come is no longer held against the host: the next may be staged.
        chases.due(clock);
    }

    /** ADR-0187 D20: the transits the chase paces, as this tick finds them. */
    private ChasePacer.Transits transits(TickStamp tick) {
        return new ChasePacer.Transits() {
            @Override
            public Optional<dev.voidcraft.domain.warp.SlipstreamSolve.Run> run(ShipKey ship) {
                return runOf(recordOf(ship));
            }

            @Override
            public ShipKey hostOf(ShipKey chased) {
                return WarpRuntime.this.hostOf(chased);
            }

            @Override
            public boolean sameLane(ShipKey one, ShipKey other) {
                Optional<WarpLeg> a = recordOf(one).leg();
                Optional<WarpLeg> b = recordOf(other).leg();
                return a.isPresent() && b.isPresent() && a.get().lane().equals(b.get().lane())
                        && a.get().from().equals(b.get().from());
            }

            @Override
            public boolean inBubble(ShipKey ship) {
                return recordOf(ship).bubble().isPresent();
            }

            @Override
            public void keep(ShipKey ship, int permille, long end) {
                ships.directory().resolve(ship).value().ifPresent(h -> apply(h, machine.keep(recordOf(ship),
                        permille, end, clock), tick, false));
            }

            @Override
            public void retime(ShipKey ship, long end) {
                ships.directory().resolve(ship).value().ifPresent(h -> apply(h, machine.retime(recordOf(ship), end,
                        clock), tick, false));
            }

            @Override
            public void log(String line) {
                LOGGER.info(line);
            }
        };
    }

    /** @return a tear's chasers with their seats and ticks, for the server log */
    private static String seatsOf(WarpChases.Tear tear) {
        StringBuilder out = new StringBuilder("[");
        for (ShipKey chaser : tear.chasers()) {
            WarpChases.Seat seat = tear.seat(chaser);
            out.append(out.length() > 1 ? ", " : "").append(chaser).append(" berth=").append(seat.berth())
                    .append(" order=").append(seat.order()).append(" together=").append(seat.together())
                    .append(" longest=").append(seat.longest()).append(" at=").append(tear.tickOf(chaser));
        }
        return out.append(']').toString();
    }

    /** What the chase book asks of the lanes. */
    private final WarpChases.Lanes chaseLanes = new WarpChases.Lanes() {
        @Override
        public ShipKey hostOf(ShipKey chased) {
            return WarpRuntime.this.hostOf(chased);
        }

        @Override
        public Long arrivalOf(ShipKey host) {
            return arrivalTickOf(host);
        }

        @Override
        public boolean underWay(ShipKey chaser) {
            State state = recordOf(chaser).state();
            return state == State.ENGAGING || state == State.TRANSIT;
        }

        @Override
        public Warp.Kind kindOf(ShipKey host) {
            return recordOf(host).way();
        }

        @Override
        public int onSide(ShipKey host, dev.voidcraft.domain.warp.BubbleSlots.Side side) {
            int there = (int) groups.of(host).map(WarpGroups.Group::guests).orElse(List.of()).stream()
                    .filter(p -> p.side() == side).count();
            return there + (int) joiningPlaces(host).stream().filter(p -> p.side() == side).count();
        }

        @Override
        public double lengthOf(ShipKey ship) {
            return ships.directory().resolve(ship).value().map(h -> ChaseBerths.length(dimsOf(h))).orElse(16.0);
        }
    };

    /**
     * At the tear: whether the join held for it can still be made. When her host has left the warp she caught, or she
     * has left her own, nothing has been moved: her journal goes back to her own slot and the chase ends, said so.
     */
    private boolean stillJoinable(PendingMove move) {
        WarpRecord.Bubble bubble = move.join().orElseThrow();
        WarpRecord his = recordOf(bubble.host());
        WarpRecord mine = recordOf(move.ship());
        Optional<Refusal> why = WarpChaseRules.whyNotJoinable(his, bubble, mine,
                recovering.containsKey(bubble.host()));
        if (why.isEmpty()) {
            return true;
        }
        WarpJournal intent = journalOf(move.ship());
        pendingMoves.remove(move.ship());
        moveWaits.forget(move.ship());
        release(move.ship(), "join");
        if (intent.stage() == WarpJournal.Stage.JOIN_INTENT) {
            journals.put(move.ship(), dev.voidcraft.domain.warp.SlipstreamJoin.stayed(intent,
                    slotPoint(intent.slot())));
            dirty = true;
        }
        LOGGER.info("WARP-JOIN ship={} host={} called off at the tear: host {} request {}, hers {}: {}", move.ship(),
                bubble.host(), his.state(), his.request(), mine.state(), why.get());
        failChase(move.ship(), why.get());
        return false;
    }

    /**
     * ADR-0187 C7: one stage of a break-in, told to the chaser's crew, to the crew of the bubble she breaks into, and
     * to the crew of every other ship already in it ({@link Warp.BreachRole#MATE}, a weaker shake). The shake is the
     * strain before the tear and the tear's one knock, a strength and a length only.
     */
    private void tellBreach(ShipKey chaser, ShipKey host, dev.voidcraft.domain.warp.BubbleSlots.Side side,
            Warp.BreachStage stage, int tearInTicks) {
        Optional<Warp.Breach> whole = cueOf(chaser, host, side, stage, tearInTicks);
        if (whole.isEmpty()) {
            return;
        }
        Map<Warp.BreachRole, List<ShipKey>> crews = tearCrews(chaser, host);
        sendBreach(chaser, whole.get(), crews, server.getPlayerList().getPlayers());
        for (List<ShipKey> told : crews.values()) {
            for (ShipKey crew : told) {
                chases.toldTo(chaser, crew, clock + Math.max(0, tearInTicks));
            }
        }
        breakIns.told(chaser, host, stage, clock, recordOf(chaser).request(), recordOf(host).request());
        // Red through the host's own alert book, as every alert is raised, at the tear and not before; it lapses by
        // itself after the film. Never aboard her, and not for a host whose crew her stealth hides her from, all of
        // them: the alarm would give her away.
        for (ShipKey ship : WarpChaseRules.alarmed(stage, chaser, host, hiddenFrom.test(chaser, NOBODY_ABOARD))) {
            sources.alarm().accept(ship, dev.voidcraft.model.alert.ShipAlertKind.SLIPSTREAM_BREACH);
        }
        LOGGER.info("WARP-BREACH stage={} chaser={} host={} side={} in={} berth={} order={} together={} tick={}",
                stage, chaser, host, side, Math.max(0, tearInTicks), whole.get().berth(), whole.get().order(),
                whole.get().together(), clock);
    }

    /**
     * One stage of her break-in as the host's crew are told it, with the staging her tear gave her (the Movie's
     * berth, her turn, how many come and the longest of them), the same in every stage; a chaser of no tear comes
     * alone at her side's first berth.
     */
    private Optional<Warp.Breach> cueOf(ShipKey chaser, ShipKey host, dev.voidcraft.domain.warp.BubbleSlots.Side side,
            Warp.BreachStage stage, int tearInTicks) {
        Optional<Long> hostId = ships.engineIdFor(host);
        Optional<Long> guestId = ships.engineIdFor(chaser);
        if (hostId.isEmpty() || guestId.isEmpty()) {
            return Optional.empty();
        }
        int in = Math.max(0, Math.min(0xFFFF, tearInTicks));
        Warp.Breach whole = switch (stage) {
            case TEAR -> Warp.Breach.tear(Warp.BreachRole.HOST, hostId.get(), guestId.get(), side.ordinal());
            case BREAKING_IN -> new Warp.Breach(stage, Warp.BreachRole.HOST, hostId.get(), guestId.get(),
                    side.ordinal(), in, Warp.Breach.STRAIN_PERMILLE, Math.min(in, Warp.Breach.MAX_SHAKE_TICKS));
            case CLOSING -> new Warp.Breach(stage, Warp.BreachRole.HOST, hostId.get(), guestId.get(), side.ordinal(),
                    in, 0, 0);
            default -> new Warp.Breach(stage, Warp.BreachRole.HOST, hostId.get(), guestId.get(), side.ordinal(), 0,
                    0, 0);
        };
        Optional<WarpChases.Seat> seat = chases.tearOf(chaser).map(t -> t.seat(chaser));
        return Optional.of(seat.map(s -> whole.staged(s.berth(), s.order(), s.together(), s.longest()))
                .orElse(whole));
    }

    /**
     * ADR-0187 as the owner ordered it: whose crews are told of one chaser of a tear. Every chaser of it, as the
     * CHASER (each crew told of all of them, each with her own cue), the host, and every other ship already in his
     * bubble.
     */
    private Map<Warp.BreachRole, List<ShipKey>> tearCrews(ShipKey chaser, ShipKey host) {
        List<ShipKey> fellows = new ArrayList<>(List.of(chaser));
        chases.tearOf(chaser).ifPresent(tear -> tear.chasers().stream().filter(c -> !c.equals(chaser))
                .filter(c -> chases.of(c).filter(p -> p.join() != Warp.ChaseJoin.FAILED).isPresent())
                .forEach(fellows::add));
        return WarpChaseRules.breachCrews(fellows, host,
                groups.of(host).map(WarpGroups.Group::members).orElse(List.of()));
    }

    /**
     * ADR-0187: who else feels a break-in: every ship of the host's group but the host and the chaser, the formation
     * mates and the earlier guests already in his bubble.
     *
     * @param members the host's group, in place order; empty when he flies alone
     * @param host the host
     * @param chaser the ship breaking in
     * @return the mates, in place order
     */
    /**
     * ADR-0187 with ADR-0148 D5: whether one player is told a stage of a break-in. A cue says where the chaser comes
     * through, so it is withheld from those her stealth hides her from, as the rest of her warp's events are; her own
     * crew are aboard her and always told.
     *
     * @param role whose crew the player is of
     * @param chaserHiddenFromThem whether the chaser's stealth hides her from them now
     * @return whether they are told
     */
    static boolean breachToldTo(Warp.BreachRole role, boolean chaserHiddenFromThem) {
        return role == Warp.BreachRole.CHASER || !chaserHiddenFromThem;
    }

    /**
     * Sends one cue to the crews of each role, each as told to that role; a cue says where she comes through, so it
     * is withheld from those her stealth hides her from, as her warp's other events are (ADR-0148 D5). She cannot be
     * cloaked in warp (ADR-0171); camouflage can be up.
     */
    private void sendBreach(ShipKey chaser, Warp.Breach whole, Map<Warp.BreachRole, List<ShipKey>> crews,
            List<ServerPlayer> players) {
        for (Map.Entry<Warp.BreachRole, List<ShipKey>> each : crews.entrySet()) {
            Warp.BreachRole role = each.getKey();
            Warp.Breach cue = whole.toldTo(role);
            for (ShipKey crew : each.getValue()) {
                crewOf(crew, players).stream().filter(player -> breachToldTo(role,
                        hiddenFrom.test(chaser, player.getUUID()))).forEach(player -> WarpPackets.send(player, cue));
            }
        }
    }

    /**
     * ADR-0187 C7: every pursuit that ended owing the crews it told something is told how it came out, as
     * {@link Warp.BreachStage#FAILED}: a break-in told and never made, to everyone it was told to; a warning that she
     * was closing, to the chased crew, when she never broke in. Called wherever a pursuit can end and once a tick, so
     * none is owed past the tick it ended on.
     */
    private void tellChaseEndings() {
        for (WarpChases.Ended ended : chases.ended()) {
            WarpChases.Pursuit p = ended.pursuit();
            ShipKey host = ended.tear().map(WarpChases.Tear::host).orElse(hostOf(p.chased()));
            Warp.BreachStage stage = ended.tell() == WarpChases.Tell.GOT_AWAY ? Warp.BreachStage.GOT_AWAY
                    : Warp.BreachStage.FAILED;
            Optional<Long> hostId = ships.engineIdFor(host);
            Optional<Long> guestId = ships.engineIdFor(p.chaser());
            if (hostId.isPresent() && guestId.isPresent()) {
                Warp.Breach whole = new Warp.Breach(stage, Warp.BreachRole.HOST, hostId.get(), guestId.get(),
                        p.side().ordinal(), 0, 0, 0);
                Optional<WarpChases.Seat> seat = ended.tear().map(t -> t.seat(p.chaser()));
                sendBreach(p.chaser(), seat.map(s -> whole.staged(s.berth(), s.order(), s.together(),
                        s.longest())).orElse(whole), WarpChaseRules.endingCrews(ended, host),
                        server.getPlayerList().getPlayers());
            }
            // Her far hull is shown while her going is pictured, and then no more; a failure lets it go now.
            breakIns.told(p.chaser(), host, stage, clock, recordOf(p.chaser()).request(), recordOf(host).request());
            LOGGER.info("WARP-BREACH stage={} chaser={} chased={} host={}: {} to {}", stage, p.chaser(), p.chased(),
                    host, ended.tell(), ended.toldTo());
        }
    }

    /**
     * ADR-0187 with ADR-0182: the far hulls each player is shown for the break-ins still open, besides what plain
     * sight shows them ({@link dev.voidcraft.domain.farhull.FarHullSight#shownInBreach}).
     *
     * @param open the break-ins still open, by engine id
     * @param crews the players aboard a ship, by her engine id
     * @param now this tick
     * @return the ships each player is shown; nobody else is in it
     */
    static Map<UUID, Set<Long>> breachShown(List<dev.voidcraft.domain.farhull.FarHullSight.BreakIn> open,
            java.util.function.LongFunction<List<UUID>> crews, long now) {
        return breachShown(open, crews, (chaser, own) -> true, now);
    }

    /**
     * As {@link #breachShown(List, java.util.function.LongFunction, long)}, but while she only closes a ship's crew
     * are shown her, and she them, only when they were told she closes: the bubble's crews by their own scanner.
     *
     * @param open the break-ins still open, by engine id
     * @param crews the players aboard a ship, by her engine id
     * @param told whether the crew of a ship (the second id) were told of a chaser's chase (the first)
     * @param now this tick
     * @return the ships each player is shown; nobody else is in it
     */
    static Map<UUID, Set<Long>> breachShown(List<dev.voidcraft.domain.farhull.FarHullSight.BreakIn> open,
            java.util.function.LongFunction<List<UUID>> crews, java.util.function.BiPredicate<Long, Long> told,
            long now) {
        Map<UUID, Set<Long>> shown = new HashMap<>();
        for (dev.voidcraft.domain.farhull.FarHullSight.BreakIn breakIn : open) {
            Set<Long> parts = new java.util.LinkedHashSet<>(breakIn.mates());
            parts.add(breakIn.chaser());
            parts.add(breakIn.host());
            if (breakIn.stage() == Warp.BreachStage.CLOSING) {
                // While she only closes, those not told of her are shown nothing of her, nor she them.
                long chaser = breakIn.chaser();
                parts.removeIf(own -> own != chaser && !told.test(chaser, own));
            }
            for (long own : parts) {
                Set<Long> seen = new java.util.HashSet<>(dev.voidcraft.domain.farhull.FarHullSight.shownInBreach(
                        breakIn, own, now));
                seen.retainAll(parts);
                if (seen.isEmpty()) {
                    continue;
                }
                for (UUID player : crews.apply(own)) {
                    shown.computeIfAbsent(player, ignored -> new java.util.HashSet<>()).addAll(seen);
                }
            }
        }
        shown.replaceAll((player, ids) -> Set.copyOf(ids));
        return Map.copyOf(shown);
    }

    /**
     * ADR-0187 with ADR-0182: the far hulls each player aboard a ship of an open break-in is shown from the corridor,
     * by engine id. Their stealth is the far hulls' to apply. Server thread.
     *
     * @return the ships each player is shown, and the ticks to the tear of each; none while no break-in is open
     */
    public dev.voidcraft.domain.farhull.FarHullSight.BreachView breachHulls() {
        if (breakIns.isEmpty()) {
            return dev.voidcraft.domain.farhull.FarHullSight.BreachView.NONE;
        }
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        return breachHulls(breakIns, clock, ship -> {
            WarpRecord record = recordOf(ship);
            return inWarpOf(record.state(), record.request());
        }, ship -> ships.engineIdFor(ship).map(java.util.OptionalLong::of).orElse(java.util.OptionalLong.empty()),
                host -> {
                    List<ShipKey> mates = new ArrayList<>(groups.of(host).map(WarpGroups.Group::members)
                            .orElse(List.of()).stream().filter(member -> !member.equals(host)).toList());
                    // The other chasers of her tear are beside her from her CLOSING on, and shown as his mates are.
                    chases.chasersInto(host).stream().filter(c -> !mates.contains(c)).forEach(mates::add);
                    return mates;
                }, ships::shipKeyForEngine,
                key -> crewOf(key, players).stream().map(ServerPlayer::getUUID).toList(),
                (her, theirs) -> chases.toldAt(her, theirs) != null,
                chaser -> chases.tearOf(chaser).map(tear -> java.util.OptionalLong.of(tear.tickOf(chaser)))
                        .orElse(java.util.OptionalLong.empty()));
    }

    /**
     * ADR-0187: the warp a break-in's ship is in, for {@link WarpBreakIns#open}: her request while she spins up for it
     * or is in transit. A chaser is solved, staged and told CLOSING with the others of her tear while her drive may
     * still be spinning up; taken for one who had left, her break-in was let go on the first look and nothing of it
     * shown before her BREAKING_IN.
     *
     * @param state her drive's state
     * @param request her warp's request
     * @return her request while she is in that warp, else empty: she has left it
     */
    static java.util.OptionalLong inWarpOf(State state, long request) {
        return state == State.ENGAGING || state == State.TRANSIT ? java.util.OptionalLong.of(request)
                : java.util.OptionalLong.empty();
    }

    /**
     * {@link #breachHulls()} over explicit reads of the runtime, so a test can run the same code.
     *
     * @param breakIns the break-ins as told
     * @param now this tick
     * @param transitRequest the request of a ship's warp while she is in it, else empty
     * @param engineId a ship's engine id, empty while the engine does not know her
     * @param mates every other ship already in a host's bubble, the other chasers of a tear among them
     * @param keyOfEngine the ship of an engine id
     * @param crewOf the players aboard a ship
     * @param told whether a ship's crew (the second) were told of a chaser's chase (the first)
     * @param tearTick the tick a chaser tears in on, on this clock, while her tear is known
     * @return the ships each player is shown, by engine id, and the ticks to the soonest tear each is in
     */
    static dev.voidcraft.domain.farhull.FarHullSight.BreachView breachHulls(WarpBreakIns breakIns, long now,
            java.util.function.Function<ShipKey, java.util.OptionalLong> transitRequest,
            java.util.function.Function<ShipKey, java.util.OptionalLong> engineId,
            java.util.function.Function<ShipKey, List<ShipKey>> mates,
            java.util.function.LongFunction<Optional<ShipKey>> keyOfEngine,
            java.util.function.Function<ShipKey, List<UUID>> crewOf,
            java.util.function.BiPredicate<ShipKey, ShipKey> told,
            java.util.function.Function<ShipKey, java.util.OptionalLong> tearTick) {
        List<dev.voidcraft.domain.farhull.FarHullSight.BreakIn> open = breakIns.open(now, transitRequest, engineId,
                mates);
        if (open.isEmpty()) {
            return dev.voidcraft.domain.farhull.FarHullSight.BreachView.NONE;
        }
        Map<Long, ShipKey> byId = new HashMap<>();
        Map<Long, Long> ticksToTear = new HashMap<>();
        for (dev.voidcraft.domain.farhull.FarHullSight.BreakIn breakIn : open) {
            for (long id : breakIn.mates()) {
                keyOfEngine.apply(id).ifPresent(key -> byId.put(id, key));
            }
            keyOfEngine.apply(breakIn.chaser()).ifPresent(key -> byId.put(breakIn.chaser(), key));
            keyOfEngine.apply(breakIn.host()).ifPresent(key -> byId.put(breakIn.host(), key));
            ShipKey chaser = byId.get(breakIn.chaser());
            java.util.OptionalLong tear = chaser == null ? java.util.OptionalLong.empty() : tearTick.apply(chaser);
            if (tear.isPresent()) {
                long in = tear.getAsLong() - now;
                List<Long> parts = new ArrayList<>(breakIn.mates());
                parts.add(breakIn.chaser());
                parts.add(breakIn.host());
                for (long id : parts) {
                    ticksToTear.merge(id, in, Math::min);
                }
            }
        }
        Map<UUID, Set<Long>> shown = breachShown(open, id -> {
            ShipKey key = byId.get(id);
            return key == null ? List.of() : crewOf.apply(key);
        }, (chaser, own) -> {
            ShipKey her = byId.get(chaser);
            ShipKey theirs = byId.get(own);
            return her != null && theirs != null && told.test(her, theirs);
        }, now);
        return new dev.voidcraft.domain.farhull.FarHullSight.BreachView(shown, ticksToTear);
    }

    static List<ShipKey> breachMates(List<ShipKey> members, ShipKey host, ShipKey chaser) {
        List<ShipKey> mates = new ArrayList<>();
        for (ShipKey member : members) {
            if (!member.equals(host) && !member.equals(chaser)) {
                mates.add(member);
            }
        }
        return List.copyOf(mates);
    }

    /**
     * ADR-0187 as the Movie has it: each chaser of a staged tear is told CLOSING, with the ticks to her own tear, to
     * the crews of every chaser of it, and to the host's and his mates' when their own scanner reads; again whenever
     * her tick moves by more than {@link WarpChases#RETELL_TICKS}.
     */
    private void tellClosing(WarpChases.Tear tear) {
        List<ServerPlayer> players = null;
        for (ShipKey chaser : tear.chasers()) {
            Optional<WarpChases.Pursuit> pursuit = chases.of(chaser);
            if (pursuit.isEmpty()) {
                continue;
            }
            long tick = tear.tickOf(chaser);
            Optional<Warp.Breach> whole = cueOf(chaser, tear.host(), pursuit.get().side(), Warp.BreachStage.CLOSING,
                    (int) (tick - clock));
            if (whole.isEmpty()) {
                continue;
            }
            Map<Warp.BreachRole, List<ShipKey>> due = new java.util.EnumMap<>(Warp.BreachRole.class);
            for (Map.Entry<Warp.BreachRole, List<ShipKey>> each : tearCrews(chaser, tear.host()).entrySet()) {
                for (ShipKey crew : each.getValue()) {
                    // The bubble's crews know of her by their own scanner, and only while it reads.
                    boolean reads = each.getKey() == Warp.BreachRole.CHASER || scans.latest(crew).map(p -> p.status()
                            == dev.voidcraft.contract.warp.WarpScanProjection.Status.READING).orElse(false);
                    if (reads && WarpChases.tellAgain(chases.toldAt(chaser, crew), tick)) {
                        due.computeIfAbsent(each.getKey(), ignored -> new ArrayList<>()).add(crew);
                    }
                }
            }
            if (due.isEmpty()) {
                continue;
            }
            if (players == null) {
                players = server.getPlayerList().getPlayers();
            }
            sendBreach(chaser, whole.get(), due, players);
            for (List<ShipKey> told : due.values()) {
                for (ShipKey crew : told) {
                    chases.toldTo(chaser, crew, tick);
                }
            }
            breakIns.told(chaser, tear.host(), Warp.BreachStage.CLOSING, clock, recordOf(chaser).request(),
                    recordOf(tear.host()).request());
            LOGGER.info("WARP-BREACH stage=CLOSING chaser={} host={} in={} berth={} order={} together={} tick={}"
                    + " to={}", chaser, tear.host(), tick - clock, whole.get().berth(), whole.get().order(),
                    whole.get().together(), clock, due);
        }
    }

    /** Solves one pursuit from where both ships really are on the lane, or ends it when it can no longer be made. */
    private void solve(WarpChases.Pursuit pursuit) {
        ShipKey chaser = pursuit.chaser();
        WarpRecord mine = recordOf(chaser);
        ShipKey host = hostOf(pursuit.chased());
        WarpRecord hers = recordOf(host);
        if (!mine.state().busy()) {
            failChase(chaser, Refusal.NOTHING_ARMED);
            return;
        }
        if (!hers.state().busy() || hers.state() == State.DROPPING_OUT || hers.state() == State.ARRIVING) {
            // She is out: one her solves said could not catch her is told so, not that the field is gone.
            failChase(chaser, WarpChaseRules.outrunAtEnd(pursuit).orElse(Refusal.NO_WARP_READING));
            return;
        }
        Optional<dev.voidcraft.domain.warp.SlipstreamSolve.Run> yours = runOf(mine);
        Optional<dev.voidcraft.domain.warp.SlipstreamSolve.Run> her = runOf(hers);
        if (yours.isEmpty() || her.isEmpty()) {
            // One of them is still on her way into the lane: solved once both are in it.
            return;
        }
        WarpLeg myLeg = mine.leg().orElseThrow();
        WarpLeg herLeg = hers.leg().orElseThrow();
        if (!myLeg.lane().equals(herLeg.lane()) || !myLeg.from().equals(herLeg.from())) {
            failChase(chaser, Refusal.NOT_AT_LEG_START);
            return;
        }
        // ADR-0187 D20: by each ship's own drive, whatever the chase has her flying at: one beside her flies at her
        // pace, and one whose arrival waits for a break-in flies slower than hers.
        dev.voidcraft.domain.warp.SlipstreamSolve.Catch answer = dev.voidcraft.domain.warp.SlipstreamSolve.solve(
                pacer.natural(host, her.get(), clock),
                dev.voidcraft.domain.warp.SlipstreamSolve.chaseFactor(flownFactor(host, hers), hers.way()),
                pacer.natural(chaser, yours.get(), clock),
                dev.voidcraft.domain.warp.SlipstreamSolve.chaseFactor(flownFactor(chaser, mine), mine.way()), clock);
        Optional<dev.voidcraft.domain.warp.SlipstreamSolve.Catch> was = pursuit.solved();
        chases.solved(chaser, answer, clock);
        solvedLine(was, answer).ifPresent(line -> LOGGER.info("WARP-CHASE ship={} on={} {}", chaser,
                pursuit.chased(), line));
    }

    /**
     * What the server log says of a pursuit's solve: only when its answer changes, a refusal in her crew's words.
     *
     * @param was the solve before, if any
     * @param now this one
     * @return the line, or empty when the answer is the one it was
     */
    static Optional<String> solvedLine(Optional<dev.voidcraft.domain.warp.SlipstreamSolve.Catch> was,
            dev.voidcraft.domain.warp.SlipstreamSolve.Catch now) {
        if (was.isPresent() && was.get().why() == now.why()) {
            return Optional.empty();
        }
        return Optional.of(now.catchable() ? "solved: catch at " + now.catchTick() + " (" + now.catchPermille()
                + " permille)" : "solved: " + now.why() + words(now.why()));
    }

    /** A refusal's words for the server log, as her crew are told them: empty for {@link Refusal#NONE}. */
    static String words(Refusal refusal) {
        return refusal == Refusal.NONE ? "" : " (" + refusal.text() + (refusal.fix().isEmpty() ? ""
                : "; " + refusal.fix()) + ")";
    }

    /** Her warp ends while her pursuit was outrun: she and her crew are told why, as a failed chase is. */
    private void tellOutrun(ShipKey chaser) {
        chases.of(chaser).flatMap(WarpChaseRules::outrunAtEnd).ifPresent(why -> failChase(chaser, why));
    }

    private void failChase(ShipKey chaser, Refusal why) {
        chases.failed(chaser, why);
        // A break-in told is told FAILED to everyone it was told to; a warning she was closing, to the chased crew.
        tellChaseEndings();
        LOGGER.info("WARP-CHASE ship={} failed: {}{}", chaser, why, words(why));
        sources.crewMessage().accept(chaser, "Slipstream chase ended: " + why.text() + ".");
    }

    /**
     * A break-in is told: each chaser's move into her place off the host's bubble is journalled, and made on the tear
     * once that is on disk ({@link #p8}). The bubble is taken as it is now ({@link WarpChaseRules.Room}), and its
     * chasers are let in one after another in the order they ordered it, each counting against the next: one refused
     * because either has left the lane, the bubble is full or her pose is unknown is told so.
     */
    private void queueJoins(WarpChases.Tear tear) {
        ShipKey host = tear.host();
        WarpRecord his = recordOf(host);
        Optional<ShipHandle> hostHandle = ships.directory().resolve(host).value();
        WarpJournal hostJournal = journalOf(host);
        Optional<WarpGroups.Group> group = groups.of(host);
        List<ShipKey> inBubble = new ArrayList<>(group.map(WarpGroups.Group::members).orElse(List.of(host)));
        inBubble.addAll(joiningInto(host));
        List<WarpChaseRules.Load> aboard = new ArrayList<>();
        for (ShipKey ship : inBubble) {
            ships.directory().resolve(ship).value().ifPresent(h -> aboard.add(loadOf(h)));
        }
        List<dev.voidcraft.domain.warp.BubbleSlots.Placed> guests = new ArrayList<>(group
                .map(WarpGroups.Group::guests).orElse(List.of()));
        guests.addAll(joiningPlaces(host));
        dev.voidcraft.domain.warp.BubbleSlots.Box box = group.map(WarpGroups.Group::box)
                .orElse(dev.voidcraft.domain.warp.BubbleSlots.Box.of(hostHandle.map(h -> sizeOf(h)[1]).orElse(16.0)));
        // Every ship counted, though the engine no longer knows one: the cap is on ships, not on hulls found.
        WarpChaseRules.Room room = new WarpChaseRules.Room(config.chaseMaxShips(), box, padded(aboard,
                inBubble.size()), guests);
        boolean hostReady = his.state() == State.TRANSIT && hostHandle.isPresent()
                && hostJournal.stage() == WarpJournal.Stage.IN_CORRIDOR && hostJournal.slot() >= 0
                && !recovering.containsKey(host);
        for (ShipKey chaser : tear.chasers()) {
            Optional<WarpChases.Pursuit> pursuit = chases.of(chaser);
            if (pursuit.isEmpty()) {
                continue;
            }
            queueJoin(chaser, pursuit.get().side(), tear.tickOf(chaser), host, his, hostJournal, group, room,
                    hostReady);
        }
    }

    /** @return a value to a tenth, for the server log */
    private static double r1(double value) {
        return Math.round(value * 10) / 10.0;
    }

    private Optional<ShipHandle> hostHandle(ShipKey ship) {
        return ships.directory().resolve(ship).value();
    }

    /**
     * Where a lane hull's anchor stands: at {@code at} when it is given (a guest's box laid at the place she is to be
     * put, when she has no frame there yet, and {@code where} is null), else her frame's own anchor.
     */
    static WorldPoint laneAnchor(Optional<WorldPoint> at, ShipFrame where) {
        return at.isPresent() ? at.get() : where.worldAnchor();
    }

    /**
     * Her box in the bubble's lane frame: where she stands now, or, for one whose move into it is journalled, where
     * she is going; with {@code at}, her box with her anchor there, lying down the lane.
     */
    private Optional<WarpChaseRules.Hull> laneHull(ShipHandle ship, WorldPoint origin, WorldVector forward,
            Optional<WorldPoint> at) {
        Optional<BlockRegion> extent = ships.blocks().extentOf(ship).value();
        Optional<ShipFrame> frame = ships.state().frameOf(ship).value();
        if (extent.isEmpty() || frame.isEmpty()) {
            return Optional.empty();
        }
        PendingMove move = pendingMoves.get(ship.ship());
        ShipFrame where = at.isPresent() ? null : move != null && move.join().isPresent() ? move.target().frame()
                : frame.get();
        WorldPoint anchor = laneAnchor(at, where);
        double rightX = -forward.z();
        double rightZ = forward.x();
        double dx = anchor.x() - origin.x();
        double dz = anchor.z() - origin.z();
        double[] lane = {dx * rightX + dz * rightZ, anchor.y() - origin.y(), dx * forward.x() + dz * forward.z()};
        double[][] axes = new double[3][];
        if (where == null) {
            axes = WarpChaseRules.LANE_AXES;
        } else {
            ModelVector[] model = {new ModelVector(1, 0, 0), new ModelVector(0, 1, 0), new ModelVector(0, 0, 1)};
            for (int i = 0; i < 3; i++) {
                WorldVector w = where.rotation().rotate(model[i]);
                axes[i] = new double[] {w.x() * rightX + w.z() * rightZ, w.y(), w.x() * forward.x()
                        + w.z() * forward.z()};
            }
        }
        BlockRegion e = extent.get();
        ModelPoint m = frame.get().modelAnchor();
        return Optional.of(WarpChaseRules.hullOf(lane, axes, new double[] {e.min().x(), e.min().y(), e.min().z()},
                new double[] {e.max().x() + 1.0, e.max().y() + 1.0, e.max().z() + 1.0},
                new double[] {m.x(), m.y(), m.z()}));
    }

    /** @return every hull in the host's bubble or on her way into it but this chaser, in its lane frame */
    private List<WarpChaseRules.Hull> hullsIn(ShipKey host, WorldPoint origin, WorldVector forward, ShipKey chaser) {
        Set<ShipKey> in = new java.util.LinkedHashSet<>(groups.of(host).map(WarpGroups.Group::members)
                .orElse(List.of(host)));
        in.add(host);
        in.addAll(joiningInto(host));
        in.remove(chaser);
        List<WarpChaseRules.Hull> hulls = new ArrayList<>();
        for (ShipKey ship : in) {
            hostHandle(ship).flatMap(h -> laneHull(h, origin, forward, Optional.empty())).ifPresent(hulls::add);
        }
        return hulls;
    }

    /** @return the loads given, with an empty one for each ship counted whose hull the engine does not know */
    private static List<WarpChaseRules.Load> padded(List<WarpChaseRules.Load> loads, int ships) {
        List<WarpChaseRules.Load> all = new ArrayList<>(loads);
        while (all.size() < ships) {
            all.add(new WarpChaseRules.Load(0, 0, 0));
        }
        return all;
    }

    /** @return what a hull brings into a bubble: her players, her other things and her blocks this warp */
    private WarpChaseRules.Load loadOf(ShipHandle ship) {
        return new WarpChaseRules.Load(bubbleCount(ship, true), bubbleCount(ship, false), blocksOf(ship));
    }

    private void queueJoin(ShipKey chaser, dev.voidcraft.domain.warp.BubbleSlots.Side side, long tearTick,
            ShipKey host, WarpRecord his, WarpJournal hostJournal, Optional<WarpGroups.Group> group,
            WarpChaseRules.Room room, boolean hostReady) {
        WarpRecord mine = recordOf(chaser);
        Optional<ShipHandle> handle = ships.directory().resolve(chaser).value();
        WarpJournal own = journalOf(chaser);
        boolean ready = hostReady && mine.state() == State.TRANSIT && handle.isPresent()
                && own.stage() == WarpJournal.Stage.IN_CORRIDOR && !pendingMoves.containsKey(chaser)
                && !settling.containsKey(chaser) && mine.bubble().isEmpty();
        Optional<ShipFrame> frame = handle.flatMap(h -> ships.state().frameOf(h).value());
        double radius = handle.map(h -> sizeOf(h)[1]).orElse(16.0);
        WarpChaseRules.Admission admitted = room.admit(new WarpChaseRules.Comer(chaser, side, radius,
                handle.filter(h -> ready).map(this::loadOf).orElse(new WarpChaseRules.Load(0, 0, 0)), ready,
                frame.isPresent()));
        if (admitted.refused().isPresent()) {
            failChase(chaser, admitted.refused().get());
            return;
        }
        dev.voidcraft.domain.warp.BubbleSlots.Slot slot = admitted.slot().orElseThrow();
        WarpLeg leg = his.leg().orElseThrow();
        WorldVector forward = direction(host, leg).orElse(new WorldVector(0, 0, 1));
        WorldPoint origin = slotPoint(hostJournal.slot());
        // The Movie's berth beside him, moved out from everybody there (ADR-0187 as the owner ordered it): never
        // 400 m off. Those of her tear already on their way in are among them, so two never take one place.
        WarpChases.Seat seat = chases.tearOf(chaser).map(t -> t.seat(chaser))
                .orElse(new WarpChases.Seat(ChaseBerths.of(side.ordinal(), slot.rank()), 0, 1,
                        (int) Math.ceil(ChaseBerths.length(dimsOf(handle.get())))));
        List<WarpChaseRules.Hull> there = hullsIn(host, origin, forward, chaser);
        WarpChaseRules.Hull hostHull = hostHandle(host).flatMap(h -> laneHull(h, origin, forward, Optional.empty()))
                .orElse(new WarpChaseRules.Hull(new double[3], new double[] {16, 16, 16}));
        WarpChaseRules.Hull guestHull = laneHull(handle.get(), origin, forward, Optional.of(origin)).orElseThrow();
        double[] offset = WarpChaseRules.berthPlace(his.way(), seat.berth(), seat.together(), seat.longest(),
                hostHull, guestHull, there);
        WorldPoint place = WarpGroups.at(origin, forward, offset);
        WarpRecord.Bubble bubble = new WarpRecord.Bubble(host, his.request(), side, slot.rank(), offset[0],
                offset[1], offset[2]);
        Rotation heading = headingAlong(host, leg).orElse(frame.get().rotation());
        Motion target = new Motion(new ShipFrame(frame.get().dimension(), frame.get().modelAnchor(), place, heading,
                frame.get().scale()), WorldVector.ZERO, WorldVector.ZERO);
        journals.put(chaser, dev.voidcraft.domain.warp.SlipstreamJoin.intent(own, bubble, place));
        long generation = saveNow();
        pendingMoves.put(chaser, new PendingMove(chaser, mine.request(), generation, target, false,
                Warp.DropCause.NONE, Optional.of(bubble), tearTick));
        double[] rest = ChaseBerths.rest(his.way(), seat.berth(), hostHull.size(), seat.longest(), seat.together());
        // Her box's middle where she is put, and his, in the lane frame from the slot point: what a run checks for
        // two boxes meeting.
        double[] centre = {offset[0] + guestHull.centre()[0], offset[1] + guestHull.centre()[1],
            -offset[2] + guestHull.centre()[2]};
        LOGGER.info("WARP-JOIN ship={} host={} side={} rank={} berth={} order={} together={} longest={} rest=({}, {},"
                + " {}) box=({}, {}, {}) offset=({}, {}, {}) centre=({}, {}, {}) hostcentre=({}, {}, {})"
                + " hostbox=({}, {}, {}) place={} generation={} tear={}", chaser, host, side,
                slot.rank(), seat.berth(), seat.order(), seat.together(), seat.longest(), r1(rest[0]), r1(rest[1]),
                r1(rest[2]), r1(guestHull.size()[0]), r1(guestHull.size()[1]), r1(guestHull.size()[2]),
                r1(offset[0]), r1(offset[1]), r1(offset[2]), r1(centre[0]), r1(centre[1]), r1(centre[2]),
                r1(hostHull.centre()[0]), r1(hostHull.centre()[1]), r1(hostHull.centre()[2]),
                r1(hostHull.size()[0]), r1(hostHull.size()[1]), r1(hostHull.size()[2]), place, generation, tearTick);
        tellBreach(chaser, host, side, Warp.BreachStage.BREAKING_IN, (int) (tearTick - clock));
    }

    /** @return the chasers whose move into this host's bubble is journalled or under way */
    private List<ShipKey> joiningInto(ShipKey host) {
        List<ShipKey> joining = new ArrayList<>();
        pendingMoves.values().stream().filter(m -> m.join().filter(b -> b.host().equals(host)).isPresent())
                .forEach(m -> joining.add(m.ship()));
        settling.values().stream().filter(m -> m.join.filter(b -> b.host().equals(host)).isPresent())
                .forEach(m -> joining.add(m.ship));
        return joining;
    }

    /** @return the places those chasers are going to, as the rows see them, so two never take one place */
    private List<dev.voidcraft.domain.warp.BubbleSlots.Placed> joiningPlaces(ShipKey host) {
        List<dev.voidcraft.domain.warp.BubbleSlots.Placed> places = new ArrayList<>();
        for (ShipKey ship : joiningInto(host)) {
            Optional<WarpRecord.Bubble> bubble = journalOf(ship).joining();
            Optional<ShipHandle> handle = ships.directory().resolve(ship).value();
            if (bubble.isPresent() && handle.isPresent()) {
                places.add(new dev.voidcraft.domain.warp.BubbleSlots.Placed(bubble.get().side(),
                        bubble.get().right(), sizeOf(handle.get())[1]));
            }
        }
        return places;
    }

    /** @return her occupied blocks, counted once a warp; a small hull's extent, which holds no more */
    private long blocksOf(ShipHandle ship) {
        Optional<BlockRegion> extent = ships.blocks().extentOf(ship).value();
        long cells = extent.map(e -> (long) (e.max().x() - e.min().x() + 1) * (e.max().y() - e.min().y() + 1)
                * (e.max().z() - e.min().z() + 1)).orElse(0L);
        return chaseBlocks.of(ship.ship(), recordOf(ship.ship()).request(), cells,
                () -> ships.blocks().occupiedBlockCountOf(ship));
    }

    /** Her join's move has settled: she is in the host's slot, a guest of his group, timed by him. */
    private void settleJoin(Settling s, WarpJournal journal) {
        // ADR-0187 C6: a guest is held still in the bubble while the break-in film leads her in; once it is over
        // (ChaseBerths.LED_TICKS) flyGuests lets her go to fly inside it (the master plan's section 9, step 5).
        ships.holdStill(s.ship, true);
        if ("bubble".equals(faultPause)) {
            // C8's second join point: moved into the bubble, her place in it not yet saved. A kill now is recovered
            // as JOINED from the JOIN_INTENT on disk; she is held here until then.
            if (faultPaused.add(s.ship)) {
                LOGGER.warn("WARP-FAULTPAUSE ship={} request={} move=bubble moved and not yet saved; held", s.ship,
                        s.request);
            }
            return;
        }
        WarpRecord.Bubble bubble = s.join.orElseThrow();
        int hostSlot = journal.target().map(t -> hostSlotOf(t, journalOf(bubble.host()).slot()))
                .orElse(journalOf(bubble.host()).slot());
        journals.put(s.ship, dev.voidcraft.domain.warp.SlipstreamJoin.joined(journal, hostSlot));
        // Her destination's tickets are her corridor tickets now; her own slot's are given back.
        release(s.ship, "corridor");
        Map<String, Held> held = prepared.get(s.ship);
        if (held != null && held.containsKey("join")) {
            held.put("corridor", held.remove("join"));
        }
        tellBreach(s.ship, bubble.host(), bubble.side(), Warp.BreachStage.JOINED, 0);
        if (board(s.ship, bubble)) {
            joinedAt.put(s.ship, clock);
            chases.joined(s.ship);
            LOGGER.info("WARP-JOINED ship={} host={} side={} rank={} slot={} tick={}", s.ship, bubble.host(),
                    bubble.side(), bubble.rank(), hostSlot, clock);
        } else {
            // His warp moved on while she was moved: she is in his slot with a bubble her record now holds, and his
            // ending is hers (ADR-0187 C5).
            records.put(s.ship, dev.voidcraft.domain.warp.SlipstreamJoin.adopted(recordOf(s.ship), bubble));
            reboarding.add(s.ship);
        }
    }

    /**
     * Takes a guest into her host's group at her place, and times her by him.
     *
     * @return whether he is in transit on the warp she joined, so she could be
     */
    private boolean board(ShipKey guest, WarpRecord.Bubble bubble) {
        WarpRecord his = recordOf(bubble.host());
        WarpRecord mine = recordOf(guest);
        if (!WarpChaseRules.boardable(his, mine, bubble)) {
            return false;
        }
        double[] hostSize = ships.directory().resolve(bubble.host()).value().map(this::sizeOf)
                .orElse(new double[] {16, 16});
        double[] size = ships.directory().resolve(guest).value().map(this::sizeOf).orElse(new double[] {16, 16});
        WarpLeg leg = his.leg().get();
        Optional<WarpGroups.Group> before = groups.of(guest);
        WarpGroups.Group group = groups.boarded(bubble.host(), leg.lane().toString(), his.way(), hostSize[0],
                hostSize[1], his.transitStartTick(), guest, bubble.side(),
                new double[] {bubble.right(), bubble.up(), bubble.back()}, size[0], size[1], clock);
        // A formation leader who broke in here left her formation as any leader who drops out does; her own guests
        // ride on with the first of it (ADR-0187 D1).
        before.filter(g -> g != group).ifPresent(g -> rehost(guest, g));
        long hisEnd = his.transitStartTick() + Math.max(1, his.transitTicks());
        WarpChaseRules.timeByHost(group, bubble.host(), his, hisEnd);
        long end = group.endFor(guest).orElse(hisEnd);
        records.put(guest, dev.voidcraft.domain.warp.SlipstreamJoin.boarded(mine, bubble,
                WarpMachine.reachedAt(his, clock), end, clock));
        WorldVector forward = direction(bubble.host(), leg).orElse(new WorldVector(0, 0, 1));
        WorldPoint out = WarpGroups.at(new WorldPoint(0, 0, 0), forward,
                group.offsetOf(guest, WarpGroups.ARRIVAL_SPREAD));
        arrivalPlaces.inGroup(guest, leg.lane().toString(), new WorldVector(out.x(), out.y(), out.z()));
        dirty = true;
        return true;
    }

    /**
     * ADR-0187 D1: the guests of a ship who left the group she hosted, by breaking into another's, ride with its new
     * leader from now, at their places; one who leads it now is no guest. Saved, so a restart finds them in his bubble.
     */
    private void rehost(ShipKey leaving, WarpGroups.Group left) {
        Optional<WarpGroups.Group> rest = left.members().isEmpty() ? Optional.empty() : Optional.of(left);
        WarpChaseRules.rehosted(leaving, rest, ship -> recordOf(ship).bubble(), ship -> recordOf(ship).request())
                .forEach((guest, bubble) -> {
                    records.put(guest, bubble.map(b -> dev.voidcraft.domain.warp.SlipstreamJoin.adopted(
                            recordOf(guest), b)).orElseGet(() -> dev.voidcraft.domain.warp.SlipstreamJoin.unboarded(
                            recordOf(guest))));
                    LOGGER.info("WARP-GROUP ship={} host {} left for another bubble; she rides with {}", guest,
                            leaving, bubble.map(b -> b.host().toString()).orElse("nobody: she leads"));
                    dirty = true;
                });
    }

    /** Guests recovered in their host's slot are taken back into his group once he is known and in transit. */
    private void reboard() {
        for (ShipKey guest : List.copyOf(reboarding)) {
            WarpRecord mine = recordOf(guest);
            Optional<WarpRecord.Bubble> bubble = mine.bubble();
            if (bubble.isEmpty() || recovering.containsKey(guest)) {
                if (bubble.isEmpty()) {
                    reboarding.remove(guest);
                }
                continue;
            }
            ShipKey host = bubble.get().host();
            if (recovering.containsKey(host)) {
                // His place is still being observed: she waits for it.
                continue;
            }
            WarpRecovery.GuestFate fate = WarpRecovery.guest(bubble.get(), Optional.ofNullable(records.get(host)),
                    mine.reachedPermille());
            switch (fate.fate()) {
                case STAY -> {
                    if (board(guest, bubble.get())) {
                        // Taken back after a restart, or after a join his warp outran: led in already.
                        joinedAt.putIfAbsent(guest, BubbleFlight.restarted(clock));
                        reboarding.remove(guest);
                        chases.joined(guest);
                        LOGGER.info("WARP-REBOARD ship={} host={}: {}", guest, host, fate.reason());
                    }
                }
                case ARRIVE -> {
                    // He came out while the server was down: her own transit, timed at the join to his end plus her
                    // beat, carries her out at her place beside him.
                    reboarding.remove(guest);
                    mine.leg().ifPresent(leg -> {
                        WorldVector forward = direction(host, leg).orElse(new WorldVector(0, 0, 1));
                        WorldPoint out = WarpGroups.at(new WorldPoint(0, 0, 0), forward, WarpGroups.guestOffset(
                                new double[] {bubble.get().right(), bubble.get().up(), bubble.get().back()},
                                WarpGroups.ARRIVAL_SPREAD));
                        arrivalPlaces.inGroup(guest, leg.lane().toString(),
                                new WorldVector(out.x(), out.y(), out.z()));
                    });
                    LOGGER.info("WARP-REBOARD ship={} host={}: {}", guest, host, fate.reason());
                }
                case DROP_OUT -> {
                    reboarding.remove(guest);
                    endRide(guest, mine);
                }
                case WAIT -> { }
            }
        }
    }

    /**
     * ADR-0187 C5: every guest whose host's bubble is gone drops out of it, on the tick it went, by her own placement
     * (journalled before she is moved, as every placement is), by the one rule recovery uses too. A guest still being
     * moved in, waiting to be taken back after a restart, or being observed is left to those.
     */
    private void endRides() {
        for (Map.Entry<ShipKey, WarpRecord> entry : List.copyOf(records.entrySet())) {
            WarpRecord mine = entry.getValue();
            ShipKey guest = entry.getKey();
            if (mine.state() != State.TRANSIT || mine.bubble().isEmpty() || reboarding.contains(guest)
                    || recovering.containsKey(guest) || pendingMoves.containsKey(guest)
                    || settling.containsKey(guest) || recovering.containsKey(mine.bubble().get().host())) {
                continue;
            }
            endRide(guest, mine);
        }
    }

    /**
     * The master plan's section 9, step 5: once her break-in is over ({@link ChaseBerths#LED_TICKS}) a guest flies
     * inside her host's bubble. She is let go, kept out of every other hull in it ({@link BubbleFlight#keepOut}), is
     * to come out where she is relative to him, and past its edge drops out alone. A ship that is no guest any more
     * but still in the corridor is held again, as every ship there is. Bounded by the guests in transit.
     */
    private void flyGuests() {
        for (ShipKey ship : List.copyOf(flying)) {
            WarpRecord record = records.get(ship);
            if (record == null || record.state() != State.TRANSIT || record.bubble().isEmpty()) {
                flying.remove(ship);
                keepOut.remove(ship);
                keepOutJudged.remove(ship);
                if (record != null && record.state() == State.TRANSIT) {
                    ships.holdStill(ship, true);
                    LOGGER.info("WARP-FLY ship={} is no guest any more: held in the corridor", ship);
                }
            }
        }
        joinedAt.keySet().removeIf(ship -> {
            WarpRecord record = records.get(ship);
            return record == null || record.state() != State.TRANSIT || record.bubble().isEmpty();
        });
        for (Map.Entry<ShipKey, Long> entry : List.copyOf(joinedAt.entrySet())) {
            ShipKey guest = entry.getKey();
            if (reboarding.contains(guest) || recovering.containsKey(guest) || pendingMoves.containsKey(guest)
                    || settling.containsKey(guest) || faultPaused.contains(guest)
                    || BubbleFlight.placeOf(true, entry.getValue(), clock, 2) != BubbleFlight.Place.FREE) {
                continue;
            }
            fly(guest, records.get(guest));
        }
    }

    private void fly(ShipKey guest, WarpRecord mine) {
        ShipKey host = mine.bubble().orElseThrow().host();
        WarpJournal journal = journalOf(guest);
        Optional<ShipHandle> handle = ships.directory().resolve(guest).value();
        Optional<ShipHandle> his = ships.directory().resolve(host).value();
        if (journal.stage() != WarpJournal.Stage.IN_CORRIDOR || journal.target().isEmpty() || handle.isEmpty()
                || his.isEmpty() || mine.leg().isEmpty() || recovering.containsKey(host)) {
            return;
        }
        WarpLeg leg = mine.leg().get();
        WorldVector forward = direction(host, leg).orElse(new WorldVector(0, 0, 1));
        WorldPoint origin = slotPoint(journalOf(host).slot());
        Optional<WarpChaseRules.Hull> hers = laneHull(handle.get(), origin, forward, Optional.empty());
        Optional<WarpChaseRules.Hull> hisHull = laneHull(his.get(), origin, forward, Optional.empty());
        Optional<ShipKinematics> moving = ships.state().kinematicsOf(handle.get()).value();
        Optional<ShipKinematics> him = ships.state().kinematicsOf(his.get()).value();
        if (hers.isEmpty() || hisHull.isEmpty() || moving.isEmpty() || him.isEmpty()) {
            return;
        }
        Map<ShipKey, double[]> middles = Map.of(guest, hers.get().centre(), host, hisHull.get().centre());
        BubbleFlight.Edge edge = BubbleFlight.edge(mine, records::get, ship -> journalOf(ship).stage(),
                pendingMoves::containsKey, middles::get);
        if (edge == BubbleFlight.Edge.RIDES_OUT) {
            // His drop comes a beat before hers: she rides out at her place beside him, not alone at the edge.
            return;
        }
        if (flying.add(guest)) {
            ships.holdStill(guest, false);
            LOGGER.info("WARP-FLY ship={} host={} her break-in is over: the Helm is hers in his bubble", guest, host);
            tellFree(guest, host, mine.bubble().orElseThrow().side());
            sources.crewMessage().accept(guest, "Through. The Helm is yours inside the bubble: keep within 1,500 m"
                    + " of her or you drop out of warp alone.");
        }
        double apart = BubbleFlight.distance(hers.get().centre(), hisHull.get().centre());
        if (edge == BubbleFlight.Edge.PAST) {
            leaveBubble(guest, mine, handle.get(), apart);
            return;
        }
        judgeKeepOut(guest, host, moving.get(), hers.get(), origin, forward);
        groups.of(guest).ifPresent(group -> {
            WorldPoint hisOut = WarpGroups.at(new WorldPoint(0, 0, 0), forward,
                    group.offsetOf(host, WarpGroups.ARRIVAL_SPREAD));
            arrivalPlaces.inGroup(guest, leg.lane().toString(), BubbleFlight.liveOffset(new WorldVector(
                    hisOut.x(), hisOut.y(), hisOut.z()), moving.get().frame().worldAnchor(),
                    him.get().frame().worldAnchor()));
        });
        if (clock % 100 == 0) {
            WorldVector v = moving.get().linearVelocityMetresPerSecond();
            LOGGER.info("WARP-FLY ship={} host={} from-host={} m speed={} m/s", guest, host, Math.round(apart),
                    r1(Math.sqrt(v.x() * v.x() + v.y() * v.y() + v.z() * v.z())));
        }
    }

    /** Past the bubble's edge: she drops out alone, at her own point of the lane, and leaves his group. */
    private void leaveBubble(ShipKey guest, WarpRecord mine, ShipHandle handle, double apart) {
        ShipKey host = mine.bubble().orElseThrow().host();
        WarpMachine.Step step = machine.leftBubble(mine, clock);
        LOGGER.info("WARP-EDGE ship={} host={} {} m from his middle, past the bubble's {} m edge: she drops out"
                + " alone at {}", guest, host, Math.round(apart), Math.round(BubbleFlight.EDGE_METRES),
                step.record().reachedPermille());
        flying.remove(guest);
        joinedAt.remove(guest);
        keepOut.remove(guest);
        keepOutJudged.remove(guest);
        leaveGroup(guest);
        arrivalPlaces.alone(guest);
        apply(handle, step, new TickStamp(clock), false);
        dirty = true;
    }

    /** Once a new physics observation: a push out of any other hull of the bubble she is closing on. */
    private void judgeKeepOut(ShipKey guest, ShipKey host, ShipKinematics moving, WarpChaseRules.Hull hers,
            WorldPoint origin, WorldVector forward) {
        Long judged = keepOutJudged.get(guest);
        if (judged != null && judged == moving.physTickIndex()) {
            return;
        }
        keepOutJudged.put(guest, moving.physTickIndex());
        Set<ShipKey> others = new java.util.LinkedHashSet<>(groups.of(guest).map(WarpGroups.Group::members)
                .orElse(List.of()));
        others.add(host);
        others.remove(guest);
        double[] mine = BubbleFlight.lane(moving.linearVelocityMetresPerSecond(), forward);
        double[] push = new double[3];
        boolean any = false;
        for (ShipKey other : others) {
            Optional<ShipHandle> handle = ships.directory().resolve(other).value();
            Optional<WarpChaseRules.Hull> hull = handle.flatMap(h -> laneHull(h, origin, forward, Optional.empty()));
            if (hull.isEmpty()) {
                continue;
            }
            double[] theirs = ships.state().kinematicsOf(handle.get()).value()
                    .map(k -> BubbleFlight.lane(k.linearVelocityMetresPerSecond(), forward)).orElse(new double[3]);
            Optional<double[]> impulse = BubbleFlight.keepOut(hers, mine, hull.get(), theirs,
                    moving.mass().massKg());
            if (impulse.isPresent()) {
                any = true;
                for (int a = 0; a < 3; a++) {
                    push[a] += impulse.get()[a];
                }
                LOGGER.info("WARP-KEEPOUT ship={} near={} push=({}, {}, {}) N s", guest, other,
                        Math.round(impulse.get()[0]), Math.round(impulse.get()[1]), Math.round(impulse.get()[2]));
            }
        }
        if (any) {
            keepOut.put(guest, new Push(BubbleFlight.world(push, forward), clock));
        }
    }

    /** Her ride's end, when it has one now: her drop-out applied as her own would be. */
    private void endRide(ShipKey guest, WarpRecord mine) {
        ShipKey host = mine.bubble().orElseThrow().host();
        Optional<WarpMachine.Step> ending = dev.voidcraft.domain.warp.SlipstreamJoin.ending(machine, mine,
                Optional.ofNullable(records.get(host)), clock);
        Optional<ShipHandle> handle = ships.directory().resolve(guest).value();
        if (ending.isEmpty() || handle.isEmpty()) {
            return;
        }
        LOGGER.info("WARP-GUEST-OUT ship={} host={} at={} host-state={}", guest, host,
                ending.get().record().reachedPermille(),
                Optional.ofNullable(records.get(host)).map(r -> r.state().name()).orElse("gone"));
        apply(handle.get(), ending.get(), new TickStamp(clock), false);
        dirty = true;
    }

    /** The turbulence each ship in transit meets, warned of before it strikes (the owner's order, 2026-12-29). */
    private final WarpStorms storms = new WarpStorms();
    /** The heat an operator's turbulence gives when none is named: a modest one, 15% of the coils' limit. */
    public static final int OPERATOR_TURBULENCE = 150_000;

    /** @return the plan with no turbulence in it, which {@link #turbulence} meets by its own timeline */
    private static List<dev.voidcraft.domain.warp.WarpHazards.Planned> withoutTurbulence(
            List<dev.voidcraft.domain.warp.WarpHazards.Planned> plan) {
        return plan.stream().filter(p -> p.spec().kind() != dev.voidcraft.domain.warp.WarpHazards.Kind.TURBULENCE)
                .toList();
    }

    /** @return the record her turbulence is timed by: her own, or her group leader's, so a group meets it as one */
    private WarpRecord timedBy(ShipKey ship) {
        return groups.of(ship).flatMap(WarpGroups.Group::timing).filter(r -> r.leg().isPresent())
                .orElse(recordOf(ship));
    }

    /** @return the tick the last ship timed with her snapped into the lane */
    private long lastSnap(ShipKey ship) {
        java.util.OptionalLong last = groups.of(ship).filter(g -> g.timing().isPresent())
                .map(WarpGroups.Group::lastSnap).orElse(java.util.OptionalLong.empty());
        return last.isPresent() ? last.getAsLong() : timedBy(ship).transitStartTick();
    }

    /** @return the hazards planned on the lane she is timed by, from its request */
    private List<dev.voidcraft.domain.warp.WarpHazards.Planned> turbulencePlan(ShipKey ship) {
        WarpRecord timedBy = timedBy(ship);
        if (hazards.isEmpty() || timedBy.leg().isEmpty()) {
            return List.of();
        }
        WarpLeg leg = timedBy.leg().get();
        return dev.voidcraft.domain.warp.WarpHazards.plan(timedBy.request(), leg.lane().toString(),
                leg.startPermille(), hazards);
    }

    /** Meets this tick's turbulence: its warning, its blows with their heat, and getting through it. */
    private void turbulence(ShipHandle ship, TickStamp tick) {
        ShipKey key = ship.ship();
        if (recordOf(key).state() != State.TRANSIT || recordOf(key).leg().isEmpty()) {
            return;
        }
        for (WarpStorms.Moment moment : storms.tick(key, timedBy(key), lastSnap(key), turbulencePlan(key), clock)) {
            beat(ship, moment, tick);
            if (recordOf(key).state() != State.TRANSIT) {
                return;
            }
        }
    }

    private void beat(ShipHandle ship, WarpStorms.Moment moment, TickStamp tick) {
        ShipKey key = ship.ship();
        WarpRecord record = recordOf(key);
        LOGGER.info("WARP-TURBULENCE ship={} request={} id={} beat={} blow={} heat={} of {} warn={} seed={}", key,
                record.request(), moment.hazard(), moment.beat(), moment.blow(), moment.heat(),
                moment.storm().magnitude(), moment.storm().warnTick(), moment.storm().seed());
        switch (moment.beat()) {
            case WARN -> {
                crewEvent(key, Warp.EventKind.TURBULENCE, record, moment.storm().seed());
                sources.crewMessage().accept(key, "Turbulence ahead. Brace.");
            }
            case BLOW -> {
                apply(ship, machine.turbulence(record, moment.heat()), tick, false);
                if (moment.blow() == 0) {
                    sources.crewMessage().accept(key, String.format(Locale.ROOT, "Turbulence in the lane. The coils"
                            + " took a heat spike of %d%%.", moment.storm().magnitude() / 10_000));
                }
                dirty = true;
            }
            case THROUGH -> sources.crewMessage().accept(key, "We are through it.");
            case LEFT_OUT, LOST -> {
            }
        }
    }

    /**
     * ADR-0194: {@code voidcraftdev warp <ship> trip <percent>}, her charge and transit shortened for looking only.
     *
     * @param ship the ship
     * @param percent how much of the real length she is flown, 1 to 100
     * @return what the developer is told
     * @throws IllegalArgumentException outside 1 to 100
     */
    public String shortenTrip(ShipKey ship, int percent) {
        String answer = trips.set(ship, percent);
        LOGGER.info("WARP-TRIP ship={} percent={}", ship, trips.percent(ship));
        return answer;
    }

    /**
     * An operator's turbulence ({@code voidcraftdev warp turbulence}, or {@code ... hazard turbulence}): warned of now,
     * striking 2.4 s later as one on her lane would.
     *
     * @param ship the ship
     * @param magnitude its whole heat, millionths of the coils' limit
     * @return what happened, in a plain sentence
     */
    public String turbulenceNow(ShipKey ship, int magnitude) {
        WarpRecord record = recordOf(ship);
        if (record.state() != State.TRANSIT || record.leg().isEmpty()) {
            return "She is not in warp transit (she is " + record.state().name().toLowerCase(Locale.ROOT)
                    + "): turbulence only meets a ship in the lane.";
        }
        Optional<ShipHandle> handle = ships.directory().resolve(ship).value();
        if (handle.isEmpty()) {
            return "Ship " + ship + " is not loaded.";
        }
        String id = "operator-turbulence";
        long seed = WarpTurbulence.seed(record.request() ^ clock, id);
        Optional<WarpTurbulence.Storm> storm = storms.beginNow(ship, timedBy(ship), id, magnitude, seed, clock);
        if (storm.isEmpty()) {
            return "Not now: she is already in turbulence, or too near her drop-out for one to be over 2 s before it.";
        }
        beat(handle.get(), new WarpStorms.Moment(WarpStorms.Beat.WARN, id, storm.get(), -1, 0), new TickStamp(clock));
        return "Turbulence ahead of " + ship + ": it strikes in 2.4 s and is over 10 s from now.";
    }

    /** A warp event told to her own crew only, where the shared events are told to everyone else nearby. */
    private void crewEvent(ShipKey ship, Warp.EventKind kind, WarpRecord record, long seed) {
        Optional<ShipHandle> handle = ships.directory().resolve(ship).value();
        Optional<ShipFrame> frame = handle.flatMap(h -> ships.state().frameOf(h).value());
        if (frame.isEmpty()) {
            return;
        }
        WorldPoint at = frame.get().worldAnchor();
        WorldVector heading = record.leg().flatMap(l -> direction(ship, l)).orElse(new WorldVector(0, 0, 1));
        Warp.Event event = new Warp.Event(kind, at.x(), at.y(), at.z(), 32f, (float) heading.x(),
                (float) heading.z(), record.way(), seed);
        for (Rider rider : rosters.getOrDefault(ship, List.of())) {
            ServerPlayer player = rider.player() ? server.getPlayerList().getPlayer(rider.id()) : null;
            if (player != null) {
                dev.voidcraft.adapter.fabric.warp.WarpPackets.send(player, event);
            }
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
        if (kind == dev.voidcraft.domain.warp.WarpHazards.Kind.TURBULENCE) {
            return turbulenceNow(ship, magnitude);
        }
        dev.voidcraft.domain.warp.WarpHazards.Spec spec = new dev.voidcraft.domain.warp.WarpHazards.Spec(
                "operator-" + kind.name().toLowerCase(Locale.ROOT), record.leg().get().lane().toString(), kind,
                magnitude, java.util.OptionalInt.empty());
        fireHazard(handle.get(), spec, WarpMachine.reachedAt(record, clock), new TickStamp(clock));
        return "fired " + kind + " on " + ship + ": now " + recordOf(ship).state();
    }

    /** Writes her coils' glow and her drive cores' phase from her drive's committed state (ADR-0171 D9, ADR-0185). */
    private void projectCoils(ShipHandle ship, WarpRecord record) {
        Optional<ShipFrame> frame = ships.state().frameOf(ship).value();
        if (frame.isEmpty()) {
            return;
        }
        projectCores(ship, frame.get(), record);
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

    /** ADR-0185: what each of her intact drive cores shows, from her committed drive record. */
    private void projectCores(ShipHandle ship, ShipFrame frame, WarpRecord record) {
        Map<dev.voidcraft.model.space.BlockCell, dev.voidcraft.adapter.fabric.warp.WarpCorePhase> phases =
                new HashMap<>();
        for (var capability : List.of(WarpDriveCoreTypes.TRANSWARP_CAPABILITY, WarpDriveCoreTypes.RIPTIDE_CAPABILITY)) {
            for (ComponentRecord core : sources.registry().byCapability(ship.ship(), capability)) {
                var kind = WarpDriveCoreTypes.kindOf(core);
                if (kind.isEmpty() || core.operatingState()
                        == dev.voidcraft.model.component.ComponentOperatingState.DESTROYED) {
                    continue;
                }
                phases.put(core.placement().cell(), dev.voidcraft.bootstrap.presentation.WarpCoreProjection.phaseOf(
                        kind.get(), record.state(), record.kind(), record.way(), WarpDriveCoreTypes.works(core)));
            }
        }
        coreLooks.project(ship.ship(), frame, phases);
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
                        && journalOf(key).stage() == WarpJournal.Stage.NONE && onHerBeat(key, step.record())) {
                    queueCorridorMove(ship, step.record());
                }
            } else if (effect instanceof WarpEffect.MoveToLanePoint move) {
                queueLaneMove(ship, step.record(), move);
            } else if (effect instanceof WarpEffect.Alert alert) {
                sources.crewMessage().accept(key, alert.text());
            } else if (effect instanceof WarpEffect.Alarm alarm) {
                sources.alarm().accept(key, alarm.kind());
            }
        }
        State now = step.record().state();
        if (!now.inWarp()) {
            leaveGroup(key);
        }
        if (WarpChaseRules.warpOver(Optional.ofNullable(before).map(WarpRecord::state), now)) {
            // ADR-0187: her pursuit was this warp's; whatever it still owes the crews it told is told now.
            tellOutrun(key);
            chases.cancel(key);
            pacer.forget(key);
            restoredMidWarp.remove(key);
            tellChaseEndings();
            chaseBlocks.forget(key);
        }
        boolean powered = now == State.VALIDATING || now == State.CHARGING || now == State.READY
                || now == State.TRANSIT;
        if (!demanded && (fromTick || !powered)) {
            demands.remove(key);
        }
        // Aborted during the spin-up: the hull the spin-up held still is let go and the bubble's roster dropped.
        if (before != null && before.state() == State.ENGAGING && now != State.ENGAGING && now != State.TRANSIT
                && !pendingMoves.containsKey(key) && !settling.containsKey(key)) {
            if (aligning.containsKey(key)) {
                // The engine still has her, turning her onto her lane: she is let go once it gives her back.
                return;
            }
            letGo(ship, before, ships.state().frameOf(ship).value().map(ShipFrame::worldAnchor));
            LOGGER.info("WARP-SPINDOWN ship={} request={} state={}: hull released", key, before.request(), now);
        }
    }

    /** A spin-up that came to nothing: the hull it held is let go, those outside are told, and the roster dropped. */
    private void letGo(ShipHandle ship, WarpRecord record, Optional<WorldPoint> at) {
        ShipKey key = ship.ship();
        ships.holdStill(key, false);
        // Issue #664 (B6): a hull the warp held, let go where she was moved, settles as recovery.
        dev.voidcraft.bootstrap.collision.SoftContactGrants.recovery(key,
                dev.voidcraft.model.collision.ContactAuthorization.Cause.TELEPORTED);
        announceCancel(ship, record, at);
        rosters.remove(key);
    }

    /** Tells those outside that her spin-up came to nothing, so none of them sees a jump that never was. */
    private void announceCancel(ShipHandle ship, WarpRecord record, Optional<WorldPoint> at) {
        float radius = ships.blocks().extentOf(ship).value().map(WarpRuntime::radiusOf).orElse(16f);
        at.ifPresent(point -> announce(ship.ship(), Warp.EventKind.CANCEL, point, radius, record));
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
            // Seen live (2026-12-29): seven ships armed side by side each had a slot of their own made, which they
            // gave back at ENGAGE for their places in the leader's, made only then; in a fresh world the leader waited
            // 51 ticks behind all of it. Those armed beside her on her lane are foreseen as her group instead, and
            // each one's place in the first one's slot is made from ARM.
            Optional<WarpGroups.Group> forming = foresee(ship, after);
            ShipKey first = forming.map(WarpGroups.Group::leader).orElse(key);
            WarpJournal host = journalOf(first);
            boolean share = !first.equals(key) && host.slot() >= 0 && host.stage() == WarpJournal.Stage.NONE
                    && groups.of(first).isEmpty();
            int slot = share ? host.slot() : freeSlot();
            if (slot >= 0) {
                journals.put(key, new WarpJournal(key, after.request(), WarpJournal.Stage.NONE, slot, Optional.empty(),
                        journal.moveGeneration()));
                if (!share) {
                    prepare(key, "corridor", slotPoint(slot));
                }
                dirty = true;
            }
        } else if (!charging && !after.state().inWarp() && journal.stage() == WarpJournal.Stage.NONE
                && journal.slot() >= 0 && (before == null || before.state() != State.ENGAGING
                || after.state() != State.TRANSIT)) {
            journals.put(key, new WarpJournal(key, journal.request(), WarpJournal.Stage.NONE, -1, Optional.empty(),
                    journal.moveGeneration()));
            release(key, "corridor");
            armedBeside.left(key);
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
        Optional<ShipHandle> handle = ships.directory().resolve(ship).value();
        Optional<BlockRegion> extent = handle.flatMap(h -> ships.blocks().extentOf(h).value());
        double reach = extent.map(e -> WarpFootprint.reach(e, handle.flatMap(h -> ships.state().frameOf(h).value())
                .map(ShipFrame::modelAnchor).orElseGet(() -> middleOf(e)))).orElse(48.0);
        List<ChunkPos> wanted = WarpFootprint.chunks(at.x(), at.z(), reach,
                trackChunks(at.x(), at.z(), velocityX, velocityZ));
        tickets.hold(wanted);
        held.put(purpose, new Held(centre, wanted));
        LOGGER.info("WARP-PREPARE ship={} {} {} chunks round {} reach={}m ({} waiting)", ship, purpose, wanted.size(),
                centre, Math.round(reach), tickets.waiting());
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

    private static dev.voidcraft.model.space.ModelPoint middleOf(BlockRegion extent) {
        return new dev.voidcraft.model.space.ModelPoint((extent.min().x() + extent.max().x() + 1) / 2.0,
                (extent.min().y() + extent.max().y() + 1) / 2.0, (extent.min().z() + extent.max().z() + 1) / 2.0);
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
        if (level == null || held == null || !tickets.placed(held.tickets())) {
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
        rosters.put(ship.ship(), takeRoster(ship));
        // Read before she is turned: while the engine turns her she is fenced and has no frame to read, and the
        // ENGAGE told to those outside was silently skipped (seen live, 2026-12-27: WARP-ALIGN and WARP-ENGAGE on
        // every jump, never a WARP-EVENT kind=ENGAGE). A turn in place leaves her where she is.
        Optional<ShipFrame> before = ships.state().frameOf(ship).value();
        float radius = ships.blocks().extentOf(ship).value().map(WarpRuntime::radiusOf).orElse(16f);
        engageHeading(ship, record, tick);
        // Those outside her see the spin-up: her bubble forming where she holds still.
        before.ifPresentOrElse(frame -> announce(ship.ship(), Warp.EventKind.ENGAGE, frame.worldAnchor(), radius,
                record), () -> LOGGER.warn("WARP-ENGAGE ship={} has no pose; the spin-up is not told outside",
                        ship.ship()));
        LOGGER.info("WARP-ENGAGE ship={} request={} spent={} riders={}", ship.ship(), record.request(),
                record.spentWattTicks(), rosters.get(ship.ship()).size());
        before.ifPresent(frame -> joinGroup(ship, record, frame));
    }

    /**
     * Her heading, checked once more as she engages. On her lane, she is held still there. Knocked off it, or going in
     * an emergency before her swing was done, she is swung hard onto it through the spin-up. A hull that does not
     * answer the field is turned by the engine.
     */
    private void engageHeading(ShipHandle ship, WarpRecord record, TickStamp tick) {
        ShipKey key = ship.ship();
        Swing swing = swings.get(key);
        Optional<ShipKinematics> motion = ships.state().kinematicsOf(ship).value();
        Optional<WarpLeg> leg = record.leg();
        if (swing != null && !swing.stuck && motion.isPresent() && leg.isPresent()
                && !linedUp(key, leg.get(), motion.get()) && crowding(ship) == 0) {
            direction(key, leg.get()).ifPresent(d -> {
                double lane = dev.voidcraft.model.warp.WarpHeading.yawDegrees(
                        dev.voidcraft.model.warp.WarpHeading.alongLane(d.x(), d.z()));
                double yaw = yawOf(motion.get().frame());
                swing.turn = WarpTurn.onto(yaw, WarpTurn.yawRate(motion.get()), lane, tick.tick(),
                        WarpTurn.HARD_TICKS, config.turnBankDegrees()).levelling(motion.get().frame().rotation());
                LOGGER.info("WARP-TURN ship={} request={} hard turn={}", key, record.request(),
                        Math.round(dev.voidcraft.model.warp.WarpHeading.turnDegrees(yaw, lane)));
            });
            return;
        }
        ships.holdStill(key, true);
        alignForEngage(ship, record);
    }

    /**
     * How many other ships stand in the circle her hull sweeps turning in place about her centre
     * ({@link dev.voidcraft.model.warp.WarpTurnRoom}); 0 when her own pose or box is not known.
     */
    private int crowding(ShipHandle ship) {
        Optional<ShipFrame> frame = ships.state().frameOf(ship).value();
        Optional<BlockRegion> extent = ships.blocks().extentOf(ship).value();
        if (frame.isEmpty() || extent.isEmpty()) {
            return 0;
        }
        AABB box = worldBox(frame.get(), extent.get());
        double dx = extent.get().max().x() - extent.get().min().x() + 1 + 2 * BUBBLE_MARGIN;
        double dz = extent.get().max().z() - extent.get().min().z() + 1 + 2 * BUBBLE_MARGIN;
        dev.voidcraft.model.warp.WarpTurnRoom room = new dev.voidcraft.model.warp.WarpTurnRoom(
                frame.get().dimension(), new WorldPoint((box.minX + box.maxX) / 2, 0, (box.minZ + box.maxZ) / 2),
                0.5 * Math.hypot(dx, dz), box.minY, box.maxY);
        // Asked tile by tile: the locator refuses a box larger than it answers for, and a refusal read as "nobody"
        // swung the Cosco on the first run with this check in. A tile it does not answer counts as crowded.
        Map<ShipKey, ShipHandle> near = new LinkedHashMap<>();
        int crowd = 0;
        for (WorldAabb tile : room.queries(ships.locator().maxIntersectionEdgeMetres())) {
            Optional<List<ShipHandle>> found = ships.locator().shipsIntersecting(tile).value();
            if (found.isEmpty()) {
                LOGGER.warn("WARP-TURN ship={} the ship locator did not answer for part of her turning circle ({});"
                        + " counted as crowded", ship.ship(), tile);
                return 1;
            }
            found.get().forEach(other -> near.putIfAbsent(other.ship(), other));
        }
        for (ShipHandle other : near.values()) {
            if (other.ship().equals(ship.ship())) {
                continue;
            }
            Optional<ShipFrame> at = ships.state().frameOf(other).value();
            Optional<BlockRegion> hull = ships.blocks().extentOf(other).value();
            // A ship the locator places there whose box cannot be read is counted: better left unturned than run into.
            if (at.isEmpty() || hull.isEmpty() || room.crowdedBy(aabbOf(at.get().dimension(),
                    worldBox(at.get(), hull.get())))) {
                crowd++;
            }
        }
        return crowd;
    }

    private static WorldAabb aabbOf(dev.voidcraft.model.space.DimensionKey dimension, AABB box) {
        return new WorldAabb(dimension, new WorldPoint(box.minX, box.minY, box.minZ),
                new WorldPoint(box.maxX, box.maxY, box.maxZ));
    }

    /** A turn in place onto her lane, being carried out by the engine. */
    private record Aligning(ShipHandle fenced, Rotation before, int[] ticks) { }

    private final Map<ShipKey, Aligning> aligning = new HashMap<>();

    /**
     * She goes to warp bow first (the Movie's normal warp), so a ship pointing off her lane is turned onto it in
     * place as her spin-up begins, and her riders with her ({@link dev.voidcraft.model.warp.WarpHeading}). Without it
     * she left stern first on every trip home, the way she arrived facing.
     */
    private void alignForEngage(ShipHandle ship, WarpRecord record) {
        Optional<ShipFrame> frame = ships.state().frameOf(ship).value();
        Optional<WorldVector> lane = record.leg().flatMap(l -> direction(ship.ship(), l));
        if (frame.isEmpty() || lane.isEmpty()
                || !dev.voidcraft.model.warp.WarpHeading.needsAlign(frame.get().rotation(), lane.get().x(),
                        lane.get().z())) {
            return;
        }
        Rotation to = dev.voidcraft.model.warp.WarpHeading.alongLane(lane.get().x(), lane.get().z());
        float turn = (float) dev.voidcraft.model.warp.WarpHeading.turnDegrees(yawOf(frame.get()),
                dev.voidcraft.model.warp.WarpHeading.yawDegrees(to));
        int crowd = crowding(ship);
        if (crowd > 0) {
            // Turned in place, her hull would be put through theirs. The corridor move carries the lane's heading.
            LOGGER.warn("WARP-ALIGN ship={} request={} turn={} not turned in place: {} other ship(s) in her turning"
                    + " circle; the corridor move turns her", ship.ship(), record.request(), Math.round(turn), crowd);
            return;
        }
        Motion target = new Motion(new ShipFrame(frame.get().dimension(), frame.get().modelAnchor(),
                frame.get().worldAnchor(), to, frame.get().scale()), WorldVector.ZERO, WorldVector.ZERO);
        for (Rider rider : rosters.getOrDefault(ship.ship(), List.of())) {
            ServerPlayer player = rider.player() ? server.getPlayerList().getPlayer(rider.id()) : null;
            if (player != null && !player.isPassenger()) {
                crew.release(player);
            }
        }
        try {
            aligning.put(ship.ship(), new Aligning(ships.beginWarpMove(ship, target), frame.get().rotation(),
                    new int[1]));
            LOGGER.info("WARP-ALIGN ship={} request={} turn={} onto her lane", ship.ship(), record.request(),
                    Math.round(turn));
        } catch (RuntimeException refused) {
            LOGGER.warn("WARP-ALIGN ship={} could not be turned onto her lane: {}", ship.ship(),
                    refused.getMessage());
        }
    }

    /** Once a tick: a turn onto her lane that the engine has finished puts her riders back, turned with her. */
    private void settleAligning() {
        for (Map.Entry<ShipKey, Aligning> entry : List.copyOf(aligning.entrySet())) {
            Aligning a = entry.getValue();
            Optional<ShipFrame> frame;
            try {
                frame = ships.settleWarpMove(a.fenced(), SpaceDimension.KEY);
            } catch (IllegalStateException lost) {
                LOGGER.error("WARP-ALIGN ship={} was lost turning: {}", entry.getKey(), lost.getMessage());
                aligning.remove(entry.getKey());
                recovering.put(entry.getKey(), true);
                if (recordOf(entry.getKey()).state() != State.ENGAGING) {
                    ships.holdStill(entry.getKey(), false);
                    rosters.remove(entry.getKey());
                }
                continue;
            }
            if (frame.isEmpty()) {
                if (++a.ticks()[0] == SETTLE_TICKS) {
                    LOGGER.warn("WARP-ALIGN ship={} has not settled after {} ticks", entry.getKey(), SETTLE_TICKS);
                }
                continue;
            }
            aligning.remove(entry.getKey());
            // Even a cancelled spin-up can have turned the deck under an offline rider.
            WarpJournal turn = journalOf(entry.getKey());
            if (turn.stage() == WarpJournal.Stage.NONE) {
                journals.put(entry.getKey(), afterTurn(turn));
                dirty = true;
            }
            WarpRecord record = recordOf(entry.getKey());
            Optional<ShipHandle> handle = ships.directory().resolve(entry.getKey()).value();
            // Native dragging already turns the view on small movements. Both draggers
            // discard a teleport, so carry the actual change of frame on those turns.
            Rotation from = a.before();
            Rotation to = frame.get().rotation();
            double degrees = TeleportTurn.degrees(from.x(), from.y(), from.z(), from.w(),
                    to.x(), to.y(), to.z(), to.w());
            Rotation before = TeleportTurn.teleported(degrees) ? from : to;
            if (record.state() != State.ENGAGING) {
                // Called off while the engine was turning her: her riders are put back, and she is let go.
                placeRiders(entry.getKey(), frame.get(), before);
                ships.holdStill(entry.getKey(), false);
                handle.ifPresent(h -> letGo(h, record, Optional.of(frame.get().worldAnchor())));
                rosters.remove(entry.getKey());
                LOGGER.info("WARP-SPINDOWN ship={} request={} state={}: hull released after her turn", entry.getKey(),
                        record.request(), record.state());
                continue;
            }
            ships.holdStill(entry.getKey(), true);
            placeRiders(entry.getKey(), frame.get(), before);
        }
    }

    private void queueCorridorMove(ShipHandle ship, WarpRecord record) {
        placeGroups();
        if (aligning.containsKey(ship.ship())) {
            // The engine still has her, turning her onto her lane. The move is named again next tick.
            return;
        }
        int reserved = journalOf(ship.ship()).slot();
        int slot = reserved >= 0 ? reserved : freeSlot();
        Optional<ShipFrame> frame = ships.state().frameOf(ship).value();
        WarpLeg leg = record.leg().orElseThrow();
        if (slot < 0 || frame.isEmpty()) {
            LOGGER.error("WARP-MOVE ship={} has no corridor slot or pose; the spin-up is aborted", ship.ship());
            fail(ship, record, "no corridor slot was free");
            return;
        }
        WorldPoint at = groupPlace(ship.ship(), slot, leg);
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

    /** A login can have seen the reserved move before we learnt that it never happened. */
    private void withdrawDeparture(WarpJournal journal, long request) {
        long placed = lastPlaced(journal);
        ShipKey ship = journal.ship();
        journals.put(ship, new WarpJournal(ship, request, WarpJournal.Stage.NONE, -1, Optional.empty(), placed));
        if (journal.stage() == WarpJournal.Stage.CORRIDOR_INTENT) {
            for (UUID id : List.copyOf(placeOnJoin.keySet())) {
                WarpJournal.CrewRecord record = crewRecords.get(id);
                if (record != null && ship.equals(record.ship()) && record.moveGeneration() == placed) {
                    cancelReturn(id);
                }
            }
        }
    }

    /** The spin-up could not take her into the corridor: she is let go where she is and the field has vented. */
    private void fail(ShipHandle ship, WarpRecord record, String why) {
        letGo(ship, record, ships.state().frameOf(ship).value().map(ShipFrame::worldAnchor));
        cleanUp(ship.ship());
        WarpJournal journal = journalOf(ship.ship());
        // The hull has not moved. A reserved generation is not a completed jump.
        if (journal.stage() == WarpJournal.Stage.CORRIDOR_INTENT || journal.stage() == WarpJournal.Stage.NONE) {
            withdrawDeparture(journal, journal.request());
        }
        records.put(ship.ship(), settled(record, State.COOLDOWN, Warp.DropCause.DESTINATION_LOST));
        sources.crewMessage().accept(ship.ship(), "Warp drive failed to engage: " + why + ". The field vented.");
        dirty = true;
    }

    /**
     * Exacthull finding 4 (b): her join passed its tear's tick still waiting for its ground. The crews told of her
     * tear are told it is held, so no film rips the wall before she comes or gives her up as late; her real tear is
     * told from {@link #enter} when she is moved, as every tear is.
     */
    private void tellHeld(PendingMove move, int waited) {
        WarpRecord.Bubble bubble = move.join().orElseThrow();
        Optional<Warp.Breach> cue = cueOf(move.ship(), bubble.host(), bubble.side(), Warp.BreachStage.HELD, 0);
        if (cue.isEmpty()) {
            return;
        }
        sendBreach(move.ship(), cue.get(), tearCrews(move.ship(), bubble.host()), server.getPlayerList().getPlayers());
        LOGGER.info("WARP-BREACH stage=HELD chaser={} host={} her place's ground is not built after {} ticks: the"
                + " tear waits for it tick={}", move.ship(), bubble.host(), waited, clock);
    }

    /**
     * Exacthull finding 3, said by the server: her lead is over and her Helm answers again, told to her own crew the
     * tick she is let go, and to nobody else ({@link WarpChaseRules#freedCrews}).
     */
    private void tellFree(ShipKey guest, ShipKey host, dev.voidcraft.domain.warp.BubbleSlots.Side side) {
        Optional<Warp.Breach> cue = cueOf(guest, host, side, Warp.BreachStage.FREE, 0);
        if (cue.isEmpty()) {
            return;
        }
        sendBreach(guest, cue.get(), WarpChaseRules.freedCrews(guest), server.getPlayerList().getPlayers());
        LOGGER.info("WARP-BREACH stage=FREE chaser={} host={} her lead is over: her Helm answers again tick={}", guest,
                host, clock);
    }

    /**
     * Exacthull finding 4 (e): a ship still where she stood has waited {@link MoveWaits#STAND_DOWN_TICKS} for her
     * corridor's ground. She stands down where she is: nothing was moved, so her journal goes back to no move and
     * gives up its slot, her tickets are let go, her field vents, and her crew are told why. Never a move without
     * ground; a ship already in the corridor is never stood down here.
     */
    private void standDownUnmoved(PendingMove move, int waited) {
        ShipKey ship = move.ship();
        WarpRecord record = recordOf(ship);
        WarpJournal journal = journalOf(ship);
        Optional<ShipHandle> handle = ships.directory().resolve(ship).value();
        LOGGER.warn("WARP-STANDDOWN ship={} request={} her corridor's chunks were not built after {} ticks: she stands"
                + " down where she is, never moved (slot {} given up)", ship, record.request(), waited, journal.slot());
        if (handle.isPresent()) {
            letGo(handle.get(), record, ships.state().frameOf(handle.get()).value().map(ShipFrame::worldAnchor));
        } else {
            ships.holdStill(ship, false);
        }
        cleanUp(ship);
        records.put(ship, settled(record, State.COOLDOWN, Warp.DropCause.DESTINATION_LOST));
        withdrawDeparture(journal, record.request());
        sources.crewMessage().accept(ship, "Warp stood down: the corridor did not load in 3 minutes, and she never"
                + " moves without her ground. She has not moved; the field vented.");
        dirty = true;
    }

    // -------------------------------------------------------------------------------------------------- P8

    /**
     * P8: recovery, moves whose journal entries are durable, moves the engine has finished, the bubble's riders,
     * and players placed back aboard on rejoin.
     *
     * @param tick the tick
     */
    /** What a pending move whose journal entry is on disk does on this tick. */
    enum MoveGate {
        /** Her destination's chunks are not built: she waits, however long they take (ADR-0171 Amendment 13). */
        CHUNKS,
        /** ADR-0187: a join, ready, held for its tear's own tick. */
        TEAR,
        /** Made now. */
        MOVE
    }

    /**
     * @param ready whether every chunk she will stand in is built
     * @param clock the tick
     * @param notBefore the first tick she may be moved on: a join's tear, 0 otherwise
     * @return what she does: a join whose chunks are slow waits past its tear for them, as every move does
     */
    static MoveGate moveGate(boolean ready, long clock, long notBefore) {
        if (!ready) {
            return MoveGate.CHUNKS;
        }
        if (clock < notBefore) {
            return MoveGate.TEAR;
        }
        return MoveGate.MOVE;
    }

    public void p8(TickStamp tick) {
        endRetired();
        recover();
        // ADR-0187 D20: chasers fly to her and hold station beside her; one who comes level is solved at once; the ship
        // chased waits at the end of her lane for a late break-in, and those beside her follow her new end.
        ChasePacer.Transits transits = transits(tick);
        levelled.addAll(pacer.keepChasers(chases, transits, clock));
        chase();
        pacer.holdHosts(chases, transits, clock);
        levelled.addAll(pacer.keepChasers(chases, transits, clock));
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
            if (aligning.containsKey(move.ship())) {
                // Still turning onto her lane: the next move waits for that one to settle.
                continue;
            }
            if (move.generation() > acknowledged && !store.savesRefused()) {
                // A write that failed is never retried by the store: past a while, the journal is saved again
                // under a new generation and the move waits for that one (Issue #43 review).
                if (waitingForSave.merge(move.ship(), 1, Integer::sum) >= SAVE_RETRY_TICKS) {
                    waitingForSave.remove(move.ship());
                    LOGGER.warn("WARP-MOVE ship={} journal entry not on disk after {} ticks ({}); saving again",
                            move.ship(), SAVE_RETRY_TICKS, store.lastFailure().map(Throwable::getMessage)
                                    .orElse("no failure reported"));
                    pendingMoves.put(move.ship(), new PendingMove(move.ship(), move.request(), saveNow(),
                            move.target(), move.corridor(), move.cause(), move.join(), move.notBefore()));
                }
                continue;
            }
            waitingForSave.remove(move.ship());
            if (!faultPause.isEmpty() && faultPause.equals(move.purpose())) {
                if (faultPaused.add(move.ship())) {
                    LOGGER.warn("WARP-FAULTPAUSE ship={} request={} move={} journalled and acknowledged; held",
                            move.ship(), move.request(), faultPause);
                }
                continue;
            }
            // Destination preparation: every chunk she and her riders will stand in is built before the hull is
            // moved into it, so the engine, the server's collision checks and every client meet her there; until
            // they are, she waits and the log says so.
            WorldPoint at = move.target().frame().worldAnchor();
            String purpose = move.purpose();
            boolean still = move.corridor() || move.join().isPresent();
            prepare(move.ship(), purpose, at, still ? 0 : move.target().linearVelocity().x(),
                    still ? 0 : move.target().linearVelocity().z());
            boolean ready = prepared(move.ship(), purpose);
            // ADR-0187 C7: a join is saved and its chunks built ahead, and made on the tear's own tick.
            MoveGate gate = moveGate(ready, clock, move.notBefore());
            // Still where she stood: her move into the corridor, which alone may give up (exacthull finding 4).
            boolean departing = move.corridor() && journalOf(move.ship()).stage() == WarpJournal.Stage.CORRIDOR_INTENT
                    && recordOf(move.ship()).state() == State.ENGAGING;
            MoveWaits.Step wait = moveWaits.step(move.ship(), gate, clock, move.notBefore(), move.join().isPresent(),
                    departing);
            // From the tear on, a join still waiting for its chunks is called off too when there is nothing to join.
            if (gate != MoveGate.TEAR && clock >= move.notBefore() && move.join().isPresent() && !stillJoinable(move)) {
                continue;
            }
            if (wait.holdTear()) {
                tellHeld(move, wait.waited());
            }
            if (wait.warn()) {
                // She waits before the snap, never after it, however long her chunks take (the Cosco hang).
                LOGGER.warn("WARP-MOVE ship={} {} chunks not built after {} ticks ({} tickets to put down); she"
                        + " waits for them", move.ship(), purpose, wait.waited(), tickets.waiting());
            }
            if (wait.standDown()) {
                standDownUnmoved(move, wait.waited());
                continue;
            }
            if (gate != MoveGate.MOVE) {
                continue;
            }
            if (wait.waited() > 0) {
                LOGGER.info("WARP-MOVE ship={} waited {} ticks for her {} chunks{}", move.ship(), wait.waited(),
                        purpose, moveWaits.tearHeld(move.ship()) ? " (her tear was told held)" : "");
            }
            moveWaits.forget(move.ship());
            pendingMoves.remove(move.ship());
            enter(move);
        }
        for (Map.Entry<ShipKey, Long> entry : List.copyOf(arrivalReleaseAt.entrySet())) {
            if (clock >= entry.getValue()) {
                arrivalReleaseAt.remove(entry.getKey());
                release(entry.getKey(), "arrival");
                // She stands in her place now, and the world's own hulls answer for it.
                arrivalPlaces.forget(entry.getKey());
            }
        }
        for (Settling s : List.copyOf(settling.values())) {
            settle(s, tick);
        }
        settleAligning();
        keepAboard();
        resendHulls();
        lookForDeleted();
        checkBubbles();
        placeRejoined();
        crew.settle(server);
    }

    private void enter(PendingMove move) {
        Optional<ShipHandle> handle = ships.directory().resolve(move.ship()).value();
        if (handle.isEmpty()) {
            LOGGER.warn("WARP-MOVE ship={} is not active; her move waits for recovery", move.ship());
            recovering.put(move.ship(), true);
            return;
        }
        Optional<ShipFrame> before = ships.state().frameOf(handle.get()).value();
        // The journal and destination chunks can take several ticks. Validate both ends again
        // before releasing anybody from the deck or handing the hull to the native engine.
        if (move.corridor() && (recordOf(move.ship()).state() != State.ENGAGING
                || !SpaceDimension.KEY.equals(move.target().frame().dimension())
                || before.filter(frame -> SpaceDimension.KEY.equals(frame.dimension())).isEmpty())) {
            fail(handle.get(), recordOf(move.ship()), "she is no longer ready to leave space");
            return;
        }
        // The bubble carries whoever is aboard as the move is made, where they stand now: not who stood where at
        // ENGAGE (Issue #43 review: a rider who walked aft in transit was put back on the bridge, one who stepped off
        // in the spin-up was carried into the corridor, and a restart or a rejoin left people behind).
        List<Rider> aboard = takeRoster(handle.get());
        rosters.put(move.ship(), aboard);
        LOGGER.info("WARP-ROSTER ship={} into={} riders={}", move.ship(), move.corridor() ? "corridor" : "lane",
                aboard.size());
        logLeftBehind(handle.get(), move, aboard);
        for (Rider rider : aboard) {
            ServerPlayer player = rider.player() ? server.getPlayerList().getPlayer(rider.id()) : null;
            if (player != null && player.isPassenger() && passenger(player).dismount()) {
                // Seats move with their hull. A boat or a minecart goes as a separate rider.
                player.stopRiding();
            }
            if (player != null && !player.isPassenger()) {
                crew.release(player);
            }
        }
        List<ChunkPos> tickets = List.of();
        Motion target = move.target();
        if (!move.corridor() && move.join().isEmpty()) {
            // She is let go before the placement, so the engine rebuilds her body at the velocity she is given.
            ships.holdStill(move.ship(), false);
            // Issue #664 (B6): a hull the warp held, let go where she was moved, settles as recovery.
            dev.voidcraft.bootstrap.collision.SoftContactGrants.recovery(move.ship(),
                    dev.voidcraft.model.collision.ContactAuthorization.Cause.TELEPORTED);
            target = laneMotion(move.target(), aboard);
        }
        WorldPoint source = before.map(ShipFrame::worldAnchor).orElse(move.target().frame().worldAnchor());
        float radius = ships.blocks().extentOf(handle.get()).value().map(WarpRuntime::radiusOf).orElse(16f);
        Rotation from = before.map(ShipFrame::rotation).orElse(target.frame().rotation());
        try {
            if (move.corridor()) {
                // Those who watch her go keep her hull until she has been seen to.
                ships.watchDeparture(move.ship());
            }
            ShipHandle fenced = ships.beginWarpMove(handle.get(), target);
            settling.put(move.ship(), new Settling(move.ship(), move.request(), fenced, move.corridor(), target,
                    tickets, source, radius, from, move.join()));
            lastMoveClock = clock;
            LOGGER.info("WARP-MOVE ship={} request={} into={} at={} velocity={} riders={}", move.ship(),
                    move.request(), move.join().isPresent() ? "bubble" : move.corridor() ? "corridor" : "lane",
                    target.frame().worldAnchor(), target.linearVelocity(), aboard.size());
            move.join().ifPresent(join -> tellBreach(move.ship(), join.host(), join.side(), Warp.BreachStage.TEAR, 0));
            if (!move.corridor() && move.join().isEmpty()) {
                // Told as she is sent, not once she has settled: those watching have the net to draw before she comes
                // through it, and must know not to show her standing there first.
                WarpRecord record = recordOf(move.ship());
                announce(move.ship(), record.state() == State.ARRIVING ? Warp.EventKind.ARRIVE
                        : Warp.EventKind.DROP_OUT, target.frame().worldAnchor(), radius, record);
            }
        } catch (RuntimeException refused) {
            LOGGER.error("WARP-MOVE ship={} was refused by the engine: {}", move.ship(), refused.getMessage());
            releaseTickets(tickets);
            recovering.put(move.ship(), true);
            move.join().ifPresent(join -> failChase(move.ship(), Refusal.UNAVAILABLE));
        }
    }

    /**
     * Names every player near her whom her move leaves behind, and where they are, so a live run can tell that they
     * stay there (ADR-0171 Amendment 9: no drag by her teleport, "VS-DRAG", and no report in her old frame,
     * "VS-REPORT", carries them into her new place).
     */
    private void logLeftBehind(ShipHandle ship, PendingMove move, List<Rider> aboard) {
        ServerLevel level = server.getLevel(SpaceDimension.LEVEL);
        Optional<ShipFrame> frame = ships.state().frameOf(ship).value();
        if (level == null || frame.isEmpty()) {
            return;
        }
        float radius = ships.blocks().extentOf(ship).value().map(WarpRuntime::radiusOf).orElse(16f);
        Set<UUID> riders = new java.util.HashSet<>();
        aboard.forEach(rider -> riders.add(rider.id()));
        for (ServerPlayer player : level.players()) {
            WorldPoint at = new WorldPoint(player.getX(), player.getY(), player.getZ());
            double from = distance(at, frame.get().worldAnchor());
            if (!riders.contains(player.getUUID()) && from <= radius + LEFT_BEHIND_METRES) {
                LOGGER.info("WARP-LEFT-BEHIND ship={} into={} player={} at=({}, {}, {}) {} m from her flying={}:"
                        + " not on her roster, stays here", move.ship(), move.corridor() ? "corridor" : "lane",
                        player.getGameProfile().getName(), Math.round(at.x()), Math.round(at.y()), Math.round(at.z()),
                        Math.round(from), player.getAbilities().flying);
            }
        }
    }

    /** How far beyond her radius a player her move leaves behind is still named in the log, metres. */
    private static final double LEFT_BEHIND_METRES = 64;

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
        ShipHandle handle = ships.directory().resolve(s.ship).value().orElse(null);
        if (handle == null) {
            recovering.put(s.ship, true);
            releaseTickets(s.tickets);
            return;
        }
        driftLogged.clear();
        placeRiders(s.ship, frame.get(), s.before);
        settledAt.put(s.ship, clock);
        WarpRecord record = recordOf(s.ship);
        WarpJournal journal = journalOf(s.ship);
        if (s.join.isPresent()) {
            settleJoin(s, journal);
        } else if (s.corridor) {
            ships.holdStill(s.ship, true);
            journals.put(s.ship, new WarpJournal(s.ship, s.request, WarpJournal.Stage.IN_CORRIDOR, journal.slot(),
                    journal.target(), journal.moveGeneration()));
            apply(handle, machine.departed(record, s.request, clock), tick, false);
            // Her real snap: the leader's is the group's, from which the others' beats count.
            groups.of(s.ship).ifPresent(g -> g.went(s.ship, clock));
            announce(s.ship, Warp.EventKind.DEPART, s.source, s.radius, record);
            // Held again from when she is told to have gone: her move may have taken a while to settle.
            ships.watchDeparture(s.ship);
            departedFrom.put(s.ship, s.source);
            record.leg().ifPresent(leg -> arrivalPlaces.departed(s.ship, leg.lane().toString(), s.source));
            record.leg().ifPresent(leg -> lanePoint(s.ship, leg, 1000, true)
                    .map(at -> arrivalPlaces.formationPoint(s.ship, leg.lane().toString(), at)).ifPresent(at -> {
                WorldVector along = direction(s.ship, leg).orElse(new WorldVector(0, 0, 0));
                prepare(s.ship, "arrival", at, along.x() * config.arrivalSpeed(), along.z() * config.arrivalSpeed());
            }));
            LOGGER.info("WARP-DEPART ship={} request={} slot={} tick={}{}", s.ship, s.request, journal.slot(), clock,
                    groups.of(s.ship).map(g -> " place=" + g.place(s.ship) + " beat=" + g.beatTicks(s.ship))
                            .orElse(""));
        } else {
            ships.holdStill(s.ship, false);
            // Issue #664 (B6): a hull the warp held, let go where she was moved, settles as recovery.
            dev.voidcraft.bootstrap.collision.SoftContactGrants.recovery(s.ship,
                    dev.voidcraft.model.collision.ContactAuthorization.Cause.TELEPORTED);
            journals.put(s.ship, new WarpJournal(s.ship, s.request, WarpJournal.Stage.NONE, -1, Optional.empty(),
                    journal.moveGeneration()));
            Warp.State was = record.state();
            Optional<WarpLeg> flown = record.leg();
            apply(handle, machine.placed(record, s.request, clock), tick, false);
            if (was == State.ARRIVING && flown.filter(WarpLeg::inSystem).isPresent()) {
                arrivals.add(new Arrival(s.ship, flown.get(), clock + ARRIVAL_ENTRY_DELAY_TICKS));
            }
            rosters.remove(s.ship);
            departedFrom.remove(s.ship);
            release(s.ship, "corridor");
            release(s.ship, "recover");
            arrivalReleaseAt.put(s.ship, clock + ARRIVAL_HOLD_TICKS);
            LOGGER.info("WARP-{} ship={} request={} reached={} at={} tick={}", was == State.ARRIVING ? "ARRIVE"
                    : "DROPOUT", s.ship, s.request, record.reachedPermille(), frame.get().worldAnchor(), clock);
        }
        dirty = true;
        releaseTickets(s.tickets);
    }

    /** Her bow's compass yaw in Minecraft's sense (0 = south, +z; 90 = west), degrees. */
    private static double yawOf(ShipFrame frame) {
        return dev.voidcraft.model.warp.WarpHeading.yawDegrees(frame.rotation());
    }

    /**
     * Puts her riders back aboard after a move, where they stood in her; players also turned as far as she turned,
     * so one facing her viewscreen still faces it when she swings onto her lane at the snap.
     */
    private void placeRiders(ShipKey ship, ShipFrame frame, Rotation before) {
        ServerLevel level = server.getLevel(SpaceDimension.LEVEL);
        if (level == null) {
            return;
        }
        // The fence can last several ticks. A rider may die or change worlds before
        // the new frame is published. Neither the move nor its watch may reclaim them.
        List<Rider> aboard = new ArrayList<>(rosters.getOrDefault(ship, List.of()));
        Map<UUID, Rider> watched = new java.util.LinkedHashMap<>();
        aboard.removeIf(rider -> {
            if (!rider.player()) {
                return false;
            }
            ServerPlayer player = server.getPlayerList().getPlayer(rider.id());
            if (player == null || !player.isAlive() || player.isRemoved() || player.level() != level) {
                return true;
            }
            // The live roster holds newer local feet than the pending login.
            if (placeOnJoin.containsKey(rider.id())) {
                cancelReturn(rider.id());
            }
            watched.put(rider.id(), rider);
            return false;
        });
        rosters.put(ship, aboard);
        watches.begin(ship, watched, clock);
        for (Rider rider : aboard) {
            WorldPoint at = frame.toWorld(rider.local());
            if (rider.player()) {
                ServerPlayer player = server.getPlayerList().getPlayer(rider.id());
                if (player != null && !player.isPassenger()) {
                    LOGGER.info("WARP-PLACE ship={} rider={} local={} at={} frame={} from=({}, {}, {})", ship,
                            rider.name(), rider.local(), at, frame.worldAnchor(), Math.round(player.getX()),
                            Math.round(player.getY()), Math.round(player.getZ()));
                    crew.placeAfterTurn(player, level, frame, rider.local(), before);
                    player.resetFallDistance();
                }
            } else {
                Entity entity = level.getEntity(rider.id());
                if (entity != null && entity.isAlive() && !entity.isPassenger()) {
                    entity.teleportTo(at.x(), at.y(), at.z());
                    if (!before.equals(frame.rotation())) {
                        var look = ShipCrewCarrier.carriedLook(before, frame.rotation(), entity.getYRot(),
                                entity.getXRot());
                        entity.setYRot(look.yaw());
                        entity.setXRot(look.pitch());
                        entity.setYHeadRot(look.yaw());
                        entity.setYBodyRot(look.yaw());
                    }
                    entity.setDeltaMovement(0, 0, 0);
                }
            }
        }
    }

    /**
     * @param extent her blocks
     * @param local a point in her frame
     * @return how far the point is outside the box her blocks fill, 0 inside it
     */
    static double outside(BlockRegion extent, ModelPoint local) {
        double dx = Math.max(Math.max(extent.min().x() - local.x(), local.x() - (extent.max().x() + 1)), 0);
        double dy = Math.max(Math.max(extent.min().y() - local.y(), local.y() - (extent.max().y() + 1)), 0);
        double dz = Math.max(Math.max(extent.min().z() - local.z(), local.z() - (extent.max().z() + 1)), 0);
        return Math.sqrt(dx * dx + dy * dy + dz * dz);
    }

    /**
     * A server teleport can take somebody away even after the bubble has gone. Client movement
     * corrections never come here: they may still be reporting the deck before the jump.
     *
     * @param player who was just moved by the server
     */
    public void serverTeleport(ServerPlayer player) {
        UUID rider = player.getUUID();
        // Fabric JOIN precedes vanilla's first position packet. Registration in
        // PlayerList follows it. Only the registered visit can cancel a return.
        if (server.getPlayerList().getPlayer(rider) != player) {
            return;
        }
        if (placeOnJoin.containsKey(rider)) {
            cancelReturn(rider);
        }
        // A command can arrive while the hull is fenced, before there is a watch.
        // Our own placement happens after the fence has been removed.
        if (!settling.isEmpty() || !aligning.isEmpty()) {
            for (Map.Entry<ShipKey, List<Rider>> entry : rosters.entrySet()) {
                if ((settling.containsKey(entry.getKey()) || aligning.containsKey(entry.getKey()))
                        && entry.getValue().stream().anyMatch(one -> one.id().equals(rider))) {
                    entry.setValue(without(entry.getValue(), rider));
                    outsideSince.remove(rider);
                    putOff(rider, player.getGameProfile().getName(), "teleported", () -> { });
                }
            }
        }
        if (watches.isEmpty() || !watches.watching(rider)) {
            return;
        }
        for (ShipKey ship : watches.ships(clock)) {
            if (!watches.riders(ship).containsKey(rider)) {
                continue;
            }
            Optional<ShipHandle> handle = ships.directory().resolve(ship).value();
            Optional<ShipFrame> frame = handle.flatMap(h -> ships.state().frameOf(h).value());
            Optional<BlockRegion> extent = handle.flatMap(h -> ships.blocks().extentOf(h).value());
            if (player.level() != server.getLevel(SpaceDimension.LEVEL)
                    || frame.isPresent() && extent.isPresent() && WarpPlacementWatch.thrownOff(
                            outside(extent.get(), frame.get().toModel(positionOf(player))) * frame.get().scale())) {
                putOff(rider, player.getGameProfile().getName(), "teleported", () -> { });
                return;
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
        for (ShipKey ship : watches.ships(clock)) {
            if (level == null) {
                watches.end(ship);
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
            for (Rider rider : watches.riders(ship).values()) {
                ServerPlayer player = server.getPlayerList().getPlayer(rider.id());
                if (player == null || player.isPassenger() || !player.isAlive() || player.level() != level) {
                    continue;
                }
                WorldPoint now = new WorldPoint(player.getX(), player.getY(), player.getZ());
                if (ShipCrewCarrier.inside(extent.get(), ShipCrewCarrier.feetOf(frame.get(), now,
                        player.getEyeHeight()))) {
                    continue;
                }
                double off = distance(now, frame.get().toWorld(rider.local()));
                double outside = outside(extent.get(), frame.get().toModel(now)) * frame.get().scale();
                if (!watches.putBack(ship, rider.id(), clock, outside)) {
                    continue;
                }
                LOGGER.warn("WARP-REPLACE ship={} rider={} was {} m from her after the move ({} m outside her hull);"
                        + " put back aboard ({}/{})", ship, rider.name(), Math.round(off), Math.round(outside),
                        watches.tries(ship, rider.id()), PLACEMENT_WATCH_TRIES);
                crew.place(player, level, frame.get(), rider.local());
                player.resetFallDistance();
                // One set owed to a player at a time: a second put-back starts it again and does not add to it.
                resends.removeIf(due -> due.player().equals(rider.id()));
                for (int after : RESEND_AFTER_TICKS) {
                    resends.add(new Resend(rider.id(), ship, clock + after));
                }
            }
        }
    }

    /**
     * Moves a rider off her by the server's own doing (overboard, stranded, taken elsewhere): they leave every
     * placement watch first, so none of them is put back aboard as though the jump had thrown them (finding 1 of the
     * 2026-12-28 live run), and blocks owed to them for a put-back are no longer sent.
     *
     * @param rider the rider
     * @param name their name, for the log
     * @param why what took them off her
     * @param move the server's move, empty when they are already gone
     */
    private void putOff(UUID rider, String name, String why, Runnable move) {
        if (watches.putOff(rider, move)) {
            resends.removeIf(due -> due.player().equals(rider));
            LOGGER.info("WARP-UNWATCH rider={} why={}: the server put them off her; no placement watch puts them back",
                    name, why);
        }
    }

    /** Sends the players put back aboard the blocks of their ship again (see {@link #RESEND_AFTER_TICKS}). */
    private void resendHulls() {
        if (resends.isEmpty()) {
            return;
        }
        ServerLevel level = server.getLevel(SpaceDimension.LEVEL);
        for (Resend due : List.copyOf(resends)) {
            if (clock < due.at()) {
                continue;
            }
            resends.remove(due);
            ServerPlayer player = server.getPlayerList().getPlayer(due.player());
            Optional<BlockRegion> extent = ships.directory().resolve(due.ship()).value()
                    .flatMap(h -> ships.blocks().extentOf(h).value());
            if (level == null || player == null || player.level() != level || extent.isEmpty()) {
                continue;
            }
            int sent = WarpPackets.sendChunks(player, level, hullChunks(extent.get()));
            LOGGER.info("WARP-RESEND ship={} rider={} chunks={}", due.ship(), player.getGameProfile().getName(), sent);
        }
    }

    /** @return the chunks a hull's blocks are in */
    static List<ChunkPos> hullChunks(BlockRegion extent) {
        List<ChunkPos> chunks = new ArrayList<>();
        for (int x = extent.min().x() >> 4; x <= extent.max().x() >> 4; x++) {
            for (int z = extent.min().z() >> 4; z <= extent.max().z() >> 4; z++) {
                chunks.add(new ChunkPos(x, z));
            }
        }
        return chunks;
    }

    /**
     * The engine has retired a ship (the adapter's lifecycle event): Voidcraft deleted her, or she was gone for its
     * whole retention window. Called on the server thread while the adapter still knows her; her warp ends at the
     * next P8, in whatever state it is.
     *
     * @param ship the ship
     */
    public void retired(ShipKey ship) {
        retiredShips.add(Objects.requireNonNull(ship, "ship"));
    }

    private void endRetired() {
        for (ShipKey ship : List.copyOf(retiredShips)) {
            retiredShips.remove(ship);
            end(ship, "deleted");
        }
    }

    /**
     * The backstop for a ship deleted some other way than through Voidcraft (an operator's own engine command): once a
     * second, a ship at warp that the adapter still tracks but the engine no longer holds, {@link WarpLostShips#LOOKS}
     * looks running (ten seconds), is handed to the adapter as deleted, which retires her (and so ends her warp)
     * through the same event.
     */
    private void lookForDeleted() {
        if (clock % 20 != 0) {
            return;
        }
        List<ShipKey> warping = new ArrayList<>();
        for (WarpRecord record : records.values()) {
            if (busy(record.state()) || recovering.containsKey(record.ship())) {
                warping.add(record.ship());
            }
        }
        if (warping.isEmpty()) {
            return;
        }
        Optional<Set<Long>> known = ships.engineIds();
        for (ShipKey ship : lostShips.look(warping, key -> held(ships.engineIdFor(key), known))) {
            ships.engineIdFor(ship).ifPresent(id -> LOGGER.warn("WARP-LOST ship={} engine={} is held by the engine no"
                    + " longer; handed to the adapter as deleted ({})", ship, id, ships.retireDeleted(id)));
        }
    }

    /**
     * Ends a ship's warp because she is gone: whoever is still in her corridor slot is put out on her lane (told where
     * they are), a spin-up being watched is called off for its watchers, her slot, tickets, roster and every move in
     * hand are let go, her drive stands down, and everyone told she was under way is released. Works from any state:
     * spinning up, turning onto her lane, a move pending or settling, in transit, in recovery.
     */
    private void end(ShipKey ship, String why) {
        WarpRecord record = recordOf(ship);
        WarpJournal journal = journalOf(ship);
        boolean held = busy(record.state()) || recovering.containsKey(ship) || settling.containsKey(ship)
                || pendingMoves.containsKey(ship) || aligning.containsKey(ship) || journal.stage()
                != WarpJournal.Stage.NONE || journal.slot() >= 0;
        List<WarpAudience.Release> releases = audience.ended(ship);
        armedBeside.left(ship);
        if (!held && releases.isEmpty()) {
            return;
        }
        ServerLevel level = server.getLevel(SpaceDimension.LEVEL);
        Optional<WorldPoint> lane = record.leg().flatMap(leg -> lanePoint(ship, leg, Math.min(999,
                WarpMachine.reachedAt(record, clock)), false));
        int stranded = 0;
        if (journal.slot() >= 0 && level != null && lane.isPresent()) {
            // A guest's crew stand round her own place in the bubble, which can be over a kilometre from its slot
            // point (ADR-0187 C6).
            WorldPoint slot = record.bubble().isPresent() ? heldAt(journal) : slotPoint(journal.slot());
            Set<UUID> riders = new java.util.HashSet<>();
            for (Rider rider : rosters.getOrDefault(ship, List.of())) {
                riders.add(rider.id());
                Entity entity = rider.player() ? server.getPlayerList().getPlayer(rider.id())
                        : level.getEntity(rider.id());
                if (entity != null && !entity.isRemoved() && entity.level() == level && distance(slot,
                        new WorldPoint(entity.getX(), entity.getY(), entity.getZ())) <= IN_CORRIDOR_METRES) {
                    strand(entity, level, lane.get(), record);
                    stranded++;
                }
            }
            // Nobody may be left in a slot whose ship has gone, rostered or not (one who came aboard late); but a slot
            // her group, or the group she was foreseen with at ARM, is still moving through is theirs, and so are the
            // crews standing in it.
            boolean theirs = slotHeldByOthers(ship, journal.slot(), journals, other -> false);
            for (ServerPlayer player : level.players()) {
                if (!theirs && !riders.contains(player.getUUID()) && distance(slot, new WorldPoint(player.getX(),
                        player.getY(), player.getZ())) <= IN_CORRIDOR_METRES) {
                    strand(player, level, lane.get(), record);
                    stranded++;
                }
            }
        }
        // Her crew who were offline: put on her lane when they come back, not into an empty slot.
        for (Map.Entry<UUID, WarpJournal.CrewRecord> crewRecord : List.copyOf(crewRecords.entrySet())) {
            if (crewRecord.getValue().ship().equals(ship)) {
                crewRecords.remove(crewRecord.getKey());
                placeOnJoin.remove(crewRecord.getKey());
                if (server.getPlayerList().getPlayer(crewRecord.getKey()) == null) {
                    strandedOnJoin.put(crewRecord.getKey(), journal.slot() >= 0 ? lane : Optional.empty());
                }
            }
        }
        Warp.Event spinUp = spinningUp.remove(ship);
        if (spinUp != null && record.state() == State.ENGAGING) {
            announce(ship, Warp.EventKind.CANCEL, new WorldPoint(spinUp.x(), spinUp.y(), spinUp.z()),
                    spinUp.radius(), record);
        }
        spinUpTold.remove(ship);
        LOGGER.warn("WARP-LOST ship={} {} in {} (stage={} slot={} recovering={} settling={}); her warp is ended,"
                + " stranded={} released={}", ship, why, record.state(), journal.stage(), journal.slot(),
                recovering.containsKey(ship), settling.containsKey(ship), stranded, releases.size());
        recovering.remove(ship);
        recoveryLoads.remove(ship);
        storms.ended(ship);
        settling.remove(ship);
        aligning.remove(ship);
        settledAt.remove(ship);
        watches.end(ship);
        faultPaused.remove(ship);
        resends.removeIf(due -> due.ship().equals(ship));
        endSwing(ship);
        demands.remove(ship);
        cleanUp(ship);
        records.put(ship, settled(record, State.IDLE, Warp.DropCause.NONE));
        journals.put(ship, new WarpJournal(ship, record.request(), WarpJournal.Stage.NONE, -1, Optional.empty(),
                journal.moveGeneration()));
        lastSent.put(ship, progressOf(ship));
        release(releases);
        dirty = true;
    }

    /** One left in the slot of a ship that is gone: put out on her lane where she had got to, and told so. */
    private void strand(Entity entity, ServerLevel level, WorldPoint at, WarpRecord record) {
        outsideSince.remove(entity.getUUID());
        if (entity instanceof ServerPlayer player) {
            putOff(player.getUUID(), player.getGameProfile().getName(), "stranded", () -> {
                crew.release(player);
                player.teleportTo(level, at.x(), at.y(), at.z(), player.getYRot(), player.getXRot());
                player.setDeltaMovement(0, 0, 0);
                player.resetFallDistance();
            });
            tellStranded(player, record);
            LOGGER.info("WARP-STRANDED rider={} at={}", player.getGameProfile().getName(), at);
        } else {
            putOff(entity.getUUID(), entity.getUUID().toString(), "stranded", () -> {
                entity.teleportTo(at.x(), at.y(), at.z());
                entity.setDeltaMovement(0, 0, 0);
            });
        }
    }

    private static void tellStranded(ServerPlayer player, WarpRecord record) {
        dev.voidcraft.adapter.fabric.warp.WarpChat.tell(player, record.leg().map(leg -> String.format(Locale.ROOT,
                "Your ship was lost at warp between %s and %s. You are alone between the stars where she was.",
                leg.fromName(), leg.toName())).orElse("Your ship was lost at warp. You are alone between the stars."));
    }

    /** Tells each released player that a ship's warp is no longer theirs, under the id they were told her by. */
    private void release(List<WarpAudience.Release> releases) {
        for (WarpAudience.Release release : releases) {
            ServerPlayer player = server.getPlayerList().getPlayer(release.player());
            if (player != null && release.engineId() >= 0 && WarpPackets.release(player, release.engineId())) {
                LOGGER.info("WARP-RELEASE ship={} engine={} player={}", release.ship(), release.engineId(),
                        player.getGameProfile().getName());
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
            if (held.slot() < 0 || distance(frame.get().worldAnchor(), heldAt(held)) > AT_TARGET_METRES) {
                continue;
            }
            List<Rider> kept = new ArrayList<>();
            for (Rider rider : entry.getValue()) {
                Entity entity = rider.player() ? server.getPlayerList().getPlayer(rider.id())
                        : level.getEntity(rider.id());
                if (entity == null) {
                    kept.add(rider);
                    continue;
                }
                if (entity.level() != level || !entity.isAlive() || entity.isRemoved()) {
                    // Died, or left the dimension: not overboard, and not this bubble's to carry any more.
                    outsideSince.remove(rider.id());
                    putOff(rider.id(), rider.name(), "left", () -> { });
                    LOGGER.info("WARP-LEFT ship={} rider={} alive={} dimension={}", ship, rider.name(),
                            entity.isAlive(), entity.level().dimension().location());
                    continue;
                }
                WorldPoint riderAt = new WorldPoint(entity.getX(), entity.getY(), entity.getZ());
                if (riderTaken(frame.get().worldAnchor(), riderAt)) {
                    // Taken somewhere else (a teleport, a scenario): not dragged back to her lane two seconds later,
                    // nor put back aboard by her placement watch. Measured from her own ship (ADR-0187 C6): a guest
                    // stands far behind the slot point of the bubble she rides.
                    outsideSince.remove(rider.id());
                    putOff(rider.id(), rider.name(), "taken", () -> { });
                    LOGGER.info("WARP-LEFT ship={} rider={} was taken {} km from her ship", ship, rider.name(),
                            Math.round(distance(frame.get().worldAnchor(), riderAt) / 1000));
                    continue;
                }
                boolean outside = entity instanceof ServerPlayer player
                        ? !aboard(player, ship, frame.get(), extent.get())
                        : !inBubble(extent.get(), frame.get().toModel(positionOf(entity))) && !entity.isPassenger();
                if (!outside) {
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
                fallOut(ship, record, rider, entity, level);
            }
            entry.setValue(kept);
        }
    }

    private void fallOut(ShipKey ship, WarpRecord record, Rider rider, Entity entity, ServerLevel level) {
        int reached = WarpMachine.reachedAt(record, clock);
        WarpLeg leg = record.leg().orElseThrow();
        Optional<WorldPoint> point = lanePoint(ship, leg, Math.min(999, reached), false);
        if (point.isEmpty()) {
            return;
        }
        WorldPoint at = point.get();
        if (entity instanceof ServerPlayer player) {
            putOff(rider.id(), rider.name(), "overboard", () -> {
                crew.release(player);
                player.teleportTo(level, at.x(), at.y(), at.z(), player.getYRot(), player.getXRot());
                player.setDeltaMovement(0, 0, 0);
            });
            dev.voidcraft.adapter.fabric.warp.WarpChat.tell(player, String.format(Locale.ROOT,
                    "You fell out of the warp bubble %d%% of the way from %s to %s. You are alone between the"
                            + " stars.", reached / 10, leg.fromName(), leg.toName()));
        } else {
            putOff(rider.id(), rider.name(), "overboard", () -> {
                entity.teleportTo(at.x(), at.y(), at.z());
                entity.setDeltaMovement(0, 0, 0);
            });
        }
        overboard.add(new Overboard(ship, rider.name(), leg.lane(), leg.from(), reached, at, clock));
        // Issue #43: MAN OVERBOARD, for everyone still aboard, and the star map marks where.
        sources.overboardAlert().accept(ship);
        sources.crewMessage().accept(ship, String.format(Locale.ROOT, "MAN OVERBOARD: %s fell out of the bubble %d%%"
                + " of the way from %s to %s. Their position is marked on the star map.", rider.name(), reached / 10,
                leg.fromName(), leg.toName()));
        if (overboard.size() > 256) {
            overboard.remove(0);
        }
        LOGGER.info("WARP-OVERBOARD ship={} rider={} reached={} at={}", ship, rider.name(), reached, at);
    }

    static boolean inBubble(BlockRegion extent, ModelPoint local) {
        return local.x() >= extent.min().x() - BUBBLE_MARGIN && local.x() <= extent.max().x() + 1 + BUBBLE_MARGIN
                && local.y() >= extent.min().y() - BUBBLE_MARGIN
                && local.y() <= extent.max().y() + 1 + 2 * BUBBLE_MARGIN
                && local.z() >= extent.min().z() - BUBBLE_MARGIN && local.z() <= extent.max().z() + 1 + BUBBLE_MARGIN;
    }

    private WarpPassenger passenger(ServerPlayer player) {
        Optional<CrewFooting> footing = sources.footing().apply(player);
        return new WarpPassenger(player.isAlive(), ships.shipMountedBy(player),
                footing.flatMap(place -> ships.shipKeyForEngine(place.ship())), footing.flatMap(CrewFooting::feet));
    }

    private WarpPassenger supportedPassenger(ServerPlayer player) {
        WarpPassenger rider = passenger(player);
        // The engine can see a supporting deck even without a seat or gravity hold.
        // Consult it before falling back to the wider four-metre warp bubble.
        return rider.owner().isPresent() ? rider : rider.supportedBy(ships.shipCarrying(player));
    }

    private static WorldPoint positionOf(Entity entity) {
        return new WorldPoint(entity.getX(), entity.getY(), entity.getZ());
    }

    private boolean aboard(ServerPlayer player, ShipKey ship, ShipFrame frame, BlockRegion extent) {
        WarpPassenger rider = supportedPassenger(player);
        return rider.aboard(ship, extent, rider.local(ship, frame, positionOf(player), player.getEyeHeight()));
    }

    private boolean carried(Entity entity, ShipKey ship, ShipFrame frame, BlockRegion extent) {
        if (entity instanceof ServerPlayer || entity.isPassenger() || !entity.isAlive()
                || !inBubble(extent, frame.toModel(positionOf(entity)))) {
            return false;
        }
        boolean occupied = entity.getPassengers().stream().anyMatch(passenger -> passenger instanceof ServerPlayer p
                && ships.shipMountedBy(p).isEmpty() && aboard(p, ship, frame, extent));
        return WarpPassenger.carryVehicle(entity.shouldBeSaved(), occupied);
    }

    private List<Rider> takeRoster(ShipHandle ship) {
        List<Rider> riders = new ArrayList<>();
        ServerLevel level = server.getLevel(SpaceDimension.LEVEL);
        Optional<ShipFrame> frame = ships.state().frameOf(ship).value();
        Optional<BlockRegion> extent = ships.blocks().extentOf(ship).value();
        if (level == null || frame.isEmpty() || extent.isEmpty()) {
            return riders;
        }
        for (ServerPlayer player : level.players()) {
            WarpPassenger rider = supportedPassenger(player);
            ModelPoint local = rider.local(ship.ship(), frame.get(), positionOf(player), player.getEyeHeight());
            if (rider.aboard(ship.ship(), extent.get(), local) && riders.size() < MAX_PLAYERS) {
                riders.add(new Rider(player.getUUID(), true, player.getGameProfile().getName(), local));
            }
        }
        AABB box = worldBox(frame.get(), extent.get());
        int others = 0;
        for (Entity entity : level.getEntities((Entity) null, box, e -> !(e instanceof ServerPlayer))) {
            if (others < MAX_ENTITIES && carried(entity, ship.ship(), frame.get(), extent.get())) {
                ModelPoint local = frame.get().toModel(positionOf(entity));
                // Named by its type's key, not getName(): that returns a chat Component, which the composition root
                // may not reference (ADR-0002; checkArchitectureBytecode sees it where the source check cannot).
                riders.add(new Rider(entity.getUUID(), false,
                        net.minecraft.world.entity.EntityType.getKey(entity.getType()).getPath(), local));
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
            for (ServerPlayer player : level.players()) {
                if (aboard(player, ship.ship(), frame.get(), extent.get())) {
                    count++;
                }
            }
            return count;
        }
        return level.getEntities((Entity) null, worldBox(frame.get(), extent.get()),
                entity -> carried(entity, ship.ship(), frame.get(), extent.get())).size();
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
            if (seen == WarpRecovery.Seen.GONE && provenGone(ships.savedEngineIdOf(ship), ships.engineIds())) {
                // The engine has no ship of that id, loaded or not: held in quarantine, nobody was told and her riders
                // were left in an empty slot. It ends as a deletion does. A GONE that is only a timeout (a slow load)
                // is still quarantined below, for an operator, since she may yet load (review, 2026-12-28).
                LOGGER.info("WARP-RECOVER ship={} state={} stage={}: {}", ship, record.state(), journal.stage(),
                        decision.reason());
                end(ship, "gone in recovery");
                continue;
            }
            recovering.remove(ship);
            // The tickets that loaded her stay until her warp ends (a resumed transit or a placement needs her
            // loaded until she is moved); every ending releases them.
            recoveryLoads.remove(ship);
            LOGGER.info("WARP-RECOVER ship={} state={} stage={} seen={} action={}: {}", ship, record.state(),
                    journal.stage(), seen, decision.action(), decision.reason());
            Optional<ShipHandle> handle = ships.directory().resolve(ship).value();
            // ADR-0187: a join in hand is finished from where she is, never by moving her again.
            Optional<dev.voidcraft.domain.warp.SlipstreamJoin.Recovered> join = dev.voidcraft.domain.warp.SlipstreamJoin
                    .recover(record, journal, decision.action(), WarpRuntime::slotPoint, journal.target()
                            .map(target -> hostSlotOf(target, journal.slot())).orElse(journal.slot()));
            if (join.isPresent()) {
                handle.ifPresent(h -> ships.holdStill(ship, true));
                handle.ifPresent(h -> rosters.put(ship, takeRoster(h)));
                WarpJournal settledJournal = join.get().journal();
                prepare(ship, "corridor", settledJournal.target().orElse(slotPoint(settledJournal.slot())));
                journals.put(ship, settledJournal);
                records.put(ship, join.get().record());
                // A guest is taken back into her host's group once both are known (ADR-0187 C5).
                join.get().record().bubble().ifPresent(bubble -> reboarding.add(ship));
                dirty = true;
                continue;
            }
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
                    handle.ifPresent(h -> announceCancel(h, record,
                            ships.state().frameOf(h).value().map(ShipFrame::worldAnchor)));
                    cleanUp(ship);
                    records.put(ship, settled(record, State.COOLDOWN, decision.cause()));
                    withdrawDeparture(journal, record.request());
                    sources.crewMessage().accept(ship, "The warp drive was restarted before the bubble formed. The"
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
                    ships.state().frameOf(h).value().ifPresent(frame -> placeRiders(ship, frame, frame.rotation()));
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
                    cleanUp(ship);
                    records.put(ship, settled(record, State.QUARANTINED, decision.cause()));
                }
                case WAIT, JOINED -> { }
            }
            if (decision.action() == WarpRecovery.Action.RESUME_TRANSIT && recordOf(ship).bubble().isPresent()) {
                // A guest saved in her host's slot: taken back into his group once both are known (ADR-0187 C5).
                reboarding.add(ship);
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
        leaveGroup(ship);
        tellOutrun(ship);
        chases.cancel(ship);
        restoredMidWarp.remove(ship);
        // A break-in of hers told and never made, or a warning she was closing, is told it came to nothing.
        tellChaseEndings();
        chaseBlocks.forget(ship);
        reboarding.remove(ship);
        release(ship, "corridor");
        release(ship, "arrival");
        release(ship, "recover");
        release(ship, "join");
        rosters.remove(ship);
        pendingMoves.remove(ship);
        moveWaits.forget(ship);
        waitingForSave.remove(ship);
        laneRetry.remove(ship);
        departedFrom.remove(ship);
        arrivalReleaseAt.remove(ship);
        arrivalPlaces.forget(ship);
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
            } else if (record.state() == State.IDLE
                    && forgetIdle(record.kind(), ships.savedEngineIdOf(ship), ships.engineIds())) {
                records.remove(ship);
                coreLooks.forget(ship);
                trips.forget(ship);
                journals.remove(ship);
                lastSent.remove(ship);
                lastFacts.remove(ship);
                opened.remove(ship);
                endSwing(ship);
                demands.remove(ship);
                dirty = true;
            }
        }
    }

    private WarpRecord settled(WarpRecord record, State state, Warp.DropCause cause) {
        return new WarpRecord(record.ship(), state, record.request(), clock, record.leg(), 0,
                record.servedWattTicks(), record.spentWattTicks(), record.heatMicro(), false, record.transitStartTick(),
                record.transitTicks(), record.reachedPermille(), cause, Refusal.NONE, 0, record.interrupted(), false,
                record.kind());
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
        List<ChunkPos> wantedList = new ArrayList<>(wanted);
        tickets.hold(wantedList);
        release(ship, "recover");
        prepared.computeIfAbsent(ship, ignored -> new HashMap<>()).put("recover",
                new Held(wantedList.get(0), wantedList));
        LOGGER.info("WARP-RECOVER ship={} not loaded; ticketed {} chunks for her hull saved at {}", ship,
                wantedList.size(), at);
        return Optional.of(clock);
    }

    /**
     * @param saved the engine id she is saved under, if the identity map holds her
     * @param known every engine id the world has, loaded or not; empty when the engine cannot be asked
     * @return whether she is shown to be gone, not only taking long to load: never while the engine cannot be asked
     */
    static boolean provenGone(Optional<Long> saved, Optional<Set<Long>> known) {
        return saved.isPresent() && known.isPresent() && !known.get().contains(saved.get());
    }

    /**
     * Whether the idle record of a ship that is not active now is forgotten. Not active is not gone: an unloaded ship,
     * and every ship in the first seconds after a restart, resolves to nothing. Her record holds the way her crew chose
     * (transwarp, riptide), which is kept from one warp to the next and saved; forgotten here, she went by ordinary
     * warp after she next loaded (review, 2026-12-28). So a record holding a choice is forgotten only when she cannot
     * come back: no identity names her any longer, or the engine, asked, holds no ship of her id.
     *
     * @param kind the way her record holds
     * @param saved the engine id she is saved under, if the identity map holds her
     * @param known every engine id the world has, loaded or not; empty when the engine cannot be asked
     * @return whether the record goes
     */
    static boolean forgetIdle(Warp.Kind kind, Optional<Long> saved, Optional<Set<Long>> known) {
        return kind == Warp.Kind.NORMAL || saved.isEmpty() || provenGone(saved, known);
    }

    /**
     * Whether the deletion backstop counts a ship at warp as still held by the engine. A ship the adapter no longer
     * tracks has retired already, or is recovery's to find, so it is not looked for; and an engine that cannot be asked
     * holds every ship, so that a server starting or stopping deletes nobody (review, 2026-12-28).
     *
     * @param engineId her engine id, if the adapter tracks her
     * @param known every engine id the world has, loaded or not; empty when the engine cannot be asked
     * @return false only when the engine was asked and holds no ship of her id
     */
    static boolean held(Optional<Long> engineId, Optional<Set<Long>> known) {
        return engineId.isEmpty() || known.isEmpty() || known.get().contains(engineId.get());
    }

    private WarpRecovery.Seen observe(ShipKey ship, WarpJournal journal) {
        Optional<ShipHandle> handle = ships.directory().resolve(ship).value();
        if (handle.isEmpty()) {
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
        return WarpRecovery.seen(journal, frame.get().worldAnchor(), WarpRuntime::slotPoint, AT_TARGET_METRES);
    }

    // -------------------------------------------------------------------------------------------------- crew

    /**
     * A player leaving: if they were aboard a ship this runtime knows, remember where on her deck, so a warp she makes
     * while they are away puts them back aboard when they rejoin.
     *
     * @param player the player
     */
    public void onDisconnect(ServerPlayer player) {
        // Fabric can deliver channelInactive on Netty. Only the server can read
        // the fleet, consume a roster or take a snapshot of a player's feet.
        if (!server.isSameThread()) {
            server.execute(() -> onDisconnect(player));
            return;
        }
        ServerPlayer current = server.getPlayerList().getPlayer(player.getUUID());
        if (stopped || current != null && current != player) {
            return;
        }
        // Their client forgets every warp; back aboard, they are told her drive afresh.
        carriedBy.remove(player.getUUID());
        // And their scan picture and chase page: the next scan sends them again however little they changed.
        forgetScans(scanSent, player.getUUID());
        forgetScans(chaseSent, player.getUUID());
        audience.disconnected(player.getUUID());
        UUID id = player.getUUID();
        watches.leave(id);
        resends.removeIf(due -> due.player().equals(id));
        if (placeOnJoin.remove(id) != null) {
            // They left again before we could place them. Keep the saved feet.
            rejoinSince.remove(id);
            joined.remove(id);
            return;
        }
        rememberAboard(player);
    }

    private void rememberAboard(ServerPlayer player) {
        UUID id = player.getUUID();
        // The engine may have fenced the hull and withdrawn its frame. The feet
        // captured immediately before that fence are still in her local grid.
        for (Map.Entry<ShipKey, List<Rider>> entry : rosters.entrySet()) {
            ShipKey ship = entry.getKey();
            if (settling.containsKey(ship) || aligning.containsKey(ship)) {
                for (Rider aboard : entry.getValue()) {
                    if (aboard.id().equals(id)) {
                        rememberCrew(id, ship, aboard.local());
                        entry.setValue(without(entry.getValue(), id));
                        return;
                    }
                }
            }
        }
        WarpPassenger rider = passenger(player);
        Optional<ShipKey> aboard = rider.owner().or(() -> ships.shipCarrying(player))
                .or(() -> floatingAboard(player, rider));
        if (aboard.isEmpty() || !records.containsKey(aboard.get())) {
            return;
        }
        Optional<ShipHandle> handle = ships.directory().resolve(aboard.get()).value();
        Optional<ShipFrame> frame = handle.flatMap(h -> ships.state().frameOf(h).value());
        if (frame.isEmpty()) {
            return;
        }
        ModelPoint local = rider.local(aboard.get(), frame.get(), positionOf(player), player.getEyeHeight());
        rememberCrew(id, aboard.get(), local);
    }

    /** A weightless rider can be inside the bubble but above the deck detector's shorter reach. */
    private Optional<ShipKey> floatingAboard(ServerPlayer player, WarpPassenger passenger) {
        // PlayerList can remove the old visit before the queued disconnect reaches the server.
        // An ordinary unload makes isAlive() false too. Only death forfeits this place.
        if (player.isDeadOrDying() || player.level() != server.getLevel(SpaceDimension.LEVEL)) {
            return Optional.empty();
        }
        for (Map.Entry<ShipKey, List<Rider>> entry : rosters.entrySet()) {
            ShipKey ship = entry.getKey();
            if (entry.getValue().stream().noneMatch(r -> r.id().equals(player.getUUID()))) {
                continue;
            }
            Optional<ShipHandle> handle = ships.directory().resolve(ship).value();
            Optional<ShipFrame> frame = handle.flatMap(h -> ships.state().frameOf(h).value());
            Optional<BlockRegion> extent = handle.flatMap(h -> ships.blocks().extentOf(h).value());
            if (frame.isPresent() && SpaceDimension.KEY.equals(frame.get().dimension()) && extent.isPresent()
                    && inBubble(extent.get(), passenger.local(ship, frame.get(), positionOf(player),
                            player.getEyeHeight()))) {
                return Optional.of(ship);
            }
        }
        return Optional.empty();
    }

    private static List<Rider> without(List<Rider> riders, UUID id) {
        List<Rider> remaining = new ArrayList<>(riders);
        remaining.removeIf(rider -> rider.id().equals(id));
        return remaining;
    }

    static long lastPlaced(WarpJournal journal) {
        // Writing the intent reserves the next number. The rider has not made that move yet.
        return switch (journal.stage()) {
            case CORRIDOR_INTENT, PLACE_INTENT, JOIN_INTENT -> Math.max(0, journal.moveGeneration() - 1);
            case NONE, IN_CORRIDOR -> journal.moveGeneration();
        };
    }

    private void rememberCrew(UUID id, ShipKey ship, ModelPoint local) {
        crewRecords.put(id, new WarpJournal.CrewRecord(id, ship, local.x(), local.y(), local.z(),
                lastPlaced(journalOf(ship))));
        dirty = true;
    }

    /**
     * A player joining: if their ship made a warp move while they were away, they are put back aboard her.
     *
     * @param player the player
     */
    public void onJoin(ServerPlayer player) {
        joined.add(player.getUUID());
        // Their client cleared its scan picture and chase page on joining: a relog between two scans is sent them.
        forgetScans(scanSent, player.getUUID());
        forgetScans(chaseSent, player.getUUID());
        WarpJournal.CrewRecord record = crewRecords.get(player.getUUID());
        // A restart reconstructs the transit roster from online riders. Rejoin that
        // roster even when the player missed no further move after the corridor entry.
        if (record != null && (aligning.containsKey(record.ship())
                || journalOf(record.ship()).moveGeneration() != record.moveGeneration()
                || journalOf(record.ship()).stage() != WarpJournal.Stage.NONE)) {
            placeOnJoin.put(player.getUUID(), record.ship());
        } else if (record != null) {
            crewRecords.remove(player.getUUID());
            dirty = true;
        }
    }

    static ModelPoint logoutFeet(ShipFrame frame, WorldPoint position, double eyeHeight) {
        return ShipCrewCarrier.feetOf(frame, position, eyeHeight);
    }

    static Optional<ModelPoint> rejoinFeet(ShipFrame frame, WarpJournal.CrewRecord record, DimensionKey target) {
        // The deck may have moved to a planet. Never interpret its coordinates in another world.
        return frame.dimension().equals(target)
                ? Optional.of(new ModelPoint(record.localX(), record.localY(), record.localZ()))
                : Optional.empty();
    }

    /** Called by a later planet transfer when it has already placed this player. */
    public void planetReturned(ServerPlayer player) {
        cancelReturn(player.getUUID());
    }

    private void cancelReturn(UUID id) {
        placeOnJoin.remove(id);
        rejoinSince.remove(id);
        joined.remove(id);
        strandedOnJoin.remove(id);
        if (crewRecords.remove(id) != null) {
            dirty = true;
        }
    }

    /** @param owed whether the planet runtime has a newer deck position for the returning player */
    public void waitForPlanet(Predicate<UUID> owed) {
        this.planetOwes = Objects.requireNonNull(owed, "owed");
    }

    void placeRejoined() {
        ServerLevel level = server.getLevel(SpaceDimension.LEVEL);
        for (Map.Entry<UUID, ShipKey> entry : List.copyOf(placeOnJoin.entrySet())) {
            ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
            WarpJournal.CrewRecord record = crewRecords.get(entry.getKey());
            if (player == null || record == null) {
                placeOnJoin.remove(entry.getKey());
                rejoinSince.remove(entry.getKey());
                continue;
            }
            if (!player.isAlive() || player.isRemoved()) {
                cancelReturn(entry.getKey());
                continue;
            }
            if (planetOwes.test(entry.getKey()) || settling.containsKey(record.ship())
                    || aligning.containsKey(record.ship()) || pendingMoves.containsKey(record.ship())) {
                continue;
            }
            Optional<ShipFrame> frame = ships.directory().resolve(record.ship()).value()
                    .flatMap(h -> ships.state().frameOf(h).value());
            Optional<ServerLevel> destination = frame.map(ShipFrame::dimension).map(at -> server.getLevel(
                    ResourceKey.create(Registries.DIMENSION, new ResourceLocation(at.namespace(), at.path()))));
            if (destination.isEmpty()) {
                // A ship still in her warp, or in recovery, is waited for; one that never loads is not, for ever.
                long since = rejoinSince.computeIfAbsent(entry.getKey(), ignored -> clock);
                if (!recovering.containsKey(record.ship()) && clock - since > REJOIN_WAIT_TICKS) {
                    LOGGER.warn("WARP-REJOIN player={} ship={} did not load in {} ticks; they are let be",
                            player.getGameProfile().getName(), record.ship(), REJOIN_WAIT_TICKS);
                    placeOnJoin.remove(entry.getKey());
                    rejoinSince.remove(entry.getKey());
                    crewRecords.remove(entry.getKey());
                    joined.add(entry.getKey());
                    dirty = true;
                }
                continue;
            }
            rejoinSince.remove(entry.getKey());
            // A crossing that has its own record wins above. Otherwise only the warp witnessed
            // the logout. Her saved local feet are valid on the same deck in its new world.
            ServerLevel target = destination.orElseThrow();
            ResourceLocation world = target.dimension().location();
            ModelPoint local = rejoinFeet(frame.orElseThrow(), record,
                    new DimensionKey(world.getNamespace(), world.getPath())).orElseThrow();
            // Our own teleport synchronously reports a server move. Claim the return first.
            placeOnJoin.remove(entry.getKey());
            crew.place(player, target, frame.orElseThrow(), local);
            crewReturned.placed(player, record.ship(), local);
            if (recordOf(record.ship()).state().inWarp()) {
                // In transit she carries them on, and they can fall out of her bubble like anyone aboard.
                List<Rider> riders = new ArrayList<>(rosters.getOrDefault(record.ship(), List.of()));
                riders.removeIf(rider -> rider.id().equals(player.getUUID()));
                riders.add(new Rider(player.getUUID(), true, player.getGameProfile().getName(), local));
                rosters.put(record.ship(), riders);
            }
            crewRecords.remove(entry.getKey());
            dirty = true;
            LOGGER.info("WARP-REJOIN player={} placed aboard ship={}", player.getGameProfile().getName(),
                    record.ship());
        }
        lookAtJoined(level);
    }

    /**
     * A player who has just joined inside a corridor slot that no ship holds would be left in an empty corridor (her
     * ship was lost, or deleted, while they were away, perhaps across a restart): they are put out on her lane, where
     * she had got to when it is known, or at the space arrival, and told. They are looked for anywhere in the
     * corridor's sector ({@link #strandedSlot}).
     */
    private void lookAtJoined(ServerLevel level) {
        if (joined.isEmpty()) {
            return;
        }
        for (UUID id : List.copyOf(joined)) {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player == null || level == null) {
                joined.remove(id);
                strandedOnJoin.remove(id);
                continue;
            }
            if (placeOnJoin.containsKey(id)) {
                // Their ship is to have them back aboard first.
                continue;
            }
            joined.remove(id);
            Optional<Optional<WorldPoint>> told = Optional.ofNullable(strandedOnJoin.remove(id));
            Optional<WorldPoint> lane = told.flatMap(at -> at);
            if (player.level() != level) {
                continue;
            }
            java.util.OptionalInt slot = strandedSlot(new WorldPoint(player.getX(), player.getY(), player.getZ()),
                    told.isPresent(), ships.shipCarrying(player).isPresent(), this::slotHeld);
            if (slot.isEmpty()) {
                continue;
            }
            WorldPoint at = lane.orElse(dev.voidcraft.bootstrap.shipmove.SpaceRelocationPlanner.DEFAULT_ARRIVAL);
            putOff(id, player.getGameProfile().getName(), "joined in an empty slot", () -> {
                crew.release(player);
                player.teleportTo(level, at.x(), at.y(), at.z(), player.getYRot(), player.getXRot());
            });
            player.setDeltaMovement(0, 0, 0);
            player.resetFallDistance();
            dev.voidcraft.adapter.fabric.warp.WarpChat.tell(player, lane.isPresent()
                    ? "Your ship was lost at warp while you were away. You are alone between the stars where she was."
                    : "You came back to an empty warp corridor: your ship is gone. You have been put in open space.");
            LOGGER.warn("WARP-STRANDED player={} joined in empty slot {}; put at {}", player.getGameProfile().getName(),
                    slot.getAsInt(), at);
        }
    }

    /**
     * ADR-0187: whether one who has just joined in the corridor is to be brought out, and from which slot. Anywhere in
     * the corridor's sector counts, not only within {@link #IN_CORRIDOR_METRES} of a slot point: a capital guest's
     * crew stand well over a kilometre behind her host's. One whose ship is known to have been lost while they were
     * away is brought out though her host still holds the slot (they are aboard nobody in his bubble); anyone else only
     * from a slot no ship holds. Nobody standing aboard a ship is moved.
     *
     * @param at where they are, in the space dimension
     * @param knownLost whether their ship was lost while they were away
     * @param aboard whether they stand aboard a ship
     * @param held whether a ship's journal holds a slot
     * @return the slot they are to be brought out of, or empty to leave them
     */
    static java.util.OptionalInt strandedSlot(WorldPoint at, boolean knownLost, boolean aboard,
            java.util.function.IntPredicate held) {
        if (aboard || !dev.voidcraft.model.warp.WarpCorridor.inSector(at.x(), at.z())) {
            return java.util.OptionalInt.empty();
        }
        long column = Math.max(0, Math.min(SLOTS_PER_ROW - 1, Math.round((at.x() - CORRIDOR_X) / SLOT_SPACING)));
        long row = Math.max(0, Math.min(SLOTS_PER_ROW - 1, Math.round((at.z() - CORRIDOR_Z) / SLOT_SPACING)));
        int slot = (int) (row * SLOTS_PER_ROW + column);
        return knownLost || !held.test(slot) ? java.util.OptionalInt.of(slot) : java.util.OptionalInt.empty();
    }

    /** @return whether a ship's warp journal holds this corridor slot */
    private boolean slotHeld(int slot) {
        for (WarpJournal journal : journals.values()) {
            if (journal.slot() == slot) {
                return true;
            }
        }
        return false;
    }

    /**
     * ADR-0187 C6: the slot a place in the corridor is in, however far behind its slot point a guest stands. Slots
     * are {@link #SLOT_SPACING} apart and every place in a bubble is within a few kilometres of its own, so the nearest
     * slot point is the one.
     *
     * @param place a place in the corridor
     * @param otherwise the slot to answer when the place is in none
     * @return the slot
     */
    static int hostSlotOf(WorldPoint place, int otherwise) {
        return slotNear(place, SLOT_SPACING / 2).orElse(otherwise);
    }

    /**
     * @param journal a ship's journal
     * @return where she is held in the corridor: her own place (a guest's in her host's bubble, a formation ship's
     *     beside her leader), else her slot point
     */
    static WorldPoint heldAt(WarpJournal journal) {
        return journal.target().orElse(slotPoint(journal.slot()));
    }

    /**
     * @param shipAnchor where her ship is
     * @param rider where a rider on her roster is
     * @return whether he has been taken from her (a teleport, a scenario), measured from her own ship
     */
    static boolean riderTaken(WorldPoint shipAnchor, WorldPoint rider) {
        return distance(shipAnchor, rider) > IN_CORRIDOR_METRES;
    }

    /**
     * @param point a point in the space dimension
     * @param metres how near a slot's anchor counts
     * @return the corridor slot the point is in, if any
     */
    static java.util.OptionalInt slotNear(WorldPoint point, double metres) {
        long column = Math.round((point.x() - CORRIDOR_X) / SLOT_SPACING);
        long row = Math.round((point.z() - CORRIDOR_Z) / SLOT_SPACING);
        if (column < 0 || column >= SLOTS_PER_ROW || row < 0 || row >= SLOTS_PER_ROW) {
            return java.util.OptionalInt.empty();
        }
        int slot = (int) (row * SLOTS_PER_ROW + column);
        return distance(point, slotPoint(slot)) <= metres ? java.util.OptionalInt.of(slot)
                : java.util.OptionalInt.empty();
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
        placeGroups();
        prepareForeseen();
        // The group first: a crew is told her mates' real beats no later than her own transit.
        tellGroups();
        sendProgress();
        fieldLoudness = loudness();
        closeCloakedSpinUps();
        scan();
        releaseSome();
        chunkDiagnostics();
        tellArrivals();
        coreLooks.endTick();
        scannerLooks.endTick();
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
                    tickets.held());
        }
    }

    /**
     * Each ship's progress to her own crew (ADR-0171 D8): on any change and four times a second while her drive is
     * busy, and once more when it falls idle, so the HUD and the tunnel follow committed state and nothing else.
     *
     * <p>ADR-0171 Amendment 5: a drive at rest is not stepped, so nothing else gathers her facts. Once a second each
     * ship that carries a player and whose drive is not busy is assessed (one read-only gather a ship), and her crew
     * are sent it when what the warp panel shows (the checklist, the working coils, what blocks or would be overridden
     * by an emergency warp) has changed, so the panel never reports a stale reason she can or cannot leave.
     */
    private void sendProgress() {
        List<ServerPlayer> players = server.getPlayerList().getPlayers();
        if (players.isEmpty()) {
            return;
        }
        Set<ShipKey> crewed = new java.util.HashSet<>();
        Map<ShipKey, List<ServerPlayer>> boarded = new HashMap<>();
        if (clock % ASSESS_INTERVAL == 0) {
            for (ServerPlayer player : players) {
                Optional<ShipKey> aboard = player.isAlive()
                        ? passenger(player).owner().or(() -> ships.shipCarrying(player)) : Optional.empty();
                aboard.ifPresent(crewed::add);
                ShipKey last = aboard.isPresent() ? carriedBy.put(player.getUUID(), aboard.get())
                        : carriedBy.remove(player.getUUID());
                if (aboard.isPresent() && !aboard.get().equals(last)) {
                    boarded.computeIfAbsent(aboard.get(), ignored -> new ArrayList<>()).add(player);
                }
            }
        }
        Set<ShipKey> considered = new java.util.HashSet<>(records.keySet());
        considered.addAll(crewed);
        for (ShipKey ship : considered) {
            boolean assessed = crewed.contains(ship) && !busy(recordOf(ship).state());
            Warp.Progress progress = assessed ? assess(ship) : progressOf(ship);
            Warp.Progress before = lastSent.get(ship);
            boolean busy = busy(progress.state());
            boolean changed = before == null || before.state() != progress.state()
                    || before.refusal() != progress.refusal() || before.confirmed() != progress.confirmed()
                    || before.emergency() != progress.emergency() || !sameReadiness(before, progress);
            if (!changed && (!busy || clock % PROGRESS_INTERVAL != 0)) {
                // Nothing is new to her crew; whoever has just come aboard has not been told.
                for (ServerPlayer player : boarded.getOrDefault(ship, List.of())) {
                    tell(player, ship, progress);
                }
                continue;
            }
            // A ship at rest that has never been told anything is told only once she has a warp drive to report.
            if (progress.state() == State.IDLE && before == null && !(assessed && progress.coils() > 0)) {
                continue;
            }
            lastSent.put(ship, progress);
            List<ServerPlayer> crew = crewOf(ship, players);
            Optional<Long> engineId = ships.engineIdFor(ship);
            List<UUID> told = new ArrayList<>();
            for (ServerPlayer player : crew) {
                if (engineId.isPresent() && WarpPackets.send(player, engineId.get(), progress)) {
                    told.add(player.getUUID());
                }
            }
            release(audience.sent(ship, engineId.orElse(audience.engineIdOf(ship)), busy, told, clock));
        }
    }

    /**
     * ADR-0186: once a second, every crew in space is told what her own warp scanner reads: each forming field in its
     * range, reduced to its class, without a ship her stealth hides from them. A picture is sent only when it
     * changed; one who is no longer aboard a ship is sent the empty picture once, so their client lets go of it.
     */
    private void scan() {
        if (clock % SCAN_INTERVAL != 0) {
            return;
        }
        ServerLevel level = server.getLevel(SpaceDimension.LEVEL);
        if (level == null) {
            return;
        }
        Map<ShipKey, List<UUID>> crews = new HashMap<>();
        for (ServerPlayer player : level.players()) {
            ships.shipCarrying(player).ifPresent(ship -> crews.computeIfAbsent(ship, ignored -> new ArrayList<>())
                    .add(player.getUUID()));
        }
        // Every ship in space that carries a warp scanner reads, crewed or not: a server seat (Lumen, automation, a
        // developer's order) may INTERCEPT from her picture too. A crewed ship with none is told she has none.
        List<WarpScanService.Observer> observers = new ArrayList<>();
        Map<ShipKey, ShipFrame> scanning = new HashMap<>();
        for (ShipHandle handle : ships.directory().activeShips()) {
            ShipKey ship = handle.ship();
            List<UUID> crew = crews.getOrDefault(ship, List.of());
            if (crew.isEmpty() && sources.registry().byCapability(ship,
                    dev.voidcraft.domain.sensor.WarpScannerTypes.CAPABILITY).isEmpty()) {
                continue;
            }
            ships.state().frameOf(handle).value().filter(frame -> frame.dimension().equals(SpaceDimension.KEY))
                    .ifPresent(frame -> {
                        observers.add(scannerOf(ship, frame.worldAnchor(), crew));
                        scanning.put(ship, frame);
                    });
        }
        List<WarpScanService.Target> targets = new ArrayList<>();
        for (WarpRecord record : records.values()) {
            fieldOf(record).ifPresent(field -> anchorOf(record.ship())
                    .ifPresent(at -> targets.add(new WarpScanService.Target(record.ship(), at, field))));
        }
        wakes.forget(clock);
        Map<UUID, dev.voidcraft.contract.warp.WarpScanProjection> pictures =
                scans.pictures(observers, targets, wakes, hiddenFrom, clock);
        projectScanners(scanning);
        Map<UUID, byte[]> encoded = new HashMap<>();
        pictures.forEach((player, picture) -> encoded.put(player, scanCodec.encode(picture)));
        // One gone from space is not among this level's players: they are found on the server's list, so a player who
        // changed dimension is told to let go of the picture too.
        deliverScans(encoded, scanSent, scanCodec.encode(dev.voidcraft.contract.warp.WarpScanProjection.none()),
                (id, bytes) -> WarpPackets.sendScan(server.getPlayerList().getPlayer(id), bytes));
        chasePages(crews);
    }

    /**
     * ADR-0187 C9: right after the scan, every crew in space is told their Helm chase page, from the picture just
     * made and their pursuit; sent only when it changed, and the empty page once to one no longer on such a crew.
     */
    private void chasePages(Map<ShipKey, List<UUID>> crews) {
        Map<UUID, byte[]> encoded = new HashMap<>();
        if (config.enabled() && config.chase()) {
            for (Map.Entry<ShipKey, List<UUID>> crew : crews.entrySet()) {
                dev.voidcraft.contract.warp.WarpChaseProjection page = chasePageOf(crew.getKey());
                if (page.equals(dev.voidcraft.contract.warp.WarpChaseProjection.NONE)) {
                    continue;
                }
                byte[] bytes = chaseCodec.encode(page);
                crew.getValue().forEach(player -> encoded.put(player, bytes));
            }
        }
        deliverScans(encoded, chaseSent, chaseCodec.encode(dev.voidcraft.contract.warp.WarpChaseProjection.NONE),
                (id, bytes) -> WarpPackets.sendChase(server.getPlayerList().getPlayer(id), bytes));
    }

    /**
     * ADR-0187 C9: one ship's Helm chase page, from her scanner's latest picture (as a crew member her stealth-hidden
     * targets are hidden from would see it) and her pursuit, reckoned as the join is.
     *
     * @param ship the chasing ship
     * @return her page
     */
    public dev.voidcraft.contract.warp.WarpChaseProjection chasePageOf(ShipKey ship) {
        WarpRecord mine = recordOf(ship);
        int yours = dev.voidcraft.domain.warp.SlipstreamSolve.chaseFactor(flownFactor(ship, mine), mine.way());
        Optional<WarpChasePage.Pursued> pursued = chases.of(ship).map(p -> {
            ShipKey host = hostOf(p.chased());
            WarpRecord hers = recordOf(host);
            int factor = flownFactor(host, hers);
            Optional<WarpLeg> leg = hers.leg();
            int progress = runOf(hers).map(run -> (int) Math.round(run.at(clock))).orElse(0);
            Long arrival = arrivalTickOf(host);
            dev.voidcraft.contract.warp.WarpChaseProjection.Row row = WarpChasePage.pursuedRow(p.handle(),
                    hers.way(), factor,
                    leg.map(l -> l.fromName().isBlank() ? l.from().path() : l.fromName()).orElse(""),
                    leg.map(l -> l.toName().isBlank() ? l.to().path() : l.toName()).orElse(""), progress,
                    arrival == null ? -1 : Math.max(0, arrival - clock), p.solved(), p.join(), p.why(), yours,
                    dev.voidcraft.domain.warp.SlipstreamSolve.chaseFactor(factor, hers.way()), clock);
            return new WarpChasePage.Pursued(p.handle(),
                    dev.voidcraft.contract.warp.WarpChaseProjection.Side.values()[p.side().ordinal()],
                    p.join(), row);
        });
        int mates = pursued.isEmpty() ? 0
                : groups.of(hostOf(chases.of(ship).orElseThrow().chased())).map(g -> g.members().size()).orElse(1);
        return WarpChasePage.build(scans.latest(ship), pursued,
                handle -> scans.resolveWake(ship, handle).map(dev.voidcraft.domain.warp.WarpWakes.Wake::factor)
                        .orElse(0), yours, mates, config.chaseMaxShips());
    }

    /**
     * Sends each picture that changed since it was last sent, and the empty picture once to each player sent one who
     * is pictured no longer, through the one send.
     *
     * @param pictures each pictured player's picture, encoded
     * @param sent what each player was last sent; kept up to date
     * @param none the empty picture, encoded
     * @param send sends bytes to a player, answering whether they could be sent
     */
    static void deliverScans(Map<UUID, byte[]> pictures, Map<UUID, byte[]> sent, byte[] none,
            java.util.function.BiPredicate<UUID, byte[]> send) {
        for (Map.Entry<UUID, byte[]> picture : pictures.entrySet()) {
            if (!java.util.Arrays.equals(picture.getValue(), sent.get(picture.getKey()))
                    && send.test(picture.getKey(), picture.getValue())) {
                sent.put(picture.getKey(), picture.getValue());
            }
        }
        for (java.util.Iterator<Map.Entry<UUID, byte[]>> it = sent.entrySet().iterator(); it.hasNext();) {
            Map.Entry<UUID, byte[]> each = it.next();
            if (!pictures.containsKey(each.getKey())) {
                send.test(each.getKey(), none);
                it.remove();
            }
        }
    }

    /**
     * ADR-0186 B4: how loud a ship's forming field is to another ship's sensors.
     *
     * @param ship a candidate
     * @return how full her field is while it forms, 1000 while she spins up, and 0 when none forms
     */
    public int fieldPermille(ShipKey ship) {
        return fieldLoudness.getOrDefault(ship, 0);
    }

    private Map<ShipKey, Integer> loudness() {
        Map<ShipKey, Integer> loud = new HashMap<>();
        for (WarpRecord record : records.values()) {
            WarpFacts facts = lastFacts.get(record.ship());
            if (!dev.voidcraft.domain.warp.WarpScan.forming(record.state()) || facts == null) {
                continue;
            }
            long required = Math.max(1, facts.drive().requiredWattTicks());
            int charge = record.state() == State.ENGAGING ? 1000
                    : (int) Math.min(1000, record.chargeWattTicks() * 1000 / required);
            if (charge > 0) {
                loud.put(record.ship(), charge);
            }
        }
        return loud.isEmpty() ? Map.of() : Map.copyOf(loud);
    }

    /**
     * @param ship a ship
     * @return where she is now, her frame's world anchor; empty when she is not loaded
     */
    public Optional<WorldPoint> whereIs(ShipKey ship) {
        return anchorOf(ship);
    }

    private Optional<WorldPoint> anchorOf(ShipKey ship) {
        return ships.directory().resolve(ship).value().flatMap(handle -> ships.state().frameOf(handle).value())
                .map(ShipFrame::worldAnchor);
    }

    /** Her warp scanner as the scan reads it: the one that reads, or why none does. */
    private WarpScanService.Observer scannerOf(ShipKey ship, WorldPoint at, List<UUID> crew) {
        java.util.Collection<ComponentRecord> fitted = sources.registry().byCapability(ship,
                dev.voidcraft.domain.sensor.WarpScannerTypes.CAPABILITY);
        if (fitted.isEmpty()) {
            return new WarpScanService.Observer(ship, at, dev.voidcraft.contract.warp.WarpScanProjection.Status
                    .NO_SCANNER, Optional.empty(), crew);
        }
        Predicate<dev.voidcraft.model.component.ComponentKey> powered = servedOn(ship);
        boolean hot = recordOf(ship).heatMicro() > WarpRecord.HEAT_LIMIT;
        Optional<ComponentRecord> reading = dev.voidcraft.domain.sensor.WarpScannerTypes.reading(fitted, powered,
                hot);
        if (reading.isPresent()) {
            return new WarpScanService.Observer(ship, at, dev.voidcraft.contract.warp.WarpScanProjection.Status
                    .READING, Optional.of(reading.get().grade()), crew);
        }
        ComponentRecord largest = fitted.stream().max(java.util.Comparator.comparingInt(
                (ComponentRecord each) -> each.grade().sizeRank()).thenComparingLong(each -> -each.key().value()))
                .orElseThrow();
        return new WarpScanService.Observer(ship, at, statusOf(dev.voidcraft.domain.sensor.WarpScannerTypes
                .blindness(largest, powered.test(largest.key()), hot)), Optional.of(largest.grade()), crew);
    }

    /** Whether the last power solve served a component of hers. */
    private Predicate<dev.voidcraft.model.component.ComponentKey> servedOn(ShipKey ship) {
        Optional<dev.voidcraft.model.power.PowerAllocationView> view = sources.allocation().last(ship);
        return key -> view.map(v -> v.attached().get(key)).map(share -> share.served() > 0).orElse(false);
    }

    /**
     * ADR-0186: what each of her intact warp scanners shows, from the scan just made: blind for why it reads nothing,
     * reading for the one she reads by while her picture holds a forming field, idle otherwise. A ship that left
     * space, or stopped being active, is forgotten.
     */
    private void projectScanners(Map<ShipKey, ShipFrame> scanning) {
        scannerLooks.retain(scanning.keySet());
        for (Map.Entry<ShipKey, ShipFrame> each : scanning.entrySet()) {
            ShipKey ship = each.getKey();
            List<WarpInspection.Fitted> fitted = scannersOf(ship);
            if (fitted.isEmpty()) {
                continue;
            }
            boolean holds = scans.latest(ship).map(picture -> !picture.rows().isEmpty()).orElse(false);
            Map<dev.voidcraft.model.space.BlockCell, dev.voidcraft.adapter.fabric.warp.WarpScannerPhase> phases =
                    new HashMap<>();
            for (WarpInspection.Fitted scanner : fitted) {
                phases.put(scanner.cell(), dev.voidcraft.bootstrap.presentation.WarpScannerProjection.phaseOf(
                        scanner.blindness(), scanner.readsBy(), holds));
            }
            scannerLooks.project(ship, each.getValue(), phases);
        }
    }

    /**
     * ADR-0186: each warp scanner she carries that is not destroyed (its block is gone), why it is blind, and whether
     * it is the one she reads by, as the scan judges them now.
     *
     * @param ship a ship
     * @return her scanners, in key order
     */
    List<WarpInspection.Fitted> scannersOf(ShipKey ship) {
        java.util.Collection<ComponentRecord> fitted = sources.registry().byCapability(ship,
                dev.voidcraft.domain.sensor.WarpScannerTypes.CAPABILITY);
        if (fitted.isEmpty()) {
            return List.of();
        }
        Predicate<dev.voidcraft.model.component.ComponentKey> powered = servedOn(ship);
        boolean hot = recordOf(ship).heatMicro() > WarpRecord.HEAT_LIMIT;
        Optional<ComponentRecord> reading = dev.voidcraft.domain.sensor.WarpScannerTypes.reading(fitted, powered,
                hot);
        List<WarpInspection.Fitted> scanners = new ArrayList<>();
        fitted.stream().sorted(java.util.Comparator.comparingLong(each -> each.key().value())).forEach(scanner -> {
            if (scanner.operatingState() == dev.voidcraft.model.component.ComponentOperatingState.DESTROYED) {
                return;
            }
            scanners.add(new WarpInspection.Fitted(scanner.placement().cell(), scanner.grade(),
                    dev.voidcraft.domain.sensor.WarpScannerTypes.blindness(scanner, powered.test(scanner.key()), hot),
                    reading.map(r -> r.key().equals(scanner.key())).orElse(false)));
        });
        return scanners;
    }

    static dev.voidcraft.contract.warp.WarpScanProjection.Status statusOf(
            dev.voidcraft.domain.sensor.WarpScannerTypes.Blindness blindness) {
        return switch (blindness) {
            case NONE -> dev.voidcraft.contract.warp.WarpScanProjection.Status.READING;
            case DESTROYED -> dev.voidcraft.contract.warp.WarpScanProjection.Status.DESTROYED;
            case DAMAGED -> dev.voidcraft.contract.warp.WarpScanProjection.Status.DAMAGED;
            case UNPOWERED -> dev.voidcraft.contract.warp.WarpScanProjection.Status.UNPOWERED;
            case HOT -> dev.voidcraft.contract.warp.WarpScanProjection.Status.HOT;
        };
    }

    /**
     * Her forming field as the server holds it, for the scan to reduce: her charge, drive, lowest working coil class
     * and coil count, her lane, and the server's best figure for her time to arrival (what is left of the charge at
     * her last served rate, what is left of her spin-up, then her transit).
     */
    private Optional<dev.voidcraft.domain.warp.WarpScan.Field> fieldOf(WarpRecord record) {
        WarpFacts facts = lastFacts.get(record.ship());
        if (!dev.voidcraft.domain.warp.WarpScan.forming(record.state()) || record.leg().isEmpty() || facts == null
                || recovering.containsKey(record.ship())) {
            return Optional.empty();
        }
        List<ComponentRecord> coils = healthyCoils(record.ship());
        if (coils.isEmpty()) {
            return Optional.empty();
        }
        dev.voidcraft.model.component.ComponentGrade lowest = coils.get(0).grade();
        for (ComponentRecord coil : coils) {
            if (WarpFactors.top(coil.grade()) < WarpFactors.top(lowest)) {
                lowest = coil.grade();
            }
        }
        long required = Math.max(1, facts.drive().requiredWattTicks());
        int charge = (int) Math.min(1000, record.chargeWattTicks() * 1000 / required);
        long eta = arrivalTicks(record, facts, machine.tuning().spinUpTicks(record.way()), clock);
        // The master plan's section 7: how fast her warp can go. The factor she will fly at, and her top.
        int top = Math.max(WarpFactors.MIN, Math.min(WarpFactors.MAX, facts.topFactor(record.way())));
        int set = Math.min(top, flownFactor(record.ship(), record));
        return Optional.of(new dev.voidcraft.domain.warp.WarpScan.Field(record.state(), charge, record.way(), lowest,
                facts.drive().coils(), record.leg().get(), eta, set, top));
    }

    /**
     * @param record a drive record whose field is forming
     * @param facts her facts of the last step
     * @param spinUpTicks how long her spin-up holds her
     * @param now the warp clock
     * @return the server's best figure for how long until she arrives at the end of her lane, ticks
     */
    static long arrivalTicks(WarpRecord record, WarpFacts facts, int spinUpTicks, long now) {
        long charge = 0;
        if (record.state() == State.CHARGING) {
            long left = Math.max(0, facts.drive().requiredWattTicks() - record.chargeWattTicks());
            long rate = Math.max(1, facts.drive().servedWatts());
            charge = (left + rate - 1) / rate;
        }
        long spin = record.state() == State.ENGAGING ? Math.max(0, spinUpTicks - (now - record.sinceTick()))
                : spinUpTicks;
        return charge + spin + Math.max(1, facts.drive().transitTicks());
    }

    /**
     * ADR-0186: what a reading ship's warp scanner named by a handle in its latest pass, for INTERCEPT.
     *
     * @param observer the reading ship
     * @param handle the handle her crew were told
     * @return what it named, when it was read in the latest pass
     */
    Optional<WarpScanService.Read> scanned(ShipKey observer, int handle) {
        return scans.resolve(observer, handle);
    }

    /**
     * ADR-0186: what a ship's warp scanner read in its latest pass, as a crew member her stealth-hidden targets are
     * hidden from would see it; for {@code inspect} and the developer's scan line.
     *
     * @param ship the reading ship
     * @return her latest picture, empty when she has not been read
     */
    public Optional<dev.voidcraft.contract.warp.WarpScanProjection> scanOf(ShipKey ship) {
        return scans.latest(ship);
    }

    /** @return how many wakes are kept, for {@code inspect warp} */
    public int wakeCount() {
        return wakes.size();
    }

    private void tell(ServerPlayer player, ShipKey ship, Warp.Progress progress) {
        ships.engineIdFor(ship).ifPresent(id -> WarpPackets.send(player, id, progress));
    }

    private static boolean busy(State state) {
        return state != State.IDLE && state != State.QUARANTINED;
    }

    /** Whether two reports agree on everything the warp panel shows about whether, and how, she could leave. */
    static boolean sameReadiness(Warp.Progress a, Warp.Progress b) {
        // ADR-0185: the drive, the factor, her top and the drives she can choose are what the warp panel's keys are
        // lit by; at rest nothing else is sent, so each change of them must count.
        return a.coils() == b.coils() && a.functionalCoils() == b.functionalCoils()
                && a.emergencyBlock() == b.emergencyBlock() && a.overridden().equals(b.overridden())
                && a.checks().equals(b.checks()) && a.kind() == b.kind() && a.factor() == b.factor()
                && a.topFactor() == b.topFactor() && a.drives() == b.drives();
    }

    private List<ServerPlayer> crewOf(ShipKey ship, List<ServerPlayer> players) {
        List<ServerPlayer> crew = new ArrayList<>();
        Set<UUID> riders = new java.util.HashSet<>();
        for (Rider rider : rosters.getOrDefault(ship, List.of())) {
            riders.add(rider.id());
        }
        for (ServerPlayer player : players) {
            if (player.isAlive() && passenger(player).owner().map(ship::equals).orElseGet(() ->
                    riders.contains(player.getUUID()) || ships.shipCarrying(player).filter(ship::equals).isPresent())) {
                crew.add(player);
            }
        }
        return crew;
    }

    /** Nobody aboard any ship: whom a ship's stealth hides her from exactly when it is on (ADR-0148 D5). */
    private static final UUID NOBODY_ABOARD = new UUID(0L, 0L);

    /**
     * ADR-0186 B3 with D4: the wake a departure or an arrival leaves. A ship her stealth hides as she goes or comes
     * leaves none, so no scanner can tell afterwards, once she has dropped it, that a hidden ship went or came there.
     *
     * @param ship the ship
     * @param kind the warp event
     * @param at where it happened
     * @param leg her lane
     * @param tick the warp clock
     * @param way her drive
     * @param factor her factor
     * @param hidden whether her stealth hides her now
     * @return the wake, if one is left
     */
    static Optional<WarpWakes.Wake> wakeOf(ShipKey ship, Warp.EventKind kind, WorldPoint at, Optional<WarpLeg> leg,
            long tick, Warp.Kind way, int factor, boolean hidden) {
        if (hidden || leg.isEmpty() || (kind != Warp.EventKind.DEPART && kind != Warp.EventKind.ARRIVE)) {
            return Optional.empty();
        }
        return Optional.of(new WarpWakes.Wake(ship, kind == Warp.EventKind.DEPART ? WarpWakes.End.DEPARTED
                : WarpWakes.End.ARRIVED, at, leg.get(), tick, way, factor));
    }

    /** Tells observers near a warp event what they would see: never the bubble's own riders, who have the tunnel. */
    private void announce(ShipKey ship, Warp.EventKind kind, WorldPoint at, float radius, WarpRecord record) {
        WorldVector heading = record.leg().flatMap(l -> direction(ship, l)).orElse(new WorldVector(0, 0, 1));
        announce(ship, kind, at, radius, record, heading);
    }

    private void announce(ShipKey ship, Warp.EventKind kind, WorldPoint at, float radius, WarpRecord record,
            WorldVector heading) {
        wakeOf(ship, kind, at, record.leg(), clock, record.way(), record.factor(),
                hiddenFrom.test(ship, NOBODY_ABOARD)).ifPresent(wakes::left);
        ServerLevel level = server.getLevel(SpaceDimension.LEVEL);
        if (level == null) {
            return;
        }
        Warp.Event event = new Warp.Event(kind, at.x(), at.y(), at.z(), Math.max(1f, Math.min(512f, radius)),
                (float) heading.x(), (float) heading.z(), record.way());
        Set<UUID> toldOfSpinUp = spinUpTold.getOrDefault(ship, Set.of());
        if (kind == Warp.EventKind.ENGAGE) {
            spinningUp.put(ship, event);
            toldOfSpinUp = Set.of();
        } else {
            spinningUp.remove(ship);
            spinUpTold.remove(ship);
        }
        Set<UUID> riders = new java.util.HashSet<>();
        for (Rider rider : rosters.getOrDefault(ship, List.of())) {
            riders.add(rider.id());
        }
        Set<UUID> toldNow = new java.util.HashSet<>();
        int withheld = 0;
        for (ServerPlayer player : level.players()) {
            double dx = player.getX() - at.x();
            double dy = player.getY() - at.y();
            double dz = player.getZ() - at.z();
            UUID id = player.getUUID();
            if (!player.isAlive() && supportedPassenger(player).deathOnDeck(ship)) {
                continue;
            }
            boolean hidden = hiddenFrom.test(ship, id);
            if (tellsOfEvent(riders.contains(id), dx * dx + dy * dy + dz * dz, hidden, toldOfSpinUp.contains(id))) {
                if (dev.voidcraft.adapter.fabric.warp.WarpPackets.send(player, event)) {
                    toldNow.add(id);
                }
            } else if (hidden && !riders.contains(id)) {
                withheld++;
            }
        }
        if (kind == Warp.EventKind.ENGAGE) {
            spinUpTold.put(ship, Set.copyOf(toldNow));
        }
        LOGGER.info("WARP-EVENT ship={} kind={} at={} radius={} told={}{}", ship, kind, at, radius, toldNow.size(),
                withheld == 0 ? "" : " withheld=" + withheld + " (her stealth hides her from them)");
    }

    /**
     * Whether one player is told a warp event of a ship (ADR-0171 D9): the event says where she is, how large and which
     * way she faces, and a client draws her bubble and her lit hull there, so a watcher her stealth field hides her
     * from is not told (ADR-0148 D5). One told of her spin-up is told how it ended, whatever has changed since, so the
     * picture they were shown is closed.
     *
     * @param rider whether they ride in her bubble (they have the tunnel, not the view from outside)
     * @param distanceSquared their distance from the event, squared, metres
     * @param hidden whether her stealth field hides her from them now
     * @param toldOfSpinUp whether they were told of the spin-up this event ends
     * @return whether they are told
     */
    static boolean tellsOfEvent(boolean rider, double distanceSquared, boolean hidden, boolean toldOfSpinUp) {
        if (rider) {
            return false;
        }
        return toldOfSpinUp || (!hidden && distanceSquared <= EVENT_RANGE * EVENT_RANGE);
    }

    /**
     * Those told of a ship's spin-up whom her stealth now hides her from: a watcher 2 to 10 km off holds no Valkyrien
     * Skies ship for her, so nothing on their client can hide the bubble it was shown. They are told the spin-up is
     * over and let go of, which tells them less than her identity on the wire would (they are then never told where and
     * when she left).
     *
     * @param told who was told of her spin-up
     * @param riders who rides in her bubble (they have the tunnel, not the view from outside)
     * @param hidden whether her stealth hides her from a player now
     * @return those to tell it is over
     */
    static Set<UUID> closedByStealth(Set<UUID> told, Set<UUID> riders, Predicate<UUID> hidden) {
        Set<UUID> closed = new java.util.HashSet<>();
        for (UUID id : told) {
            if (!riders.contains(id) && hidden.test(id)) {
                closed.add(id);
            }
        }
        return closed;
    }

    /** Tells each watcher a spinning-up ship has since cloaked from that her spin-up is over (see above). */
    private void closeCloakedSpinUps() {
        if (spinningUp.isEmpty()) {
            return;
        }
        for (Map.Entry<ShipKey, Warp.Event> spin : spinningUp.entrySet()) {
            ShipKey ship = spin.getKey();
            Set<UUID> told = spinUpTold.getOrDefault(ship, Set.of());
            if (told.isEmpty()) {
                continue;
            }
            Set<UUID> riders = new java.util.HashSet<>();
            for (Rider rider : rosters.getOrDefault(ship, List.of())) {
                riders.add(rider.id());
            }
            Set<UUID> closed = closedByStealth(told, riders, id -> hiddenFrom.test(ship, id));
            if (closed.isEmpty()) {
                continue;
            }
            Warp.Event was = spin.getValue();
            Warp.Event over = new Warp.Event(Warp.EventKind.CANCEL, was.x(), was.y(), was.z(), was.radius(),
                    was.headingX(), was.headingZ(), was.way(), was.seed());
            for (UUID id : closed) {
                ServerPlayer player = server.getPlayerList().getPlayer(id);
                if (player != null) {
                    WarpPackets.send(player, over);
                }
            }
            Set<UUID> still = new java.util.HashSet<>(told);
            still.removeAll(closed);
            spinUpTold.put(ship, Set.copyOf(still));
            LOGGER.info("WARP-EVENT ship={} kind=CANCEL told={} (her stealth hides her from them since her spin-up)",
                    ship, closed.size());
        }
    }

    /**
     * Sets who a ship's stealth field hides her from, so her warp events are withheld from them.
     *
     * @param hidden whether a ship is hidden from a player (stealthed and they are not aboard)
     */
    public void hiddenFrom(java.util.function.BiPredicate<ShipKey, UUID> hidden) {
        this.hiddenFrom = Objects.requireNonNull(hidden, "hidden");
    }

    private static float radiusOf(BlockRegion extent) {
        double dx = extent.max().x() - extent.min().x() + 1;
        double dy = extent.max().y() - extent.min().y() + 1;
        double dz = extent.max().z() - extent.min().z() + 1;
        return (float) (0.5 * Math.sqrt(dx * dx + dy * dy + dz * dz) + BUBBLE_MARGIN);
    }

    private static WarpJournal afterTurn(WarpJournal turn) {
        return new WarpJournal(turn.ship(), turn.request(), turn.stage(), turn.slot(), turn.target(),
                turn.moveGeneration() + 1);
    }

    private long saveNow() {
        dirty = false;
        List<WarpSaveCodec.ShipEntry> entries = new ArrayList<>();
        for (Map.Entry<ShipKey, WarpRecord> entry : records.entrySet()) {
            WarpJournal journal = journalOf(entry.getKey());
            if (aligning.containsKey(entry.getKey()) && journal.stage() == WarpJournal.Stage.NONE) {
                // The engine can save a turned hull before its fence settles. No fence survives a
                // reload, so persist the same return obligation that a settled turn would create.
                journal = afterTurn(journal);
            }
            entries.add(new WarpSaveCodec.ShipEntry(entry.getValue(), journal));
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

    /** Server stop precedes the last disconnections, including floating riders with no deck tag. */
    public void shutdown() {
        stopped = true;
        try {
            for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                if (!placeOnJoin.containsKey(player.getUUID())) {
                    rememberAboard(player);
                }
            }
        } finally {
            try {
                saveNow();
            } finally {
                store.close();
            }
        }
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
        Drive flying = drive(key, record, mass);
        WarpFacts.DriveCoreFacts cores = flying.cores();
        WarpDriveModel coils = flying.coils();
        java.util.OptionalInt besides = flying.besides();
        WarpDriveModel drive = flying.flown();
        WarpFacts.CoreFacts core = coreOf(key);
        long served = 0;
        for (ComponentRecord coil : sources.registry().byCapability(key, WarpCoilTypes.COIL_CAPABILITY)) {
            served += sources.allocation().last(key).map(view -> view.attached().get(coil.key()))
                    .map(share -> (long) share.served()).orElse(0L);
        }
        double remaining = leg.map(WarpLeg::remainingMetres).orElse(0.0);
        boolean inSystem = leg.map(WarpLeg::inSystem).orElse(false);
        // ADR-0185: her factor, and her drive's speed read from the whole lane's length (Transwarp's perk).
        long transit = leg.isPresent() ? trips.transit(key, drive.transitTicks(remaining,
                leg.get().distanceMetres())) : 0;
        if (inSystem) {
            // However short the jump, the tunnel lasts long enough to be seen and the arrival to be prepared.
            transit = Math.max(transit, SYSTEM_TRANSIT_TICKS);
        }
        WarpFacts.DriveFacts driveFacts = new WarpFacts.DriveFacts(drive.coils(), drive.damaged(),
                drive.chargeWatts(), drive.sustainWatts(), served, drive.coolingMicroPerTick(core.coolingFailed()),
                drive.heatMicroAtRated(!record.state().inWarp()),
                leg.isPresent() ? trips.charge(key, drive.requiredWattTicks(remaining)) : 0, transit,
                Math.min(coils.topFactor(Warp.Kind.NORMAL, Optional.empty()), besides.orElse(WarpFactors.MAX)));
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
                unsafe(sources.condition().current(key)),
                combat != ShipCombatStatus.OPERATIONAL, speed, inSpace, inWell,
                sources.blockers().apply(key), sources.policyHold().test(key), destination, bubbleFull,
                // ADR-0171 Amendment 5: an ordinary warp is refused out of the fight either way; an emergency warp
                // tells the two apart, and only ADR-0121's terminal DESTROYED holds it.
                combat == ShipCombatStatus.MISSION_KILLED,
                leg.isEmpty() || kinematics.isEmpty() || linedUp(key, leg.get(), kinematics.get()), cores,
                // ADR-0194: the drive each lane needs, read from the charts as they are now (nothing is saved).
                nav.<WarpFacts.LaneRules>map(n -> lane -> n.catalog().lane(lane)
                        .flatMap(dev.voidcraft.model.navigation.Lane::requiredDrive))
                        .orElse(WarpFacts.LaneRules.NONE));
        lastFacts.put(key, facts);
        return facts;
    }

    /**
     * Her drive as she would fly it now.
     *
     * @param cores her drive cores
     * @param coils her coils at her mass
     * @param besides the factor a group holds her to, when she is in one
     * @param flown the drive she goes by, at the factor she flies
     */
    private record Drive(WarpFacts.DriveCoreFacts cores, WarpDriveModel coils, java.util.OptionalInt besides,
            WarpDriveModel flown) {
    }

    private Drive drive(ShipKey key, WarpRecord record, double mass) {
        WarpFacts.DriveCoreFacts cores = driveCoresOf(key, record);
        WarpDriveModel coils = driveOf(key, mass);
        // A group goes at its slowest ship's factor: she is flown no faster than the others, and her top is theirs.
        java.util.OptionalInt besides = groupSpeed(key, WarpFactors.clamp(record.factor(),
                coils.topFactor(record.way(), cores.grade(record.way()))));
        return new Drive(cores, coils, besides, flown(coils, record, cores, besides));
    }

    /** Her drive as she would fly it now, at her mass: what INTERCEPT times her later warps with. */
    private WarpDriveModel flownDrive(ShipHandle ship, WarpRecord record) {
        double mass = ships.state().kinematicsOf(ship).value().map(k -> k.mass().massKg())
                .orElse(WarpDriveModel.REFERENCE_MASS_KILOGRAMS);
        return drive(ship.ship(), record, mass).flown();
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
     * @return her drive model and working cores, or null for a ship with no coils (the standard model then)
     */
    public dev.voidcraft.domain.navigation.RouteCostModel costsOf(ShipKey ship) {
        if (sources.registry().byCapability(ship, WarpCoilTypes.COIL_CAPABILITY).isEmpty()) {
            return null;
        }
        double mass = ships.directory().resolve(ship).value()
                .flatMap(handle -> ships.state().kinematicsOf(handle).value())
                .map(k -> k.mass().massKg()).orElse(WarpDriveModel.REFERENCE_MASS_KILOGRAMS);
        WarpRecord record = recordOf(ship);
        WarpFacts.DriveCoreFacts cores = driveCoresOf(ship, record);
        WarpDriveModel drive = flown(driveOf(ship, mass), record, cores);
        if (drive.chargeWatts() == 0) {
            return null;
        }
        // ADR-0194: the drives she has a working core for decide which lanes the planner gives her.
        java.util.EnumSet<Warp.Kind> drives = java.util.EnumSet.of(Warp.Kind.NORMAL);
        for (Warp.Kind kind : Warp.Kind.values()) {
            if (cores.available(kind)) {
                drives.add(kind);
            }
        }
        return new dev.voidcraft.domain.warp.WarpRouteCosts(drive, drives);
    }

    private WarpDriveModel driveOf(ShipKey ship, double mass) {
        return WarpDriveModel.of(sources.registry().byCapability(ship, WarpCoilTypes.COIL_CAPABILITY), mass,
                paceOf(ship));
    }

    /**
     * ADR-0185: her coils flown the way this attempt goes, at the factor she flies at: her crew's, held to her top.
     *
     * @param coils her coils' drive, as {@link WarpDriveModel#of} reads them
     * @param record her drive record
     * @param cores her drive cores
     * @return the drive the machine is told of
     */
    static WarpDriveModel flown(WarpDriveModel coils, WarpRecord record, WarpFacts.DriveCoreFacts cores) {
        return flown(coils, record, cores, java.util.OptionalInt.empty());
    }

    /**
     * As above, in a group: no faster than the slowest of the others.
     *
     * @param besides the slowest factor the others of her group fly at; empty when she goes alone
     * @return the drive the machine is told of
     */
    static WarpDriveModel flown(WarpDriveModel coils, WarpRecord record, WarpFacts.DriveCoreFacts cores,
            java.util.OptionalInt besides) {
        int top = Math.min(coils.topFactor(record.way(), cores.grade(record.way())),
                besides.orElse(WarpFactors.MAX));
        return coils.flying(record.way(), WarpFactors.clamp(record.factor(), top));
    }

    /**
     * Tells her group the factor she would fly at alone, and reads the slowest of the others'.
     *
     * @param ship a ship
     * @param own her crew's factor, held to her own top
     * @return the slowest factor the others of her group fly at; empty when she goes alone
     */
    private java.util.OptionalInt groupSpeed(ShipKey ship, int own) {
        Optional<WarpGroups.Group> group = groups.of(ship);
        if (group.isEmpty()) {
            return java.util.OptionalInt.empty();
        }
        group.get().flies(ship, own);
        return group.get().besides(ship);
    }

    /**
     * ADR-0185: her Transwarp and Riptide cores, and what the core of the attempt in hand was served on the last
     * solve.
     */
    private WarpFacts.DriveCoreFacts driveCoresOf(ShipKey ship, WarpRecord record) {
        WarpFacts.DriveCoreFacts fitted = driveCores(sources.registry(), ship);
        if (!reservesCore(record)) {
            return fitted;
        }
        Optional<dev.voidcraft.model.power.PowerConsumerShare> share = WarpDriveCoreTypes.capabilityOf(record.kind())
                .flatMap(capability -> WarpDriveCoreTypes.working(sources.registry().byCapability(ship, capability)))
                .flatMap(core -> sources.allocation().last(ship).map(view -> view.attached().get(core.key())));
        return new WarpFacts.DriveCoreFacts(fitted.transwarp(), fitted.riptide(),
                share.map(dev.voidcraft.model.power.PowerConsumerShare::served).orElse(0),
                share.map(dev.voidcraft.model.power.PowerConsumerShare::demand).orElse(0));
    }

    /**
     * ADR-0185: the working class of each drive core a ship carries, as the drive reads them (no power figures).
     *
     * @param registry the component registry
     * @param ship a ship
     * @return her cores, nothing served or asked
     */
    public static WarpFacts.DriveCoreFacts driveCores(ComponentRegistry registry, ShipKey ship) {
        return new WarpFacts.DriveCoreFacts(
                WarpDriveCoreTypes.working(registry.byCapability(ship, WarpDriveCoreTypes.TRANSWARP_CAPABILITY))
                        .map(ComponentRecord::grade),
                WarpDriveCoreTypes.working(registry.byCapability(ship, WarpDriveCoreTypes.RIPTIDE_CAPABILITY))
                        .map(ComponentRecord::grade),
                0, 0);
    }

    /**
     * ADR-0185: whether this attempt draws on a drive core: it was armed with one, and it is being prepared or is in
     * transit. Read from the record alone, never from what the machine asked of the coils, so a held field that asks
     * nothing of its coils still keeps its core's demand, and the core is seen served the tick power returns.
     *
     * @param record her drive record
     * @return whether her core is to be reserved this tick
     */
    static boolean reservesCore(WarpRecord record) {
        State state = record.state();
        return record.coreAtArm().isPresent() && record.kind() != Warp.Kind.NORMAL
                && (state == State.VALIDATING || state == State.CHARGING || state == State.READY
                || state == State.ENGAGING || state == State.TRANSIT);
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
        return coreOf(sources.reactors().last(ship));
    }

    /**
     * Her cores as the drive reads them at every check: the one reading, which the warp scenario's start test also
     * calls (final review 2, finding 9).
     *
     * @param view her reactors' last thermal view, empty when none has been stepped
     * @return what the drive knows of her cores
     */
    public static WarpFacts.CoreFacts coreOf(Optional<dev.voidcraft.model.power.ReactorThermalView> view) {
        boolean producing = false;
        boolean overheated = false;
        boolean coolingFailed = false;
        boolean scrammed = false;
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

    /**
     * Whether her condition holds her warp ({@link Warp.Refusal#UNSAFE_CONDITION}); the warp scenario's start test
     * asks it too (final review 2, finding 9).
     *
     * @param condition her condition now
     * @return true when it is critical, heat and radiation aside (ADR-0180: they are why a ship flees)
     */
    public static boolean unsafe(dev.voidcraft.model.condition.ShipCondition condition) {
        return dev.voidcraft.model.condition.ShipCondition.levelIgnoringEnvironment(condition.causes())
                == AlertLevel.CRITICAL;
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
        return systemPoint(system, 0);
    }

    private Optional<WorldPoint> systemPoint(CelestialKey system, long later) {
        return sources.navigation().get().flatMap(nav -> nav.space().worldPositionOf(system, nav.tick() + later));
    }

    /**
     * The world point a leg starts from: for an in-system jump, where she left normal space, or where she is while she
     * has not left it yet, so that she turns onto the line she will fly.
     */
    private Optional<WorldPoint> startOf(ShipKey ship, WarpLeg leg, long delay) {
        if (leg.inSystem() && departedFrom.containsKey(ship)) {
            return Optional.of(departedFrom.get(ship));
        }
        State state = recordOf(ship).state();
        if (leg.inSystem() && !settling.containsKey(ship) && (state == State.VALIDATING || state == State.CHARGING
                || state == State.READY || state == State.ENGAGING)) {
            Optional<WorldPoint> here = ships.directory().resolve(ship).value()
                    .flatMap(h -> ships.state().frameOf(h).value())
                    .filter(f -> f.dimension().equals(SpaceDimension.KEY)).map(ShipFrame::worldAnchor);
            if (here.isPresent()) {
                return here;
            }
        }
        return systemPoint(leg.from(), delay);
    }

    /**
     * The world point a leg ends at: the far star's root for a lane, and for an in-system jump to a body, the point
     * just ahead of it on its orbit ({@link #systemArrival}); a jump back to a system's root ends at its root.
     */
    private Optional<WorldPoint> endOf(ShipKey ship, WarpLeg leg, long delay) {
        if (!leg.inSystem()) {
            return systemPoint(leg.to(), delay);
        }
        Optional<NavigationService> nav = sources.navigation().get();
        if (nav.isEmpty()) {
            return Optional.empty();
        }
        Optional<dev.voidcraft.model.navigation.Destination> body = nav.get().catalog().destination(leg.to())
                .filter(d -> d.tier() == dev.voidcraft.model.navigation.DestinationTier.BODY);
        long arrivalTick = nav.get().tick() + delay;
        Optional<WorldPoint> now = nav.get().space().worldPositionOf(leg.to(), arrivalTick);
        if (body.isEmpty() || now.isEmpty()) {
            return now;
        }
        Optional<WorldPoint> later = nav.get().space().worldPositionOf(leg.to(), arrivalTick + 20);
        double distance = SYSTEM_ARRIVAL_SHARE * body.get().arrivalRadiusMetres();
        java.util.OptionalDouble capture = captureRadius.apply(leg.to());
        double speed = later.map(l -> Math.hypot(l.x() - now.get().x(), l.z() - now.get().z())).orElse(0.0);
        if (capture.isPresent()) {
            // ADR-0181: outside the capture line, on the body's own predicted track, so it sweeps over her. The line
            // is a turning cube whose corners stand sqrt(3) times its inscribed radius from the centre: beyond them
            // she cannot drop out already inside it, whichever way the body has turned (found by review).
            distance = captureDropDistance(distance, capture.getAsDouble(), speed);
            if (speed > 1e-3) {
                long ahead = Math.round(distance / speed * 20);
                Optional<WorldPoint> onTrack = nav.get().space().worldPositionOf(leg.to(), arrivalTick + ahead);
                if (onTrack.isPresent()) {
                    return Optional.of(new WorldPoint(onTrack.get().x(), CORRIDOR_Y, onTrack.get().z()));
                }
            }
        }
        return Optional.of(systemArrival(now.get(), later.orElse(now.get()),
                startOf(ship, leg, delay).orElse(now.get()), distance));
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
        // The scenario formation and every departing ship must agree on the system roots.
        return leg.inSystem() ? direction(ship, leg, 0) : laneDirection(leg.from(), leg.to());
    }

    private Optional<WorldVector> direction(ShipKey ship, WarpLeg leg, long delay) {
        return along(startOf(ship, leg, delay), endOf(ship, leg, delay));
    }

    private static Optional<WorldVector> along(Optional<WorldPoint> from, Optional<WorldPoint> to) {
        if (from.isEmpty() || to.isEmpty()) {
            return Optional.empty();
        }
        double dx = to.get().x() - from.get().x();
        double dz = to.get().z() - from.get().z();
        double length = Math.hypot(dx, dz);
        return length < 1 ? Optional.empty() : Optional.of(new WorldVector(dx / length, 0, dz / length));
    }

    private Optional<Rotation> headingAlong(ShipKey ship, WarpLeg leg) {
        return direction(ship, leg).map(d -> dev.voidcraft.model.warp.WarpHeading.alongLane(d.x(), d.z()));
    }

    /**
     * The world point a permille along a leg's lane names: the two system roots, interpolated, and short of the far
     * star by the arrival standoff at the lane's end. An in-system jump runs from where she started to her drop-out
     * point beside the body, with no standoff.
     */
    Optional<WorldPoint> lanePoint(ShipKey ship, WarpLeg leg, int permille, boolean arrival) {
        return lanePoint(ship, leg, permille, arrival, 0);
    }

    private Optional<WorldPoint> lanePoint(ShipKey ship, WarpLeg leg, int permille, boolean arrival, long delay) {
        Optional<WorldPoint> from = startOf(ship, leg, delay);
        Optional<WorldPoint> to = endOf(ship, leg, delay);
        Optional<WorldVector> dir = !leg.inSystem() && delay == 0 ? direction(ship, leg) : along(from, to);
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

    /**
     * Steps the arrival sideways off the lane until no other hull's box overlaps hers, nor the place already chosen for
     * another ship arriving ({@link WarpArrivals}); ships that left together come out in the places they left in.
     */
    private WorldPoint clearArrival(ShipKey ship, ShipFrame frame, Optional<BlockRegion> extent, WorldPoint point,
            Rotation heading, WarpLeg leg) {
        WorldVector side = direction(ship, leg).map(d -> new WorldVector(-d.z(), 0, d.x()))
                .orElse(new WorldVector(1, 0, 0));
        return clearPoint(ship, frame, extent, arrivalPlaces.formationPoint(ship, leg.lane().toString(), point),
                heading, side);
    }

    private WorldPoint clearPoint(ShipKey ship, ShipFrame frame, Optional<BlockRegion> extent, WorldPoint point,
            Rotation heading, WorldVector side) {
        if (extent.isEmpty()) {
            return point;
        }
        Function<WorldPoint, WorldAabb> boxAt = candidate -> {
            AABB box = worldBox(new ShipFrame(frame.dimension(), frame.modelAnchor(), candidate, heading,
                    frame.scale()), extent.get());
            return new WorldAabb(frame.dimension(), new WorldPoint(box.minX, box.minY, box.minZ),
                    new WorldPoint(box.maxX, box.maxY, box.maxZ));
        };
        Predicate<WorldAabb> standing = aabb -> !ships.locator().shipsIntersecting(aabb).value()
                .orElse(List.of()).isEmpty();
        WorldPoint chosen = arrivalPlaces.chooseAt(ship, point, side, boxAt, standing);
        if (standing.test(boxAt.apply(chosen))) {
            LOGGER.warn("WARP-ARRIVAL no clear point in {} candidates near {}; she arrives there anyway",
                    CLEARANCE_CANDIDATES, point);
        }
        return chosen;
    }

    /**
     * The heading a lane between two systems is flown on: from the first's root to the second's, as every ship on it
     * is turned onto it before she goes.
     *
     * @param from the system she leaves
     * @param to the system she goes to
     * @return a level unit vector; empty when either cannot be placed
     */
    public Optional<WorldVector> laneDirection(CelestialKey from, CelestialKey to) {
        return along(systemPoint(from), systemPoint(to));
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
        this.tickets.release(tickets);
        if (!tickets.isEmpty()) {
            LOGGER.info("WARP-RELEASE {} chunk tickets queued ({} waiting)", tickets.size(), this.tickets.releasing());
        }
    }

    /**
     * Gives back at most {@link #RELEASES_PER_TICK} queued tickets and puts down at most {@link #PLACES_PER_TICK}.
     * Called once a tick.
     */
    private void releaseSome() {
        ServerLevel level = server.getLevel(SpaceDimension.LEVEL);
        if (level == null) {
            tickets.clear();
            return;
        }
        tickets.pump(new ChunkTicketMeter.Tickets() {
            @Override
            public void add(ChunkPos pos) {
                level.getChunkSource().addRegionTicket(TICKET, pos, 1, pos);
            }

            @Override
            public void remove(ChunkPos pos) {
                level.getChunkSource().removeRegionTicket(TICKET, pos, 1, pos);
            }
        }, PLACES_PER_TICK, RELEASES_PER_TICK);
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
