package dev.voidcraft.model.projectile;

/**
 * Which family of preset tuning a magazine round belongs to.
 *
 * <p>Since Issue #153 this enum's <b>ordinal order is also a wire format</b>: {@code
 * ProjectileEventPacket} carries a launch's munition kind as this enum's raw ordinal, the same way
 * it carries an event kind's, so a member may be appended but never reordered or removed. A client
 * that meets an ordinal it does not have drops the identity rather than the round.
 */
public enum MunitionKind {
    TORPEDO,
    MISSILE,
    /**
     * A Nullstar warhead (ADR-0151): fired by a {@code voidcraft:weapon/nullstar_mount} weapon
     * mount rather than chambered from a magazine, so no launcher or magazine tuning exists for it.
     * Appended after {@link #MISSILE}; never inserted earlier.
     */
    NULLSTAR,
    /**
     * A flak shell (Issue #716): fired by a {@code voidcraft:weapon/flak_mount} weapon mount, never
     * chambered from a magazine. Appended after {@link #NULLSTAR}; never inserted earlier.
     */
    FLAK
}
