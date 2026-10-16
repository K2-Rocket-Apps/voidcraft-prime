package dev.voidcraft.client.space;

import dev.voidcraft.model.celestial.BodyPresentation;
import java.util.Objects;

/**
 * How far a body has turned at a game tick (ADR-0126 D2).
 *
 * <p>A presentation carries the body's angle at game tick zero and its rate. The client turns it by its own synced
 * game time, never by when a sky happened to arrive: a sky that arrives late, or is not resent for a while, turns
 * nothing late.
 */
public final class BodySpin {

    private BodySpin() {
    }

    /**
     * @param look the body's presentation
     * @param gameTime the client's synced game time, in ticks
     * @param partialTick how far into the next tick this frame is, 0 to 1
     * @return the angle in radians, at least the angle at tick zero and less than a turn past it
     */
    public static double angleAt(BodyPresentation look, long gameTime, float partialTick) {
        Objects.requireNonNull(look, "look");
        if (look.spinRadiansPerTick() <= 0.0) {
            return look.spinAngleRadians();
        }
        // The wire carries the period in whole ticks; the rate is 2π over it, so this recovers it exactly.
        long period = Math.max(1L, Math.round(2.0 * Math.PI / look.spinRadiansPerTick()));
        double into = Math.floorMod(gameTime, period) + Math.max(0.0f, Math.min(1.0f, partialTick));
        return look.spinAngleRadians() + 2.0 * Math.PI * into / period;
    }
}
