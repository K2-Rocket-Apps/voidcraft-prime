package dev.voidcraft.model.weapon;

/**
 * Which weapon family a mount belongs to.
 *
 * <p>Ordinals ride the wire ({@code voidcraft:weapon_fire}, the readiness report), so a new family
 * is appended and never inserted: a client that predates it reads the new ordinal as unknown and
 * drops it, rather than reading a phaser as a spinal mount.
 */
public enum WeaponKind {
    /** Turreted energy weapon; may aim within its tuning's arc tolerance. */
    BEAM,
    /** Fixed-axis weapon; must fire along the mount's placed forward axis exactly. */
    SPINAL,
    /**
     * A wide-arc phaser array (Issue #272, ADR-0071): an emitter strip that sweeps its beam across a
     * wide cone, aimed by the server at the firing seat's own designation. Its arc is its class's
     * (30, 45 or 60 degrees either side of the mount's facing), and every shot it fires is traced
     * against its own hull first: a phaser never fires into the ship carrying it.
     */
    PHASER_ARRAY,
    /**
     * A guided Nullstar warhead launcher: locks a grade's EU budget into a projectile that, on
     * contact, spends that budget through shield, hull polarization, crew, armour and a tick-budgeted
     * radial shockwave (ADR-0151). Appended after {@link #PHASER_ARRAY}; never inserted earlier.
     */
    NULLSTAR,
    /**
     * A graded flak cannon (Issue #716): a turreted cannon that fires an unguided explosive shell
     * which bursts on contact, on proximity to any foreign hull, or at its server-set fuse distance,
     * and spends its energy as one bounded multi-target BLAST ({@link FlakTuning}). Appended after
     * {@link #NULLSTAR}; never inserted earlier.
     */
    FLAK
}
