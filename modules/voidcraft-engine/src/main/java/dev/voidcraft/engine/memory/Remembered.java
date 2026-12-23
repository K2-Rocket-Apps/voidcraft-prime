package dev.voidcraft.engine.memory;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;
import java.util.Optional;

/**
 * One thing the solver remembers from one step to the next.
 *
 * @param what  its name, such as "wear" or "packed ground"
 * @param body  the body it belongs to
 * @param other the other body of the contact it is about; that body may be missing when it is read back
 * @param cell  the cell it is about, if it is about one
 */
public record Remembered(String what, BodyId body, Optional<BodyId> other, Optional<BlockCell> cell,
        MemoryValue value) {

    public Remembered {
        Objects.requireNonNull(what, "what");
        Objects.requireNonNull(body, "body");
        Objects.requireNonNull(other, "other");
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(value, "value");
    }
}
