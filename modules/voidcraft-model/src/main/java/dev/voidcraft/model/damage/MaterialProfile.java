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
 * <h2>Balance boundaries</h2>
 *
 * <p>Balancing every block is an explicit non-goal, but the range a balance number may occupy is
 * part of this issue's contract, because it is what keeps a resolve bounded and its arithmetic
 * exact. The declared boundaries are:
 *
 * <ul>
 *   <li>integrity 1..{@value #MAX_INTEGRITY} — hit points of one intact block
 *   <li>toughness 1..{@value #MAX_TOUGHNESS} — energy per integrity point
 *   <li>armor class 0..{@value #MAX_ARMOR_CLASS} — energy a hit must beat to do anything
 *   <li>{@link #destroyCost()} at most {@value #MAX_ENERGY}, which is also the largest energy a
 *       single hit may carry, so one cell can always in principle be destroyed by one hit and no
 *       plan-wide sum of per-cell spend can overflow an {@code int}
 * </ul>
 *
 * <p>A profile outside those ranges is refused at construction. That is deliberately a wider
 * range than any playable table would use: the boundary exists to keep the model exact and
 * bounded, not to pick the balance.
 *
 * @param id the material identity
 * @param integrity hit points of one intact block, at least one
 * @param toughness energy consumed per integrity point, at least one
 * @param armorClass energy subtracted before toughness, at least zero
 * @param remnant the type left when the block is destroyed
 * @param secondary what destroying this material proposes as a follow-up hit
 */
public record MaterialProfile(
        MaterialId id,
        int integrity,
        int toughness,
        int armorClass,
        BlockTypeId remnant,
        SecondaryBlast secondary) {

    /** Largest energy a single hit, or a single cell's destroy cost, may carry. */
    public static final int MAX_ENERGY = 1 << 24;

    /** Largest hit-point count one block may declare. */
    public static final int MAX_INTEGRITY = 1024;

    /** Largest energy-per-integrity-point one block may declare. */
    public static final int MAX_TOUGHNESS = 4096;

    /**
     * Largest armor class one block may declare. It is one below {@link #MAX_ENERGY} so that the
     * bound is reachable: the cheapest possible block still costs one point of toughness, so an
     * armour class of {@code MAX_ENERGY} could never satisfy the destroy-cost boundary and the
     * range endpoint would be a number no profile could hold.
     */
    public static final int MAX_ARMOR_CLASS = MAX_ENERGY - 1;

    public MaterialProfile {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(remnant, "remnant");
        Objects.requireNonNull(secondary, "secondary");
        if (integrity < 1 || integrity > MAX_INTEGRITY) {
            throw new IllegalArgumentException(
                    "material integrity must be 1.." + MAX_INTEGRITY + ", got " + integrity);
        }
        if (toughness < 1 || toughness > MAX_TOUGHNESS) {
            throw new IllegalArgumentException(
                    "material toughness must be 1.." + MAX_TOUGHNESS + ", got " + toughness);
        }
        if (armorClass < 0 || armorClass > MAX_ARMOR_CLASS) {
            throw new IllegalArgumentException(
                    "material armor class must be 0.." + MAX_ARMOR_CLASS + ", got " + armorClass);
        }
        long cost = (long) armorClass + (long) toughness * (long) integrity;
        if (cost > MAX_ENERGY) {
            throw new IllegalArgumentException(
                    "material destroy cost " + cost + " exceeds the " + MAX_ENERGY + " energy boundary");
        }
    }

    /**
     * An inert profile: destroying it proposes no follow-up hit.
     *
     * @param id the material identity
     * @param integrity hit points of one intact block
     * @param toughness energy consumed per integrity point
     * @param armorClass energy subtracted before toughness
     * @param remnant the type left when the block is destroyed
     */
    public MaterialProfile(
            MaterialId id, int integrity, int toughness, int armorClass, BlockTypeId remnant) {
        this(id, integrity, toughness, armorClass, remnant, SecondaryBlast.NONE);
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
