package dev.voidcraft.model.computer;

/**
 * How the server answered one tool call (ADR-0136 D5). Every value is something a model can explain to a player.
 */
public enum LumenToolStatus {

    /** A read tool answered. */
    OK,

    /** The station pipeline applied the command. */
    APPLIED,

    /** The station pipeline, or the tool's own rule, refused the request; the body names the reason. */
    REFUSED,

    /** The arguments did not satisfy the tool's schema; the body names the field. */
    INVALID_ARGUMENTS,

    /** The caller cannot use this tool from where they are; the body says which station can. */
    UNAVAILABLE,

    /** The ship's computer is not working; the body says why. */
    COMPUTER_OFFLINE,

    /** The caller is not aboard a ship the server can name. */
    NOT_ABOARD,

    /** Too many calls too quickly. */
    RATE_LIMITED,

    /** The command was accepted but no answer came back in time. */
    TIMED_OUT,

    /** No tool by that name is registered. */
    UNKNOWN_TOOL,

    /** The server's operator has switched Lumen off. */
    DISABLED,

    /**
     * The call was meant for a ship's computer the caller is no longer bound to — they changed ships while it was
     * on its way (ADR-0140 D4). Nothing was done, and nothing is done to the ship they are on now.
     */
    WRONG_COMPUTER
}
