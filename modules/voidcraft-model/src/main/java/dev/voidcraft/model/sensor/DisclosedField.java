package dev.voidcraft.model.sensor;

import java.util.Objects;

/**
 * One field an observer has earned, with the value that field carries.
 *
 * <p>A contact holds a list of these rather than a map, because several planned fields are lists —
 * a subsystem inventory, the cells of a weapon mount — and a map would have forced those into one
 * packed value whose size nothing could budget.
 *
 * @param field the datum
 * @param value the value, whose shape must match the precision the observer's tier grants
 */
public record DisclosedField(KnowledgeField field, DisclosedValue value) {

    public DisclosedField {
        Objects.requireNonNull(field, "field");
        Objects.requireNonNull(value, "value");
    }
}
