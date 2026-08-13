package dev.voidcraft.domain.component;

import dev.voidcraft.model.component.ComponentRecord;
import java.util.List;
import java.util.Objects;

/** One independently bounded immutable persistence-capture chunk. */
public record ComponentRecordChunk(List<ComponentRecord> records) {

    public ComponentRecordChunk {
        records = List.copyOf(Objects.requireNonNull(records, "records"));
    }
}
