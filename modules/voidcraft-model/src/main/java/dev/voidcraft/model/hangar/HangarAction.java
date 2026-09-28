package dev.voidcraft.model.hangar;

import java.util.Locale;

/**
 * What a hangar console can be asked to do (ADR-0076). A client names one of these and nothing
 * else: which bay, which craft and where it goes are all decided by the server.
 */
public enum HangarAction {
    /** Build the docked shuttle as a real ship outside the bay mouth. */
    LAUNCH,
    /** {@link #LAUNCH}, then move the player who asked to the shuttle's cockpit. */
    LAUNCH_AND_BOARD,
    /** Take a shuttle that is back inside its bay and stow it as the docked shell again. */
    RECOVER,
    /** Build the docked escape pod as a real ship outside its pod bay. */
    LAUNCH_POD;

    /** @return whether this action puts a craft out of its bay */
    public boolean launches() {
        return this != RECOVER;
    }

    /** @return the translation key of this action's button */
    public String translationKey() {
        return "voidcraft.hangar.action." + name().toLowerCase(Locale.ROOT);
    }
}
