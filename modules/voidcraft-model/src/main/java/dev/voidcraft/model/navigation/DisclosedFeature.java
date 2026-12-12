package dev.voidcraft.model.navigation;

import java.util.Objects;

/**
 * What one observer is told of one feature (ADR-0169 D4): either all of it, or that something of its category is
 * there. A suspected feature carries no label, no severity and no blocking flag, so it says nothing the survey did
 * not see.
 *
 * @param category what kind of feature
 * @param state {@link KnowledgeState#KNOWN} or {@link KnowledgeState#UNCERTAIN}; never unknown, which is no
 *     disclosure at all
 * @param label its label when known, empty when suspected
 * @param severity its severity when known, 0 when suspected
 * @param blocking whether it blocks a route; false when suspected
 */
public record DisclosedFeature(FeatureCategory category, KnowledgeState state, String label, int severity,
        boolean blocking) {

    public DisclosedFeature {
        Objects.requireNonNull(category, "category");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(label, "label");
        if (state == KnowledgeState.UNKNOWN) {
            throw new IllegalArgumentException("an unknown feature is not disclosed at all");
        }
        if (state == KnowledgeState.UNCERTAIN && (!label.isEmpty() || severity != 0 || blocking)) {
            throw new IllegalArgumentException("a suspected feature carries no label, severity or blocking flag");
        }
        if (state == KnowledgeState.KNOWN) {
            NavText.requireLabel(label, NavFeature.MAX_LABEL_CHARS, "label");
            if (severity < 1 || severity > NavFeature.MAX_SEVERITY) {
                throw new IllegalArgumentException("a known feature has a severity in [1, 5], got " + severity);
            }
            if (blocking && category != FeatureCategory.OBSTACLE) {
                throw new IllegalArgumentException("only an obstacle may block a route");
            }
        }
    }

    /**
     * @param category the category
     * @param label the label
     * @param severity the severity
     * @param blocking whether it blocks
     * @return a fully known feature
     */
    public static DisclosedFeature known(FeatureCategory category, String label, int severity, boolean blocking) {
        return new DisclosedFeature(category, KnowledgeState.KNOWN, label, severity, blocking);
    }

    /**
     * @param category the category
     * @return a feature of which only the category is suspected
     */
    public static DisclosedFeature suspected(FeatureCategory category) {
        return new DisclosedFeature(category, KnowledgeState.UNCERTAIN, "", 0, false);
    }
}
