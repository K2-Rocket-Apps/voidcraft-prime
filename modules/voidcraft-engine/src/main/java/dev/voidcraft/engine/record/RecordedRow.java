package dev.voidcraft.engine.record;

import dev.voidcraft.engine.material.Place;
import dev.voidcraft.model.block.BlockTypeId;
import java.util.Objects;

/** The block and place a material number stands for, so that a recording can be read without the table. */
public record RecordedRow(BlockTypeId block, Place place) {

    public RecordedRow {
        Objects.requireNonNull(block, "block");
        Objects.requireNonNull(place, "place");
    }
}
