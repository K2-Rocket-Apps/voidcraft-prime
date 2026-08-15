package dev.voidcraft.model.station;

import java.util.Objects;
import java.util.Set;

/**
 * Server policy for sessions, leases, rate, queue bounds, and physical versus remote context.
 *
 * <p>Every bound here is a declared number rather than a constant buried in a loop, because each
 * one is something a server operator legitimately wants to change and something a test needs to
 * drive past. The proximity radius in particular is policy and not physics: a bridge whose helm
 * console faces a two-metre gap is a build decision, not a bug in the protocol.
 *
 * <p>{@code remoteRoles} is how Issue #18's "physical/remote station context is explicit and
 * configurable by server policy" invariant is met. A role absent from that set must be reached
 * physically; a role in it may hold a station over an authorised link. Nothing here consults an
 * actor kind: automation is not remote by nature and a player is not physical by nature.
 *
 * @param leaseTimeoutTicks ticks a lease survives without a command or heartbeat, positive
 * @param sessionTimeoutTicks ticks a session survives without being seen, at least the lease
 *     timeout so a session never outlives its own lease's grace
 * @param maxSubmissionsPerTick envelopes one session incarnation may submit in one tick
 * @param maxQueuedActions undrained action envelopes one session may hold, positive
 * @param maxSupersessionRecords bounded supersession acknowledgements retained per session
 * @param proximityMetres radius in metres the Ship API proximity port is asked about
 * @param maxSessionsPerShip admission bound on live sessions for one ship, positive
 * @param remoteRoles roles a server operator has authorised to hold a station remotely
 */
public record StationPolicy(
        int leaseTimeoutTicks,
        int sessionTimeoutTicks,
        int maxSubmissionsPerTick,
        int maxQueuedActions,
        int maxSupersessionRecords,
        int proximityMetres,
        int maxSessionsPerShip,
        Set<StationRole> remoteRoles) {

    public StationPolicy {
        Objects.requireNonNull(remoteRoles, "remoteRoles");
        requirePositive(leaseTimeoutTicks, "leaseTimeoutTicks");
        requirePositive(sessionTimeoutTicks, "sessionTimeoutTicks");
        requirePositive(maxSubmissionsPerTick, "maxSubmissionsPerTick");
        requirePositive(maxQueuedActions, "maxQueuedActions");
        requirePositive(maxSupersessionRecords, "maxSupersessionRecords");
        requirePositive(maxSessionsPerShip, "maxSessionsPerShip");
        // The Ship API's proximity query refuses a non-positive radius outright, so a policy that
        // named one would fail at the first command rather than at configuration time.
        requirePositive(proximityMetres, "proximityMetres");
        if (sessionTimeoutTicks < leaseTimeoutTicks) {
            throw new IllegalArgumentException(
                    "session timeout " + sessionTimeoutTicks
                            + " must not precede lease timeout " + leaseTimeoutTicks);
        }
        remoteRoles = Set.copyOf(remoteRoles);
    }

    /**
     * The default policy: a five-second lease grace, a fifteen-second session grace, an
     * eight-envelope submission budget matching the Helm and power surfaces Issue #18 migrates,
     * a four-metre console reach, and physical-only stations.
     *
     * @return the standard policy
     */
    public static StationPolicy standard() {
        return new StationPolicy(100, 300, 8, 8, 16, 4, 64, Set.of());
    }

    /**
     * This policy with a different set of remotely reachable roles.
     *
     * @param roles the roles a server operator authorises for remote access
     * @return the adjusted policy
     */
    public StationPolicy withRemoteRoles(Set<StationRole> roles) {
        return new StationPolicy(
                leaseTimeoutTicks,
                sessionTimeoutTicks,
                maxSubmissionsPerTick,
                maxQueuedActions,
                maxSupersessionRecords,
                proximityMetres,
                maxSessionsPerShip,
                roles);
    }

    /**
     * Whether a role may be held over an authorised remote link under this policy.
     *
     * @param role the station's role
     * @return true when remote access is configured for it
     */
    public boolean allowsRemote(StationRole role) {
        Objects.requireNonNull(role, "role");
        return remoteRoles.contains(role);
    }

    private static void requirePositive(int value, String field) {
        if (value <= 0) {
            throw new IllegalArgumentException(field + " must be positive, got " + value);
        }
    }
}
