package dev.voidcraft.application.station;

import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.station.StationCommandBus;
import dev.voidcraft.domain.station.StationProtocol;
import dev.voidcraft.domain.station.StationRegistry;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationBinding;
import dev.voidcraft.model.station.StationBindingDiagnosis;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationResult;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationSession;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * The narrow surface a Fabric transport module is allowed to reach.
 *
 * <p>ADR-0002 Decision D1 lets {@code voidcraft-adapter-fabric} depend on
 * {@code voidcraft-application} and nothing that can name a domain mutator directly — "a packet
 * handler that can name a domain mutator is one careless line away from letting a client submit an
 * outcome". This class is that boundary made concrete for the station protocol and physical
 * station binding: every method here takes and returns model or contract types only, and every
 * mutation still runs through {@link StationProtocol} or {@link StationCommandBus} exactly as it
 * would from a test fixture. Nothing here is a shortcut; it is the same pipeline, reachable from a
 * module that cannot see the pipeline's own classes.
 *
 * <p>Ship/cell resolution is included for the same reason: a physical station block entity needs
 * to answer "which ship, and where on it, am I" before it can bind, and the port that answers that
 * ({@link ShipLocatorPort}, {@link ShipStatePort}) lives in {@code voidcraft-domain}, which the
 * transport module cannot see either.
 */
@CalledOn(ThreadRole.GAME)
public final class StationGateway {

    private final StationRegistry stations;
    private final StationProtocol protocol;
    private final StationCommandBus bus;
    private final ShipLocatorPort locator;
    private final ShipStatePort shipState;

    /**
     * @param stations the physical station index
     * @param protocol the session and lease authority
     * @param bus the command pipeline
     * @param locator resolves a world position to the ship claiming it
     * @param shipState resolves a ship's frame, for world-to-ship-local conversion
     */
    public StationGateway(
            StationRegistry stations,
            StationProtocol protocol,
            StationCommandBus bus,
            ShipLocatorPort locator,
            ShipStatePort shipState) {
        this.stations = Objects.requireNonNull(stations, "stations");
        this.protocol = Objects.requireNonNull(protocol, "protocol");
        this.bus = Objects.requireNonNull(bus, "bus");
        this.locator = Objects.requireNonNull(locator, "locator");
        this.shipState = Objects.requireNonNull(shipState, "shipState");
    }

    /**
     * The active ship claiming a world position, if any.
     *
     * @param dimension the dimension the point was measured in
     * @param point the world position
     * @return the ship, empty when the position is not aboard any active ship
     */
    public Optional<ShipHandle> shipAt(DimensionKey dimension, WorldPoint point) {
        return locator.shipManagingChunkAt(
                Objects.requireNonNull(dimension, "dimension"), Objects.requireNonNull(point, "point"));
    }

