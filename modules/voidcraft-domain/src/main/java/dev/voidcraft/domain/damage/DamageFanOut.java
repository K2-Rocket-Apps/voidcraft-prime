package dev.voidcraft.domain.damage;

import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Typed topology destinations after a committed damage plan. Atmosphere, fire, and repair are
 * not implemented; they receive a dirty topic so Issue #24 can subscribe.
 */
public final class DamageFanOut {

    private DamageFanOut() {
    }

    /**
     * Topics implied by a committed plan.
     *
     * @param plan the committed plan
     * @return at least {@link InvalidationTopic#DAMAGE_TOPOLOGY}
     */
    public static Set<InvalidationTopic> topics(DamagePlan plan) {
        Objects.requireNonNull(plan, "plan");
        LinkedHashSet<InvalidationTopic> topics = new LinkedHashSet<>();
        topics.add(InvalidationTopic.DAMAGE_TOPOLOGY);
        if (plan.energy().shieldAbsorbed() > 0) {
            topics.add(InvalidationTopic.SHIELD_STATE);
        }
        if (!plan.mutations().isEmpty()) {
            topics.add(InvalidationTopic.COMPONENT_DISCOVERY);
            topics.add(InvalidationTopic.COMPONENT_INDEX);
            topics.add(InvalidationTopic.POWER_TOPOLOGY);
            topics.add(InvalidationTopic.ATMOSPHERE_TOPOLOGY);
            topics.add(InvalidationTopic.SENSOR_TOPOLOGY);
        }
        if (!plan.componentStrikes().isEmpty()) {
            topics.add(InvalidationTopic.COMPONENT_INDEX);
            topics.add(InvalidationTopic.POWER_TOPOLOGY);
            topics.add(InvalidationTopic.PROPULSION_STATE);
            topics.add(InvalidationTopic.SHIELD_STATE);
            topics.add(InvalidationTopic.SENSOR_TOPOLOGY);
        }
        if (plan.partition() == PartitionVerdict.DISCONNECTED
                || plan.partition() == PartitionVerdict.INCONCLUSIVE) {
            topics.add(InvalidationTopic.DAMAGE_TOPOLOGY);
        }
        return Set.copyOf(topics);
    }
}
