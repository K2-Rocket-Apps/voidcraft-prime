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
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationSeat;
import dev.voidcraft.model.station.StationSeatDisposition;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashMap;
import java.util.List;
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
 * <p><b>Binding is re-derived every tick rather than cached.</b> That is what makes a console
 * recover by itself from every lifecycle event that can invalidate a binding: a ship that unloads
 * and returns, a ship retired out of the station registry, a server restart that empties the
 * registry entirely. A cached {@link StationId} would survive all three as a value that no longer
 * resolves, and a console holding one is dead until its block is broken and replaced. Nothing here
 * caches ship state; the only state it owns is which operators are currently seated. What one
 * re-derivation actually costs is written down on {@link StationGateway#bindPlacedStation} rather
 * than asserted here.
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
     * Seats an operator: opens a station session and attempts the control lease. At a console ENGAGE ALL
     * holds, the operator is seated without it, watching (ADR-0096 D5).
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
        if (gateway.watchedOnSit(bound.get().id())) {
            // ADR-0096 D5: ENGAGE ALL holds this console. The operator sits and watches it fight; the console's
            // DISENGAGE key, or any other control they press, takes it back (BridgeStationBlockEntity).
            sessions.put(actor, session);
            return StationSeat.seated(session);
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
     * Renews the session and control lease of every operator still seated here.
     *
     * <p><b>Why a console has to do this every tick.</b> {@link StationPolicy#leaseTimeoutTicks} is
     * five seconds, and the only two things that renewed a lease were re-acquiring it — which a
     * console does on right-click and never again — and
     * {@code StationProtocol.touch}, which the command pipeline runs only <i>after a command has
     * successfully applied</i>. A pilot who opened the Helm, pressed Forward once, and then watched
     * the ship therefore lost the lease five seconds later: the protocol ended it
     * {@code TIMED_OUT}, the lease listener revoked the flight token, Helm cleared the stick, and
     * thrust stopped. Nothing was logged and nothing was shown, because a lapsed lease is a
     * timeout rather than a refusal. Sitting at a console is exactly the activity the timeout is
     * meant to measure, so the console is what reports it.
     *
     * <p>This renews only what is <i>seated at this console's own station</i>. A physical console's
     * session key is fixed per actor (ADR-0019 D9), so an operator who has moved to another console
     * still has an entry in this map until their menu-close arrives; renewing it here would be this
     * console holding open a lease that belongs to a seat somebody else is sitting in. A session
     * the protocol no longer knows is dropped from the map for the same reason {@link #forget}
     * exists: a seat that cannot answer must not keep answering {@link #sessionOf}.
     *
     * <p><b>Renewal is conditional on the operator still holding the seat's context</b>, and that
     * is not a belt-and-braces check. The five-second timeout was doing two jobs: it was too
     * aggressive for a pilot who had pressed one key, and it was also the only thing that freed an
     * {@code EXCLUSIVE} station from an operator who was no longer at it. Renewing unconditionally
     * would have fixed the first and broken the second — a screen left open by somebody who has
     * been carried, pushed, or teleported out of reach would hold the helm against every other
     * pilot for as long as their client stayed connected. Asking stage 7 the same question the
     * pipeline asks on every command is what keeps both true, and it costs one proximity query per
     * seated operator per tick.
     *
     * @param gateway the station gateway
     * @param tick the current tick
     * @return how many seats were renewed
     */
    public int holdSeats(StationGateway gateway, TickStamp tick) {
        Objects.requireNonNull(gateway, "gateway");
        Objects.requireNonNull(tick, "tick");
        Optional<StationId> here = station.map(StationDescriptor::id);
        int renewed = 0;
        for (Map.Entry<ActorKey, SessionKey> seat : List.copyOf(sessions.entrySet())) {
            Optional<StationId> seatedAt = gateway.stationOfSession(seat.getValue());
            if (seatedAt.isEmpty()) {
                sessions.remove(seat.getKey());
                continue;
            }
            if (here.filter(seatedAt.get()::equals).isEmpty()) {
                continue;
            }
            if (!gateway.sessionInContext(seat.getValue())) {
                // Still seated as far as this console's own map is concerned, but no longer in the
                // context the station requires. Let the protocol's own timeout have them.
                continue;
            }
            if (gateway.touch(seat.getValue(), tick).isAvailable()) {
                renewed++;
            }
        }
        return renewed;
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
     * Forgets an operator's seat at this console, releasing what that seat still holds.
     *
     * <p><b>It releases nothing that has moved on.</b> A physical console's session key is fixed per
     * actor (ADR-0019 D9), so every console an operator sits at uses the same key and
     * {@link #seat} proactively closes the previous one. That leaves a hazard on the way out:
     * opening console B closes console A's menu, and A's menu-close would otherwise release the
     * lease and close the session that now belong to B — leaving B's menu open over a dead session
     * whose every button submits {@code NOT_AUTHENTICATED}. So the release is conditional on the
     * live session still being seated at <i>this</i> console's station.
     *
     * <p>Forgetting the local entry is not conditional, and neither is it conditional on a gateway
     * being installed: a seat this console no longer owns must not keep answering
     * {@link #sessionOf}.
     *
     * @param gateway the station gateway
     * @param actor the departing operator
     * @param tick the current tick
     * @return true when this console released the operator's session
     */
    public boolean leave(StationGateway gateway, ActorKey actor, TickStamp tick) {
        Objects.requireNonNull(gateway, "gateway");
        Objects.requireNonNull(tick, "tick");
        SessionKey session = sessions.remove(Objects.requireNonNull(actor, "actor"));
        if (session == null) {
            return false;
        }
        return release(gateway, session, tick);
    }

    /**
     * Forgets an operator's seat without touching the station protocol.
     *
     * <p>For the one case where there is no protocol left to touch: a menu closing while the
     * runtime is being torn down. The entry must still go, because a console that keeps answering
     * {@link #sessionOf} for a session nothing holds would submit commands under it.
     *
     * @param actor the departing operator
     * @return true when the operator was seated here
     */
    public boolean forget(ActorKey actor) {
        return sessions.remove(Objects.requireNonNull(actor, "actor")) != null;
    }

    private boolean release(StationGateway gateway, SessionKey session, TickStamp tick) {
        Optional<StationId> seatedAt = gateway.stationOfSession(session);
        if (seatedAt.isEmpty() || station.map(StationDescriptor::id).filter(seatedAt.get()::equals).isEmpty()) {
            return false;
        }
        gateway.release(session, tick);
        gateway.closeSession(session, tick);
        return true;
    }

    /**
     * Removes this console's station binding when its block is broken.
     *
     * <p><b>The station is re-resolved rather than read off the last tick's binding, and that is
     * the whole point of the method.</b> {@link #bind} overwrites the remembered station every
     * tick, with nothing when it refused — so a console broken on a tick that reported
     * {@code NO_OWNING_SHIP} or {@code SHIP_FRAME_UNAVAILABLE} would unbind nothing, and the
     * registry would keep a station at a cell whose block no longer exists. Nothing in the game can
     * then clear it: every replacement console of a different role reports
     * {@code STATION_CELL_CONFLICT} for the rest of the server run, and any lease held there is
     * left for the protocol's timeout to reap. That is a permanent orphan produced by the ordinary
     * player response to a console that is not working — breaking it.
     *
     * @param gateway the station gateway
     * @param dimension the dimension the console's level belongs to
     * @param placement the position the level stored the console block at
     * @param tick the current tick
     * @return what was unbound, empty when this console's cell carried no station of its own
     */
    public Optional<StationDescriptor> unbind(
            StationGateway gateway, DimensionKey dimension, BlockCell placement, TickStamp tick) {
        Objects.requireNonNull(gateway, "gateway");
        Objects.requireNonNull(tick, "tick");
        Optional<StationDescriptor> target = resolveOwnStation(gateway, dimension, placement);
        // Release before unbinding so a seated operator's lease ends through the ordinary path
        // rather than only through StationProtocol.onStationUnbound's sweep, and so this console
        // stops answering sessionOf for a seat that no longer exists.
        for (SessionKey session : List.copyOf(sessions.values())) {
            release(gateway, session, tick);
        }
        sessions.clear();
        station = Optional.empty();
        return target.flatMap(descriptor -> gateway.unbindStation(descriptor.id(), tick));
    }

    /**
     * The station currently bound at this console's own cell, when it is one this console owns.
     *
     * <p>Falls back to the remembered binding when the ship can no longer be resolved at all —
     * breaking a console on a ship that has just unloaded must still unbind what that console
     * bound, and the registry outlives the ship's loaded state.
     */
    private Optional<StationDescriptor> resolveOwnStation(
            StationGateway gateway, DimensionKey dimension, BlockCell placement) {
        Optional<StationDescriptor> atCell = gateway.siteOfPlacedBlock(dimension, placement)
                .flatMap(site -> gateway.stationAt(site.ship().ship(), site.cell()));
        Optional<StationDescriptor> candidate = atCell.isPresent() ? atCell : station;
        return candidate.filter(descriptor -> descriptor.role().equals(role)
                && descriptor.sharing() == sharing
                && descriptor.cell().equals(placement));
    }
}
