package dev.voidcraft.domain.station;

import dev.voidcraft.domain.helm.HelmCommandOrigin;
import dev.voidcraft.domain.helm.HelmCommands;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.LeaseEndReason;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationRole;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Binds Helm's control token to the station lease for one role.
 *
 * <p>This is the migration Issue #18's scope asks for. Acquiring the lease at a helm station is
 * what grants flight control, and losing it — released, transferred, taken over, timed out,
 * disconnected, died, fenced, or the console mined — is what takes it away. {@link HelmCommands}
 * refuses a CLIENT origin on grant and revoke, so no client-originated path can put a ship under
 * control.
 *
 * <p><b>A lease is scoped to {@code (ship, station)}; the Helm control token is scoped to
 * {@code (ship)}.</b> Those are different scopes, and nothing stops a builder welding a second
 * console with the flight role onto the same hull, or declaring one shared. Binding every granted
 * flight lease straight onto the token made a second, uncontested acquire silently steal control
 * from the incumbent — no takeover, no entitlement check — and made releasing that second lease
 * strip the token from a ship whose first lease was still live, leaving a helm nobody could fly.
 *
 * <p>This class therefore tracks which lease currently owns flight control per ship. The first
 * flight lease takes it; a later one is admitted as a lease but does not displace the incumbent,
 * because displacing a holder is the protocol's decision — takeover and transfer — and not a side
 * effect of sitting down at a spare console. When the controlling lease ends, control is released.
 *
 * <p>The role is a constructor argument rather than a hard-coded {@code HELM} so a server that
 * names its flight station something else still gets flight control wired to it.
 *
 * <p>{@code HelmSystem} additionally clears control on its own lifecycle fence. That is a
 * deliberate safety net rather than a second way to <i>grant</i> control: no path but a lease
 * event can put a ship under control, and a ship leaving {@code ACTIVE} must lose the stick even
 * if this bridge was never registered.
 */
@CalledOn(ThreadRole.GAME)
public final class HelmLeaseBridge implements StationLeaseListener, ConsoleClaims.FlightHandover {

    /**
     * The roles a server grants the flight token to (ADR-0130): the Helm, and the Conn, whose one seat flies a
     * single-seat craft. The first flight lease on a ship holds it.
     */
    public static final Set<StationRole> PILOT_ROLES =
            Set.of(StationRoles.HELM, StationRoles.CONN);

    private final HelmCommands helm;
    private final Set<StationRole> flightRoles;
    private final Map<ShipKey, ControlLease> controlling = new LinkedHashMap<>();
    /** Each ship's latest live flight-role lease, held or not: who the token goes back to after a claim. */
    private final Map<ShipKey, ControlLease> pilots = new LinkedHashMap<>();
    /** Each ship whose token a Captain's FLIGHT claim holds, and the claiming lease (ADR-0132). */
    private final Map<ShipKey, Long> claimed = new LinkedHashMap<>();
    private long refusedBindings;

    /**
     * @param helm the Helm origin gate
     * @param flightRole the role whose lease grants flight control
     */
    public HelmLeaseBridge(HelmCommands helm, StationRole flightRole) {
        this(helm, Set.of(Objects.requireNonNull(flightRole, "flightRole")));
    }

    /**
     * A bridge for several flight roles: the Helm, and the single-seat Conn (ADR-0130), whose one seat
     * holds the stick of a ship with no Helm console. The incumbency rule is unchanged across roles: the
     * first flight lease on a ship holds the token, whichever of these roles it is.
     *
     * @param helm the Helm origin gate
     * @param flightRoles the roles whose leases grant flight control; not empty
     */
    public HelmLeaseBridge(HelmCommands helm, Set<StationRole> flightRoles) {
        this.helm = Objects.requireNonNull(helm, "helm");
        this.flightRoles = Set.copyOf(Objects.requireNonNull(flightRoles, "flightRoles"));
        if (this.flightRoles.isEmpty()) {
            throw new IllegalArgumentException("a flight lease bridge needs at least one flight role");
        }
    }

    /**
     * How many grants or revokes the flight surface refused.
     *
     * <p>Both calls return a {@code HelmResult} that has nowhere to go — a lease event is not a
     * command and has no acknowledgement — so a refusal would otherwise be silent, and a silent
     * refusal is exactly a lease and a token disagreeing about who is flying. Counting them gives
     * a diagnostic something to assert on and a test something to fail against.
     *
     * @return the count since startup
     */
    public long refusedBindings() {
        return refusedBindings;
    }

