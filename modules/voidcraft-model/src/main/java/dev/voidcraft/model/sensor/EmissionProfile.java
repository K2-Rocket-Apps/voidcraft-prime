package dev.voidcraft.model.sensor;

/**
 * What one ship is currently doing that a sensor can hear.
 *
 * <p>Every term is an activity the simulation already has an authoritative answer for, which is
 * the point: a ship is loud because of decisions its crew made, not because of a loudness stat.
 * That is also what makes running silent a real tactic rather than a toggle.
 *
 * @param shieldsRaised whether any shield region is up
 * @param reactorOutputPermille reactor output as a fraction of its rating, 0 to 1000
 * @param speedPermille speed as a fraction of the drive's rated speed, 0 to 1000
 * @param activeSensorPermille how hard the ship's own sensors are illuminating, 0 to 1000
 * @param polarizedPermille how energised its polarized hull is, 0 to 1000 (ADR-0148)
 * @param recentFirePermille how recently and loudly it fired, 0 to 1000 (ADR-0148)
 */
public record EmissionProfile(
        boolean shieldsRaised,
        int reactorOutputPermille,
        int speedPermille,
        int activeSensorPermille,
        int polarizedPermille,
        int recentFirePermille,
        int warpFieldPermille) {

    /** A hull that is doing nothing a sensor can hear. */
    public static final EmissionProfile SILENT = new EmissionProfile(false, 0, 0, 0);

    public EmissionProfile {
        requirePermille(reactorOutputPermille, "reactorOutputPermille");
        requirePermille(speedPermille, "speedPermille");
        requirePermille(activeSensorPermille, "activeSensorPermille");
        requirePermille(polarizedPermille, "polarizedPermille");
        requirePermille(recentFirePermille, "recentFirePermille");
        requirePermille(warpFieldPermille, "warpFieldPermille");
    }

    /**
     * A profile with no forming warp field (ADR-0186): the six terms every profile had before.
     *
     * @param shieldsRaised whether any shield region is up
     * @param reactorOutputPermille reactor output as a fraction of its rating
     * @param speedPermille speed as a fraction of the drive's rated speed
     * @param activeSensorPermille how hard the ship's own sensors are illuminating
     * @param polarizedPermille how energised her polarized hull is
     * @param recentFirePermille how recently and loudly she fired
     */
    public EmissionProfile(boolean shieldsRaised, int reactorOutputPermille, int speedPermille,
            int activeSensorPermille, int polarizedPermille, int recentFirePermille) {
        this(shieldsRaised, reactorOutputPermille, speedPermille, activeSensorPermille, polarizedPermille,
                recentFirePermille, 0);
    }

    /**
     * A profile with no hull field activity (ADR-0148): the four terms every profile had before.
     *
     * @param shieldsRaised whether any shield region is up
     * @param reactorOutputPermille reactor output as a fraction of its rating
     * @param speedPermille speed as a fraction of the drive's rated speed
     * @param activeSensorPermille how hard the ship's own sensors are illuminating
     */
    public EmissionProfile(boolean shieldsRaised, int reactorOutputPermille, int speedPermille,
            int activeSensorPermille) {
        this(shieldsRaised, reactorOutputPermille, speedPermille, activeSensorPermille, 0, 0, 0);
    }

    private static void requirePermille(int value, String name) {
        if (value < 0 || value > 1000) {
            throw new IllegalArgumentException(name + " must be 0..1000, got " + value);
        }
    }
}
