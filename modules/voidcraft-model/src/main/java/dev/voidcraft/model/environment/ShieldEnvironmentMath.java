package dev.voidcraft.model.environment;

/**
 * How much of the configured shield block a bank is actually providing.
 *
 * <p>Six raised faces at full served power provide the tuning's thermal and radiation permille.
 * A face counts as raised when the caller says it is energized and not collapsed. Served power is
 * the permille of the environmental watt demand the allocation actually fed. The wiring that
 * reads shield regions and reserves those watts is separate; this is only the fraction.
 */
public final class ShieldEnvironmentMath {

    private ShieldEnvironmentMath() {
    }

    /**
     * The block a bank provides right now.
     *
     * @param raisedFaces energized, uncollapsed faces, 0 to 6
     * @param servedPermille permille of the environmental watt demand that was served, 0 to 1000
     * @param tuning the full-shield permille
     * @return the protection to pass into {@link EnvironmentTick#integrate}
     */
    public static EnvironmentProtection protection(int raisedFaces, int servedPermille, EnvironmentTuning tuning) {
        if (raisedFaces < 0 || raisedFaces > 6) {
            throw new IllegalArgumentException("raisedFaces must be in [0, 6], got " + raisedFaces);
        }
        EnvironmentProtection.requirePermille(servedPermille, "servedPermille");
        int coverage = raisedFaces * servedPermille;
        int thermal = tuning.shieldThermalPermille() * coverage / 6_000;
        int radiation = tuning.shieldRadiationPermille() * coverage / 6_000;
        return new EnvironmentProtection(thermal, radiation);
    }
}
