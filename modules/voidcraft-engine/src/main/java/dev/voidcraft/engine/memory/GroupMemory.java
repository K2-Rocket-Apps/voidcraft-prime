package dev.voidcraft.engine.memory;

import dev.voidcraft.engine.body.BodyId;
import java.util.List;
import java.util.Objects;

/**
 * Everything the solver remembers of one contact group, so that a crash can be saved in its middle and go on later, in
 * another place if need be. Whoever makes the solver remember one more thing adds it here and to the test of it.
 *
 * @param table the name and version of the table the bodies were built with
 */
public record GroupMemory(List<BodyId> bodies, String table, List<Remembered> values) {

    public GroupMemory {
        bodies = List.copyOf(bodies);
        Objects.requireNonNull(table, "table");
        values = List.copyOf(values);
    }
}
