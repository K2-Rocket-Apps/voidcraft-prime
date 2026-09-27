package dev.voidcraft.model.shield;

import dev.voidcraft.model.space.ModelVector;
import java.util.List;

/**
 * One of the six ship-local shield faces.
 *
 * <p>Axes are the ship's {@link dev.voidcraft.model.space.CoordinateSpace#MODEL} axes, which
 * ADR-0006 already fixed as right-handed with {@code +Y} up. This enum names the remaining
 * convention: {@code +Z} is bow/forward and {@code +Y} is dorsal, so a crew member standing aboard
 * facing forward has {@code -X} on their right — starboard — and {@code +X} on their left — port.
 * The opposite signs of the first two are aft and ventral.
 *
 * <p>Until ADR-0062 this enum named {@code +X} starboard, which is the right hand only in a
 * left-handed frame: every console and scenario called the ship's left side starboard. Saved banks
 * written before then are migrated on load ({@code ShieldCodec} version 5), so each face keeps the
 * state it had on the same side of the hull.
 *
 * <p>Ordinals are append-only persistence keys. The listing order matches Issue #20's names;
 * edge/corner ties use {@link #DEFAULT_TIE_ORDER} instead, which prefers the positive axes.
 */
public enum ShieldRegion {

    /** Bow. Outward axis {@code +Z}. */
    FORWARD,

    /** Stern. Outward axis {@code -Z}. */
    AFT,

    /** Left when facing forward. Outward axis {@code +X}. */
    PORT,

    /** Right when facing forward. Outward axis {@code -X}. */
    STARBOARD,

    /** Up. Outward axis {@code +Y}. */
    DORSAL,

    /** Down. Outward axis {@code -Y}. */
    VENTRAL;

    /**
     * Deterministic edge/corner winner: positive axes before negative, {@code Z} then {@code X}
     * then {@code Y}. A forward-port edge is therefore {@link #FORWARD}.
     */
    public static final List<ShieldRegion> DEFAULT_TIE_ORDER = List.of(
            FORWARD, PORT, DORSAL, AFT, STARBOARD, VENTRAL);

    /**
     * The unit outward axis of this face in model space.
     *
     * @return a unit vector on ship axes
     */
    public ModelVector outwardAxis() {
        return switch (this) {
            case FORWARD -> new ModelVector(0, 0, 1);
            case AFT -> new ModelVector(0, 0, -1);
            case PORT -> new ModelVector(1, 0, 0);
            case STARBOARD -> new ModelVector(-1, 0, 0);
            case DORSAL -> new ModelVector(0, 1, 0);
            case VENTRAL -> new ModelVector(0, -1, 0);
        };
    }
}
