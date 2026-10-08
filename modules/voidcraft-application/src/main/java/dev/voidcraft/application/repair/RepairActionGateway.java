package dev.voidcraft.application.repair;

import dev.voidcraft.domain.repair.RepairSystem;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.repair.RepairActionKey;
import dev.voidcraft.model.repair.RepairFaultCode;
import dev.voidcraft.model.repair.RepairRequest;
import dev.voidcraft.model.repair.RepairResult;
import dev.voidcraft.model.repair.RepairTask;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/** Narrow repair-action surface the Fabric transport adapter may call. */
public final class RepairActionGateway {

    private final RepairSystem repairs;
    private final RepairLocationGateway locations;

    public RepairActionGateway(RepairSystem repairs, RepairLocationGateway locations) {
        this.repairs = Objects.requireNonNull(repairs, "repairs");
        this.locations = Objects.requireNonNull(locations, "locations");
    }

    /** Resolves a level-stored physical interaction to its owning ship-local site. */
    public Optional<ShipBlockSite> siteOfPlacedBlock(DimensionKey dimension, BlockCell placement) {
        return locations.siteOfPlacedBlock(dimension, placement);
    }

    /** Finds a matching server-issued task at one ship-local cell. */
    public Optional<RepairTask> taskAt(ShipHandle ship, BlockCell cell, RepairToolId tool) {
        return repairs.taskAt(ship, cell, tool);
    }

    /** Starts one server-owned repair action. */
    public RepairResult start(RepairRequest request, TickStamp tick) {
        return repairs.start(request, tick);
    }

    /** Starts a server-owned emergency-cable placement or maintenance action. */
    public Optional<RepairResult> startEmergencyCable(
            RepairActionKey action, ShipHandle ship, BlockCell cell, String causeRef, TickStamp tick) {
        return repairs.startEmergencyCable(action, ship, cell, causeRef, tick);
    }

    /** The current result of one action: started, ready, completed, interrupted, or refused. */
    public Optional<RepairResult> resultOf(RepairActionKey action) {
        return repairs.resultOf(action);
    }

    /** Interrupts every active action owned by the disconnected actor. */
    public int interruptActor(ActorKey actor, RepairFaultCode fault) {
        return repairs.interruptActor(actor, fault);
    }
}
