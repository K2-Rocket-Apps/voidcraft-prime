package dev.voidcraft.bootstrap.planet;

import dev.voidcraft.bootstrap.engine.ShipMoves;
import dev.voidcraft.bootstrap.shipmove.ShipCrewCarrier;
import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.planet.PlanetApproach;
import dev.voidcraft.domain.planet.PlanetTransferCoordinator;
import dev.voidcraft.domain.planet.PlanetTransferPorts;
import dev.voidcraft.domain.planet.PlanetTransforms;
import dev.voidcraft.domain.planet.ArrivalClearance;
import dev.voidcraft.domain.planet.PlanetIntercept;
import dev.voidcraft.domain.planet.PlanetTransitionDesk;
import dev.voidcraft.domain.planet.PlanetTransitionRequests;
import dev.voidcraft.domain.planet.PlanetTransitionValidator;
import dev.voidcraft.domain.planet.TransferCompatibility;
import dev.voidcraft.model.planet.PlanetTransition;
import dev.voidcraft.model.planet.PlanetTransition.Intent;
import dev.voidcraft.model.planet.PlanetTransition.Phase;
import dev.voidcraft.model.planet.PlanetTransition.Refusal;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.ship.ShipTransferPort;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.planet.CubeFace;
import dev.voidcraft.model.planet.PlanetAddress;
import dev.voidcraft.model.planet.PlanetBinding;
import dev.voidcraft.model.planet.PlanetFrames.BodyFrame;
import dev.voidcraft.model.planet.PlanetFrames.Motion;
import dev.voidcraft.model.planet.PlanetFrames.SurfaceMotion;
import dev.voidcraft.model.planet.PlanetFrames.VelocityPolicy;
import dev.voidcraft.model.planet.PlanetRegion;
import dev.voidcraft.model.planet.PlanetTransfer;
import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import dev.voidcraft.model.planet.PlanetTransfer.Checkpoint;
import dev.voidcraft.model.planet.PlanetTransfer.Direction;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.planet.PlanetTransfer.JournalState;
import dev.voidcraft.model.planet.PlanetTransfer.Manifest;
import dev.voidcraft.model.planet.PlanetTransfer.Passenger;
import dev.voidcraft.model.planet.PlanetTransfer.PassengerKind;
import dev.voidcraft.model.planet.PlanetTransfer.Request;
import dev.voidcraft.model.planet.PlanetTransfer.Stage;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.persistence.planet.AsyncPlanetJournal;
import dev.voidcraft.persistence.planet.FilePlanetJournal;
import dev.voidcraft.persistence.planet.PlanetBindingStore;
import dev.voidcraft.replication.space.SpaceSkyService.PlanetGeometry;
import dev.voidcraft.persistence.io.FileReplace;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.OptionalLong;
import java.util.Properties;
import java.util.UUID;
import java.util.function.BiFunction;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import dev.voidcraft.adapter.fabric.planet.PlanetPlayers;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.phys.AABB;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Issue #39's planet transition prototype, composed on the running server.
 *
 * <p>It owns one {@link PlanetTransferCoordinator} and supplies its {@link PlanetTransferPorts} from the live world:
 * the hull census through the VS adapter's {@link ShipTransferPort}, verification digests of the ship's components,
 * power graph, cargo and crew roster, crew placement, a scoped save of the two worlds a transfer touched before its
 * receipt is written, and quarantine. It also watches the one admitted ship through the approach regions: in space
 * by {@link PlanetApproach#advance} against Earth's authoritative body frame, and on the surface by its chart height.
 *
 * <p>The transition is <b>staged</b>, not seamless: the native move is VS 2.4.11's dimension teleport and a client
 * crossing it sees the ordinary dimension-change screen. ADR-0163 records why and what a continuous handoff (#41)
 * would replace. Admission is developer-only ({@code -Dvoidcraft.devCommands=true}, permission 4); recovery of a
 * transfer a previous run left unresolved always runs.
 */
public final class PlanetRuntime implements PlanetTransferPorts, PlanetTransitionRequests {
    private static final Logger LOGGER = LoggerFactory.getLogger("voidcraft/planet");
    /** The sky seed's Earth (ADR-0126): the only body the prototype binds. */
    public static final CelestialKey EARTH = new CelestialKey("voidcraft", "sol/earth");
    private static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");
    private static final TicketType<ChunkPos> TICKET = TicketType.create(
            "voidcraft_planet_transfer", Comparator.comparingLong(ChunkPos::toLong));
    private static final int MAX_TICKETS = 64;

    private final MinecraftServer server;
    private final ShipMoves ships;
    private final ShipTransferPort transfers;
    private final ComponentRegistry components;
    private final PowerNetworkSystem power;
    private final BiFunction<CelestialKey, Long, Optional<PlanetGeometry>> geometry;
    private final Path directory;
    private final PlanetBindingStore bindings;
    private final AsyncPlanetJournal journal;
    private final PlanetTransferCoordinator coordinator;
    private final Map<UUID, Arrival> arrivals = new LinkedHashMap<>();
    private final List<String> events = new ArrayList<>();
    /** The hull census before admission has the same bound as every coordinator stage. */
    private static final int SURVEY_TICKS = 1_200;
    /**
     * Observations a digest may disagree for before it counts: seen live, the moved containers' block entities reach
     * the destination chunk a few ticks after its blocks, so the first census can read the hull without its cargo.
     */
    private static final int DIGEST_SETTLE_OBSERVATIONS = 40;
    /** ADR-0163's crew placement and drag settling, shared with Issue #745's developer relocation. */
    private final ShipCrewCarrier crew;
    /**
     * ADR-0170 Amendment 1: each arrived hull held still while the players just placed aboard her finish changing
     * dimension, then let go with her velocity. One a ship; a hold outlives its transfer, so the next ship's crossing
     * can begin, and end, while an earlier hull is still held.
     */
    private final Map<ShipKey, CrewHold> crewHolds = new LinkedHashMap<>();
    /** Holds a previous run wrote down and did not release (a crash while held): let go once each ship loads. */
    private final java.util.Set<ShipKey> staleHolds = new java.util.LinkedHashSet<>();
    /**
     * Whether a player is carried by a ship: held by her artificial gravity, the one thing that keeps a crew member on
     * a deck in a weightless world (ADR-0079). The composition root supplies it from the crew gravity hook.
     */
    private java.util.function.BiPredicate<ServerPlayer, ShipKey> carriedBy = (player, ship) -> false;
    /** What the field found for a player, for the wait log. */
    private java.util.function.Function<ServerPlayer, String> fieldSays = player -> "unknown";
    /** Tells artificial gravity where a player's feet were put aboard a ship, so her field takes them there. */
    private CrewPlaced crewPlaced = (player, ship, feet) -> { };
    /** Keeps a player who has just come back where they were put aboard, until their client says where they stand. */
    private CrewPlaced crewReturned = (player, ship, feet) -> { };
    /** Where a ship's artificial gravity holds a player's feet in her frame, as the server last accepted them. */
    private java.util.function.BiFunction<ServerPlayer, ShipKey, Optional<ModelPoint>> heldFeet =
            (player, ship) -> Optional.empty();

    /** Where a crossing put a crew member's feet, in her ship's own frame. */
    @FunctionalInterface
    public interface CrewPlaced {
        void placed(ServerPlayer player, ShipKey ship, ModelPoint feet);
    }
    /** The longest a hull is held for her crew, however long a client takes to come back. */
    static final int CREW_HOLD_MAX_TICKS = 600;
    /** Ticks a hull stays held after the last of her crew's clients is back, while each lands on her deck. */
    static final int CREW_HOLD_SETTLE_TICKS = 40;

    private static final class CrewHold {
        final ShipKey ship;
        final Map<UUID, ModelPoint> crew;
        final long since;
        boolean replaced;
        long back = -1;

        CrewHold(ShipKey ship, Map<UUID, ModelPoint> crew, long since) {
            this.ship = ship; this.crew = crew; this.since = since;
        }
    }

    private Watch watch;
    private Transfer transfer;
    private long allocationToken;
    private boolean quarantined;
    private boolean haltRequested;
    private String lastDiagnostic = "";
    private TickStamp now = new TickStamp(0);
    /**
     * Test-only fault point ({@code -Dvoidcraft.planet.faultPause=<stage>|SAVE_PARTIAL|SAVED}, honoured only with the
     * developer flag): once that stage is durable the coordinator stops advancing, or the server thread blocks at that
     * point of the scoped save, so a harness can {@code kill -KILL} the server exactly there.
     */
    private final String faultPause = Boolean.getBoolean("voidcraft.devCommands")
            ? System.getProperty("voidcraft.planet.faultPause", "") : "";
    private boolean faultReported;
    private final List<Long> transferTicks = new ArrayList<>();
    private final Metrics metrics = new Metrics();

    // ---- Issue #41, ADR-0170: production requests ----------------------------------------------------------------
    private final PlanetTransitionDesk desk = new PlanetTransitionDesk();
    private final TransferCompatibility compatibility = new TransferCompatibility();
    /** The region each ship on a bound surface world was last classified in (D3), for feedback and release. */
    private final Map<ShipKey, PlanetRegion> surfaceRegions = new HashMap<>();
    /** Ships whose automatic release was refused, and the tick before which it is not asked again. */
    private final Map<ShipKey, Long> releaseBackoff = new HashMap<>();
    private List<ShipHandle> sweep = List.of();
    private int sweepAt;
    private PlanetConfig config = PlanetConfig.defaults();
    private Hooks hooks = Hooks.none();
    private boolean autobindTried;
    private boolean profilesTried;
    /** Requests answered, for {@code planet status} and the admin view. */
    private final List<String> answers = new ArrayList<>();
    private static final int SWEEP_PER_TICK = 64;
    private static final long RELEASE_BACKOFF_TICKS = 200;

    /**
     * What the composition root supplies the production path: whether a ship is destroyed (ADR-0121), why policy
     * keeps her where she is (a match or a scenario), and where a crew member's progress record is sent.
     */
    public record Hooks(java.util.function.Predicate<ShipKey> destroyed,
            java.util.function.Function<ShipKey, Optional<String>> policy,
            java.util.function.BiConsumer<ServerPlayer, PlanetTransition.Progress> progress) {
        public Hooks {
            Objects.requireNonNull(destroyed, "destroyed");
            Objects.requireNonNull(policy, "policy");
            Objects.requireNonNull(progress, "progress");
        }

        public static Hooks none() {
            return new Hooks(ship -> false, ship -> Optional.empty(), (player, progress) -> { });
        }
    }

    /**
     * ADR-0181: what the planetary interception reads of the Helm and of space, supplied by the composition root. The
     * runtime never moves a hull: it solves where she should fly, the Helm's INTERCEPT autopilot flies her there with
     * her own thrusters, and the crossing is armed only when her own motion carries her over the capture line.
     */
    public interface Interception {
        /** @return the acceleration her working, fed thrusters give her along her bow, m/s^2; empty when unknown */
        OptionalDouble acceleration(ShipKey ship);

        /** @return an upper bound on the body's centre speed through space, m/s; empty when unknown */
        OptionalDouble speedBound(CelestialKey body);

        /** @return whether her Helm is flying the INTERCEPT autopilot now */
        boolean flying(ShipKey ship);

        /** Ends her INTERCEPT autopilot, if it is still flying; anything else at the Helm is left alone. */
        void release(ShipKey ship, TickStamp tick);

        /** Re-engages INTERCEPT under the lease that engaged it, if that lease still holds the Helm. */
        boolean resume(ShipKey ship, long tokenId, TickStamp tick);

        static Interception none() {
            return new Interception() {
                @Override public OptionalDouble acceleration(ShipKey ship) { return OptionalDouble.empty(); }
                @Override public OptionalDouble speedBound(CelestialKey body) { return OptionalDouble.empty(); }
                @Override public boolean flying(ShipKey ship) { return false; }
                @Override public void release(ShipKey ship, TickStamp tick) { }
                @Override public boolean resume(ShipKey ship, long tokenId, TickStamp tick) { return false; }
            };
        }
    }

    /** One accepted orbit entry being flown (ADR-0181). Not durable: a restart ends it, and the Helm holds. */
    private static final class Approach {
        final ShipKey ship;
        final PlanetBinding binding;
        Ask ask;
        final long number;
        final long startedAt;
        long tokenId;
        PlanetIntercept.Plan plan;
        Optional<WorldPoint> aim = Optional.empty();
        /** The tick the aim's crossing was solved for: she passes the aim by then (ADR-0181). */
        OptionalLong arriveBy = OptionalLong.empty();
        long solvedAt = -1;
        long feasibleAt;
        OptionalLong crossing = OptionalLong.empty();
        long seenAt;
        boolean armed;
        String lastLog = "";

        Approach(ShipKey ship, PlanetBinding binding, Ask ask, long number, long tick, PlanetIntercept.Plan plan) {
            this.ship = ship; this.binding = binding; this.ask = ask; this.number = number; this.startedAt = tick;
            this.plan = plan; this.aim = plan.aim(); this.solvedAt = tick; this.feasibleAt = tick; this.seenAt = tick;
            if (plan.aim().isPresent()) { this.arriveBy = OptionalLong.of(plan.interceptTick()); }
        }
    }

    /** The longest one count of a hull on her way into orbit may take: some fifteen counts of an Endeavour. */
    static final int ENTRY_COUNT_TICKS = 200;
    private static final String UNCOUNTED = "her blocks could not be counted in " + ENTRY_COUNT_TICKS / 20
            + " seconds: something on her keeps changing";
    /** At most this many orbit entries are flown at once; a further one is refused QUEUE_FULL. */
    static final int MAX_APPROACHES = 16;
    /** Ticks between re-solves of one interception (staggered by ship). */
    static final int SOLVE_EVERY_TICKS = 10;
    /** The crossing is armed (the transfer begun) when her own motion carries her over the line within this. */
    static final long ARM_LEAD_TICKS = 100;
    /** The hull is fenced when the crossing is this close: from the fence she coasts on her own momentum. */
    static final long FENCE_LEAD_TICKS = 12;
    /** A fenced hull whose crossing is further off than this is let go, and the interception flown again. */
    static final long READY_WAIT_TICKS = 60;
    /** An armed hull that is no longer predicted to cross for this long is let go before the fence. */
    static final int LOST_TICKS = 40;
    /** How long an interception may have no solution because she has no thrust before it is refused INCAPABLE. */
    static final long NO_THRUST_GRACE_TICKS = 200;
    /** How long an interception may have no solution at all before it is refused. */
    static final long NO_SOLUTION_GRACE_TICKS = 600;
    /** How long her hull may be unreadable (unloaded, another fence) before the approach ends. */
    static final long UNSEEN_GRACE_TICKS = 200;
    /** Ships keep a margin from the space dimension's floor and ceiling when an aim point is put. */
    private static final double BAND_MARGIN = 64;

    private final Map<ShipKey, Approach> approaches = new LinkedHashMap<>();
    private Interception interception = Interception.none();

    /**
     * A crew member who logged out aboard the watched ship: her UUID, ship, deck position and the dimension she was
     * saved in. A transfer carries her in its roster without an entity; when she next joins in a dimension her ship has
     * left, she is placed aboard, never duplicated.
     */
    private record Arrival(UUID player, ShipKey ship, ModelPoint local, DimensionKey dimension, boolean owed) {
        Arrival owe() { return owed ? this : new Arrival(player, ship, local, dimension, true); }
    }

    /** Logouts remembered aboard ships that could cross; beyond this the oldest is forgotten. */
    private static final int MAX_ARRIVALS = 1_024;

    /** The one admitted approach. */
    private static final class Watch {
        final ShipKey ship;
        final PlanetBinding binding;
        PlanetApproach.State space = PlanetApproach.State.idle();
        PlanetRegion region = PlanetRegion.SPACE;
        Watch(ShipKey ship, PlanetBinding binding) { this.ship = ship; this.binding = binding; }
    }

    /** What the runtime learned about the transfer in flight; nothing here is authoritative on its own. */
    private static final class Transfer {
        final ShipKey ship;
        final PlanetBinding binding;
        final Direction direction;
        ShipHandle handle;
        Id id;
        ShipTransferPort.Inspection survey;
        List<Passenger> passengers = List.of();
        Request request;
        BlockRegion extent;
        PlanetCensus source;
        PlanetCensus destination;
        final List<ChunkTicket> tickets = new ArrayList<>();
        final List<ChunkTicket> recoveryTickets = new ArrayList<>();
        boolean saved;
        int digestWaits;
        long surveyStarted = -1;
        long invokedAt = -1;
        long startedNanos = System.nanoTime();
        long invokedNanos;
        /** Issue #41: the request that began it, when one did (a developer approach has none). */
        Optional<PlanetTransitionRequests.Ask> ask = Optional.empty();
        long number;
        /** Non-player passengers were moved by placement, so the receipt waits for one more scoped save. */
        boolean entitiesMoved;
        int entityWaits;
        /** True while the arrival is worked out at the native move's own tick (no validation may throw then). */
        boolean atMove;
        /** The crew asked to cancel; a cancel the coordinator made for a refusal is told as that refusal. */
        boolean userCancelled;
        /** ADR-0181: the crossing of an orbit entry being flown; armed by her own motion, not by a request. */
        boolean approach;
        /** The crossing slipped before the move: the approach goes on and the interception is flown again. */
        boolean rearm;
        int lostTicks;
        /** The tick the count now running began, or -1 when she is counted. */
        long uncountedSince = -1;
        Transfer(ShipKey ship, PlanetBinding binding, Direction direction, ShipHandle handle) {
            this.ship = ship; this.binding = binding; this.direction = direction; this.handle = handle;
        }
    }

    private record ChunkTicket(ServerLevel level, ChunkPos pos) { }

    /** Measured per-stage costs, for {@code planet status} and the live rig's measurements. */
    private static final class Metrics {
        long transfers;
        long lastAdmitToInvokeTicks;
        long lastInvokeToTerminalTicks;
        long lastSaveNanos;
        long lastNativeNanos;
        long maxCensusCellsInTick;
        int cellsThisTick;
        long cellsTick = -1;
    }

    private PlanetRuntime(MinecraftServer server, ShipMoves ships, ComponentRegistry components,
            PowerNetworkSystem power, BiFunction<CelestialKey, Long, Optional<PlanetGeometry>> geometry, Path world) {
        this.server = server;
        this.ships = ships;
        this.transfers = ships.transfers();
        this.crew = new ShipCrewCarrier(ships);
        this.components = components;
        this.power = power;
        this.geometry = geometry;
        this.directory = world.resolve("voidcraft").resolve("planets");
        try {
            Files.createDirectories(directory);
        } catch (IOException failed) {
            throw new UncheckedIOException("cannot create " + directory, failed);
        }
        this.bindings = new PlanetBindingStore(directory.resolve("bindings.dat"));
        UUID id = UUID.nameUUIDFromBytes(("voidcraft-planet-journal:" + server.getWorldData().worldGenOptions().seed())
                .getBytes(StandardCharsets.UTF_8));
        this.journal = new AsyncPlanetJournal(new FilePlanetJournal(directory.resolve("journal.dat")), id);
        this.coordinator = new PlanetTransferCoordinator(journal, this);
        loadArrivals();
        loadCrewHold();
        // ADR-0170 D6: a block's appearance (ADR-0146) lives in its chunk's attachment, which the engine's move does
        // not carry; a hull wearing any is refused by name rather than arriving without it.
        compatibility.register(TransferCompatibility.Participant.blocksWhile("appearance",
                "looks are kept in shipyard chunk attachments the move does not copy", this::appearanceBlocker));
    }

    /**
     * Composes the runtime and, before any ship can activate, takes over a transfer the last run left unresolved.
     *
     * @param server the server
     * @param ships the ships, and the moves the transfer makes with them
     * @param components the component registry
     * @param power the power networks
     * @param geometry a body's authoritative frame at a tick, from the space runtime
     * @param world the world directory
     * @return the runtime
     */
    public static PlanetRuntime start(MinecraftServer server, ShipMoves ships, ComponentRegistry components,
            PowerNetworkSystem power, BiFunction<CelestialKey, Long, Optional<PlanetGeometry>> geometry, Path world) {
        PlanetRuntime runtime = new PlanetRuntime(Objects.requireNonNull(server, "server"),
                Objects.requireNonNull(ships, "ships"), Objects.requireNonNull(components, "components"),
                Objects.requireNonNull(power, "power"), Objects.requireNonNull(geometry, "geometry"),
                Objects.requireNonNull(world, "world"));
        if (!runtime.journal.usable()) {
            // The pre-launch guard refuses an unreadable or newer journal before the world opens; reaching here means
            // it changed underneath. Nothing is admitted and nothing is rewritten.
            runtime.note("planet journal unusable at start: " + runtime.journal.fault());
            return runtime;
        }
        JournalState saved = runtime.journal.snapshot();
        if (saved.active().isPresent()) {
            var record = saved.active().orElseThrow();
            Manifest manifest = record.manifest();
            runtime.transfer = new Transfer(manifest.fenced().ship(), manifest.request().binding(),
                    manifest.request().direction(), manifest.fenced());
            runtime.transfer.id = manifest.request().id();
            runtime.transfer.request = manifest.request();
            runtime.transfer.passengers = manifest.passengers();
            runtime.coordinator.recover(saved);
            runtime.loadForRecovery(world, manifest);
            runtime.note("recovering transfer " + manifest.request().id().sequence() + " from " + record.stage()
                    + " for ship " + manifest.fenced().ship().value());
        }
        return runtime;
    }

    /**
     * After a restart Valkyrien Skies loads a ship only while a player is near her or her own chunks hold tickets,
     * and a hull parked at Earth's distance has neither: recovery's fence would wait for good. Her saved pose and
     * shipyard extent are read from the engine's own save (read-only, {@link ShipMoves#savedTransfers}) and exactly
     * her chunks are ticketed in both worlds the transfer touches, ticking, so the engine loads her wherever she was
     * saved. Bounded by the manifest's occupied columns ({@code PlanetTransfer.MAX_COLUMNS}, 16 since ADR-0170
     * Amendment 1, so at most a few dozen tickets once, at boot); released with the transfer's other tickets.
     */
    private void loadForRecovery(Path world, Manifest manifest) {
        var saved = ships.savedTransfers().inspect(world, manifest.request().adapterBinding());
        if (saved.ship().isEmpty()) {
            note("recovery could not read the hull's saved pose (" + saved.state() + ", " + saved.diagnostic()
                    + "); it is loaded when a player comes near");
            return;
        }
        var ship = saved.ship().orElseThrow();
        transfer.extent = ship.extent();
        List<ChunkTicket> wanted = new ArrayList<>();
        for (DimensionKey dimension : List.of(manifest.request().source().frame().dimension(),
                manifest.request().destination().frame().dimension())) {
            levelOf(dimension).ifPresent(level -> {
                for (int cx = ship.extent().min().x() >> 4; cx <= ship.extent().max().x() >> 4; cx++) {
                    for (int cz = ship.extent().min().z() >> 4; cz <= ship.extent().max().z() >> 4; cz++) {
                        wanted.add(new ChunkTicket(level, new ChunkPos(cx, cz)));
                    }
                }
            });
        }
        WorldPoint at = ship.motion().frame().worldAnchor();
        levelOf(ship.motion().frame().dimension()).ifPresent(level -> wanted.add(new ChunkTicket(level,
                new ChunkPos(((int) Math.floor(at.x())) >> 4, ((int) Math.floor(at.z())) >> 4))));
        // Issue #41: where the hull stood at the source, so a non-player passenger saved there is found by placement.
        WorldPoint departed = manifest.request().source().frame().worldAnchor();
        levelOf(manifest.request().source().frame().dimension()).ifPresent(level -> {
            ChunkTicket ticket = new ChunkTicket(level, new ChunkPos(((int) Math.floor(departed.x())) >> 4,
                    ((int) Math.floor(departed.z())) >> 4));
            if (!wanted.contains(ticket)) { wanted.add(ticket); }
        });
        for (ChunkTicket ticket : wanted) {
            // Ticking (distance 1) at its own position: what VS's physics world and ship loading count.
            ticket.level().getChunkSource().addRegionTicket(TICKET, ticket.pos(), 1, ticket.pos());
            transfer.recoveryTickets.add(ticket);
        }
        note("recovery ticketed " + wanted.size() + " chunks for the hull saved in " + ship.motion().frame().dimension()
                + " at " + at);
    }

    /** False when the journal could not be read or written: nothing is admitted and recovery cannot run. */
    public boolean usable() {
        return journal.usable();
    }

    /** The most ships whose latest crew record is kept for the ship computer; the oldest is forgotten first. */
    private static final int LATEST_KEPT = 256;

    /** Each ship's latest progress record, as her crew was last told it: what the ship computer reads. */
    private final Map<Long, PlanetTransition.Progress> latest = java.util.Collections.synchronizedMap(
            new LinkedHashMap<>(16, 0.75f, false) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Long, PlanetTransition.Progress> eldest) {
                    return size() > LATEST_KEPT;
                }
            });

    /**
     * The body whose air a position is in, for the environment's air and re-entry (ADR-0180).
     *
     * @param dimension a dimension
     * @param worldY the height in it
     * @return the bound body, empty above its atmosphere or when the dimension is no planet's surface
     */
    public Optional<CelestialKey> bodyOfAir(dev.voidcraft.model.space.DimensionKey dimension, double worldY) {
        return bindings.bindings().stream()
                .filter(binding -> binding.surface().equals(dimension) && binding.inAir(worldY))
                .map(PlanetBinding::body).findFirst();
    }

    /**
     * @param ship a ship
     * @return the latest transition progress her crew was told, empty when none since the server started
     */
    public Optional<PlanetTransition.Progress> latestProgress(ShipKey ship) {
        return Optional.ofNullable(latest.get(ship.value()));
    }

    /** The adapter asks this before it promotes a ship: a ship named by an unresolved transfer stays fenced. */
    public boolean holds(ShipKey ship) {
        return transfer != null && transfer.ship.equals(ship);
    }

    /** Where a player was when she logged out, read once from her entity on the thread Fabric told us on. */
    private record Departure(UUID player, String name, DimensionKey dimension, WorldPoint at) { }

    private final java.util.concurrent.ConcurrentLinkedQueue<UUID> joins =
            new java.util.concurrent.ConcurrentLinkedQueue<>();
    private final java.util.concurrent.ConcurrentLinkedQueue<Departure> departures =
            new java.util.concurrent.ConcurrentLinkedQueue<>();

    /**
     * Refuses a login while ownership is quarantined, and queues the player for P8, where the Ship API's pose may be
     * read, to be placed aboard if her ship moved without her.
     */
    public void onJoin(ServerPlayer player) {
        if (quarantined) {
            PlanetPlayers.disconnect(player, "Voidcraft: a planet transfer is quarantined; see the log");
            return;
        }
        joins.add(player.getUUID());
    }

    /**
     * Fabric reports a disconnect on a network thread: only her identity and last position are taken here, and P8
     * decides on the server thread whether she logged out aboard the watched ship.
     */
    public void onDisconnect(ServerPlayer player) {
        ResourceLocation id = player.level().dimension().location();
        departures.add(new Departure(player.getUUID(), player.getGameProfile().getName(),
                new DimensionKey(id.getNamespace(), id.getPath()),
                new WorldPoint(player.getX(), player.getY(), player.getZ())));
    }

    private void handleDepartures() {
        Departure departure;
        while ((departure = departures.poll()) != null) {
            if (quarantined || !crossable(departure.dimension())) { continue; }
            // Issue #41: any ship that could cross, found by the few hulls around where she logged out.
            WorldPoint at = departure.at();
            Optional<List<ShipHandle>> near = ships.locator().shipsIntersecting(new WorldAabb(departure.dimension(),
                    new WorldPoint(at.x() - 4, at.y() - 4, at.z() - 4), new WorldPoint(at.x() + 4, at.y() + 4,
                    at.z() + 4))).value();
            for (ShipHandle handle : near.orElse(List.of())) {
                Optional<ShipFrame> frame = ships.state().frameOf(handle).value();
                Optional<BlockRegion> extent = ships.blocks().extentOf(handle).value();
                if (frame.isEmpty() || extent.isEmpty()) { continue; }
                ModelPoint local = ShipCrewCarrier.feetOf(frame.orElseThrow(), at, ShipCrewCarrier.STANDING_EYE_HEIGHT);
                if (!inside(extent.orElseThrow(), local)) { continue; }
                arrivals.remove(departure.player());
                arrivals.put(departure.player(), new Arrival(departure.player(), handle.ship(), local,
                        departure.dimension(), false));
                while (arrivals.size() > MAX_ARRIVALS) { arrivals.remove(arrivals.keySet().iterator().next()); }
                saveArrivals();
                note("crew " + departure.name() + " logged out aboard ship " + handle.ship().value());
                break;
            }
        }
    }

    void handleJoins() {
        UUID joined;
        List<UUID> later = new ArrayList<>();
        while ((joined = joins.poll()) != null) {
            ServerPlayer player = server.getPlayerList().getPlayer(joined);
            Arrival arrival = arrivals.get(joined);
            if (player == null || arrival == null) { continue; }
            if (holds(arrival.ship())) { later.add(joined); continue; } // Waits for its ship's transfer to resolve.
            if (!arrival.owed()) {
                // Her ship has not crossed since she logged out: she wakes where she was saved, as anyone does.
                arrivals.remove(joined);
                saveArrivals();
                continue;
            }
            Optional<ShipHandle> handle = ships.directory().resolve(arrival.ship()).value();
            Optional<ShipFrame> frame = handle.flatMap(h -> ships.state().frameOf(h).value());
            if (frame.isEmpty()) { later.add(joined); continue; }
            arrivals.remove(joined);
            // Always aboard: her saved position may be in the right dimension and still nowhere near the hull, which
            // has crossed and come back without her.
            place(player, frame.orElseThrow(), arrival.local());
            crewReturned.placed(player, arrival.ship(), arrival.local());
            note("placed returning crew " + player.getGameProfile().getName() + " aboard ship "
                    + arrival.ship().value() + " in " + frame.orElseThrow().dimension());
            saveArrivals();
        }
        joins.addAll(later);
    }

    // ------------------------------------------------------------------------------------------------------------
    // tick phases
    // ------------------------------------------------------------------------------------------------------------

    private boolean holding() {
        if (faultPause.isEmpty() || transfer == null || transfer.id == null) { return false; }
        boolean reached = journal.snapshot().active()
                .filter(record -> record.stage().name().equals(faultPause)).isPresent();
        if (reached && !faultReported) {
            faultReported = true;
            LOGGER.info("PLANET-FAULT-POINT {} durable for transfer {}; holding", faultPause, transfer.id.sequence());
        }
        return reached;
    }

    private void blockAt(String point) {
        if (!faultPause.equals(point)) { return; }
        LOGGER.info("PLANET-FAULT-POINT {} reached for transfer {}; blocking the server thread", point,
                transfer.id.sequence());
        while (true) {
            try {
                Thread.sleep(1_000);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    /** The whole server tick, measured by the composition root: kept for every tick a transfer is in flight. */
    public void recordWholeTick(long nanos) {
        if (transfer != null && transferTicks.size() < 20_000) { transferTicks.add(nanos); }
    }

    /** P0, after lifecycle reconciliation: allocation acknowledgements, then the coordinator's lifecycle work. */
    public void p0(TickStamp tick) {
        now = tick;
        if (holding()) { return; }
        if (allocationToken != 0) {
            for (var completion : journal.drain()) {
                if (completion.token() != allocationToken) { continue; }
                allocationToken = 0;
                if (!completion.durable() || transfer == null) {
                    note("planet transfer allocation was not durable: " + completion.fault());
                    transfer = null;
                    continue;
                }
                transfer.id = new Id(journal.snapshot().journal(), journal.snapshot().allocatedThrough());
            }
            return;
        }
        coordinator.advance(tick, System.nanoTime(), TickPhase.P0_RECONCILE_LIFECYCLE);
    }

    /** P8: approach classification, survey, then the coordinator's world work. */
    public void p8(TickStamp tick) {
        settle();
        tendCrewHold(tick);
        handleDepartures();
        handleJoins();
        if (haltRequested || holding()) { return; }
        autobind(tick);
        autobindProfiles(tick);
        if (!quarantined && journal.usable()) { sweepSurface(tick); }
        if (transfer == null) {
            observeApproach(tick);
        }
        tendApproaches(tick);
        if (transfer == null && !quarantined && journal.usable()) {
            startNext(tick);
        }
        if (transfer != null && transfer.request == null && transfer.id != null) {
            survey(tick);
        }
        queueBeat(tick);
        publishTransfer();
        if (allocationToken == 0) {
            coordinator.advance(tick, System.nanoTime(), TickPhase.P8_COMMIT);
        }
    }

    /** P10: the coordinator's durable writes, then completion and containment. */
    public void p10(TickStamp tick) {
        if (holding()) { return; }
        if (allocationToken == 0) {
            coordinator.advance(tick, System.nanoTime(), TickPhase.P10_PERSIST_AND_PUBLISH);
        }
        if (transfer == null || transfer.id == null || transfer.request == null) { return; }
        var status = coordinator.status(transfer.id);
        if (status.fatalWorld() || journalSettled(Stage.QUARANTINED)) {
            if (!haltRequested) {
                haltRequested = true;
                note("planet transfer " + transfer.id.sequence() + (status.fatalWorld() ? " could not be contained ("
                        : " is quarantined (") + status.fault() + "); stopping the server with every file kept");
                server.halt(false);
            }
            return;
        }
        if (status.completed() && journal.snapshot().active().isEmpty()) {
            finish(status, tick);
        }
    }

    private static double percentile(List<Long> sorted, int percent) {
        int index = (int) Math.ceil(percent / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.max(0, Math.min(sorted.size() - 1, index))) / 1e6;
    }

    private static long fileSize(Path file) {
        try {
            return Files.size(file);
        } catch (IOException absent) {
            return -1;
        }
    }

    private boolean journalSettled(Stage stage) {
        return journal.snapshot().active().filter(record -> record.stage() == stage).isPresent();
    }

    private void finish(PlanetTransferCoordinator.Status status, TickStamp tick) {
        Transfer done = transfer;
        var outcome = status.outcome().orElseThrow();
        metrics.transfers++;
        metrics.lastInvokeToTerminalTicks = done.invokedAt < 0 ? 0 : tick.tick() - done.invokedAt;
        note("planet transfer " + done.id.sequence() + " " + done.direction + " ended " + outcome
                + (status.fault() == Fault.NONE ? "" : " (" + status.fault() + ")") + " in "
                + (System.nanoTime() - done.startedNanos) / 1_000_000 + " ms");
        List<Long> sorted = new ArrayList<>(transferTicks);
        sorted.sort(null);
        if (!sorted.isEmpty()) {
            LOGGER.info("PLANET-TICKS transfer={} samples={} p50Ms={} p95Ms={} p99Ms={} maxMs={}", done.id.sequence(),
                    sorted.size(), percentile(sorted, 50), percentile(sorted, 95), percentile(sorted, 99),
                    sorted.get(sorted.size() - 1) / 1e6);
        }
        transferTicks.clear();
        LOGGER.info("PLANET-COST transfer={} direction={} outcome={} admitToInvokeTicks={} invokeToTerminalTicks={} "
                + "nativeMs={} scopedSaveMs={} journalBytes={} wallMs={}", done.id.sequence(), done.direction, outcome,
                metrics.lastAdmitToInvokeTicks, metrics.lastInvokeToTerminalTicks, metrics.lastNativeNanos / 1e6,
                metrics.lastSaveNanos / 1e6, fileSize(directory.resolve("journal.dat")),
                (System.nanoTime() - done.startedNanos) / 1e6);
        transfer = null;
        if (outcome == PlanetTransfer.Outcome.DESTINATION) {
            boolean owedChanged = false;
            for (Map.Entry<UUID, Arrival> entry : arrivals.entrySet()) {
                if (entry.getValue().ship().equals(done.ship) && !entry.getValue().owed()
                        && server.getPlayerList().getPlayer(entry.getKey()) == null) {
                    entry.setValue(entry.getValue().owe());
                    owedChanged = true;
                }
            }
            if (owedChanged) { saveArrivals(); }
            if (done.direction == Direction.DESCEND) {
                surfaceRegions.put(done.ship, PlanetRegion.UPPER_ORBIT);
            } else {
                surfaceRegions.remove(done.ship);
            }
        } else {
            releaseBackoff.put(done.ship, tick.tick() + RELEASE_BACKOFF_TICKS);
        }
        // Any approach of hers, not only the one this transfer was armed for: a capture begun some other way (the
        // developer watch) that arrives must not leave an approach to be "abandoned" on the surface (found by review).
        Approach flown = done.approach || outcome == PlanetTransfer.Outcome.DESTINATION
                ? approaches.get(done.ship) : null;
        if (flown != null && outcome != PlanetTransfer.Outcome.DESTINATION && done.rearm
                && outcome != PlanetTransfer.Outcome.QUARANTINED) {
            // ADR-0181: the crossing slipped before the native move (she was not where her momentum said she would be
            // when the line came). Nothing moved; the interception goes on and the Helm flies it again.
            flown.armed = false;
            flown.crossing = OptionalLong.empty();
            flown.solvedAt = -1;
            if (!interception.resume(done.ship, flown.tokenId, tick)) {
                // Nobody holds her Helm any more (the fence ended the lease), or the crew took the stick back: an
                // entry nobody is flying is ended by name rather than left to drift until the cap.
                endApproach(flown, Phase.REFUSED, Refusal.MISSED, "the crossing slipped (" + lastDiagnostic
                        + ") and no one is flying the interception now; ask again from the Helm");
                return;
            }
            interceptLog(flown, "crossing slipped (" + lastDiagnostic + "); flying the interception again");
            publish(done.ship, done.passengers, approachProgress(flown, "the crossing slipped: " + lastDiagnostic));
            return;
        }
        if (flown != null) {
            approaches.remove(done.ship);
            interception.release(done.ship, tick);
            interceptLog(flown, "ended with the crossing " + outcome);
        }
        if (done.ask.isPresent()) {
            Phase phase;
            Refusal refusal = Refusal.NONE;
            switch (outcome) {
                case DESTINATION -> phase = done.direction == Direction.DESCEND ? Phase.ARRIVED : Phase.RETURNED;
                case CANCELLED -> {
                    if (done.userCancelled || status.fault() == Fault.NONE) {
                        phase = Phase.CANCELLED;
                    } else {
                        phase = Phase.REFUSED;
                        refusal = refusalOf(status.fault());
                    }
                }
                case QUARANTINED -> phase = Phase.QUARANTINED;
                default -> {
                    phase = Phase.REFUSED;
                    refusal = lastDiagnostic.contains("arrival") ? Refusal.OBSTRUCTED
                            : lastDiagnostic.contains("crew") ? Refusal.CREW : Refusal.UNAVAILABLE;
                }
            }
            publish(done.ship, done.passengers, progress(done.number, done.ask.orElseThrow(), phase, refusal, 0, 0, 0,
                    outcome == PlanetTransfer.Outcome.DESTINATION ? (done.direction == Direction.DESCEND
                            ? "in upper orbit, flying relative to the planet" : "released into space")
                            : lastDiagnostic));
            if (outcome == PlanetTransfer.Outcome.DESTINATION) {
                tellCrew(done.ship, done.direction == Direction.DESCEND
                        ? "Captured by " + bodyName(done.binding) + ": upper orbit, flying relative to the planet"
                        : "Released from " + bodyName(done.binding) + "'s orbit into space");
            }
        }
        if (watch != null && watch.ship.equals(done.ship) && outcome != PlanetTransfer.Outcome.DESTINATION) {
            // A refused or cancelled crossing is not retried by itself: the approach must be admitted again.
            note("approach of ship " + done.ship.value() + " stood down after " + outcome + ": " + lastDiagnostic);
            watch = null;
        }
        if (watch != null && watch.ship.equals(done.ship)) {
            if (outcome == PlanetTransfer.Outcome.DESTINATION) {
                if (done.direction == Direction.DESCEND) {
                    watch.region = PlanetRegion.UPPER_ORBIT;
                    tellCrew(done.ship, "Captured by " + bodyName(done.binding)
                            + ": upper orbit, flying relative to the planet");
                } else {
                    // Released with her own (pilot) velocity and none of Earth's carry, Earth's spin sweeps the face
                    // back over a slow hull within seconds. A completed ascent therefore ends the approach rather
                    // than re-capturing her; flying away from a moving body is #41's approach controller.
                    tellCrew(done.ship, "Released from " + bodyName(done.binding) + "'s orbit into space");
                    note("approach of ship " + done.ship.value() + " complete; admit it again to approach");
                    watch = null;
                }
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // approach
    // ------------------------------------------------------------------------------------------------------------

    private void observeApproach(TickStamp tick) {
        if (watch == null || quarantined || !journal.usable()) { return; }
        Optional<ShipHandle> handle = ships.directory().resolve(watch.ship).value();
        if (handle.isEmpty() || ships.directory().stateOf(watch.ship).value()
                .filter(ShipLifecycleState.ACTIVE::equals).isEmpty()) { return; }
        Optional<ShipFrame> frame = ships.state().frameOf(handle.orElseThrow()).value();
        if (frame.isEmpty()) { return; }
        DimensionKey dimension = frame.orElseThrow().dimension();
        if (dimension.equals(watch.binding.surface())) {
            double height = frame.orElseThrow().worldAnchor().y() - PlanetBinding.SURFACE_DATUM_Y;
            PlanetRegion previous = watch.region == PlanetRegion.SPACE ? PlanetRegion.UPPER_ORBIT : watch.region;
            PlanetRegion next = PlanetApproach.surfaceRegion(watch.binding, previous, height);
            if (next == PlanetRegion.SPACE) {
                begin(handle.orElseThrow(), Direction.ASCEND, watch.binding);
            } else if (next != watch.region) {
                tellCrew(watch.ship, regionLine(watch.region, next));
                watch.region = next;
            }
            surfaceRegions.put(watch.ship, next == PlanetRegion.SPACE ? PlanetRegion.UPPER_ORBIT : next);
            return;
        }
        if (!dimension.equals(SPACE)) { return; }
        Optional<PlanetGeometry> body = geometry.apply(watch.binding.body(), tick.tick());
        if (body.isEmpty()) { return; }
        var step = PlanetApproach.advance(watch.space, new PlanetApproach.Sample(watch.binding,
                body.orElseThrow().frame(), dimension, frame.orElseThrow().worldAnchor(), true), tick.tick());
        watch.space = step.state();
        for (var event : step.events()) {
            if (event.kind() == PlanetApproach.Kind.CAPTURE) {
                begin(handle.orElseThrow(), Direction.DESCEND, watch.binding);
                return;
            }
        }
    }

    // ------------------------------------------------------------------------------------------------------------
    // ADR-0181: the physical planetary approach
    // ------------------------------------------------------------------------------------------------------------

    /** Supplied by the composition root: the Helm's capability and INTERCEPT control, and the bodies' speed bounds. */
    public void useInterception(Interception interception) {
        this.interception = Objects.requireNonNull(interception, "interception");
    }

    /**
     * A bound body's capture radius in space (ADR-0181): the inscribed sphere of the rotating cube's capture line.
     *
     * @param body the body
     * @return world metres, empty for a body bound to no surface world
     */
    public OptionalDouble captureRadiusOf(CelestialKey body) {
        return bindings.bindings().stream().filter(b -> b.body().equals(body)).findFirst()
                .map(b -> OptionalDouble.of(PlanetIntercept.captureRadius(b))).orElse(OptionalDouble.empty());
    }

    @Override
    public boolean approaching(ShipKey ship) {
        return approaches.containsKey(ship);
    }

    @Override
    public void interceptEngaged(ShipKey ship, long tokenId, boolean engaged) {
        Approach flown = approaches.get(ship);
        if (flown == null) { return; }
        if (engaged) { flown.tokenId = tokenId; }
        interceptLog(flown, engaged ? "INTERCEPT autopilot engaged under lease " + tokenId
                : "the press's lease does not fly her: the interception is flown by hand");
    }

    /**
     * Where a ship's INTERCEPT autopilot flies her this tick: the aim point of the interception last solved for her,
     * with the interception's cruise. Empty while she has no interception in hand; the autopilot then holds.
     *
     * @param ship the flying ship
     * @return the aim
     */
    public Optional<dev.voidcraft.model.helm.InterceptAim> interceptAim(ShipKey ship) {
        Approach flown = approaches.get(ship);
        // Armed she still flies it: the fence takes the stick when it comes, and holding still for up to 100 ticks
        // would brake her off the crossing she armed for.
        if (flown == null || flown.aim.isEmpty()) { return Optional.empty(); }
        return Optional.of(new dev.voidcraft.model.helm.InterceptAim(flown.aim.orElseThrow(),
                PlanetIntercept.INTERCEPT_CRUISE_METRES_PER_SECOND, flown.arriveBy));
    }

    /** The interception a crew member's Helm reads, as last published. */
    public Optional<PlanetTransition.Approach> approachOf(ShipKey ship) {
        Approach flown = approaches.get(ship);
        return flown == null ? Optional.empty() : Optional.of(telemetry(flown));
    }

    private static String point(WorldPoint p) {
        return Math.round(p.x()) + "," + Math.round(p.y()) + "," + Math.round(p.z());
    }

    private PlanetIntercept.Track trackOf(PlanetBinding binding) {
        CelestialKey key = binding.body();
        OptionalDouble known = interception.speedBound(key);
        double bound;
        if (known.isPresent()) {
            bound = known.getAsDouble();
        } else {
            // Without the analytic bound, a generous multiple of the body's speed now: a circular orbit's speed is
            // constant, so only a parent's turning can make the vector sum larger, and never by more than twice.
            bound = geometry.apply(key, now.tick()).map(g -> 2 * g.frame().linearVelocity().length() + 1).orElse(1e4);
        }
        return new PlanetIntercept.Track() {
            @Override public Optional<BodyFrame> at(long tick) {
                return geometry.apply(key, tick).map(PlanetGeometry::frame);
            }
            @Override public double speedBound() { return bound; }
        };
    }

    private PlanetIntercept.Band band() {
        Optional<ServerLevel> space = levelOf(SPACE);
        if (space.isEmpty()) { return new PlanetIntercept.Band(-384 + BAND_MARGIN, 639 - BAND_MARGIN); }
        ServerLevel level = space.orElseThrow();
        return new PlanetIntercept.Band(level.getMinBuildHeight() + BAND_MARGIN,
                level.getMaxBuildHeight() - BAND_MARGIN);
    }

    /** Solves her interception from her pose and velocity now, with her thrusters as the Helm reports them. */
    private PlanetIntercept.Plan solve(ShipKey ship, PlanetBinding binding, WorldPoint at, WorldVector velocity,
            long tick) {
        double acceleration = interception.acceleration(ship).orElse(0);
        return PlanetIntercept.solve(binding, trackOf(binding), at, velocity,
                new PlanetIntercept.Capability(Math.max(0, acceleration),
                        PlanetIntercept.INTERCEPT_CRUISE_METRES_PER_SECOND), band(), tick);
    }

    /** Ticks until her own motion (coasting) carries her over the body's capture line; zero once she is over it. */
    private OptionalLong crossingTicks(PlanetBinding binding, Motion motion, long tick) {
        if (!motion.frame().dimension().equals(SPACE)) { return OptionalLong.empty(); }
        return PlanetIntercept.ticksToCapture(binding, trackOf(binding), motion.frame().worldAnchor(),
                motion.linearVelocity(), tick, ARM_LEAD_TICKS * 4);
    }

    /** As above, for the hull of the crossing in flight, read from the transfer port (fenced or not). */
    private OptionalLong crossingNow(Transfer t, TickStamp tick) {
        var inspection = transfers.inspect(t.id, t.handle, WorkBudget.cachedOnly(), tick);
        if (inspection.motion().isEmpty()) { return OptionalLong.empty(); }
        return crossingTicks(t.binding, inspection.motion().orElseThrow(), tick.tick());
    }

    /**
     * P8: every interception being flown, a bounded number (at most {@link #MAX_APPROACHES}). Each is re-solved every
     * {@link #SOLVE_EVERY_TICKS} from her pose, her velocity and her thrusters now, so the plan follows the body and
     * any damage she takes; her crossing is predicted every tick once it is near, and the transfer is armed only when
     * her own motion will carry her over the capture line within {@link #ARM_LEAD_TICKS}.
     */
    private void tendApproaches(TickStamp tick) {
        if (approaches.isEmpty()) { return; }
        for (Approach flown : new ArrayList<>(approaches.values())) {
            if (!approaches.containsKey(flown.ship)) { continue; }
            if (flown.armed) {
                if (transfer == null || !transfer.ship.equals(flown.ship)) { flown.armed = false; }
                else { continue; }
            }
            tendApproach(flown, tick);
        }
    }

    private void tendApproach(Approach flown, TickStamp tick) {
        ShipKey ship = flown.ship;
        if (hooks.destroyed().test(ship)) {
            endApproach(flown, Phase.REFUSED, Refusal.SHIP_DESTROYED, "she was destroyed during the approach");
            return;
        }
        Optional<String> warping = compatibility.blocking(PlanetCompatibility.WARP, ship);
        if (warping.isPresent()) {
            endApproach(flown, Phase.CANCELLED, Refusal.NONE, warping.orElseThrow());
            return;
        }
        Optional<ShipHandle> handle = ships.directory().resolve(ship).value();
        Optional<dev.voidcraft.model.ship.ShipKinematics> motion = handle.filter(h -> ships.directory().stateOf(ship)
                .value().filter(ShipLifecycleState.ACTIVE::equals).isPresent())
                .flatMap(h -> ships.state().kinematicsOf(h).value());
        if (motion.isEmpty()) {
            if (tick.tick() - flown.seenAt > UNSEEN_GRACE_TICKS) {
                endApproach(flown, Phase.REFUSED, Refusal.SHIP_NOT_ACTIVE, "her hull could not be read");
            }
            return;
        }
        flown.seenAt = tick.tick();
        var k = motion.orElseThrow();
        if (!k.frame().dimension().equals(SPACE)) {
            endApproach(flown, Phase.REFUSED, Refusal.WRONG_DIMENSION, "she left space during the approach");
            return;
        }
        WorldPoint at = k.frame().worldAnchor();
        WorldVector velocity = k.linearVelocityMetresPerSecond();
        boolean due = flown.solvedAt < 0 || tick.tick() - flown.solvedAt >= SOLVE_EVERY_TICKS
                && Math.floorMod(tick.tick() + ship.value(), SOLVE_EVERY_TICKS) == 0;
        if (due) {
            flown.plan = solve(ship, flown.binding, at, velocity, tick.tick());
            flown.solvedAt = tick.tick();
            if (flown.plan.aim().isPresent()) {
                flown.aim = flown.plan.aim();
                flown.arriveBy = OptionalLong.of(flown.plan.interceptTick());
            }
            if (flown.plan.feasible()) { flown.feasibleAt = tick.tick(); }
            LOGGER.info("PLANET-INTERCEPT ship={} body={} verdict={} boundaryM={} closingMps={} relativeMps={} "
                    + "etaS={} accel={} aim={} flying={} at={} speedMps={} bodyAt={}", ship.value(),
                    flown.binding.body().path(), flown.plan.verdict(), Math.round(flown.plan.distanceToBoundary()),
                    Math.round(flown.plan.closing()), Math.round(flown.plan.relativeSpeed()),
                    flown.plan.etaSeconds().isPresent() ? Math.round(flown.plan.etaSeconds().getAsDouble()) : -1,
                    String.format(Locale.ROOT, "%.3f", flown.plan.planningAcceleration()),
                    flown.aim.map(PlanetRuntime::point).orElse("none"), interception.flying(ship), point(at),
                    String.format(Locale.ROOT, "%.1f", velocity.length()),
                    geometry.apply(flown.binding.body(), tick.tick()).map(g -> point(g.frame().centre()))
                            .orElse("none"));
        }
        // The crossing is predicted each tick only once it could be near: inside the distance the body and she can
        // close within the arming lead, with a margin.
        double near = (trackOf(flown.binding).speedBound() + velocity.length()) * ARM_LEAD_TICKS / 20.0 * 1.5;
        flown.crossing = flown.plan.distanceToBoundary() <= near || flown.plan.verdict()
                == PlanetIntercept.Verdict.CAPTURING
                ? crossingTicks(flown.binding, new Motion(k.frame(), velocity, k.angularVelocityRadiansPerSecond()),
                        tick.tick())
                : OptionalLong.empty();
        if (flown.crossing.isPresent() && flown.crossing.getAsLong() <= ARM_LEAD_TICKS) {
            arm(flown, handle.orElseThrow(), tick);
            if (flown.armed) { return; }
        }
        if (!flown.plan.feasible() && flown.crossing.isEmpty()) {
            long without = tick.tick() - flown.feasibleAt;
            if (flown.plan.verdict() == PlanetIntercept.Verdict.NO_THRUST && without > NO_THRUST_GRACE_TICKS) {
                endApproach(flown, Phase.REFUSED, Refusal.INCAPABLE, String.format(Locale.ROOT,
                        "her thrusters give %.3f m/s^2: she cannot fly the interception",
                        flown.plan.planningAcceleration()));
                return;
            }
            if (without > NO_SOLUTION_GRACE_TICKS) {
                endApproach(flown, Phase.REFUSED, Refusal.MISSED, "no interception of " + bodyName(flown.binding)
                        + " she can fly is left (" + flown.plan.verdict() + ")");
                return;
            }
        }
        if (tick.tick() - flown.startedAt > PlanetIntercept.HORIZON_TICKS + NO_SOLUTION_GRACE_TICKS) {
            endApproach(flown, Phase.REFUSED, Refusal.MISSED, "she did not reach the capture line in "
                    + (PlanetIntercept.HORIZON_TICKS + NO_SOLUTION_GRACE_TICKS) / 1200 + " minutes");
            return;
        }
        if (Math.floorMod(tick.tick() + ship.value(), 10) == 0) {
            publish(ship, List.of(), approachProgress(flown, statusLine(flown)));
        }
    }

    /** Begins the crossing's transfer, when the slot is free; she keeps flying it until her hull is fenced. */
    private void arm(Approach flown, ShipHandle handle, TickStamp tick) {
        if (transfer != null || allocationToken != 0 || quarantined || !journal.usable() || haltRequested) { return; }
        if (heldForCrew(flown.ship)) { return; }
        if (!begin(handle, Direction.DESCEND, flown.binding)) { return; }
        Ask ask = new Ask(handle, flown.ask.intent(), flown.ask.body(), flown.ask.target(), flown.ask.requester(),
                flown.ask.key(), tick);
        transfer.ask = Optional.of(ask);
        transfer.number = flown.number;
        transfer.approach = true;
        flown.armed = true;
        interceptLog(flown, "crossing armed: the capture line is " + flown.crossing.getAsLong() + " ticks off");
        publish(flown.ship, List.of(), approachProgress(flown, "crossing the capture line"));
    }

    private void endApproach(Approach flown, Phase phase, Refusal refusal, String detail) {
        approaches.remove(flown.ship);
        interception.release(flown.ship, now);
        interceptLog(flown, "ended " + phase + (refusal == Refusal.NONE ? "" : " " + refusal) + ": " + detail);
        if (refusal != Refusal.NONE) { desk.amend(flown.ask.key(), Answer.refused(refusal, detail)); }
        publish(flown.ship, List.of(), progress(flown.number, flown.ask, phase, refusal, 0, 0, 0, detail));
        if (refusal != Refusal.NONE) { tellCrew(flown.ship, "Orbit entry abandoned: " + detail); }
    }

    private void interceptLog(Approach flown, String line) {
        LOGGER.info("PLANET-INTERCEPT ship={} body={} request={} {}", flown.ship.value(), flown.binding.body().path(),
                flown.number, line);
        note("interception of " + bodyName(flown.binding) + " by ship " + flown.ship.value() + ": " + line);
    }

    private PlanetTransition.Approach telemetry(Approach flown) {
        PlanetIntercept.Plan plan = flown.plan;
        PlanetTransition.ApproachStatus status;
        if (flown.armed || flown.crossing.isPresent() && flown.crossing.getAsLong() <= ARM_LEAD_TICKS) {
            status = PlanetTransition.ApproachStatus.CAPTURE_IMMINENT;
        } else if (!plan.feasible()) {
            status = PlanetTransition.ApproachStatus.NO_SOLUTION;
        } else if (!interception.flying(flown.ship)) {
            status = PlanetTransition.ApproachStatus.MANUAL;
        } else if (holdingForBody(flown)) {
            status = PlanetTransition.ApproachStatus.HOLDING_FOR_BODY;
        } else {
            status = PlanetTransition.ApproachStatus.INTERCEPTING;
        }
        double eta = flown.crossing.isPresent() ? flown.crossing.getAsLong() / 20.0
                : plan.etaSeconds().isPresent() ? plan.etaSeconds().getAsDouble() : -1;
        double distance = Double.isFinite(plan.distanceToBoundary()) ? plan.distanceToBoundary() : 0;
        return new PlanetTransition.Approach(status, distance, plan.closing(), plan.relativeSpeed(), eta,
                plan.planningAcceleration());
    }

    /** She has reached her aim point and waits there for the body to sweep over her. */
    private boolean holdingForBody(Approach flown) {
        Optional<ShipFrame> frame = ships.directory().resolve(flown.ship).value()
                .flatMap(h -> ships.state().frameOf(h).value());
        return frame.isPresent() && flown.aim.isPresent()
                && frame.orElseThrow().worldAnchor().distanceTo(flown.aim.orElseThrow()) < 64;
    }

    private String statusLine(Approach flown) {
        return switch (telemetry(flown).status()) {
            case INTERCEPTING -> "flying to meet " + bodyName(flown.binding);
            case HOLDING_FOR_BODY -> "holding on " + bodyName(flown.binding) + "'s track for it to arrive";
            case MANUAL -> "interception plotted: flying by hand";
            case CAPTURE_IMMINENT -> "capture line ahead";
            case NO_SOLUTION -> "no interception she can fly: " + flown.plan.verdict();
        };
    }

    private PlanetTransition.Progress approachProgress(Approach flown, String detail) {
        String bounded = detail.length() > PlanetTransition.Progress.MAX_DETAIL
                ? detail.substring(0, PlanetTransition.Progress.MAX_DETAIL) : detail;
        return new PlanetTransition.Progress(flown.number, flown.ask.body(), flown.ask.intent(), Phase.APPROACHING,
                Refusal.NONE, 0, 0, 0, PlanetRegion.SPACE, bounded, Optional.of(telemetry(flown)));
    }

    /** Inward (descending) lines are ADR-0163's; outward ones say the hull is climbing. */
    private static String regionLine(PlanetRegion from, PlanetRegion region) {
        boolean climbing = region.ordinal() < from.ordinal();
        if (climbing) {
            return switch (region) {
                case UPPER_ORBIT -> "Climbing into upper orbit";
                case LOW_ORBIT -> "Climbing into low orbit";
                case ATMOSPHERE -> "Climbing through the atmosphere";
                case SURFACE, SPACE -> "Space";
            };
        }
        return switch (region) {
            case UPPER_ORBIT -> "Upper orbit";
            case LOW_ORBIT -> "Low orbit";
            case ATMOSPHERE -> "Entering the atmosphere";
            case SURFACE -> "Surface approach: below 512 m";
            case SPACE -> "Space";
        };
    }

    private boolean begin(ShipHandle handle, Direction direction, PlanetBinding binding) {
        if (transfer != null || allocationToken != 0) { return false; }
        Optional<String> warping = compatibility.blocking(PlanetCompatibility.WARP, handle.ship());
        if (warping.isPresent()) {
            note("planet transfer not admitted for ship " + handle.ship().value() + ": " + warping.orElseThrow());
            return false;
        }
        JournalState current = journal.snapshot();
        JournalState next;
        try {
            next = current.allocate();
        } catch (IllegalStateException refused) {
            note("planet transfer not admitted: " + refused.getMessage());
            return false;
        }
        var submission = journal.submit(next, current.generation());
        if (!submission.accepted()) {
            note("planet transfer allocation refused: " + submission.fault());
            return false;
        }
        allocationToken = submission.token();
        transfer = new Transfer(handle.ship(), binding, direction, handle);
        note("planet transfer " + direction + " admitted for ship " + handle.ship().value());
        return true;
    }

    /** P8 before submission: the hull census within its per-tick cap, then the roster, then the request. */
    private void survey(TickStamp tick) {
        Transfer t = transfer;
        if (heldForCrew(t.ship)) {
            abandon("she is still held at rest for her crew from her last crossing", Refusal.BUSY);
            return;
        }
        if (t.surveyStarted < 0) { t.surveyStarted = tick.tick(); }
        if (tick.tick() - t.surveyStarted > SURVEY_TICKS) {
            abandon("hull census did not finish within " + SURVEY_TICKS + " ticks; refused before admission",
                    Refusal.UNAVAILABLE);
            return;
        }
        ShipTransferPort.Inspection inspection = transfers.inspect(t.id, t.handle, WorkBudget.standard(), tick);
        countCells(inspection.usage().cells(), tick);
        if (inspection.progress() == Progress.PENDING) {
            if (uncountedTooLong(t, tick)) { abandon(UNCOUNTED, Refusal.UNAVAILABLE); }
            return;
        }
        t.uncountedSince = -1;
        if (inspection.progress() == Progress.REFUSED || inspection.motion().isEmpty()
                || inspection.extent().isEmpty()) {
            abandon("hull refused before admission: " + inspection.fault() + " (" + inspection.hullBlocks()
                    + " blocks, " + inspection.occupiedColumns() + " columns; a crossing moves at most "
                    + PlanetTransfer.MAX_HULL_BLOCKS + " blocks in " + PlanetTransfer.MAX_COLUMNS + " columns)",
                    Refusal.HULL_LIMIT);
            return;
        }
        Motion source = inspection.motion().orElseThrow();
        Optional<List<Passenger>> roster = roster(source.frame(), inspection.extent().orElseThrow());
        if (roster.isEmpty()) { return; }
        Optional<PlanetGeometry> body = geometry.apply(t.binding.body(), tick.tick());
        if (body.isEmpty()) {
            abandon("Earth's body frame is unavailable", Refusal.UNKNOWN_BODY);
            return;
        }
        Motion destination;
        SurfaceMotion relative;
        Motion crossingPose = source;
        PlanetGeometry crossingBody = body.orElseThrow();
        if (t.approach) {
            // ADR-0181: the arrival is checked where her own motion carries her over the line; the native move then
            // places her from the pose she actually has at that tick.
            OptionalLong ahead = crossingTicks(t.binding, source, tick.tick());
            Optional<PlanetGeometry> then = ahead.isPresent()
                    ? geometry.apply(t.binding.body(), tick.tick() + ahead.getAsLong()) : Optional.empty();
            if (then.isPresent()) {
                double seconds = ahead.getAsLong() / 20.0;
                ShipFrame f = source.frame();
                crossingPose = new Motion(new ShipFrame(f.dimension(), f.modelAnchor(),
                        f.worldAnchor().plus(source.linearVelocity().scaled(seconds)), f.rotation(), f.scale()),
                        source.linearVelocity(), source.angularVelocity());
                crossingBody = then.orElseThrow();
            }
        }
        try {
            Optional<Destination> found = destinationFor(t, crossingPose, crossingBody,
                    inspection.extent().orElseThrow());
            if (found.isEmpty()) {
                abandon("no clear arrival within " + ArrivalClearance.MAX_CANDIDATES + " candidates: "
                        + lastDiagnostic, Refusal.OBSTRUCTED);
                return;
            }
            destination = found.orElseThrow().motion();
            relative = found.orElseThrow().relative();
        } catch (IllegalArgumentException outside) {
            abandon("no mapped destination: " + outside.getMessage(), t.direction == Direction.DESCEND
                    ? Refusal.OUT_OF_RANGE : Refusal.WRONG_DIMENSION);
            return;
        }
        t.survey = inspection;
        t.extent = inspection.extent().orElseThrow();
        t.passengers = roster.orElseThrow();
        t.request = new Request(t.id, t.handle, inspection.adapterBinding(), t.binding, t.direction, source,
                destination, relative, tick.tick());
        var submitted = coordinator.submit(t.request);
        if (!submitted.accepted()) {
            abandon("coordinator refused the request: " + submitted.fault(), Refusal.UNAVAILABLE);
        }
    }

    /** Before admission: nothing was fenced or moved. The crew is told the refusal by name. */
    /** An orbit entry is flown towards the planet while she is counted, so that may not go on for long. */
    private static boolean uncountedTooLong(Transfer t, TickStamp tick) {
        if (t.uncountedSince < 0) { t.uncountedSince = tick.tick(); }
        return t.approach && tick.tick() - t.uncountedSince >= ENTRY_COUNT_TICKS;
    }

    private void abandon(String why, Refusal refusal) {
        abandon(why, Optional.of(refusal));
    }

    /** As above; a cancel tells the crew itself, so it passes no refusal. */
    private void abandon(String why, Optional<Refusal> refusal) {
        note(why);
        Transfer t = transfer;
        if (t != null && t.id != null) { transfers.release(t.id); }
        releaseTickets(t);
        transfer = null;
        if (t != null) {
            // Review of #41: an automatic release refused at the survey is not asked again every sweep.
            releaseBackoff.put(t.ship, now.tick() + RELEASE_BACKOFF_TICKS);
        }
        if (watch != null && (t == null || watch.ship.equals(t.ship))) { watch = null; }
        // The entry her crossing was armed for goes with it, or it would be armed again on the next tick.
        Approach flown = t != null && t.approach ? approaches.get(t.ship) : null;
        if (flown != null && refusal.isPresent()) {
            endApproach(flown, Phase.REFUSED, refusal.orElseThrow(), why);
            return;
        }
        if (flown != null) {
            approaches.remove(t.ship);
            interception.release(t.ship, now);
            interceptLog(flown, "ended: " + why);
        }
        if (t != null && t.ask.isPresent() && refusal.isPresent()) {
            publish(t.ship, t.passengers, progress(t.number, t.ask.orElseThrow(), Phase.REFUSED,
                    refusal.orElseThrow(), 0, 0, 0, why));
        }
    }

    /** A refusal the coordinator recorded as a fault before the move, by name for the crew. */
    private Refusal refusalOf(Fault fault) {
        if (lastDiagnostic.contains("arrival")) { return Refusal.OBSTRUCTED; }
        if (lastDiagnostic.contains("crew")) { return Refusal.CREW; }
        if (fault == Fault.CAPACITY) { return Refusal.HULL_LIMIT; }
        return Refusal.UNAVAILABLE;
    }

    /** Where a transfer arrives: the pose and the chart pose its request records. */
    private record Destination(Motion motion, SurfaceMotion relative) { }

    /**
     * The arrival for this transfer at this body tick: an orbital insertion for a production descent (D2), the
     * band capture's own projection for a developer approach, or the release pose for an ascent; then walked clear
     * of the destination's build band and of every other hull (D5). Empty when no candidate is clear.
     */
    private Optional<Destination> destinationFor(Transfer t, Motion source, PlanetGeometry body, BlockRegion extent) {
        return destinationFor(t, source, body, extent, false);
    }

    private Optional<Destination> destinationFor(Transfer t, Motion source, PlanetGeometry body, BlockRegion extent,
            boolean bandOnly) {
        SurfaceMotion relative;
        Motion destination;
        if (t.direction == Direction.DESCEND) {
            // ADR-0181: she arrives exactly where and how she crossed: her own position projected through the body's
            // frame at her actual height on the capture line, her attitude, and her own velocity (ADR-0163 D4's
            // ASSISTED_PILOT). No insertion moves her anywhere she did not fly.
            relative = PlanetTransforms.captureAssisted(t.binding, body.frame(), source, false);
            destination = new Motion(PlanetTransforms.surfaceFrame(t.binding, relative), relative.linearVelocity(),
                    relative.angularVelocity());
        } else {
            relative = onSurface(t.binding, source);
            destination = PlanetTransforms.releaseAssisted(t.binding, body.frame(), relative);
        }
        Optional<Double> lift = clearance(destination, extent, t.ship, bandOnly);
        if (lift.isEmpty()) { return Optional.empty(); }
        double dy = lift.orElseThrow();
        if (dy != 0) {
            ShipFrame f = destination.frame();
            destination = new Motion(new ShipFrame(f.dimension(), f.modelAnchor(),
                    f.worldAnchor().plus(new WorldVector(0, dy, 0)), f.rotation(), f.scale()),
                    destination.linearVelocity(), destination.angularVelocity());
            if (t.direction == Direction.DESCEND) {
                relative = new SurfaceMotion(relative.address(), relative.height() + dy, relative.modelAnchor(),
                        relative.rotation(), relative.linearVelocity(), relative.angularVelocity(), relative.policy());
            }
        }
        return Optional.of(new Destination(destination, relative));
    }

    /**
     * The least vertical move that puts the arrival box outside the destination's build band (where every block and
     * every piece of space content stands) and clear of every other hull; never clears or writes a block.
     */
    private Optional<Double> clearance(Motion destination, BlockRegion extent, ShipKey self) {
        return clearance(destination, extent, self, false);
    }

    private Optional<Double> clearance(Motion destination, BlockRegion extent, ShipKey self, boolean bandOnly) {
        DimensionKey dimension = destination.frame().dimension();
        Optional<ServerLevel> level = levelOf(dimension);
        if (level.isEmpty()) {
            lastDiagnostic = "destination dimension " + dimension + " is unavailable";
            return Optional.empty();
        }
        AABB box = worldBox(destination.frame(), extent);
        for (double dy : ArrivalClearance.candidates(box.minY, box.maxY, level.orElseThrow().getMinBuildHeight(),
                level.orElseThrow().getMaxBuildHeight() - 1)) {
            if (bandOnly) { return Optional.of(dy); }
            WorldAabb probe = new WorldAabb(dimension, new WorldPoint(box.minX, box.minY + dy, box.minZ),
                    new WorldPoint(box.maxX, box.maxY + dy, box.maxZ));
            Optional<List<ShipHandle>> found = ships.locator().shipsIntersecting(probe).value();
            if (found.isEmpty()) {
                lastDiagnostic = "the arrival box could not be checked for other hulls";
                return Optional.empty();
            }
            if (found.orElseThrow().stream().allMatch(h -> h.ship().equals(self))) {
                if (dy != 0) { note("arrival walked " + Math.round(dy) + " m clear of the build band or a hull"); }
                return Optional.of(dy);
            }
            lastDiagnostic = "another hull occupies the arrival";
        }
        return Optional.empty();
    }

    /** A surface pose as the chart pose the release transform reads; the chart's axes are the world's. */
    private static SurfaceMotion onSurface(PlanetBinding binding, Motion motion) {
        WorldPoint at = motion.frame().worldAnchor();
        PlanetAddress address = binding.addressAt(motion.frame().dimension(), at).orElseThrow(
                () -> new IllegalArgumentException("ship is outside every mapped face region"));
        return new SurfaceMotion(address, at.y() - PlanetBinding.SURFACE_DATUM_Y, motion.frame().modelAnchor(),
                motion.frame().rotation(), motion.linearVelocity(), motion.angularVelocity(),
                VelocityPolicy.ASSISTED_PILOT);
    }

    /**
     * Every passenger, by UUID and ship-local (model) position (Issue #41, ADR-0170 D4): the players standing in the
     * hull's envelope, every other entity standing there (MOB, ITEM), and every entity standing in her shipyard cells
     * (SHIPYARD: an item frame, an armour stand, a seat). A seated player is stood up first: a command seat's
     * STAND is a lifecycle request nothing refuses, and her seat entity crosses as a SHIPYARD passenger beside her.
     * A non-player entity riding or carrying another, or more than {@link PlanetTransfer#MAX_PLAYERS} players or
     * {@link PlanetTransfer#MAX_PASSENGERS} passengers, refuses the transfer by name before any mutation. Entities
     * that are never saved (a fishing bobber) are left, and the log names them.
     */
    private Optional<List<Passenger>> roster(ShipFrame frame, BlockRegion extent) {
        ServerLevel level = levelOf(frame.dimension()).orElse(null);
        if (level == null) { abandon("source level unavailable", Refusal.UNAVAILABLE); return Optional.empty(); }
        List<Passenger> passengers = new ArrayList<>();
        int players = 0;
        for (Entity entity : aboardWithCrew(level, frame, extent, transfer.ship)) {
            if (entity instanceof ServerPlayer player) {
                if (player.isPassenger()) {
                    note("stood " + player.getGameProfile().getName() + " up from her seat for the crossing");
                    player.stopRiding();
                }
                players++;
                // The owner's 2026-11-22 ascent: her field's word on where they stand, when it holds them. At 500
                // m/s a world position a client's hitch left behind is tens of metres off her deck.
                ModelPoint feet = heldFeet.apply(player, transfer.ship).orElseGet(() -> ShipCrewCarrier.feetOf(
                        frame, new WorldPoint(player.getX(), player.getY(), player.getZ()), player.getEyeHeight()));
                passengers.add(new Passenger(player.getUUID(), PassengerKind.PLAYER, feet, Optional.empty()));
                continue;
            }
            String type = String.valueOf(BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()));
            if (!entity.getType().canSerialize()) {
                note("left " + type + " " + entity.getUUID() + ": it is never saved, so it cannot cross");
                continue;
            }
            if (entity.isPassenger() && !(entity.getVehicle() instanceof ServerPlayer)
                    || entity.getPassengers().stream().anyMatch(rider -> !(rider instanceof ServerPlayer))) {
                abandon("mounted entity " + type + " " + entity.getUUID() + " aboard: dismount it before the crossing",
                        Refusal.CREW);
                return Optional.empty();
            }
            if (inYard(extent, entity)) {
                passengers.add(new Passenger(entity.getUUID(), PassengerKind.SHIPYARD,
                        new ModelPoint(entity.getX(), entity.getY(), entity.getZ()), Optional.of(type)));
            } else {
                passengers.add(new Passenger(entity.getUUID(), entity instanceof net.minecraft.world.entity.item
                        .ItemEntity ? PassengerKind.ITEM : PassengerKind.MOB, frame.toModel(new WorldPoint(
                        entity.getX(), entity.getY(), entity.getZ())), Optional.of(type)));
            }
        }
        for (Arrival absent : arrivals.values()) {
            if (absent.ship().equals(transfer.ship) && server.getPlayerList().getPlayer(absent.player()) == null) {
                players++;
                passengers.add(new Passenger(absent.player(), PassengerKind.PLAYER, absent.local(), Optional.empty()));
            }
        }
        if (players > PlanetTransfer.MAX_PLAYERS || passengers.size() > PlanetTransfer.MAX_PASSENGERS) {
            abandon(players + " players and " + (passengers.size() - players) + " other passengers aboard; a crossing "
                    + "carries at most " + PlanetTransfer.MAX_PLAYERS + " players and " + PlanetTransfer.MAX_PASSENGERS
                    + " in all", Refusal.CREW);
            return Optional.empty();
        }
        passengers.sort(Comparator.comparing(Passenger::id));
        LOGGER.info("PLANET-ROSTER ship={} players={} passengers={} {}", transfer.ship.value(), players,
                passengers.size(), passengers.stream().map(p -> p.kind() + ":" + p.seat().orElse("player") + ":"
                        + p.id()).toList());
        for (ServerPlayer nearby : level.players()) {
            WorldPoint at = new WorldPoint(nearby.getX(), nearby.getY(), nearby.getZ());
            if (at.minus(frame.worldAnchor()).length() > 64) { continue; }
            ModelPoint local = frame.toModel(at);
            LOGGER.info("PLANET-ROSTER-NEAR ship={} player={} world={} local={} extent={}..{} inside={} box={}",
                    transfer.ship.value(), nearby.getGameProfile().getName(), at, local, extent.min(), extent.max(),
                    inside(extent, local), worldBox(frame, extent));
        }
        return Optional.of(List.copyOf(passengers));
    }

    /**
     * Every entity aboard, each once: standing in the world within the hull's envelope, or in her shipyard cells.
     * Valkyrien Skies maps an entity query in shipyard coordinates onto the hull's world box, so both queries can
     * answer the same entity; it is kept by UUID.
     */
    private static List<Entity> aboard(ServerLevel level, ShipFrame frame, BlockRegion extent) {
        Map<UUID, Entity> found = new LinkedHashMap<>();
        // The whole envelope ShipCrewCarrier.inside accepts (a block's margin round her and four above her top),
        // with a block to spare: found live, a player standing high on her top deck was outside a 2-block box.
        AABB world = worldBox(frame, extent, 2, 6);
        AABB yard = new AABB(extent.min().x(), extent.min().y(), extent.min().z(), extent.max().x() + 1,
                extent.max().y() + 1, extent.max().z() + 1);
        for (AABB box : List.of(world, yard)) {
            // Both overloads: seen live, the first missed a living entity floating beside a turning hull that the
            // type-tested one (a different path through the entity sections) returns. Kept by UUID either way.
            List<Entity> candidates = new ArrayList<>(level.getEntities((Entity) null, box, e -> !e.isRemoved()));
            candidates.addAll(level.getEntities(net.minecraft.world.level.entity.EntityTypeTest.forClass(Entity.class),
                    box, e -> !e.isRemoved()));
            for (Entity entity : candidates) {
                ModelPoint local = frame.toModel(new WorldPoint(entity.getX(), entity.getY(), entity.getZ()));
                if (inside(extent, local) || inYard(extent, entity)) { found.putIfAbsent(entity.getUUID(), entity); }
            }
        }
        return List.copyOf(found.values());
    }

    /**
     * {@link #aboard}, and every player in that level whom the ship's own artificial gravity holds: her field is the
     * server's word that they stand on her deck, whatever world position a stalled client last left them at while she
     * flew on (the owner's 2026-11-22 ascent at 500 m/s, which crossed without him).
     */
    private List<Entity> aboardWithCrew(ServerLevel level, ShipFrame frame, BlockRegion extent, ShipKey ship) {
        List<Entity> found = new ArrayList<>(aboard(level, frame, extent));
        java.util.Set<UUID> seen = new java.util.HashSet<>();
        found.forEach(entity -> seen.add(entity.getUUID()));
        for (ServerPlayer player : level.players()) {
            if (!seen.contains(player.getUUID()) && !player.isRemoved()
                    && heldFeet.apply(player, ship).isPresent()) {
                found.add(player);
            }
        }
        return List.copyOf(found);
    }

    /** Whether the entity stands in the hull's own shipyard cells (raw coordinates, not her world pose). */
    private static boolean inYard(BlockRegion extent, Entity entity) {
        return entity.getX() >= extent.min().x() && entity.getX() <= extent.max().x() + 1
                && entity.getY() >= extent.min().y() && entity.getY() <= extent.max().y() + 1
                && entity.getZ() >= extent.min().z() && entity.getZ() <= extent.max().z() + 1;
    }

    private static boolean inside(BlockRegion extent, ModelPoint local) {
        return ShipCrewCarrier.inside(extent, local);
    }

    private static AABB worldBox(ShipFrame frame, BlockRegion extent) {
        return worldBox(frame, extent, 0, 0);
    }

    /** The world box of her extent grown by {@code margin} on every side and {@code above} more on top. */
    private static AABB worldBox(ShipFrame frame, BlockRegion extent, double margin, double above) {
        double minX = Double.MAX_VALUE, minY = Double.MAX_VALUE, minZ = Double.MAX_VALUE;
        double maxX = -Double.MAX_VALUE, maxY = -Double.MAX_VALUE, maxZ = -Double.MAX_VALUE;
        for (int corner = 0; corner < 8; corner++) {
            WorldPoint p = frame.toWorld(new ModelPoint(
                    (corner & 1) == 0 ? extent.min().x() - margin : extent.max().x() + 1 + margin,
                    (corner & 2) == 0 ? extent.min().y() - margin : extent.max().y() + 1 + margin + above,
                    (corner & 4) == 0 ? extent.min().z() - margin : extent.max().z() + 1 + margin));
            minX = Math.min(minX, p.x()); minY = Math.min(minY, p.y()); minZ = Math.min(minZ, p.z());
            maxX = Math.max(maxX, p.x()); maxY = Math.max(maxY, p.y()); maxZ = Math.max(maxZ, p.z());
        }
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    // ------------------------------------------------------------------------------------------------------------
    // PlanetTransferPorts
    // ------------------------------------------------------------------------------------------------------------

    @Override
    public Preparation prepare(Request request, WorkBudget budget, TickStamp tick) {
        Transfer t = transfer;
        if (t == null || t.survey == null || !request.equals(t.request)) {
            return new Preparation(Progress.REFUSED, Optional.empty(), Usage.none(), Fault.CONFLICT);
        }
        if (budget.cells() == 0) {
            return new Preparation(Progress.PENDING, Optional.of(manifest(t, request)), Usage.none(), Fault.NONE);
        }
        // Until she is fenced her blocks may still change: a player builds, snow settles, a conduit glows. An
        // unchanged hull answers from the finished count for nothing; a changed one is counted again.
        ShipTransferPort.Inspection inspection = transfers.inspect(t.id, t.handle, budget, tick);
        int cells = inspection.usage().cells();
        countCells(cells, tick);
        if (inspection.progress() == Progress.REFUSED) {
            lastDiagnostic = "hull refused before the crossing: " + inspection.fault();
            return new Preparation(Progress.REFUSED, Optional.empty(), new Usage(cells, 0, t.tickets.size()),
                    inspection.fault() == Fault.NONE ? Fault.CONFLICT : inspection.fault());
        }
        if (inspection.progress() == Progress.PENDING || inspection.extent().isEmpty()) {
            if (uncountedTooLong(t, tick)) {
                lastDiagnostic = UNCOUNTED;
                return new Preparation(Progress.REFUSED, Optional.empty(), new Usage(cells, 0, t.tickets.size()),
                        Fault.CONFLICT);
            }
            return new Preparation(Progress.PENDING, Optional.empty(), new Usage(cells, 0, t.tickets.size()),
                    Fault.NONE);
        }
        t.uncountedSince = -1;
        t.survey = inspection;
        t.extent = inspection.extent().orElseThrow();
        Fault clear = destinationClear(request, request.destination());
        if (clear != Fault.NONE) {
            return new Preparation(Progress.REFUSED, Optional.empty(), Usage.none(), clear);
        }
        int newChunks = ticketCensusChunks(t, budget);
        if (newChunks < 0) {
            return new Preparation(Progress.REFUSED, Optional.empty(), Usage.none(), Fault.CAPACITY);
        }
        boolean loaded = censusChunksHeld(t);
        if (loaded && t.approach) {
            // ADR-0181: the hull is not fenced (her systems detached) until the line is a moment away.
            OptionalLong ahead = crossingNow(t, tick);
            if (ahead.isEmpty()) {
                if (++t.lostTicks > LOST_TICKS) {
                    t.rearm = true;
                    lastDiagnostic = "she is no longer on course to cross the capture line";
                    return new Preparation(Progress.REFUSED, Optional.empty(), Usage.none(), Fault.CONFLICT);
                }
                loaded = false;
            } else {
                t.lostTicks = 0;
                loaded = ahead.getAsLong() <= FENCE_LEAD_TICKS;
            }
        }
        return new Preparation(loaded ? Progress.READY : Progress.PENDING, Optional.of(manifest(t, request)),
                new Usage(cells, newChunks, t.tickets.size()), Fault.NONE);
    }

    private Manifest manifest(Transfer t, Request request) {
        return new Manifest(request, journal.fingerprint(request), request.expected(), t.survey.hullBlocks(),
                t.survey.occupiedColumns(), t.survey.hullFingerprint(), t.passengers, List.of());
    }

    /** Every chunk the count needs is held; a hull that shrank since leaves more held than it needs. */
    private boolean censusChunksHeld(Transfer t) { return t.tickets.containsAll(censusChunks(t)); }

    /**
     * Never clears a landing site (ADR-0170 D5): the destination must still have a clear arrival, walked out of the
     * build band and away from other hulls, or the transfer is refused before any mutation.
     */
    private Fault destinationClear(Request request, Motion destination) {
        if (levelOf(destination.frame().dimension()).isEmpty()) {
            lastDiagnostic = "destination dimension " + destination.frame().dimension() + " is unavailable";
            return Fault.UNKNOWN;
        }
        if (clearance(destination, transfer.extent, transfer.ship).isEmpty()) {
            lastDiagnostic = "no clear arrival: " + lastDiagnostic;
            return Fault.CONFLICT;
        }
        return Fault.NONE;
    }

    private List<ChunkTicket> censusChunks(Transfer t) {
        List<ChunkTicket> wanted = new ArrayList<>();
        // Issue #41: the world chunks under the hull at the source, where a non-player passenger stands until it is
        // placed, held loaded so placement finds it rather than mistaking an unloaded chunk for a lost passenger.
        levelOf(t.request.source().frame().dimension()).ifPresent(level -> {
            AABB box = worldBox(t.request.source().frame(), t.extent).inflate(2);
            for (int cx = ((int) Math.floor(box.minX)) >> 4; cx <= ((int) Math.floor(box.maxX)) >> 4; cx++) {
                for (int cz = ((int) Math.floor(box.minZ)) >> 4; cz <= ((int) Math.floor(box.maxZ)) >> 4; cz++) {
                    ChunkTicket ticket = new ChunkTicket(level, new ChunkPos(cx, cz));
                    if (!wanted.contains(ticket)) { wanted.add(ticket); }
                }
            }
        });
        for (DimensionKey dimension : List.of(t.request.source().frame().dimension(),
                t.request.destination().frame().dimension())) {
            ServerLevel level = levelOf(dimension).orElse(null);
            if (level == null) { continue; }
            for (int cx = t.extent.min().x() >> 4; cx <= t.extent.max().x() >> 4; cx++) {
                for (int cz = t.extent.min().z() >> 4; cz <= t.extent.max().z() >> 4; cz++) {
                    wanted.add(new ChunkTicket(level, new ChunkPos(cx, cz)));
                }
            }
        }
        return wanted;
    }

    /** At most one new transfer-owned chunk ticket a tick, and never more than 64 in all. */
    private int ticketCensusChunks(Transfer t, WorkBudget budget) {
        List<ChunkTicket> wanted = censusChunks(t);
        if (wanted.size() > Math.min(MAX_TICKETS, budget.totalTickets())) { return -1; }
        for (ChunkTicket ticket : wanted) {
            if (t.tickets.contains(ticket)) { continue; }
            if (budget.newChunks() == 0) { return 0; }
            ticket.level().getChunkSource().addRegionTicket(TICKET, ticket.pos(), 0, ticket.pos());
            t.tickets.add(ticket);
            return 1;
        }
        return 0;
    }

    private void releaseTickets(Transfer t) {
        if (t == null) { return; }
        for (ChunkTicket ticket : t.recoveryTickets) {
            ticket.level().getChunkSource().removeRegionTicket(TICKET, ticket.pos(), 1, ticket.pos());
        }
        t.recoveryTickets.clear();
        for (ChunkTicket ticket : t.tickets) {
            ticket.level().getChunkSource().removeRegionTicket(TICKET, ticket.pos(), 0, ticket.pos());
        }
        t.tickets.clear();
    }

    @Override
    public Fence fence(Manifest manifest, boolean recovery, TickStamp tick) {
        Transfer t = transfer;
        if (recovery) {
            Optional<ShipHandle> live = transfers.handleOf(manifest.fenced().ship());
            if (live.isEmpty()) {
                // Not discovered yet after boot; it cannot activate while holds() keeps it from promotion.
                return new Fence(manifest.request().id(), Progress.PENDING, manifest.fenced(), Fault.NONE);
            }
            t.handle = live.orElseThrow();
        }
        var fence = transfers.fence(manifest.request().id(), t.handle, manifest.fenced().epoch(), recovery, tick);
        if (fence.progress() == Progress.READY) { t.handle = fence.handle(); }
        return fence;
    }

    @Override
    public Preparation checkpoint(Manifest manifest, WorkBudget budget, TickStamp tick) {
        Transfer t = transfer;
        long generation = manifest.fenced().epoch().value();
        Optional<ServerLevel> source = levelOf(manifest.request().source().frame().dimension());
        if (source.isEmpty()) {
            return new Preparation(Progress.REFUSED, Optional.empty(), Usage.none(), Fault.UNKNOWN);
        }
        List<Checkpoint> checkpoints = new ArrayList<>();
        checkpoints.add(digestCheckpoint("components", generation, manifest.fenced().ship(), componentDigest(t.ship)));
        checkpoints.add(digestCheckpoint("power", generation, manifest.fenced().ship(), powerDigest(t.ship)));
        Optional<String> cargo = cargoDigest(source.orElseThrow(), t.extent);
        if (cargo.isEmpty()) {
            return new Preparation(Progress.PENDING, Optional.empty(), Usage.none(), Fault.NONE);
        }
        checkpoints.add(digestCheckpoint("cargo", generation, manifest.fenced().ship(), cargo.orElseThrow()));
        Manifest updated = new Manifest(manifest.request(), manifest.requestFingerprint(), manifest.fenced(),
                manifest.hullBlocks(), manifest.occupiedColumns(), manifest.hullFingerprint(), manifest.passengers(),
                checkpoints);
        return new Preparation(Progress.READY, Optional.of(updated), Usage.none(), Fault.NONE);
    }

    private static Checkpoint digestCheckpoint(String participant, long generation, ShipKey ship, String digest) {
        return new Checkpoint(participant, generation, participant + "/" + ship.value(),
                new Bytes(digest.getBytes(StandardCharsets.US_ASCII)));
    }

    @Override
    public Completion ready(Manifest manifest, ShipHandle handle, WorkBudget budget, TickStamp tick) {
        Id id = manifest.request().id();
        Fault clear = destinationClear(manifest.request(), manifest.request().destination());
        if (clear != Fault.NONE) { return new Completion(id, handle, Progress.REFUSED, Usage.none(), clear); }
        for (Passenger passenger : manifest.passengers()) {
            if (passenger.kind() != PassengerKind.PLAYER) { continue; } // Entities are found by UUID at placement.
            ServerPlayer player = server.getPlayerList().getPlayer(passenger.id());
            if (player == null && arrivals.containsKey(passenger.id())) { continue; } // Offline crew: placed on join.
            if (player == null || player.isPassenger() || !levelKey(player.level()).equals(
                    manifest.request().source().frame().dimension())) {
                lastDiagnostic = "a rostered crew member left, sat down or changed dimension before the move";
                return new Completion(id, handle, Progress.REFUSED, Usage.none(), Fault.CONFLICT);
            }
        }
        boolean loaded = censusChunksHeld(transfer);
        if (loaded && transfer.approach) {
            // ADR-0181: the native move is made only once her own motion has carried her across the capture line.
            OptionalLong ahead = crossingNow(transfer, tick);
            if (ahead.isEmpty() || ahead.getAsLong() > READY_WAIT_TICKS) {
                transfer.rearm = true;
                lastDiagnostic = ahead.isEmpty() ? "she coasted clear of the capture line"
                        : "the capture line is " + ahead.getAsLong() + " ticks off";
                return new Completion(id, handle, Progress.REFUSED, Usage.none(), Fault.CONFLICT);
            }
            loaded = ahead.getAsLong() == 0;
        }
        return new Completion(id, handle, loaded ? Progress.READY : Progress.PENDING, Usage.none(), Fault.NONE);
    }

    @Override
    public Invocation invocation(Manifest manifest, ShipHandle handle, TickStamp tick) {
        Transfer t = transfer;
        var inspection = transfers.inspect(manifest.request().id(), handle, WorkBudget.cachedOnly(), tick);
        Motion source = inspection.motion().orElseThrow(() -> new IllegalStateException("fenced hull has no pose"));
        Motion recorded = PlanetTransforms.anchoredAt(manifest.request().destination(), source.frame().modelAnchor());
        Optional<PlanetGeometry> sampled = geometry.apply(t.binding.body(), tick.tick());
        if (sampled.isEmpty()) {
            // Review of #41: nothing here may throw after durable intent (the coordinator would quarantine). With no
            // body frame this tick, the arrival the request recorded is used, walked out of the build band again.
            LOGGER.warn("PLANET transfer {}: no body frame at the native move; arriving at the recorded destination",
                    manifest.request().id().sequence());
            return new Invocation(manifest, handle, source, recorded, tick.tick());
        }
        PlanetGeometry body = sampled.orElseThrow();
        // The arrival is walked again at the move's own tick: the body has moved since the request was sampled.
        // Ready checked it a tick or two ago; a hull that has flown into the box since is not a reason to quarantine
        // an intent already durable, so the band walk alone decides then, and the log says so.
        Motion destination;
        t.atMove = true;
        try {
            destination = destinationFor(t, source, body, t.extent, false).or(() -> {
            LOGGER.warn("PLANET transfer {}: the arrival is no longer clear of other hulls ({}); arriving outside "
                    + "the build band regardless", manifest.request().id().sequence(), lastDiagnostic);
            return destinationFor(t, source, body, t.extent, true);
            }).map(Destination::motion).orElse(recorded);
        } catch (RuntimeException unplaceable) {
            LOGGER.warn("PLANET transfer {}: the arrival could not be worked out at the native move ({}); arriving "
                    + "at the recorded destination", manifest.request().id().sequence(), unplaceable.getMessage());
            destination = recorded;
        } finally {
            t.atMove = false;
        }
        return new Invocation(manifest, handle, source, destination, tick.tick());
    }

    @Override
    public Invoked moveOnce(Invocation invocation) {
        Transfer t = transfer;
        t.invokedAt = invocation.bodyTick();
        metrics.lastAdmitToInvokeTicks = invocation.bodyTick() - invocation.manifest().request().bodyTick();
        LOGGER.info("PLANET-MOTION transfer={} invoke source={} destination={}", invocation.manifest().request().id()
                .sequence(), invocation.source(), invocation.destination());
        long started = System.nanoTime();
        Invoked invoked;
        try {
            invoked = transfers.moveOnce(invocation, new TickStamp(invocation.bodyTick()));
        } finally {
            metrics.lastNativeNanos = System.nanoTime() - started;
            t.invokedNanos = metrics.lastNativeNanos;
        }
        // In the move's own tick, destination first. Seen under a real SIGKILL: the cleared source shipyard reached
        // disk before a later save, and the hull was on disk in neither world. Saving now leaves her at the
        // destination or in both (which recovery quarantines), never in neither; observation still proves which.
        if (invoked.fault() == Fault.NONE) { scopedSave(invocation.manifest()); }
        return invoked;
    }

    @Override
    public OwnershipEvidence observe(Manifest manifest, ShipHandle handle, WorkBudget budget, TickStamp tick) {
        Transfer t = transfer;
        Id id = manifest.request().id();
        var inspection = transfers.inspect(id, handle, WorkBudget.cachedOnly(), tick);
        if (t.extent == null) {
            t.extent = inspection.extent().orElse(null);
        }
        DimensionKey from = manifest.request().source().frame().dimension();
        DimensionKey to = manifest.request().destination().frame().dimension();
        Optional<ServerLevel> sourceLevel = levelOf(from);
        Optional<ServerLevel> destinationLevel = levelOf(to);
        if (inspection.motion().isEmpty() || t.extent == null || sourceLevel.isEmpty() || destinationLevel.isEmpty()) {
            return incomplete(manifest, handle, tick, Usage.none());
        }
        if (t.tickets.isEmpty()) {
            // After a restart nothing holds the census chunks yet: this request's own tickets, one a tick.
            int added = ticketCensusChunks(t, WorkBudget.standard());
            return incomplete(manifest, handle, tick, new Usage(0, Math.max(0, added), t.tickets.size()));
        }
        int newChunks = 0;
        if (!censusChunksHeld(t)) {
            newChunks = Math.max(0, ticketCensusChunks(t, WorkBudget.standard()));
        }
        if (t.source == null) { t.source = new PlanetCensus(sourceLevel.orElseThrow(), t.extent); }
        if (t.destination == null) { t.destination = new PlanetCensus(destinationLevel.orElseThrow(), t.extent); }
        int cells = 0;
        int allowance = Math.min(budget.cells(), WorkBudget.MAX_CELLS);
        cells += t.source.advance(allowance);
        cells += t.destination.advance(allowance - cells);
        countCells(cells, tick);
        Usage usage = new Usage(cells, newChunks, t.tickets.size());
        if (!t.source.complete() || !t.destination.complete()) {
            return incomplete(manifest, handle, tick, usage);
        }
        DimensionKey engineDimension = inspection.motion().orElseThrow().frame().dimension();
        Ownership engine = engineDimension.equals(from) ? Ownership.SOURCE
                : engineDimension.equals(to) ? Ownership.DESTINATION : Ownership.UNKNOWN;
        boolean atSource = t.source.blocks() > 0;
        boolean atDestination = t.destination.blocks() > 0;
        Ownership storage;
        ServerLevel holder;
        if (atSource && atDestination) {
            storage = Ownership.BOTH; holder = null;
        } else if (!atSource && !atDestination) {
            storage = Ownership.ABSENT; holder = null;
        } else {
            holder = atSource ? sourceLevel.orElseThrow() : destinationLevel.orElseThrow();
            PlanetCensus census = atSource ? t.source : t.destination;
            storage = census.fingerprint().equals(manifest.hullFingerprint())
                    ? (atSource ? Ownership.SOURCE : Ownership.DESTINATION) : Ownership.PARTIAL;
        }
        Map<String, Long> generations = new HashMap<>();
        // Before CHECKPOINTING there is no cargo checkpoint: the move was never armed, so nothing can have moved.
        boolean cargoVerified = manifest.checkpoints().stream().noneMatch(c -> c.participant().equals("cargo"));
        for (Checkpoint checkpoint : manifest.checkpoints()) {
            String expected = new String(checkpoint.payload().copy(), StandardCharsets.US_ASCII);
            Optional<String> actual = switch (checkpoint.participant()) {
                case "components" -> Optional.of(componentDigest(t.ship));
                case "power" -> Optional.of(powerDigest(t.ship));
                case "cargo" -> holder == null ? Optional.empty() : cargoDigest(holder, t.extent);
                default -> Optional.empty();
            };
            if (actual.filter(expected::equals).isPresent()) {
                generations.put(checkpoint.participant(), checkpoint.generation());
                if (checkpoint.participant().equals("cargo")) { cargoVerified = true; }
            } else {
                lastDiagnostic = "checkpoint " + checkpoint.participant() + " does not match after the move"
                        + (checkpoint.participant().equals("cargo")
                                ? " (" + lastCargoLines + " filled slots read)" : "");
            }
        }
        boolean rosterVerified = rosterAccountedFor(manifest);
        boolean settled = generations.size() == manifest.checkpoints().size();
        if (!settled && (storage == Ownership.SOURCE || storage == Ownership.DESTINATION)
                && t.digestWaits++ < DIGEST_SETTLE_OBSERVATIONS) {
            // Bounded: the coordinator's stage deadline still applies, and a mismatch that persists is quarantined.
            t.source = null;
            t.destination = null;
            return incomplete(manifest, handle, tick, usage);
        }
        LOGGER.info("PLANET-EVIDENCE transfer={} engine={} storage={} sourceBlocks={} destinationBlocks={} "
                + "generations={} cargo={} roster={} observed={}", id.sequence(), engine, storage, t.source.blocks(),
                t.destination.blocks(), generations, cargoVerified, rosterVerified, inspection.motion().orElseThrow());
        // Clear the censuses so a later observation reads the world afresh rather than trusting this one.
        t.source = null;
        t.destination = null;
        return new OwnershipEvidence(id, handle, manifest.request().adapterBinding(), engine, storage, tick.tick(),
                generations, cargoVerified, rosterVerified, true, usage);
    }

    private OwnershipEvidence incomplete(Manifest manifest, ShipHandle handle, TickStamp tick, Usage usage) {
        return new OwnershipEvidence(manifest.request().id(), handle, manifest.request().adapterBinding(),
                Ownership.UNKNOWN, Ownership.UNKNOWN, tick.tick(), Map.of(), false, false, false, usage);
    }

    /**
     * Every rostered player is accounted for: online once in the source or destination world, or offline (one saved
     * entity, owed a placement by placeCrew). It proves no player entity was lost or copied; placement comes after.
     */
    private boolean rosterAccountedFor(Manifest manifest) {
        DimensionKey from = manifest.request().source().frame().dimension();
        DimensionKey to = manifest.request().destination().frame().dimension();
        for (Passenger passenger : manifest.passengers()) {
            if (passenger.kind() != PassengerKind.PLAYER) { continue; }
            ServerPlayer player = server.getPlayerList().getPlayer(passenger.id());
            if (player == null) { continue; } // Offline: one saved entity; placeCrew owes her a placement aboard.
            DimensionKey at = levelKey(player.level());
            if (player.isRemoved() || !at.equals(from) && !at.equals(to)) { return false; }
        }
        return true;
    }

    @Override
    public Completion placeCrew(Manifest manifest, ShipHandle handle, Ownership owner, WorkBudget budget,
            TickStamp tick) {
        Id id = manifest.request().id();
        if (owner != Ownership.DESTINATION) {
            return new Completion(id, handle, Progress.READY, Usage.none(), Fault.NONE);
        }
        var inspection = transfers.inspect(id, handle, WorkBudget.cachedOnly(), tick);
        if (inspection.motion().isEmpty()) {
            return new Completion(id, handle, Progress.PENDING, Usage.none(), Fault.NONE);
        }
        ShipFrame frame = inspection.motion().orElseThrow().frame();
        holdForCrew(manifest, frame, tick);
        boolean wroteArrival = false;
        for (Passenger passenger : manifest.passengers()) {
            if (passenger.kind() != PassengerKind.PLAYER) { continue; }
            ServerPlayer player = server.getPlayerList().getPlayer(passenger.id());
            if (player == null) {
                // Offline: placed aboard when she next joins (onJoin), never duplicated by a second entity.
                Arrival owed = new Arrival(passenger.id(), manifest.fenced().ship(), passenger.localPosition(),
                        manifest.request().source().frame().dimension(), true);
                if (!owed.equals(arrivals.put(passenger.id(), owed))) { wroteArrival = true; }
                continue;
            }
            if (levelKey(player.level()).equals(frame.dimension())) { continue; } // Already placed (idempotent).
            place(player, frame, passenger.localPosition());
        }
        if (wroteArrival) { saveArrivals(); }
        // Players first (above): a passenger entity still being waited for never keeps the crew off her deck.
        if (!placeEntities(manifest, frame)) {
            return new Completion(id, handle, Progress.PENDING, Usage.none(), Fault.NONE);
        }
        return new Completion(id, handle, Progress.READY, Usage.none(), Fault.NONE);
    }

    /**
     * Places every non-player passenger aboard the arrived hull, each exactly once, by UUID (ADR-0170 D4). One found
     * only in the source world is moved (Minecraft's own cross-dimension teleport, which keeps the UUID and removes
     * the old entity); one found in the destination is already placed; one found in both (a world killed between the
     * two levels' saves) keeps the destination's and the source copy is discarded. One found in neither is waited
     * for, bounded, while its chunk loads, then reported and left: it died or was removed before the move.
     *
     * @return false while a passenger is still being waited for
     */
    private boolean placeEntities(Manifest manifest, ShipFrame frame) {
        Transfer t = transfer;
        Optional<ServerLevel> from = levelOf(manifest.request().source().frame().dimension());
        Optional<ServerLevel> to = levelOf(frame.dimension());
        if (from.isEmpty() || to.isEmpty()) { return false; }
        boolean missing = false;
        List<Passenger> unfound = new ArrayList<>();
        for (Passenger passenger : manifest.passengers()) {
            if (passenger.kind() == PassengerKind.PLAYER) { continue; }
            Entity atDestination = to.orElseThrow().getEntity(passenger.id());
            Entity atSource = from.orElseThrow().getEntity(passenger.id());
            if (atDestination != null && atSource != null) {
                note("passenger " + passenger.id() + " was in both worlds; kept the destination's");
                atSource.discard();
                t.entitiesMoved = true;
                continue;
            }
            if (atDestination != null) { continue; }
            if (atSource == null) {
                missing = true;
                unfound.add(passenger);
                continue;
            }
            ModelPoint local = passenger.localPosition();
            WorldPoint at = passenger.kind() == PassengerKind.SHIPYARD
                    ? new WorldPoint(local.x(), local.y(), local.z()) : frame.toWorld(local);
            atSource.setDeltaMovement(0, 0, 0);
            atSource.teleportTo(to.orElseThrow(), at.x(), at.y(), at.z(), java.util.Set.of(), atSource.getYRot(),
                    atSource.getXRot());
            // Proved by the old entity's removal for the dimension change, which teleportTo does only once the copy
            // with her UUID is added. Not by its boolean (seen live: false for a move that happened), and not by a
            // lookup in the destination, which cannot see an entity added to a chunk that has not loaded yet.
            boolean moved = atSource.isRemoved()
                    && atSource.getRemovalReason() == Entity.RemovalReason.CHANGED_DIMENSION;
            if (!moved) {
                note("passenger " + passenger.id() + " could not be moved; it stays in " + manifest.request().source()
                        .frame().dimension());
                continue;
            }
            t.entitiesMoved = true;
            LOGGER.info("PLANET-PASSENGER transfer={} {} {} {} -> {} at {}", manifest.request().id().sequence(),
                    passenger.kind(), passenger.seat().orElse("?"), passenger.id(), frame.dimension(), at);
        }
        if (missing && t.entityWaits++ < ENTITY_WAITS) { return false; }
        for (Passenger passenger : unfound) {
            note("passenger " + passenger.seat().orElse("entity") + " " + passenger.id()
                    + " was in neither world at placement; it did not survive to the move");
        }
        return true;
    }

    private static final int ENTITY_WAITS = 40;

    private void place(ServerPlayer player, ShipFrame frame, ModelPoint local) {
        crew.place(player, levelOf(frame.dimension()).orElseThrow(), frame, local);
    }

    /**
     * Before the players aboard an arrived hull are placed: when any of them is online and about to change dimension,
     * she is held still for them (ADR-0170 Amendment 1), once, and the hold is written down so that a crash while she
     * is held never leaves her held.
     */
    private void holdForCrew(Manifest manifest, ShipFrame frame, TickStamp tick) {
        ShipKey ship = manifest.fenced().ship();
        // A held hull is refused a new crossing (survey), so a hold here is this transfer's own, already taken.
        if (crewHolds.containsKey(ship)) { return; }
        Map<UUID, ModelPoint> moving = new LinkedHashMap<>();
        for (Passenger passenger : manifest.passengers()) {
            if (passenger.kind() != PassengerKind.PLAYER) { continue; }
            ServerPlayer player = server.getPlayerList().getPlayer(passenger.id());
            if (player != null && !levelKey(player.level()).equals(frame.dimension())) {
                moving.put(passenger.id(), passenger.localPosition());
            }
        }
        if (moving.isEmpty()) { return; }
        // Written down before it takes effect: a crash between the two leaves a record of a hold never taken, which
        // the next boot lets go harmlessly, never a hull held with no record.
        CrewHold hold = new CrewHold(ship, moving, tick.tick());
        crewHolds.put(ship, hold);
        saveCrewHold();
        if (!ships.holdForCrew(ship, true)) {
            crewHolds.remove(ship);
            saveCrewHold();
            return;
        }
        note("held ship " + ship.value() + " still while " + moving.size() + " crew change dimension");
    }

    /** Whether a hull is held for her crew now: she is refused a new crossing until she is let go. */
    private boolean heldForCrew(ShipKey ship) {
        return crewHolds.containsKey(ship);
    }

    /**
     * P8: once a hold is in force her crew are put back on her deck at her held pose; she is let go
     * {@link #CREW_HOLD_SETTLE_TICKS} after her field holds every one of them who is still online, or after
     * {@link #CREW_HOLD_MAX_TICKS} at the most.
     */
    private void tendCrewHold(TickStamp tick) {
        if (!staleHolds.isEmpty()) {
            // Never one a hold of this run has taken since: letting that go would end its hold and lose its velocity.
            staleHolds.removeIf(ship -> {
                if (crewHolds.containsKey(ship)) { return true; }
                boolean released = ships.holdForCrew(ship, false);
                if (released) { note("let go ship " + ship.value() + ", held when the last run stopped"); }
                return released;
            });
            if (staleHolds.isEmpty()) { saveCrewHold(); }
        }
        if (crewHolds.isEmpty()) { return; }
        boolean changed = false;
        for (var entries = crewHolds.values().iterator(); entries.hasNext(); ) {
            CrewHold hold = entries.next();
            if (tendCrewHold(hold, tick)) {
                entries.remove();
                changed = true;
            }
        }
        if (changed) { saveCrewHold(); }
    }

    /** One hold's tick; true when she was let go (or could not be, and is now a stale hold). */
    private boolean tendCrewHold(CrewHold hold, TickStamp tick) {
        Optional<ShipFrame> frame = ships.directory().resolve(hold.ship).value()
                .flatMap(handle -> ships.state().frameOf(handle).value());
        boolean waiting = false;
        for (Map.Entry<UUID, ModelPoint> member : hold.crew.entrySet()) {
            ServerPlayer player = server.getPlayerList().getPlayer(member.getKey());
            if (player == null) { continue; } // Gone: nobody to wait for; she is owed a placement on rejoin.
            if (!hold.replaced && frame.isPresent() && levelKey(player.level()).equals(frame.get().dimension())) {
                // Her pose when she was placed was the last one before the engine stopped integrating her. Her
                // field is told the feet it put them at, as a turbolift arrival tells it, and takes them there.
                place(player, frame.get(), member.getValue());
                crewPlaced.placed(player, hold.ship, member.getValue());
            }
            boolean here = frame.map(f -> levelKey(player.level()).equals(f.dimension())).orElse(false);
            // Carried: held by her field, or, under real gravity, standing on her (Valkyrien Skies drags whoever
            // stands on a deck). Weightless, only the field carries anyone; a player beside the deck is left.
            boolean carried = carriedBy.test(player, hold.ship) || here && player.onGround()
                    && dev.voidcraft.model.helm.DimensionGravity.metresPerSecondSquared(frame.get().dimension()) > 0;
            if (player.isChangingDimension() || !here || !carried) {
                waiting = true;
            }
            if ((tick.tick() - hold.since) % 20 == 0) {
                LOGGER.info("PLANET-CREW-WAIT ship={} player={} changingDimension={} here={} held={} onGround={}"
                        + " field={}", hold.ship.value(), player.getGameProfile().getName(),
                        player.isChangingDimension(), here, carriedBy.test(player, hold.ship), player.onGround(),
                        fieldSays.apply(player));
            }
        }
        if (frame.isPresent()) { hold.replaced = true; }
        // A crew member who drops out of her field again starts the settling over.
        hold.back = waiting ? -1 : hold.back < 0 ? tick.tick() : hold.back;
        long held = tick.tick() - hold.since;
        boolean settled = hold.back >= 0 && tick.tick() - hold.back >= CREW_HOLD_SETTLE_TICKS;
        if (!settled && held < CREW_HOLD_MAX_TICKS) { return false; }
        boolean released = ships.holdForCrew(hold.ship, false);
        if (released) {
            // Issue #664 (B6): an arrived hull let go in her new world settles as recovery, not as a crash.
            dev.voidcraft.bootstrap.collision.SoftContactGrants.recovery(hold.ship,
                    dev.voidcraft.model.collision.ContactAuthorization.Cause.DIMENSION_CHANGED);
        }
        LOGGER.info("PLANET-CREW-HOLD ship={} heldTicks={} crew={} settled={} released={}", hold.ship.value(), held,
                hold.crew.size(), settled, released);
        note((settled ? "her crew is held aboard; " : "her crew took too long; ") + "let go ship "
                + hold.ship.value() + " after " + held + " ticks");
        if (!released) { staleHolds.add(hold.ship); }
        return true;
    }

    /**
     * How an arrived hull's hold knows a crew member is carried by her (ADR-0170 Amendment 1).
     *
     * @param carried whether a player is held by a ship's artificial gravity
     */
    public void useCrewCarriage(java.util.function.BiPredicate<ServerPlayer, ShipKey> carried,
            java.util.function.Function<ServerPlayer, String> says, CrewPlaced placed) {
        this.carriedBy = Objects.requireNonNull(carried, "carried");
        this.fieldSays = Objects.requireNonNull(says, "says");
        this.crewPlaced = Objects.requireNonNull(placed, "placed");
    }

    /** @param returned keeps a player placed aboard as they log in with a ship that flies on (ADR-0079 Amendment 6) */
    public void useCrewReturn(CrewPlaced returned) {
        this.crewReturned = Objects.requireNonNull(returned, "returned");
    }

    /**
     * Where a ship's artificial gravity holds a player's feet (the gravity hook's last accepted feet), so the crew
     * she carries is rostered from her field rather than from one tick's world position.
     *
     * @param feet a player and ship to her field's feet for them, empty when her field does not hold them
     */
    public void useHeldFeet(java.util.function.BiFunction<ServerPlayer, ShipKey, Optional<ModelPoint>> feet) {
        this.heldFeet = Objects.requireNonNull(feet, "feet");
    }

    /** {@code crew-hold.properties}: every ship held for her crew and not yet let go, one key a line. */
    private void saveCrewHold() {
        java.util.Set<ShipKey> held = new java.util.LinkedHashSet<>(staleHolds);
        held.addAll(crewHolds.keySet());
        Path file = directory.resolve("crew-hold.properties");
        Path temporary = directory.resolve("crew-hold.properties.tmp");
        try {
            if (held.isEmpty()) { Files.deleteIfExists(file); return; }
            StringBuilder text = new StringBuilder();
            held.forEach(ship -> text.append("ship.").append(ship.value()).append("=held\n"));
            try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.CREATE,
                    StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                channel.write(ByteBuffer.wrap(text.toString().getBytes(StandardCharsets.ISO_8859_1)));
                channel.force(true);
            }
            FileReplace.atomically(temporary, file);
        } catch (IOException failed) {
            throw new UncheckedIOException("cannot write " + file, failed);
        }
    }

    private void loadCrewHold() {
        Path file = directory.resolve("crew-hold.properties");
        if (!Files.exists(file)) { return; }
        Properties properties = new Properties();
        try (var input = Files.newInputStream(file)) {
            properties.load(input);
        } catch (IOException failed) {
            throw new UncheckedIOException("cannot read " + file, failed);
        }
        for (String name : properties.stringPropertyNames()) {
            if (name.startsWith("ship.")) {
                try {
                    staleHolds.add(new ShipKey(Long.parseLong(name.substring("ship.".length()))));
                } catch (NumberFormatException ignored) {
                    // Not one this runtime wrote; nothing to let go.
                }
            }
        }
    }

    /** A placed player's drag state is forgotten for a few more ticks, until the hull's teleport is behind her. */
    private void settle() {
        crew.settle(server);
    }

    /**
     * Saves the players and the two worlds this transfer touched (and the Overworld, which holds Valkyrien Skies'
     * ship data), flushed, once, before the ship is reactivated and its receipt written. Until that save, a crash
     * leaves the disk at its previous save on both sides, which recovery then proves and resumes. Measured, and
     * blocking: it is the same save the server's own autosave makes, limited to these levels.
     */
    /**
     * Saves the two worlds this transfer touched, destination first and source last, and the Overworld (VS's ship
     * data), flushed, with the players. Measured, and blocking.
     */
    private void scopedSave(Manifest manifest) {
        Transfer t = transfer;
        long started = System.nanoTime();
        List<DimensionKey> levels = new ArrayList<>(List.of(manifest.request().destination().frame().dimension(),
                manifest.request().source().frame().dimension()));
        if (!levels.contains(OVERWORLD)) { levels.add(OVERWORLD); }
        boolean first = true;
        for (DimensionKey dimension : levels) {
            levelOf(dimension).ifPresent(level -> level.save(null, true, false));
            if (first) { blockAt("SAVE_PARTIAL"); first = false; }
        }
        server.getPlayerList().saveAll();
        t.saved = true;
        metrics.lastSaveNanos = System.nanoTime() - started;
        blockAt("SAVED");
    }

    @Override
    public Completion reactivate(Manifest manifest, ShipHandle handle, Ownership owner, TickStamp tick) {
        Transfer t = transfer;
        Id id = manifest.request().id();
        // Normally saved in the move's own tick (moveOnce); a transfer recovered after a restart saves here.
        if (!t.saved) { scopedSave(manifest); }
        if (t.entitiesMoved) {
            // Placement moved entities after that save: they are written once more, destination first, before the
            // receipt, so a crash after it cannot leave one in the old world or (with a half save) in both.
            long started = System.nanoTime();
            levelOf(manifest.request().destination().frame().dimension()).ifPresent(l -> l.save(null, true, false));
            levelOf(manifest.request().source().frame().dimension()).ifPresent(l -> l.save(null, true, false));
            t.entitiesMoved = false;
            LOGGER.info("PLANET-COST transfer={} passengerSaveMs={}", id.sequence(),
                    (System.nanoTime() - started) / 1e6);
        }
        server.getPlayerList().saveAll();
        DimensionKey dimension = owner == Ownership.DESTINATION
                ? manifest.request().destination().frame().dimension()
                : manifest.request().source().frame().dimension();
        return transfers.resume(id, handle, dimension, tick);
    }

    /**
     * Quarantine: the hull stays fenced (its lifecycle record keeps it RECONCILING, so nothing simulates it), every
     * player is disconnected and every login refused, nothing is deleted, and once the QUARANTINED record is durable
     * the server stops. The pre-launch guard then refuses this world until an operator resolves it.
     */
    @Override
    public Containment contain(Manifest manifest, ShipHandle handle, TickStamp tick) {
        quarantined = true;
        for (ServerPlayer player : List.copyOf(server.getPlayerList().getPlayers())) {
            PlanetPlayers.disconnect(player,
                    "Voidcraft: a planet transfer's ownership is unresolved; the world is quarantined");
        }
        note("QUARANTINE transfer " + manifest.request().id().sequence() + " ship " + manifest.fenced().ship().value()
                + ": " + lastDiagnostic);
        return new Containment(true, true, true, true);
    }

    @Override
    public void releaseResources(Id request) {
        if (transfer == null || !request.equals(transfer.id)) { return; }
        releaseTickets(transfer);
        transfers.release(request);
    }

    // ------------------------------------------------------------------------------------------------------------
    // digests
    // ------------------------------------------------------------------------------------------------------------

    private String componentDigest(ShipKey ship) {
        List<String> lines = new ArrayList<>();
        components.recordsOf(ship).forEach(record -> lines.add(record.toString()));
        lines.sort(null);
        return sha256(lines);
    }

    private String powerDigest(ShipKey ship) {
        return sha256(List.of(power.snapshotForPersist(ship).map(Object::toString).orElse("none")));
    }

    /** Every container in the hull's chunk columns within its extent: item, count and components. */
    private static int lastCargoLines;

    private static Optional<String> cargoDigest(ServerLevel level, BlockRegion extent) {
        List<String> lines = new ArrayList<>();
        for (int cx = extent.min().x() >> 4; cx <= extent.max().x() >> 4; cx++) {
            for (int cz = extent.min().z() >> 4; cz <= extent.max().z() >> 4; cz++) {
                if (!level.hasChunk(cx, cz)) { return Optional.empty(); }
                // Positions, pending ones included: a chunk VS has just written the hull into can hold its chests as
                // pending block entities, which getBlockEntities() leaves out and nothing in empty space promotes.
                for (BlockPos pos : level.getChunk(cx, cz).getBlockEntitiesPos()) {
                    BlockEntity entity = level.getBlockEntity(pos);
                    if (entity == null) { continue; }
                    if (pos.getX() < extent.min().x() || pos.getX() > extent.max().x()
                            || pos.getY() < extent.min().y() || pos.getY() > extent.max().y()
                            || pos.getZ() < extent.min().z() || pos.getZ() > extent.max().z()
                            || !(entity instanceof Container container)) { continue; }
                    for (int slot = 0; slot < container.getContainerSize(); slot++) {
                        ItemStack stack = container.getItem(slot);
                        if (stack.isEmpty()) { continue; }
                        lines.add(pos.getX() + "," + pos.getY() + "," + pos.getZ() + "#" + slot + "="
                                + BuiltInRegistries.ITEM.getKey(stack.getItem()) + "x" + stack.getCount()
                                + (stack.hasTag() ? stack.getTag().toString() : ""));
                    }
                }
            }
        }
        lines.sort(null);
        LOGGER.debug("PLANET-CARGO {} in {}: {}", lines.size(), level.dimension().location(), lines);
        lastCargoLines = lines.size();
        return Optional.of(sha256(lines));
    }

    private static String sha256(List<String> lines) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String line : lines) {
                byte[] bytes = line.getBytes(StandardCharsets.UTF_8);
                digest.update(ByteBuffer.allocate(4).putInt(bytes.length).array());
                digest.update(bytes);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException(impossible);
        }
    }


    // ------------------------------------------------------------------------------------------------------------
    // Issue #41, ADR-0170: production requests
    // ------------------------------------------------------------------------------------------------------------

    /** Supplied by the composition root once the systems the production path reads are composed. */
    public void useHooks(Hooks hooks) {
        this.hooks = Objects.requireNonNull(hooks, "hooks");
    }

    /** Read once at start; {@code planet status} and the admin view say where it came from. */
    public void useConfig(PlanetConfig config) {
        this.config = Objects.requireNonNull(config, "config");
    }

    /** Where every system that keeps ship state declares how it crosses (D6). */
    public TransferCompatibility compatibility() {
        return compatibility;
    }

    @Override
    public Answer request(Ask ask) {
        Objects.requireNonNull(ask, "ask");
        Optional<Answer> replay = desk.replay(ask.key());
        if (replay.isPresent()) {
            remember(ask, replay.orElseThrow());
            return replay.orElseThrow();
        }
        Answer answer;
        Approach flying = approaches.get(ask.ship().ship());
        if (ask.intent() == Intent.CANCEL) {
            answer = cancelFor(ask);
            desk.record(ask, answer);
        } else if (flying != null && ask.intent() == Intent.ENTER_ORBIT) {
            // ADR-0181: pressing ENTER ORBIT again while it is flown hands the stick back to the interception (the
            // handler engages it under this press's lease); asking for another body while one is flown is BUSY.
            if (flying.ask.body().equals(ask.body())) {
                answer = new Answer(Refusal.NONE, false, 0, "interception resumed");
                desk.recordUnqueued(ask, answer);
                interceptLog(flying, "resumed by " + ask.requester());
                publish(ask.ship().ship(), List.of(), approachProgress(flying, "interception resumed"));
            } else {
                answer = Answer.refused(Refusal.BUSY, "she is already flying an interception of "
                        + bodyName(flying.binding));
                desk.record(ask, answer);
                publish(ask.ship().ship(), List.of(), progress(0, ask, Phase.REFUSED, answer.refusal(), 0, 0, 0,
                        answer.detail()));
            }
        } else {
            PlanetTransitionValidator.Facts facts = facts(ask, true);
            PlanetTransitionValidator.Verdict verdict = PlanetTransitionValidator.validate(ask, facts);
            if (verdict.accepted() && ask.intent() == Intent.ENTER_ORBIT && approaches.size() >= MAX_APPROACHES) {
                verdict = new PlanetTransitionValidator.Verdict(Refusal.QUEUE_FULL,
                        MAX_APPROACHES + " interceptions are already being flown");
            }
            ShipKey ship = ask.ship().ship();
            if (verdict.accepted() && ask.intent() == Intent.ENTER_ORBIT) {
                // ADR-0181: an orbit entry is flown. It takes no place in the transfer queue: only its crossing does,
                // when her own motion carries her over the capture line.
                answer = new Answer(Refusal.NONE, false, 0, "interception");
                long number = desk.recordUnqueued(ask, answer);
                PlanetBinding binding = facts.binding().orElseThrow();
                Approach started = new Approach(ship, binding, ask, number, now.tick(),
                        facts.intercept().orElseThrow());
                approaches.put(ship, started);
                interceptLog(started, "accepted for " + ask.requester() + ask.target().map(t -> "; the landing target "
                        + t + " is not used: she arrives where she crosses the capture line (ADR-0181)").orElse(""));
                publish(ship, List.of(), approachProgress(started, "interception plotted"));
                remember(ask, answer);
                return answer;
            }
            answer = verdict.accepted() ? new Answer(Refusal.NONE, false, desk.size() + 1, "")
                    : Answer.refused(verdict.refusal(), verdict.detail());
            long number = desk.record(ask, answer);
            if (answer.accepted()) {
                publish(ship, List.of(), progress(number, ask, Phase.QUEUED, Refusal.NONE, desk.position(ship), 0, 0,
                        "request accepted"));
            } else {
                publish(ship, List.of(), progress(0, ask, Phase.REFUSED, answer.refusal(), 0, 0, 0, answer.detail()));
            }
        }
        remember(ask, answer);
        return answer;
    }

    private void remember(Ask ask, Answer answer) {
        String line = "request " + ask.intent().word() + " " + ask.body().path() + " ship " + ask.ship().ship().value()
                + " by " + ask.requester() + ": " + (answer.duplicate() ? "DUPLICATE of " : "")
                + (answer.accepted() ? "accepted" + (answer.queuePosition() > 0 ? " #" + answer.queuePosition() : "")
                : "refused " + answer.refusal() + (answer.detail().isEmpty() ? "" : " (" + answer.detail() + ")"));
        LOGGER.info("PLANET-REQUEST {}", line);
        answers.add(line);
        if (answers.size() > 16) { answers.remove(0); }
    }

    private Answer cancelFor(Ask ask) {
        ShipKey ship = ask.ship().ship();
        var queued = desk.withdraw(ship);
        if (queued.isPresent()) {
            publish(ship, List.of(), progress(queued.orElseThrow().number(), queued.orElseThrow().ask(),
                    Phase.CANCELLED, Refusal.NONE, 0, 0, 0, "withdrawn before it began"));
            return new Answer(Refusal.NONE, false, 0, "withdrawn");
        }
        Approach flown = approaches.get(ship);
        if (flown != null && (transfer == null || !transfer.ship.equals(ship))) {
            endApproach(flown, Phase.CANCELLED, Refusal.NONE, "interception cancelled by " + ask.requester());
            return new Answer(Refusal.NONE, false, 0, "interception cancelled");
        }
        if (transfer == null || !transfer.ship.equals(ship)) {
            return Answer.refused(Refusal.NOTHING_TO_CANCEL, "");
        }
        if (transfer.request == null) {
            Transfer t = transfer;
            abandon("cancelled by " + ask.requester() + " during the survey", Optional.empty());
            t.ask.ifPresent(original -> publish(ship, t.passengers, progress(t.number, original, Phase.CANCELLED,
                    Refusal.NONE, 0, 0, 0, "cancelled during the survey")));
            return new Answer(Refusal.NONE, false, 0, "cancelled");
        }
        if (transfer.ask.isEmpty()) {
            return Answer.refused(Refusal.UNAVAILABLE, "a recovering or developer transfer is not cancelled here");
        }
        Optional<Stage> stage = coordinator.status(transfer.id).stage();
        if (transfer.invokedAt >= 0 || stage.filter(value -> value.ordinal() >= Stage.INVOKING.ordinal()).isPresent()) {
            return Answer.refused(Refusal.TOO_LATE, stage.map(Enum::name).orElse("invoked"));
        }
        transfer.userCancelled = true;
        coordinator.cancel(transfer.id);
        return new Answer(Refusal.NONE, false, 0, "cancel requested before the native move");
    }

    /** Facts for the validator, from committed state. {@code fresh}: a new request, so the desk counts as in hand. */
    private PlanetTransitionValidator.Facts facts(Ask ask, boolean fresh) {
        ShipKey ship = ask.ship().ship();
        Optional<PlanetBinding> binding = bindings.bindings().stream().filter(b -> b.body().equals(ask.body()))
                .findFirst();
        Optional<PlanetGeometry> body = geometry.apply(ask.body(), now.tick());
        boolean active = ships.directory().stateOf(ship).value().filter(ShipLifecycleState.ACTIVE::equals).isPresent();
        Optional<ShipHandle> current = ships.directory().resolve(ship).value();
        boolean inHand = (fresh && desk.queued(ship)) || transfer != null && transfer.ship.equals(ship)
                || approaches.containsKey(ship);
        PlanetTransitionValidator.Location location = new PlanetTransitionValidator.Location.Elsewhere("unreadable");
        PlanetTransitionValidator.Crew crew = new PlanetTransitionValidator.Crew(0, 0);
        Optional<ShipFrame> frame = current.flatMap(h -> ships.state().frameOf(h).value());
        Optional<PlanetIntercept.Plan> intercept = Optional.empty();
        if (frame.isPresent() && binding.isPresent()) {
            location = locate(ship, binding.orElseThrow(), body, frame.orElseThrow());
            crew = countAboard(current.orElseThrow(), frame.orElseThrow());
            if (ask.intent() == Intent.ENTER_ORBIT && location instanceof PlanetTransitionValidator.Location.InSpace) {
                intercept = current.flatMap(h -> ships.state().kinematicsOf(h).value())
                        .map(k -> solve(ship, binding.orElseThrow(), k.frame().worldAnchor(),
                                k.linearVelocityMetresPerSecond(), now.tick()));
            }
        }
        boolean usable = journal.usable() && !quarantined && !haltRequested;
        return new PlanetTransitionValidator.Facts(usable, config.enabled(), body.isPresent(), binding, active,
                current.map(h -> h.epoch().value()).orElse(-1L), inHand, hooks.destroyed().test(ship),
                hooks.policy().apply(ship), location, crew, compatibility.blockers(ship), desk.size(), intercept);
    }

    /**
     * The bound body a Helm's {@code /helm orbit} means (ADR-0170 A6): the one whose surface world she is in, else, in
     * space, the one whose drawn face she is nearest, preferring a body whose rendezvous range she is in. The command
     * named Earth whatever the ship's position, so a pilot at the Moon or Mars was refused OUT_OF_RANGE, or
     * WRONG_DIMENSION on leaving. Heights are compared as drawn in space: Luna is drawn smaller than her surface and
     * close to Earth's face, so her chart height (30 km, live) exceeded Earth's (about 8 km) where she was plainly the
     * nearer. Empty when no bound body can be read.
     *
     * @param ship the ship whose Helm asks
     * @return the body to ask for
     */
    public Optional<dev.voidcraft.model.celestial.CelestialKey> bodyFor(ShipKey ship) {
        Optional<ShipFrame> frame = ships.directory().resolve(ship).value()
                .flatMap(h -> ships.state().frameOf(h).value());
        if (frame.isEmpty()) { return Optional.empty(); }
        DimensionKey dimension = frame.orElseThrow().dimension();
        Optional<dev.voidcraft.model.celestial.CelestialKey> nearest = Optional.empty();
        double best = Double.POSITIVE_INFINITY;
        for (PlanetBinding binding : bindings.bindings()) {
            if (binding.surface().equals(dimension)) { return Optional.of(binding.body()); }
            Optional<PlanetGeometry> body = geometry.apply(binding.body(), now.tick());
            if (body.isEmpty() || !dimension.equals(body.orElseThrow().frame().dimension())) { continue; }
            // ADR-0181: as drawn in space, her distance to each body's capture line; the nearest is meant.
            double drawn = PlanetIntercept.boundaryDistance(binding, body.orElseThrow().frame(),
                    frame.orElseThrow().worldAnchor());
            if (!Double.isFinite(drawn)) { continue; }
            if (drawn < best) {
                best = drawn;
                nearest = Optional.of(binding.body());
            }
        }
        return nearest;
    }

    private PlanetTransitionValidator.Location locate(ShipKey ship, PlanetBinding binding,
            Optional<PlanetGeometry> body, ShipFrame frame) {
        if (frame.dimension().equals(binding.surface())) {
            if (binding.addressAt(frame.dimension(), frame.worldAnchor()).isEmpty()) {
                return new PlanetTransitionValidator.Location.Elsewhere("outside every chart of the surface world");
            }
            double height = frame.worldAnchor().y() - PlanetBinding.SURFACE_DATUM_Y;
            PlanetRegion region = surfaceRegions.getOrDefault(ship, freshRegion(binding, height));
            // Above upper orbit is where a release begins: for the route check it is upper orbit.
            return new PlanetTransitionValidator.Location.OnSurface(height,
                    region == PlanetRegion.SPACE ? PlanetRegion.UPPER_ORBIT : region);
        }
        if (body.isPresent() && frame.dimension().equals(body.orElseThrow().frame().dimension())) {
            WorldVector b = PlanetTransforms.bodyPoint(binding, body.orElseThrow().frame(), frame.worldAnchor());
            return new PlanetTransitionValidator.Location.InSpace(PlanetApproach.faceHeight(binding, b));
        }
        return new PlanetTransitionValidator.Location.Elsewhere(frame.dimension().toString());
    }

    /** A region from height alone, for a ship seen for the first time on a surface world (no hysteresis yet). */
    private static PlanetRegion freshRegion(PlanetBinding binding, double height) {
        if (height >= PlanetApproach.captureHeight(binding) + PlanetApproach.HYSTERESIS) { return PlanetRegion.SPACE; }
        return PlanetApproach.surfaceRegion(binding, PlanetRegion.UPPER_ORBIT, height);
    }

    private PlanetTransitionValidator.Crew countAboard(ShipHandle handle, ShipFrame frame) {
        Optional<BlockRegion> extent = ships.blocks().extentOf(handle).value();
        Optional<ServerLevel> level = levelOf(frame.dimension());
        if (extent.isEmpty() || level.isEmpty()) { return new PlanetTransitionValidator.Crew(0, 0); }
        int players = 0;
        int others = 0;
        for (Entity entity : aboardWithCrew(level.orElseThrow(), frame, extent.orElseThrow(), handle.ship())) {
            if (entity instanceof ServerPlayer) { players++; } else { others++; }
        }
        return new PlanetTransitionValidator.Crew(players, others);
    }

    /** P8, when nothing is in flight: the head of the queue is judged again, from now, and begun or refused. */
    private void startNext(TickStamp tick) {
        while (transfer == null && allocationToken == 0) {
            Optional<PlanetTransitionDesk.Entry> head = desk.poll();
            if (head.isEmpty()) { return; }
            Ask ask = head.orElseThrow().ask();
            ShipKey ship = ask.ship().ship();
            Optional<ShipHandle> current = ships.directory().resolve(ship).value();
            Ask now = current.map(h -> new Ask(h, ask.intent(), ask.body(), ask.target(), ask.requester(), ask.key(),
                    tick)).orElse(ask);
            // Judged as it was asked: a ship re-incarnated while it waited is refused STALE_EPOCH (D1).
            PlanetTransitionValidator.Verdict verdict = PlanetTransitionValidator.validate(ask, facts(ask, false));
            if (!verdict.accepted() || current.isEmpty()) {
                Refusal refusal = verdict.accepted() ? Refusal.SHIP_NOT_ACTIVE : verdict.refusal();
                note("queued request #" + head.orElseThrow().number() + " for ship " + ship.value() + " refused when "
                        + "its turn came: " + refusal + " " + verdict.detail());
                publish(ship, List.of(), progress(head.orElseThrow().number(), ask, Phase.REFUSED, refusal, 0, 0, 0,
                        verdict.detail()));
                desk.amend(ask.key(), Answer.refused(refusal, verdict.detail()));
                continue;
            }
            PlanetBinding binding = bindings.bindings().stream().filter(b -> b.body().equals(ask.body())).findFirst()
                    .orElseThrow();
            Direction direction = ask.intent() == Intent.ENTER_ORBIT ? Direction.DESCEND : Direction.ASCEND;
            if (begin(current.orElseThrow(), direction, binding)) {
                transfer.ask = Optional.of(now);
                transfer.number = head.orElseThrow().number();
                publish(ship, List.of(), progress(transfer.number, now, Phase.SURVEYING, Refusal.NONE, 0, 0, 0,
                        "surveying the hull"));
            } else {
                publish(ship, List.of(), progress(head.orElseThrow().number(), now, Phase.REFUSED,
                        Refusal.UNAVAILABLE, 0, 0, 0, "the journal did not admit it"));
                desk.amend(ask.key(), Answer.refused(Refusal.UNAVAILABLE, "the journal did not admit it"));
            }
            return;
        }
    }

    /** Backpressure, visibly (D3): everyone queued is told their place once a second, transfer in flight or not. */
    private void queueBeat(TickStamp tick) {
        if (tick.tick() % 20 != 0) { return; }
        for (PlanetTransitionDesk.Entry waiting : desk.entries()) {
            {
                publish(waiting.ask().ship().ship(), List.of(), progress(waiting.number(), waiting.ask(), Phase.QUEUED,
                        Refusal.NONE, desk.position(waiting.ask().ship().ship()), 0, 0, "waiting for the transfer "
                        + "in flight"));
            }
        }
    }

    /**
     * P8: every active ship on a bound surface world is classified by its chart height, a bounded number a tick.
     * A change of region is told to her crew; climbing past the release height asks for her release through the
     * same request path a Helm press uses (D3), refused by name and not asked again for a while if it may not go.
     */
    private void sweepSurface(TickStamp tick) {
        if (bindings.bindings().isEmpty()) { return; }
        if (sweepAt >= sweep.size()) {
            sweep = new ArrayList<>(ships.directory().activeShips());
            sweep.sort(Comparator.comparingLong(h -> h.ship().value()));
            sweepAt = 0;
            java.util.Set<ShipKey> live = new java.util.HashSet<>();
            sweep.forEach(h -> live.add(h.ship()));
            surfaceRegions.keySet().retainAll(live);
            releaseBackoff.keySet().retainAll(live);
        }
        int budget = SWEEP_PER_TICK;
        while (budget-- > 0 && sweepAt < sweep.size()) {
            ShipHandle handle = sweep.get(sweepAt++);
            if (transfer != null && transfer.ship.equals(handle.ship())) { continue; }
            // A developer approach classifies, tells and releases its own ship (ADR-0163's prototype path).
            if (watch != null && watch.ship.equals(handle.ship())) { continue; }
            Optional<ShipFrame> frame = ships.state().frameOf(handle).value();
            if (frame.isEmpty()) { continue; }
            for (PlanetBinding binding : bindings.bindings()) {
                if (!frame.orElseThrow().dimension().equals(binding.surface())
                        || binding.addressAt(binding.surface(), frame.orElseThrow().worldAnchor()).isEmpty()) {
                    continue;
                }
                classifySurface(handle, binding, frame.orElseThrow(), tick);
                break;
            }
        }
    }

    private void classifySurface(ShipHandle handle, PlanetBinding binding, ShipFrame frame, TickStamp tick) {
        ShipKey ship = handle.ship();
        double height = frame.worldAnchor().y() - PlanetBinding.SURFACE_DATUM_Y;
        PlanetRegion previous = surfaceRegions.get(ship);
        PlanetRegion next = previous == null || previous == PlanetRegion.SPACE ? freshRegion(binding, height)
                : PlanetApproach.surfaceRegion(binding, previous, height);
        surfaceRegions.put(ship, next);
        if (previous != null && previous != next && next != PlanetRegion.SPACE) {
            tellCrew(ship, regionLine(previous, next));
        }
        if (next != PlanetRegion.SPACE || !config.enabled() || desk.queued(ship)
                || releaseBackoff.getOrDefault(ship, Long.MIN_VALUE) > tick.tick()) {
            return;
        }
        Answer answer = request(new Ask(handle, Intent.LEAVE_ORBIT, binding.body(), Optional.empty(),
                "release-height", "climb:" + ship.value() + ":" + tick.tick(), tick));
        if (!answer.accepted()) {
            releaseBackoff.put(ship, tick.tick() + RELEASE_BACKOFF_TICKS);
        }
    }

    /**
     * A refusal with what caused it. The owner's Windows log said only "durability unavailable": the file system's own
     * exception, which named the directory Windows would not open, was dropped (ADR-0170 A6).
     */
    static String withCause(Throwable refused) {
        StringBuilder line = new StringBuilder(String.valueOf(refused.getMessage()));
        java.util.Set<Throwable> seen = java.util.Collections.newSetFromMap(new java.util.IdentityHashMap<>());
        seen.add(refused);
        for (Throwable cause = refused.getCause(); cause != null && seen.add(cause); cause = cause.getCause()) {
            line.append(" (caused by ").append(cause.getClass().getSimpleName()).append(": ")
                    .append(cause.getMessage()).append(')');
        }
        return line.toString();
    }

    /** Binds Earth once, when its frame is first known and no binding exists, if the operator allows it. */
    private void autobind(TickStamp tick) {
        if (autobindTried || !config.autobind()) { return; }
        if (bindings.bindings().stream().anyMatch(b -> b.body().equals(EARTH))) { autobindTried = true; return; }
        if (geometry.apply(EARTH, tick.tick()).isEmpty()) { return; }
        autobindTried = true;
        try {
            bindEarth(tick).forEach(line -> note("autobind: " + line));
        } catch (RuntimeException refused) {
            note("autobind refused: " + withCause(refused));
        }
    }

    /**
     * ADR-0176: binds each generated surface world (Luna, Mars) once, when its body is in the space registry and its
     * dimension is loaded. The layout is the one its generator uses: revision 1, home (+Y) chart at the origin, R the
     * profile's. A body drawn at another half-extent is refused by name, because a ship would land somewhere else.
     */
    private void autobindProfiles(TickStamp tick) {
        // After Earth's own attempt, so the space registry is known to be up; then each body once, on its own: one
        // body without a frame (Luna's parent is not anchored) must not hold the others back.
        if (profilesTried || !config.autobind() || !autobindTried) { return; }
        profilesTried = true;
        for (dev.voidcraft.model.planet.PlanetProfile profile : dev.voidcraft.model.planet.PlanetProfiles.all()) {
            if (bindings.bindings().stream().anyMatch(b -> b.body().equals(profile.body()))) { continue; }
            try {
                bindProfile(profile, tick).forEach(line -> note("autobind: " + line));
            } catch (RuntimeException refused) {
                note("autobind " + profile.id() + " refused: " + withCause(refused));
            }
        }
    }

    private List<String> bindProfile(dev.voidcraft.model.planet.PlanetProfile profile, TickStamp tick) {
        PlanetGeometry body = geometry.apply(profile.body(), tick.tick()).orElseThrow(
                () -> new IllegalStateException(profile.body() + " has no frame in this world's space registry"
                        + " (its orbit's parent must be anchored)"));
        if (Math.abs(body.radiusMetres() - profile.drawnRadius()) > 0.5) {
            throw new IllegalStateException(profile.id() + " is drawn with a " + (long) body.radiusMetres()
                    + " m half-extent but its profile says " + (long) profile.drawnRadius() + " m (ADR-0176 D1)");
        }
        ServerLevel level = levelOf(profile.surface()).orElseThrow(
                () -> new IllegalStateException(profile.surface() + " is not loaded"));
        var border = level.getWorldBorder();
        PlanetBinding binding = bindings.create(dev.voidcraft.domain.planet.terrain.PlanetTerrain.layoutOf(profile)
                        .withAtmosphere(body.atmosphereMetres() * profile.radiusBlocks() / profile.drawnRadius()),
                border.getMinX(), border.getMinZ(), border.getMaxX(), border.getMaxZ());
        return List.of(profile.id() + " bound: revision " + binding.revision() + ", half-extent "
                + (long) binding.radiusMetres() + " m, atmosphere " + (long) binding.atmosphereMetres()
                + " m, gravity " + profile.gravityFactor() + " g, in " + binding.surface());
    }

    // ---- crew presentation ----------------------------------------------------------------------------------------

    private PlanetTransition.Progress progress(long number, Ask ask, Phase phase, Refusal refusal, int position,
            int done, int total, String detail) {
        PlanetRegion region = surfaceRegions.getOrDefault(ask.ship().ship(), PlanetRegion.SPACE);
        String bounded = detail.length() > PlanetTransition.Progress.MAX_DETAIL
                ? detail.substring(0, PlanetTransition.Progress.MAX_DETAIL) : detail;
        return new PlanetTransition.Progress(number, ask.body(), ask.intent(), phase, refusal, position,
                Math.min(done, total), total, region, bounded);
    }

    /**
     * Sends one progress record to the ship's crew only (D7): every rostered player online and every player now
     * aboard. Nobody else is told that a transfer exists, where it goes or how far it has got.
     */
    private void publish(ShipKey ship, List<Passenger> roster, PlanetTransition.Progress record) {
        latest.remove(ship.value());
        latest.put(ship.value(), record);
        java.util.Set<UUID> sent = new java.util.HashSet<>();
        for (Passenger passenger : roster) {
            if (passenger.kind() != PassengerKind.PLAYER) { continue; }
            ServerPlayer player = server.getPlayerList().getPlayer(passenger.id());
            if (player != null && sent.add(player.getUUID())) { hooks.progress().accept(player, record); }
        }
        Optional<ShipHandle> handle = ships.directory().resolve(ship).value();
        Optional<ShipFrame> frame = handle.flatMap(h -> ships.state().frameOf(h).value());
        Optional<BlockRegion> extent = handle.flatMap(h -> ships.blocks().extentOf(h).value());
        if (frame.isPresent() && extent.isPresent()) {
            levelOf(frame.orElseThrow().dimension()).ifPresent(level -> {
                for (Entity entity : aboardWithCrew(level, frame.orElseThrow(), extent.orElseThrow(), ship)) {
                    if (entity instanceof ServerPlayer player && sent.add(player.getUUID())) {
                        hooks.progress().accept(player, record);
                    }
                }
            });
        }
        LOGGER.info("PLANET-PROGRESS ship={} request={} phase={} refusal={} queue={} work={}/{} region={} to={} {}",
                ship.value(), record.request(), record.phase(), record.refusal(), record.queuePosition(),
                record.done(), record.total(), record.region(), sent.size(), record.detail());
    }

    /** The current transfer's stage as its crew is told, with that stage's bounded work. */
    private void publishTransfer() {
        Transfer t = transfer;
        if (t == null || t.ask.isEmpty() || now.tick() % 10 != 0) { return; }
        Phase phase;
        int done = 0;
        int total = 0;
        String detail;
        if (t.request == null) {
            phase = Phase.SURVEYING;
            detail = "surveying the hull";
        } else {
            Optional<Stage> stage = coordinator.status(t.id).stage();
            Stage at = stage.orElse(Stage.ADMITTED);
            phase = switch (at) {
                case ADMITTED, PREPARING -> Phase.PREPARING;
                case FENCED, CHECKPOINTING, INTENT_DURABLE -> Phase.FENCED;
                case INVOKING -> Phase.CROSSING;
                case RECONCILING, DESTINATION_READY, TERMINAL -> Phase.ARRIVING;
                case QUARANTINED -> Phase.QUARANTINED;
            };
            if (phase == Phase.PREPARING && t.extent != null) {
                total = censusChunks(t).size();
                done = Math.min(total, t.tickets.size());
                detail = "loading the destination: " + done + " of " + total + " chunks";
            } else if (phase == Phase.ARRIVING && t.source != null && t.destination != null) {
                total = 2;
                done = (t.source.complete() ? 1 : 0) + (t.destination.complete() ? 1 : 0);
                detail = "proving where the hull is";
            } else {
                detail = at.name().toLowerCase(Locale.ROOT).replace('_', ' ');
            }
        }
        publish(t.ship, t.passengers, progress(t.number, t.ask.orElseThrow(), phase, Refusal.NONE, 0, done, total,
                detail));
    }

    // ------------------------------------------------------------------------------------------------------------
    // developer commands
    // ------------------------------------------------------------------------------------------------------------

    /**
     * {@code /voidcraftdev planet <request>}: {@code bind-earth},
     * {@code park <ship> <face> <u> <v> <height> [vx vy vz [wx wy wz]]} (face: POS_X ... NEG_Z),
     * {@code approach <ship>}, {@code status}, {@code cancel}, {@code where <ship>}.
     *
     * @param request the words after {@code planet}
     * @return reply lines
     */
    public List<String> execute(String request) {
        TickStamp tick = now;
        String[] words = request.trim().split("\\s+");
        try {
            return switch (words[0].toLowerCase(Locale.ROOT)) {
                case "bind-earth" -> bindEarth(tick);
                case "bind" -> bindProfile(dev.voidcraft.model.planet.PlanetProfiles.byId(words.length > 1
                        ? words[1] : "").orElseThrow(() -> new IllegalArgumentException(
                        "usage: planet bind <luna|mars>")), tick);
                case "park" -> park(words, tick);
                case "ahead" -> ahead(words, tick);
                case "approach" -> approach(words);
                case "board" -> board(words);
                case "cancel" -> cancel();
                case "where" -> where(words, tick);
                case "status" -> status();
                case "compat" -> compat(words);
                default -> List.of("usage: planet bind-earth | bind <luna|mars>"
                        + " | park <ship> <face> <u> <v> <height> [body=<earth|luna|mars>] | approach <ship>"
                        + " | ahead <ship> <seconds> [<outside-metres>] [body=<earth|luna|mars>]"
                        + " | board <ship> <player> <dx> <dy> <dz>"
                        + " | request <ship> enter-orbit [<face> <u> <v>] [body=<earth|luna|mars>]"
                        + " | request <ship> leave-orbit | request <ship> cancel | compat <ship> | where <ship>"
                        + " | status | cancel");
            };
        } catch (RuntimeException refused) {
            return List.of("planet: " + refused.getMessage());
        }
    }

    private List<String> bindEarth(TickStamp tick) {
        PlanetGeometry earth = geometry.apply(EARTH, tick.tick()).orElseThrow(
                () -> new IllegalStateException("Earth is not in this world's space registry"));
        var spawn = server.overworld().getSharedSpawnPos();
        var border = server.overworld().getWorldBorder();
        PlanetBinding binding = bindings.create(PlanetBinding.atSpawn(EARTH, 1, OVERWORLD, earth.radiusMetres(),
                earth.atmosphereMetres(), spawn.getX(), spawn.getZ()),
                border.getMinX(), border.getMinZ(), border.getMaxX(), border.getMaxZ());
        return List.of("Earth bound: revision " + binding.revision() + ", half-extent " + (long) binding.radiusMetres()
                + " m, atmosphere " + (long) binding.atmosphereMetres() + " m, home (+Y) chart centre "
                + binding.chartCentre(CubeFace.values()[2]) + " in " + binding.surface());
    }

    /** @return every frozen planet binding, for navigation to tell a surface world from the rest (ADR-0169 D5) */
    public List<PlanetBinding> bindings() {
        return bindings.bindings();
    }

    /**
     * The binding a developer command names with a trailing {@code body=<earth|luna|mars>} word (default Earth), and
     * the words without it.
     */
    private PlanetBinding bindingNamed(String[] words) {
        CelestialKey body = bodyNamed(words);
        return bindings.bindings().stream().filter(b -> b.body().equals(body)).findFirst()
                .orElseThrow(() -> new IllegalStateException(body + " is not bound"));
    }

    /** @return the body a trailing {@code body=<earth|luna|mars>} word names, Earth when there is none */
    public static CelestialKey bodyNamed(String[] words) {
        for (String word : words) {
            if (word.startsWith("body=")) {
                String id = word.substring(5);
                if (id.equals("earth")) { return EARTH; }
                return dev.voidcraft.model.planet.PlanetProfiles.byId(id).map(p -> p.body()).orElseThrow(
                        () -> new IllegalArgumentException("unknown body " + id + "; use earth, luna or mars"));
            }
        }
        return EARTH;
    }

    /** @return the words without any {@code body=} word */
    public static String[] withoutBody(String[] words) {
        return java.util.Arrays.stream(words).filter(w -> !w.startsWith("body=")).toArray(String[]::new);
    }

    /** @return a body's display name from its key: "sol/earth" is Earth, "sol/mars" is Mars */
    private static String bodyName(PlanetBinding binding) {
        String path = binding.body().path();
        String last = path.substring(path.lastIndexOf('/') + 1);
        return last.isEmpty() ? path : Character.toUpperCase(last.charAt(0)) + last.substring(1);
    }

    private PlanetBinding earthBinding() {
        return bindings.bindings().stream().filter(b -> b.body().equals(EARTH)).findFirst()
                .orElseThrow(() -> new IllegalStateException("run planet bind-earth first"));
    }

    /**
     * Test fixture: puts a stopped ship in space at a chart address and height above Earth's face, in Earth's frame at
     * this tick. Earth moves about 0.78 km/s through the space dimension (ADR-0126 Amendment 1), faster than a hull
     * holds station under thrust; normal flight to that point is #41's approach controller, not this issue's.
     */
    /**
     * A rig placement (ADR-0181's live runs): sets a hull at rest where the body's centre will be {@code seconds} from
     * now, then {@code outside} metres beyond its capture line sideways (horizontal, square to its velocity), at
     * y 128 in space. A developer fixture move, like {@code park}; the body then comes to her and passes her by unless
     * she flies the interception onto its track.
     */
    private List<String> ahead(String[] all, TickStamp tick) {
        if (transfer != null) { throw new IllegalStateException("a transfer is in flight"); }
        PlanetBinding binding = bindingNamed(all);
        String[] words = withoutBody(all);
        ShipKey ship = new ShipKey(Long.parseLong(words[1]));
        double seconds = Double.parseDouble(words[2]);
        double outside = words.length > 3 ? Double.parseDouble(words[3]) : 0;
        ShipHandle handle = ships.directory().resolve(ship).value().orElseThrow(
                () -> new IllegalStateException("no such ship"));
        ShipFrame current = ships.state().frameOf(handle).value().orElseThrow(
                () -> new IllegalStateException("ship has no readable pose"));
        if (!current.dimension().equals(SPACE)) { throw new IllegalStateException("she is not in space"); }
        if (!crewAboard(handle, current).isEmpty()) {
            throw new IllegalStateException("crew are aboard ship " + ship.value() + "; move them off first");
        }
        long lead = Math.round(seconds * 20);
        BodyFrame body = geometry.apply(binding.body(), tick.tick() + lead).orElseThrow(
                () -> new IllegalStateException("the body has no pose")).frame();
        WorldVector v = body.linearVelocity();
        double across = Math.hypot(v.x(), v.z());
        WorldVector side = across < 1e-6 ? new WorldVector(1, 0, 0) : new WorldVector(-v.z() / across, 0,
                v.x() / across);
        double radius = PlanetIntercept.captureRadius(binding);
        WorldPoint centre = body.centre();
        // Beyond the band the rotating cube sweeps as the body passes (out to about sqrt(2) times its inscribed radius
        // sideways), then `outside` further: a hull left standing there is not taken. She must fly to be.
        double high = radius;
        PlanetIntercept.Track track = trackOf(binding);
        for (int step = 0; step < 200; step++) {
            WorldPoint probe = new WorldPoint(centre.x() + side.x() * high, 128.5, centre.z() + side.z() * high);
            if (PlanetIntercept.ticksToCapture(binding, track, probe, WorldVector.ZERO, tick.tick(),
                    lead + 2 * Math.round(radius / Math.max(1, v.length()) * 20)).isEmpty()) {
                break;
            }
            high += 500;
        }
        high += outside;
        WorldPoint spot = new WorldPoint(centre.x() + side.x() * high, 128.5, centre.z() + side.z() * high);
        ShipFrame target = new ShipFrame(SPACE, current.modelAnchor(), spot, current.rotation(), current.scale());
        ships.placeForFixture(handle, new Motion(target, WorldVector.ZERO, WorldVector.ZERO));
        WorldPoint now = geometry.apply(binding.body(), tick.tick()).orElseThrow().frame().centre();
        return List.of("ahead: ship " + ship.value() + " set at " + point(spot) + ", " + Math.round(outside)
                + " m outside " + binding.body().path() + "'s capture line (" + Math.round(high)
                + " m from its centre, inscribed radius " + Math.round(radius) + " m) where it will be in "
                + Math.round(seconds) + " s; body now at " + point(now) + " moving " + Math.round(v.length()) + " m/s");
    }

    private List<String> park(String[] all, TickStamp tick) {
        if (transfer != null) { throw new IllegalStateException("a transfer is in flight"); }
        PlanetBinding binding = bindingNamed(all);
        String[] words = withoutBody(all);
        ShipKey ship = new ShipKey(Long.parseLong(words[1]));
        CubeFace face = CubeFace.valueOf(words[2].toUpperCase(Locale.ROOT));
        double u = Double.parseDouble(words[3]);
        double v = Double.parseDouble(words[4]);
        double height = Double.parseDouble(words[5]);
        ShipHandle handle = ships.directory().resolve(ship).value().orElseThrow(
                () -> new IllegalStateException("no such ship"));
        ShipFrame current = ships.state().frameOf(handle).value().orElseThrow(
                () -> new IllegalStateException("ship has no readable pose"));
        WorldVector linear = words.length > 8 ? new WorldVector(Double.parseDouble(words[6]),
                Double.parseDouble(words[7]), Double.parseDouble(words[8])) : new WorldVector(0, 0, 0);
        WorldVector angular = words.length > 11 ? new WorldVector(Double.parseDouble(words[9]),
                Double.parseDouble(words[10]), Double.parseDouble(words[11])) : new WorldVector(0, 0, 0);
        SurfaceMotion chart = new SurfaceMotion(new PlanetAddress(binding.body(), binding.revision(), face, u, v),
                height, current.modelAnchor(), Rotation.IDENTITY, linear, angular, VelocityPolicy.ASSISTED_PILOT);
        Motion target;
        if (current.dimension().equals(binding.surface())) {
            // On the surface leg the chart's axes are the world's: the same chart pose a capture would produce.
            target = new Motion(PlanetTransforms.surfaceFrame(binding, chart), linear, angular);
        } else {
            PlanetGeometry earth = geometry.apply(binding.body(), tick.tick()).orElseThrow();
            target = PlanetTransforms.releaseAssisted(binding, earth.frame(), chart);
        }
        if (!crewAboard(handle, current).isEmpty()) {
            // Seen live: a client standing aboard drags its own player by the hull's whole teleport and flings her a
            // million metres. Clear the hull, park it, then put the crew back with `planet board`.
            throw new IllegalStateException("crew are aboard ship " + ship.value() + "; move them off before a park");
        }
        ships.placeForFixture(handle, target);
        return List.of("parked ship " + ship.value() + " in " + target.frame().dimension() + " at " + face + " (" + u
                + ", " + v + ") " + height + " m above " + binding.body().path() + ": " + target.frame().worldAnchor());
    }

    /**
     * Test fixture: puts a player aboard a ship at a ship-local offset from her model anchor (the plate's centre), in
     * her current pose, by the same placement crew get after a transfer.
     */
    private List<String> board(String[] words) {
        ShipKey ship = new ShipKey(Long.parseLong(words[1]));
        ServerPlayer player = server.getPlayerList().getPlayerByName(words[2]);
        if (player == null) { throw new IllegalStateException("no such player online"); }
        ShipHandle handle = ships.directory().resolve(ship).value().orElseThrow(
                () -> new IllegalStateException("no such ship"));
        ShipFrame frame = ships.state().frameOf(handle).value().orElseThrow(
                () -> new IllegalStateException("ship has no readable pose"));
        ModelPoint anchor = frame.modelAnchor();
        ModelPoint local = new ModelPoint(anchor.x() + Double.parseDouble(words[3]),
                anchor.y() + Double.parseDouble(words[4]), anchor.z() + Double.parseDouble(words[5]));
        place(player, frame, local);
        return List.of("boarded " + player.getGameProfile().getName() + " onto ship " + ship.value() + " in "
                + frame.dimension() + " at " + frame.toWorld(local));
    }

    private List<ShipCrewCarrier.Aboard> crewAboard(ShipHandle handle, ShipFrame frame) {
        Optional<BlockRegion> extent = ships.blocks().extentOf(handle).value();
        Optional<ServerLevel> level = levelOf(frame.dimension());
        if (extent.isEmpty() || level.isEmpty()) { return List.of(); }
        return ShipCrewCarrier.aboard(level.orElseThrow(), frame, extent.orElseThrow());
    }

    private List<String> approach(String[] words) {
        ShipKey ship = new ShipKey(Long.parseLong(words[1]));
        watch = new Watch(ship, earthBinding());
        ships.directory().resolve(ship).value()
                .flatMap(handle -> ships.state().frameOf(handle).value())
                .filter(frame -> frame.dimension().equals(watch.binding.surface()))
                .ifPresent(frame -> watch.region = PlanetApproach.surfaceRegion(watch.binding, PlanetRegion.SURFACE,
                        frame.worldAnchor().y() - PlanetBinding.SURFACE_DATUM_Y));
        return List.of("watching ship " + ship.value() + " for Earth's approach regions (" + watch.region + ")");
    }

    private List<String> cancel() {
        if (transfer == null || transfer.id == null) { return List.of("no transfer in flight"); }
        coordinator.cancel(transfer.id);
        return List.of("cancel requested for transfer " + transfer.id.sequence()
                + " (honoured only before the native move)");
    }

    private List<String> where(String[] words, TickStamp tick) {
        ShipKey ship = new ShipKey(Long.parseLong(words[1]));
        ShipHandle handle = ships.directory().resolve(ship).value().orElseThrow(
                () -> new IllegalStateException("no such ship"));
        Optional<ShipFrame> readable = ships.state().frameOf(handle).value();
        if (readable.isEmpty()) {
            return List.of("ship " + ship.value() + " epoch " + handle.epoch().value() + " state "
                    + ships.directory().stateOf(ship).value().map(Enum::name).orElse("?") + ": no readable pose");
        }
        ShipFrame frame = readable.orElseThrow();
        List<String> out = new ArrayList<>();
        out.add("ship " + ship.value() + " epoch " + handle.epoch().value() + " in " + frame.dimension() + " at "
                + frame.worldAnchor());
        ships.state().kinematicsOf(handle).value().ifPresent(k -> out.add("velocity linear="
                + k.linearVelocityMetresPerSecond() + " angular=" + k.angularVelocityRadiansPerSecond()));
        bindings.bindings().stream().filter(b -> b.body().equals(EARTH)).findFirst().ifPresent(binding -> {
            if (frame.dimension().equals(binding.surface())) {
                binding.addressAt(frame.dimension(), frame.worldAnchor()).ifPresent(address -> out.add(
                        "surface address " + address.face() + " u=" + address.u() + " v=" + address.v()
                                + " height=" + (frame.worldAnchor().y() - PlanetBinding.SURFACE_DATUM_Y)));
            } else {
                geometry.apply(binding.body(), tick.tick()).ifPresent(earth -> {
                    WorldVector b = PlanetTransforms.bodyPoint(binding, earth.frame(), frame.worldAnchor());
                    PlanetAddress address = PlanetTransforms.addressOf(binding, b);
                    double h = Math.max(Math.abs(b.x()), Math.max(Math.abs(b.y()), Math.abs(b.z())))
                            - binding.radiusMetres();
                    out.add("body address " + address.face() + " u=" + address.u() + " v=" + address.v()
                            + " height=" + h);
                });
            }
        });
        return out;
    }

    /** {@code planet compat <ship>}: how every registered system's state crosses for this ship (ADR-0170 D6). */
    private List<String> compat(String[] words) {
        ShipKey ship = new ShipKey(Long.parseLong(words[1]));
        List<String> out = new ArrayList<>();
        out.add("compatibility for ship " + ship.value() + ": " + compatibility.participants().size()
                + " participants");
        for (TransferCompatibility.Line line : compatibility.report(ship)) {
            out.add("  " + line.participant() + " " + line.mode() + line.blocking().map(why -> " BLOCKS: " + why)
                    .orElse("") + " - " + line.note());
        }
        return out;
    }

    private Optional<String> appearanceBlocker(ShipKey ship) {
        Optional<ShipHandle> handle = ships.directory().resolve(ship).value();
        Optional<ShipFrame> frame = handle.flatMap(h -> ships.state().frameOf(h).value());
        Optional<BlockRegion> extent = handle.flatMap(h -> ships.blocks().extentOf(h).value());
        Optional<ServerLevel> level = frame.flatMap(f -> levelOf(f.dimension()));
        if (extent.isEmpty() || level.isEmpty()) { return Optional.empty(); }
        int restyled = 0;
        BlockRegion e = extent.orElseThrow();
        for (int cx = e.min().x() >> 4; cx <= e.max().x() >> 4; cx++) {
            for (int cz = e.min().z() >> 4; cz <= e.max().z() >> 4; cz++) {
                if (!level.orElseThrow().hasChunk(cx, cz)) { continue; }
                var looks = dev.voidcraft.adapter.fabric.appearance.AppearanceService.appearancesOf(
                        level.orElseThrow().getChunk(cx, cz));
                if (looks != null) { restyled += looks.size(); }
            }
        }
        return restyled == 0 ? Optional.empty() : Optional.of(restyled + " restyled blocks; restore their "
                + "appearance before the crossing");
    }

    /** The operator's view ({@code /vcadmin planet status}): the same as {@code planet status}, read only. */
    public List<String> adminStatus() {
        return status();
    }

    /** The operator's view of one ship's crossing compatibility. */
    public List<String> adminCompat(ShipKey ship) {
        return compat(new String[] {"compat", Long.toString(ship.value())});
    }

    private List<String> status() {
        List<String> out = new ArrayList<>();
        out.add("planet journal " + (journal.usable() ? "usable" : "UNUSABLE " + journal.fault()) + ", generation "
                + journal.snapshot().generation() + ", allocated " + journal.snapshot().allocatedThrough()
                + ", receipts " + journal.snapshot().receipts().size()
                + journal.snapshot().active().map(r -> ", active #" + r.manifest().request().id().sequence() + " "
                        + r.stage()).orElse(""));
        out.add("watch " + (watch == null ? "none" : "ship " + watch.ship.value() + " region " + watch.region));
        if (transfer != null && transfer.id != null) {
            var s = coordinator.status(transfer.id);
            out.add("transfer #" + transfer.id.sequence() + " " + transfer.direction + " stage "
                    + s.stage().map(Enum::name).orElse("-") + " outcome " + s.outcome().map(Enum::name).orElse("-")
                    + " fault " + s.fault() + (s.contained() ? " CONTAINED" : "") + (s.fatalWorld() ? " FATAL" : ""));
        }
        out.add("measured: transfers " + metrics.transfers + ", admit->invoke " + metrics.lastAdmitToInvokeTicks
                + " ticks, invoke->terminal " + metrics.lastInvokeToTerminalTicks + " ticks, native move "
                + metrics.lastNativeNanos / 1_000 + " us, scoped save " + metrics.lastSaveNanos / 1_000
                + " us, most census cells in a tick " + metrics.maxCensusCellsInTick);
        out.add("pending arrivals " + arrivals.size() + (quarantined ? ", QUARANTINED" : "")
                + (lastDiagnostic.isEmpty() ? "" : ", last: " + lastDiagnostic));
        out.add("requests " + (config.enabled() ? "enabled" : "DISABLED") + " (" + config.origin() + "), autobind "
                + config.autobind() + ", bindings " + bindings.bindings().size() + ", queued " + desk.size()
                + " of " + PlanetTransition.MAX_QUEUED + ", ships on surface worlds " + surfaceRegions.size());
        for (PlanetTransitionDesk.Entry entry : desk.entries()) {
            out.add("  queued #" + entry.number() + " " + entry.ask().intent().word() + " ship "
                    + entry.ask().ship().ship().value() + " by " + entry.ask().requester());
        }
        out.add("approaches " + approaches.size() + " of " + MAX_APPROACHES);
        for (Approach flown : approaches.values()) {
            String eta = flown.plan.etaSeconds().isPresent()
                    ? Math.round(flown.plan.etaSeconds().getAsDouble()) + " s" : "-";
            String crossing = flown.crossing.isPresent() ? flown.crossing.getAsLong() + " ticks" : "-";
            out.add("  approach #" + flown.number + " ship " + flown.ship.value() + " " + bodyName(flown.binding)
                    + " " + statusLine(flown) + (flown.armed ? ", armed" : "") + ": " + flown.plan.verdict()
                    + " boundary " + Math.round(flown.plan.distanceToBoundary()) + " m, closing "
                    + Math.round(flown.plan.closing()) + " m/s, relative " + Math.round(flown.plan.relativeSpeed())
                    + " m/s, eta " + eta + ", crossing " + crossing);
        }
        for (String answer : answers) { out.add("  " + answer); }
        for (String event : events) { out.add("  " + event); }
        return out;
    }

    // ------------------------------------------------------------------------------------------------------------
    // support
    // ------------------------------------------------------------------------------------------------------------

    private void countCells(int cells, TickStamp tick) {
        if (metrics.cellsTick != tick.tick()) { metrics.cellsTick = tick.tick(); metrics.cellsThisTick = 0; }
        metrics.cellsThisTick += cells;
        metrics.maxCensusCellsInTick = Math.max(metrics.maxCensusCellsInTick, metrics.cellsThisTick);
    }

    private void tellCrew(ShipKey ship, String line) {
        note("ship " + ship.value() + ": " + line);
        Optional<ShipHandle> handle = ships.directory().resolve(ship).value();
        Optional<ShipFrame> frame = handle.flatMap(h -> ships.state().frameOf(h).value());
        Optional<BlockRegion> extent = handle.flatMap(h -> ships.blocks().extentOf(h).value());
        if (frame.isEmpty() || extent.isEmpty()) { return; }
        // Review of #41: her crew only (players aboard), never every player within earshot (D7).
        levelOf(frame.orElseThrow().dimension()).ifPresent(level -> {
            for (Entity entity : aboardWithCrew(level, frame.orElseThrow(), extent.orElseThrow(), ship)) {
                if (entity instanceof ServerPlayer player) { PlanetPlayers.actionBar(player, line); }
            }
        });
    }

    private String lastEvent() {
        return events.isEmpty() ? "" : events.get(events.size() - 1);
    }

    private void note(String line) {
        LOGGER.info("PLANET {}", line);
        events.add(line);
        if (events.size() > 12) { events.remove(0); }
    }

    /** Space, or a bound surface world: where a ship can begin a crossing. */
    private boolean crossable(DimensionKey dimension) {
        return dimension.equals(SPACE) || bindings.bindings().stream().anyMatch(b -> b.surface().equals(dimension));
    }

    private Optional<ServerLevel> levelOf(DimensionKey dimension) {
        return Optional.ofNullable(server.getLevel(ResourceKey.create(Registries.DIMENSION,
                new ResourceLocation(dimension.namespace(), dimension.path()))));
    }

    private static DimensionKey levelKey(net.minecraft.world.level.Level level) {
        ResourceLocation id = level.dimension().location();
        return new DimensionKey(id.getNamespace(), id.getPath());
    }

    private void loadArrivals() {
        Path file = directory.resolve("arrivals.properties");
        if (!Files.exists(file)) { return; }
        Properties properties = new Properties();
        try (var input = Files.newInputStream(file)) {
            properties.load(input);
        } catch (IOException failed) {
            throw new UncheckedIOException("cannot read " + file, failed);
        }
        for (String name : properties.stringPropertyNames()) {
            String[] parts = properties.getProperty(name).split(",");
            UUID player = UUID.fromString(name);
            String[] dimension = parts[4].split(":", 2);
            // ADR-0163's records carry no owed field: every one of them was written for a crossing, so it is owed.
            arrivals.put(player, new Arrival(player, new ShipKey(Long.parseLong(parts[0])),
                    new ModelPoint(Double.parseDouble(parts[1]), Double.parseDouble(parts[2]),
                            Double.parseDouble(parts[3])), new DimensionKey(dimension[0], dimension[1]),
                    parts.length < 6 || Boolean.parseBoolean(parts[5])));
        }
    }

    /** Written beside the journal, forced and atomically replaced, before the journal can call the crew placed. */
    private void saveArrivals() {
        Path file = directory.resolve("arrivals.properties");
        Path temporary = directory.resolve("arrivals.properties.tmp");
        StringBuilder text = new StringBuilder();
        arrivals.values().forEach(a -> text.append(a.player()).append('=').append(a.ship().value()).append(',')
                .append(a.local().x()).append(',').append(a.local().y()).append(',').append(a.local().z())
                .append(',').append(a.dimension().namespace()).append(':').append(a.dimension().path())
                .append(',').append(a.owed()).append('\n'));
        try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.CREATE,
                StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
            channel.write(ByteBuffer.wrap(text.toString().getBytes(StandardCharsets.ISO_8859_1)));
            channel.force(true);
            FileReplace.atomically(temporary, file);
        } catch (IOException failed) {
            throw new UncheckedIOException("cannot write " + file, failed);
        }
    }

    /**
     * Stops the journal writer; an unresolved record stays on disk for the next start. Whoever is aboard a ship now has
     * logged out aboard her: vanilla lets them go after this, with no tick left to write it down.
     */
    public void stop() {
        if (transfer != null) { releaseTickets(transfer); }
        // A clean stop never saves a hull held: her velocity is given back and the record removed.
        crewHolds.keySet().removeIf(ship -> ships.holdForCrew(ship, false));
        saveCrewHold();
        try {
            server.getPlayerList().getPlayers().forEach(this::onDisconnect);
            handleDepartures();
        } catch (RuntimeException failed) {
            LOGGER.error("Voidcraft could not write down the crew aboard while the server stops", failed);
        }
        journal.close();
    }
}
