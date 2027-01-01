package dev.voidcraft.adapter.vs;

import dev.voidcraft.adapter.vs.mixin.ServerLevelEntityGetterAccessor;
import dev.voidcraft.domain.bridge.ShipPhysicsBridge;
import dev.voidcraft.domain.collision.CollisionStepRing;
import dev.voidcraft.domain.atmosphere.DecompressionEntityPort;
import dev.voidcraft.domain.atmosphere.DecompressionCandidateBatch;
import dev.voidcraft.domain.gravity.PlayerInteractionPose;
import dev.voidcraft.domain.ship.PhysicsDrainSummary;
import dev.voidcraft.domain.ship.PhysicsResultConsumer;
import dev.voidcraft.domain.ship.ProximityQuery;
import dev.voidcraft.domain.ship.ProximityVerdict;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipDirectory;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.domain.ship.ShipLifecyclePort;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.ShipPhysicsPort;
import dev.voidcraft.domain.ship.ShipProximityPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.ship.ShipTransferPort;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.actor.ActorKeys;
import dev.voidcraft.model.atmosphere.DecompressionEntityCategory;
import dev.voidcraft.model.atmosphere.DecompressionEntityKey;
import dev.voidcraft.model.atmosphere.DecompressionEntitySnapshot;
import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockProperties;
import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.block.StructureChangeKind;
import dev.voidcraft.model.collision.CollisionDimension;
import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.fault.FaultClass;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipApiContractViolation;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.helm.DimensionGravity;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.physics.FlightProbeSample;
import dev.voidcraft.model.physics.PhysicsForceSnapshot;
import dev.voidcraft.model.physics.PhysicsResultFrame;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.planet.PlanetFrames.Motion;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.CapitalHullBound;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.persistence.identity.CorruptShipIdentityDataException;
import dev.voidcraft.persistence.identity.FileShipIdentityStore;
import dev.voidcraft.persistence.identity.ShipIdentityRecord;
import dev.voidcraft.persistence.identity.ShipIdentityRegistry;
import dev.voidcraft.persistence.identity.ShipIdentitySnapshot;
import dev.voidcraft.persistence.identity.ShipIdentityStore;
import dev.voidcraft.persistence.identity.UnsupportedSchemaVersionException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.Util;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityTypeTest;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Matrix3dc;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.joml.primitives.AABBd;
import org.joml.primitives.AABBdc;
import org.joml.primitives.AABBi;
import org.joml.primitives.AABBic;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.valkyrienskies.core.api.event.RegisteredListener;
import org.valkyrienskies.core.api.ships.DragController;
import org.valkyrienskies.core.api.ships.LoadedServerShip;
import org.valkyrienskies.core.api.ships.PhysShip;
import org.valkyrienskies.core.api.ships.ServerShip;
import org.valkyrienskies.core.api.ships.Ship;
import org.valkyrienskies.core.api.ships.properties.IShipActiveChunksSet;
import org.valkyrienskies.core.api.world.PhysLevel;
import org.valkyrienskies.core.api.world.ServerShipWorld;
import org.valkyrienskies.mod.api.ValkyrienSkies;

/**
 * The Valkyrien Skies implementation of the Voidcraft Ship API.
 *
 * <p>Everything the engine offers stops here. Nothing below {@code voidcraft-adapter-vs} names a
 * Valkyrien Skies type, and both boundary gates enforce that rather than trusting it.
 *
 * <h2>Where the physics side lives, and why it is a lambda</h2>
 *
 * <p>ADR-0006's inventory lists two approved routes onto the physics thread: a per-ship
 * {@code ShipPhysicsListener} attachment, and the level-wide {@code PhysTickEvent}. This adapter
 * uses the event, for a reason worth recording because it is not the obvious choice:
 *
 * <ul>
 *   <li>an attachment requires a class that <b>implements</b> a Valkyrien Skies interface, and an
 *       override of an engine SPI method must be {@code public} and must name the engine's parameter
 *       types. The boundary rules forbid a Valkyrien Skies type in any public or protected
 *       declaration and have no way to grant an exception — {@code signature-forbid} exists,
 *       {@code signature-permit} does not. So the attachment route cannot be written at all without
 *       first changing an accepted ADR-0002 artifact;
 *   <li>the event route needs no engine type in any declaration, because a lambda's parameter types
 *       are inferred. It also reaches every ship in one callback via
 *       {@code PhysLevel.getShipById}, which is bounded work rather than per-ship dispatch.
 * </ul>
 *
 * <p>That rule gap is real and is reported rather than worked around: see the ADR's inherited work.
 * This adapter simply does not need the exception, so this issue does not take one.
 *
 * <h2>What crosses the thread boundary</h2>
 *
 * <p>Exactly one thing in each direction, and neither is mutable. The game thread republishes an
 * immutable {@code List<PhysicsShipView>} into an {@link AtomicReference} during phase P0; the
 * physics thread reads that reference once per callback. ADR-0002 forbids the physics thread from
 * touching any mutable Voidcraft object, and a {@code LinkedHashMap} the game thread is still
 * editing is precisely that.
 */
public final class VsShipAdapter {

    private static final Logger LOGGER = LoggerFactory.getLogger(VsShipAdapter.class);
    private static final Map<MinecraftServer, VsShipAdapter> ACTIVE_BY_SERVER = new WeakHashMap<>();
    private static final ThreadLocal<Integer> PROJECTED_STATE_MUTATION_DEPTH =
            ThreadLocal.withInitial(() -> 0);

    /** ADR-0003 owns these numbers; this adapter owns declaring the ones it enforces. */
    private static final long MAX_SAMPLE_REGION_CELLS = 32_768L;
    private static final double MAX_INTERSECTION_EDGE_METRES = 256.0;
    private static final int RESULT_RING_CAPACITY = 8;

    /** Enables {@link #armDiagnosticForceAt}; the Issue #11 harness sets this, production does not. */
    private static final String DIAGNOSTIC_PROPERTY = "voidcraft.force.diagnostic";

    /**
     * Extra chunks kept resident around a ship's own block-region bound (ADR-0030 D2, as its fifth amendment has it).
     *
     * <p>Two, because the engine ticks entities only from two chunks in from a ticket's edge, and a crew seat is an
     * entity in the shipyard: with fewer her outermost chunks would stand still. Reads a block or two beside her hull
     * (repairs, breach fields, landing sites) are inside them too.
     *
     * <p>It was nine (144 m), sized for a beam's 128-cell walk past the hull after a margin of two answered a live fire
     * with {@code REGION_NOT_RESIDENT} (Issue #95). Since ADR-0057 D4 every walk that leaves the hull takes a cell
     * beyond the ship's own extent as empty when its chunk is not resident ({@code LiveDamageHull}, {@code
     * WeaponRaycast}), and it is empty: nothing but her own blocks is ever in her shipyard. So the seven chunks more
     * answered nothing differently, and cost a capital hull some 2,900 chunks held and 1,600 random-ticked every tick.
     */
    static final int BLOCK_RESIDENCY_TICKET_RADIUS_MARGIN = 2;

    /** How long a {@link BlockAccess#holdResident} lasts after the last call: two seconds. */
    static final int RESIDENCY_HOLD_TICKS = 40;

    /**
     * How far beyond her blocks a hold may reach. ADR-0111 lets a template reach 64 cells from its plate; this is twice
     * that, so that no caller can have a shipyard's worth of chunks held for one ship.
     */
    static final int RESIDENCY_HOLD_REACH = 128;

    /**
     * How long a force-loaded chunk survives after this adapter's last renewal, in ticks.
     * {@link #reconcileLifecycle()} renews every loaded ship's ticket every tick it is still in the
     * loaded set — before this class's own {@code ACTIVE}/{@code DISCOVERED}/etc. gating runs, since a
     * still-{@code DISCOVERED} ship's index build needs resident chunks too — and goes on renewing the
     * tickets of a ship that left it until {@link ShipBlockResidency} has let them go in steps. So this
     * only matters when the reconciliation itself stops, and then it is what lets the chunks go.
     */
    private static final int BLOCK_RESIDENCY_TICKET_LIFESPAN_TICKS = 100;

    /**
     * Issue #95: Valkyrien Skies does not itself keep a ship's shipyard chunks resident. A shipyard
     * chunk sits in a hidden dimension nothing ever stands in — a player only ever sees the ship
     * rendered at its world transform — so the ordinary player-proximity chunk loading that keeps a
     * normal chunk around never reaches it. This adapter's own {@link ShipBlockPort} reads intermittently
     * refused a live weapon hit with {@code REGION_NOT_RESIDENT} for exactly this reason, even though
     * the identical cell had answered a {@code vcweapon sample} moments before. Deliberately its own
     * timed ticket type rather than vanilla's persisted {@code TicketType.FORCED}: renewing it every
     * tick means that nothing here is written into the level's saved forced-chunk state, and that a path
     * which forgets to release one leaves nothing behind. {@link ShipBlockResidency} decides which are
     * held, and lets a gone ship's go in steps, because the tickets of ships deleted together used to
     * lapse in one tick and every chunk under them was saved in it (Issue #473).
     */
    private static final TicketType<ChunkPos> BLOCK_RESIDENCY_TICKET = TicketType.create(
            "voidcraft_ship_block_residency",
            Comparator.comparingLong(ChunkPos::toLong),
            BLOCK_RESIDENCY_TICKET_LIFESPAN_TICKS);

    /**
     * Issue #279: one ticket at each chunk Valkyrien Skies' physics has to hold for a ship to keep moving,
     * at the chunk's own position, which is the only kind the engine counts ({@link ShipPhysicsResidency}).
     * Timed, so that once it is not renewed it simply lapses, with no release path to forget and nothing
     * written to the saved forced-chunk state. It lapses before {@link ShipBlockResidency} starts to let go of
     * the same shipyard, so it never unloads anything by itself.
     */
    private static final TicketType<ChunkPos> PHYSICS_RESIDENCY_TICKET = TicketType.create(
            "voidcraft_ship_physics_residency",
            Comparator.comparingLong(ChunkPos::toLong),
            ShipPhysicsResidency.TICKET_LIFESPAN_TICKS);

    /**
     * How long before a tick is due to end it has to start for the engine to find time in it to save chunks. It saves
     * them only until the tick is due to end, so in one that starts late, as they do while the server catches up, it
     * saves next to none. Half a tick is more than {@link ShipBlockResidency#RELEASE_CHUNKS_PER_TICK} take.
     */
    private static final long TIME_TO_SPARE_MILLIS = 25L;

    /** Which shipyard regions {@link #BLOCK_RESIDENCY_TICKET} holds, and how wide. */
    private final ShipBlockResidency<ServerLevel> blockResidency = new ShipBlockResidency<>(
            new ShipBlockResidency.Tickets<>() {
                @Override
                public void hold(ServerLevel level, ChunkPos centre, int radius) {
                    level.getChunkSource().addRegionTicket(BLOCK_RESIDENCY_TICKET, centre, radius, centre);
                }

                @Override
                public void drop(ServerLevel level, ChunkPos centre, int radius) {
                    level.getChunkSource().removeRegionTicket(BLOCK_RESIDENCY_TICKET, centre, radius, centre);
                }
            });

    /**
     * {@code -Dvoidcraft.vs.worldResidency=false} stops the world half of {@link ShipPhysicsResidency} (the
     * terrain under a hull and ahead of it) while keeping the shipyard half, so a live run can tell the two
     * apart.
     */
    private final boolean worldResidency;

    /**
     * How long a ship may sit in {@code RECONCILING} before Issue #8's non-goal applies: "do not
     * guess unsupported split/merge ownership; fail safely and record the unresolved policy." Ten
     * seconds is long enough for a same-tick identity hint to resolve and short enough that a ship
     * nothing ever resolves does not block indexing or commands forever.
     */
    private static final long RECONCILIATION_DEADLINE_TICKS = 200L;

    /**
     * How long a ship may stay {@code SUSPENDED} before it is presumed gone for good and tombstoned.
     * Valkyrien Skies publishes no disassembly event (ADR-0001, ADR-0005), so Voidcraft cannot tell
     * "unloaded, will return" from "destroyed" at the moment a ship leaves the loaded set; this window
     * is the bound that turns silence into an explicit {@code RETIRED} outcome instead of an
     * unbounded wait. Six hours of real, continuous server uptime — a ship a player is still building
     * is not usually unvisited that long, and a ship that is really gone should not haunt the save
     * file forever.
     */
    private static final long RETENTION_WINDOW_TICKS = 6L * 60L * 60L * 20L;

    /** The file, relative to the world save root, that Issue #8's identity mapping is kept in. */
    private static final Path IDENTITY_FILE_RELATIVE_PATH = Path.of("voidcraft", "ship-identity.bin");

    /**
     * How far outside a ship's own voxel bound an actor may stand and still count as aboard.
     *
     * <p>A crew member stands on a deck rather than inside it, so their position is legitimately
     * just outside the block bound. Three metres covers a player on a hull plate or a ladder without
     * covering one standing on the ground beside a landed ship.
     */
    private static final double ABOARD_MARGIN_METRES = 3.0;

    /**
     * What the physics thread is allowed to see about one ship.
     *
     * <p>An immutable record of immutables plus the bridge, which is the one object designed to be
     * shared. The centre of mass is the value <b>the game thread last observed</b>, which is what
     * ADR-0006 D7 specifies and names a residual error of: after a P8 commit changes the mass
     * distribution it lags the engine's own by at least one bridge round trip. Reading the engine's
     * live {@code PhysShip.centerOfMass} instead would be more current and less correct — it is
     * {@code @Experimental}, ADR-0011 measured it, and it would silently disagree with the centre
     * of mass the game thread composed the wrench about.
     */
    private record PhysicsShipView(
            long engineId,
            DimensionKey dimension,
            ModelPoint centreOfMassInModel,
            ShipPhysicsBridge bridge,
            /**
             * What to stamp an observation with when no actuator frame is pending.
             *
             * <p>ADR-0006 D4 defines {@code sourceTick} as the tick whose committed state produced
             * the frame the observation was integrated under. When there is no such frame the
             * honest answer is the tick that last reconciled this ship — which the game thread knows
             * and the physics thread must not ask for, so it is carried here.
             */
            TickStamp reconciledAt,
            long reconciledFrameVersion,
            AtomicLong collisionMotionGeneration,
            long collisionActiveAtNanos,
            /** The ship's aerodynamics, read only by Issue #599's flight recorder; may be null. */
            DragController aerodynamics) {
    }

    private record DiagnosticForceAt(ModelVector force, ModelPoint at) {
    }

    private final MinecraftServer server;
    private final Map<Long, VsShipRecord> byEngineId = new LinkedHashMap<>();
    // Load events precede P0 discovery; share their early guard with the later lifecycle record.
    private final Map<Long, VsCapitalDragState> capitalDragStates = new LinkedHashMap<>();
    private final Map<ShipKey, VsShipRecord> byKey = new LinkedHashMap<>();
    private final List<ShipLifecycleListener> lifecycleListeners = new ArrayList<>();
    private final List<ShipStructureListener> structureListeners = new ArrayList<>();
    // Null on ordinary servers and between range cases: no extra physics observation work.
    private volatile dev.voidcraft.domain.collision.CollisionObservations collisionObservations;

    public void observeCollisionPhysics(dev.voidcraft.domain.collision.CollisionObservations observations) {
        collisionObservations = observations;
    }

    private final VsCollisionSettings collisionEngine;
    private final CollisionStepRing witnessSteps = new CollisionStepRing(CollisionStepRing.CAPACITY);
    private Set<CollisionDimension> witnessDimensions = Set.of();
    private volatile Map<String, DimensionKey> witnessLevels = Map.of();
    // Only the physics callback reads or writes these clocks; the number of admitted dimensions is fixed.
    private final Map<DimensionKey, Long> witnessDimensionSteps = new HashMap<>();

    public CollisionStepRing collisionWitnessSteps() {
        return witnessSteps;
    }

    public void watchCollisions(Set<CollisionDimension> dimensions) {
        if (!witnessDimensions.equals(dimensions)) {
            var admitted = new HashMap<String, DimensionKey>();
            for (ServerLevel level : server.getAllLevels()) {
                ResourceLocation id = level.dimension().location();
                var key = new DimensionKey(id.getNamespace(), id.getPath());
                if (CollisionDimension.of(key).map(dimensions::contains).orElse(false)) {
                    admitted.put(ValkyrienSkies.api().getDimensionId(level), key);
                }
            }
            witnessLevels = Map.of();
            witnessSteps.clear();
            witnessDimensions = Set.copyOf(dimensions);
            witnessLevels = Map.copyOf(admitted);
        }
    }

    void markCollisionTeleport(ShipHandle ship) {
        VsShipRecord record = byKey.get(ship.ship());
        if (record != null && record.handle().equals(ship)) {
            record.collisionMotionGeneration().incrementAndGet();
        }
    }

    long collisionMotionGeneration(ShipHandle ship) {
        VsShipRecord record = byKey.get(ship.ship());
        return record != null && record.handle().equals(ship) ? record.collisionMotionGeneration().get() : 0;
    }

    DimensionKey collisionDimension(ShipHandle ship) {
        VsShipRecord record = byKey.get(ship.ship());
        return record != null && record.handle().equals(ship) ? record.dimension() : null;
    }

    boolean ownsCollisionCell(ShipHandle ship, ServerLevel level, BlockPos pos) {
        if (blockReadRefusalFor(ship).isPresent()) {
            return false;
        }
        Ship owner = ValkyrienSkies.api().getShipManagingBlock(level, pos);
        return owner != null && owner.getId() == byKey.get(ship.ship()).engineId();
    }

    /** How many times the physics callback has fired; the range's common physics step (#659, #644). */
    public long physicsStep() {
        return physicsFirings.get();
    }

    private final Map<ShipKey, BlockRegion> authoredRegions = new LinkedHashMap<>();
    /** What the commit now running has changed beside its plan, or null when none is. */
    private VsCommitSideEffects sideEffects;
    private BiConsumer<ShipKey, BlockCell> blockReplaced = (ship, cell) -> { };
    private final AtomicReference<List<PhysicsShipView>> physicsViews =
            new AtomicReference<>(List.of());
    private final ConcurrentHashMap<Long, PhysicsForceSnapshot> physicsSnapshots =
            new ConcurrentHashMap<>();
    // Diagnostic only, written on the physics thread and read on the game thread. Bounded by the
    // loaded-ship count exactly as physicsSnapshots is, and one immutable record per ship per
    // callback — the same cost that structure already pays, for the one link of the flight chain
    // that had no observation at all. See FlightProbeSample.
    private final ConcurrentHashMap<Long, FlightProbeSample> flightProbes = new ConcurrentHashMap<>();
    private final AtomicReference<DiagnosticForceAt> diagnosticForceAt = new AtomicReference<>();
    private final AtomicReference<Double> lastPhysTickDeltaSeconds =
            new AtomicReference<>(Double.NaN);
    // ADR-0082 Amendment 2: how many times the physics callback below has fired, for the gate that holds a
    // capital hull's queue drain back until the engine's own step has returned (VsCapitalDragState). The
    // engine fires the callback at the start of every physics step, before any ship's physTick.
    private final AtomicLong physicsFirings = new AtomicLong();

    private final Directory directory = new Directory();
    private final State state = new State();
    private final Locator locator = new Locator();
    private final BlockAccess blocks = new BlockAccess();
    private final Physics physics = new Physics();
    private final Lifecycle lifecycle = new Lifecycle();
    private final Proximity proximity = new Proximity();
    private BiFunction<ServerPlayer, ShipHandle, PlayerInteractionPose> interactionPoses =
            (player, ship) -> PlayerInteractionPose.WORLD;
    private final EntityEffects entityEffects = new EntityEffects();
    private final VsShipTransfer transfers = new VsShipTransfer(new TransferHost());

