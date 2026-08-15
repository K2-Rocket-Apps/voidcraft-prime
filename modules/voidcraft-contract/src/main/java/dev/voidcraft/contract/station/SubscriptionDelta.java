package dev.voidcraft.contract.station;

import dev.voidcraft.model.station.CommandDomain;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * What changed between two subscriptions, so a role change costs a delta and not a snapshot.
 *
 * <p>ADR-0003 requires interest changes to be incremental. Moving from Engineering to Tactical
 * adds two topics and removes one; it does not resend the ship. {@code resubscribeAll} is the one
 * case that does need a fresh versioned snapshot — an observer who could see nothing before and
 * can see the crew now, which is late join and nothing else.
 *
 * @param added topics the observer has newly earned
 * @param removed topics the observer must stop receiving
 * @param resubscribeAll whether crew visibility was gained, requiring a versioned snapshot first
 */
public record SubscriptionDelta(
        Set<CommandDomain> added, Set<CommandDomain> removed, boolean resubscribeAll) {

    public SubscriptionDelta {
        Objects.requireNonNull(added, "added");
        Objects.requireNonNull(removed, "removed");
        added = Set.copyOf(added);
        removed = Set.copyOf(removed);
    }

    /**
     * The change from one subscription to another.
     *
     * @param before what the observer had
     * @param after what the observer has now
     * @return the delta
     */
    public static SubscriptionDelta between(StationSubscription before, StationSubscription after) {
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(after, "after");
        Set<CommandDomain> added = new LinkedHashSet<>(after.domains());
        added.removeAll(before.domains());
        Set<CommandDomain> removed = new LinkedHashSet<>(before.domains());
        removed.removeAll(after.domains());
        return new SubscriptionDelta(added, removed, !before.crewVisible() && after.crewVisible());
    }

    /**
     * Whether anything at all changed.
     *
     * @return true when the observer's interest set is unchanged
     */
    public boolean empty() {
        return added.isEmpty() && removed.isEmpty() && !resubscribeAll;
    }
}
