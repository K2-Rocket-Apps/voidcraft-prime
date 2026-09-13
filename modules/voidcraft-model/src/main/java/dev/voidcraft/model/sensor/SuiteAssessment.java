package dev.voidcraft.model.sensor;

import java.util.Objects;

/**
 * What one ship's whole sensor suite can currently do.
 *
 * <p>The contributing count travels beside the envelope because the two answer different
 * questions: the envelope is what the suite can reach, and the count is how much redundancy is left
 * behind it. A suite reporting only its envelope looks identical whether it is one array from
 * silence or five.
 *
 * @param capability the envelope the suite earns, in the terms Issue #34 declared
 * @param qualityPermille the best return the suite can produce before range and environment, 0..1000
 * @param contributingArrays how many arrays are powered, intact, and cool enough to return anything
 */
public record SuiteAssessment(
        SensorCapability capability,
        int qualityPermille,
        int contributingArrays) {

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
    }
}
