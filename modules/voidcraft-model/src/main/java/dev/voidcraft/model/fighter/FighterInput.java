package dev.voidcraft.model.fighter;

import dev.voidcraft.model.space.Rotation;
import java.util.Objects;

/**
 * What a pilot asks of a fighter at one moment: a place to point and the controls held.
 *
 * @param aim where the pilot wants the nose, craft to world
 * @param lever the throttle lever, 0 to 1
 * @param push the throttle keys or stick, -1 (slow) to 1 (fast)
 * @param left sideways, 1 to the left
 * @param up up and down, 1 up
 * @param boost boost is held
 * @param brake the brake is held
 * @param drift drift is held: she keeps her course while the nose turns
 * @param assist flight assist is on
 * @param flip a flip is asked for; counted once for each press
 */
public record FighterInput(Rotation aim, double lever, double push, double left, double up, boolean boost,
        boolean brake, boolean drift, boolean assist, boolean flip) {

    public FighterInput {
        Objects.requireNonNull(aim, "aim");
        lever = held(lever, 0);
        push = held(push, -1);
        left = held(left, -1);
        up = held(up, -1);
    }

    /** @return hands off: hold this attitude and come to a stop */
    public static FighterInput stop(Rotation attitude) {
        return new FighterInput(attitude, 0, 0, 0, 0, false, true, false, true, false);
    }

    private static double held(double value, double low) {
        return Double.isFinite(value) ? FighterMath.clamp(value, low, 1) : 0;
    }
}
