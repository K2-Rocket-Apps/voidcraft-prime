package dev.voidcraft.application.transit;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.Objects;

/**
 * Who is asking a turbolift for something, and where the server has them (ADR-0075).
 *
 * <p>The eye is the server's own record of the player, not anything a client names. The feet are
 * found from it along the ship's own down, as {@code CrewGravityService} finds them, because a
 * player standing on a tilted deck is upright in the ship's frame, not the world's.
 *
 * @param actor the rider
 * @param eye their eye, in world space
 * @param eyeHeight how far their eye is above their feet
 */
public record TurboliftRider(ActorKey actor, WorldPoint eye, double eyeHeight) {

    public TurboliftRider {
        Objects.requireNonNull(actor, "actor");
        Objects.requireNonNull(eye, "eye");
        if (!Double.isFinite(eyeHeight) || eyeHeight < 0.0) {
            throw new IllegalArgumentException("an eye height is finite and not negative, got " + eyeHeight);
        }
    }
}
