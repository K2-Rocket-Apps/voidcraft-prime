package dev.voidcraft.engine.force;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * What engines and beams do to one body. The force and turning force are held for at most
 * {@link dev.voidcraft.engine.RegionConfig#forceFrameSteps()} steps after the frame came, so that a stalled server does
 * not fly a ship away. The one-time push is applied once, in the first step that sees the frame.
 *
 * @param number  goes up with every new frame of a body; a frame with a number already seen is the same frame
 * @param force   newtons, through the centre of mass
 * @param turning newton metres
 * @param push    newton seconds, once
 * @param twist   newton metre seconds, once
 */
public record ForceFrame(BodyId body, long number, WorldVector force, WorldVector turning, WorldVector push,
        WorldVector twist) {

    public ForceFrame {
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(force, "force");
        Objects.requireNonNull(turning, "turning");
        Objects.requireNonNull(push, "push");
        Objects.requireNonNull(twist, "twist");
    }

    /** A frame with a steady force only. */
    public static ForceFrame of(BodyId body, long number, WorldVector force) {
        return new ForceFrame(body, number, force, WorldVector.ZERO, WorldVector.ZERO, WorldVector.ZERO);
    }
}
