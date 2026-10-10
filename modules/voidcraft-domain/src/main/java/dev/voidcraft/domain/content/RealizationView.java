package dev.voidcraft.domain.content;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.SpaceObject;

/**
 * What the interest layer asks of activation (ADR-0109 D6, D7): the geometry an object really has, and
 * whether it exists as blocks right now.
 */
public interface RealizationView {

    /** A view of nothing realized: every object has its planned geometry and none is simulated. */
    RealizationView NONE = new RealizationView() {
        @Override
        public SpaceObject effective(SpaceObject planned) {
            return planned;
        }

        @Override
        public boolean simulated(CelestialKey key) {
            return false;
        }

        @Override
        public long version() {
            return 0L;
        }
    };

    /**
     * @param planned an object as the planner or the author places it
     * @return the same object with the centre, radius and seed it was realized with when a record says it was
     *     begun; otherwise the planned object. An edit to a type's radius range cannot move or resize an
     *     object that already stands.
     */
    SpaceObject effective(SpaceObject planned);

    /**
     * @param key an object's key
     * @return whether it is realized (all its blocks are placed, or were in an earlier run) and held, so that its
     *     blocks are in the world and loaded
     */
    boolean simulated(CelestialKey key);

    /** @return a number that changes whenever the answer to {@link #simulated} or {@link #effective} could */
    long version();
}
