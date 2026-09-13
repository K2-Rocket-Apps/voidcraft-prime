package dev.voidcraft.domain.sensor;

import dev.voidcraft.model.ship.ShipKey;

/**
 * How much the space between an observer and a candidate weakens a return.
 *
 * <p>{@link #CLEAR} is not a stub. Open space attenuates nothing, and that is the honest answer for
 * every environment this repository currently simulates — Issue #37's sector model has no nebula,
 * dust, or radiation belt to attenuate through. The interface exists because Issue #34's
 * {@code ObservationInput} declared attenuation as a named input, and because the environment that
 * produces it is exactly the kind of thing that arrives in its own issue; when it does, it binds
 * here and nothing else changes.
 */
@FunctionalInterface
public interface SensorEnvironment {

    /** Open space: nothing between the two hulls but vacuum. */
    SensorEnvironment CLEAR = (observer, candidate) -> 0;

    /**
     * How much this environment weakens a return.
     *
     * @param observer the observing ship
     * @param candidate the candidate
     * @return attenuation in permille, 0 to 1000
     */
    int attenuationPermille(ShipKey observer, SensorCandidate candidate);
}