    /**
     * Which lease currently owns flight control on a ship.
     *
     * @param ship the ship
     * @return the lease id, zero when the ship is not under control
     */
    public long controllingLease(ShipKey ship) {
        var lease = controlling.get(Objects.requireNonNull(ship, "ship"));
        return lease == null ? 0 : lease.id();
    }

    /** A second seated pilot may hold a valid lease without owning the current demand. */
    public Optional<StationId> controllingStation(ShipKey ship, long token) {
        var lease = controlling.get(ship);
        return lease != null && lease.id() == token ? Optional.of(lease.station()) : Optional.empty();
    }

    @Override
    public void onLeaseGranted(ControlLease lease, ShipHandle ship, TickStamp tick) {
        if (!flightRoles.contains(lease.role())) {
            return;
        }
        pilots.put(lease.ship(), lease);
        long incumbent = controllingLease(lease.ship());
        if (incumbent != 0L
                && incumbent != lease.id()
                && helm.tokenOf(lease.ship()).filter(token -> token.id() == incumbent).isPresent()) {
            // Another flight station already holds the stick. Taking it here would bypass the
            // exclusivity and takeover rules the protocol enforces per station.
            return;
        }
        if (helm.grant(HelmCommandOrigin.SERVER, ship, lease.actor(), lease.id(), tick)
                .isAvailable()) {
            controlling.put(lease.ship(), lease);
        } else {
            refusedBindings++;
        }
    }

    @Override
    public void onLeaseEnded(
            ControlLease lease, LeaseEndReason reason, ShipHandle ship, TickStamp tick) {
        if (!flightRoles.contains(lease.role())) {
            return;
        }
        ControlLease pilot = pilots.get(lease.ship());
        if (pilot != null && pilot.id() == lease.id()) {
            pilots.remove(lease.ship());
        }
        // Revoke only when the ending lease is still the one control is bound to. An
        // unconditional revoke would let a late-arriving end event for a superseded lease strip
        // control from the successor that already holds it.
        if (helm.tokenOf(lease.ship()).filter(token -> token.id() == lease.id()).isEmpty()) {
            if (controllingLease(lease.ship()) == lease.id()) controlling.remove(lease.ship());
            return;
        }
        // A lease handed to another seat hands the course over with it (ADR-0091); the successor's grant
        // follows in the same tick. Every other end is a revoke, and releases the autopilot.
        boolean handedOn = reason == LeaseEndReason.TRANSFERRED;
        if ((handedOn ? helm.handOver(HelmCommandOrigin.SERVER, ship, tick)
                : helm.revoke(HelmCommandOrigin.SERVER, ship, tick)).isAvailable()) {
            controlling.remove(lease.ship());
        } else {
            refusedBindings++;
        }
    }

    /**
     * A Captain's FLIGHT claim (ADR-0132): the token is handed from whoever holds it to the claiming lease, with the
     * autopilot set aside for it as on any handover (ADR-0091).
     */
    @Override
    public boolean claim(ShipHandle ship, ControlLease claimant, TickStamp tick) {
        if (helm.tokenOf(ship.ship()).isPresent()
                && !helm.handOver(HelmCommandOrigin.SERVER, ship, tick).isAvailable()) {
            refusedBindings++;
            return false;
        }
        if (!helm.grant(HelmCommandOrigin.SERVER, ship, claimant.actor(), claimant.id(), tick).isAvailable()) {
            refusedBindings++;
            return false;
        }
        controlling.put(ship.ship(), claimant);
        claimed.put(ship.ship(), claimant.id());
        return true;
    }

    /**
     * The FLIGHT claim's end: the token leaves the claiming lease and goes back to the ship's live flight station, if
     * one still holds a lease, with the course handed on to it; with none it is revoked.
     */
    @Override
    public void giveBack(ShipHandle ship, long claimant, TickStamp tick) {
        if (claimed.remove(ship.ship(), claimant)
                && helm.tokenOf(ship.ship()).filter(token -> token.id() == claimant).isPresent()) {
            ControlLease pilot = pilots.get(ship.ship());
            boolean handed = (pilot != null ? helm.handOver(HelmCommandOrigin.SERVER, ship, tick)
                    : helm.revoke(HelmCommandOrigin.SERVER, ship, tick)).isAvailable();
            controlling.remove(ship.ship());
            if (!handed) {
                refusedBindings++;
                return;
            }
            if (pilot != null) {
                if (helm.grant(HelmCommandOrigin.SERVER, ship, pilot.actor(), pilot.id(), tick).isAvailable()) {
                    controlling.put(ship.ship(), pilot);
                } else {
                    refusedBindings++;
                }
            }
        }
    }
}
