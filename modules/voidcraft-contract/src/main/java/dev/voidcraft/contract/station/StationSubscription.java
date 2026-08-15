package dev.voidcraft.contract.station;

import dev.voidcraft.model.station.CommandDomain;
import java.util.Objects;
import java.util.Set;

/**
 * The station-scoped replication topics one observer has earned.
 *
 * <p>Interest is derived from the role the observer is actually seated in, so Engineering's power
 * detail does not reach Tactical and Tactical's target locks do not reach Engineering. The set is
 * the same one {@link dev.voidcraft.model.station.StationPermissions} uses to decide what that
 * role may request, which keeps "what you can see" and "what you can ask for" from drifting into
 * two tables that disagree.
 *
 * <p>{@code crewVisible} is separate from the domain set because seat and control state are crew
 * information rather than subsystem information: every member of a bridge needs to see who is
 * flying, and none of them needs another station's internals to know it.
 *
 * @param crewVisible whether the observer may see seats and control state on this ship at all
 * @param domains the subsystem topics this observer's role has earned
 */
public record StationSubscription(boolean crewVisible, Set<CommandDomain> domains) {

    /** Nothing: what a non-member or an enemy observer receives. */
    public static final StationSubscription NONE = new StationSubscription(false, Set.of());

    public StationSubscription {
        Objects.requireNonNull(domains, "domains");
        domains = Set.copyOf(domains);
        if (!crewVisible && !domains.isEmpty()) {
            throw new IllegalArgumentException(
                    "an observer who cannot see the crew cannot hold subsystem topics");
        }
    }
}
