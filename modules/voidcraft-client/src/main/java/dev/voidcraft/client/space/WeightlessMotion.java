package dev.voidcraft.client.space;

import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;
import java.util.Optional;

/**
 * A weightless player's velocity, one tick at a time (ADR-0107 D1): pure drift. Client-side math,
 * beside ADR-0079's {@code ShipSpaceMotion}.
 *
 * <p>In open space nothing changes a player's velocity — no gravity, no drag, and no input, so a
 * player who steps off a moving hull keeps the hull's velocity and the hull accelerates away from
 * them. Control needs something to touch:
 *
 * <ul>
 *   <li><b>Touching, no key:</b> nothing here changes; the engine's collision stops the part of the
 *       motion that goes into the block and the player slides along it.
 *   <li><b>Touching, sneak held:</b> they hold on, taking the surface's own velocity — at rest
 *       beside a hull at rest, carried along by one that moves.
 *   <li><b>Touching, a move key or jump held:</b> they push off at {@link #PUSH_SPEED_PER_TICK},
 *       relative to the surface, the way the push points. A push wins over a hold.
 * </ul>
 *
 * <p>Whether a player is touching anything is the caller's geometric probe, not the previous
 * move's collision flags: a review found that a player who stopped against a wall set no flag on
 * their next zero-length move, so contact vanished and they could never push off again.
 *
 * <p>World metres per tick, like vanilla's entity velocity.
 */
public final class WeightlessMotion {

    /** How fast a push-off leaves: 0.15 m a tick, 3 m/s — a firm shove, not a jump. */
    public static final double PUSH_SPEED_PER_TICK = 0.15;

    private WeightlessMotion() {
    }

    /**
     * @param velocity the velocity after the previous tick's movement
     * @param surface the velocity of what the player is touching, or empty when they touch nothing
     * @param holding whether sneak is held
     * @param push the push the player is holding, in world axes, or empty; only its direction counts
     * @return the velocity to move by this tick
     */
    public static WorldVector next(
            WorldVector velocity, Optional<WorldVector> surface, boolean holding, Optional<WorldVector> push) {
        Objects.requireNonNull(velocity, "velocity");
        Objects.requireNonNull(surface, "surface");
        Objects.requireNonNull(push, "push");
        if (surface.isEmpty()) {
            return velocity;
        }
        if (push.isPresent()) {
            double length = push.get().length();
            if (length > 0.0) {
                return surface.get().plus(push.get().scaled(PUSH_SPEED_PER_TICK / length));
            }
        }
        return holding ? surface.get() : velocity;
    }
}
