package dev.voidcraft.engine.record;

import dev.voidcraft.engine.body.BodyStart;
import java.util.Objects;

/** One body at the start of a recording, with a name people know, such as "endeavour3". */
public record RecordedBody(String name, BodyStart start) {

    public RecordedBody {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(start, "start");
    }
}
