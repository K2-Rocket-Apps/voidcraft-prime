package dev.voidcraft.domain.ship;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.block.ShipStructureChange;
import dev.voidcraft.model.block.StructureChangeKind;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipApiContractViolation;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.physics.PhysicsResultFrame;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.MassProperties;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.PlacedBlock;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * A deterministic, in-test implementation of every Ship API port.
 *
 * <p>It exists so the consumer scenarios can be <i>executed</i> rather than merely compiled: a
 * scenario that runs against a working implementation catches an API that type-checks but cannot
 * express what a consumer needs. It is not the shipped fake — {@code voidcraft-adapter-fake} is,
 * and it belongs to Issue #7 together with the contract tests both adapters must pass.
 *
 * <p>The fixture is one 16x16 stone plate at ship-local y = 8, on a ship anchored at model (8,8,8)
 * and turned a quarter turn about +Y, deliberately echoing the 7x7 plate ADR-0005 measured.
 */
final class ScenarioShipApi {

    static final DimensionKey OVERWORLD = new DimensionKey("minecraft", "overworld");
    static final DimensionKey DEEP_SPACE = new DimensionKey("voidcraft", "deep_space");
    static final BlockTypeId STONE = new BlockTypeId("minecraft", "stone");

    private static final long MAX_SAMPLE_REGION_CELLS = 32_768L;
    private static final double MAX_INTERSECTION_EDGE_METRES = 256.0;
    private static final int PLATE_EDGE = 16;
    private static final int PLATE_LEVEL = 8;

    /** Deliberately tiny, so a test can overflow it without producing a thousand frames. */
    private static final int RESULT_RING_CAPACITY = 2;

    private final ShipKey key = new ShipKey(1);
    private final Map<BlockCell, BlockTypeId> blocks = new HashMap<>();
    private final List<ShipStructureListener> structureListeners = new ArrayList<>();
    private final List<ShipLifecycleListener> lifecycleListeners = new ArrayList<>();
    private final Map<ShipKey, Long> publishedFrameVersions = new HashMap<>();
    private final Deque<PhysicsResultFrame> pendingResults = new ArrayDeque<>();
    private final Map<ActorKey, BlockCell> actorStations = new LinkedHashMap<>();

    private ShipHandle handle = new ShipHandle(key, ShipEpoch.INITIAL);
    private ShipLifecycleState state = ShipLifecycleState.ACTIVE;
    private ShipFrame frame;

    /**
     * Deliberately <b>not</b> the frame's model anchor, which is (8, 8, 8).
     *
     * <p>A reviewer found the two coinciding in an earlier fixture, which made the distinction D2
     * is proudest of — that the body origin is not assumed to be the centre of mass — untestable in
     * the very scenarios that were supposed to demonstrate it: an implementation taking torque arms
     * from {@code frame.modelAnchor()}, the exact bug D2 warns about, passed identically.
     *
     * <p>The offset is on +Y rather than along the plate, and that matters: an offset parallel to
     * the thrust a scenario applies would cross to the same torque and be just as untestable. Mass
     * sitting below the geometric anchor is also what a real ship looks like.
     */
    private MassProperties mass = new MassProperties(122_500.0, new ModelPoint(8, 6.5, 8));
    private ActuatorFrame lastPublished;
    private TickStamp tick = new TickStamp(100);
    private int droppedResults;

    private final Directory directory = new Directory();
    private final State stateport = new State();
    private final Locator locator = new Locator();
    private final Blocks blockPort = new Blocks();
    private final Physics physics = new Physics();
    private final Lifecycle lifecycle = new Lifecycle();
    private final Proximity proximity = new Proximity();

