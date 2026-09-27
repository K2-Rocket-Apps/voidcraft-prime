package dev.voidcraft.contract.systems;

import dev.voidcraft.model.space.BlockCell;
import java.util.Objects;

/**
 * One hull block that has been hit and is still standing.
 *
 * @param cell the ship-local cell
 * @param integrityPermille its remaining integrity against its material's maximum, in
 *     {@link ShipSystemsProjection#DISPLAY_STEP_PERMILLE} steps, above zero and below full
 */
public record SystemsHullDamage(BlockCell cell, int integrityPermille) {

    public SystemsHullDamage {
        Objects.requireNonNull(cell, "cell");
        ShipSystemsProjection.requireRange(
                integrityPermille, 1, ShipSystemsProjection.FULL_PERMILLE - 1, "integrityPermille");
    }
}
