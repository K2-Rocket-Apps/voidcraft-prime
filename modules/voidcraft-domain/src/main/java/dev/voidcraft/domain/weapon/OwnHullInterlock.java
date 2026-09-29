package dev.voidcraft.domain.weapon;

/**
 * Whether a fire request is traced against the firing ship's own hull before it is queued, and
 * guarded against striking it when it resolves (Issue #272, ADR-0071).
 *
 * <p>ADR-0067 left a single mount free to fire into its own hull and reported the result as
 * {@code HIT OWN HULL}: a beam or spinal mount's single-mount fire keeps exactly that. A phaser array
 * is aimed by the server, across an arc wide enough to sweep its own ship's superstructure, and a
 * bank fire fans one press out to mounts the gunner never looked at, so neither may strike the ship
 * that fired it. A phaser's request is always at least {@link #ENFORCED}, whatever the caller asks.
 */
public enum OwnHullInterlock {

    /** No own-hull check: the single-mount beam and spinal semantics of ADR-0067. */
    OFF,

    /**
     * Traced against the firing ship's own blocks when requested — a line that meets them first is
     * refused as {@code OWN_HULL_IN_LINE} before anything is spent — and guarded again when the shot
     * resolves: an own-hull strike found then submits nothing.
     */
    ENFORCED,

    /**
     * The caller traced this exact aim against the same committed blocks earlier in the same call
     * ({@code WeaponBankPlanner}), so the request is not traced twice; the resolution-time guard of
     * {@link #ENFORCED} still applies.
     */
    VERIFIED;

    /**
     * Whether a shot under this interlock may never strike its own hull.
     *
     * @return true for {@link #ENFORCED} and {@link #VERIFIED}
     */
    public boolean guarded() {
        return this != OFF;
    }
}
