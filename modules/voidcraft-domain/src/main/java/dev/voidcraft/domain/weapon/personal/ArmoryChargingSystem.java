package dev.voidcraft.domain.weapon.personal;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.personal.ArmoryRackPort;
import dev.voidcraft.model.power.PowerAllocationView;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.thread.CalledIn;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * Charges what phaser armory racks hold from their ship's power (ADR-0149).
 *
 * <p>P3: each operational rack is asked how many watts it wants (one a charging slot) and that is reserved on the
 * ship's network as a same-tick transient load, like a weapon mount's charge. P6: what the allocator actually served
 * the rack is handed back to it, and the rack stores half of it in what it holds. A rack the network does not serve
 * charges nothing, and what it holds keeps whatever charge it had.
 */
@CalledOn(ThreadRole.GAME)
public final class ArmoryChargingSystem {

    /** The most watts one rack may ask for, whatever it holds. */
    public static final int MAX_RACK_WATTS = 8;

    private final ComponentRegistry components;
    private final PowerAllocationSystem allocation;
    private final ShipStatePort shipState;
    private ArmoryRackPort racks = ArmoryRackPort.none();

    /**
     * @param components the component registry
     * @param allocation the power allocator
     * @param shipState each ship's frame, for the dimension its racks are in
     */
    public ArmoryChargingSystem(ComponentRegistry components, PowerAllocationSystem allocation,
            ShipStatePort shipState) {
        this.components = Objects.requireNonNull(components, "components");
        this.allocation = Objects.requireNonNull(allocation, "allocation");
        this.shipState = Objects.requireNonNull(shipState, "shipState");
    }

    private Optional<DimensionKey> dimensionOf(ShipHandle ship) {
        ShipResult<ShipFrame> frame = shipState.frameOf(ship);
        return frame.isAvailable() ? Optional.of(frame.orElseThrow().dimension()) : Optional.empty();
    }

    /** @param port the physical racks, installed before the first tick */
    public void useRacks(ArmoryRackPort port) {
        this.racks = Objects.requireNonNull(port, "port");
    }

    /**
     * Reserves each rack's charging demand.
     *
     * @param ship the ship
     * @param tick the tick
     */
    @CalledIn(TickPhase.P3_INGEST_COMMANDS)
    public void declareDemand(ShipHandle ship, TickStamp tick) {
        Optional<DimensionKey> dimension = dimensionOf(ship);
        if (dimension.isEmpty()) {
            return;
        }
        for (ComponentRecord record : components.byCapability(ship.ship(), ArmoryRackTypes.RACK_CAPABILITY)) {
            if (!working(record)) {
                continue;
            }
            int watts = Math.min(MAX_RACK_WATTS, Math.max(0, racks.demandWatts(dimension.orElseThrow(), ship.ship(),
                    record.placement().cell())));
            if (watts > 0) {
                allocation.reserveTransient(ship, record.key(), watts);
            }
        }
    }

    /**
     * Hands each rack what it was served.
     *
     * @param ship the ship
     * @param tick the tick
     */
    @CalledIn(TickPhase.P6_SOLVE_SYSTEMS)
    public void solve(ShipHandle ship, TickStamp tick) {
        Optional<DimensionKey> dimension = dimensionOf(ship);
        if (dimension.isEmpty()) {
            return;
        }
        Optional<PowerAllocationView> view = allocation.last(ship.ship());
        for (ComponentRecord record : components.byCapability(ship.ship(), ArmoryRackTypes.RACK_CAPABILITY)) {
            if (!working(record)) {
                continue;
            }
            int served = view.map(PowerAllocationView::attached)
                    .map(attached -> attached.get(record.key()))
                    .map(PowerConsumerShare::served)
                    .orElse(0);
            racks.deliver(dimension.orElseThrow(), ship.ship(), record.placement().cell(), Math.max(0, served),
                    tick.tick());
        }
    }

    private static boolean working(ComponentRecord record) {
        return ArmoryRackTypes.isRack(record)
                && (record.operatingState() == ComponentOperatingState.OPERATIONAL
                        || record.operatingState() == ComponentOperatingState.DEGRADED);
    }
}
