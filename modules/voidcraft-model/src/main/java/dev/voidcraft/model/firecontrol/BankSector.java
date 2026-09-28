package dev.voidcraft.model.firecontrol;

import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;

/**
 * Which face of the hull a weapon mount points out of: half of a weapon bank (Issue #272, ADR-0071).
 *
 * <p>A mount's sector is the dominant ship-local axis of the forward its block was placed with, in
 * the same convention as every other face on the ship (ADR-0062): the bow is {@code +Z}, port
 * {@code +X}, dorsal {@code +Y}. Each sector is exactly one {@link ShieldRegion}'s outward axis, so
 * the bow bank is the battery behind the forward shield face, and a player reading "port bank" and
 * "port shields" is reading the same side of the ship. A forward exactly between two axes goes to the
 * shields' own tie order: positive axes before negative, {@code Z} then {@code X} then {@code Y}.
 *
 * <p>Ordinals ride the readiness and fire-result wire, so constants are appended, never inserted.
 */
public enum BankSector {
    /** Pointing out of the bow, ship-local {@code +Z}. */
    BOW(ShieldRegion.FORWARD),
    /** Pointing out of the stern, ship-local {@code -Z}. */
    AFT(ShieldRegion.AFT),
    /** Pointing out of the left side, facing the bow: ship-local {@code +X} (ADR-0062). */
    PORT(ShieldRegion.PORT),
    /** Pointing out of the right side: ship-local {@code -X}. */
    STARBOARD(ShieldRegion.STARBOARD),
    /** Pointing up, ship-local {@code +Y}. */
    DORSAL(ShieldRegion.DORSAL),
    /** Pointing down, ship-local {@code -Y}. */
    VENTRAL(ShieldRegion.VENTRAL);

    private final ShieldRegion face;

    BankSector(ShieldRegion face) {
        this.face = face;
    }

    /** @return the shield face whose outward axis this sector is */
    public ShieldRegion face() {
        return face;
    }

    /** @return this sector's unit outward axis, ship-local */
    public ModelVector axis() {
        return face.outwardAxis();
    }

    /**
     * The sector a mount placed with this forward belongs to: its dominant axis.
     *
     * @param forward the mount's ship-local forward; not zero
     * @return the sector
     * @throws IllegalArgumentException for a zero or non-finite forward
     */
    public static BankSector of(ModelVector forward) {
        Objects.requireNonNull(forward, "forward");
        double length = forward.length();
        if (!(length > 0.0) || !Double.isFinite(length)) {
            throw new IllegalArgumentException("a mount's forward must be a finite, non-zero vector: " + forward);
        }
        double ax = Math.abs(forward.x());
        double ay = Math.abs(forward.y());
        double az = Math.abs(forward.z());
        // Ties go Z, then X, then Y, as ShieldRegion.DEFAULT_TIE_ORDER breaks them.
        if (az >= ax && az >= ay) {
            return forward.z() >= 0.0 ? BOW : AFT;
        }
        if (ax >= ay) {
            return forward.x() >= 0.0 ? PORT : STARBOARD;
        }
        return forward.y() >= 0.0 ? DORSAL : VENTRAL;
    }
}
