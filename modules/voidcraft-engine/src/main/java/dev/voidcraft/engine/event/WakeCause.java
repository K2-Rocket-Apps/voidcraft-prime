package dev.voidcraft.engine.event;

/** Why a body was woken. */
public enum WakeCause {
    /** Another body came near or touched it. */
    CONTACT,
    /** A force frame pushes it. */
    FORCE,
    /** One of its cells or loads changed. */
    CHANGED,
    /** What it lay on is gone. */
    SUPPORT_LOST,
    /** The caller asked for it. */
    ASKED
}
