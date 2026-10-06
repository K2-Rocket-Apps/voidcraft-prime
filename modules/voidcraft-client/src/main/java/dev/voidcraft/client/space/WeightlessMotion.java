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
 * them. The only control is contact: touching a block grabs it and stops the drift, and while
 * touching, a push goes the way the push points at {@link #PUSH_SPEED_PER_TICK}. Leaving the
 * surface is drifting again.
 *
 * <p>World metres per tick, like vanilla's entity velocity. The client applies this — player
 * movement is client-simulated, as ADR-0079 D3 records — and the server's part is only to stop
 * vanilla treating a drifting player as falling or flying.
 */
public final class WeightlessMotion {

    /** How fast a push-off leaves: 0.15 m a tick, 3 m/s — a firm shove, not a jump. */
    public static final double PUSH_SPEED_PER_TICK = 0.15;

    private WeightlessMotion() {
    }

    /**
     * @param velocity the velocity after the previous tick's movement
     * @param inContact whether the previous tick's movement touched something
     * @param push the push the player is holding, in world axes, or empty; only its direction counts
     * @return the velocity to move by this tick
     */
    public static WorldVector next(WorldVector velocity, boolean inContact, Optional<WorldVector> push) {
        Objects.requireNonNull(velocity, "velocity");
        Objects.requireNonNull(push, "push");
        if (!inContact) {
            return velocity;
        }
        if (push.isEmpty()) {
            return WorldVector.ZERO;
        }
        double length = push.get().length();
        if (!(length > 0.0)) {
            return WorldVector.ZERO;
        }
        return push.get().scaled(PUSH_SPEED_PER_TICK / length);
    }
}
