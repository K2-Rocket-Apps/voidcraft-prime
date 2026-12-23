package dev.voidcraft.engine.body;

import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * How a body coasts: from where, round what, and for how long. Its place follows from that alone. Bodies that are
 * hooked in each other coast as one, so they turn round the same middle.
 *
 * @param from      where it was and how it moved when it began to coast
 * @param middle    where the middle was then that it turns round: its own centre when it is alone
 * @param speed     how fast that middle flies
 * @param steps     the steps it has coasted since
 * @param untilLook the steps until somebody has to look again whether its way is clear, 0 for now
 */
public record Coast(BodyMotion from, WorldPoint middle, WorldVector speed, long steps, int untilLook) {

    public Coast {
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(middle, "middle");
        Objects.requireNonNull(speed, "speed");
        if (steps < 0 || untilLook < 0) {
            throw new IllegalArgumentException("coasts for " + steps + " steps, looks in " + untilLook);
        }
    }

    /** The same later on. */
    public Coast later(long steps, int untilLook) {
        return new Coast(from, middle, speed, steps, untilLook);
    }
}
