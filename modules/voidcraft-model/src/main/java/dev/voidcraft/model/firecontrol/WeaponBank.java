package dev.voidcraft.model.firecontrol;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * One weapon bank: every mount of one family pointing out of one face of the hull (Issue #272,
 * ADR-0071). "The port phasers" is {@code (PHASER, PORT)}.
 *
 * <p>There are {@value #COUNT} banks, and each has a fixed index — the family's ordinal times six
 * plus the sector's — which is how a bank rides the wire and a button id, so a bank is never named by
 * anything but its two enums.
 *
 * @param family the kind of weapon
 * @param sector the face it points out of
 */
public record WeaponBank(BankFamily family, BankSector sector) {

    /** How many banks there are: every family on every face. */
    public static final int COUNT = BankFamily.values().length * BankSector.values().length;

    public WeaponBank {
        Objects.requireNonNull(family, "family");
        Objects.requireNonNull(sector, "sector");
    }

    /** @return this bank's fixed index, {@code 0} to {@value #COUNT} exclusive */
    public int index() {
        return family.ordinal() * BankSector.values().length + sector.ordinal();
    }

    /**
     * The bank with one index.
     *
     * @param index a bank index
     * @return that bank
     * @throws IllegalArgumentException when the index names no bank
     */
    public static WeaponBank ofIndex(int index) {
        if (index < 0 || index >= COUNT) {
            throw new IllegalArgumentException("a bank index is 0.." + (COUNT - 1) + ", got " + index);
        }
        int sectors = BankSector.values().length;
        return new WeaponBank(BankFamily.values()[index / sectors], BankSector.values()[index % sectors]);
    }

    /** @return every bank, in index order */
    public static List<WeaponBank> all() {
        List<WeaponBank> all = new ArrayList<>(COUNT);
        for (int index = 0; index < COUNT; index++) {
            all.add(ofIndex(index));
        }
        return List.copyOf(all);
    }
}
