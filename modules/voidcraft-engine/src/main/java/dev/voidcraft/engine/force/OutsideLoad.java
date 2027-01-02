package dev.voidcraft.engine.force;

import dev.voidcraft.model.space.WorldVector;
import java.util.Objects;

/**
 * What one outside force does to one body in one step.
 *
 * @param push    newtons, through the centre of mass
 * @param turning newton metres
 * @param drag    what pushes back against her speed
 */
public record OutsideLoad(WorldVector push, WorldVector turning, DragTable drag) {

    /** Nothing. */
    public static final OutsideLoad NONE = new OutsideLoad(WorldVector.ZERO, WorldVector.ZERO, DragTable.NONE);

    public OutsideLoad {
        Objects.requireNonNull(push, "push");
        Objects.requireNonNull(turning, "turning");
        Objects.requireNonNull(drag, "drag");
    }
}
