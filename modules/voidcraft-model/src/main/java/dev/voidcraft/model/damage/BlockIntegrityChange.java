package dev.voidcraft.model.damage;

import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/** One persisted block-integrity change inside an admitted damage plan. */
public record BlockIntegrityChange(
        BlockCell cell,
        BlockTypeId type,
        int maximum,
        int before,
        int after) {

    public BlockIntegrityChange {
        Objects.requireNonNull(cell, "cell");
        Objects.requireNonNull(type, "type");
        if (maximum < 1 || maximum > MaterialProfile.MAX_INTEGRITY) {
            throw new IllegalArgumentException("integrity maximum is outside the material range");
        }
        if (before < 1 || before > maximum || after < 0 || after >= before) {
            throw new IllegalArgumentException(
                    "integrity change must reduce 1..maximum to a smaller non-negative value");
        }
    }

    /** Whether this change consumes the cell completely. */
    public boolean destroyed() {
        return after == 0;
    }
}
