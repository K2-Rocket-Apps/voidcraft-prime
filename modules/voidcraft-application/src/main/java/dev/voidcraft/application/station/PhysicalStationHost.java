package dev.voidcraft.application.station;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationBinding;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationSeat;
import dev.voidcraft.model.station.StationSeatDisposition;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * The server-side state machine of one physical console block: bind, seat, leave, unbind.
 *
 * <p>Everything here used to live inside a Fabric {@code BlockEntity}, where it could not be tested
 * without a Minecraft runtime and where it silently swallowed every failure. Both were the same
 * problem. This class holds the decisions and none of the platform: the block entity supplies its
 * own stored position and the acting player's identity, and applies the decision — opening a menu,
 * writing a block state — that comes back.
 *
 * <p><b>The console's position is a ship-local coordinate whenever it is aboard a ship,</b> which
 * is the whole reason this class takes a {@link BlockCell} rather than a world point. See
 * {@link StationGateway#siteOfPlacedBlock}.
 *
 * <p><b>Binding is re-derived every tick rather than cached.</b> It costs three map reads on a
 * console that is already bound, and it is what makes a console recover by itself from every
 * lifecycle event that can invalidate a binding: a ship that unloads and returns, a ship retired
 * out of the station registry, a server restart that empties the registry entirely. A cached
 * {@link StationId} would survive all three as a value that no longer resolves, and a console
 * holding one is dead until its block is broken and replaced. Nothing here caches ship state; the
 * only state it owns is which operators are currently seated.
 */
@CalledOn(ThreadRole.GAME)
public final class PhysicalStationHost {

    private final StationRole role;
    private final ControlSharing sharing;
    private final Map<ActorKey, SessionKey> sessions = new LinkedHashMap<>();

    private Optional<StationDescriptor> station = Optional.empty();

    /**
     * @param role what this console is for
     * @param sharing whether its station admits concurrent leases
     */
    public PhysicalStationHost(StationRole role, ControlSharing sharing) {
        this.role = Objects.requireNonNull(role, "role");
        this.sharing = Objects.requireNonNull(sharing, "sharing");
    }

    /**
     * What this console is for.
     *
     * @return the role
     */
    public StationRole role() {
        return role;
    }

    /**
     * Re-derives this console's binding for the current tick.
     *
     * @param gateway the station gateway
     * @param dimension the dimension the console's level belongs to
     * @param placement the position the level stores the console block at
     * @param tick the current tick
     * @return the binding, or the named reason there is not one
     */
    public StationBinding bind(
            StationGateway gateway, DimensionKey dimension, BlockCell placement, TickStamp tick) {
        Objects.requireNonNull(gateway, "gateway");
        StationBinding binding =
                gateway.bindPlacedStation(dimension, placement, role, sharing, tick);
        station = binding.station();
        return binding;
    }

    /**
     * The station this console was last bound to.
     *
     * @return the station, empty when the last {@link #bind} did not bind one
     */
    public Optional<StationId> station() {
        return station.map(StationDescriptor::id);
    }

    /**
     * The ship this console was last bound to.
     *
     * @return the ship, empty when the last {@link #bind} did not bind one
     */
    public Optional<ShipKey> ship() {
        return station.map(StationDescriptor::ship);
    }

    /**
     * Seats an operator: opens a station session and attempts the control lease.
     *
     * <p>A caller opens the console's menu when, and only when, the outcome
     * {@link StationSeat#isSeated() is seated}.
     *
     * @param gateway the station gateway
     * @param actor the interacting operator
     * @param dimension the dimension the console's level belongs to
     * @param placement the position the level stores the console block at
     * @param tick the current tick
     * @return what happened, including the protocol's own refusal when it refused
     */
    public StationSeat seat(
            StationGateway gateway,
            ActorKey actor,
            DimensionKey dimension,
            BlockCell placement,
            TickStamp tick) {
        Objects.requireNonNull(gateway, "gateway");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(tick, "tick");
        Optional<StationDescriptor> bound = station;
        if (bound.isEmpty()) {
            return StationSeat.refused(StationSeatDisposition.NOT_BOUND);
        }
        Optional<ShipBlockSite> site = gateway.siteOfPlacedBlock(dimension, placement);
        if (site.isEmpty() || !site.get().ship().ship().equals(bound.get().ship())) {
            // Either the ship went away between the last tick and this interaction, or the block
            // now belongs to a different ship than the one it is bound to. Neither is a session
            // this console may open, and both are worth telling apart from a protocol refusal.
            return StationSeat.refused(StationSeatDisposition.NO_OWNING_SHIP);
        }
        ShipHandle ship = site.get().ship();
        SessionKey session = new SessionKey(actor.value(), 1);
        // The fixed incarnation (ADR-0019 D9) means a still-live session from a previously used
        // console refuses this one with REPLAY_OR_SEQUENCE until it is closed; the client's own
        // menu-close for that console runs after this method returns, so close proactively here
        // rather than relying on that ordering. A no-op when no such session exists.
        gateway.closeSession(session, tick);
        var opened = gateway.openSession(
                session, actor, ship, bound.get().id(), StationAccessMode.PHYSICAL, tick);
        if (!opened.isAvailable()) {
            return StationSeat.refused(
                    StationSeatDisposition.SESSION_REFUSED, opened.fault().orElseThrow().code());
        }
        var acquired = gateway.acquire(session, tick);
        if (!acquired.isAvailable()) {
            gateway.closeSession(session, tick);
            return StationSeat.refused(
                    StationSeatDisposition.LEASE_REFUSED, acquired.fault().orElseThrow().code());
        }
        sessions.put(actor, session);
        return StationSeat.seated(session);
    }

    /**
     * The session a submitted command should carry for an operator currently seated here.
     *
     * @param actor the operator
     * @return the session, empty when not seated
     */
    public Optional<SessionKey> sessionOf(ActorKey actor) {
        return Optional.ofNullable(sessions.get(Objects.requireNonNull(actor, "actor")));
    }

    /**
     * The live handle of the ship this console is aboard, for a command that must name one.
     *
     * @param gateway the station gateway
     * @param dimension the dimension the console's level belongs to
     * @param placement the position the level stores the console block at
     * @return the handle, empty when no active ship owns this block
     */
    public Optional<ShipHandle> shipHandle(
            StationGateway gateway, DimensionKey dimension, BlockCell placement) {
        Objects.requireNonNull(gateway, "gateway");
        return gateway.siteOfPlacedBlock(dimension, placement).map(ShipBlockSite::ship);
    }

    /**
     * Releases an operator's lease and session when they leave the console.
     *
     * @param gateway the station gateway
     * @param actor the departing operator
     * @param tick the current tick
     * @return true when the operator was seated here
     */
    public boolean leave(StationGateway gateway, ActorKey actor, TickStamp tick) {
        Objects.requireNonNull(gateway, "gateway");
        Objects.requireNonNull(tick, "tick");
        SessionKey session = sessions.remove(Objects.requireNonNull(actor, "actor"));
        if (session == null) {
            return false;
        }
        gateway.release(session, tick);
        gateway.closeSession(session, tick);
        return true;
    }

    /**
     * Removes this console's station binding when its block is broken.
     *
     * @param gateway the station gateway
     * @param tick the current tick
     * @return what was unbound, empty when this console was not bound
     */
    public Optional<StationDescriptor> unbind(StationGateway gateway, TickStamp tick) {
        Objects.requireNonNull(gateway, "gateway");
        Objects.requireNonNull(tick, "tick");
        Optional<StationDescriptor> bound = station;
        station = Optional.empty();
        sessions.clear();
        return bound.flatMap(descriptor -> gateway.unbindStation(descriptor.id(), tick));
    }
}
