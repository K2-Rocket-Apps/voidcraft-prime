package dev.voidcraft.model.station;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;

/**
 * Permission to <i>request</i> actions at one station, held by one session incarnation.
 *
 * <p>Issue #18's invariant is exact: "a lease grants permission to request actions, not authority
 * over outcomes". Holding this record lets stage 6 admit an envelope. It does not reserve power,
 * guarantee a thruster answers, or make the allocator produce the demanded acceleration — those
 * remain the owning system's decision, reported back as an honest residual or a shed load.
 *
 * <p>ADR-0002 Decision D5 scopes a lease to {@code (ship, station)} and to the exact
 * {@code (session, incarnation)} that acquired it. A lease on one ship's helm grants nothing on
 * another ship, and closing one of an actor's two sessions does not revoke the other's lease.
 *
 * @param id the server-minted lease id, positive; this is also the Helm control-token id, so a
 *     migrated Helm session and its lease cannot disagree about who is flying
 * @param ship the ship
 * @param station the station
 * @param role the station's role at acquire time
 * @param holder the exact session incarnation that acquired it
 * @param actor the resolved actor behind that incarnation, for audit
 * @param sharing whether this station admits concurrent leases
 * @param acquiredTick when it was granted
 * @param expiresTick when it lapses without renewal
 */
public record ControlLease(
        long id,
        ShipKey ship,
        StationId station,
        StationRole role,
        SessionKey holder,
        ActorKey actor,
        ControlSharing sharing,
        long acquiredTick,
        long expiresTick) {

    public ControlLease {
        if (id <= 0L) {
            throw new IllegalArgumentException("lease id must be positive, got " + id);
        }
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(station, "station");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(holder, "holder");
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(sharing, "sharing");
        if (acquiredTick < 0L) {
            throw new IllegalArgumentException("acquire tick must not be negative, got " + acquiredTick);
        }
        if (expiresTick <= acquiredTick) {
            throw new IllegalArgumentException(
                    "lease expiry " + expiresTick + " must follow acquire " + acquiredTick);
        }
    }

    /**
     * Whether this lease has lapsed at a tick.
     *
     * @param tick the evaluating tick
     * @return true when the tick is at or past expiry
     */
    public boolean expiredAt(long tick) {
        return tick >= expiresTick;
    }

    /**
     * This lease renewed to a later expiry.
     *
     * @param tick the renewing tick
     * @param timeoutTicks how long the renewed lease lives
     * @return the renewed lease
     */
    public ControlLease renewed(long tick, int timeoutTicks) {
        if (timeoutTicks <= 0) {
            throw new IllegalArgumentException("lease timeout must be positive, got " + timeoutTicks);
        }
        long expiry = Math.addExact(tick, timeoutTicks);
        return expiry <= expiresTick
                ? this
                : new ControlLease(
                        id, ship, station, role, holder, actor, sharing, acquiredTick, expiry);
    }
}
