package dev.voidcraft.application.repair;

import dev.voidcraft.domain.ship.ProximityQuery;
import dev.voidcraft.domain.ship.ProximityVerdict;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.ShipProximityPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairTarget;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.space.ShipFrame;
import java.util.Objects;
import java.util.Optional;

/** Application boundary for repair location, range, and ship-frame resolution. */
public final class RepairLocationGateway {

    /** Operators may repair within six metres of the actual ship-local target. */
    public static final double REPAIR_REACH_METRES = 6.0;

    private final ShipLocatorPort locator;
    private final ShipProximityPort proximity;
    private final ShipStatePort state;

    public RepairLocationGateway(
            ShipLocatorPort locator, ShipProximityPort proximity, ShipStatePort state) {
        this.locator = Objects.requireNonNull(locator, "locator");
        this.proximity = Objects.requireNonNull(proximity, "proximity");
        this.state = Objects.requireNonNull(state, "state");
    }

    /** Resolves the ship that owns a level-stored physical block and its ship-local cell. */
    public Optional<ShipBlockSite> siteOfPlacedBlock(DimensionKey dimension, BlockCell placement) {
        return locator.shipOwningPlacedBlock(
                Objects.requireNonNull(dimension, "dimension"),
                Objects.requireNonNull(placement, "placement"));
    }

    /** Applies the authoritative Ship API proximity verdict to one server-issued task. */
    public Optional<RepairFaultCode> validateProximity(RepairActionKey action, RepairTask task) {
        Objects.requireNonNull(action, "action");
        Objects.requireNonNull(task, "task");
        ShipResult<ProximityVerdict> result = proximity.evaluate(new ProximityQuery(
                action.actor(), task.ship(), cellOf(task), REPAIR_REACH_METRES));
        if (!result.isAvailable()) {
            return Optional.of(RepairFaultCode.SHIP_UNAVAILABLE);
        }
        return switch (result.orElseThrow()) {
            case WITHIN -> Optional.empty();
            case OUT_OF_RANGE, NOT_ON_THIS_SHIP -> Optional.of(RepairFaultCode.OUT_OF_RANGE);
            case NOT_PRESENT -> Optional.of(RepairFaultCode.INTERRUPTED);
        };
    }

    /** Converts a server-owned ship-local task target to the current world position. */
    public Optional<RepairWorldTarget> worldTarget(RepairTask task) {
        Objects.requireNonNull(task, "task");
        ShipResult<ShipFrame> frame = state.frameOf(task.ship());
        if (!frame.isAvailable()) {
            return Optional.empty();
        }
        ShipFrame liveFrame = frame.orElseThrow();
        return Optional.of(new RepairWorldTarget(
                liveFrame.dimension(), liveFrame.toWorld(cellOf(task).centreInModel())));
    }

    private static BlockCell cellOf(RepairTask task) {
        return task.target() instanceof RepairTarget.Block block
                ? block.cell()
                : ((RepairTarget.Component) task.target()).cell();
    }
}