    private final ShipIdentityStore identityStore;
    private final ShipIdentityRegistry identityRegistry;
    private final long admissionCursor;
    private final ExecutorService persistenceWriter =
            Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "voidcraft-ship-identity-writer");
                thread.setDaemon(true);
                return thread;
            });
    private final ConcurrentLinkedQueue<Runnable> pendingPersistenceCompletions = new ConcurrentLinkedQueue<>();

    /**
     * Whether the physics thread records a {@link FlightProbeSample} for every ship, every step.
     *
     * <p>Read once, because the only thing that can read the probe back is
     * {@code /voidcraftdev inspect flight}, which the composition root wires only under this same
     * flag. Left ungated it was a velocity conversion and an immutable record per loaded ship per
     * physics step on every production server, for a diagnostic none of them could ever show.
     */
    private final boolean flightProbeEnabled;

    /** Issue #599: the step limit past which an actuator frame from a stalled server holds weight only. */
    private final VsActuatorFrameExpiry frameExpiry = VsActuatorFrameExpiry.fromSystemProperties();

    /** Issue #599's physics-step recorder; {@code null} unless {@code -Dvoidcraft.flightTrace=true}. */
    private final VsFlightRecorder flightRecorder =
            VsFlightRecorder.ENABLED ? VsFlightRecorder.fromSystemProperties() : null;
    private static final Logger FLIGHT_TRACE_LOGGER = LoggerFactory.getLogger("voidcraft/flight-trace");

    private RegisteredListener physTickRegistration;
    private RegisteredListener shipLoadRegistration;
    private RegisteredListener shipFrameRegistration;
    private static boolean attachmentsRegistered;
    private long publishedFrameVersions;
    private TickStamp tick = new TickStamp(0L);
    private Predicate<ShipHandle> indexPublicationGate = ignored -> true;
    private Predicate<ShipHandle> transferIndexPublicationGate = ignored -> false;

    private VsShipAdapter(MinecraftServer server, ShipIdentityStore identityStore, ShipIdentitySnapshot loaded,
            boolean worldResidency, boolean flightProbeEnabled) {
        this.server = Objects.requireNonNull(server, "server");
        this.worldResidency = worldResidency;
        this.flightProbeEnabled = flightProbeEnabled;
        this.collisionEngine = VsCollisionSettings.read();
        this.identityStore = Objects.requireNonNull(identityStore, "identityStore");
        this.identityRegistry = new ShipIdentityRegistry(loaded);
        this.admissionCursor = loaded.admissionCursor();
    }

    /**
     * Builds an adapter over a running server, rehydrates Issue #8's persisted ship identity mapping,
     * and subscribes to the physics tick.
     *
     * <p>Call once, on the game thread, after the server has started.
     */
    public static VsShipAdapter attachTo(MinecraftServer server) {
        return attachTo(server, !"false".equalsIgnoreCase(System.getProperty("voidcraft.vs.worldResidency", "true")),
                Boolean.getBoolean("voidcraft.devCommands"));
    }

    /** Registers plain persisted adapter data before any world is loaded. No physics listener is attached. */
    public static synchronized void registerAttachments() {
        if (!attachmentsRegistered) {
            VsCapitalHull.register(ValkyrienSkies.api());
            attachmentsRegistered = true;
        }
    }

    /** Attaches using the world's effective world-residency setting. */
    public static VsShipAdapter attachTo(MinecraftServer server, boolean worldResidency, boolean flightProbeEnabled) {
        Path identityFile = server.getWorldPath(LevelResource.ROOT).resolve(IDENTITY_FILE_RELATIVE_PATH);
        ShipIdentityStore identityStore = new FileShipIdentityStore(identityFile);
        ShipIdentitySnapshot loaded = loadIdentitySnapshot(identityStore, identityFile);

        VsShipAdapter adapter = new VsShipAdapter(server, identityStore, loaded, worldResidency, flightProbeEnabled);
        if (adapter.flightRecorder != null) {
            FLIGHT_TRACE_LOGGER.info("FLIGHTTRACE ON: Issue #599 physics-step recorder enabled"
                    + " (-Dvoidcraft.flightTrace=true)");
        }
        ACTIVE_BY_SERVER.put(server, adapter);
        // The registration is kept, because the engine's emitter holds a strong reference to every
        // listener until it is unregistered. An integrated client starts a second world in the same
        // JVM, so an adapter that never detaches leaves its callback running on the physics thread
        // for the rest of the process — reading the physics views and mailboxes of a world that is
        // gone, against ship ids the new world may reuse. Detaching is the same reasoning
        // stopRuntime already applies to BridgeStationBridge and DevCommandBridge.
        adapter.physTickRegistration = ValkyrienSkies.api().getPhysTickEvent().on((event, handler) ->
                adapter.onPhysicsTick(event.getWorld(), event.getDelta()));
        adapter.shipLoadRegistration = ValkyrienSkies.api().getShipLoadEvent().on((event, handler) ->
                adapter.protectLoadedCapital(event.getShip()));
        adapter.shipFrameRegistration = ValkyrienSkies.api().getTickEndEvent().on((event, handler) ->
                adapter.protectCapitalFrames(event.getWorld()));
        ServerLifecycleEvents.SERVER_STOPPING.register(stoppingServer -> {
            if (stoppingServer == server) {
                ACTIVE_BY_SERVER.remove(server);
                VsCrossingHold.end(server);
                adapter.detachPhysicsListener();
                adapter.flushForShutdown();
            }
        });
        return adapter;
    }

    /**
     * Loads the persisted identity snapshot, treating a corrupt or unreadably-versioned file as a
     * fresh start rather than a boot failure.
     *
     * <p>The architecture invariant is "handle... missing/corrupt mappings", not "refuse to boot on
     * one". A corrupted identity file must not stop the server from starting — every ship still
     * exists in Valkyrien Skies' own save data and will simply be rediscovered under freshly minted
     * keys, which is exactly what happened on every boot before this issue existed. What must not
     * happen is silence: the file is preserved untouched (this method never writes to it) and the
     * failure is logged at error level with the exception, so an operator can see that identity
     * continuity was lost for this boot and why.
     */
    private static ShipIdentitySnapshot loadIdentitySnapshot(ShipIdentityStore identityStore, Path identityFile) {
        try {
            return identityStore.load();
        } catch (CorruptShipIdentityDataException | UnsupportedSchemaVersionException e) {
            LOGGER.error(
                    "Voidcraft ship identity file {} could not be read ({}); starting this boot with no"
                            + " persisted ship identity mapping. Every ship will be rediscovered under a newly"
                            + " minted key. The unreadable file has been left in place for inspection.",
                    identityFile,
                    e.toString(),
                    e);
            return ShipIdentitySnapshot.EMPTY;
        }
    }

    // -----------------------------------------------------------------
    // Ports
    // -----------------------------------------------------------------

    public ShipDirectory directory() {
        return directory;
    }

    public ShipStatePort state() {
        return state;
    }

    public ShipTransferPort transfers() { return transfers; }

    /**
     * Developer fixture only (Issue #39's {@code planet park}): moves a ship within her own dimension to a pose, with
     * the given velocities, by the same qualified native route a transfer uses. Not a gameplay movement path.
     */
    public void placeForFixture(ShipHandle handle, Motion target) {
        VsShipRecord record = byKey.get(handle.ship());
        if (record == null || !record.handle().equals(handle) || record.transferOwned()
                || !record.dimension().equals(target.frame().dimension())) {
            throw new IllegalStateException("fixture placement needs the current incarnation in its own dimension");
        }
        ServerLevel level = levelOf(record.dimension());
        if (level == null) { throw new IllegalStateException("ship dimension is not loaded"); }
        server.getCommands().performPrefixedCommand(
                server.createCommandSourceStack().withLevel(level).withPermission(4).withSuppressedOutput(),
                VsTransferCommand.encode(record.engineId(), target));
    }

    /** The journal half of the transfer ids Issue #745's developer relocations fence a ship under. */
    private static final UUID DEVELOPER_RELOCATION = UUID.nameUUIDFromBytes(
            "voidcraft/dev-relocation".getBytes(java.nio.charset.StandardCharsets.UTF_8));
    /** The fence each developer relocation holds, by ship; server thread only. */
    private final Map<ShipKey, dev.voidcraft.model.planet.PlanetTransfer.Id> developerRelocations = new HashMap<>();
    /** ADR-0170 Amendment 1: hulls held still for their crew, and the velocity each had when she was held. */
    private final Map<ShipKey, Vector3d[]> crewHolds = new HashMap<>();
    private long developerRelocationSequence;

    /**
     * Developer fixture only (Issue #745's {@code ship space}): fences a ship as a planet transfer does (RECONCILING,
     * a new epoch, held from the ordinary lifecycle) and moves her to a pose in any loaded dimension by the same
     * qualified native route, the command run with the destination level as its source. Not a gameplay movement
     * path: there is no journal, so a crash mid-move is not recovered. The momentum repair a transfer arms is not
     * armed: the engine rebuilds the body at rest, which is what a caller asking for zero velocity wants. The caller
     * calls {@link #settleDeveloperRelocation} each tick until it answers, and re-places any crew itself.
     *
     * @return the fenced incarnation, which {@link #settleDeveloperRelocation} takes
     * @throws IllegalStateException when the handle is stale, the ship is not available, she is held by a transfer, or
     *     the destination level is not loaded; nothing is fenced then
     */
    public ShipHandle beginDeveloperRelocation(ShipHandle handle, Motion target) {
        return beginFencedMove(handle, target, DEVELOPER_RELOCATION, "dev relocation");
    }

    /** The journal half of the transfer ids Issue #43's warp moves fence a ship under. */
    private static final UUID WARP_MOVE = UUID.nameUUIDFromBytes(
            "voidcraft/warp-move".getBytes(java.nio.charset.StandardCharsets.UTF_8));

    /**
     * Issue #43, ADR-0171 D2: fences a ship and moves her within {@code voidcraft:space} to a pose, with the given
     * velocities, by the qualified native route a transfer uses: into her subspace-corridor slot at ENGAGE, or to her
     * lane point at drop-out. One call is one move; the warp runtime enters it only after the journal entry naming it
     * is durable, and {@link #settleWarpMove} resumes her once the engine holds her there. The engine rebuilds the body
     * at the velocities given.
     *
     * @return the fenced incarnation, which {@link #settleWarpMove} takes
     * @throws IllegalStateException when the handle is stale, she is held by a transfer, or the level is not loaded;
     *     nothing is fenced then
     */
    public ShipHandle beginWarpMove(ShipHandle handle, Motion target) {
        return beginFencedMove(handle, target, WARP_MOVE, "warp move");
    }

    /**
     * Resumes a ship {@link #beginWarpMove} fenced, once the engine holds her in {@code expected} and her indexes are
     * ready.
     *
     * @return her frame once she is ACTIVE again; empty while the engine is still placing her
     */
    public Optional<ShipFrame> settleWarpMove(ShipHandle fenced, DimensionKey expected) {
        return settleDeveloperRelocation(fenced, expected, false);
    }

    /**
     * @param ship a ship
     * @return whether a warp move or developer relocation holds her fenced now
     */
    public boolean fencedForMove(ShipKey ship) {
        return developerRelocations.containsKey(ship);
    }

    /**
     * Holds a ship still, or lets her go (Issue #43: a hull spinning up and in transit is not integrated). {@code
     * setStatic} is on the public {@code ServerShip} API: a static body is not moved by gravity, contact or force.
     *
     * @param ship the ship
     * @param still whether to hold her
     * @return whether the engine has that ship loaded
     */
    public boolean holdStill(ShipKey ship, boolean still) {
        VsShipRecord record = byKey.get(ship);
        if (record == null) {
            return false;
        }
        LoadedServerShip engine = engineShipOf(record);
        if (engine == null) {
            return false;
        }
        if (engine.isStatic() != still) {
            engine.setStatic(still);
        }
        return true;
    }

    private ShipHandle beginFencedMove(ShipHandle handle, Motion target, UUID namespace, String label) {
        VsShipRecord record = byKey.get(handle.ship());
        if (record == null || !record.handle().equals(handle) || record.transferOwned()
                || developerRelocations.containsKey(record.key())) {
            throw new IllegalStateException("developer relocation needs the current incarnation, not a fenced one");
        }
        ServerLevel level = levelOf(target.frame().dimension());
        if (level == null) { throw new IllegalStateException("destination dimension is not loaded"); }
        var id = new dev.voidcraft.model.planet.PlanetTransfer.Id(namespace, ++developerRelocationSequence);
        // Throws, fencing nothing, unless she is ACTIVE or DISCOVERED.
        publish(record.fenceTransfer(id, handle, handle.epoch(), tick));
        developerRelocations.put(record.key(), id);
        DimensionKey from = record.dimension();
        long started = System.nanoTime();
        // Whether or not the command throws, the fence stands until settle resumes her where the engine has her.
        server.getCommands().performPrefixedCommand(
                server.createCommandSourceStack().withLevel(level).withPermission(4).withSuppressedOutput(),
                VsTransferCommand.encode(record.engineId(), target));
        LOGGER.info("{} ship={} from={} to={} anchor={} elapsedNanos={}", label, record.key(), from,
                target.frame().dimension(), target.frame().worldAnchor(), System.nanoTime() - started);
        return record.handle();
    }

    /**
     * Resumes a ship {@link #beginDeveloperRelocation} fenced, once the engine holds her in {@code expected} (or, when
     * {@code anyDimension}, wherever it holds her) and her indexes are ready, exactly as a transfer's resume does.
     *
     * @return her frame once she is ACTIVE again; empty while she is still on her way or her indexes are not ready
     * @throws IllegalStateException when {@code fenced} is not a developer relocation's current fence
     */
    public Optional<ShipFrame> settleDeveloperRelocation(ShipHandle fenced, DimensionKey expected,
            boolean anyDimension) {
        VsShipRecord record = byKey.get(fenced.ship());
        var id = developerRelocations.get(fenced.ship());
        if (record == null || id == null || !record.handle().equals(fenced)) {
            throw new IllegalStateException("no developer relocation holds " + fenced);
        }
        LoadedServerShip ship = engineShipOf(record);
        if (ship == null) { return Optional.empty(); }
        DimensionKey actual = dimensionKeyOf(ship.getChunkClaimDimension());
        if (!anyDimension && !actual.equals(expected)) { return Optional.empty(); }
        record.observeDimension(actual, tick).ifPresent(this::publish);
        var resumed = record.resumeTransfer(id, fenced, actual, transferIndexPublicationGate.test(fenced), tick);
        if (resumed.isEmpty()) { return Optional.empty(); }
        publish(resumed.orElseThrow());
        developerRelocations.remove(record.key());
        LOGGER.info("dev relocation ship={} resumed in {} as {}", record.key(), actual, record.handle());
        return VsConversions.frameOf(record.handle(), actual, ship.getTransform()).value();
    }

    /**
     * Holds a ship still for her crew, or lets her go (ADR-0170 Amendment 1). A crossing places each player aboard at
     * the hull's arrived pose, but the player's client then shows a loading screen while it changes dimension and
     * moves nobody; a hull that arrived at 200 m/s was a kilometre away when her crew's clients came back. While a
     * player she carries is still changing dimension, and until her artificial gravity holds them, she is held at
     * rest: her own pose with zero velocity, through the same qualified teleport route as the crossing, and then
     * {@code setStatic}, on the public {@code ServerShip} API, so that nothing integrates her. Holding her static
     * alone was tried live: the engine kept reporting her 180 m/s, her crew's clients drew her moving, and her field
     * never took one of them. Let go, she stays at rest: a crossing that carries players delivers her at rest
     * (ADR-0170 Amendment 1, A3), where one with nobody aboard keeps ADR-0163 D4's velocity.
     *
     * @param ship the ship, by key: the crossing gives her a new epoch while she is held
     * @param still whether to hold her
     * @return whether the engine has her loaded, so the request was applied
     */
    public boolean holdForCrew(ShipKey ship, boolean still) {
        VsShipRecord record = byKey.get(Objects.requireNonNull(ship, "ship"));
        LoadedServerShip engine = record == null ? null : engineShipOf(record);
        if (engine == null) { return false; }
        if (still) {
            if (!crewHolds.containsKey(ship)) {
                crewHolds.put(ship, new Vector3d[] {new Vector3d(engine.getVelocity()),
                        new Vector3d(engine.getAngularVelocity())});
            }
            boolean stopped = teleportInPlace(record, engine, WorldVector.ZERO, WorldVector.ZERO);
            engine.setStatic(true);
            LOGGER.info("planet crew hold ship={} held at rest={} velocity={} omega={}", ship, stopped,
                    crewHolds.get(ship)[0], crewHolds.get(ship)[1]);
            return true;
        }
        Vector3d[] held = crewHolds.remove(ship);
        engine.setStatic(false);
        // Let go at rest. Given back in one step (live: 180 m/s through the teleport route), her velocity left both
        // players behind within ten seconds, their field's hold lost with their clients' reports; the Helm's hover
        // would have damped it within seconds anyway.
        LOGGER.info("planet crew hold ship={} let go at rest (arrived with velocity={})", ship,
                held == null ? "none" : held[0]);
        return true;
    }

    /** Her own pose, with the given velocities, through the qualified teleport route; false when it cannot be read. */
    private boolean teleportInPlace(VsShipRecord record, LoadedServerShip engine, WorldVector linear,
            WorldVector angular) {
        DimensionKey dimension = dimensionKeyOf(engine.getChunkClaimDimension());
        ServerLevel level = levelOf(dimension);
        var frame = VsConversions.frameOf(record.handle(), dimension, engine.getTransform());
        if (level == null || !frame.isAvailable()) { return false; }
        server.getCommands().performPrefixedCommand(
                server.createCommandSourceStack().withLevel(level).withPermission(4).withSuppressedOutput(),
                VsTransferCommand.encode(record.engineId(), new Motion(frame.orElseThrow(), linear, angular)));
        return true;
    }

    /** Transfer indexes require explicit rebuilt-epoch evidence; the normal no-discovery-job gate is insufficient. */
    public void setTransferIndexPublicationGate(Predicate<ShipHandle> gate) {
        transferIndexPublicationGate = Objects.requireNonNull(gate, "gate");
    }

    public ShipLocatorPort locator() {
        return locator;
    }

    public ShipBlockPort blocks() {
        return blocks;
    }

    public ShipPhysicsPort physics() {
        return physics;
    }

    public ShipLifecyclePort lifecycle() {
        return lifecycle;
    }

    public ShipProximityPort proximity() {
        return proximity;
    }

    /** Wires the server's local held-player authorization source; queried afresh on every reach check. */
    public void setPlayerInteractionPoses(BiFunction<ServerPlayer, ShipHandle, PlayerInteractionPose> source) {
        interactionPoses = Objects.requireNonNull(source, "source");
    }

    /**
     * Minecraft's final block-use distance check, in the frame of the target ship for validated held crew.
     * Ordinary world, unmanaged ship and unheld-player checks retain the engine's original distance.
     */
    public static double useItemDistanceSquared(ServerPlayer player, double x, double y, double z,
            java.util.function.DoubleSupplier ordinaryDistance) {
        ServerLevel level = player.serverLevel();
        if (!level.getServer().isSameThread()) {
            return ordinaryDistance.getAsDouble();
        }
        VsShipAdapter adapter = ACTIVE_BY_SERVER.get(level.getServer());
        Ship managed = ValkyrienSkies.api().getShipManagingBlock(level, BlockPos.containing(x, y, z));
        if (adapter == null || managed == null) {
            return ordinaryDistance.getAsDouble();
        }
        VsShipRecord record = adapter.byEngineId.get(managed.getId());
        if (record == null) {
            return ordinaryDistance.getAsDouble();
        }
        PlayerInteractionPose pose = adapter.interactionPoses.apply(player, record.handle());
        ResourceLocation dimension = level.dimension().location();
        if (pose.held() && (record.state() != ShipLifecycleState.ACTIVE
                || !record.dimension().equals(new DimensionKey(dimension.getNamespace(), dimension.getPath())))) {
            return Double.POSITIVE_INFINITY;
        }
        return pose.useDistanceSquared(new ModelPoint(x, y, z), ordinaryDistance);
    }

    /** Server entity access for Issue #30, still behind the Voidcraft-owned Ship API boundary. */
    public DecompressionEntityPort entityEffects() {
        return entityEffects;
    }

    // -----------------------------------------------------------------
    // Tick driving
    // -----------------------------------------------------------------

    public TickStamp tick() {
        return tick;
    }

    public void beginTick(long serverTick) {
        this.tick = new TickStamp(serverTick);
        publishAuthoredRegions();
    }

    /** Installs the real index-publication predicate before the first lifecycle reconciliation. */
    public void setIndexPublicationGate(Predicate<ShipHandle> gate) {
        indexPublicationGate = Objects.requireNonNull(gate, "gate");
    }

    /** Receives exact block replacements, including successful ordinary Ship API repair plans. */
    public void onBlockReplacement(BiConsumer<ShipKey, BlockCell> listener) {
        blockReplaced = Objects.requireNonNull(listener, "listener");
    }

    /** Platform hook for any successful server-authored block state mutation. */
    public static void observeAuthoredBlockChange(ServerLevel level, BlockPos position, boolean replacedType) {
        Objects.requireNonNull(level, "level");
        Objects.requireNonNull(position, "position");
        if (!level.getServer().isSameThread()) {
            return;
        }
        VsShipAdapter adapter = ACTIVE_BY_SERVER.get(level.getServer());
        if (adapter != null) {
            adapter.queueAuthoredCell(level, position, replacedType);
        }
    }

    /**
     * Runs a server block-state projection without treating the projection as an authored
     * structural edit.
     *
     * <p>Door openness is component truth projected to a client-visible block property. It must
     * not feed the authored-block observer back into discovery and atmosphere topology; the
     * component event already is the authoritative invalidation. The guard is thread-local and
     * depth-counted so nested projections restore the caller's state even when Minecraft throws.
     *
     * @param mutation the game-thread block-state mutation
     */
    public static void runProjectedStateMutation(Runnable mutation) {
        Objects.requireNonNull(mutation, "mutation");
        int depth = PROJECTED_STATE_MUTATION_DEPTH.get();
        PROJECTED_STATE_MUTATION_DEPTH.set(depth + 1);
        try {
            mutation.run();
        } finally {
            if (depth == 0) {
                PROJECTED_STATE_MUTATION_DEPTH.remove();
            } else {
                PROJECTED_STATE_MUTATION_DEPTH.set(depth);
            }
        }
    }

    public long nextFrameVersion() {
        return ++publishedFrameVersions;
    }

    /**
     * Marks a ship Voidcraft has just deleted through the engine's own command (Issue #315), once the engine confirms
     * it holds no ship of that id at all, loaded or not. The ship then leaves the loaded set as any unloaded ship does
     * (QUIESCING, SUSPENDED once her mapping is written) and is retired on the next sweep instead of after
     * {@link #RETENTION_WINDOW_TICKS}: Valkyrien Skies publishes no deletion event, and the window exists only because
     * an unloaded ship may come back, which a deleted one cannot.
     *
     * @param engineId the engine id Voidcraft deleted
     * @return whether the adapter tracked that ship and the engine no longer has it; false leaves her on the window
     */
    public boolean retireDeleted(long engineId) {
        VsShipRecord record = byEngineId.get(engineId);
        ServerShipWorld shipWorld = serverShipWorld();
        if (record == null || shipWorld == null) {
            return false;
        }
        for (var ship : shipWorld.getAllShips()) {
            if (ship.getId() == engineId) {
                return false;
            }
        }
        record.markDeletedThroughEngine();
        return true;
    }

    /**
     * Issue #999: every ship the engine holds but has not loaded, read from the transform it keeps in memory for her.
     * Loads, tickets and changes nothing; a far hull of a dormant ship is drawn where she was left.
     *
     * @return the dormant ships, in no order
     */
    public List<VsDormantHull> dormantHulls() {
        ServerShipWorld shipWorld = serverShipWorld();
        if (shipWorld == null) {
            return List.of();
        }
        Set<Long> loaded = new java.util.HashSet<>();
        for (LoadedServerShip ship : shipWorld.getLoadedShips()) {
            loaded.add(ship.getId());
        }
        List<VsDormantHull> hulls = new ArrayList<>();
        for (ServerShip ship : shipWorld.getAllShips()) {
            AABBic box = ship.getShipAABB();
            if (loaded.contains(ship.getId()) || box == null || box.maxX() <= box.minX() || box.maxY() <= box.minY()
                    || box.maxZ() <= box.minZ()) {
                continue;
            }
            VsShipRecord record = byEngineId.get(ship.getId());
            VsDormantHull.of(ship.getId(), record == null ? null : record.handle(),
                    dimensionKeyOf(ship.getChunkClaimDimension()), ship.getTransform().getPosition(),
                    ship.getTransform().getPositionInModel(), ship.getTransform().getRotation(),
                    BlockRegion.between(new BlockCell(box.minX(), box.minY(), box.minZ()),
                            new BlockCell(box.maxX() - 1, box.maxY() - 1, box.maxZ() - 1))).ifPresent(hulls::add);
        }
        return hulls;
    }

    /** The handle Voidcraft minted for an engine ship id, if it has one. */
    public Optional<ShipHandle> handleForEngineId(long engineId) {
        VsShipRecord record = byEngineId.get(engineId);
        return record == null ? Optional.empty() : Optional.of(record.handle());
    }

    /**
     * The engine ship id behind a Voidcraft key, if the adapter is tracking one.
     *
     * <p>The inverse of {@link #handleForEngineId}, and the only supported way out of the mapping
     * ADR-0006 D1 keeps behind this adapter. It exists because a <i>client</i> identifies a ship by
     * the engine's id and must not be told a {@code ShipKey}: {@code ShipKey}'s own contract says
     * it is not a client-facing identifier. A composition root that needs to address a client's
     * copy of a ship therefore asks here rather than inventing a second mapping — and gets a bare
     * {@code long}, so no Valkyrien Skies type crosses the boundary.
     *
     * @param ship the Voidcraft key
     * @return the engine id, empty when this adapter is not tracking that ship
     */
    public Optional<Long> engineIdFor(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        VsShipRecord record = byKey.get(ship);
        return record == null ? Optional.empty() : Optional.of(record.engineId());
    }

    /**
     * The native binding a ship is saved under ({@code vs-2.4.11/<engine id>}), read from the persisted identity map,
     * so a recovery can read her saved pose with {@link VsSavedTransfer} while the engine has not loaded her (Issue
     * #43: after a restart Valkyrien Skies loads a ship only while a player is near her or her chunks hold tickets).
     *
     * @param ship the Voidcraft key
     * @return her binding, when the identity map holds her
     */
    public Optional<String> savedBindingOf(ShipKey ship) {
        return identityRegistry.engineIdOf(ship).map(id -> VsSavedTransfer.BINDING + id);
    }

    /**
     * @param ship the Voidcraft key
     * @return the engine id she is saved under in the persisted identity map, loaded or not
     */
    public Optional<Long> savedEngineIdOf(ShipKey ship) {
        return identityRegistry.engineIdOf(Objects.requireNonNull(ship, "ship"));
    }

    /**
     * Every engine id the world has, loaded or not. A ship the assembler just created is in this set before it is
     * loaded, which is the set {@link #loadedEngineIds()} reads.
     *
     * @return those ids
     */
    public Set<Long> knownEngineIds() {
        return engineIds().orElse(Set.of());
    }

    /**
     * Every engine id the world has, loaded or not, or nothing when the engine's ship world is not there to ask (the
     * server starting or stopping). Unlike {@link #knownEngineIds()}, an engine that cannot be asked is not read as one
     * that holds no ship: what decides a ship is gone must take that as unknown (review, 2026-12-28).
     *
     * @return those ids, empty when the engine cannot be asked
     */
    public Optional<Set<Long>> engineIds() {
        ServerShipWorld shipWorld = serverShipWorld();
        if (shipWorld == null) {
            return Optional.empty();
        }
        Set<Long> ids = new java.util.HashSet<>();
        for (ServerShip ship : shipWorld.getAllShips()) {
            ids.add(ship.getId());
        }
        return Optional.of(Set.copyOf(ids));
    }

    /** @return the engine ids Valkyrien Skies currently has loaded */
    public Set<Long> loadedEngineIds() {
        ServerShipWorld shipWorld = serverShipWorld();
        if (shipWorld == null) {
            return Set.of();
        }
        Set<Long> ids = new java.util.HashSet<>();
        for (LoadedServerShip ship : shipWorld.getLoadedShips()) {
            ids.add(ship.getId());
        }
        return Set.copyOf(ids);
    }

    /**
     * @param engineId a Valkyrien Skies id
     * @return the ship key bound to it, when this adapter is tracking that ship
     */
    public Optional<ShipKey> shipKeyForEngine(long engineId) {
        VsShipRecord record = byEngineId.get(engineId);
        return record == null ? Optional.empty() : Optional.of(record.key());
    }

    /**
     * The name the engine keeps for a loaded ship (its slug), for the ship computer to say which ship it is
     * (ADR-0141). Read only: Voidcraft's own builds give slugs that other systems find ships by (ADR-0111's vessel
     * labels, a match's prefix), so the computer never writes one.
     *
     * @param ship the Voidcraft key
     * @return the slug, empty when the ship is not loaded or the engine holds none
     */
    public Optional<String> nameOf(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        VsShipRecord record = byKey.get(ship);
        LoadedServerShip loaded = record == null ? null : engineShipOf(record);
        return loaded == null ? Optional.empty() : Optional.ofNullable(loaded.getSlug());
    }

    /**
     * The active ship a player is aboard, for Issue #161's HUD entitlement.
     *
     * <p>Candidates come from the same three questions, in the same order, that the client's
     * {@code VsClientShipTransforms.shipCarrying} asks — mounted on, managed by, then any ship whose
     * world volume contains the player — so the server never sends alerts for a ship other than the
     * one that player's own HUD would draw. But the client may guess and the server may not: the
     * third question is a loose world-space box, which a player in a small craft inside a larger
     * hull's box, or in a shuttle in a carrier's bay, would satisfy for the wrong ship. So every
     * candidate must also pass the membership rule the station proximity check already applies:
     * the player, converted into that ship's own model space, lies within its voxel bound inflated
     * by {@link #ABOARD_MARGIN_METRES}. A player the rule rejects for every candidate is aboard
     * nothing. Of several world-volume candidates that pass, the one with the smallest voxel bound
     * is the answer, as it is on the client: an Endeavour beside the USS Cosco stands inside the
     * Cosco's bound, and a player on the Endeavour's deck is aboard the Endeavour.
     *
     * <p>Valkyrien Skies' own collision code says that box is sometimes too small on a ship that was
     * just created, so a player standing at the transform is not in it. When the box misses, ships
     * in the same dimension are tested from the transform and the voxel bound. That read is one
     * position per ship, and the voxel test runs only for a ship the player could actually reach.
     *
     * @param player the player
     * @return the ship's key, empty when the player is aboard no active ship
     */
    public Optional<ShipKey> shipCarrying(ServerPlayer player) {
        return aboard(player, null);
    }

    /** Find the closest carrier and, when requested, collect every match during the same scan. */
    private Optional<ShipKey> aboard(ServerPlayer player, Map<ShipKey, Double> volumes) {
        Objects.requireNonNull(player, "player");
        ShipKey mounted = null;
        WorldPoint position = new WorldPoint(player.getX(), player.getY(), player.getZ());
        for (Ship certain : new Ship[] {ValkyrienSkies.api().getShipMountedTo(player),
                ValkyrienSkies.getShipManagingEntity(player)}) {
            if (certain != null && aboardVolume(certain, position) >= 0.0) {
                mounted = byEngineId.get(certain.getId()).handle().ship();
                if (volumes == null) {
                    return Optional.of(mounted);
                }
                break;
            }
        }
        Ship tightest = null;
        double smallest = Double.POSITIVE_INFINITY;
        net.minecraft.world.phys.AABB body = player.getBoundingBox().inflate(ABOARD_MARGIN_METRES);
        for (Ship intersecting : ValkyrienSkies.getShipsIntersecting(player.level(),
                new AABBd(body.minX, body.minY, body.minZ, body.maxX, body.maxY, body.maxZ))) {
            double volume = aboardVolume(intersecting, position);
            if (volumes != null && volume >= 0.0) {
                volumes.put(byEngineId.get(intersecting.getId()).handle().ship(), volume);
            }
            if (volume >= 0.0 && volume < smallest) {
                smallest = volume;
                tightest = intersecting;
            }
        }
        // Always compare the transform fallback: a just-created shuttle the spatial index missed
        // must still beat a neighbouring capital whose inflated world box already hit.
        Ship byTransform = aboardByTransform(player.serverLevel(), position, volumes);
        if (mounted != null) {
            return Optional.of(mounted);
        }
        if (byTransform != null) {
            double transformVolume = aboardVolume(byTransform, position);
            if (AboardCandidate.tighter(smallest, tightest != null, transformVolume)) {
                tightest = byTransform;
            }
        }
        return tightest == null ? Optional.empty() : Optional.of(byEngineId.get(tightest.getId()).handle().ship());
    }

    /**
     * Every ship {@link #shipCarrying} would accept for a player, the one it answers first. Aboard is one ship, but
     * a field reaches past the ship a player is closest to: somebody on a capital's deck beside a parked shuttle is
     * aboard the shuttle by that rule, and in the capital's gravity.
     *
     * @param player the player
     * @return the ships' keys, the smallest voxel bound first
     */
    public List<ShipKey> shipsCarrying(ServerPlayer player) {
        Map<ShipKey, Double> volumes = new LinkedHashMap<>();
        Optional<ShipKey> closest = aboard(player, volumes);
        if (closest.isEmpty()) {
            return List.of();
        }
        volumes.remove(closest.get());
        List<ShipKey> all = new ArrayList<>();
        all.add(closest.get());
        volumes.entrySet().stream().sorted(Map.Entry.comparingByValue()).map(Map.Entry::getKey).forEach(all::add);
        return List.copyOf(all);
    }

    /**
     * A ship the spatial index missed whose transform still puts this point inside its voxel bound.
     *
     * @param level the player's level
     * @param position the player's feet
     * @param volumes all carriers to date, or null when only the closest matters
     * @return the tightest such ship, or null
     */
    private Ship aboardByTransform(ServerLevel level, WorldPoint position, Map<ShipKey, Double> volumes) {
        ServerShipWorld shipWorld = serverShipWorld();
        if (shipWorld == null) {
            return null;
        }
        String dimension = ValkyrienSkies.api().getDimensionId(level);
        Ship tightest = null;
        double smallest = Double.POSITIVE_INFINITY;
        for (ServerShip ship : shipWorld.getAllShips()) {
            if (!dimension.equals(ship.getChunkClaimDimension()) || !nearTransform(ship, position)) {
                continue;
            }
            double volume = aboardVolume(ship, position);
            if (volumes != null && volume >= 0.0) {
                volumes.put(byEngineId.get(ship.getId()).handle().ship(), volume);
            }
            if (volume >= 0.0 && volume < smallest) {
                smallest = volume;
                tightest = ship;
            }
        }
        return tightest;
    }

    /**
     * Whether the point is inside the sphere that contains the voxel bound after the ship's rotation.
     * A ship farther away cannot pass {@link #aboardVolume}.
     */
    private static boolean nearTransform(Ship ship, WorldPoint position) {
        AABBic voxels = ship.getShipAABB();
        Vector3dc world = ship.getTransform().getPosition();
        Vector3dc model = ship.getTransform().getPositionInModel();
        if (voxels == null || world == null || model == null) {
            return false;
        }
        double reachX = Math.max(Math.abs(model.x() - voxels.minX()),
                Math.abs(model.x() - (voxels.maxX() + 1))) + ABOARD_MARGIN_METRES;
        double reachY = Math.max(Math.abs(model.y() - voxels.minY()),
                Math.abs(model.y() - (voxels.maxY() + 1))) + ABOARD_MARGIN_METRES;
        double reachZ = Math.max(Math.abs(model.z() - voxels.minZ()),
                Math.abs(model.z() - (voxels.maxZ() + 1))) + ABOARD_MARGIN_METRES;
        double dx = world.x() - position.x();
        double dy = world.y() - position.y();
        double dz = world.z() - position.z();
        return dx * dx + dy * dy + dz * dz <= reachX * reachX + reachY * reachY + reachZ * reachZ;
    }

    /**
     * The active ship whose seat a player rides, for ADR-0148's occupancy: a seat is certain, whatever the player's
     * body overlaps.
     *
     * @param player the player
     * @return the ship's key, empty when the player rides no seat on an active ship
     */
    public Optional<ShipKey> shipMountedBy(ServerPlayer player) {
        Objects.requireNonNull(player, "player");
        Ship mounted = ValkyrienSkies.api().getShipMountedTo(player);
        if (mounted == null) {
            return Optional.empty();
        }
        VsShipRecord managed = byEngineId.get(mounted.getId());
        return managed == null ? Optional.empty() : Optional.of(managed.handle().ship());
    }

    /**
     * The mobs a ship carries: those standing on her deck (or riding something that does) and those in her seats. A
     * mob on the ground beside a landed hull, or in the air near her, is not one: nothing couples it to her.
     *
     * @param ship the ship
     * @return the living mobs aboard, empty for a ship that is not active and loaded
     */
    public List<Mob> mobsAboard(ShipKey ship) {
        VsShipRecord record = byKey.get(Objects.requireNonNull(ship, "ship"));
        LoadedServerShip loaded = record == null || record.state() != ShipLifecycleState.ACTIVE ? null
                : engineShipOf(record);
        ServerLevel level = record == null ? null : levelOf(record.dimension());
        if (loaded == null || level == null) {
            return List.of();
        }
        var box = loaded.getWorldAABB();
        return level.getEntitiesOfClass(Mob.class, new AABB(box.minX(), box.minY(), box.minZ(), box.maxX(),
                box.maxY(), box.maxZ()).inflate(ABOARD_MARGIN_METRES), mob -> {
                    if (!mob.isAlive()) {
                        return false;
                    }
                    Ship seated = ValkyrienSkies.api().getShipMountedTo(mob);
                    return seated != null ? seated.getId() == record.engineId()
                            : VsEntityDragging.carrier(mob.getRootVehicle()).equals(OptionalLong.of(record.engineId()));
                });
    }

    /**
     * Whether a block position lies in Valkyrien Skies' shipyard: where every ship's blocks are stored. A breach field
     * block (ADR-0148) asks this when no live ship owns it, to tell "the ship is still loading" (wait) from "not on a
     * ship at all" (remove it).
     *
     * @param level the level
     * @param pos the block
     * @return true in a shipyard chunk
     */
    public boolean inShipyard(net.minecraft.server.level.ServerLevel level, net.minecraft.core.BlockPos pos) {
        return ValkyrienSkies.api().isChunkInShipyard(level, pos.getX() >> 4, pos.getZ() >> 4);
    }

    /**
     * ADR-0107 D6: whether a player's box, moved {@code margin} metres in any of the six world
     * directions, touches a ship's blocks. The server's mirror of the client's weightless contact
     * probe: ship blocks live in the shipyard, so the box is taken into each nearby ship's frame (the
     * axis-aligned bound of its transformed corners) and the level is asked about the shipyard
     * cells there. A review found the drift check counting only world blocks and "aboard", so an
     * honest player pushing off the outside of a hull was rewound for it.
     *
     * @param player the player
     * @param margin how close counts as touching, metres
     * @return whether they touch any ship's blocks
     */
    public boolean touchesShip(ServerPlayer player, double margin) {
        Objects.requireNonNull(player, "player");
        net.minecraft.world.phys.AABB box = player.getBoundingBox().inflate(margin);
        org.joml.primitives.AABBd query = new org.joml.primitives.AABBd(
                box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ);
        for (Ship ship : ValkyrienSkies.getShipsIntersecting(player.level(), query)) {
            org.joml.Matrix4dc worldToShip = ship.getTransform().getWorldToShip();
            org.joml.Vector3d corner = new org.joml.Vector3d();
            double minX = Double.POSITIVE_INFINITY;
            double minY = Double.POSITIVE_INFINITY;
            double minZ = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY;
            double maxY = Double.NEGATIVE_INFINITY;
            double maxZ = Double.NEGATIVE_INFINITY;
            for (int i = 0; i < 8; i++) {
                worldToShip.transformPosition(corner.set((i & 1) == 0 ? box.minX : box.maxX,
                        (i & 2) == 0 ? box.minY : box.maxY, (i & 4) == 0 ? box.minZ : box.maxZ));
                minX = Math.min(minX, corner.x);
                minY = Math.min(minY, corner.y);
                minZ = Math.min(minZ, corner.z);
                maxX = Math.max(maxX, corner.x);
                maxY = Math.max(maxY, corner.y);
                maxZ = Math.max(maxZ, corner.z);
            }
            if (!player.level().noCollision(new net.minecraft.world.phys.AABB(minX, minY, minZ, maxX, maxY, maxZ))) {
                return true;
            }
        }
        return false;
    }

    /**
     * ADR-0107 D2: whether the player stands inside the voxel bound of a ship this adapter does not
     * yet treat as active — one still loading, assembling, or reconciling. A review found such a
     * crew read as "not aboard", which in space is vacuum, so they could die in the seconds a hull
     * takes to load after a login.
     *
     * @param player the player
     * @return whether a not-yet-active ship's bound holds them
     */
    public boolean insidePendingShip(ServerPlayer player) {
        Objects.requireNonNull(player, "player");
        for (Ship candidate : ValkyrienSkies.getShipsIntersecting(
                player.level(), player.getX(), player.getY(), player.getZ())) {
            VsShipRecord record = byEngineId.get(candidate.getId());
            if (record == null || record.state() != ShipLifecycleState.ACTIVE) {
                return true;
            }
        }
        return false;
    }

    /**
     * The membership rule {@link #shipCarrying} applies to one candidate.
     *
     * @return the candidate's voxel volume when the point is aboard it, or {@code -1} when it is not an
     *     active ship this adapter tracks or the point lies outside its grown voxel bound
     */
    private double aboardVolume(Ship candidate, WorldPoint position) {
        VsShipRecord record = byEngineId.get(candidate.getId());
        if (record == null || record.state() != ShipLifecycleState.ACTIVE) {
            return -1.0;
        }
        AABBic voxels = candidate.getShipAABB();
        ShipResult<ShipFrame> frame =
                VsConversions.frameOf(record.handle(), record.dimension(), candidate.getTransform());
        if (voxels == null || !frame.isAvailable()) {
            return -1.0;
        }
        ModelPoint inModel = frame.orElseThrow().toModel(position);
        if (inModel.x() >= voxels.minX() - ABOARD_MARGIN_METRES
                && inModel.x() <= voxels.maxX() + 1 + ABOARD_MARGIN_METRES
                && inModel.y() >= voxels.minY() - ABOARD_MARGIN_METRES
                && inModel.y() <= voxels.maxY() + 1 + ABOARD_MARGIN_METRES
                && inModel.z() >= voxels.minZ() - ABOARD_MARGIN_METRES
                && inModel.z() <= voxels.maxZ() + 1 + ABOARD_MARGIN_METRES) {
            return (double) (voxels.maxX() - voxels.minX() + 1) * (voxels.maxY() - voxels.minY() + 1)
                    * (voxels.maxZ() - voxels.minZ() + 1);
        }
        return -1.0;
    }

    /**
     * Issue #8's diagnostic surface: why the given key's tracked record last moved.
     *
     * <p>Combined with {@link ShipDirectory#resolve} (the current runtime binding and epoch, i.e.
     * lifecycle version) and {@link ShipDirectory#stateOf} (the lifecycle state), this is what "show
     * the Voidcraft ID, current runtime binding, lifecycle version/state, and last transition cause"
     * means in code. A dedicated diagnostics port was deliberately not added for this: nothing outside
     * this issue's own verification harness consumes it yet, and Ship API D6 line ADR-0006's
     * "preserve extension boundaries without implementing speculative complexity" applies as much to a
     * new port as to a new implementation.
     *
     * @param key the stable identity to inspect
     * @return the reason, or empty if this adapter has no record of the key at all
     */
    public Optional<LifecycleReason> lastTransitionReasonOf(ShipKey key) {
        VsShipRecord record = byKey.get(key);
        return record == null ? Optional.empty() : Optional.of(record.lastTransitionReason());
    }

    /**
     * Issue #11 measurement: the last physics-thread snapshot for this incarnation.
     *
     * <p>Not a Ship API port. The inertia tensor, experimental centre of mass, and sleep flag live
     * here until a gameplay consumer exists. A dedicated port that returned them would be
     * speculative complexity with no Issue #12 caller yet.
     *
     * @param handle the incarnation
     * @return the last snapshot, or empty if the physics thread has not yet observed this ship
     */
    public Optional<PhysicsForceSnapshot> lastPhysicsSnapshot(ShipHandle handle) {
        Objects.requireNonNull(handle, "handle");
        VsShipRecord record = byKey.get(handle.ship());
        if (record == null || !handle.equals(record.handle())) {
            return Optional.empty();
        }
        return Optional.ofNullable(physicsSnapshots.get(record.engineId()));
    }

    /**
     * What the physics thread last did with this ship's actuator frame, and what the body did.
     *
     * <p>The far end of the flight chain, for {@code /voidcraftdev inspect flight} and for the
     * per-tick flight diagnostic. See {@link FlightProbeSample} for why the two velocity readings
     * are a step apart.
     *
     * @param handle the incarnation
     * @return the last sample, or empty if the physics thread has not yet served this ship
     */
    public Optional<FlightProbeSample> lastFlightProbe(ShipHandle handle) {
        Objects.requireNonNull(handle, "handle");
        VsShipRecord record = byKey.get(handle.ship());
        if (record == null || !handle.equals(record.handle())) {
            return Optional.empty();
        }
        return Optional.ofNullable(flightProbes.get(record.engineId()));
    }

    /**
     * Issue #11 measurement: the most recent {@code PhysTickEvent} delta, in the units the event
     * actually carries (seconds, despite a milliseconds docstring).
     *
     * @return the delta, or NaN if no physics tick has run
     */
    public double lastPhysTickDeltaSeconds() {
        Double delta = lastPhysTickDeltaSeconds.get();
        return delta == null ? Double.NaN : delta.doubleValue();
    }

    /**
     * Issue #11 measurement: apply a model-space force at a model-space point on the next physics
     * ticks, <i>in addition to</i> the held wrench. Used to compare {@code applyModelForce} at an
     * offset with the production wrench mapping while the probe still holds a lift wrench. Not a
     * Ship API port. The probe must not put the same force in both channels.
     *
     * <p>Armed only when {@code -Dvoidcraft.force.diagnostic=true}. A gameplay caller without that
     * property is refused rather than silently overlaying a second force on every ship.
     *
     * @param force the force on ship axes, in newtons
     * @param at the model-space application point
     */
    public void armDiagnosticForceAt(ModelVector force, ModelPoint at) {
        if (!Boolean.getBoolean(DIAGNOSTIC_PROPERTY)) {
            throw new IllegalStateException(
                    "diagnostic force-at is measurement-only; set -D" + DIAGNOSTIC_PROPERTY + "=true");
        }
        diagnosticForceAt.set(new DiagnosticForceAt(
                Objects.requireNonNull(force, "force"),
                Objects.requireNonNull(at, "at")));
    }

    /** Stops the diagnostic force-at-position overlay. The held wrench is unaffected. */
    public void clearDiagnosticForceAt() {
        diagnosticForceAt.set(null);
    }

    /**
     * Phase P0: reconcile Voidcraft's records against the engine's loaded set.
     *
     * <p>Three obligations land here, and all three are ADR-mandated rather than convenient:
     *
     * <ul>
     *   <li><b>Scale is refused during P0.</b> ADR-0006 D3 requires the fault to be reported here
     *       "so that the quarantine happens before the tick proceeds to any phase that queries the
     *       locator". A ship must not be observed as {@code ACTIVE} at scale for a whole tick,
     *       because {@code shipManagingChunkAt} has no fault channel and would answer for it.
     *   <li><b>A ship appears as {@code DISCOVERED}, never {@code ACTIVE}.</b> ADR-0002 D4 gates the
     *       promotion on an index build publishing.
     *   <li><b>Departure from the loaded set quiesces.</b> ADR-0005 found no server-side trigger for
     *       this on the qualified release — the fixture stayed loaded with both players two thousand
     *       blocks away — so this path is specified and exercised but is not expected to fire in
     *       production today. It costs nothing when the set never shrinks.
     * </ul>
     */
    public void reconcileLifecycle() {
        drainPersistenceCompletions();
        sweepStaleRecords();

        ServerShipWorld shipWorld = serverShipWorld();
        if (shipWorld == null) {
            return;
        }
        for (VsShipRecord record : byEngineId.values()) {
            record.markUnseen();
        }

        for (LoadedServerShip ship : shipWorld.getLoadedShips()) {
            VsShipRecord record = recordFor(ship);
            record.markSeen();
            record.observeDimension(dimensionKeyOf(ship.getChunkClaimDimension()), tick).ifPresent(this::publish);
            keepBlockRegionResident(ship, record);
            keepPhysicsResident(ship, record);
            qualifyCapitalWorkload(ship, record.capitalDrag());
            disableCapitalAerodynamics(ship, record, physicsFirings::get);
            rememberCapital(ship, record.capitalDrag());

            ShipResult<ShipFrame> frame =
                    VsConversions.frameOf(record.handle(), record.dimension(), ship.getTransform());
            if (!frame.isAvailable()
                    && frame.fault().orElseThrow().code().faultClass() == FaultClass.FATAL_FOR_SHIP) {
                quarantine(record);
                continue;
            }
            promote(record);
        }
        blockResidency.settle(server.getNextTickTime() - Util.getMillis() >= TIME_TO_SPARE_MILLIS);

        for (VsShipRecord record : List.copyOf(byEngineId.values())) {
            if (!record.seenThisReconciliation()) { record.capitalDrag().workload().forget(); }
            if (!record.seenThisReconciliation() && !record.transferOwned()) {
                releaseWorldResidency(record);
            }
            if (!record.seenThisReconciliation() && record.state() == ShipLifecycleState.ACTIVE) {
                publish(record.transitionTo(
                        ShipLifecycleState.QUIESCING, LifecycleReason.ABSENT_FROM_LOADED_SET, tick));
                // ADR-0003 D7: persistence is enqueued, never performed inline on the server-tick
                // thread. The ship holds its final snapshot in QUIESCING — commands and jobs are
                // already cancelled by the lifecycle fence — until the write this enqueues completes
                // and drainPersistenceCompletions() on a later tick moves it to SUSPENDED or, on
                // failure, to MISSING.
                enqueuePersistenceWrite(record);
            }
        }

        republishPhysicsViews(shipWorld);
        if (flightRecorder != null) {
            flightRecorder.drain(lines -> lines.forEach(FLIGHT_TRACE_LOGGER::info));
        }
        List<VsActuatorFrameExpiry.Episode> stalls = frameExpiry.drainEnded();
        if (!stalls.isEmpty()) {
            LOGGER.warn(VsActuatorFrameExpiry.summary(stalls, engineId -> {
                VsShipRecord stalled = byEngineId.get(engineId);
                return stalled == null ? "an unknown ship" : String.valueOf(stalled.key());
            }, frameExpiry.limitSteps()));
        }
    }

    /**
     * ADR-0082: once a ship's voxel bound reaches the capital size, turns its Valkyrien Skies drag
     * controller off, whose per-physics-step work over the hull's blocks a capital hull cannot
     * afford. Checked each reconciliation until done, so a hull that streams in is caught as its
     * bound grows; one bound read per ship per tick until then.
     *
     * <p>Amendment 2 (Issue #338): after that, each reconciliation looks the controller up again, switches
     * it off again if the engine has replaced it, and empties up to one pass's budget of its block-change
     * queue, which Valkyrien Skies fills for every block change and never empties while the controller is
     * off, once the engine's own in-flight step has returned ({@link VsCapitalDragState}).
     *
     * @param ship the engine's ship
     * @param record Voidcraft's record of it
     * @param physicsFirings how many times the physics callback has fired in all
     * @return whether this call switched a controller off
     */
    static boolean disableCapitalAerodynamics(
            LoadedServerShip ship, VsShipRecord record, LongSupplier physicsFirings) {
        if (!record.capitalDrag().reconcile(ship.getShipAABB(), ship::getDragController, physicsFirings)) {
            return false;
        }
        AABBic voxels = ship.getShipAABB();
        LOGGER.info("ADR-0082: Valkyrien Skies aerodynamics off for {} (engine ship {}), a capital hull"
                + " with bound {} and known workload {} blocks", record.key(), record.engineId(), voxels,
                record.capitalDrag().knownBlocks());
        return true;
    }

    private VsCapitalDragState capitalDragFor(long engineId) {
        return capitalDragStates.computeIfAbsent(engineId,
                id -> VsCapitalDragState.forShip("engine ship " + id));
    }

    /** The public load event is synchronous and precedes the new body's first physics-frame publication. */
    private void protectLoadedCapital(LoadedServerShip ship) {
        ServerShipWorld world = serverShipWorld();
        if (!server.isSameThread() || world == null || world.getLoadedShips().getById(ship.getId()) != ship) {
            return;
        }
        VsCapitalDragState state = capitalDragFor(ship.getId());
        state.workload().changed();
        protectCapital(ship, state);
    }

    /** Retry incomplete legacy loads after new resident sections arrive, before the next frame is published. */
    private void protectCapitalFrames(ServerShipWorld world) {
        if (!server.isSameThread() || world != serverShipWorld()) { return; }
        for (LoadedServerShip ship : world.getLoadedShips()) {
            protectCapital(ship, capitalDragFor(ship.getId()));
        }
        capitalDragStates.keySet().removeIf(id -> !byEngineId.containsKey(id)
                && world.getLoadedShips().getById(id) == null);
    }

    private void protectCapital(LoadedServerShip ship, VsCapitalDragState state) {
        qualifyCapitalWorkload(ship, state);
        if (state.protect(ship.getShipAABB(), ship::getDragController, physicsFirings::get)) {
            LOGGER.info("ADR-0082: protected engine ship {} before physics publication; bound {},"
                    + " known workload {} blocks", ship.getId(), ship.getShipAABB(), state.knownBlocks());
        }
        rememberCapital(ship, state);
    }

    private static void rememberCapital(LoadedServerShip ship, VsCapitalDragState state) {
        if (!state.qualified()) { return; }
        VsCapitalHull saved = ship.getAttachment(VsCapitalHull.class);
        if (saved == null || saved.knownBlocks() < state.knownBlocks()) {
            ship.setAttachment(new VsCapitalHull(state.knownBlocks()));
        }
    }

    private void qualifyCapitalWorkload(LoadedServerShip ship, VsCapitalDragState state) {
        VsCapitalHull saved = ship.getAttachment(VsCapitalHull.class);
        if (saved != null) {
            saved.restore(state);
        }
        AABBic bound = ship.getShipAABB();
        if (state.qualified() || VsCapitalAerodynamics.applies(bound)
                || !VsCapitalAerodynamics.couldReachWorkload(bound) || !state.workload().needsRead(bound)) { return; }
        ServerLevel level = levelOf(dimensionKeyOf(ship.getChunkClaimDimension()));
        if (level == null) { return; }
        List<LevelChunk> residents = new ArrayList<>();
        boolean whole = allActiveColumnsResident(ship, level);
        int columns = 0;
        for (int x = bound.minX() >> 4; x <= (bound.maxX() - 1) >> 4; x++) {
            for (int z = bound.minZ() >> 4; z <= (bound.maxZ() - 1) >> 4; z++) {
                if (columns++ == VsOccupiedBlockCount.MAX_SECTIONS) { break; }
                residents.add(level.getChunkSource().getChunkNow(x, z));
            }
            if (columns >= VsOccupiedBlockCount.MAX_SECTIONS) { break; }
        }
        if (!state.workload().begin(bound, residents, whole)) { return; }
        VsOccupiedBlockCount.Result count = occupiedBlockCount(ship, level, (int) CapitalHullBound.WORKLOAD_BLOCKS);
        state.workload().finish(count);
        state.prepare(count.occupied());
        if (state.qualified()) { state.workload().forget(); }
    }

    private static boolean allActiveColumnsResident(LoadedServerShip ship, ServerLevel level) {
        boolean[] whole = {true};
        ship.getActiveChunksSet().forEach((x, z) -> {
            if (whole[0] && level.getChunkSource().getChunkNow(x, z) == null) { whole[0] = false; }
        });
        return whole[0];
    }

    private static VsOccupiedBlockCount.Result occupiedBlockCount(
            LoadedServerShip ship, ServerLevel level, int stopAt) {
        AABBic box = ship.getShipAABB();
        return VsOccupiedBlockCount.read(box, allActiveColumnsResident(ship, level), stopAt, (x, y, z) -> {
            LevelChunk chunk = level.getChunkSource().getChunkNow(x, z);
            if (chunk == null) { return -1; }
            LevelChunkSection[] sections = chunk.getSections();
            int index = y - level.getMinSection();
            if (index < 0 || index >= sections.length || sections[index] == null) { return -1; }
            LevelChunkSection section = sections[index];
            if (containsEntireSection(box, x, y, z)) {
                int[] count = {0};
                section.getStates().count((block, cells) -> { if (!block.isAir()) { count[0] += cells; } });
                return count[0];
            }
            return countClippedSection(box, x, y, z, (a, b, c) -> !section.getBlockState(a, b, c).isAir());
        });
    }

    /**
     * Force-loads a ship's own block-region chunks in its shipyard dimension, so a
     * {@link ShipBlockPort} read against a just-seen-loaded ship does not race the engine's own,
     * player-proximity-driven chunk loading — see {@link #BLOCK_RESIDENCY_TICKET}.
     *
     * <p>A few square tickets a ship, as wide as her narrow side and in a row along her long one ({@link
     * #chunkTicketTilesFor}): one {@link net.minecraft.server.level.ServerChunkCache#addRegionTicket} call each per
     * tick, however many chunks that spans. One square as wide as her long side held, for a capital hull twice as long
     * as she is wide, half again as many chunks as she has beside her, every one of them ticking.
     *
     * <p>Her chunks and the margin are ticketed before this returns. What she no longer needs is let go of in steps,
     * which {@link ShipBlockResidency#settle} takes once every ship has been asked for.
     */
    private void keepBlockRegionResident(LoadedServerShip ship, VsShipRecord record) {
        ServerLevel level = levelOf(record.dimension());
        if (level == null) {
            return;
        }
        AABBic voxels = ship.getShipAABB();
        if (voxels == null || voxels.maxX() <= voxels.minX() || voxels.maxZ() <= voxels.minZ()) {
            // No known block bound yet. Nothing to keep loaded until a later tick's getShipAABB()
            // answers one — exactly the case BlockAccess#extentOf already refuses with
            // REGION_NOT_RESIDENT.
            return;
        }
        AABBic bound = record.heldRegion(tick.tick()).map(held -> heldBound(voxels, held)).orElse(voxels);
        for (ChunkTicketFootprint tile : chunkTicketTilesFor(bound)) {
            blockResidency.keep(level, tile.centre(), tile.radius());
        }
    }

    /**
     * Keeps what the engine's physics needs of a ship loaded whatever the players are doing
     * ({@link ShipPhysicsResidency}): a ticket at every shipyard chunk her blocks are in, and at every world
     * chunk under her world bound and just ahead of her along her velocity, whether she is moving or at
     * rest. Renewals are spread over {@link ShipPhysicsResidency#RENEW_PERIOD_TICKS}; a chunk new to either
     * set is ticketed at once.
     *
     * <p>The world half once held only while she moved. Live run 6 of the Cosco tour showed what that
     * cost: she flew normally out past the arena's force-loaded chunks, braked to rest (0.0071 m/s), the
     * world half dropped, and from then on every maneuver's wrench was applied to a body the engine no
     * longer integrated, with her velocity kept and her pose frozen. At rest she never counted as moving
     * again, so the tickets that would have freed her never came back.
     */
    private void keepPhysicsResident(LoadedServerShip ship, VsShipRecord record) {
        ServerLevel level = levelOf(record.dimension());
        if (level == null) {
            return;
        }
        long now = tick.tick();
        IShipActiveChunksSet active = ship.getActiveChunksSet();
        boolean changed = active.getSize() != record.activeChunkCount();
        record.activeChunkCount(active.getSize());
        active.forEach((chunkX, chunkZ) -> {
            if (changed || ShipPhysicsResidency.renewsOn(chunkX, chunkZ, now)) {
                ticketPhysics(level, chunkX, chunkZ);
            }
        });
        if (!worldResidency) {
            return;
        }
        Vector3dc velocity = ship.getVelocity();
        AABBdc bound = ship.getWorldAABB();
        ShipPhysicsResidency.Fitted fitted = ShipPhysicsResidency.fittedFootprint(
                bound.minX(), bound.minZ(), bound.maxX(), bound.maxZ(), velocity.x(), velocity.z());
        ShipPhysicsResidency.ChunkRect footprint = fitted.rect();
        // Issue #513: over the cap the look-ahead is shortened; the chunks under her are never given back. Logged once
        // each time she goes over it, and counted.
        if (fitted.overBudget() && !record.worldFootprintOverBudget()) {
            LOGGER.warn("Issue #513: {} would span {} world chunks with {} s of look-ahead at {} m/s, more than the {}"
                    + " her physics residency tickets; look-ahead shortened to {} s ({} chunks), the chunks under her"
                    + " kept", record.key(), ShipPhysicsResidency.worldFootprint(bound.minX(), bound.minZ(),
                            bound.maxX(), bound.maxZ(), velocity.x(), velocity.z()).count(),
                    ShipPhysicsResidency.LOOKAHEAD_SECONDS, String.format(java.util.Locale.ROOT, "%.1f",
                            Math.hypot(velocity.x(), velocity.z())), ShipPhysicsResidency.MAX_WORLD_CHUNKS,
                    String.format(java.util.Locale.ROOT, "%.2f", fitted.lookaheadSeconds()), footprint.count());
        }
        record.worldFootprintBudget(fitted);
        if (fitted.refused()) {
            if (record.worldFootprint() != null) {
                LOGGER.warn("Issue #513: {}'s own world bound spans {} chunks, more than the {} any hull's may; her"
                        + " world residency is refused", record.key(), footprint.count(),
                        ShipPhysicsResidency.MAX_REQUIRED_WORLD_CHUNKS);
            }
            releaseWorldResidency(record);
            return;
        }
        ShipPhysicsResidency.ChunkRect last = record.worldFootprint();
        for (int chunkX = footprint.minX(); chunkX <= footprint.maxX(); chunkX++) {
            for (int chunkZ = footprint.minZ(); chunkZ <= footprint.maxZ(); chunkZ++) {
                if (last == null || !last.contains(chunkX, chunkZ)
                        || ShipPhysicsResidency.renewsOn(chunkX, chunkZ, now)) {
                    ticketPhysics(level, chunkX, chunkZ);
                }
            }
        }
        record.worldFootprint(footprint);
    }

    /**
     * Issue #513's operator lines: for each tracked ship, the world chunks her physics residency last ticketed, the
     * look-ahead they were given, and how many times her footprint has gone over the cap. A read; server thread.
     *
     * @return one line per ship with a world footprint, and a header
     */
    public List<String> physicsResidencyReport() {
        List<String> lines = new ArrayList<>();
        lines.add("physics residency: world footprint cap " + ShipPhysicsResidency.MAX_WORLD_CHUNKS
                + " chunks, look-ahead up to " + ShipPhysicsResidency.LOOKAHEAD_SECONDS + " s"
                + (worldResidency ? "" : " (world residency off)"));
        for (VsShipRecord record : byEngineId.values()) {
            ShipPhysicsResidency.ChunkRect rect = record.worldFootprint();
            lines.add(String.format(java.util.Locale.ROOT, "  %s: %s, look-ahead %.2f s, over budget %s (%d times)",
                    record.key(), rect == null ? "no world chunks" : rect.count() + " world chunks",
                    record.worldFootprintLookahead(), record.worldFootprintOverBudget(),
                    record.worldFootprintBudgetEvents()));
        }
        return lines;
    }

    /**
     * Gives back the world chunks a ship's physics residency last ticketed: when she leaves the loaded set
     * (deleted, or unloaded), or when her footprint outgrows the cap. The tickets would lapse on their own
     * within {@link ShipPhysicsResidency#TICKET_LIFESPAN_TICKS}; this returns them at once, so a deleted
     * hull does not keep a patch of terrain ticking behind her.
     */
    private void releaseWorldResidency(VsShipRecord record) {
        ShipPhysicsResidency.ChunkRect last = record.worldFootprint();
        record.worldFootprint(null);
        ServerLevel level = last == null || record.dimension() == null ? null : levelOf(record.dimension());
        if (level == null) {
            return;
        }
        for (int chunkX = last.minX(); chunkX <= last.maxX(); chunkX++) {
            for (int chunkZ = last.minZ(); chunkZ <= last.maxZ(); chunkZ++) {
                ChunkPos pos = new ChunkPos(chunkX, chunkZ);
                level.getChunkSource().removeRegionTicket(PHYSICS_RESIDENCY_TICKET, pos, 1, pos);
            }
        }
    }

    /** A ticking ticket at one chunk's own position (level 32: the engine reads only ticking chunks). */
    private static void ticketPhysics(ServerLevel level, int chunkX, int chunkZ) {
        ChunkPos pos = new ChunkPos(chunkX, chunkZ);
        level.getChunkSource().addRegionTicket(PHYSICS_RESIDENCY_TICKET, pos, 1, pos);
    }

    /**
     * The single {@code addRegionTicket} centre and radius that covers a ship's whole voxel bound,
     * padded by {@code radiusMargin} chunks. Pulled out of {@link #keepBlockRegionResident} because
     * it is pure arithmetic on an {@link AABBic} — no live {@code ServerLevel} or engine ship needed —
     * so {@code VsShipAdapterChunkResidencyTest} can hold it to the one property that actually matters:
     * every chunk the ship's own bound touches is inside the returned radius of the returned centre.
     */
    static ChunkTicketFootprint chunkTicketFootprintFor(AABBic voxels, int radiusMargin) {
        int minChunkX = voxels.minX() >> 4;
        int maxChunkX = (voxels.maxX() - 1) >> 4;
        int minChunkZ = voxels.minZ() >> 4;
        int maxChunkZ = (voxels.maxZ() - 1) >> 4;
        int centreX = (minChunkX + maxChunkX) / 2;
        int centreZ = (minChunkZ + maxChunkZ) / 2;
        int radius = Math.max(
                        Math.max(centreX - minChunkX, maxChunkX - centreX),
                        Math.max(centreZ - minChunkZ, maxChunkZ - centreZ))
                + radiusMargin;
        return new ChunkTicketFootprint(new ChunkPos(centreX, centreZ), radius);
    }

    /**
     * The square tickets, before their margin, that hold every chunk a ship's voxel bound touches: each as wide as her
     * narrow side (one chunk wider when that is even), as few as cover her long side, the last pulled back to her end.
     * Their union is her chunks exactly when her narrow side is odd, and one row more when it is even.
     *
     * @param voxels her bound, maxima exclusive
     * @return the tiles, centre and radius each
     */
    static List<ChunkTicketFootprint> chunkTicketTilesFor(AABBic voxels) {
        int minChunkX = voxels.minX() >> 4;
        int maxChunkX = (voxels.maxX() - 1) >> 4;
        int minChunkZ = voxels.minZ() >> 4;
        int maxChunkZ = (voxels.maxZ() - 1) >> 4;
        boolean alongX = maxChunkX - minChunkX >= maxChunkZ - minChunkZ;
        int longMin = alongX ? minChunkX : minChunkZ;
        int longMax = alongX ? maxChunkX : maxChunkZ;
        int shortMin = alongX ? minChunkZ : minChunkX;
        int shortMax = alongX ? maxChunkZ : maxChunkX;
        int radius = (shortMax - shortMin + 1) / 2;
        int side = 2 * radius + 1;
        int across = (shortMin + shortMax) / 2;
        int count = (longMax - longMin + side) / side;
        List<ChunkTicketFootprint> tiles = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int along = Math.min(longMin + radius + i * side, longMax - radius);
            tiles.add(new ChunkTicketFootprint(alongX ? new ChunkPos(along, across) : new ChunkPos(across, along),
                    radius));
        }
        return tiles;
    }

    /**
     * Her voxel bound grown to take in a region held resident for her ({@link BlockAccess#holdResident}).
     *
     * @param voxels her bound, maxima exclusive
     * @param held ship-local cells, inclusive
     * @return the least bound holding both, maxima exclusive
     */
    static AABBic heldBound(AABBic voxels, BlockRegion held) {
        return new AABBi(Math.min(voxels.minX(), held.min().x()), Math.min(voxels.minY(), held.min().y()),
                Math.min(voxels.minZ(), held.min().z()), Math.max(voxels.maxX(), held.max().x() + 1),
                Math.max(voxels.maxY(), held.max().y() + 1), Math.max(voxels.maxZ(), held.max().z() + 1));
    }

    /** @return whether every cell of {@code held} is within {@link #RESIDENCY_HOLD_REACH} across of her bound */
    static boolean withinHoldReach(AABBic voxels, BlockRegion held) {
        return held.min().x() >= voxels.minX() - RESIDENCY_HOLD_REACH
                && held.max().x() < voxels.maxX() + RESIDENCY_HOLD_REACH
                && held.min().z() >= voxels.minZ() - RESIDENCY_HOLD_REACH
                && held.max().z() < voxels.maxZ() + RESIDENCY_HOLD_REACH;
    }

    /** @param centre chunk coordinates; {@code radius} chunks in every direction, inclusive */
    record ChunkTicketFootprint(ChunkPos centre, int radius) {
    }

    /**
     * Moves every record whose asynchronous persistence write has finished since the last
     * reconciliation out of {@code QUIESCING}.
     *
     * <p>Runs on the game thread, which is the only thread allowed to call {@code transitionTo} on a
     * {@link VsShipRecord}. A completion for a record that has since moved on from {@code QUIESCING}
     * — because a later write for the same ship already completed, or because the ship was rediscovered
     * before this one drained — is a no-op rather than an error: this is what makes a duplicate or
     * out-of-order completion idempotent instead of a corrupted transition.
     */
    private void drainPersistenceCompletions() {
        Runnable completion;
        while ((completion = pendingPersistenceCompletions.poll()) != null) {
            completion.run();
        }
    }

    /**
     * Serialises the current identity mapping and hands the write to a background thread.
     *
     * <p>The snapshot is built here, on the game thread, from the live maps — never on the writer
     * thread, which touches no Voidcraft object per ADR-0002's authority rule. The writer thread's
     * only job is the byte encode and the file write, both of which are pure functions of the
     * snapshot it was handed.
     *
     * <p>Catches {@link Error} as well as {@link RuntimeException}: nothing here is expected to throw
     * one, but if disk I/O somehow did, the alternative is the completion never being enqueued at all,
     * which would leave this ship in {@code QUIESCING} — refusing commands — for the rest of the
     * session with no path back out, even after the executor's dead worker thread is replaced.
     */
    /**
     * Writes the identity map now, off the game thread, as a quiescing ship's write does. Identities are otherwise
     * written only when a ship unloads and at shutdown, so a ship that never unloaded loses her key to a crash; a
     * caller about to make a move it must recover from after a crash (Issue #43: a warp) asks for the write first.
     */
    public void persistIdentities() {
        ShipIdentitySnapshot snapshot = buildIdentitySnapshot();
        persistenceWriter.execute(() -> {
            try {
                identityStore.save(snapshot);
            } catch (RuntimeException | Error e) {
                LOGGER.warn("ship identity write failed: {}", e.toString());
            }
        });
    }

    private void enqueuePersistenceWrite(VsShipRecord quiescingRecord) {
        ShipIdentitySnapshot snapshot = buildIdentitySnapshot();
        ShipKey key = quiescingRecord.key();
        persistenceWriter.execute(() -> {
            Throwable failure = null;
            try {
                identityStore.save(snapshot);
            } catch (RuntimeException | Error e) {
                failure = e;
            }
            Throwable completedWith = failure;
            pendingPersistenceCompletions.add(() -> onPersistenceWriteCompleted(key, completedWith));
        });
    }

    private void onPersistenceWriteCompleted(ShipKey key, Throwable failure) {
        VsShipRecord record = byKey.get(key);
        if (record == null || record.state() != ShipLifecycleState.QUIESCING) {
            // Superseded: the ship was rediscovered, retired by a later sweep, or a newer write for
            // the same key already resolved this record. Acting on a stale completion here is exactly
            // the duplicate/out-of-order case Issue #8's idempotence requirement names.
            return;
        }
        if (failure == null) {
            publish(record.transitionTo(ShipLifecycleState.SUSPENDED, LifecycleReason.PERSISTENCE_ACKNOWLEDGED, tick));
        } else {
            LOGGER.error("failed to persist Voidcraft ship identity for {}", record.key(), failure);
            publish(record.transitionTo(ShipLifecycleState.MISSING, LifecycleReason.PERSISTENCE_FAILED, tick));
        }
    }

    /**
     * Fails safely two identity-affecting waits this issue's non-goal covers: a ship stuck in {@code
     * RECONCILING} past its deadline, and a ship left {@code SUSPENDED} past its retention window.
     *
     * <p>Neither transition guesses an outcome. ADR-0002 approved both states with exactly this
     * escape: "Issue #8's non-goal is explicit — do not guess unsupported split/merge ownership; fail
     * safely and record the unresolved policy" is what a {@code RECONCILING} ship past its deadline
     * does by moving to {@code MISSING} rather than staying stuck forever or being resolved by a
     * coin flip. A {@code SUSPENDED} ship past its retention window is presumed permanently gone —
     * Valkyrien Skies publishes no disassembly event to confirm it either way — and is tombstoned and
     * pruned from the live maps so an abandoned ship's mapping does not grow the save file forever.
     */
    private void sweepStaleRecords() {
        for (VsShipRecord record : List.copyOf(byEngineId.values())) {
            if (record.transferOwned()) { continue; }
            long ticksInState = tick.tick() - record.stateEnteredAt().tick();
            if (record.state() == ShipLifecycleState.RECONCILING && ticksInState >= RECONCILIATION_DEADLINE_TICKS) {
                publish(record.transitionTo(
                        ShipLifecycleState.MISSING, LifecycleReason.RECONCILIATION_DEADLINE_EXPIRED, tick));
            } else if (record.state() == ShipLifecycleState.SUSPENDED
                    && (ticksInState >= RETENTION_WINDOW_TICKS || record.deletedThroughEngine())) {
                // Issue #315: a ship Voidcraft deleted, and that the engine confirmed it holds nowhere, cannot come
                // back, so she does not wait out the window kept for a ship that might only be unloaded. Retiring her
                // is what prunes every per-ship store keyed by her.
                publish(record.transitionTo(ShipLifecycleState.RETIRED, record.deletedThroughEngine()
                        ? LifecycleReason.DELETED_THROUGH_ENGINE : LifecycleReason.RETENTION_WINDOW_EXPIRED, tick));
                byEngineId.remove(record.engineId());
                capitalDragStates.remove(record.engineId());
                byKey.remove(record.key());
                // The two physics-thread maps are keyed by engine id and nothing else prunes them,
                // so a retired ship's last snapshot and last flight probe would outlive every
                // other trace of it — one entry per ship the server has ever loaded and let go,
                // for the life of the process. Retirement is the one place that knows the id is
                // finished with. The physics thread cannot be mid-write for this ship: a retired
                // record left the ACTIVE set, so republishPhysicsViews has already dropped it from
                // the view list the callback iterates, and a concurrent map tolerates the race
                // either way by losing at most one diagnostic entry nobody will read.
                physicsSnapshots.remove(record.engineId());
                flightProbes.remove(record.engineId());
                if (flightRecorder != null) {
                    flightRecorder.forget(record.engineId());
                }
                frameExpiry.forget(record.engineId());
            }
        }
    }

    /**
     * Persists every currently tracked ship's mapping, and blocks until it is written, for a graceful
     * shutdown.
     *
     * <p>The normal path only ever enqueues a write when a ship leaves {@code ACTIVE}, so a ship that
     * is still {@code ACTIVE} at shutdown — the common case, since most ships are not mid-unload when
     * an operator stops the server — would otherwise never be captured. {@code SERVER_STOPPING} fires
     * before the world is closed, and a shutdown can afford to block briefly on one small file write
     * where a tick cannot.
     *
     * <p>The write is submitted to {@link #persistenceWriter} rather than performed directly on the
     * calling thread, and deliberately so: an ordinary {@code enqueuePersistenceWrite} for a ship that
     * quiesced moments before shutdown could still be running on that thread, and
     * {@link FileShipIdentityStore#save} writes through a fixed temporary-file path — two writers
     * racing on it at once could interleave their bytes before either atomic rename runs. Submitting
     * to the same single-threaded executor orders this write strictly after any write already queued,
     * which is what keeps the file's writer single at all times without an explicit lock.
     */
    /**
     * Stops this adapter's physics callback, so a retired world's adapter cannot drive the engine.
     *
     * <p>Idempotent, and safe to call from the game thread while the physics thread is inside the
     * callback: the engine's emitter holds its listeners in a concurrent set, and a callback
     * already in flight finishes against the incarnation it captured, which is the same guarantee
     * the lifecycle fence already relies on.
     */
    private void detachPhysicsListener() {
        if (physTickRegistration != null) { physTickRegistration.unregister(); }
        if (shipLoadRegistration != null) { shipLoadRegistration.unregister(); }
        if (shipFrameRegistration != null) { shipFrameRegistration.unregister(); }
        physTickRegistration = null;
        shipLoadRegistration = null;
        shipFrameRegistration = null;
        capitalDragStates.values().forEach(state -> state.workload().forget());
        capitalDragStates.clear();
    }

    private void flushForShutdown() {
        ShipIdentitySnapshot snapshot = buildIdentitySnapshot();
        Future<?> shutdownWrite = persistenceWriter.submit(() -> identityStore.save(snapshot));
        persistenceWriter.shutdown();
        try {
            shutdownWrite.get(30, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException | TimeoutException e) {
            LOGGER.error("failed to persist Voidcraft ship identity on shutdown", e);
        }
    }

    private ShipIdentitySnapshot buildIdentitySnapshot() {
        List<ShipIdentityRecord> records = new ArrayList<>(byEngineId.size());
        for (VsShipRecord record : byEngineId.values()) {
            records.add(new ShipIdentityRecord(record.key(), record.engineId(), record.dimension()));
        }
        return new ShipIdentitySnapshot(records, identityRegistry.nextKeyValue(), admissionCursor);
    }

    /**
     * Advances a ship that the engine reports as loaded, and refuses to advance one that is not
     * ready.
     *
     * <p><b>The promotion gate is weaker than ADR-0002 D4's, and saying so is the point.</b> D4 gates
     * {@code DISCOVERED -> ACTIVE} on an index build actually publishing, and there is no index
     * build yet — Issue #9 owns the component registry and the spatial index. Promoting
     * unconditionally would be exactly the hard-coded success path {@code AGENTS.md} prohibits, so
     * what this gates on instead is the precondition an index build has: the ship's own extent must
     * be readable, which is where ADR-0006 D5 says an index build starts. A ship whose extent cannot
     * be read stays {@code DISCOVERED} and is retried on the next reconciliation.
     *
     * <p>That is a real gate — it fails for a ship whose dimension is unmapped or whose voxel bound
     * the engine will not report — but it is not the gate D4 asks for, and it must be tightened to
     * the real index build when Issue #9 lands.
     */
    private void promote(VsShipRecord record) {
        if (record.transferOwned()) { return; }
        switch (record.state()) {
            case DISCOVERED -> {
                if (extentIsReadable(record) && indexPublicationGate.test(record.handle())) {
                    publish(record.transitionTo(
                            ShipLifecycleState.ACTIVE, LifecycleReason.INDEX_BUILD_PUBLISHED, tick));
                }
            }
            case SUSPENDED -> publish(record.transitionTo(
                    ShipLifecycleState.DISCOVERED, LifecycleReason.APPEARED_IN_LOADED_SET, tick));
            case MISSING -> {
                // ADR-0002: recovery from MISSING is conditional on there being something to
                // rehydrate from. Issue #8 persists the identity mapping, but that does not supply
                // the missing condition here: a MISSING record is never removed from byEngineId or
                // byKey (only sweepStaleRecords' SUSPENDED -> RETIRED prune ever removes anything),
                // so recordFor's `existing != null` branch keeps returning this same record — the
                // same FATAL_FOR_SHIP incarnation that was quarantined — for as long as Valkyrien
                // Skies keeps reporting the engine id loaded, which ADR-0005 found is indefinitely on
                // the qualified release. There is no path back to DISCOVERED for this engine id within
                // the session: recovering would mean resurrecting an incarnation with nothing to say
                // the condition that quarantined it has cleared, which is a different question from
                // identity persistence and remains unresolved here by design, not by oversight.
            }
            default -> {
                // ACTIVE, QUIESCING, RECONCILING, RETIRED, UNTRACKED: nothing to do here.
            }
        }
    }

    /** Whether the ship's own extent can be read, which is where ADR-0006 D5 says an index starts. */
    private boolean extentIsReadable(VsShipRecord record) {
        LoadedServerShip ship = engineShipOf(record);
        return ship != null && ship.getShipAABB() != null && levelOf(record.dimension()) != null;
    }

    private void quarantine(VsShipRecord record) {
        if (record.state() == ShipLifecycleState.MISSING || record.state() == ShipLifecycleState.RETIRED) {
            return;
        }
        if (record.state() == ShipLifecycleState.QUIESCING) {
            publish(record.transitionTo(ShipLifecycleState.MISSING, LifecycleReason.FATAL_ERROR, tick));
            return;
        }
        if (record.state() == ShipLifecycleState.SUSPENDED) {
            publish(record.transitionTo(
                    ShipLifecycleState.RECONCILING, LifecycleReason.FATAL_ERROR, tick));
        }
        publish(record.transitionTo(ShipLifecycleState.MISSING, LifecycleReason.FATAL_ERROR, tick));
    }

    private void publish(ShipLifecycleTransition transition) {
        for (ShipLifecycleListener listener : List.copyOf(lifecycleListeners)) {
            listener.onLifecycleTransition(transition);
        }
    }

    private void republishPhysicsViews(ServerShipWorld shipWorld) {
        List<PhysicsShipView> views = new ArrayList<>();
        for (VsShipRecord record : byEngineId.values()) {
            if (record.state() != ShipLifecycleState.ACTIVE) {
                continue;
            }
            LoadedServerShip ship = shipWorld.getLoadedShips().getById(record.engineId());
            if (ship == null) {
                continue;
            }
            ShipResult<MassProperties> mass = VsConversions.massOf(record.handle(), ship.getInertiaData());
            if (!mass.isAvailable()) {
                continue;
            }
            views.add(new PhysicsShipView(
                    record.engineId(),
                    record.dimension(),
                    mass.orElseThrow().centreOfMassInModel(),
                    record.bridge(),
                    tick,
                    Math.max(1L, publishedFrameVersions),
                    record.collisionMotionGeneration(),
                    record.collisionActiveAtNanos(),
                    flightRecorder == null ? null : ship.getDragController()));
        }
        // One immutable list, published through one atomic write. The physics thread reads the
        // reference once per callback and never sees a half-built working set.
        physicsViews.set(List.copyOf(views));
    }

    // -----------------------------------------------------------------
    // Physics thread
    // -----------------------------------------------------------------

    /**
     * The physics side of the bridge.
     *
     * <p>Runs on Valkyrien Skies' physics thread. It touches no Minecraft object, no mutable
     * Voidcraft object, no graph, no journal, and no network — which is ADR-0002's whole rule for
     * this thread. What it reads is one immutable list and one immutable actuator frame; what it
     * writes is one immutable result frame into a bounded ring.
     */
    private void onPhysicsTick(PhysLevel level, double delta) {
        long collisionStep = physicsFirings.incrementAndGet();
        lastPhysTickDeltaSeconds.set(delta);
        List<PhysicsShipView> views = physicsViews.get();
        DiagnosticForceAt diagnostic = diagnosticForceAt.get();
        Map<String, DimensionKey> witnessLevelSnapshot = witnessLevels;
        DimensionKey witnessDimension = witnessLevelSnapshot.get(level.getDimension());
        CollisionStepRing.Producer witnessProducer = witnessDimension == null ? null : witnessSteps.producer();
        long capturedAt = witnessProducer == null ? 0 : System.nanoTime();
        long dimensionStep = witnessProducer == null ? 0 : witnessDimensionSteps.merge(witnessDimension, 1L, Long::sum);
        List<CollisionStepRing.Body> witnessBodies = null;
        long witnessCaptureNanos = witnessProducer == null ? 0 : System.nanoTime() - capturedAt;
        boolean witnessOverflow = false;
        for (int index = 0; index < views.size(); index++) {
            PhysicsShipView view = views.get(index);
            PhysShip physShip = level.getShipById(view.engineId());
            if (physShip == null) {
                continue;
            }
            ShipPhysicsBridge.Incarnation incarnation = view.bridge().incarnation();
            Optional<ActuatorFrame> pending = incarnation.mailbox().read();

            if (diagnostic != null && Boolean.getBoolean(DIAGNOSTIC_PROPERTY)) {
                // Overlay, not a replacement: the probe holds a lift wrench so the body is
                // airborne, and the diagnostic is the off-centre force being compared to
                // {@code Wrench.fromForceAt}. Replacing the wrench would drop the lift and the
                // comparison would be against ground friction rather than against the mapping.
                physShip.applyModelForce(
                        new Vector3d(diagnostic.force().x(), diagnostic.force().y(), diagnostic.force().z()),
                        new Vector3d(diagnostic.at().x(), diagnostic.at().y(), diagnostic.at().z()));
            }
            // Read before applying, so the probe below can compare this step's starting velocity
            // with the previous step's — which is where the previously held wrench shows up. Only
            // when something can read it: the probe's one consumer is the developer command suite,
            // so on an ordinary server this is a boolean test rather than a conversion and an
            // allocation per ship per physics step.
            ShipResult<WorldVector> beforeApply = flightProbeEnabled
                    ? VsConversions.worldVector(incarnation.ship(), physShip.getVelocity())
                    : null;
            // A wrench is applied only when there is one. An observation is published either way.
            // An earlier revision skipped the whole ship when the mailbox was empty, which made
            // kinematicsOf refuse with PHYSICS_VIEW_UNAVAILABLE permanently for any ship Voidcraft
            // was not thrusting.
            // Issue #599: a frame the game thread has not replaced within the expiry's limit is a command from a
            // stalled server. Past it, the frame supplies only weight support and bounded spin braking.
            ActuatorFrame frame = pending.orElse(null);
            boolean expired = frame != null
                    && frameExpiry.expired(view.engineId(), frame.frameVersion(), System.nanoTime());
            double weightSupport = 0.0;
            Vector3d brake = null;
            if (frame != null) {
                if (expired) {
                    weightSupport = applyWeightHold(physShip, frame.wrench(), view);
                    brake = applySpinBrake(physShip, frame.wrench(), delta);
                } else {
                    applyWrench(physShip, frame.wrench(), view.centreOfMassInModel());
                }
                if (!frame.impulse().equals(Wrench.ZERO) && delta > 0.0
                        && frameExpiry.firstStep(view.engineId(), frame.frameVersion())) {
                    // Issue #672: a shield bubble's resistance is an impulse, applied as a force over this one step and
                    // never again for this frame, however late the next frame is.
                    applyWrench(physShip, new Wrench(frame.impulse().forceNewtons().scaled(1.0 / delta),
                            frame.impulse().torqueNewtonMetres().scaled(1.0 / delta)), view.centreOfMassInModel());
                }
            }
            if (flightRecorder != null) {
                recordFlightStep(physShip, view, incarnation, frame, expired, weightSupport, brake,
                        collisionStep, delta);
            }
            capturePhysicsSnapshot(physShip, view, incarnation, delta);
            if (flightProbeEnabled) {
                captureFlightProbe(
                        physShip, view, incarnation, frame, beforeApply, delta);
            }
            long motionGeneration = view.collisionMotionGeneration().get();
            PhysicsResultFrame result = publishResult(
                    physShip, view, incarnation, frame, collisionStep, delta);
            if (witnessProducer == null || !view.dimension().equals(witnessDimension)) {
                continue;
            }
            long witnessStarted = System.nanoTime();
            if (witnessBodies == null) {
                witnessBodies = new ArrayList<>();
            }
            if (witnessBodies.size() >= CollisionStepRing.MAX_BODIES) {
                witnessOverflow = true;
            } else if (result != null && delta > 0 && delta <= 0.1) {
                witnessBodies.add(witnessBody(level, physShip, view, result, frame, expired, weightSupport,
                        collisionStep, capturedAt, delta, diagnostic != null, motionGeneration,
                        collisionEngine.loadFreezeNanos()));
            }
            witnessCaptureNanos += System.nanoTime() - witnessStarted;
        }
        if (witnessLevelSnapshot != witnessLevels) {
            return;
        }
        if (witnessOverflow) {
            witnessProducer.refuseStep();
        } else if (witnessBodies != null) {
            witnessProducer.offer(new CollisionStepRing.Step(
                    witnessDimension, collisionStep, dimensionStep, capturedAt, witnessBodies,
                    collisionEngine.engine(), witnessCaptureNanos));
        }
    }

    /**
     * Issue #599: one step into the flight recorder, on the physics thread. Reads only the ship it
     * was handed; the wrench is rotated to world axes with the step's own transform so the recorder
     * can subtract what Voidcraft commanded from what the body did.
     */
    private void recordFlightStep(PhysShip physShip, PhysicsShipView view,
            ShipPhysicsBridge.Incarnation incarnation, ActuatorFrame frame, boolean expired,
            double weightSupport, Vector3d brake, long step, double delta) {
        double mass = physShip.getMass();
        Vector3dc velocity = physShip.getVelocity();
        Vector3dc omega = physShip.getAngularVelocity();
        Vector3dc position = physShip.getTransform().getPosition();
        if (!Double.isFinite(mass) || mass <= 0.0 || !Double.isFinite(delta)
                || !VsConversions.finite(velocity) || !VsConversions.finite(omega)
                || !VsConversions.finite(position)) {
            return;
        }
        Vector3d force = new Vector3d();
        Vector3d torque = new Vector3d();
        if (frame != null && !physShip.isStatic()) {
            if (expired) {
                force.set(0.0, weightSupport, 0.0);
                if (brake != null) {
                    physShip.getTransform().getRotation().transform(torque.set(brake));
                }
            } else {
                force.set(frame.wrench().forceNewtons().x(), frame.wrench().forceNewtons().y(),
                        frame.wrench().forceNewtons().z());
                torque.set(frame.wrench().torqueNewtonMetres().x(), frame.wrench().torqueNewtonMetres().y(),
                        frame.wrench().torqueNewtonMetres().z());
                physShip.getTransform().getRotation().transform(force);
                physShip.getTransform().getRotation().transform(torque);
            }
        }
        double gravity = -DimensionGravity.metresPerSecondSquared(view.dimension());
        double[] drag = new double[3];
        double[] lift = new double[3];
        if (view.aerodynamics() != null) {
            Vector3dc dragForce = view.aerodynamics().getDragForce();
            Vector3dc liftForce = view.aerodynamics().getLiftForce();
            if (dragForce != null && VsConversions.finite(dragForce)) {
                drag = new double[] {dragForce.x(), dragForce.y(), dragForce.z()};
            }
            if (liftForce != null && VsConversions.finite(liftForce)) {
                lift = new double[] {liftForce.x(), liftForce.y(), liftForce.z()};
            }
        }
        flightRecorder.record(view.engineId(), incarnation.ship().epoch().value(), step, System.nanoTime(), delta,
                new double[] {position.x(), position.y(), position.z()},
                new double[] {velocity.x(), velocity.y(), velocity.z()},
                new double[] {omega.x(), omega.y(), omega.z()},
                mass, physShip.isStatic() ? 0.0 : gravity,
                new double[] {force.x, force.y, force.z},
                new double[] {torque.x, torque.y, torque.z},
                frame == null ? 0L : frame.frameVersion(),
                frame == null ? -1L : frame.sourceTick().tick(),
                physShip.isStatic(), drag, lift);
    }

    /**
     * Issue #599: what an expired frame still does. Its force is rotated to world axes with this step's transform,
     * and only the part along world up that carried her weight is applied at the centre of mass.
     * See {@link VsActuatorFrameExpiry}.
     *
     * @return the applied world-up force in newtons
     */
    private static double applyWeightHold(PhysShip physShip, Wrench wrench, PhysicsShipView view) {
        Vector3d force = new Vector3d(
                wrench.forceNewtons().x(), wrench.forceNewtons().y(), wrench.forceNewtons().z());
        physShip.getTransform().getRotation().transform(force);
        double up = VsActuatorFrameExpiry.holdWorldUp(force.y, physShip.getMass(),
                DimensionGravity.metresPerSecondSquared(view.dimension()));
        if (up > 0.0) {
            ModelPoint centre = view.centreOfMassInModel();
            physShip.applyWorldForceToModelPos(new Vector3d(0.0, up, 0.0),
                    new Vector3d(centre.x(), centre.y(), centre.z()));
        }
        return up;
    }

    private static Vector3d applySpinBrake(PhysShip physShip, Wrench wrench, double delta) {
        Vector3dc omegaWorld = physShip.getAngularVelocity();
        Matrix3dc tensor = physShip.getMomentOfInertia();
        if (omegaWorld == null || tensor == null || !VsConversions.finite(omegaWorld)) {
            return null;
        }
        Vector3d omega = new Vector3d(omegaWorld);
        physShip.getTransform().getRotation().transformInverse(omega);
        double cap = Math.sqrt(wrench.torqueNewtonMetres().x() * wrench.torqueNewtonMetres().x()
                + wrench.torqueNewtonMetres().y() * wrench.torqueNewtonMetres().y()
                + wrench.torqueNewtonMetres().z() * wrench.torqueNewtonMetres().z());
        double[] brake = VsActuatorFrameExpiry.brakeSpin(new double[] {omega.x, omega.y, omega.z},
                new double[] {tensor.m00(), tensor.m10(), tensor.m20(), tensor.m01(), tensor.m11(), tensor.m21(),
                    tensor.m02(), tensor.m12(), tensor.m22()},
                delta, cap);
        if (brake[0] == 0.0 && brake[1] == 0.0 && brake[2] == 0.0) {
            return null;
        }
        Vector3d torque = new Vector3d(brake[0], brake[1], brake[2]);
        physShip.applyModelTorque(torque);
        return torque;
    }

    /**
     * One net wrench, in ship axes, delivered as ADR-0006 D7 specifies.
     *
     * <p>Applying the net force <b>at the centre of mass</b> contributes no torque of its own, so the
     * pure torque call carries the whole rotational term and the two are independent. That is what
     * makes one wrench able to reproduce any set of forces — and it holds provided the engine
     * computes a force's torque contribution about the centre of mass rather than about the body
     * origin. ADR-0006 D7 recorded that assumption; ADR-0011 measured it. A ship that yaws when it
     * is asked to translate is still what a wrong answer looks like.
     */
    private static void applyWrench(PhysShip physShip, Wrench wrench, ModelPoint centreOfMass) {
        physShip.applyModelForce(
                new Vector3d(
                        wrench.forceNewtons().x(),
                        wrench.forceNewtons().y(),
                        wrench.forceNewtons().z()),
                new Vector3d(centreOfMass.x(), centreOfMass.y(), centreOfMass.z()));
        physShip.applyModelTorque(new Vector3d(
                wrench.torqueNewtonMetres().x(),
                wrench.torqueNewtonMetres().y(),
                wrench.torqueNewtonMetres().z()));
    }

    /**
     * Records what this callback did with the mailbox and what the body did about the last one.
     *
     * <p>Runs on the physics thread and obeys its rules: it reads the ship it was already handed,
     * allocates one immutable record, and writes it into a map bounded by the loaded-ship count.
     * It touches no Minecraft object, no graph, and no journal.
     *
     * <p>{@code isStatic} is captured because a static body <b>silently discards every applied
     * force</b> on the engine's side of the boundary — {@code applyModelForce},
     * {@code applyModelTorque}, and the queued-force drain all return early on it, with no
     * exception and no log. Without this flag a ship pinned static is indistinguishable from a
     * ship whose thrusters are too small, and the two have nothing in common as fixes.
     */
    @SuppressWarnings("UnstableApiUsage")
    private void captureFlightProbe(
            PhysShip physShip,
            PhysicsShipView view,
            ShipPhysicsBridge.Incarnation incarnation,
            ActuatorFrame frame,
            ShipResult<WorldVector> beforeApply,
            double delta) {
        if (!beforeApply.isAvailable()) {
            return;
        }
        FlightProbeSample previous = flightProbes.get(view.engineId());
        boolean continues = previous != null && previous.ship().equals(incarnation.ship());
        WorldVector now = beforeApply.orElseThrow();
        WorldVector earlier = continues ? previous.velocityAtThisCallback() : now;
        Wrench held = continues ? previous.wrench() : Wrench.ZERO;
        flightProbes.put(view.engineId(), new FlightProbeSample(
                incarnation.ship(),
                view.engineId(),
                view.centreOfMassInModel(),
                frame == null ? 0L : frame.frameVersion(),
                frame == null ? Wrench.ZERO : frame.wrench(),
                frame != null,
                physShip.isStatic(),
                physShip.isSleeping(),
                held,
                earlier,
                now,
                delta,
                incarnation.physTickIndex().get()));
    }

    /**
     * Records inertia, sleep, and both centres of mass from the physics thread.
     *
     * <p>{@code PhysShip.centerOfMass} and {@code isSleeping} are {@code @Experimental}; Issue #11
     * is the measurement they were reserved for, and ADR-0011 records what they showed. A
     * non-finite experimental centre of mass falls back to the game-thread value rather than
     * throwing inside the callback.
     */
    @SuppressWarnings("UnstableApiUsage")
    private void capturePhysicsSnapshot(
            PhysShip physShip,
            PhysicsShipView view,
            ShipPhysicsBridge.Incarnation incarnation,
            double delta) {
        double mass = physShip.getMass();
        if (!Double.isFinite(mass) || mass <= 0.0 || !Double.isFinite(delta)) {
            return;
        }
        Vector3dc experimental = physShip.getCenterOfMass();
        ModelPoint experimentalCom = view.centreOfMassInModel();
        if (experimental != null && VsConversions.finite(experimental)) {
            experimentalCom = new ModelPoint(experimental.x(), experimental.y(), experimental.z());
        }
        Vector3dc bodyOrigin = physShip.getTransform().getPositionInModel();
        if (!VsConversions.finite(bodyOrigin)) {
            return;
        }
        Matrix3dc tensor = physShip.getMomentOfInertia();
        if (tensor == null
                || !Double.isFinite(tensor.m00()) || !Double.isFinite(tensor.m11())
                || !Double.isFinite(tensor.m22())) {
            return;
        }
        long physTickIndex = incarnation.physTickIndex().get();
        physicsSnapshots.put(view.engineId(), new PhysicsForceSnapshot(
                incarnation.ship(),
                mass,
                view.centreOfMassInModel(),
                experimentalCom,
                new ModelPoint(bodyOrigin.x(), bodyOrigin.y(), bodyOrigin.z()),
                InertiaTensor.rowMajor(
                        tensor.m00(), tensor.m01(), tensor.m02(),
                        tensor.m10(), tensor.m11(), tensor.m12(),
                        tensor.m20(), tensor.m21(), tensor.m22()),
                physShip.isSleeping(),
                delta,
                physTickIndex));
    }

    private PhysicsResultFrame publishResult(PhysShip physShip,
                               PhysicsShipView view,
                               ShipPhysicsBridge.Incarnation incarnation,
                               ActuatorFrame frame, long collisionStep, double delta) {
        ShipHandle handle = incarnation.ship();
        ShipResult<ShipFrame> shipFrame =
                VsConversions.frameOf(handle, view.dimension(), physShip.getTransform());
        if (!shipFrame.isAvailable()) {
            return null;
        }
        ShipResult<WorldVector> linear = VsConversions.worldVector(handle, physShip.getVelocity());
        ShipResult<WorldVector> angular = VsConversions.worldVector(handle, physShip.getAngularVelocity());
        if (!linear.isAvailable() || !angular.isAvailable()) {
            // A non-finite value from the backend is refused here rather than thrown from a value
            // constructor inside a Valkyrien Skies callback. ADR-0002 has rules R1-R7 applied by the
            // application, not the adapter; this is not one of them, it is the adapter declining to
            // manufacture a frame it cannot legally build.
            return null;
        }
        double mass = physShip.getMass();
        if (!Double.isFinite(mass) || mass <= 0.0) {
            return null;
        }
        ShipResult<InertiaTensor> inertia =
                VsConversions.inertiaOf(handle, physShip.getMomentOfInertia());
        if (!inertia.isAvailable()) {
            return null;
        }

        // Echo the pending frame when there is one; otherwise stamp the observation with what the
        // game thread last reconciled. ADR-0002's rules R3 to R6 are the application's to apply and
        // it can tell the two apart, because an echoed version advances and a reconciled one does
        // not.
        long frameVersion = frame == null ? view.reconciledFrameVersion() : frame.frameVersion();
        ActuatorGeneration generation =
                frame == null ? ActuatorGeneration.INITIAL : frame.generation();
        TickStamp sourceTick = frame == null ? view.reconciledAt() : frame.sourceTick();

        // The incarnation's own counter, and there is deliberately no generation check here any
        // more. An earlier revision reset a per-ship counter beside the fence and guarded the
        // increment with a comparison; a reviewer showed the window that leaves — a physics thread
        // that passes the comparison and then stalls increments after the reset, so a new
        // incarnation inherits a count of one and the "never reported on" guard passes a frame
        // early. Swapping the two lines only moves the window. A counter owned by the incarnation
        // starts at zero by construction: a stale incarnation increments a counter nobody reads,
        // for exactly the reason it writes into a ring nobody drains.
        long physTickIndex = incarnation.physTickIndex().incrementAndGet();

        ShipKinematics observation = new ShipKinematics(handle, shipFrame.orElseThrow(),
                new MassProperties(mass, view.centreOfMassInModel()), inertia.orElseThrow(),
                linear.orElseThrow(), angular.orElseThrow(), sourceTick, physTickIndex);
        PhysicsResultFrame result = new PhysicsResultFrame(handle, frameVersion, generation, observation);
        view.bridge().acceptResult(incarnation, result, System.nanoTime());
        dev.voidcraft.domain.collision.CollisionObservations recorder = collisionObservations;
        if (recorder != null) { recorder.accept(observation, collisionStep, delta); }
        return result;
    }

    @SuppressWarnings("UnstableApiUsage")
    private static CollisionStepRing.Body witnessBody(PhysLevel level, PhysShip physShip, PhysicsShipView view,
            PhysicsResultFrame result, ActuatorFrame frame, boolean expired, double weightSupport,
            long step, long at, double delta,
            boolean diagnostic, long motionGeneration, long loadFreezeNanos) {
        ShipKinematics kinematics = result.kinematics();
        var atmosphere = level.getAerodynamicUtils().getAtmosphereForDimension(level.getDimension());
        Optional<WorldVector> acceleration = Optional.empty();
        if (atmosphere != null && Double.isFinite(atmosphere.getThird())) {
            var gravity = new WorldVector(0, -Math.abs(atmosphere.getThird()), 0);
            var force = witnessAppliedForce(kinematics.frame(), frame, expired, weightSupport);
            acceleration = Optional.of(gravity.plus(force.scaled(1 / kinematics.mass().massKg())));
        }
        return new CollisionStepRing.Body(
                new CollisionWitness.Sample(kinematics, result.generation(), result.frameVersion(), step, at), delta,
                physShip.isStatic(), physShip.isSleeping(), at - view.collisionActiveAtNanos() < loadFreezeNanos,
                diagnostic || physShip.getLiquidOverlap() != 0, motionGeneration, acceleration);
    }

    static WorldVector witnessAppliedForce(ShipFrame pose, ActuatorFrame frame, boolean expired, double weightSupport) {
        if (expired) {
            return new WorldVector(0.0, weightSupport, 0.0);
        }
        return frame == null ? WorldVector.ZERO : pose.toWorld(frame.wrench().forceNewtons());
    }

    // -----------------------------------------------------------------
    // Engine access
    // -----------------------------------------------------------------

    private ServerShipWorld serverShipWorld() {
        return ValkyrienSkies.api().getServerShipWorld(server);
    }

    private VsShipRecord recordFor(Ship ship) {
        VsShipRecord existing = byEngineId.get(ship.getId());
        if (existing != null) {
            return existing;
        }
        // Issue #8: resolve() returns the same key this engine id had before a restart, if the
        // persisted mapping has one, and mints a fresh one only for an engine id never seen before —
        // this session or any prior one.
        ShipKey key = identityRegistry.resolve(ship.getId());
        VsShipRecord record = new VsShipRecord(
                key,
                ship.getId(),
                dimensionKeyOf(ship.getChunkClaimDimension()),
                RESULT_RING_CAPACITY,
                tick,
                capitalDragFor(ship.getId()));
        byEngineId.put(ship.getId(), record);
        byKey.put(record.key(), record);
        publish(record.transitionTo(
                ShipLifecycleState.DISCOVERED,
                LifecycleReason.APPEARED_IN_LOADED_SET,
                tick));
        return record;
    }

    /**
     * Valkyrien Skies' dimension id string, mapped onto a Voidcraft {@link DimensionKey}.
     *
     * <p>The engine's string is treated as opaque and matched against the same string the engine
     * reports for each level, rather than parsed. ADR-0005 established that this format is the
     * engine's, and a parser for it would be an assumption about a value nothing requires to have a
     * shape.
     */
    private DimensionKey dimensionKeyOf(String engineDimensionId) {
        for (ServerLevel level : server.getAllLevels()) {
            if (ValkyrienSkies.api().getDimensionId(level).equals(engineDimensionId)) {
                ResourceLocation location = level.dimension().location();
                return new DimensionKey(location.getNamespace(), location.getPath());
            }
        }
        return new DimensionKey("valkyrienskies", "unmapped");
    }

    ServerLevel levelOf(DimensionKey dimension) {
        for (ServerLevel level : server.getAllLevels()) {
            ResourceLocation location = level.dimension().location();
            if (location.getNamespace().equals(dimension.namespace())
                    && location.getPath().equals(dimension.path())) {
                return level;
            }
        }
        return null;
    }

    private LoadedServerShip engineShipOf(VsShipRecord record) {
        ServerShipWorld shipWorld = serverShipWorld();
        return shipWorld == null ? null : shipWorld.getLoadedShips().getById(record.engineId());
    }

    private Optional<ShipFault> refusalFor(ShipHandle handle) {
        VsShipRecord record = byKey.get(handle.ship());
        if (record == null) {
            return Optional.of(ShipFault.of(FaultCode.SHIP_UNKNOWN, handle));
        }
        if (!handle.equals(record.handle())) {
            return Optional.of(ShipFault.of(FaultCode.EPOCH_SUPERSEDED, handle));
        }
        if (record.state() != ShipLifecycleState.ACTIVE) {
            return Optional.of(ShipFault.of(record.state().commandRefusal().orElseThrow(), handle));
        }
        return Optional.empty();
    }

    private Optional<ShipFault> blockReadRefusalFor(ShipHandle handle) {
        VsShipRecord record = byKey.get(handle.ship());
        if (record == null) {
            return Optional.of(ShipFault.of(FaultCode.SHIP_UNKNOWN, handle));
        }
        if (!handle.equals(record.handle())) {
            return Optional.of(ShipFault.of(FaultCode.EPOCH_SUPERSEDED, handle));
        }
        if (record.state() != ShipLifecycleState.ACTIVE
                && record.state() != ShipLifecycleState.DISCOVERED) {
            return Optional.of(ShipFault.of(record.state().commandRefusal().orElseThrow(), handle));
        }
        return Optional.empty();
    }

    private void queueAuthoredCell(ServerLevel level, BlockPos position, boolean replacedType) {
        Ship managed = ValkyrienSkies.api().getShipManagingBlock(level, position);
        if (managed == null) {
            return;
        }
        VsShipRecord record = byEngineId.get(managed.getId());
        // The transfer census fingerprints actual states, including system projections and edits while fenced.
        if (record != null) { record.transferCellChanged(); }
        capitalDragFor(managed.getId()).workload().changed();
        if (record == null) { return; }
        if (PROJECTED_STATE_MUTATION_DEPTH.get() > 0) {
            if (replacedType && sideEffects != null) { sideEffects.changed(record, position); }
            return;
        }
        authored(record, new BlockCell(position.getX(), position.getY(), position.getZ()), replacedType);
    }

    private void authored(VsShipRecord record, BlockCell cell, boolean replacedType) {
        if (replacedType) {
            blockReplaced.accept(record.key(), cell);
        }
        if (record.state() != ShipLifecycleState.ACTIVE && record.state() != ShipLifecycleState.DISCOVERED) {
            return;
        }
        authoredRegions.merge(record.key(), BlockRegion.of(cell), VsShipAdapter::union);
    }

    private final class TransferHost implements VsShipTransfer.Host {
        @Override public VsShipRecord record(ShipKey key) { return byKey.get(key); }

        @Override public VsShipTransfer.Sample sample(VsShipRecord record) {
            LoadedServerShip ship = engineShipOf(record);
            if (ship == null) { return null; }
            DimensionKey actualDimension = dimensionKeyOf(ship.getChunkClaimDimension());
            AABBic box = ship.getShipAABB();
            if (levelOf(actualDimension) == null || box == null || box.maxX() <= box.minX()
                    || box.maxY() <= box.minY() || box.maxZ() <= box.minZ()) { return null; }
            BlockRegion bounds = BlockRegion.between(new BlockCell(box.minX(), box.minY(), box.minZ()),
                    new BlockCell(box.maxX() - 1, box.maxY() - 1, box.maxZ() - 1));
            var frame = VsConversions.frameOf(record.handle(), actualDimension, ship.getTransform());
            var linear = VsConversions.worldVector(record.handle(), ship.getVelocity());
            var angular = VsConversions.worldVector(record.handle(), ship.getAngularVelocity());
            // A present sample with absent motion is an invalid native pose/scale, not missing terrain to wait for.
            Motion motion = frame.isAvailable() && linear.isAvailable() && angular.isAvailable()
                    ? new Motion(frame.orElseThrow(), linear.orElseThrow(), angular.orElseThrow()) : null;
            return new VsShipTransfer.Sample(motion, bounds, ship.getActiveChunksSet().getSize(),
                    record.transferStructureVersion(), "vs-2.4.11/" + record.engineId(),
                    VsTransferConstraints.inspectWorld(serverShipWorld(), record.engineId()));
        }

        @Override public String cell(DimensionKey dimension, BlockCell cell) {
            ServerLevel level = levelOf(dimension);
            BlockPos position = new BlockPos(cell.x(), cell.y(), cell.z());
            if (level == null || !blocks.resident(level, position)) { return null; }
            BlockState block = level.getBlockState(position);
            // BlockState.toString includes the namespaced key and property values, stable across registry ID ordering.
            return block.isAir() ? "" : block.toString();
        }

        @Override public void publish(ShipLifecycleTransition transition) { VsShipAdapter.this.publish(transition); }

        @Override public void hold(VsShipRecord record, boolean still) {
            if (still) { VsCrossingHold.begin(server, record.engineId()); }
            else { VsCrossingHold.end(server); }
        }

        /** The source dimension's physics tickets were held for the fence; hand back any the move left behind. */
        @Override public void release(VsShipRecord record) {
            VsTransferReload.disarm(record.engineId());
            if (!record.seenThisReconciliation()) { releaseWorldResidency(record); }
        }
        /**
         * The transfer's own gate only. The ordinary gate is how the composition root keeps an unresolved transfer's
         * ship from being promoted by the normal path; consulting it here would also refuse the one resume allowed to.
         */
        @Override public boolean indexesReady(ShipHandle handle) {
            return transferIndexPublicationGate.test(handle);
        }

        @Override public void move(VsShipRecord record, Motion destination) {
            ServerLevel level = levelOf(destination.frame().dimension());
            if (level == null) { throw new IllegalStateException("transfer destination unavailable"); }
            long started = System.nanoTime();
            // ADR-0163's one-use momentum repair: VS 2.4.11 builds the destination body from a zero-velocity pose.
            VsTransferReload.arm(record.engineId(), ValkyrienSkies.api().getDimensionId(level));
            try {
                // Actual engine ownership is inspected afterwards, independently of the dispatcher's return text/code.
                server.getCommands().performPrefixedCommand(
                        server.createCommandSourceStack().withLevel(level).withPermission(4).withSuppressedOutput(),
                        VsTransferCommand.encode(record.engineId(), destination));
            } finally {
                // Not disarmed here: VS builds the destination body's creation frame on a later game tick. The hook
                // is spent by that one creation, or disarmed when this transfer releases its resources.
                LOGGER.info("planet native transfer ship={} elapsedNanos={}",
                        record.key(), System.nanoTime() - started);
            }
        }
    }

    private void publishAuthoredRegions() {
        for (Map.Entry<ShipKey, BlockRegion> entry : List.copyOf(authoredRegions.entrySet())) {
            VsShipRecord record = byKey.get(entry.getKey());
            if (record == null || (record.state() != ShipLifecycleState.ACTIVE
                    && record.state() != ShipLifecycleState.DISCOVERED)) {
                continue;
            }
            record.collisionMotionGeneration().incrementAndGet();
            ShipStructureChange change = new ShipStructureChange(
                    record.handle(),
                    entry.getValue(),
                    StructureChangeKind.BLOCKS_MIXED,
                    tick,
                    Optional.empty());
            for (ShipStructureListener listener : List.copyOf(structureListeners)) {
                listener.onStructureChanged(change);
            }
        }
        authoredRegions.clear();
    }

    private static BlockRegion union(BlockRegion left, BlockRegion right) {
        return BlockRegion.between(
                new BlockCell(
                        Math.min(left.min().x(), right.min().x()),
                        Math.min(left.min().y(), right.min().y()),
                        Math.min(left.min().z(), right.min().z())),
                new BlockCell(
                        Math.max(left.max().x(), right.max().x()),
                        Math.max(left.max().y(), right.max().y()),
                        Math.max(left.max().z(), right.max().z())));
    }

    // -----------------------------------------------------------------
    // Port implementations
    // -----------------------------------------------------------------

    private final class EntityEffects implements DecompressionEntityPort {

        @Override
        public DecompressionCandidateBatch candidates(
                ShipHandle handle,
                ShipFrame frame,
                ModelPoint source,
                double radiusMetres,
                int limit) {
            Objects.requireNonNull(handle, "handle");
            Objects.requireNonNull(frame, "frame");
            Objects.requireNonNull(source, "source");
            if (!Double.isFinite(radiusMetres) || radiusMetres <= 0.0 || limit <= 0
                    || refusalFor(handle).isPresent()) {
                return new DecompressionCandidateBatch(List.of(), false);
            }
            ServerLevel level = levelOf(frame.dimension());
            if (level == null) {
                return new DecompressionCandidateBatch(List.of(), false);
            }
            WorldPoint worldSource = frame.toWorld(source);
            Vec3 centre = new Vec3(worldSource.x(), worldSource.y(), worldSource.z());
            AABB bounds = new AABB(
                    centre.x - radiusMetres,
                    centre.y - radiusMetres,
                    centre.z - radiusMetres,
                    centre.x + radiusMetres,
                    centre.y + radiusMetres,
                    centre.z + radiusMetres);
            BoundedSpatialSelection.Result<Entity> selected = BoundedSpatialSelection.select(
                    consumer -> ((ServerLevelEntityGetterAccessor) (Object) level)
                            .voidcraft$getEntityIndex()
                            .get(EntityTypeTest.forClass(Entity.class), bounds, consumer),
                    entity -> entity.isAlive() && !entity.isSpectator(),
                    Comparator
                            .comparingDouble((Entity entity) -> entity.distanceToSqr(centre))
                            .thenComparing(entity -> entity.getUUID().toString()),
                    limit);
            List<Entity> nearby = selected.values();
            List<DecompressionEntitySnapshot> result = new ArrayList<>(Math.min(limit, nearby.size()));
            for (Entity entity : nearby) {
                if (result.size() >= limit) {
                    break;
                }
                Vec3 worldPosition = entity.position();
                ModelPoint modelPosition = frame.toModel(new WorldPoint(
                        worldPosition.x, worldPosition.y, worldPosition.z));
                UUID id = entity.getUUID();
                result.add(new DecompressionEntitySnapshot(
                        new DecompressionEntityKey(
                                id.getMostSignificantBits(), id.getLeastSignificantBits()),
                        categoryOf(entity),
                        modelPosition,
                        effectiveMassOf(entity),
                        obstructed(level, entity, worldPosition, centre)));
            }
            return new DecompressionCandidateBatch(result, selected.exhausted());
        }

        @Override
        public boolean bulkheadObstructed(
                ShipHandle handle, ShipFrame frame, BlockCell cell) {
            Objects.requireNonNull(handle, "handle");
            Objects.requireNonNull(frame, "frame");
            Objects.requireNonNull(cell, "cell");
            if (refusalFor(handle).isPresent()) {
                return true;
            }
            ServerLevel level = levelOf(frame.dimension());
            if (level == null) {
                return true;
            }
            AABB bounds = worldBounds(frame, cell).inflate(0.05);
            BoundedSpatialSelection.Result<Entity> selected = BoundedSpatialSelection.select(
                    consumer -> ((ServerLevelEntityGetterAccessor) (Object) level)
                            .voidcraft$getEntityIndex()
                            .get(EntityTypeTest.forClass(Entity.class), bounds, consumer),
                    entity -> entity.isAlive() && !entity.isSpectator(),
                    Comparator.comparing(entity -> entity.getUUID().toString()),
                    1);
            // Refuse to close if even the tiny raw-query budget was exhausted. A false obstruction
            // is recoverable; closing through an entity hidden behind excluded index entries is not.
            return selected.exhausted() || !selected.values().isEmpty();
        }

        @Override
        public boolean applyVelocityChange(
                ShipHandle handle,
                ShipFrame frame,
                DecompressionEntityKey key,
                ModelVector velocityChangeModel) {
            Objects.requireNonNull(handle, "handle");
            Objects.requireNonNull(frame, "frame");
            Objects.requireNonNull(key, "key");
            Objects.requireNonNull(velocityChangeModel, "velocityChangeModel");
            if (refusalFor(handle).isPresent()) {
                return false;
            }
            ServerLevel level = levelOf(frame.dimension());
            if (level == null) {
                return false;
            }
            Entity entity = level.getEntity(new UUID(
                    key.mostSignificantBits(), key.leastSignificantBits()));
            if (entity == null || !entity.isAlive() || entity.isSpectator()) {
                return false;
            }
            WorldVector world = frame.toWorld(velocityChangeModel);
            entity.setDeltaMovement(entity.getDeltaMovement().add(world.x(), world.y(), world.z()));
            entity.hurtMarked = true;
            entity.hasImpulse = true;
            return true;
        }

        private AABB worldBounds(ShipFrame frame, BlockCell cell) {
            double minX = Double.POSITIVE_INFINITY;
            double minY = Double.POSITIVE_INFINITY;
            double minZ = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY;
            double maxY = Double.NEGATIVE_INFINITY;
            double maxZ = Double.NEGATIVE_INFINITY;
            for (int dx = 0; dx <= 1; dx++) {
                for (int dy = 0; dy <= 1; dy++) {
                    for (int dz = 0; dz <= 1; dz++) {
                        WorldPoint corner = frame.toWorld(new ModelPoint(
                                cell.x() + dx, cell.y() + dy, cell.z() + dz));
                        minX = Math.min(minX, corner.x());
                        minY = Math.min(minY, corner.y());
                        minZ = Math.min(minZ, corner.z());
                        maxX = Math.max(maxX, corner.x());
                        maxY = Math.max(maxY, corner.y());
                        maxZ = Math.max(maxZ, corner.z());
                    }
                }
            }
            return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
        }

        private boolean obstructed(
                ServerLevel level, Entity entity, Vec3 from, Vec3 source) {
            BlockHitResult hit = level.clip(new ClipContext(
                    from,
                    source,
                    ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE,
                    entity));
            return hit.getType() != HitResult.Type.MISS
                    && hit.getLocation().distanceTo(source) > 0.75;
        }

        private DecompressionEntityCategory categoryOf(Entity entity) {
            if (entity instanceof ServerPlayer) {
                return DecompressionEntityCategory.PLAYER;
            }
            if (entity instanceof ItemEntity) {
                return DecompressionEntityCategory.ITEM;
            }
            if (entity instanceof LivingEntity) {
                return DecompressionEntityCategory.LIVING;
            }
            return DecompressionEntityCategory.OTHER;
        }

        private double effectiveMassOf(Entity entity) {
            if (entity instanceof ServerPlayer) {
                return 80.0;
            }
            if (entity instanceof ItemEntity item) {
                return Math.min(8.0, 0.25 + item.getItem().getCount() * 0.02);
            }
            AABB bounds = entity.getBoundingBox();
            double volume = Math.max(
                    0.01, bounds.getXsize() * bounds.getYsize() * bounds.getZsize());
            if (entity instanceof LivingEntity) {
                return Math.max(1.0, Math.min(500.0, volume * 60.0));
            }
            return Math.max(0.5, Math.min(1_000.0, volume * 30.0));
        }
    }

    private final class Directory implements ShipDirectory {

        @Override
        public ShipResult<ShipHandle> resolve(ShipKey key) {
            VsShipRecord record = byKey.get(Objects.requireNonNull(key, "key"));
            if (record == null) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_UNKNOWN));
            }
            if (!record.state().acceptsCommands()) {
                return ShipResult.unavailable(
                        ShipFault.of(record.state().commandRefusal().orElseThrow(), record.handle()));
            }
            return ShipResult.of(record.handle());
        }

        @Override
        public ShipResult<ShipLifecycleState> stateOf(ShipKey key) {
            VsShipRecord record = byKey.get(Objects.requireNonNull(key, "key"));
            return record == null
                    ? ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_UNKNOWN))
                    : ShipResult.of(record.state());
        }

        @Override
        public Set<ShipHandle> activeShips() {
            List<ShipHandle> active = new ArrayList<>();
            for (VsShipRecord record : byEngineId.values()) {
                if (record.state() == ShipLifecycleState.ACTIVE) {
                    active.add(record.handle());
                }
            }
            return Set.copyOf(active);
        }
    }

    private final class State implements ShipStatePort {

        @Override
        public ShipResult<ShipFrame> frameOf(ShipHandle handle) {
            Optional<ShipFault> refusal = refusalFor(handle);
            if (refusal.isPresent()) {
                return ShipResult.unavailable(refusal.get());
            }
            VsShipRecord record = byKey.get(handle.ship());
            LoadedServerShip ship = engineShipOf(record);
            if (ship == null) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_NOT_LOADED, handle));
            }
            return VsConversions.frameOf(handle, record.dimension(), ship.getTransform());
        }

        @Override
        public ShipResult<ShipKinematics> kinematicsOf(ShipHandle handle) {
            Optional<ShipFault> refusal = refusalFor(handle);
            if (refusal.isPresent()) {
                return ShipResult.unavailable(refusal.get());
            }
            VsShipRecord record = byKey.get(handle.ship());
            LoadedServerShip ship = engineShipOf(record);
            if (ship == null) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_NOT_LOADED, handle));
            }
            ShipResult<ShipFrame> frame =
                    VsConversions.frameOf(handle, record.dimension(), ship.getTransform());
            if (!frame.isAvailable()) {
                // The same refusal as frameOf: a snapshot embeds the frame, so refusing in one place
                // and not the other hands out exactly what was refused.
                return ShipResult.unavailable(frame.fault().orElseThrow());
            }
            ShipResult<MassProperties> mass = VsConversions.massOf(handle, ship.getInertiaData());
            if (!mass.isAvailable()) {
                return ShipResult.unavailable(mass.fault().orElseThrow());
            }
            ShipResult<InertiaTensor> inertia =
                    VsConversions.inertiaOf(handle, ship.getInertiaData().getInertiaTensor());
            if (!inertia.isAvailable()) {
                return ShipResult.unavailable(inertia.fault().orElseThrow());
            }
            ShipResult<WorldVector> linear = VsConversions.worldVector(handle, ship.getVelocity());
            if (!linear.isAvailable()) {
                return ShipResult.unavailable(linear.fault().orElseThrow());
            }
            ShipResult<WorldVector> angular = VsConversions.worldVector(handle, ship.getAngularVelocity());
            if (!angular.isAvailable()) {
                return ShipResult.unavailable(angular.fault().orElseThrow());
            }
            long observed = record.observedPhysTicks();
            if (observed == 0L) {
                // ADR-0006 D9 lists PHYSICS_VIEW_UNAVAILABLE as "no result ingested this tick", and
                // a ship the physics thread has never reported on is the strongest form of that. A
                // snapshot stamped with index zero would claim a physics view that has not happened.
                return ShipResult.unavailable(
                        ShipFault.of(FaultCode.PHYSICS_VIEW_UNAVAILABLE, handle));
            }
            // ADR-0006 D4 splits the two clocks: `tick` is the server tick whose committed state
            // this observation is being read under, and `observed` is the backend's counter.
            return ShipResult.of(new ShipKinematics(
                    handle,
                    frame.orElseThrow(),
                    mass.orElseThrow(),
                    inertia.orElseThrow(),
                    linear.orElseThrow(),
                    angular.orElseThrow(),
                    tick,
                    observed));
        }
    }

    private final class Locator implements ShipLocatorPort {

        @Override
        public Set<ShipHandle> activeShips() {
            return directory.activeShips();
        }

        @Override
        public Optional<ShipHandle> shipManagingChunkAt(DimensionKey dimension, WorldPoint point) {
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(point, "point");
            ServerLevel level = levelOf(dimension);
            if (level == null) {
                return Optional.empty();
            }
            // The port takes a WORLD point. Valkyrien Skies' getShipManagingBlock takes a SHIPYARD
            // one — ADR-0001 recorded that it answers "which ship owns this shipyard chunk" — and
            // the two are nowhere near each other: this fixture's shipyard sits at x = -28,669,955
            // while its world position is x = 1997. Handing the world point to that call finds
            // nothing, always, for every ship. The first live run caught exactly that.
            //
            // So the world point is resolved the only way it can be: narrow the candidates by the
            // ships whose world volume contains it, then convert into each candidate's own model
            // space and ask its chunk claim. That keeps ADR-0006 D6's semantics intact — the answer
            // is still chunk ownership rather than occupancy, and the caller still has to follow up
            // with frameOf and sample to learn whether a block is actually there.
            // Inflated by a micrometre rather than degenerate: an intersection test written with
            // strict inequalities would answer "no" for a zero-volume box, and which way the engine
            // wrote its test is not something this adapter should depend on. A micrometre cannot
            // change which chunk claim a point falls in.
            double epsilon = 1.0e-6;
            AABBd probe = new AABBd(
                    point.x() - epsilon, point.y() - epsilon, point.z() - epsilon,
                    point.x() + epsilon, point.y() + epsilon, point.z() + epsilon);
            for (Ship ship : ValkyrienSkies.api().getShipsIntersecting(level, probe)) {
                VsShipRecord record = byEngineId.get(ship.getId());
                if (record == null || record.state() != ShipLifecycleState.ACTIVE) {
                    continue;
                }
                ShipResult<ShipFrame> frame =
                        VsConversions.frameOf(record.handle(), record.dimension(), ship.getTransform());
                if (!frame.isAvailable()) {
                    continue;
                }
                if (claimContains(ship, frame.orElseThrow(), point)) {
                    return Optional.of(record.handle());
                }
            }
            return Optional.empty();
        }

        @Override
        public Optional<ShipBlockSite> shipOwningPlacedBlock(DimensionKey dimension, BlockCell placement) {
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(placement, "placement");
            ServerLevel level = levelOf(dimension);
            if (level == null) {
                return Optional.empty();
            }
            // This is the lookup Valkyrien Skies actually publishes for a stored block position,
            // and the one shipManagingChunkAt above cannot use: getShipManagingBlock answers "which
            // ship owns this SHIPYARD position", which is precisely the coordinate a level hands
            // out for a block that belongs to a ship. Nothing is converted on the way in, and
            // nothing needs to be — a shipyard block coordinate IS the ship's BLOCK-space cell,
            // which is why extentOf can return ship.getShipAABB() as a BlockRegion and sample can
            // read a BlockCell straight out of the level. CoordinateSpace.MODEL records the same
            // identity in the model module: "Valkyrien Skies calls it the shipyard".
            //
            // A block of the ordinary world answers null here, which is the empty this returns.
            Ship managed = ValkyrienSkies.api().getShipManagingBlock(
                    level, new BlockPos(placement.x(), placement.y(), placement.z()));
            if (managed == null) {
                return Optional.empty();
            }
            VsShipRecord record = byEngineId.get(managed.getId());
            if (record == null || record.state() != ShipLifecycleState.ACTIVE) {
                // The port promises ACTIVE ships only, exactly as shipManagingChunkAt does. A ship
                // the adapter has discovered but not yet promoted is not one a caller may bind to.
                return Optional.empty();
            }
            return Optional.of(new ShipBlockSite(record.handle(), placement));
        }

        private boolean claimContains(Ship ship, ShipFrame frame, WorldPoint point) {
            try {
                BlockCell cell = frame.toModel(point).containingCell();
                return ship.getChunkClaim().contains(cell.x() >> 4, cell.z() >> 4);
            } catch (IllegalArgumentException outsideBlockRange) {
                // A world point that maps outside the block index range is in no claim. That is the
                // ordinary answer for a distant point, not a fault.
                return false;
            }
        }

        @Override
        public ShipResult<List<ShipHandle>> shipsIntersecting(WorldAabb box) {
            Objects.requireNonNull(box, "box");
            double edge = Math.max(box.max().x() - box.min().x(),
                    Math.max(box.max().y() - box.min().y(), box.max().z() - box.min().z()));
            if (edge > MAX_INTERSECTION_EDGE_METRES) {
                // Refused rather than truncated: a truncated answer to "what did the blast hit?"
                // silently spares a ship.
                return ShipResult.unavailable(FaultCode.REQUEST_TOO_LARGE);
            }
            ServerLevel level = levelOf(box.dimension());
            if (level == null) {
                return ShipResult.of(List.of());
            }
            List<ShipHandle> found = new ArrayList<>();
            AABBd volume = new AABBd(
                    box.min().x(), box.min().y(), box.min().z(),
                    box.max().x(), box.max().y(), box.max().z());
            for (Ship ship : ValkyrienSkies.api().getShipsIntersecting(level, volume)) {
                VsShipRecord record = byEngineId.get(ship.getId());
                if (record != null && record.state() == ShipLifecycleState.ACTIVE) {
                    found.add(record.handle());
                }
            }
            return ShipResult.of(List.copyOf(found));
        }

        @Override
        public double maxIntersectionEdgeMetres() {
            return MAX_INTERSECTION_EDGE_METRES;
        }
    }

    private final class BlockAccess implements ShipBlockPort {

        @Override
        public boolean prepareConstruction(ShipHandle handle, long occupiedBlocks) {
            if (occupiedBlocks < 0) { throw new IllegalArgumentException("negative construction workload"); }
            if (blockReadRefusalFor(handle).isPresent()) { return false; }
            VsShipRecord record = byKey.get(handle.ship());
            LoadedServerShip ship = engineShipOf(record);
            if (ship == null) { return false; }
            record.capitalDrag().prepare(occupiedBlocks);
            protectCapital(ship, record.capitalDrag());
            return true;
        }

        @Override
        public boolean holdResident(ShipHandle handle, BlockRegion region) {
            Objects.requireNonNull(region, "region");
            if (blockReadRefusalFor(handle).isPresent()) { return false; }
            VsShipRecord record = byKey.get(handle.ship());
            LoadedServerShip ship = engineShipOf(record);
            AABBic voxels = ship == null ? null : ship.getShipAABB();
            if (voxels == null || !withinHoldReach(voxels, region)) { return false; }
            // Ticketed from the next reconciliation, at the start of a tick, with her own region.
            record.holdResident(region, tick.tick() + RESIDENCY_HOLD_TICKS);
            return true;
        }

        @Override
        public java.util.OptionalInt occupiedBlockCountOf(ShipHandle handle) {
            if (blockReadRefusalFor(handle).isPresent()) { return java.util.OptionalInt.empty(); }
            VsShipRecord record = byKey.get(handle.ship());
            LoadedServerShip ship = engineShipOf(record);
            ServerLevel level = levelOf(record.dimension());
            if (ship == null || level == null || !VsOccupiedBlockCount.fits(ship.getShipAABB())
                    || !allActiveColumnsResident(ship, level)) { return java.util.OptionalInt.empty(); }
            // The exact Ship API read still refuses partial residency: an incomplete count must never
            // describe a partially loaded ship as destroyed. Only the capital guard uses a lower bound.
            VsOccupiedBlockCount.Result count = occupiedBlockCount(ship, level, Integer.MAX_VALUE);
            return count.complete() ? java.util.OptionalInt.of(count.occupied()) : java.util.OptionalInt.empty();
        }
        @Override
        public ShipResult<BlockRegion> extentOf(ShipHandle handle) {
            Optional<ShipFault> refusal = blockReadRefusalFor(handle);
            if (refusal.isPresent()) {
                return ShipResult.unavailable(refusal.get());
            }
            VsShipRecord record = byKey.get(handle.ship());
            LoadedServerShip ship = engineShipOf(record);
            if (ship == null) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_NOT_LOADED, handle));
            }
            // ADR-0006 D5: this is where an index build starts, and the region is a bound rather
            // than an occupancy map — but a bound is only useful if it is proportional to the ship.
            //
            // The chunk claim is emphatically not that bound. ChunkClaimImpl computes its middle as
            // `xStart + 128`, so start and end are **chunk** coordinates spanning a 256x256-chunk
            // region: 4096 blocks square, full height, about 6.4e9 cells. A caller walking that in
            // maxSampleRegionCells()-sized pieces would issue nearly two hundred thousand batches to
            // index a ship the size of a shed, which is the all-block scan every governing document
            // here prohibits, wearing a bound's clothes.
            //
            // Ship.getShipAABB() is the ship's own integer voxel bound in shipyard coordinates,
            // which is what BLOCK space is, so it is both correct and proportional.
            //
            // **Its maximum is exclusive, and that is measured rather than assumed.** A live run
            // against a 7x7x1 stone plate reported min (-28669955, 128, 12290044) and max
            // (-28669948, 129, 12290051) — a span of 8 x 2 x 8 for a ship of 7 x 1 x 7, which the
            // same run confirmed by counting 49 solid cells inside it. An earlier revision treated
            // the maximum as inclusive on the reasoning that an over-large bound is the safe
            // direction to be wrong in. It is not: the phantom outer row samples as air, which is
            // indistinguishable from a real hole, and the harness duly picked its "vacant cell"
            // from a row of the ship that does not exist.
            AABBic voxels = ship.getShipAABB();
            if (voxels == null) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.REGION_NOT_RESIDENT, handle));
            }
            if (voxels.maxX() <= voxels.minX() || voxels.maxY() <= voxels.minY()
                    || voxels.maxZ() <= voxels.minZ()) {
                // An empty or inverted bound describes no ship. Refusing is honest; clamping would
                // invent a one-cell ship out of a value the engine could not supply.
                return ShipResult.unavailable(ShipFault.of(FaultCode.REGION_NOT_RESIDENT, handle));
            }
            return ShipResult.of(BlockRegion.between(
                    new BlockCell(voxels.minX(), voxels.minY(), voxels.minZ()),
                    new BlockCell(voxels.maxX() - 1, voxels.maxY() - 1, voxels.maxZ() - 1)));
        }

        @Override
        public long maxSampleRegionCells() {
            return MAX_SAMPLE_REGION_CELLS;
        }

        @Override
        public ShipResult<BlockSample> sample(ShipHandle handle, BlockCell cell) {
            Objects.requireNonNull(cell, "cell");
            Optional<ShipFault> refusal = blockReadRefusalFor(handle);
            if (refusal.isPresent()) {
                return ShipResult.unavailable(refusal.get());
            }
            VsShipRecord record = byKey.get(handle.ship());
            ServerLevel level = levelOf(record.dimension());
            if (level == null) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.REGION_NOT_RESIDENT, handle));
            }
            BlockPos pos = new BlockPos(cell.x(), cell.y(), cell.z());
            if (!resident(level, pos)) {
                // ADR-0002 G8 forbids blocking on I/O inside a tick, so "answering would require
                // loading chunks" is a refusal a caller handles rather than a stall nobody sees.
                return ShipResult.unavailable(ShipFault.of(FaultCode.REGION_NOT_RESIDENT, handle));
            }
            return ShipResult.of(sampleAt(level, cell));
        }

        @Override
        public ShipResult<List<BlockCollisionBox>> collisionShape(ShipHandle handle, BlockCell cell) {
            Objects.requireNonNull(cell, "cell");
            Optional<ShipFault> refusal = blockReadRefusalFor(handle);
            if (refusal.isPresent()) {
                return ShipResult.unavailable(refusal.get());
            }
            ServerLevel level = levelOf(byKey.get(handle.ship()).dimension());
            BlockPos pos = new BlockPos(cell.x(), cell.y(), cell.z());
            if (level == null || !resident(level, pos)) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.REGION_NOT_RESIDENT, handle));
            }
            return ShipResult.of(VsBlockCollisionShapes.at(level, pos));
        }

        @Override
        public ShipResult<List<BlockSample>> sampleRegion(ShipHandle handle, BlockRegion region) {
            Objects.requireNonNull(region, "region");
            Optional<ShipFault> refusal = blockReadRefusalFor(handle);
            if (refusal.isPresent()) {
                return ShipResult.unavailable(refusal.get());
            }
            if (region.cellCount() > MAX_SAMPLE_REGION_CELLS) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.REQUEST_TOO_LARGE, handle));
            }
            VsShipRecord record = byKey.get(handle.ship());
            ServerLevel level = levelOf(record.dimension());
            if (level == null) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.REGION_NOT_RESIDENT, handle));
            }
            List<BlockSample> samples = new ArrayList<>((int) region.cellCount());
            for (int x = region.min().x(); x <= region.max().x(); x++) {
                for (int y = region.min().y(); y <= region.max().y(); y++) {
                    for (int z = region.min().z(); z <= region.max().z(); z++) {
                        BlockPos pos = new BlockPos(x, y, z);
                        if (!resident(level, pos)) {
                            return ShipResult.unavailable(
                                    ShipFault.of(FaultCode.REGION_NOT_RESIDENT, handle));
                        }
                        samples.add(sampleAt(level, new BlockCell(x, y, z)));
                    }
                }
            }
            return ShipResult.of(List.copyOf(samples));
        }

        @Override
        public boolean supportsSectionReads() {
            return true;
        }

        @Override
        public ShipResult<BlockSection> readSection(ShipHandle handle, int sectionX, int sectionY, int sectionZ) {
            Optional<ShipFault> refusal = blockReadRefusalFor(handle);
            if (refusal.isPresent()) {
                return ShipResult.unavailable(refusal.get());
            }
            VsShipRecord record = byKey.get(handle.ship());
            ServerLevel level = levelOf(record.dimension());
            if (level == null) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.REGION_NOT_RESIDENT, handle));
            }
            BlockCell min = new BlockCell(sectionX * BlockSection.EDGE, sectionY * BlockSection.EDGE,
                    sectionZ * BlockSection.EDGE);
            // The same residency rule sampleRegion applies, answered once for the whole section: a
            // shipyard chunk is either loaded or not, and an unloaded one is refused, never guessed.
            LevelChunk chunk = level.getChunkSource().getChunkNow(sectionX, sectionZ);
            if (chunk == null) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.REGION_NOT_RESIDENT, handle));
            }
            int index = sectionY - level.getMinSection();
            LevelChunkSection[] sections = chunk.getSections();
            // Outside the dimension's build height nothing can be placed, which sampleRegion reads as
            // air cell by cell; so does this, all at once.
            if (index < 0 || index >= sections.length || sections[index] == null
                    || sections[index].hasOnlyAir()) {
                return ShipResult.of(BlockSection.empty(min));
            }
            LevelChunkSection section = sections[index];
            java.util.IdentityHashMap<BlockState, Short> seen = new java.util.IdentityHashMap<>();
            List<BlockSection.Entry> palette = new ArrayList<>();
            short[] indices = new short[BlockSection.CELLS];
            for (int dx = 0; dx < BlockSection.EDGE; dx++) {
                for (int dy = 0; dy < BlockSection.EDGE; dy++) {
                    for (int dz = 0; dz < BlockSection.EDGE; dz++) {
                        // LevelChunkSection takes coordinates within the section, which is exactly
                        // what dx, dy, dz are: the shipyard grid is the ship's model grid.
                        BlockState state = section.getBlockState(dx, dy, dz);
                        Short known = seen.get(state);
                        if (known == null) {
                            known = (short) palette.size();
                            seen.put(state, known);
                            palette.add(entryOf(state));
                        }
                        indices[BlockSection.index(dx, dy, dz)] = known;
                    }
                }
            }
            return ShipResult.of(BlockSection.of(min, palette, indices));
        }

        /** What {@link #sampleAt} would answer for a state, less the cell. */
        private BlockSection.Entry entryOf(BlockState state) {
            if (state.isAir()) {
                return BlockSection.Entry.AIR;
            }
            ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
            // The state's other properties ride only the section read (ADR-0144): a per-cell sample is what the
            // discovery rules read on every change, and none of them wants a property, so it does not pay for one.
            return new BlockSection.Entry(new BlockTypeId(id.getNamespace(), id.getPath()), true,
                    VsBlockFacings.facingOf(state), VsBlockProperties.of(state));
        }

        // A Ship API commit is not a player's edit. Its writes go through Level.setBlock like anyone's, and
        // LevelBlockChangeMixin used to queue every one of them as an authored change for the next tick: a
        // damage plan, committed here without a structure event so a transaction that may still roll back
        // publishes nothing (ShipBlockPort), published one anyway, a tick late. A hull under fire then had its
        // component discovery restarted by every hit, and a phaser placed on it was never registered. A
        // commit that notifies publishes its own event below, so the echo was only ever a duplicate.
        // What Minecraft changes beside the plan is not an echo: a door falls off when its floor is broken. Those
        // cells are reported once the commit is over, undone or not, because an undo does not put the door back.
        @Override
        public ShipResult<CommittedPlan> commit(BlockMutationPlan plan) {
            return unobserved(() -> commit(plan, true));
        }

        @Override
        public ShipResult<CommittedPlan> commitWithoutStructureNotification(
                BlockMutationPlan plan) {
            return unobserved(() -> commit(plan, false));
        }

        private ShipResult<CommittedPlan> unobserved(Supplier<ShipResult<CommittedPlan>> commit) {
            int depth = PROJECTED_STATE_MUTATION_DEPTH.get();
            PROJECTED_STATE_MUTATION_DEPTH.set(depth + 1);
            VsCommitSideEffects outer = sideEffects;
            VsCommitSideEffects mine = new VsCommitSideEffects();
            sideEffects = mine;
            try {
                return commit.get();
            } finally {
                sideEffects = outer;
                if (depth == 0) {
                    PROJECTED_STATE_MUTATION_DEPTH.remove();
                } else {
                    PROJECTED_STATE_MUTATION_DEPTH.set(depth);
                }
                mine.report((record, cell) -> authored(record, cell, true));
            }
        }

        private ShipResult<CommittedPlan> commit(
                BlockMutationPlan plan, boolean notifyStructure) {
            Objects.requireNonNull(plan, "plan");
            Optional<ShipFault> refusal = refusalFor(plan.ship());
            if (refusal.isPresent()) {
                return ShipResult.unavailable(refusal.get());
            }
            VsShipRecord record = byKey.get(plan.ship().ship());
            ServerLevel level = levelOf(record.dimension());
            if (level == null) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.REGION_NOT_RESIDENT, plan.ship()));
            }
            for (BlockMutation mutation : plan.mutations()) {
                BlockPos pos = new BlockPos(mutation.cell().x(), mutation.cell().y(), mutation.cell().z());
                if (!resident(level, pos)) {
                    // The plan commits whole or not at all, so residency is established for every
                    // cell before any of them is written.
                    return ShipResult.unavailable(
                            ShipFault.of(FaultCode.REGION_NOT_RESIDENT, plan.ship()));
                }
            }

            boolean added = false;
            boolean removed = false;
            boolean replaced = false;
            Map<BlockPos, BlockState> before = new LinkedHashMap<>();
            for (BlockMutation mutation : plan.mutations()) {
                BlockPos pos = new BlockPos(
                        mutation.cell().x(), mutation.cell().y(), mutation.cell().z());
                before.putIfAbsent(pos, level.getBlockState(pos));
            }
            try {
                for (BlockMutation mutation : plan.mutations()) {
                    BlockPos pos = new BlockPos(
                            mutation.cell().x(), mutation.cell().y(), mutation.cell().z());
                    BlockState previous = level.getBlockState(pos);
                    BlockState desired;
                    BlockProperties requested = BlockProperties.NONE;
                    if (mutation instanceof BlockMutation.RemoveBlock) {
                        desired = Blocks.AIR.defaultBlockState();
                        removed |= !previous.isAir();
                    } else if (mutation instanceof BlockMutation.SetBlock set) {
                        Block block = BuiltInRegistries.BLOCK.get(
                                new ResourceLocation(set.type().namespace(), set.type().path()));
                        // The default state, unless the plan said which way the block points. A
                        // restoration that dropped the facing put a thruster back aimed north
                        // whatever the player had bolted on; see BlockMutation.SetBlock.
                        desired = VsBlockProperties.apply(VsBlockFacings.applyFacing(
                                block.defaultBlockState(), set.facing()), set.properties());
                        requested = set.properties();
                        added |= previous.isAir();
                        replaced |= !previous.isAir();
                    } else {
                        throw new ShipApiContractViolation(
                                "unknown block mutation " + mutation.getClass().getName());
                    }
                    sideEffects.write(level, pos, desired);
                    // A plan that named state properties may meet a block that rewrites its own state when it is
                    // placed (a hopper's enabled, a wire's power): ADR-0144 D3 says such a property is ignored, not
                    // refused, so only the block and its facing must have taken.
                    if (!VsBlockProperties.settledAs(desired, level.getBlockState(pos), requested)) {
                        throw new ShipApiContractViolation(
                                "live block mutation did not take effect at " + pos);
                    }
                }
                record.collisionMotionGeneration().incrementAndGet();
                record.capitalDrag().workload().changed();
                if (notifyStructure) {
                    ShipStructureChange change = new ShipStructureChange(
                            record.handle(), plan.affectedRegion(), kindOf(added, removed, replaced),
                            tick, Optional.of(plan.plan()));
                    for (ShipStructureListener listener : List.copyOf(structureListeners)) {
                        listener.onStructureChanged(change);
                    }
                }
            } catch (RuntimeException failed) {
                ShipApiContractViolation rollbackFailure = null;
                for (Map.Entry<BlockPos, BlockState> entry : before.entrySet()) {
                    try {
                        sideEffects.write(level, entry.getKey(), entry.getValue());
                        if (!level.getBlockState(entry.getKey()).equals(entry.getValue())) {
                            throw new ShipApiContractViolation(
                                    "live block mutation rollback failed at " + entry.getKey());
                        }
                    } catch (RuntimeException rollback) {
                        if (rollbackFailure == null) {
                            rollbackFailure = new ShipApiContractViolation(
                                    "one or more live block mutation rollbacks failed");
                        }
                        rollbackFailure.addSuppressed(rollback);
                    }
                }
                if (rollbackFailure != null) {
                    rollbackFailure.addSuppressed(failed);
                    throw rollbackFailure;
                }
                throw failed;
            }
            // Silent transactions (DamageEngine) own the integrity changes and their undo. Only a successful
            // ordinary commit can invalidate wear here, after block preflight and the rollback window.
            if (notifyStructure) {
                before.forEach((pos, original) -> {
                    if (original.getBlock() != level.getBlockState(pos).getBlock()) {
                        blockReplaced.accept(record.key(), new BlockCell(pos.getX(), pos.getY(), pos.getZ()));
                    }
                });
            }
            return ShipResult.of(new CommittedPlan(plan.plan(), record.handle(), tick, plan.mutations().size()));
        }

        @Override
        public void addStructureListener(ShipStructureListener listener) {
            structureListeners.add(Objects.requireNonNull(listener, "listener"));
        }

        private boolean resident(ServerLevel level, BlockPos pos) {
            return level.getChunkSource().hasChunk(pos.getX() >> 4, pos.getZ() >> 4);
        }

        private BlockSample sampleAt(ServerLevel level, BlockCell cell) {
            BlockState state = level.getBlockState(new BlockPos(cell.x(), cell.y(), cell.z()));
            if (state.isAir()) {
                return BlockSample.empty(cell);
            }
            ResourceLocation id = BuiltInRegistries.BLOCK.getKey(state.getBlock());
            // ADR-0006 D5 keeps BlockSample to cell, type, solid, and — since Issue #130 — the
            // facing the block was placed with, "and nothing more". Hardness, component identity,
            // health, and seal behaviour belong to Issues #23, #9, and #28; an adapter that
            // answered them here would be deciding them. Facing is not one of those: it is raw
            // placement geometry the block state already carries, and a thruster's ship-local
            // thrust axis cannot be known without it. VsBlockFacings is the named boundary, and
            // it reads a shipyard block, whose grid is the ship's own model grid.
            return new BlockSample(
                    cell,
                    new BlockTypeId(id.getNamespace(), id.getPath()),
                    true,
                    VsBlockFacings.facingOf(state));
        }

        private StructureChangeKind kindOf(boolean added, boolean removed, boolean replaced) {
            int distinct = (added ? 1 : 0) + (removed ? 1 : 0) + (replaced ? 1 : 0);
            if (distinct > 1) {
                return StructureChangeKind.BLOCKS_MIXED;
            }
            if (removed) {
                return StructureChangeKind.BLOCKS_REMOVED;
            }
            if (replaced) {
                return StructureChangeKind.BLOCKS_REPLACED;
            }
            return StructureChangeKind.BLOCKS_ADDED;
        }
    }

    @FunctionalInterface
    interface SectionOccupancy {
        boolean occupied(int x, int y, int z);
    }

    private static boolean containsEntireSection(
            AABBic voxels, int sectionX, int sectionY, int sectionZ) {
        long x = (long) sectionX * 16;
        long y = (long) sectionY * 16;
        long z = (long) sectionZ * 16;
        return voxels.minX() <= x && voxels.maxX() >= x + 16
                && voxels.minY() <= y && voxels.maxY() >= y + 16
                && voxels.minZ() <= z && voxels.maxZ() >= z + 16;
    }

    static int countClippedSection(
            AABBic voxels, int sectionX, int sectionY, int sectionZ,
            SectionOccupancy occupancy) {
        long originX = (long) sectionX * 16;
        long originY = (long) sectionY * 16;
        long originZ = (long) sectionZ * 16;
        int minX = clippedSectionCoordinate((long) voxels.minX() - originX);
        int maxX = clippedSectionCoordinate((long) voxels.maxX() - originX);
        int minY = clippedSectionCoordinate((long) voxels.minY() - originY);
        int maxY = clippedSectionCoordinate((long) voxels.maxY() - originY);
        int minZ = clippedSectionCoordinate((long) voxels.minZ() - originZ);
        int maxZ = clippedSectionCoordinate((long) voxels.maxZ() - originZ);
        int occupied = 0;
        for (int x = minX; x < maxX; x++) {
            for (int y = minY; y < maxY; y++) {
                for (int z = minZ; z < maxZ; z++) {
                    if (occupancy.occupied(x, y, z)) {
                        occupied++;
                    }
                }
            }
        }
        return occupied;
    }

    private static int clippedSectionCoordinate(long coordinate) {
        return (int) Math.max(0L, Math.min(16L, coordinate));
    }

    private final class Physics implements ShipPhysicsPort {

        @Override
        public void publish(ActuatorFrame frame) {
            Objects.requireNonNull(frame, "frame");
            VsShipRecord record = byKey.get(frame.ship().ship());
            if (record == null) {
                throw new ShipApiContractViolation(
                        "an actuator frame was published for " + frame.ship() + ", which this adapter"
                                + " does not know; a publisher must have resolved the ship first");
            }
            publishedFrameVersions = Math.max(publishedFrameVersions, frame.frameVersion());
            record.bridge().publish(frame);
        }

        @Override
        public PhysicsDrainSummary drainResults(ShipHandle handle, PhysicsResultConsumer consumer) {
            Objects.requireNonNull(handle, "handle");
            Objects.requireNonNull(consumer, "consumer");
            VsShipRecord record = byKey.get(handle.ship());
            if (record == null) {
                return PhysicsDrainSummary.EMPTY;
            }
            return record.bridge().drainResults(handle, consumer);
        }
    }

    private final class Lifecycle implements ShipLifecyclePort {

        @Override
        public void addLifecycleListener(ShipLifecycleListener listener) {
            lifecycleListeners.add(Objects.requireNonNull(listener, "listener"));
        }
    }

    private final class Proximity implements ShipProximityPort {

        @Override
        public ShipResult<ProximityVerdict> evaluate(ProximityQuery query) {
            Objects.requireNonNull(query, "query");
            Optional<ShipFault> refusal = refusalFor(query.ship());
            if (refusal.isPresent()) {
                return ShipResult.unavailable(refusal.get());
            }
            VsShipRecord record = byKey.get(query.ship().ship());
            ServerLevel level = levelOf(record.dimension());
            if (level == null) {
                return ShipResult.of(ProximityVerdict.NOT_PRESENT);
            }
            // An ActorKey is a resolved Voidcraft identity, not a Minecraft entity id, and this
            // adapter is what maps one onto the other.
            //
            // An earlier revision read the key's long *as* an entity id and refused anything beyond
            // int range. That made every physical station session on a live server impossible:
            // ActorKeys.fromUuid — the only way production mints a player's key, used by this
            // module's own console, dev commands, and disconnect handler alike — returns
            // `uuid.getLeastSignificantBits() & Long.MAX_VALUE`, which is beyond int range for
            // essentially every real UUID. Every openSession with PHYSICAL access therefore reached
            // this method, got ADAPTER_CONTRACT_BROKEN, and was collapsed to WRONG_CONTEXT by
            // StationProtocol.requireContext — so a console bound correctly and still opened
            // nothing. The fake never showed it, because FakeShipWorld keeps an explicit
            // ActorKey-to-cell map and never interprets the number.
            //
            // The mapping is a lookup rather than a cast, so there is no aliasing to refuse: the
            // full key is compared, and an actor no online player in this level mints is simply not
            // present. Bounded by the player count in one dimension.
            //
            // ADR-0006 D8's ActorKey carries no kind, and this adapter admits the one kind it can
            // resolve honestly: a connected player. An NPC or automation actor is NOT_PRESENT here
            // until something publishes a position for it.
            ServerPlayer actor = null;
            for (ServerPlayer candidate : level.players()) {
                if (ActorKeys.fromUuid(candidate.getUUID()).equals(query.actor())) {
                    actor = candidate;
                    break;
                }
            }
            if (actor == null) {
                return ShipResult.of(ProximityVerdict.NOT_PRESENT);
            }
            LoadedServerShip ship = engineShipOf(record);
            if (ship == null) {
                return ShipResult.of(ProximityVerdict.NOT_PRESENT);
            }
            ShipResult<ShipFrame> frame =
                    VsConversions.frameOf(query.ship(), record.dimension(), ship.getTransform());
            if (!frame.isAvailable()) {
                return ShipResult.unavailable(frame.fault().orElseThrow());
            }
            ServerPlayer presentActor = actor;
            Optional<ModelPoint> resolved = interactionPoses.apply(actor, query.ship()).resolve(
                    () -> frame.orElseThrow().toModel(new WorldPoint(presentActor.getX(), presentActor.getY(),
                            presentActor.getZ())));
            if (resolved.isEmpty()) {
                return ShipResult.of(ProximityVerdict.OUT_OF_RANGE);
            }
            ModelPoint actorInModel = resolved.get();
            // Membership is tested against the ship's own voxel bound, not against its chunk claim.
            // A claim spans 256x256 chunks — 4096 blocks square — so a claim-based test would call
            // an actor four kilometres away "on this ship", and NOT_ON_THIS_SHIP would be a verdict
            // nothing could ever produce. Issue #7's non-goal is that the fake must never be more
            // permissive than the live contract; a claim test would have made the live one more
            // permissive than the fake, which is the same defect facing the other way.
            //
            // The margin exists because a crew member stands *on* a deck rather than inside it, so
            // their position is legitimately just outside the block bound. The precise membership
            // rule — mounted, seated, inside a sealed compartment — belongs to Issue #18 with the
            // stations and leases it is for; this is the smallest test that makes the verdict real.
            AABBic voxels = ship.getShipAABB();
            if (voxels == null || !withinInflated(voxels, actorInModel, ABOARD_MARGIN_METRES)) {
                return ShipResult.of(ProximityVerdict.NOT_ON_THIS_SHIP);
            }
            double distance = actorInModel.minus(query.station().centreInModel()).length();
            // A verdict, never a position. Handing back where the actor is standing would let any
            // caller with a proximity check locate every crew member on the ship.
            return ShipResult.of(distance <= query.radiusMetres()
                    ? ProximityVerdict.WITHIN
                    : ProximityVerdict.OUT_OF_RANGE);
        }

        private boolean withinInflated(AABBic voxels, ModelPoint point, double margin) {
            return point.x() >= voxels.minX() - margin && point.x() <= voxels.maxX() + 1 + margin
                    && point.y() >= voxels.minY() - margin && point.y() <= voxels.maxY() + 1 + margin
                    && point.z() >= voxels.minZ() - margin && point.z() <= voxels.maxZ() + 1 + margin;
        }
    }

}
