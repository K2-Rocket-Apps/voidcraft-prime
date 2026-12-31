package dev.voidcraft.model.power;

/**
 * Who last moved a breaker. The ordinals are the Engineering panel's wire values; append only.
 *
 * <p>Kept in memory only: after a restart every breaker reads {@link #AS_BUILT}.
 */
public enum BreakerMover {
    /** Nobody has moved it since the ship was loaded. */
    AS_BUILT,
    /** A crew order: a console, the ship computer or an automation rule. Auto leaves it alone. */
    CREW,
    /** Emergency power's Auto. */
    AUTO,
    /** Opened by an overload trip. */
    TRIPPED
}
