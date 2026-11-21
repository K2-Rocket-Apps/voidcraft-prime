package dev.voidcraft.domain.navigation;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.navigation.Destination;
import dev.voidcraft.model.navigation.Lane;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/**
 * The navigation charts as declared (ADR-0169 D2): the destinations and lanes a charts file names, before they are
 * checked against each other and against the celestial registry. {@link NavigationCatalog#build} is what checks
 * them.
 *
 * @param destinations every declared destination, in file order
 * @param lanes every declared lane, in file order
 * @param defaultRegion the region a registry system the charts do not name is placed under, when it exists
 * @param surveyRangeMetres how close, in world metres beyond a body's arrival radius, a ship must come to survey it
 * @param refusals what the parser could not read, each naming the element and why; never fatal
 */
public record NavigationCharts(List<Destination> destinations, List<Lane> lanes,
        Optional<CelestialKey> defaultRegion, double surveyRangeMetres, List<String> refusals) {

    /** The survey range when the charts give none. */
    public static final double DEFAULT_SURVEY_RANGE_METRES = 60_000.0;

    /** No charts at all: the catalog then holds only what the registry has, uncharted. */
    public static final NavigationCharts EMPTY = new NavigationCharts(List.of(), List.of(), Optional.empty(),
            DEFAULT_SURVEY_RANGE_METRES, List.of());

    public NavigationCharts {
        destinations = List.copyOf(Objects.requireNonNull(destinations, "destinations"));
        lanes = List.copyOf(Objects.requireNonNull(lanes, "lanes"));
        Objects.requireNonNull(defaultRegion, "defaultRegion");
        refusals = List.copyOf(Objects.requireNonNull(refusals, "refusals"));
        if (!Double.isFinite(surveyRangeMetres) || surveyRangeMetres < 0
                || surveyRangeMetres > Destination.MAX_WORLD_METRES) {
            throw new IllegalArgumentException("survey range must be in [0, " + Destination.MAX_WORLD_METRES
                    + "], got " + surveyRangeMetres);
        }
    }

    /**
     * Charts laid over these: every destination and lane of {@code over} replaces one of the same key here, and
     * the rest are added after. The operator's file is laid over the jar's this way, as space content is
     * (ADR-0109). A survey range or default region the top charts do not change is kept from these.
     *
     * @param over the charts on top
     * @return the merged charts
     */
    public NavigationCharts overlaidWith(NavigationCharts over) {
        Objects.requireNonNull(over, "over");
        java.util.LinkedHashMap<CelestialKey, Destination> merged = new java.util.LinkedHashMap<>();
        destinations.forEach(destination -> merged.put(destination.key(), destination));
        over.destinations.forEach(destination -> merged.put(destination.key(), destination));
        java.util.LinkedHashMap<CelestialKey, Lane> mergedLanes = new java.util.LinkedHashMap<>();
        lanes.forEach(lane -> mergedLanes.put(lane.key(), lane));
        over.lanes.forEach(lane -> mergedLanes.put(lane.key(), lane));
        java.util.List<String> notes = new java.util.ArrayList<>(refusals);
        notes.addAll(over.refusals);
        return new NavigationCharts(List.copyOf(merged.values()), List.copyOf(mergedLanes.values()),
                over.defaultRegion.or(() -> defaultRegion),
                over.surveyRangeMetres != DEFAULT_SURVEY_RANGE_METRES ? over.surveyRangeMetres : surveyRangeMetres,
                notes);
    }
}
