package dev.voidcraft.engine.contact;

/** Why a cell is gone. */
public enum LossCause {
    /** Its crush work was used up. */
    CRUSHED,
    /** It was torn off sideways. */
    TORN,
    /** The caller took it away between two steps, for a phaser hole or a player's pickaxe. */
    TAKEN
}
