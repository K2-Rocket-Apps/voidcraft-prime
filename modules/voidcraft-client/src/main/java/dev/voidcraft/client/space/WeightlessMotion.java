package dev.voidcraft.client.space;

import dev.voidcraft.model.space.WorldVector;
import java.util.List;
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
 *       relative to the surface, the way the push points — but only if it points <b>away</b> from a
 *       face they touch by at least {@link #MIN_PUSH_AWAY} (about 12°). A push along a surface, or
 *       into it, is no push: the owner ruled out crawling along a hull. A push wins over a hold.
 * </ul>
 *
 * <p>Whether a player is touching anything, and which faces, is the caller's geometric probe, not
 * the previous move's collision flags: a review found that a player who stopped against a wall set
 * no flag on their next, zero-length move, so contact vanished and they could never push off again.
 *
 * <p>World metres per tick, like vanilla's entity velocity.
 */
public final class WeightlessMotion {

    /** How fast a push-off leaves: 0.15 m a tick, 3 m/s — a firm shove, not a jump. */
    public static final double PUSH_SPEED_PER_TICK = 0.15;

    /** How far from tangential a push must point away from a touched face: sin 12°. */
    public static final double MIN_PUSH_AWAY = 0.2;

    /**
     * What a player is touching.
     *
     * @param velocity the surface's velocity at the touch, metres per tick
     * @param faces unit directions from the player towards each face they touch
     */
    public record Surface(WorldVector velocity, List<WorldVector> faces) {

        public Surface {
            Objects.requireNonNull(velocity, "velocity");
            faces = List.copyOf(Objects.requireNonNull(faces, "faces"));
        }
    }

    private WeightlessMotion() {
    }

    /**
     * @param velocity the velocity after the previous tick's movement
     * @param surface what the player is touching, or empty when nothing
     * @param holding whether sneak is held
     * @param push the push the player is holding, in world axes, or empty; only its direction counts
     * @return the velocity to move by this tick
     */
    public static WorldVector next(
            WorldVector velocity, Optional<Surface> surface, boolean holding, Optional<WorldVector> push) {
        Objects.requireNonNull(velocity, "velocity");
        Objects.requireNonNull(surface, "surface");
        Objects.requireNonNull(push, "push");
        if (surface.isEmpty()) {
            return velocity;
        }
        if (push.isPresent()) {
            double length = push.get().length();
            if (length > 0.0 && leavesAFace(push.get().scaled(1.0 / length), surface.get().faces())) {
                return surface.get().velocity().plus(push.get().scaled(PUSH_SPEED_PER_TICK / length));
            }
        }
        return holding ? surface.get().velocity() : velocity;
    }

    private static boolean leavesAFace(WorldVector unitPush, List<WorldVector> faces) {
        for (WorldVector face : faces) {
            double away = -(unitPush.x() * face.x() + unitPush.y() * face.y() + unitPush.z() * face.z());
            if (away >= MIN_PUSH_AWAY) {
                return true;
            }
        }
        return false;
    }
}