    private ScenarioShipApi(double scale) {
        frame = new ShipFrame(
                OVERWORLD,
                new ModelPoint(8, 8, 8),
                new WorldPoint(1000, 70, 2000),
                Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2),
                scale);
        for (int x = 0; x < PLATE_EDGE; x++) {
            for (int z = 0; z < PLATE_EDGE; z++) {
                blocks.put(new BlockCell(x, PLATE_LEVEL, z), STONE);
            }
        }
    }

    static ScenarioShipApi withOneQuarterTurnedShip() {
        return new ScenarioShipApi(1.0);
    }

    /**
     * The same ship at a scale ADR-0006 D3 refuses.
     *
     * <p>A reviewer deleted the {@code isUnitScale} refusal outright and every test stayed green,
     * because nothing anywhere drove a scaled ship through a port. This factory is what makes the
     * rule observable.
     */
    static ScenarioShipApi withScaledShip(double scale) {
        return new ScenarioShipApi(scale);
    }

    /**
     * What phase P0 does when a port reports {@code UNSUPPORTED_SHIP_SCALE}.
     *
     * <p>The code is {@code FATAL_FOR_SHIP}, so ADR-0002 D4 quarantines the ship as {@code MISSING}
     * with its state preserved. That is the containment for the ports with no fault channel: a
     * quarantined ship is not {@code ACTIVE}, so the locator stops returning it.
     */
    void quarantineForUnsupportedScale() {
        transitionTo(ShipLifecycleState.MISSING, LifecycleReason.FATAL_ERROR);
    }

    ShipHandle ship() {
        return handle;
    }

    /** The dimension the ship started in. Stays the overworld even after a transfer. */
    DimensionKey dimension() {
        return OVERWORLD;
    }

    DimensionKey currentDimension() {
        return frame.dimension();
    }

    WorldPoint worldPointOfModelPoint(ModelPoint point) {
        return frame.toWorld(point);
    }

    ShipDirectory directory() {
        return directory;
    }

    ShipStatePort state() {
        return stateport;
    }

    ShipLocatorPort locator() {
        return locator;
    }

    Blocks blocks() {
        return blockPort;
    }

    Physics physics() {
        return physics;
    }

    ShipLifecyclePort lifecycle() {
        return lifecycle;
    }

    ShipProximityPort proximity() {
        return proximity;
    }

    void placeActorAt(ActorKey actor, BlockCell cell) {
        actorStations.put(actor, cell);
    }

    void removeActor(ActorKey actor) {
        actorStations.remove(actor);
    }

    /**
     * Publish a physics result into the bounded ring.
     *
     * <p>The ring really is bounded, and dropping really is a consequence of its capacity rather
     * than a counter a test can set. ADR-0002's result ring "drops the oldest superseded frame and
     * counts it", and a fixture that let a test increment the count directly would assert nothing
     * about the behaviour it names.
     */
    void enqueuePhysicsResult(PhysicsResultFrame result) {
        if (pendingResults.size() == RESULT_RING_CAPACITY) {
            pendingResults.removeFirst();
            droppedResults++;
        }
        pendingResults.addLast(result);
    }

    int resultRingCapacity() {
        return RESULT_RING_CAPACITY;
    }

    /** Move the ship to another dimension the way ADR-0002 requires: through RECONCILING. */
    void simulateDimensionChange() {
        transitionTo(ShipLifecycleState.RECONCILING, LifecycleReason.DIMENSION_CHANGED);
        frame = new ShipFrame(
                DEEP_SPACE,
                frame.modelAnchor(),
                new WorldPoint(0, 512, 0),
                frame.rotation(),
                frame.scale());
        transitionTo(ShipLifecycleState.ACTIVE, LifecycleReason.INDEX_BUILD_PUBLISHED);
    }

    /** Take the ship out of the loaded set and durably suspend it, as phase P0 would. */
    void simulateUnloadAndSuspend() {
        transitionTo(ShipLifecycleState.QUIESCING, LifecycleReason.ABSENT_FROM_LOADED_SET);
        transitionTo(ShipLifecycleState.SUSPENDED, LifecycleReason.PERSISTENCE_ACKNOWLEDGED);
    }

    /** Bring a suspended ship back, gated on a real index build as ADR-0002 D4 requires. */
    void simulateReload() {
        transitionTo(ShipLifecycleState.DISCOVERED, LifecycleReason.APPEARED_IN_LOADED_SET);
        transitionTo(ShipLifecycleState.ACTIVE, LifecycleReason.INDEX_BUILD_PUBLISHED);
    }

    /** A connectivity hint that never resolves, so the reconciliation deadline quarantines it. */
    void simulateUnresolvedSplit() {
        transitionTo(ShipLifecycleState.RECONCILING, LifecycleReason.IDENTITY_CHANGE_HINT);
        transitionTo(ShipLifecycleState.MISSING, LifecycleReason.RECONCILIATION_DEADLINE_EXPIRED);
    }

    ShipLifecycleState lifecycleState() {
        return state;
    }

    ShipFrame currentFrame() {
        return frame;
    }

    MassProperties massProperties() {
        return mass;
    }

    TickStamp currentTick() {
        return tick;
    }

    void advanceTick() {
        tick = tick.next();
    }

    private void transitionTo(ShipLifecycleState target, LifecycleReason reason) {
        ShipHandle before = handle;
        ShipHandle after = new ShipHandle(key, handle.epoch().next());
        ShipLifecycleTransition transition =
                new ShipLifecycleTransition(before, after, state, target, reason, tick);
        handle = after;
        state = target;
        if (transition.runsLifecycleFence()) {
            pendingResults.clear();
            publishedFrameVersions.remove(key);
            lastPublished = null;
        }
        for (ShipLifecycleListener listener : lifecycleListeners) {
            listener.onLifecycleTransition(transition);
        }
    }

    /** The reason a call against {@code requested} cannot be served, or null when it can. */
    private ShipFault refusalFor(ShipHandle requested) {
        if (!requested.ship().equals(key)) {
            return ShipFault.of(FaultCode.SHIP_UNKNOWN, requested);
        }
        if (!requested.equals(handle)) {
            return ShipFault.of(FaultCode.EPOCH_SUPERSEDED, requested);
        }
        if (state != ShipLifecycleState.ACTIVE) {
            return ShipFault.of(state.commandRefusal().orElseThrow(), requested);
        }
        return null;
    }

    private final class Directory implements ShipDirectory {

        @Override
        public ShipResult<ShipHandle> resolve(ShipKey ship) {
            if (!ship.equals(key)) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_UNKNOWN));
            }
            if (!state.acceptsCommands()) {
                return ShipResult.unavailable(ShipFault.of(state.commandRefusal().orElseThrow(), handle));
            }
            return ShipResult.of(handle);
        }

        @Override
        public ShipResult<ShipLifecycleState> stateOf(ShipKey ship) {
            return ship.equals(key)
                    ? ShipResult.of(state)
                    : ShipResult.unavailable(ShipFault.of(FaultCode.SHIP_UNKNOWN));
        }

        @Override
        public Set<ShipHandle> activeShips() {
            return state == ShipLifecycleState.ACTIVE ? Set.of(handle) : Set.of();
        }
    }

    private final class State implements ShipStatePort {

        @Override
        public ShipResult<ShipFrame> frameOf(ShipHandle ship) {
            ShipFault refusal = refusalFor(ship);
            if (refusal != null) {
                return ShipResult.unavailable(refusal);
            }
            if (!frame.isUnitScale()) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.UNSUPPORTED_SHIP_SCALE, ship));
            }
            return ShipResult.of(frame);
        }

        @Override
        public ShipResult<ShipKinematics> kinematicsOf(ShipHandle ship) {
            ShipFault refusal = refusalFor(ship);
            if (refusal != null) {
                return ShipResult.unavailable(refusal);
            }
            // The same refusal as frameOf, and not a duplicated accident: a snapshot embeds the
            // frame, so refusing in one place and not the other hands out exactly what was refused.
            if (!frame.isUnitScale()) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.UNSUPPORTED_SHIP_SCALE, ship));
            }
            return ShipResult.of(new ShipKinematics(
                    handle, frame, mass,
                    new InertiaTensor(1000.0, 0, 0, 0, 1000.0, 0, 0, 0, 1000.0),
                    WorldVector.ZERO, WorldVector.ZERO, tick, tick.tick()));
        }
    }

    private final class Locator implements ShipLocatorPort {

        @Override
        public Optional<ShipHandle> shipManagingChunkAt(DimensionKey queried, WorldPoint point) {
            if (!frame.dimension().equals(queried) || state != ShipLifecycleState.ACTIVE) {
                return Optional.empty();
            }
            ModelPoint local = frame.toModel(point);
            boolean insideClaim = local.x() >= 0 && local.x() <= PLATE_EDGE
                    && local.z() >= 0 && local.z() <= PLATE_EDGE
                    && local.y() >= 0 && local.y() <= 64;
            return insideClaim ? Optional.of(handle) : Optional.empty();
        }

        @Override
        public Optional<ShipBlockSite> shipOwningPlacedBlock(PlacedBlock block) {
            DimensionKey queried = block.world();
            BlockCell placement = block.cell();
            if (!frame.dimension().equals(queried) || state != ShipLifecycleState.ACTIVE) {
                return Optional.empty();
            }
            // A placed block's stored position is already this ship's BLOCK-space cell, so the
            // claim test is on the cell itself and nothing is converted. The plate's claim spans
            // the same range the world-point lookup above narrows to after converting.
            boolean insideClaim = placement.x() >= 0 && placement.x() <= PLATE_EDGE
                    && placement.z() >= 0 && placement.z() <= PLATE_EDGE
                    && placement.y() >= 0 && placement.y() <= 64;
            return insideClaim ? Optional.of(new ShipBlockSite(handle, placement)) : Optional.empty();
        }

        @Override
        public ShipResult<List<ShipHandle>> shipsIntersecting(WorldAabb box) {
            double edge = Math.max(box.max().x() - box.min().x(),
                    Math.max(box.max().y() - box.min().y(), box.max().z() - box.min().z()));
            if (edge > MAX_INTERSECTION_EDGE_METRES) {
                return ShipResult.unavailable(FaultCode.REQUEST_TOO_LARGE);
            }
            boolean hit = frame.dimension().equals(box.dimension())
                    && state == ShipLifecycleState.ACTIVE
                    && box.contains(frame.dimension(), frame.worldAnchor());
            return ShipResult.of(hit ? List.of(handle) : List.of());
        }

        @Override
        public double maxIntersectionEdgeMetres() {
            return MAX_INTERSECTION_EDGE_METRES;
        }
    }

    final class Blocks implements ShipBlockPort {

        @Override
        public ShipResult<BlockRegion> extentOf(ShipHandle ship) {
            ShipFault refusal = refusalFor(ship);
            if (refusal != null) {
                return ShipResult.unavailable(refusal);
            }
            if (blocks.isEmpty()) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.REGION_NOT_RESIDENT, ship));
            }
            int minX = Integer.MAX_VALUE;
            int minY = Integer.MAX_VALUE;
            int minZ = Integer.MAX_VALUE;
            int maxX = Integer.MIN_VALUE;
            int maxY = Integer.MIN_VALUE;
            int maxZ = Integer.MIN_VALUE;
            for (BlockCell cell : blocks.keySet()) {
                minX = Math.min(minX, cell.x());
                minY = Math.min(minY, cell.y());
                minZ = Math.min(minZ, cell.z());
                maxX = Math.max(maxX, cell.x());
                maxY = Math.max(maxY, cell.y());
                maxZ = Math.max(maxZ, cell.z());
            }
            return ShipResult.of(BlockRegion.between(
                    new BlockCell(minX, minY, minZ), new BlockCell(maxX, maxY, maxZ)));
        }

        @Override
        public long maxSampleRegionCells() {
            return MAX_SAMPLE_REGION_CELLS;
        }

        @Override
        public ShipResult<BlockSample> sample(ShipHandle ship, BlockCell cell) {
            ShipFault refusal = refusalFor(ship);
            if (refusal != null) {
                return ShipResult.unavailable(refusal);
            }
            BlockTypeId type = blocks.get(cell);
            return ShipResult.of(type == null
                    ? BlockSample.empty(cell)
                    : new BlockSample(cell, type, true));
        }

        @Override
        public ShipResult<List<BlockSample>> sampleRegion(ShipHandle ship, BlockRegion region) {
            ShipFault refusal = refusalFor(ship);
            if (refusal != null) {
                return ShipResult.unavailable(refusal);
            }
            if (region.cellCount() > MAX_SAMPLE_REGION_CELLS) {
                return ShipResult.unavailable(ShipFault.of(FaultCode.REQUEST_TOO_LARGE, ship));
            }
            List<BlockSample> samples = new ArrayList<>();
            for (int x = region.min().x(); x <= region.max().x(); x++) {
                for (int y = region.min().y(); y <= region.max().y(); y++) {
                    for (int z = region.min().z(); z <= region.max().z(); z++) {
                        BlockCell cell = new BlockCell(x, y, z);
                        BlockTypeId type = blocks.get(cell);
                        samples.add(type == null
                                ? BlockSample.empty(cell)
                                : new BlockSample(cell, type, true));
                    }
                }
            }
            return ShipResult.of(List.copyOf(samples));
        }

        @Override
        public ShipResult<CommittedPlan> commit(BlockMutationPlan plan) {
            return commit(plan, true);
        }

        @Override
        public ShipResult<CommittedPlan> commitWithoutStructureNotification(
                BlockMutationPlan plan) {
            return commit(plan, false);
        }

        private ShipResult<CommittedPlan> commit(
                BlockMutationPlan plan, boolean notifyStructure) {
            ShipFault refusal = refusalFor(plan.ship());
            if (refusal != null) {
                return ShipResult.unavailable(refusal);
            }
            boolean added = false;
            boolean removed = false;
            boolean replaced = false;
            for (BlockMutation mutation : plan.mutations()) {
                boolean occupied = blocks.containsKey(mutation.cell());
                if (mutation instanceof BlockMutation.RemoveBlock) {
                    blocks.remove(mutation.cell());
                    removed |= occupied;
                } else if (mutation instanceof BlockMutation.SetBlock set) {
                    blocks.put(set.cell(), set.type());
                    added |= !occupied;
                    replaced |= occupied;
                }
            }
            if (notifyStructure) {
                StructureChangeKind kind = kindOf(added, removed, replaced);
                ShipStructureChange change = new ShipStructureChange(
                        handle, plan.affectedRegion(), kind, tick, Optional.of(plan.plan()));
                for (ShipStructureListener listener : structureListeners) {
                    listener.onStructureChanged(change);
                }
            }
            return ShipResult.of(
                    new CommittedPlan(plan.plan(), handle, tick, plan.mutations().size()));
        }

        @Override
        public void addStructureListener(ShipStructureListener listener) {
            structureListeners.add(listener);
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

    final class Physics implements ShipPhysicsPort {

        @Override
        public void publish(ActuatorFrame actuatorFrame) {
            Long previous = publishedFrameVersions.get(actuatorFrame.ship().ship());
            if (previous != null && actuatorFrame.frameVersion() <= previous) {
                throw new ShipApiContractViolation("actuator frame version " + actuatorFrame.frameVersion()
                        + " does not advance past " + previous + " for " + actuatorFrame.ship());
            }
            publishedFrameVersions.put(actuatorFrame.ship().ship(), actuatorFrame.frameVersion());
            lastPublished = actuatorFrame;
        }

        @Override
        public PhysicsDrainSummary drainResults(ShipHandle ship, PhysicsResultConsumer consumer) {
            if (!ship.equals(handle)) {
                return PhysicsDrainSummary.EMPTY;
            }
            int delivered = 0;
            while (!pendingResults.isEmpty()) {
                consumer.accept(pendingResults.removeFirst());
                delivered++;
            }
            int dropped = droppedResults;
            droppedResults = 0;
            return new PhysicsDrainSummary(delivered, dropped);
        }

        Optional<ActuatorFrame> lastPublished() {
            return Optional.ofNullable(lastPublished);
        }
    }

    private final class Lifecycle implements ShipLifecyclePort {

        @Override
        public void addLifecycleListener(ShipLifecycleListener listener) {
            lifecycleListeners.add(listener);
        }
    }

    private final class Proximity implements ShipProximityPort {

        @Override
        public ShipResult<ProximityVerdict> evaluate(ProximityQuery query) {
            ShipFault refusal = refusalFor(query.ship());
            if (refusal != null) {
                return ShipResult.unavailable(refusal);
            }
            BlockCell at = actorStations.get(query.actor());
            if (at == null) {
                return ShipResult.of(ProximityVerdict.NOT_PRESENT);
            }
            if (!onThisShip(at)) {
                return ShipResult.of(ProximityVerdict.NOT_ON_THIS_SHIP);
            }
            double distance = at.centreInModel().minus(query.station().centreInModel()).length();
            return ShipResult.of(distance <= query.radiusMetres()
                    ? ProximityVerdict.WITHIN
                    : ProximityVerdict.OUT_OF_RANGE);
        }

        private boolean onThisShip(BlockCell cell) {
            return cell.x() >= 0 && cell.x() <= PLATE_EDGE
                    && cell.z() >= 0 && cell.z() <= PLATE_EDGE
                    && cell.y() >= 0 && cell.y() <= 64;
        }
    }
}
