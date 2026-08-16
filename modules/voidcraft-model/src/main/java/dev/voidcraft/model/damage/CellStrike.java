package dev.voidcraft.model.damage;

/**
 * The exact integer outcome of one energy packet hitting one material cell.
 *
 * <p>Conservation: {@code incoming == leftover + armorSpent + toughnessSpent}.
 *
 * @param incoming energy that reached the cell, at least zero
 * @param armorSpent energy spent defeating armor class
 * @param toughnessSpent energy spent removing integrity
 * @param integrityRemoved hit points removed, between zero and the profile integrity
 * @param leftover energy that continues past this cell
 * @param destroyed whether remaining integrity is zero
 */
public record CellStrike(
        int incoming,
        int armorSpent,
        int toughnessSpent,
        int integrityRemoved,
        int leftover,
        boolean destroyed) {

    public CellStrike {
        if (incoming < 0 || armorSpent < 0 || toughnessSpent < 0 || integrityRemoved < 0
                || leftover < 0) {
            throw new IllegalArgumentException("strike terms must not be negative");
        }
        int consumed = Math.addExact(Math.addExact(armorSpent, toughnessSpent), leftover);
        if (consumed != incoming) {
            throw new IllegalArgumentException(
                    "incoming " + incoming + " != leftover " + leftover
                            + " + armor " + armorSpent + " + toughness " + toughnessSpent);
        }
    }

    /**
     * Energy that did not continue.
     *
     * @return {@code armorSpent + toughnessSpent}
     */
    public int energyConsumed() {
        return incoming - leftover;
    }
}
