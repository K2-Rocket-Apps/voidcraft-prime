package dev.voidcraft.model.sensor;

/**
 * How much each activity contributes to a ship's emission.
 *
 * <p>The weights are a server setting rather than constants inside {@link EmissionMath}, so a
 * server that wants stealth to hinge on shields rather than on drives retunes the table instead of
 * editing the arithmetic.
 *
 * @param shieldsRaisedPermille what raised shields contribute on their own, 0 to 1000
 * @param reactorPermille what a reactor at full output contributes, 0 to 1000
 * @param speedPermille what a drive at rated speed contributes, 0 to 1000
 * @param activeSensorPermille what fully illuminating sensors contribute, 0 to 1000
 */
public record EmissionTuning(
        int shieldsRaisedPermille,
        int reactorPermille,
        int speedPermille,
        int activeSensorPermille) {

    /** The balance this issue ships: nothing alone gives a ship away, and everything together does. */
    public static final EmissionTuning DEFAULT = new EmissionTuning(250, 400, 250, 300);

    public EmissionTuning {
        requirePermille(shieldsRaisedPermille, "shieldsRaisedPermille");
        requirePermille(reactorPermille, "reactorPermille");
        requirePermille(speedPermille, "speedPermille");
        requirePermille(activeSensorPermille, "activeSensorPermille");
    }

    private static void requirePermille(int value, String name) {
        if (value < 0 || value > 1000) {
            throw new IllegalArgumentException(name + " must be 0..1000, got " + value);
        }
    }
}
