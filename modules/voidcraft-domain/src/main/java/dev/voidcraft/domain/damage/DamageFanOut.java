package dev.voidcraft.domain.damage;

import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.topology.InvalidationTopic;
import java.util.LinkedHashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Typed topology destinations after a committed damage plan.
 *
 * <p>Every topic here is a routing destination for work Issue #24 and later content issues own.
 * Atmosphere, fire, and repair are explicit non-goals of Issue #23; they are named as dirty
 * topics so those issues can subscribe without this record changing. Crew tasks ride
 * {@link InvalidationTopic#STATION_STATE}: ADR-0018 binds a station to a ship-local cell, so a
 * removed cell or a struck occupant can retire the seat a task was standing at. Presentation is
 * not a topic at all — it is a journal consumer, so effects derive from the committed
 * {@code WEAPON_HIT} / {@code DAMAGE_COMMIT} record rather than from a speculative client hit.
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
        // Always: a commit happened, and an inconclusive or severed observation is carried on the
        // same topic rather than on one nobody subscribes to.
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
            topics.add(InvalidationTopic.STATION_STATE);
        }
        if (!plan.componentStrikes().isEmpty()) {
            topics.add(InvalidationTopic.COMPONENT_INDEX);
            topics.add(InvalidationTopic.POWER_TOPOLOGY);
            topics.add(InvalidationTopic.PROPULSION_STATE);
            topics.add(InvalidationTopic.SHIELD_STATE);
            topics.add(InvalidationTopic.SENSOR_TOPOLOGY);
            topics.add(InvalidationTopic.STATION_STATE);
        }
        return Set.copyOf(topics);
    }
}