    /**
     * The ship-local block cell a world position falls in, on a ship whose frame is available.
     *
     * @param ship the ship
     * @param point the world position
     * @return the cell, empty when the ship's frame cannot be read this tick
     */
    public Optional<BlockCell> cellOf(ShipHandle ship, WorldPoint point) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(point, "point");
        ShipResult<ShipFrame> frame = shipState.frameOf(ship);
        if (!frame.isAvailable()) {
            return Optional.empty();
        }
        var model = frame.orElseThrow().toModel(point);
        return Optional.of(new BlockCell(
                (int) Math.floor(model.x()), (int) Math.floor(model.y()), (int) Math.floor(model.z())));
    }

    /**
     * The ship that owns a block the level stores at a cell, and that block's ship-local cell.
     *
     * <p>This is what a physical block asks, and it is deliberately <b>not</b>
     * {@link #shipAt(DimensionKey, WorldPoint)}. A block that belongs to a ship is stored in the
     * ship's own authoring region rather than at the world position the ship is rendered at, so a
     * block entity's own position is a ship-local coordinate whenever it is aboard one. Converting
     * it to a world point and asking the world-space lookup is how a console ends up querying a
     * point tens of millions of blocks from its own ship, matching nothing, and binding nothing.
     * See {@link ShipLocatorPort#shipOwningPlacedBlock}.
     *
     * @param dimension the dimension the level belongs to
     * @param placement the position the level stores the block at
     * @return the owning ship and ship-local cell, empty when the block is ordinary world
     */
    public Optional<ShipBlockSite> siteOfPlacedBlock(DimensionKey dimension, BlockCell placement) {
        return locator.shipOwningPlacedBlock(
                Objects.requireNonNull(dimension, "dimension"),
                Objects.requireNonNull(placement, "placement"));
    }

    /**
     * Resolves a placed console block's ship and cell and binds it to a station, reporting what
     * happened either way.
     *
     * <p>Idempotent by design: a console calls this on every tick it is not yet bound, and a
     * console whose station already exists is told {@link StationBindingDiagnosis#ALREADY_BOUND}
     * rather than being refused. That is what makes a ship that moves, unloads, or is rediscovered
     * recover on its own without the console needing a lifecycle listener of its own — the cell is
     * ship-local, so it does not change when the ship does.
     *
     * @param dimension the dimension the level belongs to
     * @param placement the position the level stores the console block at
     * @param role what the console is for
     * @param sharing whether the station admits concurrent leases
     * @param tick the binding tick
     * @return the bound station, or the named reason there is not one
     */
    public StationBinding bindPlacedStation(
            DimensionKey dimension,
            BlockCell placement,
            StationRole role,
            ControlSharing sharing,
            TickStamp tick) {
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(sharing, "sharing");
        Objects.requireNonNull(tick, "tick");
        Optional<ShipBlockSite> site = siteOfPlacedBlock(dimension, placement);
        if (site.isEmpty()) {
            return StationBinding.refused(StationBindingDiagnosis.NO_OWNING_SHIP);
        }
        ShipHandle ship = site.get().ship();
        BlockCell cell = site.get().cell();
        // The frame is not used to compute the cell — a placed block's cell is already ship-local.
        // It is read because a ship whose placement cannot be read this tick is a ship nothing
        // should be bound to yet, and because "the locator answered but the frame did not" is a
        // distinct, transient condition a developer needs told apart from "there is no ship here".
        if (!shipState.frameOf(ship).isAvailable()) {
            return StationBinding.refused(
                    StationBindingDiagnosis.SHIP_FRAME_UNAVAILABLE, ship, cell);
        }
        Optional<StationDescriptor> existing = stations.at(ship.ship(), cell);
        if (existing.isPresent()) {
            return existing.get().role().equals(role)
                    ? StationBinding.bound(
                            StationBindingDiagnosis.ALREADY_BOUND, ship, existing.get())
                    : StationBinding.refused(
                            StationBindingDiagnosis.STATION_CELL_CONFLICT, ship, cell);
        }
        return StationBinding.bound(
                StationBindingDiagnosis.BOUND,
                ship,
                stations.bind(ship.ship(), role, cell, sharing, tick));
    }

    /**
     * The station bound to one ship-local cell, if any.
     *
     * @param ship the ship
     * @param cell the cell
     * @return the descriptor, empty when nothing is bound there
     */
    public Optional<StationDescriptor> stationAt(ShipKey ship, BlockCell cell) {
        return stations.at(ship, cell);
    }

    /**
     * One station by id.
     *
     * @param station the id
     * @return the descriptor, empty when unknown
     */
    public Optional<StationDescriptor> descriptor(StationId station) {
        return stations.descriptor(station);
    }

    /**
     * Binds a new physical station to a placed block's cell.
     *
     * @param ship the ship
     * @param role what the station is for
     * @param cell the ship-local cell the block occupies
     * @param sharing whether the station admits concurrent leases
     * @param tick the binding tick
     * @return the bound station, empty when the cell already carries one
     */
    public Optional<StationDescriptor> bindStation(
            ShipKey ship, StationRole role, BlockCell cell, ControlSharing sharing, TickStamp tick) {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(sharing, "sharing");
        Objects.requireNonNull(tick, "tick");
        if (stations.at(ship, cell).isPresent()) {
            return Optional.empty();
        }
        return Optional.of(stations.bind(ship, role, cell, sharing, tick));
    }

    /**
     * Removes a broken physical station's binding.
     *
     * @param station the station
     * @param tick the removing tick
     * @return what was removed, empty when it was already gone
     */
    public Optional<StationDescriptor> unbindStation(StationId station, TickStamp tick) {
        return stations.unbind(station, tick);
    }

    /**
     * Seats an operator at a station.
     *
     * @param key the session and incarnation being opened
     * @param actor the resolved actor
     * @param ship the incarnation the caller believes is live
     * @param station the seat
     * @param access physical or remote
     * @param tick the opening tick
     * @return the session, or the named refusal
     */
    public StationResult<StationSession> openSession(
            SessionKey key,
            ActorKey actor,
            ShipHandle ship,
            StationId station,
            StationAccessMode access,
            TickStamp tick) {
        return protocol.openSession(key, actor, ship, station, access, tick);
    }

    /**
     * Closes one session incarnation and revokes what it held.
     *
     * @param key the session
     * @param tick the closing tick
     * @return true when a live session was closed
     */
    public boolean closeSession(SessionKey key, TickStamp tick) {
        return protocol.closeSession(key, tick);
    }

    /**
     * Closes every session an actor holds. The disconnect path.
     *
     * @param actor the departing actor
     * @param tick the disconnect tick
     * @return how many sessions were closed
     */
    public int disconnect(ActorKey actor, TickStamp tick) {
        return protocol.disconnect(actor, tick);
    }

    /**
     * Acquires the control lease for the session's station.
     *
     * @param key the session
     * @param tick the acquiring tick
     * @return the lease, or the named refusal
     */
    public StationResult<ControlLease> acquire(SessionKey key, TickStamp tick) {
        return protocol.acquire(key, tick);
    }

    /**
     * Takes the control lease from its current holder.
     *
     * @param key the session
     * @param tick the acquiring tick
     * @return the lease, or the named refusal
     */
    public StationResult<ControlLease> takeOver(SessionKey key, TickStamp tick) {
        return protocol.takeOver(key, tick);
    }

    /**
     * Releases a lease the session holds.
     *
     * @param key the holder
     * @param tick the releasing tick
     * @return the released lease, or {@code NO_CONTROL_LEASE}
     */
    public StationResult<ControlLease> release(SessionKey key, TickStamp tick) {
        return protocol.release(key, tick);
    }

    /**
     * Refreshes a session's activity clock and renews the leases it holds.
     *
     * @param key the session
     * @param tick the observing tick
     * @return the refreshed session, or {@code NOT_AUTHENTICATED} when it is not live
     */
    public StationResult<StationSession> touch(SessionKey key, TickStamp tick) {
        return protocol.touch(key, tick);
    }

    /**
     * Stages 0 to 3 of one submitted command, then queueing.
     *
     * @param envelope the submitted command
     * @param tick the submitting tick
     * @return {@code ACCEPTED}, or the named refusal
     */
    public CommandAcknowledgement submit(CommandEnvelope envelope, TickStamp tick) {
        return bus.submit(envelope, tick);
    }
}
