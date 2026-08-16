package dev.voidcraft.model.damage;

import java.util.Objects;

/**
 * Integer strike of one energy packet against one material cell.
 *
 * <p>If incoming energy is at most the armor class, the cell is undamaged and every unit stops.
 * Otherwise armor is paid in full, remaining energy removes {@code floor(work / toughness)}
 * integrity up to the profile, and any remainder continues only when the cell is destroyed.
 */
public final class PenetrationMath {

    private PenetrationMath() {
    }

    /**
     * Resolve one cell.
     *
     * @param incoming energy that reached the cell, at least zero
     * @param profile the material
     * @return the conserved strike
     */
    public static CellStrike strike(int incoming, MaterialProfile profile) {
        Objects.requireNonNull(profile, "profile");
        if (incoming < 0) {
            throw new IllegalArgumentException("incoming energy must not be negative, got " + incoming);
        }
        if (incoming <= profile.armorClass()) {
            return new CellStrike(incoming, incoming, 0, 0, 0, false);
        }
        int armorSpent = profile.armorClass();
        int work = incoming - armorSpent;
        int maxRemoved = work / profile.toughness();
        int removed = Math.min(profile.integrity(), maxRemoved);
        int toughnessSpent = Math.multiplyExact(removed, profile.toughness());
        boolean destroyed = removed == profile.integrity();
        int leftover = destroyed ? work - toughnessSpent : 0;
        if (!destroyed) {
            toughnessSpent = work;
        }
        return new CellStrike(incoming, armorSpent, toughnessSpent, removed, leftover, destroyed);
    }
}
