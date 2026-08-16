package dev.voidcraft.model.damage;

import dev.voidcraft.model.block.BlockTypeId;
import java.util.Objects;

/**
 * Data-driven response of one block type to incoming damage energy.
 *
 * <p>Numbers are balance data, not architecture. Integrity is the block's hit points. Toughness
 * is the energy consumed per integrity point removed. Armor class is subtracted from incoming
 * energy before toughness is applied. The remnant is what the cell becomes when integrity
 * reaches zero — usually air.
 *
 * <p>All four numeric fields are integers so a strike has an exact conservation identity rather
 * than a floating-point remainder Issue #24 would have to invent a rounding rule for.
 *
 * @param id the material identity
 * @param integrity hit points of one intact block, at least one
 * @param toughness energy consumed per integrity point, at least one
 * @param armorClass energy subtracted before toughness, at least zero
 * @param remnant the type left when the block is destroyed
 */
public record MaterialProfile(
        MaterialId id, int integrity, int toughness, int armorClass, BlockTypeId remnant) {

    public MaterialProfile {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(remnant, "remnant");
        if (integrity < 1) {
            throw new IllegalArgumentException("material integrity must be at least 1, got " + integrity);
        }
        if (toughness < 1) {
            throw new IllegalArgumentException("material toughness must be at least 1, got " + toughness);
        }
        if (armorClass < 0) {
            throw new IllegalArgumentException("material armor class must not be negative, got " + armorClass);
        }
    }

    /**
     * Energy required to destroy one intact block of this material, including armor.
     *
     * @return {@code armorClass + toughness * integrity}
     */
    public int destroyCost() {
        return Math.addExact(armorClass, Math.multiplyExact(toughness, integrity));
    }
}
