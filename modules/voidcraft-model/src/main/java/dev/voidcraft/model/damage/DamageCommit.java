package dev.voidcraft.model.damage;

import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.Objects;
import java.util.Set;

/**
 * Proof that a P7 plan committed in P8. Topology topics are derived from the committed
 * mutations, never from a speculative client effect.
 *
 * @param plan the committed plan
 * @param tick the committing tick
 * @param topics typed dirty destinations
 * @param split the connectivity observation retained with the commit
 */
public record DamageCommit(
        DamagePlan plan, TickStamp tick, Set<InvalidationTopic> topics, SplitObservation split) {

    public DamageCommit {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(tick, "tick");
        Objects.requireNonNull(topics, "topics");
        Objects.requireNonNull(split, "split");
        topics = Set.copyOf(topics);
        if (topics.isEmpty()) {
            throw new IllegalArgumentException("a damage commit must name at least one topic");
        }
    }
}
