package dev.voidcraft.model.navigation;

import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The charted truth about one destination or lane (ADR-0169 D3): its features, its security and the faction that
 * holds it. The server holds it; an observer is told of it only through {@link #disclosedFeatures} and only at
 * {@link ChartLevel#SURVEYED}.
 *
 * @param features its hazards, obstacles and anomalies, at most {@link #MAX_FEATURES}
 * @param security its security, when the charts record one
 * @param faction the power that holds it, when the charts record one; printable ASCII, at most
 *     {@link #MAX_FACTION_CHARS}
 */
public record NavDetails(List<NavFeature> features, Optional<SecurityLevel> security, Optional<String> faction) {

    /** The most features one destination or lane may carry. */
    public static final int MAX_FEATURES = 8;

    /** The longest faction name. */
    public static final int MAX_FACTION_CHARS = 32;

    /** Nothing charted. */
    public static final NavDetails NONE = new NavDetails(List.of(), Optional.empty(), Optional.empty());

    public NavDetails {
        features = List.copyOf(Objects.requireNonNull(features, "features"));
        Objects.requireNonNull(security, "security");
        Objects.requireNonNull(faction, "faction");
        if (features.size() > MAX_FEATURES) {
            throw new IllegalArgumentException("at most " + MAX_FEATURES + " features, got " + features.size());
        }
        faction.ifPresent(name -> NavText.requireLabel(name, MAX_FACTION_CHARS, "faction"));
    }

    /**
     * @param level what the knower knows of the place
     * @return what of the features the knower is told, in charted order
     */
    public List<DisclosedFeature> disclosedFeatures(ChartLevel level) {
        return features.stream().flatMap(feature -> feature.disclosedAt(level).stream()).toList();
    }

    /**
     * @return whether any feature blocks a route once known
     */
    public boolean blocks() {
        return features.stream().anyMatch(NavFeature::blocking);
    }
}
