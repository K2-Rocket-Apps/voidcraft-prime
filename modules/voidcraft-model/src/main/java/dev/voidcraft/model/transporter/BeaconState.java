package dev.voidcraft.model.transporter;

import java.util.Locale;

/**
 * How a transport beacon looks and what it offers (plan section 5.9). Append only: the ordinal is on the console
 * view's wire.
 */
public enum BeaconState {
    /** Its cell holds energy and it is intact: a destination and an extraction point. */
    TRANSMITTING,
    /** Transmitting on less than a fifth of its cell. */
    LOW_CELL,
    /** Its cell is empty: offered to nobody, {@code BEACON_OFFLINE}. */
    OFFLINE,
    /** Hit once: it still transmits, its light flickers red. */
    DAMAGED;

    /** @return whether a transport may use it */
    public boolean usable() {
        return this != OFFLINE;
    }

    /** @return the lang key, {@code voidcraft.transporter.beacon.<name>} */
    public String translationKey() {
        return "voidcraft.transporter.beacon." + name().toLowerCase(Locale.ROOT);
    }
}
