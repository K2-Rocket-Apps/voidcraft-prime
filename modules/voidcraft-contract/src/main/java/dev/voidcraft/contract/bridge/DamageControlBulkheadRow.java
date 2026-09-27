package dev.voidcraft.contract.bridge;

import dev.voidcraft.model.atmosphere.BulkheadOutcome;
import java.util.Objects;

/**
 * One door the decompression system last decided about, and whether it is open now (ADR-0068).
 *
 * @param cellX ship-local x
 * @param cellY ship-local y
 * @param cellZ ship-local z
 * @param open whether the door is open now
 * @param outcome what was last decided about it: closed automatically, refused for want of power,
 *     obstructed, damaged, held by the pressure interlock, or set by the crew
 */
public record DamageControlBulkheadRow(int cellX, int cellY, int cellZ, boolean open, BulkheadOutcome outcome) {

    public DamageControlBulkheadRow {
        Objects.requireNonNull(outcome, "outcome");
    }
}
