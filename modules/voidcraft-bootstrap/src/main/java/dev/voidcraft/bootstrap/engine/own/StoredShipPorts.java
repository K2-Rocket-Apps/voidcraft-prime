package dev.voidcraft.bootstrap.engine.own;

import dev.voidcraft.domain.atmosphere.DecompressionCandidateBatch;
import dev.voidcraft.domain.atmosphere.DecompressionEntityPort;
import dev.voidcraft.domain.ship.PhysicsDrainSummary;
import dev.voidcraft.domain.ship.PhysicsResultConsumer;
import dev.voidcraft.domain.ship.ProximityQuery;
import dev.voidcraft.domain.ship.ProximityVerdict;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipLifecycleListener;
import dev.voidcraft.domain.ship.ShipLifecyclePort;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.ShipPhysicsPort;
import dev.voidcraft.domain.ship.ShipProximityPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.ship.ShipStructureListener;
import dev.voidcraft.model.atmosphere.DecompressionEntityKey;
import dev.voidcraft.model.block.BlockMutationPlan;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.CommittedPlan;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipFault;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.physics.ActuatorFrame;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKinematics;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.PlacedBlock;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldAabb;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * Server-facing queries while hulls are in storage. Never read host blocks using ship-local coordinates,
 * publish a handle for a sleeping package or claim a write was applied. The header alone is not a live hull.
 */
final class StoredShipPorts implements ShipStatePort, ShipBlockPort, ShipLocatorPort, ShipLifecyclePort,
        ShipProximityPort, ShipPhysicsPort, DecompressionEntityPort {
    private final StoredFleet fleet;
    private final List<ShipLifecycleListener> lifecycle = new ArrayList<>();
    private final List<ShipStructureListener> structure = new ArrayList<>();

    StoredShipPorts(StoredFleet fleet) {
        this.fleet = fleet;
    }

    private <T> ShipResult<T> offline(ShipHandle handle) {
        var fault = fleet.byKey(handle.ship()).isPresent() ? FaultCode.SHIP_NOT_LOADED : FaultCode.SHIP_UNKNOWN;
        return ShipResult.unavailable(ShipFault.of(fault, handle));
    }

    @Override
    public void addLifecycleListener(ShipLifecycleListener listener) {
        lifecycle.add(Objects.requireNonNull(listener));
    }

    @Override
    public void addStructureListener(ShipStructureListener listener) {
        structure.add(Objects.requireNonNull(listener));
    }

    @Override
    public ShipResult<ShipFrame> frameOf(ShipHandle ship) {
        return offline(ship);
    }

    @Override
    public ShipResult<ShipKinematics> kinematicsOf(ShipHandle ship) {
        return offline(ship);
    }

    @Override
    public ShipResult<BlockRegion> extentOf(ShipHandle ship) {
        return offline(ship);
    }

    @Override
    public long maxSampleRegionCells() {
        return 32_768;
    }

    @Override
    public ShipResult<BlockSample> sample(ShipHandle ship, BlockCell cell) {
        return offline(ship);
    }

    @Override
    public ShipResult<List<BlockSample>> sampleRegion(ShipHandle ship, BlockRegion region) {
        return region.cellCount() > maxSampleRegionCells()
                ? ShipResult.unavailable(FaultCode.REQUEST_TOO_LARGE) : offline(ship);
    }

    @Override
    public ShipResult<CommittedPlan> commit(BlockMutationPlan plan) {
        return offline(plan.ship());
    }

    @Override
    public ShipResult<CommittedPlan> commitWithoutStructureNotification(BlockMutationPlan plan) {
        return offline(plan.ship());
    }

    @Override
    public Optional<ShipHandle> shipManagingChunkAt(DimensionKey dimension, WorldPoint point) {
        return Optional.empty();
    }

    @Override
    public Optional<ShipBlockSite> shipOwningPlacedBlock(PlacedBlock block) {
        return Optional.empty();
    }

    @Override
    public ShipResult<List<ShipHandle>> shipsIntersecting(WorldAabb box) {
        double edge = maxIntersectionEdgeMetres();
        if (box.max().x() - box.min().x() > edge || box.max().y() - box.min().y() > edge
                || box.max().z() - box.min().z() > edge) {
            return ShipResult.unavailable(FaultCode.REQUEST_TOO_LARGE);
        }
        return ShipResult.of(List.of());
    }

    @Override
    public double maxIntersectionEdgeMetres() {
        return 256;
    }

    @Override
    public ShipResult<ProximityVerdict> evaluate(ProximityQuery query) {
        return offline(query.ship());
    }

    @Override
    public void publish(ActuatorFrame frame) {
        throw new IllegalStateException("Cannot apply actuators to an inactive ship " + frame.ship());
    }

    @Override
    public PhysicsDrainSummary drainResults(ShipHandle ship, PhysicsResultConsumer consumer) {
        return PhysicsDrainSummary.EMPTY;
    }

    @Override
    public DecompressionCandidateBatch candidates(ShipHandle ship, ShipFrame frame, ModelPoint source,
            double radiusMetres, int limit) {
        return new DecompressionCandidateBatch(List.of(), false);
    }

    @Override
    public boolean bulkheadObstructed(ShipHandle ship, ShipFrame frame, BlockCell cell) {
        // A missing level cannot certify a clear doorway.
        return true;
    }

    @Override
    public boolean applyVelocityChange(ShipHandle ship, ShipFrame frame, DecompressionEntityKey entity,
            ModelVector velocityChangeModel) {
        return false;
    }
}
