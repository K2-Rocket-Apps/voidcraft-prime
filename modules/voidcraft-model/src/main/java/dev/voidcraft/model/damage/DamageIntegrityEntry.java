package dev.voidcraft.model.damage;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/** Persisted remaining integrity for one non-pristine ship-local block. */
public record DamageIntegrityEntry(
        BlockCell cell, BlockTypeId type, int maximum, int remaining) {

    public DamageIntegrityEntry {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(type, "type");
        if (maximum < 1 || maximum > MaterialProfile.MAX_INTEGRITY) {
            throw new IllegalArgumentException("integrity maximum is outside the material range");
        }
        if (remaining < 1 || remaining >= maximum) {
            throw new IllegalArgumentException(
                    "only partial integrity in the range 1..maximum-1 is persisted");
        }
    }
}
