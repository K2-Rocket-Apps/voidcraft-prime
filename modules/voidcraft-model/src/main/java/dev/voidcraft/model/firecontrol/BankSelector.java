package dev.voidcraft.model.firecontrol;

import java.util.Objects;

/**
 * Which mounts one bank-fire command names (Issue #272, ADR-0071). The server expands it against the
 * firing ship's own weapon bank index; it carries no component key, cell or position, only enums and
 * the console's own slot numbering, so it names nothing a client could not already see on its
 * readiness report.
 */
public sealed interface BankSelector {

    /**
     * Every mount on the ship, energy weapons and tubes alike; with {@link AimMode#DESIGNATION}, the
     * ones bearing fire and the tubes bearing launch: FIRE ALL, everything that can hit the target in
     * one press (ADR-0090).
     */
    record AllBearing() implements BankSelector {
    }

    /**
     * Every mount of one family, on every face: "all phasers", or with the launcher family a
     * torpedo salvo.
     *
     * @param family the family
     */
    record Family(BankFamily family) implements BankSelector {
        public Family {
            Objects.requireNonNull(family, "family");
        }
    }

    /**
     * The mounts of one bank.
     *
     * @param bank the bank
     */
    record Bank(WeaponBank bank) implements BankSelector {
        public Bank {
            Objects.requireNonNull(bank, "bank");
        }
    }

    /**
     * One mount, by the slot the console numbers it with (W12, L3), resolved through the same
     * numbering as the readiness rows.
     *
     * @param mount which numbering
     * @param slot the slot, from 1
     */
    record Mount(FireMount mount, int slot) implements BankSelector {

        /** The highest slot a selector may name: the fire-result channel's own slot ceiling. */
        public static final int MAXIMUM_SLOT = FireResult.MAXIMUM_SLOT;

        public Mount {
            Objects.requireNonNull(mount, "mount");
            if (slot < 1 || slot > MAXIMUM_SLOT) {
                throw new IllegalArgumentException("a mount slot is 1.." + MAXIMUM_SLOT + ", got " + slot);
            }
        }
    }

    /** The shared all-bearing selector. */
    BankSelector ALL_BEARING = new AllBearing();
}
