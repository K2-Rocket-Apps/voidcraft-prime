package dev.voidcraft.model.navigation;

import java.util.Objects;

/**
 * One charted feature of a destination or a lane, as the server knows it (ADR-0169 D3): a hazard, an obstacle or
 * an anomaly. This is truth; what an observer is told of it is a {@link DisclosedFeature}.
 *
 * @param category what it is
 * @param label a short name, for example {@code ion storm}; printable ASCII, at most {@link #MAX_LABEL_CHARS}
 * @param severity how bad it is, 1 (a nuisance) to {@link #MAX_SEVERITY} (deadly)
 * @param concealment how much of it a survey sees
 * @param blocking whether a route may not pass it once it is known; only an obstacle may block
 */
public record NavFeature(FeatureCategory category, String label, int severity, Concealment concealment,
        boolean blocking) {

    /** The longest label. */
    public static final int MAX_LABEL_CHARS = 48;

    /** The worst severity. */
    public static final int MAX_SEVERITY = 5;

    public NavFeature {
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(concealment, "concealment");
        label = NavText.requireLabel(label, MAX_LABEL_CHARS, "label");
        if (severity < 1 || severity > MAX_SEVERITY) {
            throw new IllegalArgumentException("severity must be in [1, " + MAX_SEVERITY + "], got " + severity);
        }
        if (blocking && category != FeatureCategory.OBSTACLE) {
            throw new IllegalArgumentException("only an obstacle may block a route, not a " + category);
        }
    }

    /**
     * What a knower at {@code level} is told of this feature.
     *
     * @param level how much the knower knows of the place it belongs to
     * @return the disclosure, or nothing at all when the place is not surveyed or the feature is hidden
     */
    public java.util.Optional<DisclosedFeature> disclosedAt(ChartLevel level) {
        if (!level.atLeast(ChartLevel.SURVEYED) || concealment == Concealment.HIDDEN) {
            return java.util.Optional.empty();
        }
        boolean named = concealment == Concealment.NONE
                || (concealment == Concealment.PARTIAL && level.atLeast(ChartLevel.RESOLVED));
        return java.util.Optional.of(named
                ? DisclosedFeature.known(category, label, severity, blocking)
                : DisclosedFeature.suspected(category));
    }
}
