package dev.voidcraft.application.station;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.automation.EngagementRules;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ShipBlockSite;
import dev.voidcraft.model.station.CommandAcknowledgement;
import dev.voidcraft.model.station.CommandEnvelope;
import dev.voidcraft.model.station.CommandPayload;
import dev.voidcraft.model.station.CommandTarget;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationBinding;
import dev.voidcraft.model.station.StationCommandKinds;
import dev.voidcraft.model.station.StationDescriptor;
import dev.voidcraft.model.station.StationFaultCode;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationPolicy;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.station.StationSeat;
import dev.voidcraft.model.station.StationSeatDisposition;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;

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
    /** How long a seat lost to a move of the ship is owed: her crew are placed back aboard within this. */
    private static final long RESEAT_TICKS = 100L;

    private final Map<ActorKey, SessionKey> sessions = new LinkedHashMap<>();
    /** The incarnation of the ship each operator last held this console aboard. */
    private final Map<ActorKey, ShipHandle> heldAboard = new LinkedHashMap<>();
    /** The tick each seat a move of the ship took was first owed back. */
    private final Map<ActorKey, Long> owedSince = new HashMap<>();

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
     * Seats an operator: opens a station session and attempts the control lease. At a Helm or Tactical console of
     * a ship ENGAGE ALL holds, the operator is seated without it, watching (ADR-0096 D5, ADR-0100).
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
        SessionKey session = sessionKeyOf(actor);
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
            // ADR-0096 D5: ENGAGE ALL holds this console's role. The operator sits and watches it fight; the
            // console's DISENGAGE key, or any other control they press, takes it back (takeControls).
            seated(actor, session, ship);
            return StationSeat.seated(session);
        }
        var acquired = gateway.acquire(session, tick);
        if (!acquired.isAvailable()) {
            gateway.closeSession(session, tick);
            return StationSeat.refused(
                    StationSeatDisposition.LEASE_REFUSED, acquired.fault().orElseThrow().code());
        }
        seated(actor, session, ship);
        return StationSeat.seated(session);
    }

    private void seated(ActorKey actor, SessionKey session, ShipHandle ship) {
        sessions.put(actor, session);
        heldAboard.put(actor, ship);
        owedSince.remove(actor);
    }

    private void forgetAboard(ActorKey actor) {
        heldAboard.remove(actor);
        owedSince.remove(actor);
    }

    /**
     * A crew member presses one of this console's controls (ADR-0087, ADR-0100). At a Helm or Tactical console
     * that takes the ship's role from any automation holding it — ENGAGE ALL, or a kept course — whichever console
     * of the role the automation sits at, and then holds this console's own lease, which is what the press that
     * follows is checked against. Nothing else changes: a seat that already holds its lease only renews it, and a
     * console of any other role has no automation to take anything from.
     *
     * <p>A <i>disengage</i> press stands ENGAGE ALL down even from a seat that already holds its console's lease:
     * a gunner at a second Tactical console holds it from the moment they sit down, and the key reads DISENGAGE for
     * them as it does for everyone, because the label is the ship's state.
     *
     * @param gateway the station gateway
     * @param session the seat that pressed the control
     * @param disengage true for the ENGAGE ALL key pressed while ENGAGE ALL is running
     * @param tick the pressing tick
     */
    public void takeControls(StationGateway gateway, SessionKey session, boolean disengage, TickStamp tick) {
        Objects.requireNonNull(gateway, "gateway");
        Objects.requireNonNull(session, "session");
        Objects.requireNonNull(tick, "tick");
        if (!role.equals(StationRoles.HELM) && !role.equals(StationRoles.TACTICAL)) {
            return;
        }
        if (gateway.leaseOf(session).isPresent() && !disengage) {
            return;
        }
        gateway.reclaim(session, tick, disengage ? LeaseYield.Claim.DISENGAGE : LeaseYield.Claim.TOOK_CONTROLS);
    }

    /**
     * The Tactical console's ENGAGE ALL key (ADR-0087, ADR-0096 D1). Whether it engages or disengages is the
     * ship's state when it is pressed, which the console's label also shows: it is ENGAGE ALL while the automation
     * is off and DISENGAGE while it runs, at every Tactical console of the ship. It is not the pressing seat's lease
     * (ADR-0100): a seat at a second Tactical console holds its own lease whether or not ENGAGE ALL runs at the
     * first, and an order that followed the lease read "engage" there for ever.
     *
     * <p>The press takes the controls first ({@link #takeControls}), so a DISENGAGE is recorded as one and the seat
     * ends up holding the console it pressed, and then submits the order through the station pipeline, which still
     * decides it: the seat's session on this ship, the WEAPONS domain, and its own lease.
     *
     * @param gateway the station gateway
     * @param session the seat that pressed the key
     * @param ship the ship this console is aboard
     * @param engageAllRunning whether the ship's ENGAGE ALL is running, read before this press could stand it down
     * @param rules what a new engagement may choose
     * @param sequence the command's sequence, unique to the session
     * @param tick the pressing tick
     * @return the pipeline's answer to the order
     */
    public CommandAcknowledgement pressEngageAll(StationGateway gateway, SessionKey session, ShipHandle ship,
            boolean engageAllRunning, EngagementRules rules, long sequence, TickStamp tick) {
        Objects.requireNonNull(gateway, "gateway");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(rules, "rules");
        StationId console = station().orElseThrow(() -> new IllegalStateException("this console is not bound"));
        takeControls(gateway, session, engageAllRunning, tick);
        return gateway.submit(new CommandEnvelope(session, sequence, StationCommandKinds.WEAPON_SET_ENGAGE_ALL, ship,
                console, new CommandTarget.OnShip(ship.ship()),
                new CommandPayload.EngageAllPayload(!engageAllRunning, rules)), tick);
    }

    /**
     * The one session key a player's physical seating uses, at any console or chair (ADR-0019 D9's fixed
     * incarnation): what releases a seat whose station's block entity is no longer loaded.
     *
     * @param actor the player
     * @return their physical session's key
     */
    public static SessionKey sessionKeyOf(ActorKey actor) {
        return new SessionKey(Objects.requireNonNull(actor, "actor").value(), 1);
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
     * Whether anybody is seated here at all: what a chair asks before it builds its occupant's status pages
     * (ADR-0130 D5), so an empty chair costs nothing.
     *
     * @return true when at least one operator holds a session at this console
     */
    public boolean hasSeated() {
        return !sessions.isEmpty();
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
     * Gives an operator back the seat a move of the ship took (ADR-0170 A7). A warp makes her a later incarnation of
     * herself, and the lifecycle fence ends every lease and suspends every session aboard; the operator's screen
     * stays open over a console that no longer answers, so on arrival nobody held the Helm. An operator still at this
     * console is seated again by the ordinary {@link #seat} path, which decides reach, crew and lease as it does for
     * a right-click.
     *
     * <p>Only control the move took is given back: a seat or a lease that ended before she moved is not. The crew are
     * placed after the ship, so a refusal is tried again for {@value #RESEAT_TICKS} ticks, unless it is that somebody
     * else has the console by now.
     *
     * @param gateway the station gateway
     * @param dimension the dimension the console's level belongs to
     * @param placement the position the level stores the console block at
     * @param tick the current tick, after this tick's {@link #bind} and {@link #holdSeats}
     * @param attending whether an operator still has this console open
     * @return the operators seated again
     */
    public List<ActorKey> reseatCarried(StationGateway gateway, DimensionKey dimension, BlockCell placement,
            TickStamp tick, Predicate<ActorKey> attending) {
        if (sessions.isEmpty() && heldAboard.isEmpty()) {
            return List.of();
        }
        Optional<ShipHandle> now = shipHandle(gateway, dimension, placement);
        if (now.isEmpty()) {
            return List.of();
        }
        List<ActorKey> reseated = new ArrayList<>();
        for (Map.Entry<ActorKey, ShipHandle> seat : List.copyOf(heldAboard.entrySet())) {
            ActorKey actor = seat.getKey();
            if (!now.get().supersedes(seat.getValue())) {
                continue;
            }
            long since = owedSince.computeIfAbsent(actor, unused -> tick.tick());
            if (!attending.test(actor) || tick.tick() - since > RESEAT_TICKS) {
                forgetAboard(actor);
                continue;
            }
            StationSeat again = seat(gateway, actor, dimension, placement, tick);
            if (again.isSeated()) {
                reseated.add(actor);
            } else if (again.refusal().filter(StationFaultCode.NO_CONTROL_LEASE::equals).isPresent()) {
                forgetAboard(actor);
            }
        }
        rememberHolders(gateway, now.get());
        return reseated;
    }

    /**
     * Who a move of the ship from here on would take this console from: everyone holding its lease, or watching ENGAGE
     * ALL hold it. A screen left open over a lease that lapsed or went to somebody else is owed nothing.
     */
    private void rememberHolders(StationGateway gateway, ShipHandle ship) {
        Optional<StationId> here = station();
        for (Map.Entry<ActorKey, SessionKey> seat : sessions.entrySet()) {
            boolean holds = here.isPresent() && (gateway.leaseOf(seat.getValue())
                    .filter(lease -> lease.station().equals(here.get())).isPresent()
                    || gateway.stationOfSession(seat.getValue()).equals(here) && gateway.watchedOnSit(here.get()));
            if (holds) {
                heldAboard.put(seat.getKey(), ship);
            } else if (!owedSince.containsKey(seat.getKey())) {
                heldAboard.remove(seat.getKey());
            }
        }
        heldAboard.keySet().removeIf(actor -> !sessions.containsKey(actor) && !owedSince.containsKey(actor));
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
        forgetAboard(actor);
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
        forgetAboard(actor);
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
