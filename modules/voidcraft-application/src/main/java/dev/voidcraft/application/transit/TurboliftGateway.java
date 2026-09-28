package dev.voidcraft.application.transit;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.ship.ProximityQuery;
import dev.voidcraft.domain.ship.ProximityVerdict;
import dev.voidcraft.domain.ship.ShipBlockPort;
import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.ShipProximityPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.transit.TurboliftDirectory;
import dev.voidcraft.domain.transit.TurboliftNames;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.transit.TurboliftFault;
import dev.voidcraft.model.transit.TurboliftStop;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Where the turbolift's authority lives (Issue #281, ADR-0075): which stops a car at a pad offers,
 * and whether a ride goes.
 *
 * <p>A client never names a place. It opens a car on a block it used, and it picks one of the
 * stops the server listed; everything a ride depends on is re-read from authoritative state when
 * the ride is asked for, not when the panel was drawn. The pad ridden from must still be an
 * in-service pad of an active ship with the rider standing at it; the destination must be an
 * in-service pad of the same ship, with two clear cells above it; and a rider rides at most once
 * every {@value #COOLDOWN_TICKS} ticks. Only then is the destination's cell carried through the
 * ship's live frame to the world point the platform moves the rider to, so a ship that has flown
 * since the panel opened delivers the rider to where the pad is now.
 *
 * <p>It moves nobody itself: the platform, on the server thread, moves only the player who asked.
 */
public final class TurboliftGateway {

    /** Ticks between two rides by one rider. */
    public static final long COOLDOWN_TICKS = 40;
    /** How far from the pad's centre a rider may stand and still be at it. */
    public static final double REACH_METRES = 4.5;
    /** How high above the destination pad's top the rider's feet are put, to land rather than clip. */
    static final double ARRIVAL_CLEARANCE = 0.05;
    /** How many riders' last ride is remembered before the stale ones are forgotten. */
    static final int RIDERS_REMEMBERED = 256;

    private final ShipLocatorPort locator;
    private final ShipStatePort state;
    private final ShipBlockPort blocks;
    private final ShipProximityPort proximity;
    private final TurboliftDirectory directory;
    private final Map<ActorKey, Long> lastRide = new HashMap<>();

    /**
     * @param locator which ship owns a placed block
     * @param state the ship's live frame
     * @param blocks the ship's blocks, for the destination's headroom
     * @param proximity whether the rider is at the pad
     * @param components the component index the pads are read from
     * @param names where a pad's given name is read from
     */
    public TurboliftGateway(ShipLocatorPort locator, ShipStatePort state, ShipBlockPort blocks,
            ShipProximityPort proximity, ComponentRegistry components, TurboliftNames names) {
        this.locator = Objects.requireNonNull(locator, "locator");
        this.state = Objects.requireNonNull(state, "state");
        this.blocks = Objects.requireNonNull(blocks, "blocks");
        this.proximity = Objects.requireNonNull(proximity, "proximity");
        this.directory = new TurboliftDirectory(components, names);
    }

    /**
     * The car at a pad a player used.
     *
     * @param dimension the level's dimension
     * @param placement where the level stores the used block
     * @return the car, empty when the block is not a pad of an active ship
     */
    public Optional<TurboliftCar> carAt(DimensionKey dimension, BlockCell placement) {
        Optional<ShipBlockSite> site = locator.shipOwningPlacedBlock(
                Objects.requireNonNull(dimension, "dimension"), Objects.requireNonNull(placement, "placement"));
        if (site.isEmpty()) {
            return Optional.empty();
        }
        ShipHandle ship = site.orElseThrow().ship();
        BlockCell cell = site.orElseThrow().cell();
        if (directory.padAt(ship.ship(), cell).isEmpty()) {
            return Optional.empty();
        }
        List<TurboliftStop> stops = directory.stops(ship.ship(), dimension, cell);
        return stops.stream()
                .filter(stop -> stop.cell().equals(cell))
                .findFirst()
                .map(here -> new TurboliftCar(ship, here, stops));
    }

    /**
     * Whether a rider is standing at a pad, by the ship's own proximity verdict.
     *
     * @param actor the rider
     * @param dimension the level's dimension
     * @param placement where the level stores the pad
     * @return true when the rider is within {@link #REACH_METRES} of it
     */
    public boolean withinReach(ActorKey actor, DimensionKey dimension, BlockCell placement) {
        Optional<ShipBlockSite> site = locator.shipOwningPlacedBlock(
                Objects.requireNonNull(dimension, "dimension"), Objects.requireNonNull(placement, "placement"));
        return site.isPresent() && reachFault(Objects.requireNonNull(actor, "actor"), site.orElseThrow()).isEmpty();
    }

    /**
     * Rides from one pad to a stop.
     *
     * @param actor the rider
     * @param dimension the level's dimension
     * @param placement where the level stores the pad ridden from
     * @param destinationPad the destination pad's component key, one the car listed
     * @param tick the server tick now
     * @return where the rider goes, or why not
     */
    public TurboliftRide ride(ActorKey actor, DimensionKey dimension, BlockCell placement, long destinationPad,
            long tick) {
        Objects.requireNonNull(actor, "actor");
        Optional<ShipBlockSite> found = locator.shipOwningPlacedBlock(
                Objects.requireNonNull(dimension, "dimension"), Objects.requireNonNull(placement, "placement"));
        if (found.isEmpty()) {
            return refused(TurboliftFault.NOT_A_PAD);
        }
        ShipBlockSite site = found.orElseThrow();
        ShipHandle ship = site.ship();
        Optional<ComponentRecord> from = directory.padAt(ship.ship(), site.cell());
        if (from.isEmpty() || !TurboliftDirectory.inService(from.orElseThrow())) {
            return refused(TurboliftFault.NOT_A_PAD);
        }
        Optional<TurboliftFault> reach = reachFault(actor, site);
        if (reach.isPresent()) {
            return refused(reach.orElseThrow());
        }
        if (from.orElseThrow().key().value() == destinationPad) {
            return refused(TurboliftFault.SAME_PAD);
        }
        Optional<TurboliftStop> destination = directory.stops(ship.ship(), dimension, site.cell()).stream()
                .filter(stop -> stop.padKey() == destinationPad)
                .findFirst();
        if (destination.isEmpty()) {
            // An out-of-service pad is left off the list, so a destination the car listed a moment
            // ago that has since been destroyed says so rather than that it was never offered.
            return refused(directory.padKeyed(ship.ship(), destinationPad).isPresent()
                    ? TurboliftFault.DESTINATION_OUT_OF_SERVICE
                    : TurboliftFault.UNKNOWN_DESTINATION);
        }
        TurboliftStop stop = destination.orElseThrow();
        Long last = lastRide.get(actor);
        if (last != null && tick >= last && tick - last < COOLDOWN_TICKS) {
            return refused(TurboliftFault.COOLING_DOWN);
        }
        Optional<TurboliftFault> headroom = headroomFault(ship, stop.cell());
        if (headroom.isPresent()) {
            return refused(headroom.orElseThrow());
        }
        ShipResult<ShipFrame> frame = state.frameOf(ship);
        if (!frame.isAvailable()) {
            return refused(TurboliftFault.SHIP_UNAVAILABLE);
        }
        ShipFrame live = frame.orElseThrow();
        BlockCell cell = stop.cell();
        ModelPoint top = new ModelPoint(cell.x() + 0.5, cell.y() + 1.0 + ARRIVAL_CLEARANCE, cell.z() + 0.5);
        remember(actor, tick);
        return new TurboliftRide.Arrived(live.dimension(), live.toWorld(top), stop, ship.ship(), top);
    }

    private Optional<TurboliftFault> reachFault(ActorKey actor, ShipBlockSite site) {
        ShipResult<ProximityVerdict> verdict = proximity.evaluate(
                new ProximityQuery(actor, site.ship(), site.cell(), REACH_METRES));
        if (!verdict.isAvailable()) {
            return Optional.of(TurboliftFault.SHIP_UNAVAILABLE);
        }
        return verdict.orElseThrow() == ProximityVerdict.WITHIN ? Optional.empty()
                : Optional.of(TurboliftFault.OUT_OF_REACH);
    }

    private Optional<TurboliftFault> headroomFault(ShipHandle ship, BlockCell pad) {
        for (int up = 1; up <= 2; up++) {
            ShipResult<BlockSample> sample = blocks.sample(ship, new BlockCell(pad.x(), pad.y() + up, pad.z()));
            if (!sample.isAvailable()) {
                return Optional.of(TurboliftFault.SHIP_UNAVAILABLE);
            }
            if (sample.orElseThrow().solid()) {
                return Optional.of(TurboliftFault.DESTINATION_OBSTRUCTED);
            }
        }
        return Optional.empty();
    }

    private void remember(ActorKey actor, long tick) {
        if (lastRide.size() >= RIDERS_REMEMBERED) {
            lastRide.values().removeIf(last -> tick < last || tick - last >= COOLDOWN_TICKS);
        }
        lastRide.put(actor, tick);
    }

    private static TurboliftRide refused(TurboliftFault fault) {
        return new TurboliftRide.Refused(fault);
    }
}
