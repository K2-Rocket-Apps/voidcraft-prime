package dev.voidcraft.model.transporter;

import java.util.EnumSet;
import java.util.Locale;
import java.util.Set;

/**
 * Why a landing marker is not GREEN (ADR-0152 Amendment 7, plan section 7.2), sent as a bit set. Append only: each
 * reason's ordinal is its bit; at most 31.
 */
public enum LandingMarkerReason {
    /** Someone or something stands on the slot. */
    OCCUPIED,
    /** A block fills the slot or the cell above it. */
    OBSTRUCTED,
    /** Nothing solid under the slot. */
    NO_FLOOR,
    /** A shield face the beam would cross holds. */
    SHIELD,
    /** Beyond the installation's reach. */
    OUT_OF_RANGE,
    /** At the edge of its reach. */
    EDGE_OF_RANGE,
    /** No lock on the target. */
    NO_LOCK,
    /** The target is turning faster than a lock holds steady. */
    ROTATING,
    /** The slot's room holds no breathable air. */
    VACUUM,
    /** The target's interior is not disclosed. */
    UNDISCLOSED,
    /** The installation cannot beam now: offline, cooling, busy. */
    UNAVAILABLE,
    /** A transporter inhibitor covers it (ADR-0152 Amendment 9). */
    INHIBITED,
    /** A room the rules mark {@code no_transport}, or a protected spawn (plan section 11.2): never a boarder's. */
    FORBIDDEN;

    /** @return the translation key of its words */
    public String translationKey() {
        return "voidcraft.transporter.marker." + name().toLowerCase(Locale.ROOT);
    }

    /**
     * @param reasons reasons
     * @return their bits
     */
    public static int bits(Set<LandingMarkerReason> reasons) {
        int bits = 0;
        for (LandingMarkerReason reason : reasons) {
            bits |= 1 << reason.ordinal();
        }
        return bits;
    }

    /**
     * @param bits a bit set
     * @return the reasons it names; unknown bits are ignored
     */
    public static Set<LandingMarkerReason> of(int bits) {
        EnumSet<LandingMarkerReason> reasons = EnumSet.noneOf(LandingMarkerReason.class);
        for (LandingMarkerReason reason : values()) {
            if ((bits & (1 << reason.ordinal())) != 0) {
                reasons.add(reason);
            }
        }
        return reasons;
    }
}
