package dev.voidcraft.model.shield;

import dev.voidcraft.model.space.ModelVector;
import java.util.List;

/**
 * One of the six ship-local shield faces.
 *
 * <p>Axes are the ship's {@link dev.voidcraft.model.space.CoordinateSpace#MODEL} axes, which
 * ADR-0006 already fixed as right-handed with {@code +Y} up. This enum names the remaining
 * convention: {@code +Z} is bow/forward, {@code +X} is starboard (right when facing forward),
 * and {@code +Y} is dorsal. The opposite signs are aft, port, and ventral.
 *
 * <p>Ordinals are append-only persistence keys. The listing order matches Issue #20's names;
 * edge/corner ties use {@link #DEFAULT_TIE_ORDER} instead, which prefers the positive axes.
 */
public enum ShieldRegion {

    /** Bow. Outward axis {@code +Z}. */
    FORWARD,

    /** Stern. Outward axis {@code -Z}. */
    AFT,

    /** Left when facing forward. Outward axis {@code -X}. */
    PORT,

    /** Right when facing forward. Outward axis {@code +X}. */
    STARBOARD,

    /** Up. Outward axis {@code +Y}. */
    DORSAL,

    /** Down. Outward axis {@code -Y}. */
    VENTRAL;

    /**
     * Deterministic edge/corner winner: positive axes before negative, {@code Z} then {@code X}
     * then {@code Y}. A forward-starboard edge is therefore {@link #FORWARD}.
     */
    public static final List<ShieldRegion> DEFAULT_TIE_ORDER = List.of(
            FORWARD, STARBOARD, DORSAL, AFT, PORT, VENTRAL);

    /**
     * The unit outward axis of this face in model space.
     *
     * @return a unit vector on ship axes
     */
    public ModelVector outwardAxis() {
        return switch (this) {
            case FORWARD -> new ModelVector(0, 0, 1);
            case AFT -> new ModelVector(0, 0, -1);
            case PORT -> new ModelVector(-1, 0, 0);
            case STARBOARD -> new ModelVector(1, 0, 0);
            case DORSAL -> new ModelVector(0, 1, 0);
            case VENTRAL -> new ModelVector(0, -1, 0);
        };
    }
}
