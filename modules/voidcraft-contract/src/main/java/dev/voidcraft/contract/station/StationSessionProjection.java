package dev.voidcraft.contract.station;

import dev.voidcraft.model.station.SessionState;
import dev.voidcraft.model.station.StationAccessMode;
import dev.voidcraft.model.station.StationRole;
import java.util.Objects;
import java.util.Optional;

/**
 * What one observer may see of one crew seat.
 *
 * <p>The projection never carries an {@code ActorKey}, a {@link dev.voidcraft.model.station.SessionKey},
 * or a lease id. Those are server identities; a client that could read them would be holding the
 * values the protocol's own admission checks are keyed on. What a bridge display actually needs
 * is who is at which station in which role and whether they have the controls, and that is all
 * this record offers.
 *
 * <p>An unentitled observer receives {@link #omitted()} rather than a redacted row, on the same
 * rule Issue #13's authority projection uses: a row with the fields blanked still tells you a
 * station exists and is crewed.
 *
 * @param present whether this observer is entitled to see the seat at all
 * @param role the seat's role, empty when omitted
 * @param state the session lifecycle, empty when omitted
 * @param access physical or remote, empty when omitted
 * @param holdsControl whether this seat currently holds its station's lease
 * @param displayName an opaque per-observer label for the operator, empty when omitted
 */
public record StationSessionProjection(
        boolean present,
        Optional<StationRole> role,
        Optional<SessionState> state,
        Optional<StationAccessMode> access,
        boolean holdsControl,
        Optional<String> displayName) {

    public StationSessionProjection {
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(access, "access");
        Objects.requireNonNull(displayName, "displayName");
        if (!present
                && (role.isPresent()
                        || state.isPresent()
                        || access.isPresent()
                        || displayName.isPresent()
                        || holdsControl)) {
            throw new IllegalArgumentException("an omitted projection cannot carry a seat");
        }
    }

    /**
     * An omitted seat: unentitled observers receive this, not a redacted row.
     *
     * @return the empty projection
     */
    public static StationSessionProjection omitted() {
        return new StationSessionProjection(
                false, Optional.empty(), Optional.empty(), Optional.empty(), false, Optional.empty());
    }
}
