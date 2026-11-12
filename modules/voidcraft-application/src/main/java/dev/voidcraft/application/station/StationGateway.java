package dev.voidcraft.application.station;

import dev.voidcraft.domain.ship.ShipLocatorPort;
import dev.voidcraft.domain.ship.ShipStatePort;
import dev.voidcraft.domain.station.ConsoleAttendance;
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

    private dev.voidcraft.domain.station.ConsoleClaims claims = new dev.voidcraft.domain.station.ConsoleClaims();
    private final StationRegistry stations;
    private final StationProtocol protocol;
    private final StationCommandBus bus;
    private final ShipLocatorPort locator;
    private final ShipStatePort shipState;
    private LeaseYield yielding = LeaseYield.NONE;
    private SubmitObserver submitObserver = SubmitObserver.NONE;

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
     * The ship that owns a block the level stores at a cell, and that block's ship-local cell.
     *
     * <p>This is what a physical block asks, and it is deliberately <b>not</b>
     * {@link ShipLocatorPort#shipManagingChunkAt}. A block that belongs to a ship is stored in the
     * ship's own authoring region rather than at the world position the ship is rendered at, so a
     * block entity's own position is a ship-local coordinate whenever it is aboard one. Converting
     * it to a world point and asking the world-space lookup is how a console ends up querying a
     * point tens of millions of blocks from its own ship, matching nothing, and binding nothing.
     * See {@link ShipLocatorPort#shipOwningPlacedBlock}.
     *
     * <p><b>This gateway deliberately exposes no world-point lookup at all.</b> It had one, and a
     * physical console reaching for it is the whole of the defect ADR-0026 records. A caller that
     * genuinely starts in world space — a projectile, a blast — belongs on
     * {@link ShipLocatorPort} through a system that owns that question, not here.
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
     * <p>Idempotent by design: a console calls this on every tick, and a console whose station
     * already exists is told {@link StationBindingDiagnosis#ALREADY_BOUND} rather than being
     * refused. That is what makes a ship that moves, unloads, or is rediscovered recover on its own
     * without the console needing a lifecycle listener of its own — the cell is ship-local, so it
     * does not change when the ship does.
     *
     * <p><b>What one call costs, measured by reading the live adapter rather than asserted.</b>
     * One {@code getShipManagingBlock} chunk-claim lookup, one {@code frameOf} — which reaches the
     * engine's loaded-ship set and builds a {@link ShipFrame} that is then only tested for
     * availability — and two registry map reads, allocating roughly a dozen small immutable values.
     * That is bounded per console and touches no ship-wide structure, which is the property
     * {@code AGENTS.md} asks for; it is not free, and an earlier revision of this javadoc claimed
     * "three map reads", which was wrong.
     *
     * <p>An existing station is adopted only when its role <i>and</i> its sharing mode match this
     * console's. A cell carrying a station the console does not agree with is a
     * {@link StationBindingDiagnosis#STATION_CELL_CONFLICT}, because silently adopting one would
     * make the block's own declared sharing mode not authoritative.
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
            boolean mine = existing.get().role().equals(role)
                    && existing.get().sharing() == sharing;
            return mine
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
     * Every station bound on one ship, in station-id order: the consoles a crew member aboard could walk up to.
     *
     * @param ship the ship
     * @return its stations
     */
    public java.util.List<StationDescriptor> stationsOf(ShipKey ship) {
        return stations.stationsOf(Objects.requireNonNull(ship, "ship"));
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
     * Every lease on one station, in acquire order, lapsed or not: a caller that asks whether a
     * console is held checks {@link ControlLease#expiredAt}. A read, for a check that must know
     * whether anybody is flying a ship (ADR-0076: a shuttle is recovered only when nobody holds
     * its Helm).
     *
     * @param station the station
     * @return its leases
     */
    public java.util.List<ControlLease> leasesAt(StationId station) {
        return protocol.leasesAt(Objects.requireNonNull(station, "station"));
    }

    /**
     * Seats an operator at a station.
     *
     * @param key the session and incarnation being opened
     * @param actor the resolved actor
     * @param ship the incarnation the caller believes is live
     * @param station the seat
     * @param access physical, remote, or a server-origin seat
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
     * The station a live session is seated at.
     *
     * <p>Exists for one specific hazard. A physical console's session key is fixed per actor
     * (ADR-0019 D9), so opening a second console supersedes the first console's session while the
     * first console still holds the same key in its own map. Its menu-close would then release a
     * lease and close a session that now belong to the console the operator just sat down at. A
     * console checks here before releasing anything.
     *
     * @param key the session
     * @return the station it is seated at, empty when no live session holds that key
     */
    public Optional<StationId> stationOfSession(SessionKey key) {
        return protocol.session(Objects.requireNonNull(key, "key")).map(StationSession::station);
    }

    /**
     * Whether a session's operator is still in the context its station requires.
     *
     * <p>Stage 7 of ADR-0002 Decision D5's order, asked outside a command. The pipeline already
     * re-evaluates it on every submitted command — walking away from the console is exactly what
     * that stage exists to catch — and this exposes the same question to a console that wants to
     * decide whether a seat is still occupied rather than merely still open. It reaches
     * {@link StationProtocol#requireContext}, which for a physical seat is one Ship API proximity
     * query, so a caller that asks per tick should be asking about crew-sized numbers.
     *
     * @param key the session
     * @return true when the operator still holds the seat's context
     */
    public boolean sessionInContext(SessionKey key) {
        return protocol.requireContext(Objects.requireNonNull(key, "key")).isAvailable();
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
     * Every live session one actor holds, in session order.
     *
     * @param actor the actor
     * @return their sessions' keys
     */
    public java.util.List<SessionKey> sessionsOf(ActorKey actor) {
        return protocol.sessionKeysOf(actor);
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
     * Installs the server seat that gives its stations up to the crew (ADR-0087).
     *
     * @param yielding the yielding seat's owner
     */
    public void useLeaseYield(LeaseYield yielding) {
        this.yielding = Objects.requireNonNull(yielding, "yielding");
    }

    /**
     * Reads the Captain's console claims through this gateway (ADR-0132), once, at composition.
     *
     * @param composed the server's claims
     */
    public void useClaims(dev.voidcraft.domain.station.ConsoleClaims composed) {
        this.claims = Objects.requireNonNull(composed, "composed");
    }

    /**
     * The command domains a session holds by the Captain's claims on a ship.
     *
     * @param session the session
     * @param ship the ship
     * @return the claimed domains, empty when it holds none
     */
    public java.util.Set<dev.voidcraft.model.station.CommandDomain> claimsOf(SessionKey session,
            dev.voidcraft.model.ship.ShipKey ship) {
        java.util.Set<dev.voidcraft.model.station.CommandDomain> held =
                java.util.EnumSet.noneOf(dev.voidcraft.model.station.CommandDomain.class);
        for (dev.voidcraft.domain.station.ConsoleClaims.Claim claim : claims.claimsOn(ship)) {
            if (claim.holder().equals(session)) {
                held.add(claim.domain());
            }
        }
        return held;
    }

    /**
     * Every console claim standing on a ship, the Captain's and the computer's (ADR-0132, ADR-0137).
     *
     * @param ship the ship
     * @return the claims, in domain order
     */
    public java.util.List<dev.voidcraft.domain.station.ConsoleClaims.Claim> claimsOn(
            dev.voidcraft.model.ship.ShipKey ship) {
        return claims.claimsOn(Objects.requireNonNull(ship, "ship"));
    }

    /**
     * The server's role table.
     *
     * @return the permissions the protocol decides with
     */
    public dev.voidcraft.model.station.StationPermissions permissions() {
        return protocol.permissions();
    }

    /**
     * Acquires the control lease for the session's station.
     *
     * <p>When the station's role on its ship is held by a server seat that yields to the crew — ENGAGE ALL's
     * (ADR-0087) or a kept course's (ADR-0091) — that seat stands down first and the lease is taken: a crew member
     * who sits down at the console takes its controls. A station held by anybody else is refused exactly as the
     * protocol refuses it.
     *
     * @param key the session
     * @param tick the acquiring tick
     * @return the lease, or the named refusal
     */
    public StationResult<ControlLease> acquire(SessionKey key, TickStamp tick) {
        return reclaim(key, tick, LeaseYield.Claim.TOOK_CONTROLS);
    }

    /**
     * {@link #acquire}, saying why the crew seat claims the station: a console's Disengage key
     * claims it to stand ENGAGE ALL down, which the automation records as a disengagement rather than
     * as a crew member taking the controls.
     *
     * <p><b>The yielding seat is asked first, whichever console of the role it sits at (ADR-0100).</b> A ship's Helm
     * flight token is one per ship while a lease is one per console, so a crew member's lease at a second Helm
     * console is no use to them while a server seat at the first holds the token: every key they press is refused.
     * Asking before the protocol is asked means the lease they take is the one flight control then binds to. At the
     * same station the order is immaterial: the protocol would have refused with {@code NO_CONTROL_LEASE}, and the
     * yield been asked then.
     *
     * <p>It is asked only when the claimant could then have the console: when the claimant's session is open and its
     * operator still in the context the console needs (stage 7, which {@code acquire} runs before it looks at who
     * holds the lease), and nobody but the claimant and the yielding seats holds the console's lease. A claim at a
     * console another crew member holds, or from a seat whose player has walked out of reach, is refused as the
     * protocol refuses it and stands nothing down, so a seat that cannot have a console never costs the crew their
     * automation.
     *
     * @param key the session
     * @param tick the acquiring tick
     * @param claim why
     * @return the lease, or the named refusal
     */
    public StationResult<ControlLease> reclaim(SessionKey key, TickStamp tick, LeaseYield.Claim claim) {
        Objects.requireNonNull(claim, "claim");
        Optional<StationId> station = stationOfSession(key);
        if (station.isPresent() && protocol.requireContext(key).isAvailable()
                && heldOnlyByYieldingSeats(station.orElseThrow(), key)) {
            yielding.yieldStation(station.orElseThrow(), key, claim, tick);
        }
        return protocol.acquire(key, tick);
    }

    /**
     * The ship computer's claim on a console role, which its speaker asked to stand automation down for (ADR-0137
     * D1): every yielding seat sitting at a console whose role holds a domain the claim would take is asked to give
     * way exactly as a crew member's key press asks it ({@link LeaseYield.Claim#TOOK_CONTROLS}). The claim itself is
     * submitted afterwards and decided by the pipeline, which refuses it while anybody still sits there.
     *
     * <p>It stands nothing down unless the claimant could then have the consoles: its session must be open and in
     * context, the claim must stand on every count but attendance (not a match ship, a working computer, no other
     * session's claim: {@code ConsoleClaims.yieldingClaimWouldStand}), and nobody but yielding seats may sit at any of
     * the consoles. A console a crew member attends costs the crew no automation, as at {@link #reclaim}.
     *
     * @param claimant the computer role's session
     * @param console the console role it will claim
     * @param tick the tick
     * @return how many yielding seats gave way
     */
    public int yieldRoleTo(SessionKey claimant, StationRole console, TickStamp tick) {
        Objects.requireNonNull(claimant, "claimant");
        Objects.requireNonNull(console, "console");
        Optional<StationSession> session = protocol.session(claimant);
        if (session.isEmpty() || !protocol.requireContext(claimant).isAvailable()) {
            return 0;
        }
        java.util.Set<dev.voidcraft.model.station.CommandDomain> domains =
                ConsoleAttendance.claimable(protocol.permissions(), session.orElseThrow().role(), console);
        if (claims == null || !claims.yieldingClaimWouldStand(session.orElseThrow().ship(), claimant, domains)) {
            return 0;
        }
        java.util.List<StationSession> attending =
                ConsoleAttendance.attending(protocol, session.orElseThrow().ship(), claimant, domains);
        for (StationSession seat : attending) {
            if (!yielding.ownsSession(seat.key())) {
                return 0;
            }
        }
        int yielded = 0;
        for (StationSession seat : attending) {
            if (yielding.yieldStation(seat.station(), claimant, LeaseYield.Claim.TOOK_CONTROLS, tick)) {
                yielded++;
            }
        }
        return yielded;
    }

    /**
     * One live session.
     *
     * @param key the session
     * @return the session, empty when it is not live
     */
    public Optional<StationSession> session(SessionKey key) {
        return protocol.session(Objects.requireNonNull(key, "key"));
    }

    /**
     * Every other session on a ship sitting at a console whose role holds one of the domains (ADR-0137 D1's rule,
     * {@link ConsoleAttendance}).
     *
     * @param ship the ship
     * @param claimant the claiming session, never counted
     * @param domains the domains a claim would take
     * @return the attending sessions
     */
    public java.util.List<StationSession> attending(dev.voidcraft.model.ship.ShipKey ship, SessionKey claimant,
            java.util.Set<dev.voidcraft.model.station.CommandDomain> domains) {
        return ConsoleAttendance.attending(protocol, ship, claimant, domains);
    }

    /**
     * Every live session on one ship: what the ship computer reads to tell its crew which consoles are attended
     * (ADR-0137 D3).
     *
     * @param ship the ship
     * @return the sessions, in session order
     */
    public java.util.List<StationSession> sessionsOn(dev.voidcraft.model.ship.ShipKey ship) {
        return protocol.sessionsOf(Objects.requireNonNull(ship, "ship"));
    }

    /**
     * Whether every live lease on a station is the claimant's own or a yielding seat's, so that the claimant could
     * hold it once those seats had stood down. Vacuously true for a free station.
     */
    private boolean heldOnlyByYieldingSeats(StationId station, SessionKey claimant) {
        for (ControlLease lease : protocol.leasesAt(station)) {
            if (!lease.holder().equals(claimant) && !yielding.ownsSession(lease.holder())) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether a crew member sitting down at a station should watch rather than take its controls: a seat that
     * yields only to a deliberate claim holds its role on the ship, as ENGAGE ALL holds the Helm and Tactical
     * (ADR-0096 D5) — at every console of those roles, not only the two it seated at (ADR-0100). A console another
     * crew member holds is not one: a seat there is refused as it always was, rather than left to watch a console
     * it cannot take.
     *
     * @param station the station
     * @return true when sitting down there should not take the lease
     */
    public boolean watchedOnSit(StationId station) {
        return yielding.watchedOnSit(Objects.requireNonNull(station, "station"))
                && heldOnlyByYieldingSeats(station, null);
    }

    /**
     * Whether a session is a server seat that gives its station up when claimed — an automation's or a crew
     * actor's (ADR-0112 D5) — rather than a crew member's own: what an automation asks before it counts a console
     * as manned.
     *
     * @param session the session
     * @return true for a yielding seat
     */
    public boolean yieldingSeat(SessionKey session) {
        return yielding.ownsSession(Objects.requireNonNull(session, "session"));
    }

    /**
     * Hands a held lease to another session seated at the same station: how a crew member who orders
     * ENGAGE ALL hands the Tactical console to the automation's seat (ADR-0087).
     *
     * @param from the current holder
     * @param to the successor
     * @param tick the transfer tick
     * @return the successor's lease, or the named refusal
     */
    public StationResult<ControlLease> transfer(SessionKey from, SessionKey to, TickStamp tick) {
        return protocol.transfer(from, to, tick);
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
     * The control lease a session holds, if any. Read-only.
     *
     * <p>For a surface that wants to tell an operator "you do not hold this station" before it
     * submits, as the Helm's {@code /helm} chat command does (Issue #283). It decides nothing: the
     * pipeline's stage 6 is still what refuses a command without a lease.
     *
     * @param key the session
     * @return its lease, empty when it holds none
     */
    public Optional<ControlLease> leaseOf(SessionKey key) {
        return protocol.leaseOf(Objects.requireNonNull(key, "key"));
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
        CommandAcknowledgement acknowledgement = bus.submit(envelope, tick);
        submitObserver.submitted(envelope, acknowledgement, tick);
        return acknowledgement;
    }

    /**
     * Hands every submit and its answer to an observer, after the bus has decided it (ADR-0159 D2).
     *
     * <p>The observer only watches: it is called after the acknowledgement exists and its return is ignored, so
     * nothing it does can change what a command decides. The Bug Recorder is the one observer.
     *
     * @param observer the observer, {@link SubmitObserver#NONE} to stop observing
     */
    public void useSubmitObserver(SubmitObserver observer) {
        this.submitObserver = Objects.requireNonNull(observer, "observer");
    }

    /** Watches station command submits without taking part in them. */
    @FunctionalInterface
    public interface SubmitObserver {

        /** Observes nothing. */
        SubmitObserver NONE = (envelope, acknowledgement, tick) -> {
        };

        /**
         * One submit and stages 0 to 3's answer.
         *
         * @param envelope the command
         * @param acknowledgement its answer
         * @param tick the submitting tick
         */
        void submitted(CommandEnvelope envelope, CommandAcknowledgement acknowledgement, TickStamp tick);
    }
}
