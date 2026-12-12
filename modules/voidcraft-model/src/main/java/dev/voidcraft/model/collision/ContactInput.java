package dev.voidcraft.model.collision;

import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * Everything {@link ContactMath#solve(ContactInput)} reads for one contact patch (Issue #646, A3).
 *
 * <p>The values are server-side physics observations (a {@link CollisionWitness} or its bodies). Nothing here may be
 * built from a client-supplied mass, speed, dimension or normal.
 *
 * @param bodyA body A
 * @param bodyB body B (often {@link ContactBody.Fixed} terrain)
 * @param point the contact centroid, world space
 * @param normalBToA the unit contact normal, pointing from B toward A
 * @param restitution the effective restitution e, a candidate tuning in [0, 1]; not the engine's actual response
 * @param contactStep the physics step (callback) the contact belongs to, positive
 * @param observation the measured pre/post response, when the caller has one
 * @param measuredNormalImpulseOnA a measured impulse on A along the normal, N·s, when the caller has one
 */
public record ContactInput(ContactBody bodyA, ContactBody bodyB, WorldPoint point, WorldVector normalBToA,
        double restitution, long contactStep, Optional<ContactObservation> observation,
        OptionalDouble measuredNormalImpulseOnA) {

    public ContactInput {
        Objects.requireNonNull(bodyA, "bodyA");
        Objects.requireNonNull(bodyB, "bodyB");
        Objects.requireNonNull(point, "point");
        Objects.requireNonNull(normalBToA, "normalBToA");
        Objects.requireNonNull(observation, "observation");
        Objects.requireNonNull(measuredNormalImpulseOnA, "measuredNormalImpulseOnA");
    }

    /**
     * An input with no measurement.
     *
     * @param bodyA body A
     * @param bodyB body B
     * @param point the contact point
     * @param normalBToA the B to A normal
     * @param restitution e
     * @param contactStep the physics step
     * @return the input
     */
    public static ContactInput of(ContactBody bodyA, ContactBody bodyB, WorldPoint point, WorldVector normalBToA,
            double restitution, long contactStep) {
        return new ContactInput(bodyA, bodyB, point, normalBToA, restitution, contactStep, Optional.empty(),
                OptionalDouble.empty());
    }

    /**
     * @param measured the measured response
     * @return this input with it
     */
    public ContactInput withObservation(ContactObservation measured) {
        return new ContactInput(bodyA, bodyB, point, normalBToA, restitution, contactStep,
                Optional.of(measured), measuredNormalImpulseOnA);
    }

    /**
     * @param impulse the measured impulse on A along the normal, N·s
     * @return this input with it
     */
    public ContactInput withMeasuredNormalImpulse(double impulse) {
        return new ContactInput(bodyA, bodyB, point, normalBToA, restitution, contactStep, observation,
                OptionalDouble.of(impulse));
    }

    /** @return the same contact seen from the other side: bodies swapped, normal reversed */
    public ContactInput swapped() {
        return new ContactInput(bodyB, bodyA, point, normalBToA.scaled(-1), restitution, contactStep,
                observation.map(ContactObservation::swapped),
                measuredNormalImpulseOnA);
    }
}
