package dev.voidcraft.model.sensor;

import java.util.Objects;

/**
 * What one ship's whole sensor suite can currently do.
 *
 * <p>The installed count travels beside the contributing one because the difference is what a
 * Science station needs to show: "four arrays, one working" is a damage report, and a suite that
 * reported only its envelope would hide it.
 *
 * @param capability the envelope the suite earns, in the terms Issue #34 declared
 * @param qualityPermille the best return the suite can produce before range and environment, 0..1000
 * @param contributingArrays how many arrays are powered, intact, and cool enough to return anything
 * @param installedArrays how many arrays are installed at all
 */
public record SuiteAssessment(
        SensorCapability capability,
        int qualityPermille,
        int contributingArrays,
        int installedArrays) {

    public SuiteAssessment {
        Objects.requireNonNull(capability, "capability");
        if (qualityPermille < 0 || qualityPermille > 1000) {
            throw new IllegalArgumentException(
                    "quality must be 0..1000 permille, got " + qualityPermille);
        }
        if (contributingArrays < 1) {
            throw new IllegalArgumentException(
                    "a suite with no contributing array is not a suite, got " + contributingArrays);
        }
        if (installedArrays < contributingArrays) {
            throw new IllegalArgumentException(
                    "installed arrays " + installedArrays + " is below contributing " + contributingArrays);
        }
    }
}
