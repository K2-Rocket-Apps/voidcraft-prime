package dev.voidcraft.engine.body;

import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;

/**
 * What a plane across a hull was asked to pass on in this crash and could not: a push and a twist that part the two
 * sides of it. It is what the side of the higher layers would have given the other one, in the axes of the hull.
 *
 * @param axis  0 for x, 1 for y, 2 for z
 * @param plane the plane lies below the layer with this cell number
 * @param push  in newton seconds
 * @param twist in newton metre seconds, about the middle of what the plane holds
 */
public record Overload(int axis, int plane, ModelVector push, ModelVector twist) {

    public Overload {
        Objects.requireNonNull(push, "push");
        Objects.requireNonNull(twist, "twist");
    }
}
