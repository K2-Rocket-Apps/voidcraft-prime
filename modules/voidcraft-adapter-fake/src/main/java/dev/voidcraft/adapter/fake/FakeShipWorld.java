package dev.voidcraft.adapter.fake;

import dev.voidcraft.domain.bridge.ShipPhysicsBridge;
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
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockProperties;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockSection;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.block.StructureChangeKind;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipApiContractViolation;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.physics.ActuatorGeneration;
import dev.voidcraft.model.physics.PhysicsResultFrame;
import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.PlacedBlock;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * A deterministic implementation of every Ship API port, with no engine behind it.
 *
 * <p>ADR-0006 shipped a test-local implementation so its consumer scenarios could be executed rather
 * than merely compiled, and said outright that the shipped fake belonged to Issue #7 "together with
 * the contract tests both adapters must pass". This is that fake. It differs from the scenario
 * fixture in the three ways that matter for its new job:
 *
 * <ul>
 *   <li>it holds <b>many ships</b>, because a locator that can only ever answer with one ship cannot
 *       demonstrate that it answers with the right one;
 *   <li>it drives the real {@link ShipPhysicsBridge} rather than an {@code ArrayDeque}, so the
 *       staleness and bounded-ring behaviour a subsystem test relies on is the same code the live
 *       adapter runs;
 *   <li>it models a <b>chunk claim that is larger than the ship's blocks</b>, which is what makes
 *       ADR-0006 D6's claim-is-not-occupancy rule observable at all. A fake whose claim was exactly
 *       its blocks would let a consumer treat a non-empty locator answer as a hit and never notice.
 * </ul>
 *
 * <p><b>It is never more permissive than the live contract.</b> That is Issue #7's explicit non-goal,
 * and it is the property that makes a fake worth having: a subsystem that passes against this must
 * pass against Valkyrien Skies. Every refusal the live adapter can produce is reachable here, which
 * is why the fixture controls below exist — {@link #suspend}, {@link #markRegionNotResident},
 * {@link #withholdPhysicsView} — rather than the fake simply always succeeding.
 */
@CalledOn(ThreadRole.GAME)
public final class FakeShipWorld {

    private final Set<ShipKey> refusedSilentCommits = new java.util.HashSet<>();

    public static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    public static final DimensionKey DEEP_SPACE = new DimensionKey("voidcraft", "deep_space");
    public static final BlockTypeId STONE = new BlockTypeId("minecraft", "stone");

    /** ADR-0003 owns the number; this is a bound the fake declares so a caller can read one. */
    private static final long MAX_SAMPLE_REGION_CELLS = 32_768L;
    private static final double MAX_INTERSECTION_EDGE_METRES = 256.0;

    /** Deliberately small, so a test can overflow it without producing a thousand frames. */
    private static final int RESULT_RING_CAPACITY = 8;

    /** ADR-0011 D1: the engine steps at {@code 1/60} s on every backend. */
    private static final double PHYSICS_STEP_SECONDS = 1.0 / 60.0;

    /** The fake's counterpart of the live adapter's three-metre aboard margin. */
    private static final int ABOARD_MARGIN_CELLS = 3;

    /** Valkyrien Skies claims whole chunks; a fake whose claim hugged its blocks would prove less. */
    private static final int CHUNK_EDGE = 16;
    private static final int CLAIM_MIN_Y = -64;
    private static final int CLAIM_MAX_Y = 320;

    private final Map<ShipKey, FakeShip> ships = new LinkedHashMap<>();

    /** Ships whose block reads refuse every cell outside their own block extent. */
    private final Set<ShipKey> residentOnlyWithinHull = new HashSet<>();
    /** Ships whose reads and writes refuse a cell further across than so many cells from their extent and hold. */
    private final Map<ShipKey, Integer> residentWithinHullPlus = new HashMap<>();
    /** The same for every ship, those not made yet included; below zero, none. */
    private int everyShipResidentWithinHullPlus = -1;
    /** What {@link ShipBlockPort#holdResident} last held for each ship. */
    private final Map<ShipKey, BlockRegion> heldResident = new HashMap<>();
    /**
     * Off by default: most tests here pin the cell-at-a-time path's exact budgets. A harness that
     * stands in for the live server, whose block port reads sections, switches it on.
     */
    private boolean sectionReads;
    private final List<ShipLifecycleListener> lifecycleListeners = new ArrayList<>();
    private final List<ShipStructureListener> structureListeners = new ArrayList<>();
    private java.util.function.BiConsumer<ShipKey, BlockCell> blockReplaced = (ship, cell) -> { };

    private final Directory directory = new Directory();
    private final State state = new State();
    private final Locator locator = new Locator();
    private final Blocks blocks = new Blocks();
    private final Physics physics = new Physics();
    private final Lifecycle lifecycle = new Lifecycle();
    private final Proximity proximity = new Proximity();

    private TickStamp tick = new TickStamp(100L);
    private long nextShipKey = 1L;
    private long publishedFrameVersions;
    private boolean integrateRotation;
    /** {@link #turnOnGround}: a grounded hull turns about the vertical under torque, braked by its friction. */
    private boolean turnOnGround;
    private boolean integratePublishedWrenches;
    private double linearDampingPerSecond;
    private double gravityMetresPerSecondSquared;
    private double groundFrictionCoefficient;
    /** Zero unless {@link #restOnGround} was asked for: the ground stand-in is off. */
    private double groundGravity;
    /**
     * Where each hull's ground is under {@link #restOnGround}: a point of the hull and the world height it
     * stood at when it was first integrated. A point of the hull, not its anchor, so re-anchoring it at a
     * new centre of mass does not move its ground.
     */
    private final Map<ShipKey, GroundMark> grounds = new HashMap<>();
    private final Set<ShipKey> anchored = new HashSet<>();

    /** How far above its ground a hull may stand and still be on it, metres. */
    static final double GROUND_CONTACT_METRES = 0.05;

    private record GroundMark(ModelPoint point, double worldY) {
    }

    // -----------------------------------------------------------------
    // Construction
    // -----------------------------------------------------------------

    /**
     * A world holding one 16x16 stone plate on a ship turned a quarter turn about +Y.
     *
     * <p>Deliberately echoes the fixture ADR-0005 measured against a running server, and keeps the
     * centre of mass off the model anchor so that an implementation taking torque arms from the
     * anchor — the exact bug ADR-0006 D2 warns about — fails rather than passes.
     */
    public static FakeShipWorld withOnePlateShip() {
        FakeShipWorld world = new FakeShipWorld();
        world.addPlateShip(OVERWORLD, new WorldPoint(1000, 70, 2000), 1.0);
        return world;
    }

    /** The hatch cut out of the plate; a cell inside the extent that holds nothing. */
    public static final BlockCell PLATE_HATCH = new BlockCell(8, 8, 8);

    /**
     * Adds a 16x16 plate ship with a one-cell hatch, and returns its key.
     *
     * <p><b>The hatch is load-bearing.</b> ADR-0006 D6's claim-is-not-occupancy rule needs a cell
     * that is inside the ship's own extent and empty, and a solid rectangle has none — every point
     * the locator answers for would also sample as solid, the mandated follow-up would always agree,
     * and a consumer treating a locator hit as a block hit would pass every test here. The first
     * live run made the same point from the other side: a real 7x7 plate sits inside an 8x8 voxel
     * bound, so a real ship has this property and a fake without it was easier than the engine.
     */
    public ShipKey addPlateShip(DimensionKey dimension, WorldPoint at, double scale) {
        Map<BlockCell, BlockTypeId> plate = new LinkedHashMap<>();
        for (int x = 0; x < 16; x++) {
            for (int z = 0; z < 16; z++) {
                BlockCell cell = new BlockCell(x, 8, z);
                if (!cell.equals(PLATE_HATCH)) {
                    plate.put(cell, STONE);
                }
            }
        }
        ShipFrame frame = new ShipFrame(
                dimension,
                new ModelPoint(8, 8, 8),
                at,
                Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2),
                scale);
        return addShip(frame, new MassProperties(122_500.0, new ModelPoint(8, 6.5, 8)), plate);
    }

    /**
     * Adds a ship with the given placement, mass, and blocks; the chunk claim is derived.
     *
     * <p>The block map names types and cannot express a facing, so a ship seeded with a
     * directional block gets one with no facing at all — which a discovery rule that needs the
     * facing will refuse, authoring nothing. Seed the hull here and put directional blocks down
     * with {@link #placeOriented} afterwards, the way a player would.
     */
    public ShipKey addShip(ShipFrame frame, MassProperties mass, Map<BlockCell, BlockTypeId> blocks) {
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(mass, "mass");
        Objects.requireNonNull(blocks, "blocks");
        ShipKey key = new ShipKey(nextShipKey++);
        FakeShip ship = new FakeShip(key, frame, mass, claimFor(blocks), RESULT_RING_CAPACITY);
        ship.blocks().putAll(blocks);
        ships.put(key, ship);
        return key;
    }

    /**
     * Adds a ship with an explicit chunk claim, for a ship that will be built out beyond the blocks
     * it starts with.
     *
     * <p>Valkyrien Skies reserves a ship's shipyard claim when it is created, far larger than a
     * freshly assembled plate; a ship fitted out after assembly grows inside that claim. The derived
     * claim of {@link #addShip(ShipFrame, MassProperties, Map)} is only as big as the starting
     * blocks, which is right for a ship built whole and wrong for one built up from a plate.
     *
     * @param frame the ship's placement
     * @param mass its mass
     * @param blocks its starting blocks
     * @param claim the chunk claim, which must contain every starting block
     * @return the new ship's key
     */
    public ShipKey addShip(ShipFrame frame, MassProperties mass, Map<BlockCell, BlockTypeId> blocks,
            BlockRegion claim) {
        Objects.requireNonNull(frame, "frame");
        Objects.requireNonNull(mass, "mass");
        Objects.requireNonNull(blocks, "blocks");
        Objects.requireNonNull(claim, "claim");
        for (BlockCell cell : blocks.keySet()) {
            if (!claim.contains(cell)) {
                throw new IllegalArgumentException("claim " + claim + " does not contain starting block " + cell);
            }
        }
        ShipKey key = new ShipKey(nextShipKey++);
        FakeShip ship = new FakeShip(key, frame, mass, claim, RESULT_RING_CAPACITY);
        ship.blocks().putAll(blocks);
        ships.put(key, ship);
        return key;
    }

    /**
     * Recomputes a ship's mass and centre of mass from its current blocks, and re-anchors its
     * frame there without moving it, as Valkyrien Skies does when a ship's blocks change: the
     * engine's transform is anchored at the centre of mass, which is the point a guided round
     * steers at.
     *
     * @param key the ship
     * @param kilogramsPerBlock the mass each block contributes
     */
    public void recentreOnBlocks(ShipKey key, double kilogramsPerBlock) {
        FakeShip ship = require(key);
        if (ship.blocks().isEmpty()) {
            return;
        }
        double x = 0;
        double y = 0;
        double z = 0;
        for (BlockCell cell : ship.blocks().keySet()) {
            x += cell.x() + 0.5;
            y += cell.y() + 0.5;
            z += cell.z() + 0.5;
        }
        int count = ship.blocks().size();
        ModelPoint centre = new ModelPoint(x / count, y / count, z / count);
        ShipFrame current = ship.frame();
        ship.frame(new ShipFrame(current.dimension(), centre, current.toWorld(centre), current.rotation(),
                current.scale()));
        ship.mass(new MassProperties(kilogramsPerBlock * count, centre));
    }

    /**
     * {@link #recentreOnBlocks(ShipKey, double)} with each block weighed by its type, as Valkyrien Skies
     * weighs them from its {@code vs_mass} data (stone 2,500 kg, a block it does not list 1,000 kg): the
     * mass is the sum and the centre of mass is mass-weighted.
     *
     * <p>A fixed thrust rating or a ground-friction force only means what it means live against a hull
     * weighed the way the engine weighs it; the uniform overload is kept, unchanged, for every test
     * tuned against it.
     *
     * @param key the ship
     * @param kilogramsPerBlock the mass of one block of each type
     */
    public void recentreOnBlocks(ShipKey key, java.util.function.ToDoubleFunction<BlockTypeId> kilogramsPerBlock) {
        Objects.requireNonNull(kilogramsPerBlock, "kilogramsPerBlock");
        FakeShip ship = require(key);
        if (ship.blocks().isEmpty()) {
            return;
        }
        double total = 0;
        double x = 0;
        double y = 0;
        double z = 0;
        for (Map.Entry<BlockCell, BlockTypeId> block : ship.blocks().entrySet()) {
            double m = kilogramsPerBlock.applyAsDouble(block.getValue());
            total += m;
            x += m * (block.getKey().x() + 0.5);
            y += m * (block.getKey().y() + 0.5);
            z += m * (block.getKey().z() + 0.5);
        }
        ModelPoint centre = new ModelPoint(x / total, y / total, z / total);
        ShipFrame current = ship.frame();
        ship.frame(new ShipFrame(current.dimension(), centre, current.toWorld(centre), current.rotation(),
                current.scale()));
        ship.mass(new MassProperties(total, centre));
    }

    /**
     * The chunk claim a ship's blocks would sit inside.
     *
     * <p>Rounded out to whole chunks in x and z and to the world's height in y, because that is what
     * Valkyrien Skies claims and because the gap between the claim and the blocks is exactly the
     * space ADR-0006 D6's warning lives in.
     */
    private static BlockRegion claimFor(Map<BlockCell, BlockTypeId> blocks) {
        if (blocks.isEmpty()) {
            return BlockRegion.between(
                    new BlockCell(0, CLAIM_MIN_Y, 0), new BlockCell(CHUNK_EDGE - 1, CLAIM_MAX_Y, CHUNK_EDGE - 1));
        }
        int minX = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (BlockCell cell : blocks.keySet()) {
            minX = Math.min(minX, cell.x());
            minZ = Math.min(minZ, cell.z());
            maxX = Math.max(maxX, cell.x());
            maxZ = Math.max(maxZ, cell.z());
        }
        return BlockRegion.between(
                new BlockCell(floorToChunk(minX), CLAIM_MIN_Y, floorToChunk(minZ)),
                new BlockCell(floorToChunk(maxX) + CHUNK_EDGE - 1, CLAIM_MAX_Y,
                        floorToChunk(maxZ) + CHUNK_EDGE - 1));
    }

    private static int floorToChunk(int coordinate) {
        return Math.floorDiv(coordinate, CHUNK_EDGE) * CHUNK_EDGE;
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

    // -----------------------------------------------------------------
    // Fixture control — the game thread's own view of the world
    // -----------------------------------------------------------------

    public TickStamp tick() {
        return tick;
    }

    public void advanceTick() {
        tick = tick.next();
    }

    public ShipHandle handleOf(ShipKey key) {
        return require(key).handle();
    }

    public ShipFrame frameOf(ShipKey key) {
        return require(key).frame();
    }

    /**
     * Moves and reorients a ship in the world without changing its model-space structure.
     *
     * <p>Issue #9 uses this to prove that a component's ship-local placement is unchanged when the
     * ship's transform changes, and that world-space answers are derived through {@link ShipFrame}.
     *
     * @param key the ship
     * @param at the new world anchor
     * @param rotation the new orientation
     */
    public void reposition(ShipKey key, WorldPoint at, Rotation rotation) {
        FakeShip ship = require(key);
        // Put down somewhere else: under restOnGround its ground is wherever it next stands.
        grounds.remove(key);
        ShipFrame current = ship.frame();
        ship.frame(new ShipFrame(
                current.dimension(), current.modelAnchor(), at, rotation, current.scale()));
    }

    public BlockRegion claimOf(ShipKey key) {
        return require(key).claim();
    }

    /**
     * Every block a ship holds, read-only, for a fixture that must visit each placed block the way a
     * live server's block entities each tick themselves — without sampling the whole extent, which a
     * capital hull's is far too large for ({@code sampleRegion}'s cap refuses it).
     *
     * @param key the ship
     * @return its blocks by ship-local cell, as a live view
     */
    public Map<BlockCell, BlockTypeId> placedBlocks(ShipKey key) {
        return java.util.Collections.unmodifiableMap(require(key).blocks());
    }

    public long nextFrameVersion() {
        return ++publishedFrameVersions;
    }

    /**
     * The last value {@link #nextFrameVersion()} returned, or zero before any frame was published.
     *
     * @return the current published frame version
     */
    public long currentFrameVersion() {
        return publishedFrameVersions;
    }

    public void placeActor(ShipKey key, ActorKey actor, BlockCell cell) {
        require(key).actors().put(Objects.requireNonNull(actor, "actor"), Objects.requireNonNull(cell, "cell"));
    }

    /**
     * @param key a ship
     * @return whether any actor stands aboard it
     */
    boolean hasActors(ShipKey key) {
        return !require(key).actors().isEmpty();
    }

    public void removeActor(ShipKey key, ActorKey actor) {
        require(key).actors().remove(actor);
    }

    /** Withholds the physics view, which is what a tick with no ingested result looks like. */
    public void withholdPhysicsView(ShipKey key, boolean withheld) {
        require(key).physicsViewAvailable(!withheld);
    }

    /** Makes block reads report {@code REGION_NOT_RESIDENT}, as a chunk that is not loaded would. */
    public void markRegionNotResident(ShipKey key, boolean notResident) {
        require(key).regionResident(!notResident);
    }

    /** Injects a late adapter refusal for the next notification-suppressed block transaction. */
    public void refuseNextSilentCommit(ShipKey ship) {
        refusedSilentCommits.add(ship);
    }

    public void setVelocities(ShipKey key, WorldVector linear, WorldVector angular) {
        require(key).velocities(linear, angular);
    }

    /**
     * Replaces a ship's mass and centre of mass, as damage or repair would.
     *
     * <p>Issue #12 uses this to prove that moving the centre of mass changes the allocator's
     * lever arms without any actuator being touched.
     */
    public void setMass(ShipKey key, MassProperties mass) {
        require(key).mass(Objects.requireNonNull(mass, "mass"));
    }

    /**
     * Sets the tensor the physics view reports for one ship, on model axes about the centre of
     * mass. Ships that never call this report a uniform one-metre-cube default; see
     * {@link FakeShip#momentOfInertia()}.
     */
    public void setMomentOfInertia(ShipKey key, InertiaTensor tensor) {
        require(key).momentOfInertia(Objects.requireNonNull(tensor, "tensor"));
    }

    /**
     * Gives a ship the inertia tensor of its own blocks, about the centre of mass those blocks give:
     * each block a uniform one-metre cube of {@code kilogramsPerBlock} at its cell centre, which is
     * how Valkyrien Skies builds a ship's tensor from its blocks.
     *
     * <p>The default one-metre cube is right for a fixture that cares only about translation, and wrong
     * for anything pushed off-centre on a long hull: a force at the end of a thirteen-metre hull meets
     * that hull as if its whole mass sat in one block, so its end is nearly weightless. A fixture whose
     * lever arms matter — a tractor beam's generalised effective mass does — asks for this instead.
     *
     * @param key the ship
     * @param kilogramsPerBlock the mass of one block, as {@link #recentreOnBlocks} takes it
     */
    public void inertiaFromBlocks(ShipKey key, double kilogramsPerBlock) {
        FakeShip ship = require(key);
        if (ship.blocks().isEmpty()) {
            return;
        }
        double cx = 0;
        double cy = 0;
        double cz = 0;
        for (BlockCell cell : ship.blocks().keySet()) {
            cx += cell.x() + 0.5;
            cy += cell.y() + 0.5;
            cz += cell.z() + 0.5;
        }
        int count = ship.blocks().size();
        cx /= count;
        cy /= count;
        cz /= count;
        double m = kilogramsPerBlock;
        double own = m / 6.0;
        double ixx = 0;
        double iyy = 0;
        double izz = 0;
        double ixy = 0;
        double ixz = 0;
        double iyz = 0;
        for (BlockCell cell : ship.blocks().keySet()) {
            double rx = cell.x() + 0.5 - cx;
            double ry = cell.y() + 0.5 - cy;
            double rz = cell.z() + 0.5 - cz;
            ixx += m * (ry * ry + rz * rz) + own;
            iyy += m * (rx * rx + rz * rz) + own;
            izz += m * (rx * rx + ry * ry) + own;
            ixy -= m * rx * ry;
            ixz -= m * rx * rz;
            iyz -= m * ry * rz;
        }
        ship.momentOfInertia(new InertiaTensor(ixx, ixy, ixz, ixy, iyy, iyz, ixz, iyz, izz));
    }

    /**
     * {@link #inertiaFromBlocks(ShipKey, double)} with each block weighed by its type, about the
     * mass-weighted centre {@link #recentreOnBlocks(ShipKey, java.util.function.ToDoubleFunction)} gives.
     *
     * @param key the ship
     * @param kilogramsPerBlock the mass of one block of each type
     */
    public void inertiaFromBlocks(ShipKey key, java.util.function.ToDoubleFunction<BlockTypeId> kilogramsPerBlock) {
        Objects.requireNonNull(kilogramsPerBlock, "kilogramsPerBlock");
        FakeShip ship = require(key);
        if (ship.blocks().isEmpty()) {
            return;
        }
        double total = 0;
        double cx = 0;
        double cy = 0;
        double cz = 0;
        for (Map.Entry<BlockCell, BlockTypeId> block : ship.blocks().entrySet()) {
            double m = kilogramsPerBlock.applyAsDouble(block.getValue());
            total += m;
            cx += m * (block.getKey().x() + 0.5);
            cy += m * (block.getKey().y() + 0.5);
            cz += m * (block.getKey().z() + 0.5);
        }
        cx /= total;
        cy /= total;
        cz /= total;
        double ixx = 0;
        double iyy = 0;
        double izz = 0;
        double ixy = 0;
        double ixz = 0;
        double iyz = 0;
        for (Map.Entry<BlockCell, BlockTypeId> block : ship.blocks().entrySet()) {
            double m = kilogramsPerBlock.applyAsDouble(block.getValue());
            double own = m / 6.0;
            double rx = block.getKey().x() + 0.5 - cx;
            double ry = block.getKey().y() + 0.5 - cy;
            double rz = block.getKey().z() + 0.5 - cz;
            ixx += m * (ry * ry + rz * rz) + own;
            iyy += m * (rx * rx + rz * rz) + own;
            izz += m * (rx * rx + ry * ry) + own;
            ixy -= m * rx * ry;
            ixz -= m * rx * rz;
            iyz -= m * ry * rz;
        }
        ship.momentOfInertia(new InertiaTensor(ixx, ixy, ixz, ixy, iyy, iyz, ixz, iyz, izz));
    }

    /**
     * Opts this world's wrench integration into resting every hull on the ground, standing in for a
     * hull on a pad under Valkyrien Skies' gravity: the ground bears the hull's weight (it never sinks,
     * and rises only if the force on it lifts more than its weight), holds its attitude (its angular
     * velocity is zero), and brakes it with Coulomb friction in the world's horizontal plane — each
     * step, the horizontal velocity the step's force would leave is reduced by at most {@code μ·g·dt}
     * and never reversed. A hull at rest therefore stays at rest until the horizontal force on it
     * exceeds {@code μ·m·g}, and a sliding hull is braked at {@code μ·g}.
     *
     * <p>{@link #linearDamping} is a viscous stand-in: any force, however small, moves a hull through
     * it. The engine's contact is not like that, and a force that never exceeds a grounded hull's
     * static friction moves it not at all — which is the difference between the in-process tow and
     * the first live one (ADR-0072 D13). The coefficient stands for the pair's combined one; which rule
     * the engine under Valkyrien Skies combines the two blocks' own with ({@code vs_mass}: stone 0.6,
     * packed ice 0.02) has not been measured — ADR-0001 records {@code KRUNCH_CLASSIC} as the default
     * backend the live runs use — and the callers take the mean. These are the fake's assumptions, not
     * the engine's measured contact: one coefficient for static and kinetic friction alike, and the
     * attitude held outright (the angular velocity is zeroed every step). The fake has no terrain, so
     * "the ground" is wherever each hull stood when it was first integrated; the friction is taken from
     * the full weight, whatever the force's vertical part. Off (zero) by default. Only meaningful with
     * {@link #integratePublishedWrenches}.
     *
     * <p><b>Taking off and landing</b> (ADR-0081): a hull whose applied force lifts more than its weight
     * rises off its ground, and a hull more than {@value #GROUND_CONTACT_METRES} m above it flies: gravity
     * pulls it (the world's own, or this weight per kilogram when the world has none), nothing bears or
     * brakes it, and it turns freely under {@link #integrateRotation}. It lands when it comes back down to
     * its ground, which stops its fall there. That is how a hull on lift engines hovers over hulls that
     * rest on their pads in one world, as the capture scenario's command ship does.
     *
     * @param coefficient the combined friction coefficient, non-negative
     * @param gravity the hull's weight per kilogram, m/s², positive
     */
    public void restOnGround(double coefficient, double gravity) {
        if (!(coefficient >= 0.0) || !Double.isFinite(coefficient)) {
            throw new IllegalArgumentException("friction must be finite and non-negative, got " + coefficient);
        }
        if (!(gravity > 0.0) || !Double.isFinite(gravity)) {
            throw new IllegalArgumentException("gravity must be finite and positive, got " + gravity);
        }
        this.groundFrictionCoefficient = coefficient;
        this.groundGravity = gravity;
    }

    /**
     * Under {@link #restOnGround}, lets a grounded hull turn about the world's vertical under the torque on her,
     * braked by her ground friction, instead of holding her attitude outright. Live, a Drone pushed by one face
     * swings slowly round on her pad (the windowless tow of 31 December, ADR-0072); the held attitude never did.
     * Off by default.
     *
     * @param enabled whether grounded hulls turn about the vertical
     */
    public void turnOnGround(boolean enabled) {
        this.turnOnGround = enabled;
    }

    /**
     * Opts this world into deterministic integration of published wrenches.
     *
     * <p>Off by default so every pre-existing consumer keeps the echo-only fake it was written
     * against. When on, each {@link #simulatePhysicsTick} applies the held actuator frame's wrench
     * over one {@code 1/60} s step — ADR-0011's measured cadence — with explicit Euler: force
     * through {@code F = m·a} on the frame's rotation, torque through the model-axes tensor about
     * the centre of mass, and position through the updated linear velocity. Orientation is
     * deliberately held constant: {@code Rotation} has no composition operation, and the angular
     * velocity change is the observable that proves a torque was real. This is Issue #12's
     * fake-adapter motion verification, not a physics engine.
     */
    public void integratePublishedWrenches(boolean enabled) {
        this.integratePublishedWrenches = enabled;
    }

    /**
     * Opts this world's wrench integration into a linear damping, per second, standing in for the
     * friction a hull resting on the ground feels live. Off (zero) by default: without it a hull
     * with no reverse thrust never comes to rest after All Stop, which is true in vacuum and not on
     * a pad. Only meaningful with {@link #integratePublishedWrenches}.
     *
     * @param perSecond the fraction of velocity lost per second, as {@code v *= exp(-perSecond * dt)}
     */
    public void linearDamping(double perSecond) {
        if (!(perSecond >= 0.0) || !Double.isFinite(perSecond)) {
            throw new IllegalArgumentException("damping must be finite and non-negative, got " + perSecond);
        }
        this.linearDampingPerSecond = perSecond;
    }

    /**
     * Applies one world-authored edit and emits the P2-shaped notification with no plan id.
     *
     * <p>This is the fake counterpart of a Minecraft placement/break callback. It exists so
     * topology consumers prove that authored edits and P8 Voidcraft commits use the same bounded
     * listener path without pretending the authored edit was an admitted mutation plan.
     */
    public void authorBlockChange(ShipKey key, BlockMutation mutation) {
        Objects.requireNonNull(mutation, "mutation");
        FakeShip ship = require(key);
        BlockTypeId previous = ship.blocks().get(mutation.cell());
        boolean occupied = previous != null;
        StructureChangeKind kind;
        if (mutation instanceof BlockMutation.RemoveBlock) {
            if (!occupied) {
                return;
            }
            ship.blocks().remove(mutation.cell());
            ship.facings().remove(mutation.cell());
            ship.properties().remove(mutation.cell());
            kind = StructureChangeKind.BLOCKS_REMOVED;
        } else if (mutation instanceof BlockMutation.SetBlock set) {
            ship.blocks().put(set.cell(), set.type());
            ship.facings().remove(set.cell());
            // A placement keeps the state the placed block chose (a player's shield emitter remembers it was placed,
            // ADR-0048 Amendment 1), as a committed plan's SetBlock already does below.
            if (set.properties().isEmpty()) {
                ship.properties().remove(set.cell());
            } else {
                ship.properties().put(set.cell(), set.properties());
            }
            kind = occupied
                    ? StructureChangeKind.BLOCKS_REPLACED
                    : StructureChangeKind.BLOCKS_ADDED;
        } else {
            throw new IllegalArgumentException("unknown fake block mutation " + mutation.getClass());
        }
        reportReplacement(ship, mutation.cell(), previous);
        ShipStructureChange change = new ShipStructureChange(
                ship.handle(), BlockRegion.of(mutation.cell()), kind, tick, Optional.empty());
        for (ShipStructureListener listener : List.copyOf(structureListeners)) {
            listener.onStructureChanged(change);
        }
    }

    /**
     * Puts a directional block down, facing and all, the way a player would.
     *
     * <p>{@link #authorBlockChange} exists already, but a {@link BlockMutation} names a type and
     * nothing else, so it cannot express the one fact Issue #130 turns into a thrust axis. This is
     * the fake's equivalent of Minecraft handing {@code getStateForPlacement} a look direction:
     * the cell gets a type and a facing in one authored edit, and the same bounded structure
     * notification follows.
     *
     * <p>Calling it on a cell that already holds this block type is a <b>rotation</b>, which is a
     * real thing a player can do and a real thing discovery has to notice — in Minecraft it
     * arrives as an ordinary {@code setBlock} of a new block state, which is exactly the hook
     * {@code LevelBlockChangeMixin} observes.
     *
     * @param key the ship
     * @param cell the ship-local cell
     * @param type the block type placed
     * @param facing the way it points
     */
    public void placeOriented(ShipKey key, BlockCell cell, BlockTypeId type, BlockFacing facing) {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(facing, "facing");
        FakeShip ship = require(key);
        BlockTypeId previous = ship.blocks().put(cell, type);
        ship.facings().put(cell, facing);
        reportReplacement(ship, cell, previous);
        ShipStructureChange change = new ShipStructureChange(
                ship.handle(),
                BlockRegion.of(cell),
                previous != null ? StructureChangeKind.BLOCKS_REPLACED : StructureChangeKind.BLOCKS_ADDED,
                tick,
                Optional.empty());
        for (ShipStructureListener listener : List.copyOf(structureListeners)) {
            listener.onStructureChanged(change);
        }
    }

    /** Sets the exact replacement observer used by a server composition. */
    public void onBlockReplacement(java.util.function.BiConsumer<ShipKey, BlockCell> listener) {
        blockReplaced = Objects.requireNonNull(listener, "listener");
    }

    private void reportReplacement(FakeShip ship, BlockCell cell, BlockTypeId previous) {
        if (!Objects.equals(previous, ship.blocks().get(cell))) {
            blockReplaced.accept(ship.handle().ship(), cell);
        }
    }

    /**
     * What phase P0 does: reconcile the loaded set and quarantine anything fatal.
     *
     * <p>ADR-0006 D3 puts an obligation on this issue by name — the adapter must report the scale
     * fault "during phase P0's reconciliation, so that the quarantine happens before the tick
     * proceeds to any phase that queries the locator". A ship must not be observed as {@code ACTIVE}
     * at scale for a whole tick, and this is the method that makes that true.
     */
    public void reconcileLifecycle() {
        for (FakeShip ship : List.copyOf(ships.values())) {
            boolean live = ship.state() == ShipLifecycleState.ACTIVE
                    || ship.state() == ShipLifecycleState.DISCOVERED;
            if (live && !ship.frame().isUnitScale()) {
                transition(ship, ShipLifecycleState.MISSING, LifecycleReason.FATAL_ERROR);
            }
        }
    }

    /**
     * Makes a ship's single-cell block reads refuse every cell outside the ship's own block extent
     * with {@code REGION_NOT_RESIDENT}. That is any walk past the hull on a live server, beyond the
     * two chunks the Valkyrien Skies adapter keeps resident around it (ADR-0030 D2 as amended,
     * ADR-0057 D4). Every other read in this fake is resident, which is more
     * permissive than live, and Issue #171's live run found two consumers — a weapon's own-hull walk
     * and the damage pipeline's ray — that only worked because of it. Region reads are not affected.
     *
     * @param key the ship
     */
    public void residentOnlyWithinHull(ShipKey key) {
        residentOnlyWithinHull.add(Objects.requireNonNull(key, "key"));
    }

    /**
     * Makes a ship's cell reads and writes refuse, with {@code REGION_NOT_RESIDENT}, every cell whose {@code x} or
     * {@code z} is more than {@code cells} beyond her block extent and what {@link ShipBlockPort#holdResident} holds
     * for her. That is the live adapter since ADR-0030's fifth amendment: two chunks round the chunks her bound
     * touches, so 32 cells at the least, and any height. A hold here lasts until the next one replaces it.
     *
     * @param key the ship
     * @param cells how far beyond her extent and hold a cell is still resident
     */
    public void residentWithinHullPlus(ShipKey key, int cells) {
        if (cells < 0) {
            throw new IllegalArgumentException("cells must not be negative: " + cells);
        }
        residentWithinHullPlus.put(Objects.requireNonNull(key, "key"), cells);
    }

    /**
     * {@link #residentWithinHullPlus(ShipKey, int)} for every ship, those this world has not made yet included, so a
     * ship built and written to in the tick she is made is held to it from her first write.
     *
     * @param cells how far beyond a ship's extent and hold a cell is still resident
     */
    public void everyShipResidentWithinHullPlus(int cells) {
        if (cells < 0) {
            throw new IllegalArgumentException("cells must not be negative: " + cells);
        }
        everyShipResidentWithinHullPlus = cells;
    }

    /** @return what the last {@link ShipBlockPort#holdResident} for the ship held, if anything */
    public Optional<BlockRegion> heldResident(ShipKey key) {
        return Optional.ofNullable(heldResident.get(Objects.requireNonNull(key, "key")));
    }

    private boolean beyondResidency(FakeShip ship, BlockCell cell) {
        Integer margin = residentWithinHullPlus.get(ship.key());
        if (margin == null && everyShipResidentWithinHullPlus >= 0) {
            margin = everyShipResidentWithinHullPlus;
        }
        if (margin == null) {
            return false;
        }
        return !withinPlus(blockExtentOf(ship).orElse(null), cell, margin)
                && !withinPlus(heldResident.get(ship.key()), cell, margin);
    }

    private static boolean withinPlus(BlockRegion region, BlockCell cell, int margin) {
        return region != null && cell.x() >= region.min().x() - margin && cell.x() <= region.max().x() + margin
                && cell.z() >= region.min().z() - margin && cell.z() <= region.max().z() + margin;
    }

    /** Takes a ship out of the loaded set and durably suspends it, as the quiesce protocol does. */
    public void suspend(ShipKey key) {
        FakeShip ship = require(key);
        transition(ship, ShipLifecycleState.QUIESCING, LifecycleReason.ABSENT_FROM_LOADED_SET);
        transition(ship, ShipLifecycleState.SUSPENDED, LifecycleReason.PERSISTENCE_ACKNOWLEDGED);
    }

    /** Brings a suspended ship back, gated on an index build as ADR-0002 D4 requires. */
    public void reload(ShipKey key) {
        beginReload(key);
        publishReloadIndex(key);
    }

    /** Enters DISCOVERED and publishes the lifecycle event that schedules an index build. */
    public void beginReload(ShipKey key) {
        FakeShip ship = require(key);
        transition(ship, ShipLifecycleState.DISCOVERED, LifecycleReason.APPEARED_IN_LOADED_SET);
    }

    /** Publishes a caller-verified completed reload index. */
    public void publishReloadIndex(ShipKey key) {
        FakeShip ship = require(key);
        transition(ship, ShipLifecycleState.ACTIVE, LifecycleReason.INDEX_BUILD_PUBLISHED);
    }

    /** A connectivity hint that never resolves, so the reconciliation deadline quarantines the ship. */
    public void unresolvedSplit(ShipKey key) {
        FakeShip ship = require(key);
        transition(ship, ShipLifecycleState.RECONCILING, LifecycleReason.IDENTITY_CHANGE_HINT);
        transition(ship, ShipLifecycleState.MISSING, LifecycleReason.RECONCILIATION_DEADLINE_EXPIRED);
    }

    /** Tombstones and prunes one loaded ship after publishing its retirement fence. */
    public void retire(ShipKey key) {
        FakeShip ship = require(key);
        transition(ship, ShipLifecycleState.RETIRED, LifecycleReason.RETENTION_WINDOW_EXPIRED);
        ships.remove(key);
    }

    /**
     * Drops a ship as a killed process would: no lifecycle event, no retirement fence, nothing told to any listener.
     * For a harness that models a hard stop and then builds the application again over this world.
     *
     * @param key the ship to drop
     */
    void forget(ShipKey key) {
        ships.remove(Objects.requireNonNull(key, "key"));
    }

    /**
     * Gives a ship a freshly minted key and nothing else, as the identity store does for a ship it re-discovers after
     * a hard stop it never wrote a mapping for. Silent, like {@link #forget}.
     *
     * @param key the ship's current key
     * @return the key it has now: the next one this world would have minted
     */
    ShipKey remint(ShipKey key) {
        FakeShip old = require(key);
        ShipKey fresh = new ShipKey(nextShipKey++);
        FakeShip moved = new FakeShip(fresh, old.frame(), old.mass(), old.claim(), RESULT_RING_CAPACITY);
        moved.blocks().putAll(old.blocks());
        moved.facings().putAll(old.facings());
        moved.properties().putAll(old.properties());
        moved.actors().putAll(old.actors());
        ships.remove(key);
        ships.put(fresh, moved);
        return fresh;
    }

    /**
     * Exchanges the keys of two ships, the hazard ADR-0111 fact 5 names: after a hard stop the identity store mints the
     * keys again from an older counter, and a key a stored record holds can name another ship. Silent, like
     * {@link #remint}.
     *
     * @param a one ship's key
     * @param b the other's
     */
    void swap(ShipKey a, ShipKey b) {
        FakeShip first = require(a);
        FakeShip second = require(b);
        FakeShip movedFirst = new FakeShip(b, first.frame(), first.mass(), first.claim(), RESULT_RING_CAPACITY);
        movedFirst.blocks().putAll(first.blocks());
        movedFirst.facings().putAll(first.facings());
        movedFirst.properties().putAll(first.properties());
        movedFirst.actors().putAll(first.actors());
        FakeShip movedSecond = new FakeShip(a, second.frame(), second.mass(), second.claim(), RESULT_RING_CAPACITY);
        movedSecond.blocks().putAll(second.blocks());
        movedSecond.facings().putAll(second.facings());
        movedSecond.properties().putAll(second.properties());
        movedSecond.actors().putAll(second.actors());
        ships.put(b, movedFirst);
        ships.put(a, movedSecond);
    }

    /**
     * Begins a fenced move, as the warp's corridor move and its turn on the spot do (ADR-0171): the ship is fenced
     * into RECONCILING, and stays there until {@link #settleFencedMove}.
     *
     * @param key the ship
     */
    public void beginFencedMove(ShipKey key) {
        transition(require(key), ShipLifecycleState.RECONCILING, LifecycleReason.DIMENSION_CHANGED);
    }

    /**
     * Ends a fenced move where it put the ship: ACTIVE again, under a new handle.
     *
     * @param key the ship
     * @param at where the move put her
     */
    public void settleFencedMove(ShipKey key, WorldPoint at) {
        FakeShip ship = require(key);
        ship.frame(new ShipFrame(ship.frame().dimension(), ship.frame().modelAnchor(), at, ship.frame().rotation(),
                ship.frame().scale()));
        transition(ship, ShipLifecycleState.ACTIVE, LifecycleReason.INDEX_BUILD_PUBLISHED);
    }

    /** Moves a ship to another dimension the way ADR-0002 requires: through RECONCILING. */
    public void moveToDimension(ShipKey key, DimensionKey dimension, WorldPoint at) {
        FakeShip ship = require(key);
        transition(ship, ShipLifecycleState.RECONCILING, LifecycleReason.DIMENSION_CHANGED);
        ship.frame(new ShipFrame(dimension, ship.frame().modelAnchor(), at,
                ship.frame().rotation(), ship.frame().scale()));
        transition(ship, ShipLifecycleState.ACTIVE, LifecycleReason.INDEX_BUILD_PUBLISHED);
    }

    /**
     * Produces one physics result for a ship, as the physics thread would.
     *
     * <p>Goes through the real bridge, so a caller that then drains gets the real ordering, the real
     * bound, and the real drop count rather than a queue a test can reach into.
     */
    public void simulatePhysicsTick(ShipKey key) {
        FakeShip ship = require(key);
        ship.physTickIndex(ship.physTickIndex() + 1L);
        ShipPhysicsBridge bridge = ship.bridge();
        ShipPhysicsBridge.Incarnation incarnation = bridge.incarnation();
        if (!ship.frame().isUnitScale()) {
            // A scaled ship has no physics view at all: ShipKinematics cannot be constructed around
            // a scaled frame, which is ADR-0006 D3's structural containment.
            return;
        }
        Optional<ActuatorFrame> held = incarnation.mailbox().read();
        if (integratePublishedWrenches && held.isPresent() && !anchored.contains(key)) {
            integrate(ship, held.get().wrench());
        }
        // Echo the held frame's identity when there is one, as the live adapter does; otherwise
        // keep the pre-Issue-12 echo so existing consumers see the fake they were written against.
        long frameVersion = held.map(ActuatorFrame::frameVersion)
                .orElse(Math.max(1L, publishedFrameVersions));
        ActuatorGeneration generation =
                held.map(ActuatorFrame::generation).orElse(ActuatorGeneration.INITIAL);
        bridge.acceptResult(incarnation, new PhysicsResultFrame(
                incarnation.ship(),
                frameVersion,
                generation,
                snapshotOf(ship, incarnation.ship())), System.nanoTime());
    }

    /**
     * Opts this world's wrench integration into a downward world acceleration, standing in for the
     * gravity Valkyrien Skies integrates every ship under. Off (zero) by default, which is the world
     * every earlier test was written against. Only meaningful with {@link #integratePublishedWrenches}.
     *
     * @param metresPerSecondSquared the downward acceleration
     */
    public void gravity(double metresPerSecondSquared) {
        if (!(metresPerSecondSquared >= 0.0) || !Double.isFinite(metresPerSecondSquared)) {
            throw new IllegalArgumentException("gravity must be finite and non-negative, got "
                    + metresPerSecondSquared);
        }
        this.gravityMetresPerSecondSquared = metresPerSecondSquared;
    }

    /**
     * Holds one hull where it is: its published wrenches are not integrated, so it neither falls under
     * {@link #gravity} nor moves under its own thrust. It stands in for a hull resting on its pad on real
     * ground, which this world has none of, beside a hull that flies.
     *
     * @param ship the hull
     */
    public void anchor(ShipKey ship) {
        anchored.add(require(ship).key());
    }

    /**
     * Also turns a ship by its angular velocity each integrated step, where it otherwise holds its
     * attitude whatever torque it is given. Off by default, so fixtures that aim a fixed turret by the
     * hull's built attitude keep it; a test of attitude control turns it on.
     *
     * @param enabled whether integration turns hulls
     */
    public void integrateRotation(boolean enabled) {
        integrateRotation = enabled;
    }

    /** One explicit-Euler step of the held wrench; see {@link #integratePublishedWrenches}. */
    private void integrate(FakeShip ship, Wrench wrench) {
        double step = PHYSICS_STEP_SECONDS;
        double mass = ship.mass().massKg();
        Rotation rotation = ship.frame().rotation();
        WorldVector forceInWorld = rotation.rotate(wrench.forceNewtons());
        GroundMark ground = groundGravity > 0.0
                ? grounds.computeIfAbsent(ship.key(), key -> new GroundMark(ship.frame().modelAnchor(),
                        ship.frame().worldAnchor().y()))
                : null;
        boolean onGround = ground != null
                && ship.frame().toWorld(ground.point()).y() <= ground.worldY() + GROUND_CONTACT_METRES;
        WorldVector free = ship.linearVelocity().plus(forceInWorld.scaled(step / mass));
        WorldVector linear;
        if (ground != null && !onGround) {
            // In the air: its weight pulls it, and nothing bears or brakes it.
            double fall = Math.max(gravityMetresPerSecondSquared, groundGravity);
            linear = free.plus(new WorldVector(0.0, -fall * step, 0.0));
        } else {
            linear = grounded(free.plus(new WorldVector(0.0, -gravityMetresPerSecondSquared * step, 0.0)), step);
        }
        linear = linear.scaled(Math.exp(-linearDampingPerSecond * step));
        // One shared adjugate inverse (InertiaTensor#inverseTimes), the same one the tractor beam's
        // effective mass uses (ADR-0072); a fixture tensor whose determinant vanishes is a defect.
        ModelVector angularDeltaInModel =
                ship.momentOfInertia().inverseTimes(wrench.torqueNewtonMetres()).scaled(step);
        WorldVector freeAngular = ship.angularVelocity().plus(rotation.rotate(angularDeltaInModel));
        WorldVector angular = onGround
                ? (turnOnGround ? groundedYaw(ship, freeAngular, step) : WorldVector.ZERO)
                : freeAngular;
        ShipFrame frame = ship.frame();
        ShipFrame next = new ShipFrame(
                frame.dimension(),
                frame.modelAnchor(),
                frame.worldAnchor().plus(linear.scaled(step)),
                integrateRotation || turnOnGround ? turned(frame.rotation(), angular, step) : frame.rotation(),
                frame.scale());
        if (ground != null) {
            double below = ground.worldY() - next.toWorld(ground.point()).y();
            if (below > 0.0) {
                // Landed: it stops on its ground rather than falling through it.
                next = new ShipFrame(next.dimension(), next.modelAnchor(),
                        next.worldAnchor().plus(new WorldVector(0.0, below, 0.0)), next.rotation(), next.scale());
                linear = new WorldVector(linear.x(), Math.max(0.0, linear.y()), linear.z());
            }
        }
        ship.velocities(linear, angular);
        ship.frame(next);
    }

    /**
     * {@link #restOnGround}: the ground bears the weight — the vertical velocity loses {@code g·dt} and
     * never goes below zero — and the horizontal part is reduced by at most {@code μ·g·dt} and never
     * reversed. A hull at rest whose applied force would give it less than that stays put (static
     * friction); a sliding hull loses exactly that (kinetic friction).
     */
    private WorldVector grounded(WorldVector velocity, double step) {
        if (!(groundGravity > 0.0)) {
            return velocity;
        }
        double vertical = Math.max(0.0, velocity.y() - groundGravity * step);
        double brake = groundFrictionCoefficient * groundGravity * step;
        double horizontal = Math.hypot(velocity.x(), velocity.z());
        if (horizontal <= brake) {
            return new WorldVector(0.0, vertical, 0.0);
        }
        double kept = (horizontal - brake) / horizontal;
        return new WorldVector(velocity.x() * kept, vertical, velocity.z() * kept);
    }

    /**
     * {@link #turnOnGround}: only the turn about the world's vertical is kept, and it is braked by Coulomb friction
     * as the slide is: by at most {@code μ·g·dt / r} a step, {@code r} the hull's radius of gyration about her up
     * axis ({@code √(I/m)}), and never reversed. A hull at rest stays square until the torque on her exceeds what
     * her friction holds; pitch and roll stay held by the ground.
     */
    private WorldVector groundedYaw(FakeShip ship, WorldVector angular, double step) {
        double mass = ship.mass().massKg();
        double inertia = ship.momentOfInertia().times(new ModelVector(0.0, 1.0, 0.0)).y();
        double radius = inertia > 0.0 && mass > 0.0 ? Math.sqrt(inertia / mass) : 1.0;
        double brake = groundFrictionCoefficient * groundGravity * step / Math.max(radius, 1e-6);
        double yaw = angular.y();
        if (Math.abs(yaw) <= brake) {
            return WorldVector.ZERO;
        }
        return new WorldVector(0.0, yaw - Math.copySign(brake, yaw), 0.0);
    }

    /** {@code rotation} turned by a world-axis angular velocity for one step: {@code dq · q}. */
    private static Rotation turned(Rotation rotation, WorldVector angular, double step) {
        double rate = Math.sqrt(angular.x() * angular.x() + angular.y() * angular.y() + angular.z() * angular.z());
        if (rate < 1e-12) {
            return rotation;
        }
        double half = rate * step / 2.0;
        double sine = Math.sin(half) / rate;
        double dx = angular.x() * sine;
        double dy = angular.y() * sine;
        double dz = angular.z() * sine;
        double dw = Math.cos(half);
        return Rotation.normalized(
                dw * rotation.x() + dx * rotation.w() + dy * rotation.z() - dz * rotation.y(),
                dw * rotation.y() - dx * rotation.z() + dy * rotation.w() + dz * rotation.x(),
                dw * rotation.z() + dx * rotation.y() - dy * rotation.x() + dz * rotation.w(),
                dw * rotation.w() - dx * rotation.x() - dy * rotation.y() - dz * rotation.z());
    }

    /** The bridge behind one ship, for the concurrency and staleness tests that drive it directly. */
    public ShipPhysicsBridge bridgeOf(ShipKey key) {
        return require(key).bridge();
    }

    /**
     * Builds a result frame the way the physics thread would, against a handle the caller chooses.
     *
     * <p>Letting the caller choose the handle is the whole value: it is how a test produces the
     * frame a listener that has not noticed a lifecycle transition would still be writing.
     */
    public PhysicsResultFrame resultFrameFor(ShipKey key, ShipHandle handle, long frameVersion) {
        FakeShip ship = require(key);
        return new PhysicsResultFrame(
                handle, frameVersion, ActuatorGeneration.INITIAL, snapshotOf(ship, handle));
    }

    // -----------------------------------------------------------------
    // Internals
    // -----------------------------------------------------------------

    private FakeShip require(ShipKey key) {
        FakeShip ship = ships.get(Objects.requireNonNull(key, "key"));
        if (ship == null) {
            throw new IllegalArgumentException("no fake ship for " + key);
        }
        return ship;
    }

    private void transition(FakeShip ship, ShipLifecycleState target, LifecycleReason reason) {
        ShipHandle before = ship.handle();
        ShipHandle after = new ShipHandle(ship.key(), before.epoch().next());
        ShipLifecycleTransition change =
                new ShipLifecycleTransition(before, after, ship.state(), target, reason, tick);
        ship.advanceTo(after, target);
        // Every transition ends an incarnation, so the bridge is re-pointed on every one of them.
        // ADR-0002's heavier fence — cancelling jobs, invalidating queued commands — additionally
        // applies when `change.runsLifecycleFence()`, and belongs to the issues that own those.
        ship.bridge().fence(after);
        for (ShipLifecycleListener listener : List.copyOf(lifecycleListeners)) {
            listener.onLifecycleTransition(change);
        }
    }

    /**
     * The reason a call against {@code requested} cannot be served, or empty when it can.
     *
     * <p>A handle that is not the ship's current one is {@code EPOCH_SUPERSEDED} whichever direction
     * it differs in. A caller holding a <i>future</i> epoch is holding an incarnation that has not
     * happened, and answering for the ship that exists today is exactly the silent substitution
     * ADR-0006 D1 introduced handles to prevent.
     */
    private Optional<ShipFault> refusalFor(ShipHandle requested) {
        FakeShip ship = ships.get(requested.ship());
        if (ship == null) {
            return Optional.of(ShipFault.of(FaultCode.SHIP_UNKNOWN, requested));
        }
        if (!requested.equals(ship.handle())) {
            return Optional.of(ShipFault.of(FaultCode.EPOCH_SUPERSEDED, requested));
        }
        if (ship.state() != ShipLifecycleState.ACTIVE) {
            return Optional.of(ShipFault.of(ship.state().commandRefusal().orElseThrow(), requested));
        }
        return Optional.empty();
    }

    /** Block reads are the sole Ship API capability admitted while an index build is DISCOVERED. */
    private Optional<ShipFault> blockReadRefusalFor(ShipHandle requested) {
        FakeShip ship = ships.get(requested.ship());
        if (ship == null) {
            return Optional.of(ShipFault.of(FaultCode.SHIP_UNKNOWN, requested));
        }
        if (!requested.equals(ship.handle())) {
            return Optional.of(ShipFault.of(FaultCode.EPOCH_SUPERSEDED, requested));
        }
        if (ship.state() != ShipLifecycleState.ACTIVE
                && ship.state() != ShipLifecycleState.DISCOVERED) {
            return Optional.of(ShipFault.of(ship.state().commandRefusal().orElseThrow(), requested));
        }
        return Optional.empty();
    }

    /**
     * The bounding box of a ship's blocks, which is what {@code extentOf} answers and what the
     * locator narrows by.
     *
     * <p>Kept between changes by the ship's block store ({@link FakeShip#extent}), which counts
     * every mutation itself, rather than recomputed on every read: a capital hull of a million blocks
     * is asked for its extent several times a tick (Issue #279), and a cache invalidated by
     * {@code commit} would be a second thing that can be wrong where one counted by the store's own
     * mutators cannot miss a change.
     */
    private static Optional<BlockRegion> blockExtentOf(FakeShip ship) {
        return ship.extent();
    }

    private ShipKinematics snapshotOf(FakeShip ship, ShipHandle handle) {
        return new ShipKinematics(
                handle,
                ship.frame(),
                ship.mass(),
                ship.momentOfInertia(),
                ship.linearVelocity(),
                ship.angularVelocity(),
                tick,
                ship.physTickIndex());
    }

    private static <T> ShipResult<T> refuse(ShipFault fault) {
        return ShipResult.unavailable(fault);
    }

    // -----------------------------------------------------------------
    // Port implementations
    // -----------------------------------------------------------------

    private final class Directory implements ShipDirectory {

        @Override
        public ShipResult<ShipHandle> resolve(ShipKey key) {
            FakeShip ship = ships.get(Objects.requireNonNull(key, "key"));
            if (ship == null) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_UNKNOWN));
            }
            if (!ship.state().acceptsCommands()) {
                return ShipResult.unavailable(
                        ShipFault.of(ship.state().commandRefusal().orElseThrow(), ship.handle()));
            }
            return ShipResult.of(ship.handle());
        }

        @Override
        public ShipResult<ShipLifecycleState> stateOf(ShipKey key) {
            FakeShip ship = ships.get(Objects.requireNonNull(key, "key"));
            return ship == null
                    ? ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_UNKNOWN))
                    : ShipResult.of(ship.state());
        }

        @Override
        public Set<ShipHandle> activeShips() {
            List<ShipHandle> active = new ArrayList<>();
            for (FakeShip ship : ships.values()) {
                if (ship.state() == ShipLifecycleState.ACTIVE) {
                    active.add(ship.handle());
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
                return refuse(refusal.get());
            }
            FakeShip ship = ships.get(handle.ship());
            if (!ship.frame().isUnitScale()) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.UNSUPPORTED_SHIP_SCALE, handle));
            }
            return ShipResult.of(ship.frame());
        }

        @Override
        public ShipResult<ShipKinematics> kinematicsOf(ShipHandle handle) {
            Optional<ShipFault> refusal = refusalFor(handle);
            if (refusal.isPresent()) {
                return refuse(refusal.get());
            }
            FakeShip ship = ships.get(handle.ship());
            // The same refusal as frameOf, and not a duplicated accident: a snapshot embeds the
            // frame, so refusing in one place and not the other hands out exactly what was refused.
            if (!ship.frame().isUnitScale()) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.UNSUPPORTED_SHIP_SCALE, handle));
            }
            if (!ship.physicsViewAvailable()) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.PHYSICS_VIEW_UNAVAILABLE, handle));
            }
            return ShipResult.of(snapshotOf(ship, handle));
        }
    }

    private final class Locator implements ShipLocatorPort {

        @Override
        public Set<ShipHandle> activeShips() {
            return directory().activeShips();
        }

        @Override
        public Optional<ShipHandle> shipManagingChunkAt(DimensionKey dimension, WorldPoint point) {
            Objects.requireNonNull(dimension, "dimension");
            Objects.requireNonNull(point, "point");
            for (FakeShip ship : ships.values()) {
                if (ship.state() != ShipLifecycleState.ACTIVE || !ship.frame().dimension().equals(dimension)) {
                    continue;
                }
                if (claimContains(ship, point)) {
                    return Optional.of(ship.handle());
                }
            }
            return Optional.empty();
        }

        @Override
        public Optional<ShipBlockSite> shipOwningPlacedBlock(PlacedBlock block) {
            DimensionKey dimension = block.world();
            BlockCell placement = block.cell();
            for (FakeShip ship : ships.values()) {
                if (ship.state() != ShipLifecycleState.ACTIVE
                        || !ship.frame().dimension().equals(dimension)
                        || block.ship().isPresent() && !block.ship().orElseThrow().equals(ship.handle())) {
                    continue;
                }
                // Claim membership alone, deliberately, and unlike claimContains below. The live
                // lookup this mirrors is Valkyrien Skies' getShipManagingBlock, which answers
                // "which ship owns this shipyard position" straight out of the chunk-claim index —
                // it does not narrow by the ship's world volume first, because a stored block
                // position never was a world position. Adding an occupancy test here would make
                // this fake *stricter* than the live contract: a console standing in a claimed cell
                // that holds no ship block binds live and would refuse here.
                //
                // **Where this fake is nonetheless more permissive than live, stated rather than
                // glossed.** Valkyrien Skies partitions the level's coordinate space: its shipyard
                // region begins millions of blocks out, and getShipManagingBlock answers null for
                // everything before it, so no ordinary-world coordinate can fall inside any claim.
                // This fake's ships are authored at origin-adjacent claims — the plate ship's is
                // (0,-64,0)..(15,320,15) — so a cell of what a test means as "the ordinary world"
                // can fall inside one, and this method will answer for it where the live one would
                // not. Reproducing the partition would mean moving every fake ship's cells into a
                // far band, which is a change to fixtures a dozen suites index by hand.
                //
                // The consequence for a consumer is one thing: a test that needs the "no owning
                // ship" case must pick a cell outside every ship's claim rather than assume a
                // small coordinate is off-ship. PhysicalStationBindingTest does exactly that.
                if (ship.claim().contains(placement)) {
                    return Optional.of(new ShipBlockSite(ship.handle(), placement));
                }
            }
            return Optional.empty();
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
            List<ShipHandle> found = new ArrayList<>();
            for (FakeShip ship : ships.values()) {
                if (ship.state() != ShipLifecycleState.ACTIVE
                        || !ship.frame().dimension().equals(box.dimension())) {
                    continue;
                }
                if (worldBoundsIntersect(ship, box)) {
                    found.add(ship.handle());
                }
            }
            return ShipResult.of(List.copyOf(found));
        }

        /**
         * Whether the ship's world bounding box — its occupied block extent, carried through its
         * live frame — overlaps the box.
         *
         * <p>This is what Valkyrien Skies' own {@code getShipsIntersecting} answers from, and what
         * this fake answered from the anchor alone until Issue #226's review: an anchor-only test
         * cannot see a hull a thin box passes straight through, and the segment sweep a beam and a
         * torpedo fuse share now finds its candidates here.
         */
        private boolean worldBoundsIntersect(FakeShip ship, WorldAabb box) {
            Optional<BlockRegion> extent = blockExtentOf(ship);
            if (extent.isEmpty()) {
                return false;
            }
            BlockCell low = extent.orElseThrow().min();
            BlockCell high = extent.orElseThrow().max();
            double minX = Double.POSITIVE_INFINITY;
            double minY = Double.POSITIVE_INFINITY;
            double minZ = Double.POSITIVE_INFINITY;
            double maxX = Double.NEGATIVE_INFINITY;
            double maxY = Double.NEGATIVE_INFINITY;
            double maxZ = Double.NEGATIVE_INFINITY;
            for (int corner = 0; corner < 8; corner++) {
                WorldPoint world = ship.frame().toWorld(new ModelPoint(
                        (corner & 1) == 0 ? low.x() : high.x() + 1.0,
                        (corner & 2) == 0 ? low.y() : high.y() + 1.0,
                        (corner & 4) == 0 ? low.z() : high.z() + 1.0));
                minX = Math.min(minX, world.x());
                minY = Math.min(minY, world.y());
                minZ = Math.min(minZ, world.z());
                maxX = Math.max(maxX, world.x());
                maxY = Math.max(maxY, world.y());
                maxZ = Math.max(maxZ, world.z());
            }
            return minX <= box.max().x() && maxX >= box.min().x()
                    && minY <= box.max().y() && maxY >= box.min().y()
                    && minZ <= box.max().z() && maxZ >= box.min().z();
        }

        @Override
        public double maxIntersectionEdgeMetres() {
            return MAX_INTERSECTION_EDGE_METRES;
        }

        private boolean claimContains(FakeShip ship, WorldPoint point) {
            try {
                BlockCell cell = ship.frame().toModel(point).containingCell();
                // Both bounds, and the second one is here because a live run found it missing.
                //
                // A Valkyrien Skies chunk claim is full height, so a claim test alone answers "yes"
                // for a point two hundred metres above the ship — this fake used to, and the live
                // adapter never did, because the engine narrows by the ship's world volume first.
                // Issue #7's non-goal is that the fake must never be more permissive than the live
                // contract, and that was exactly a breach of it, in the direction that matters:
                // a subsystem tested here would have passed and then missed on a real server.
                return ship.claim().contains(cell)
                        && blockExtentOf(ship).map(extent -> extent.contains(cell)).orElse(false);
            } catch (IllegalArgumentException outsideBlockRange) {
                // A world point that maps outside the block index range is not in any claim. This is
                // the ordinary answer for a distant point, not a fault.
                return false;
            }
        }
    }

    /**
     * Switches whole-section reads ({@link ShipBlockPort#readSection}) on or off, so a test can run
     * the same ship through both read paths and compare what they author (Issue #270).
     *
     * @param enabled true to answer section reads, false to be read a cell at a time
     */
    public void sectionReads(boolean enabled) {
        this.sectionReads = enabled;
    }

    private final class Blocks implements ShipBlockPort {

        @Override
        public java.util.OptionalInt occupiedBlockCountOf(ShipHandle handle) {
            if (blockReadRefusalFor(handle).isPresent()) {
                return java.util.OptionalInt.empty();
            }
            FakeShip ship = ships.get(handle.ship());
            return ship.regionResident()
                    ? java.util.OptionalInt.of(ship.blocks().size())
                    : java.util.OptionalInt.empty();
        }

        @Override
        public ShipResult<BlockRegion> extentOf(ShipHandle handle) {
            Optional<ShipFault> refusal = blockReadRefusalFor(handle);
            if (refusal.isPresent()) {
                return refuse(refusal.get());
            }
            FakeShip ship = ships.get(handle.ship());
            if (!ship.regionResident()) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.REGION_NOT_RESIDENT, handle));
            }
            return blockExtentOf(ship)
                    .map(ShipResult::of)
                    .orElseGet(() -> ShipResult.unavailable(
                            ShipFault.of(FaultCode.REGION_NOT_RESIDENT, handle)));
        }

        @Override
        public boolean holdResident(ShipHandle handle, BlockRegion region) {
            Objects.requireNonNull(region, "region");
            if (blockReadRefusalFor(handle).isPresent()) {
                return false;
            }
            heldResident.put(handle.ship(), region);
            return true;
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
                return refuse(refusal.get());
            }
            FakeShip ship = ships.get(handle.ship());
            if (!ship.regionResident()) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.REGION_NOT_RESIDENT, handle));
            }
            if (residentOnlyWithinHull.contains(handle.ship())
                    && !blockExtentOf(ship).map(extent -> extent.contains(cell)).orElse(false)
                    || beyondResidency(ship, cell)) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.REGION_NOT_RESIDENT, handle));
            }
            return ShipResult.of(sampleOf(ship, cell));
        }

        @Override
        public ShipResult<List<BlockSample>> sampleRegion(ShipHandle handle, BlockRegion region) {
            Objects.requireNonNull(region, "region");
            Optional<ShipFault> refusal = blockReadRefusalFor(handle);
            if (refusal.isPresent()) {
                return refuse(refusal.get());
            }
            if (region.cellCount() > MAX_SAMPLE_REGION_CELLS) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.REQUEST_TOO_LARGE, handle));
            }
            FakeShip ship = ships.get(handle.ship());
            if (!ship.regionResident()) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.REGION_NOT_RESIDENT, handle));
            }
            List<BlockSample> samples = new ArrayList<>((int) region.cellCount());
            for (int x = region.min().x(); x <= region.max().x(); x++) {
                for (int y = region.min().y(); y <= region.max().y(); y++) {
                    for (int z = region.min().z(); z <= region.max().z(); z++) {
                        samples.add(sampleOf(ship, new BlockCell(x, y, z)));
                    }
                }
            }
            return ShipResult.of(List.copyOf(samples));
        }

        @Override
        public boolean supportsSectionReads() {
            return sectionReads;
        }

        @Override
        public ShipResult<BlockSection> readSection(ShipHandle handle, int sectionX, int sectionY, int sectionZ) {
            if (!sectionReads) {
                throw new UnsupportedOperationException("section reads are switched off on this fake world");
            }
            Optional<ShipFault> refusal = blockReadRefusalFor(handle);
            if (refusal.isPresent()) {
                return refuse(refusal.get());
            }
            FakeShip ship = ships.get(handle.ship());
            if (!ship.regionResident()) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.REGION_NOT_RESIDENT, handle));
            }
            BlockCell min = new BlockCell(sectionX * BlockSection.EDGE, sectionY * BlockSection.EDGE,
                    sectionZ * BlockSection.EDGE);
            Map<BlockSection.Entry, Short> seen = new LinkedHashMap<>();
            seen.put(BlockSection.Entry.AIR, (short) 0);
            short[] indices = new short[BlockSection.CELLS];
            boolean any = false;
            for (int dx = 0; dx < BlockSection.EDGE; dx++) {
                for (int dy = 0; dy < BlockSection.EDGE; dy++) {
                    for (int dz = 0; dz < BlockSection.EDGE; dz++) {
                        BlockCell cell = new BlockCell(min.x() + dx, min.y() + dy, min.z() + dz);
                        Optional<BlockTypeId> type = ship.blockAt(cell);
                        if (type.isEmpty()) {
                            continue;
                        }
                        any = true;
                        BlockSection.Entry entry = new BlockSection.Entry(type.get(), true, ship.facingAt(cell),
                                ship.propertiesAt(cell));
                        Short index = seen.get(entry);
                        if (index == null) {
                            index = (short) seen.size();
                            seen.put(entry, index);
                        }
                        indices[BlockSection.index(dx, dy, dz)] = index;
                    }
                }
            }
            if (!any) {
                return ShipResult.of(BlockSection.empty(min));
            }
            return ShipResult.of(BlockSection.of(min, List.copyOf(seen.keySet()), indices));
        }

        @Override
        public ShipResult<CommittedPlan> commit(BlockMutationPlan plan) {
            return commit(plan, true);
        }

        @Override
        public ShipResult<CommittedPlan> commitWithoutStructureNotification(
                BlockMutationPlan plan) {
            if (refusedSilentCommits.remove(plan.ship().ship())) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.REGION_NOT_RESIDENT, plan.ship()));
            }
            return commit(plan, false);
        }

        private ShipResult<CommittedPlan> commit(
                BlockMutationPlan plan, boolean notifyStructure) {
            Objects.requireNonNull(plan, "plan");
            Optional<ShipFault> refusal = refusalFor(plan.ship());
            if (refusal.isPresent()) {
                return refuse(refusal.get());
            }
            FakeShip ship = ships.get(plan.ship().ship());
            if (!ship.regionResident()
                    || plan.mutations().stream().anyMatch(mutation -> beyondResidency(ship, mutation.cell()))) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.REGION_NOT_RESIDENT, plan.ship()));
            }
            boolean added = false;
            boolean removed = false;
            boolean replaced = false;
            Map<BlockCell, Optional<BlockTypeId>> before = new LinkedHashMap<>();
            Map<BlockCell, Optional<BlockFacing>> facingsBefore = new LinkedHashMap<>();
            Map<BlockCell, Optional<BlockProperties>> propertiesBefore = new LinkedHashMap<>();
            for (BlockMutation mutation : plan.mutations()) {
                before.putIfAbsent(mutation.cell(),
                        Optional.ofNullable(ship.blocks().get(mutation.cell())));
                facingsBefore.putIfAbsent(mutation.cell(),
                        Optional.ofNullable(ship.facings().get(mutation.cell())));
                propertiesBefore.putIfAbsent(mutation.cell(),
                        Optional.ofNullable(ship.properties().get(mutation.cell())));
            }
            try {
                for (BlockMutation mutation : plan.mutations()) {
                    boolean occupied = ship.blocks().containsKey(mutation.cell());
                    // Whatever facing the cell held described a block that is about to stop
                    // being there, so it goes; the mutation's own facing, if it carries one,
                    // replaces it. A plan that drops the facing places a default-oriented block,
                    // which is what the live adapter does too — see BlockMutation.SetBlock.
                    ship.facings().remove(mutation.cell());
                    ship.properties().remove(mutation.cell());
                    if (mutation instanceof BlockMutation.RemoveBlock) {
                        ship.blocks().remove(mutation.cell());
                        removed |= occupied;
                    } else if (mutation instanceof BlockMutation.SetBlock set) {
                        ship.blocks().put(set.cell(), set.type());
                        set.facing().ifPresent(facing -> ship.facings().put(set.cell(), facing));
                        if (!set.properties().isEmpty()) {
                            ship.properties().put(set.cell(), set.properties());
                        }
                        added |= !occupied;
                        replaced |= occupied;
                    }
                }
                if (notifyStructure) {
                    ShipStructureChange change = new ShipStructureChange(
                            ship.handle(), plan.affectedRegion(), kindOf(added, removed, replaced),
                            tick, Optional.of(plan.plan()));
                    for (ShipStructureListener listener : List.copyOf(structureListeners)) {
                        listener.onStructureChanged(change);
                    }
                }
            } catch (RuntimeException failed) {
                before.forEach((cell, type) -> {
                    if (type.isPresent()) {
                        ship.blocks().put(cell, type.orElseThrow());
                    } else {
                        ship.blocks().remove(cell);
                    }
                });
                facingsBefore.forEach((cell, facing) -> {
                    if (facing.isPresent()) {
                        ship.facings().put(cell, facing.orElseThrow());
                    } else {
                        ship.facings().remove(cell);
                    }
                });
                propertiesBefore.forEach((cell, properties) -> {
                    if (properties.isPresent()) {
                        ship.properties().put(cell, properties.orElseThrow());
                    } else {
                        ship.properties().remove(cell);
                    }
                });
                throw failed;
            }
            if (notifyStructure) {
                before.forEach((cell, type) -> reportReplacement(ship, cell, type.orElse(null)));
            }
            return ShipResult.of(new CommittedPlan(plan.plan(), ship.handle(), tick, plan.mutations().size()));
        }

        @Override
        public void addStructureListener(ShipStructureListener listener) {
            structureListeners.add(Objects.requireNonNull(listener, "listener"));
        }

        private BlockSample sampleOf(FakeShip ship, BlockCell cell) {
            return ship.blockAt(cell)
                    .map(type -> new BlockSample(cell, type, true, ship.facingAt(cell)))
                    .orElseGet(() -> BlockSample.empty(cell));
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

    private final class Physics implements ShipPhysicsPort {

        @Override
        public void publish(ActuatorFrame frame) {
            Objects.requireNonNull(frame, "frame");
            FakeShip ship = ships.get(frame.ship().ship());
            if (ship == null) {
                throw new ShipApiContractViolation(
                        "an actuator frame was published for " + frame.ship() + ", which this adapter"
                                + " does not know; a publisher must have resolved the ship first");
            }
            publishedFrameVersions = Math.max(publishedFrameVersions, frame.frameVersion());
            ship.bridge().publish(frame);
        }

        @Override
        public PhysicsDrainSummary drainResults(ShipHandle handle, PhysicsResultConsumer consumer) {
            Objects.requireNonNull(handle, "handle");
            Objects.requireNonNull(consumer, "consumer");
            FakeShip ship = ships.get(handle.ship());
            if (ship == null) {
                return PhysicsDrainSummary.EMPTY;
            }
            return ship.bridge().drainResults(handle, consumer);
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
                return refuse(refusal.get());
            }
            FakeShip ship = ships.get(query.ship().ship());
            BlockCell standingOn = ship.actors().get(query.actor());
            if (standingOn == null) {
                return ShipResult.of(onAnotherShip(query.actor())
                        ? ProximityVerdict.NOT_ON_THIS_SHIP
                        : ProximityVerdict.NOT_PRESENT);
            }
            // The block extent, not the chunk claim — and this is the same defect the locator had,
            // left behind when that one was fixed. A claim is full height, so a claim test calls an
            // actor a hundred metres above the deck "aboard"; the live adapter tests the ship's own
            // voxel bound inflated by a margin and does not. Issue #7's non-goal is that the fake
            // must never be more permissive than the live contract, and a rule fixed in one port and
            // not the other is that non-goal breached in the place nobody looks.
            if (!blockExtentOf(ship).map(extent -> withinInflated(extent, standingOn)).orElse(false)) {
                return ShipResult.of(ProximityVerdict.NOT_ON_THIS_SHIP);
            }
            double distance = standingOn.centreInModel()
                    .minus(query.station().centreInModel())
                    .length();
            // A verdict, never a position: handing back where the actor is standing would let any
            // caller with a proximity check locate every crew member on the ship.
            return ShipResult.of(distance <= query.radiusMetres()
                    ? ProximityVerdict.WITHIN
                    : ProximityVerdict.OUT_OF_RANGE);
        }

        private boolean onAnotherShip(ActorKey actor) {
            return ships.values().stream().anyMatch(other -> other.actors().containsKey(actor));
        }

        /**
         * The same margin rule the live adapter applies, in cells.
         *
         * <p>A crew member stands <i>on</i> a deck rather than inside it, so their cell is
         * legitimately just outside the block bound. Three cells is the fake's counterpart of the
         * live adapter's three metres.
         */
        private boolean withinInflated(BlockRegion extent, BlockCell cell) {
            return cell.x() >= extent.min().x() - ABOARD_MARGIN_CELLS
                    && cell.x() <= extent.max().x() + ABOARD_MARGIN_CELLS
                    && cell.y() >= extent.min().y() - ABOARD_MARGIN_CELLS
                    && cell.y() <= extent.max().y() + ABOARD_MARGIN_CELLS
                    && cell.z() >= extent.min().z() - ABOARD_MARGIN_CELLS
                    && cell.z() <= extent.max().z() + ABOARD_MARGIN_CELLS;
        }
    }
}
