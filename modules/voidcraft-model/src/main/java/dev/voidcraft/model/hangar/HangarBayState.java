package dev.voidcraft.model.hangar;

import java.util.Locale;

/**
 * Where one hangar bay is (ADR-0076): its craft is stowed as an inert shell, being launched, out
 * as a ship of its own, or being recovered. Exactly one craft belongs to a bay, so a bay that is
 * not {@link #DOCKED} has nothing to launch.
 */
public enum HangarBayState {
    /** The craft is the inert shell of blocks in the bay. */
    DOCKED,
    /** The shell is being removed and the craft built outside the bay mouth. */
    LAUNCHING,
    /** The craft is a ship of its own. */
    OUT,
    /** The craft is being deleted and its shell committed back into the bay. */
    RECOVERING;

    /** @return the translation key of this state's name */
    public String translationKey() {
        return "voidcraft.hangar.state." + name().toLowerCase(Locale.ROOT);
    }
}
