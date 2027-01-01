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
 * @param polarizedPermille what a fully energised polarized hull contributes, 0 to 1000 (ADR-0148)
 * @param recentFirePermille what a shot just fired contributes, 0 to 1000 (ADR-0148)
 */
public record EmissionTuning(
        int shieldsRaisedPermille,
        int reactorPermille,
        int speedPermille,
        int activeSensorPermille,
        int polarizedPermille,
        int recentFirePermille,
        int warpFieldPermille) {

    /** The balance this issue ships: nothing alone gives a ship away, and everything together does. */
    public static final EmissionTuning DEFAULT = new EmissionTuning(250, 400, 250, 300, 200, 350, 400);

    public EmissionTuning {
        requirePermille(shieldsRaisedPermille, "shieldsRaisedPermille");
        requirePermille(reactorPermille, "reactorPermille");
        requirePermille(speedPermille, "speedPermille");
        requirePermille(activeSensorPermille, "activeSensorPermille");
        requirePermille(polarizedPermille, "polarizedPermille");
        requirePermille(recentFirePermille, "recentFirePermille");
        requirePermille(warpFieldPermille, "warpFieldPermille");
    }

    /**
     * The six weights every tuning had before ADR-0186; a forming warp field weighs nothing.
     *
     * @param shieldsRaisedPermille what raised shields contribute
     * @param reactorPermille what a reactor at full output contributes
     * @param speedPermille what a drive at rated speed contributes
     * @param activeSensorPermille what fully illuminating sensors contribute
     * @param polarizedPermille what a fully polarized hull contributes
     * @param recentFirePermille what a ship that has just fired contributes
     */
    public EmissionTuning(int shieldsRaisedPermille, int reactorPermille, int speedPermille,
            int activeSensorPermille, int polarizedPermille, int recentFirePermille) {
        this(shieldsRaisedPermille, reactorPermille, speedPermille, activeSensorPermille, polarizedPermille,
                recentFirePermille, 0);
    }

    /**
     * The four weights every tuning had before ADR-0148; a polarized hull and a recent shot weigh nothing.
     *
     * @param shieldsRaisedPermille what raised shields contribute
     * @param reactorPermille what a reactor at full output contributes
     * @param speedPermille what a drive at rated speed contributes
     * @param activeSensorPermille what fully illuminating sensors contribute
     */
    public EmissionTuning(int shieldsRaisedPermille, int reactorPermille, int speedPermille,
            int activeSensorPermille) {
        this(shieldsRaisedPermille, reactorPermille, speedPermille, activeSensorPermille, 0, 0, 0);
    }

    private static void requirePermille(int value, String name) {
        if (value < 0 || value > 1000) {
            throw new IllegalArgumentException(name + " must be 0..1000, got " + value);
        }
    }
}
