package dev.voidcraft.model.projectile;

/**
 * @param energy submitted as the DamageRequest's energy; bounded by MaterialProfile.MAX_ENERGY at
 *     the call site in ProjectileSystem, not here (this type has no dependency on the damage module)
 * @param blastRadiusCells submitted as DamageRequest.blastRadiusCells
 * @param fuseKind how detonation timing is decided
 * @param proximityRadiusMetres world-space trigger radius for a PROXIMITY fuse; unused otherwise
 * @param armDelayTicks ticks after launch before the fuse may trigger at all (prevents a
 *     just-launched torpedo detonating on its own launching ship), unless the round has already flown
 *     {@link #CLEAR_ARM_METRES} ({@link #armed})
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

    /**
     * How far a round flies before its fuse arms, whatever its delay: clear of its own tube and the
     * hull around it. The delay alone was 20 ticks for a torpedo, about 150 m of flight, so every
     * target nearer than that — a corvette laid on the USS Cosco's rim, the sandbox drone off the
     * Endeavour's bow — took nothing but duds. The round's own ship is never tested while it is
     * unarmed, so it leaves its tube cleanly either way.
     */
    public static final long CLEAR_ARM_METRES = 24;

    /**
     * Whether the fuse may trigger: once the delay has run, or once the round has flown
     * {@link #CLEAR_ARM_METRES}, whichever comes first.
     *
     * @param elapsedTicks ticks since the round was launched
     * @param travelledMetres metres it has flown
     * @return true when the fuse is armed
     */
    public boolean armed(long elapsedTicks, long travelledMetres) {
        return elapsedTicks >= armDelayTicks || travelledMetres >= CLEAR_ARM_METRES;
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

    /**
     * A siege torpedo, what a supercapital launcher fires (ADR-0174): 8,000 energy over an eight-cell blast,
     * inside the damage pipeline's radius ceiling (16) and its per-hit energy ceiling.
     *
     * @return the siege torpedo's warhead
     */
    public static WarheadSpec siegeTorpedoDefaults() {
        return new WarheadSpec(8000, 8, FuseKind.CONTACT, 0, 20);
    }

    /**
     * A strategic torpedo, what a strategic launcher fires (ADR-0174): 20,000 energy over a ten-cell blast.
     *
     * @return the strategic torpedo's warhead
     */
    public static WarheadSpec strategicTorpedoDefaults() {
        return new WarheadSpec(20000, 10, FuseKind.CONTACT, 0, 20);
    }

    /** A missile: smaller warhead, proximity fuse, arms quickly. */
    public static WarheadSpec missileDefaults() {
        return new WarheadSpec(800, 2, FuseKind.PROXIMITY, 4, 5);
    }
}
