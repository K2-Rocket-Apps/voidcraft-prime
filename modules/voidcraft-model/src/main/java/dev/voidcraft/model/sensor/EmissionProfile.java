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
 */
public record EmissionProfile(
        boolean shieldsRaised,
        int reactorOutputPermille,
        int speedPermille,
        int activeSensorPermille) {

    /** A hull that is doing nothing a sensor can hear. */
    public static final EmissionProfile SILENT = new EmissionProfile(false, 0, 0, 0);

    public EmissionProfile {
        requirePermille(reactorOutputPermille, "reactorOutputPermille");
        requirePermille(speedPermille, "speedPermille");
        requirePermille(activeSensorPermille, "activeSensorPermille");
    }

    private static void requirePermille(int value, String name) {
        if (value < 0 || value > 1000) {
            throw new IllegalArgumentException(name + " must be 0..1000, got " + value);
        }
    }
}
