package dev.voidcraft.model.projectile;

/**
 * @param energy submitted as the DamageRequest's energy; bounded by MaterialProfile.MAX_ENERGY at
 *     the call site in ProjectileSystem, not here (this type has no dependency on the damage module)
 * @param blastRadiusCells submitted as DamageRequest.blastRadiusCells
 * @param fuseKind how detonation timing is decided
 * @param proximityRadiusMetres world-space trigger radius for a PROXIMITY fuse; unused otherwise
 * @param armDelayTicks ticks after launch before the fuse may trigger at all (prevents a
 *     just-launched torpedo detonating on its own launching ship)
 */
public record WarheadSpec(
        int energy, int blastRadiusCells, FuseKind fuseKind, int proximityRadiusMetres, int armDelayTicks) {

    public WarheadSpec {
        if (energy <= 0) {
            throw new IllegalArgumentException("energy must be positive, got " + energy);
        }
        if (blastRadiusCells < 1) {
            throw new IllegalArgumentException("blastRadiusCells must be positive, got " + blastRadiusCells);
        }
        if (fuseKind == FuseKind.PROXIMITY && proximityRadiusMetres <= 0) {
            throw new IllegalArgumentException("a proximity fuse requires a positive proximityRadiusMetres");
        }
        if (armDelayTicks < 0) {
            throw new IllegalArgumentException("armDelayTicks must not be negative, got " + armDelayTicks);
        }
    }

    /** A torpedo: large warhead, contact fuse, arms slowly (it starts very close to its launching ship). */
    public static WarheadSpec torpedoDefaults() {
        return new WarheadSpec(2000, 4, FuseKind.CONTACT, 0, 20);
    }

    /**
     * A heavy torpedo, what a capital launcher fires (Issue #271): 1.6 times the torpedo's energy
     * over a six-cell blast. Six is inside every ceiling the damage pipeline enforces with its
     * default configuration — {@code DamageConfig.RADIUS_CEILING} (16), the default maximum blast
     * radius (16), and the default 1,024 cells a hit may sample, which a radius-6 ball (925
     * cells) still fits — so under the shipped configuration the heavy warhead is admitted
     * wherever a standard one is. An operator who configures a maximum blast radius below six
     * has the damage pipeline refuse it rather than clamp it, which is the pipeline's existing
     * rule for any over-radius request.
     */
    public static WarheadSpec heavyTorpedoDefaults() {
        return new WarheadSpec(3200, 6, FuseKind.CONTACT, 0, 20);
    }

    /** A missile: smaller warhead, proximity fuse, arms quickly. */
    public static WarheadSpec missileDefaults() {
        return new WarheadSpec(800, 2, FuseKind.PROXIMITY, 4, 5);
    }
}
