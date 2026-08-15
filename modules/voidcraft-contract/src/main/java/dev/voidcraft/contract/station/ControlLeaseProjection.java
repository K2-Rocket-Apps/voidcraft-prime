package dev.voidcraft.contract.station;

import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.StationRole;
import java.util.Objects;
import java.util.Optional;

/**
 * What one observer may see of one station's control state.
 *
 * <p>Travels on ADR-0003's {@code durable-delta} class, which is where the networking plan already
 * places "station lease" and which is entitled by role and membership. It carries whether the
 * station is held and by whom in display terms, never the lease id: the id is the admission key
 * the server checks, and replicating an admission key to every crew member would make possession
 * of a wire value into authority, which ADR-0002 D5 forbids outright.
 *
 * <p>{@code remainingTicks} is deliberately coarse. A console needs to show that control is about
 * to lapse; it does not need a countdown precise enough to time a takeover against.
 *
 * @param present whether this observer is entitled
 * @param role the station's role, empty when omitted
 * @param sharing whether the station admits concurrent holders, empty when omitted
 * @param held whether anyone holds it
 * @param holderName an opaque per-observer label for the holder, empty when nobody holds it
 * @param remainingTicks ticks until the lease lapses without renewal, empty when nobody holds it
 */
public record ControlLeaseProjection(
        boolean present,
        Optional<StationRole> role,
        Optional<ControlSharing> sharing,
        boolean held,
        Optional<String> holderName,
        Optional<Long> remainingTicks) {

    public ControlLeaseProjection {
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(sharing, "sharing");
        Objects.requireNonNull(holderName, "holderName");
        Objects.requireNonNull(remainingTicks, "remainingTicks");
        if (!present
                && (role.isPresent()
                        || sharing.isPresent()
                        || held
                        || holderName.isPresent()
                        || remainingTicks.isPresent())) {
            throw new IllegalArgumentException("an omitted projection cannot carry control state");
        }
        if (held != holderName.isPresent() || held != remainingTicks.isPresent()) {
            throw new IllegalArgumentException("a held lease names its holder and its remaining time");
        }
        if (remainingTicks.filter(ticks -> ticks < 0L).isPresent()) {
            throw new IllegalArgumentException("remaining ticks must not be negative");
        }
    }

    /**
     * An omitted station: unentitled observers receive this, not a redacted row.
     *
     * @return the empty projection
     */
    public static ControlLeaseProjection omitted() {
        return new ControlLeaseProjection(
                false, Optional.empty(), Optional.empty(), false, Optional.empty(), Optional.empty());
    }
}
