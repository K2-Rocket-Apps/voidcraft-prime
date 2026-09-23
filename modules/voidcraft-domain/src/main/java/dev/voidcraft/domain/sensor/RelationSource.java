package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.sensor.IffRelation;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.Optional;

/**
 * What one ship believes another to be: the producer of {@code IFF_RELATION}.
 *
 * <p>The sweep and the decoy merge ask this once per observation and put the answer on the
 * {@link ObservationGeometry}; {@link TruthReduction} decides whether the observer's tier may hold
 * it. Nothing here is disclosure: a relation this returns for a contact the observer has only
 * detected is computed and then withheld, exactly as a classified field is.
 *
 * <p>Issue #224's implementation is {@code IffAssessor}. It lives outside this package because it
 * reads locks, designations and damage, none of which the sensor layer depends on.
 */
@FunctionalInterface
@CalledOn(ThreadRole.GAME)
public interface RelationSource {

    /** No assessment at all: every relation is left to whatever the target's truth declares. */
    RelationSource NONE = (target, observerShip) -> Optional.empty();

    /**
     * The believed relation of one target, from one observing ship.
     *
     * @param target the observed ship
     * @param observerShip the ship the observer is crewing
     * @return the relation, or empty when this source does not assess the pair
     */
    Optional<IffRelation> relationOf(ShipKey target, ShipKey observerShip);
}
