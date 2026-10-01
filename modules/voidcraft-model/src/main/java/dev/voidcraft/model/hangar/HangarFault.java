package dev.voidcraft.model.hangar;

import java.util.Locale;

/**
 * Why a hangar console refused (ADR-0076). Each is its own message: a player at a bay that will not
 * launch needs to know whether to wait, stop the carrier, open a door or clear the deck.
 */
public enum HangarFault {
    /** Hangars run only with {@code -Dvoidcraft.devCommands=true}. */
    DEV_TOOLS_DISABLED,
    /** The player may not use developer tooling (permission level 4). */
    NOT_PERMITTED,
    /** The block used is not an in-service hangar console of an active ship. */
    NOT_A_CONSOLE,
    /** The player is not standing at the console. */
    OUT_OF_REACH,
    /** No registered bay is near this console. */
    NO_BAY,
    /** The carrier is not an active ship. */
    CARRIER_UNAVAILABLE,
    /** The console does not offer this action for its bay. */
    NOT_OFFERED,
    /** The bay's craft is not docked, so there is nothing to launch. */
    NOT_DOCKED,
    /** The bay's craft is not out, so there is nothing to recover. */
    NOT_OUT,
    /** The bay is busy launching or recovering. */
    BAY_BUSY,
    /** The server already has as many craft out as it allows. */
    SERVER_LIMIT,
    /** The carrier is moving too fast to launch from. */
    CARRIER_MOVING,
    /** The bay's exterior door is not open. */
    DOOR_CLOSED,
    /** Something stands where the craft would be built. */
    SITE_OBSTRUCTED,
    /** The launch site's chunks are not loaded, so nothing there can be checked. */
    SITE_NOT_LOADED,
    /** The craft is not active, or cannot be read. */
    CRAFT_UNAVAILABLE,
    /** The craft is not inside its bay. */
    NOT_IN_BAY,
    /** The craft is moving too fast relative to the carrier. */
    CRAFT_MOVING,
    /** Someone holds the craft's Helm. */
    HELM_HELD,
    /** Someone is aboard the craft or standing where its shell goes. */
    OCCUPIED,
    /** A block stands where the shell would be committed. */
    BAY_OBSTRUCTED;

    /** @return the translation key of this fault's message */
    public String translationKey() {
        return "voidcraft.hangar.refused." + name().toLowerCase(Locale.ROOT);
    }
}
