package dev.voidcraft.contract.tactical;

import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorShipSettings;
import dev.voidcraft.model.tractor.TractorTuning;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Tractor v2: the Operations page's ship strip (readiness v6): her automatic level and her auto catch list, and since
 * readiness v7 her groups' rows.
 *
 * @param level her level
 * @param catches her list, in slot order, at most {@link TractorShipSettings#MAXIMUM_CATCHES}
 * @param groups her groups, by number, at most {@link TractorGroupReadiness#MAXIMUM_GROUPS}, each number once
 */
public record TractorShipReadiness(TractorAutoLevel level, List<TractorCatchReadiness> catches,
        List<TractorGroupReadiness> groups) {

    /** A ship nobody set anything on, or a seat that is not shown the strip. */
    public static final TractorShipReadiness NONE = new TractorShipReadiness(TractorTuning.DEFAULT_AUTO_LEVEL,
            List.of(), List.of());

    public TractorShipReadiness {
        Objects.requireNonNull(level, "level");
        catches = List.copyOf(Objects.requireNonNull(catches, "catches"));
        groups = List.copyOf(Objects.requireNonNull(groups, "groups"));
        TacticalReadinessProjection.requireRange(catches.size(), 0, TractorShipSettings.MAXIMUM_CATCHES, "catches");
        for (int index = 0; index < catches.size(); index++) {
            if (catches.get(index).slot() != index + 1) {
                throw new IllegalArgumentException("catches ride in slot order from 1");
            }
        }
        TacticalReadinessProjection.requireRange(groups.size(), 0, TractorGroupReadiness.MAXIMUM_GROUPS, "groups");
        Set<Integer> numbers = new HashSet<>();
        for (TractorGroupReadiness group : groups) {
            if (!numbers.add(group.id())) {
                throw new IllegalArgumentException("group " + group.id() + " is told twice");
            }
        }
    }

    /** Readiness v6's strip: no group rows. */
    public TractorShipReadiness(TractorAutoLevel level, List<TractorCatchReadiness> catches) {
        this(level, catches, List.of());
    }
}
