package dev.voidcraft.model.collision;

/**
 * The bounds later collision issues read (Issue #660 scope 5). Each has a hard ceiling in code that a configuration
 * file cannot exceed: a value above its ceiling refuses the whole file rather than being clamped.
 *
 * @param maxJoulesPerEpisode the most joules one episode may be credited, {@code 1..}{@value #JOULES_CEILING}
 * @param maxCellsPerPatch the most cells one contact patch may hold, {@code 1..}{@value #CELLS_CEILING}
 * @param maxPendingEpisodesPerShip the most episodes pending against one ship, {@code 1..}{@value #PER_SHIP_CEILING}
 * @param maxPendingEpisodesServer the most episodes pending on the server, from {@code maxPendingEpisodesPerShip} to
 *     {@value #SERVER_CEILING}
 * @param maxImpactSpeed the speed in m/s above which an impact is refused as unsupported,
 *     greater than 0 and at most {@value #SPEED_CEILING}
 * @param shockPermille the share of a pulse's pending work reserved for structural shock (Issue #679, D3), in
 *     thousandths, {@code 0..}{@value #SHOCK_CEILING}; zero disables shock
 */
public record CollisionCaps(long maxJoulesPerEpisode, int maxCellsPerPatch, int maxPendingEpisodesPerShip,
        int maxPendingEpisodesServer, double maxImpactSpeed, int shockPermille) {

    /** About 220 times the Tempest's kinetic energy at 300 m/s. */
    public static final long JOULES_CEILING = 1_000_000_000_000_000L;
    /** Matches the damage pipeline's partition visit ceiling. */
    public static final int CELLS_CEILING = 4096;
    /** The most episodes pending against one ship. */
    public static final int PER_SHIP_CEILING = 256;
    /** The most episodes pending on the server. */
    public static final int SERVER_CEILING = 4096;
    /**
     * The fastest impact any configuration may accept, m/s: the fastest speed the collision range measured (A6
     * #659). A1 #644 and F3 #688 raise it only with evidence.
     */
    public static final double SPEED_CEILING = 300.0;

    /** The largest share of a pulse shock may take: a quarter. */
    public static final int SHOCK_CEILING = 250;
    /** Issue #679 (D3): the default share, small; zero disables shock. */
    public static final int DEFAULT_SHOCK_PERMILLE = 20;

    /**
     * Placeholders only; no tuning is claimed (Issue #660 non-goals). The impact speed is the ceiling the range
     * measured: at the old 100 m/s a hull flown into the ground faster than that was dropped as out of envelope and
     * took nothing.
     */
    public static final CollisionCaps DEFAULTS = new CollisionCaps(100_000_000_000L, 256, 8, 64, SPEED_CEILING,
            DEFAULT_SHOCK_PERMILLE);

    /** The caps with the default shock share. */
    public CollisionCaps(long maxJoulesPerEpisode, int maxCellsPerPatch, int maxPendingEpisodesPerShip,
            int maxPendingEpisodesServer, double maxImpactSpeed) {
        this(maxJoulesPerEpisode, maxCellsPerPatch, maxPendingEpisodesPerShip, maxPendingEpisodesServer,
                maxImpactSpeed, DEFAULT_SHOCK_PERMILLE);
    }

    public CollisionCaps {
        if (shockPermille < 0 || shockPermille > SHOCK_CEILING) {
            throw new IllegalArgumentException("shock share must be 0.." + SHOCK_CEILING + " permille, got "
                    + shockPermille);
        }
        if (maxJoulesPerEpisode < 1 || maxJoulesPerEpisode > JOULES_CEILING) {
            throw new IllegalArgumentException("max joules per episode must be 1.." + JOULES_CEILING + ", got "
                    + maxJoulesPerEpisode);
        }
        if (maxCellsPerPatch < 1 || maxCellsPerPatch > CELLS_CEILING) {
            throw new IllegalArgumentException("max cells per patch must be 1.." + CELLS_CEILING + ", got "
                    + maxCellsPerPatch);
        }
        if (maxPendingEpisodesPerShip < 1 || maxPendingEpisodesPerShip > PER_SHIP_CEILING) {
            throw new IllegalArgumentException("max pending episodes per ship must be 1.." + PER_SHIP_CEILING
                    + ", got " + maxPendingEpisodesPerShip);
        }
        if (maxPendingEpisodesServer < maxPendingEpisodesPerShip || maxPendingEpisodesServer > SERVER_CEILING) {
            throw new IllegalArgumentException("max pending episodes on the server must be "
                    + maxPendingEpisodesPerShip + ".." + SERVER_CEILING + ", got " + maxPendingEpisodesServer);
        }
        if (!(maxImpactSpeed > 0.0) || maxImpactSpeed > SPEED_CEILING) {
            throw new IllegalArgumentException("max impact speed must be above 0 and at most " + SPEED_CEILING
                    + " m/s, got " + maxImpactSpeed);
        }
    }
}
