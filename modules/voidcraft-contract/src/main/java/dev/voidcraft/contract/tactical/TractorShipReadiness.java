package dev.voidcraft.contract.tactical;

import dev.voidcraft.model.tractor.TractorAutoLevel;
import dev.voidcraft.model.tractor.TractorShipSettings;
import dev.voidcraft.model.tractor.TractorTuning;
import java.util.List;
import java.util.Objects;

/**
 * Tractor v2: the Operations page's ship strip (readiness v6): her automatic level and her auto catch list.
 *
 * @param level her level
 * @param catches her list, in slot order, at most {@link TractorShipSettings#MAXIMUM_CATCHES}
 */
public record TractorShipReadiness(TractorAutoLevel level, List<TractorCatchReadiness> catches) {

    /** A ship nobody set anything on, or a seat that is not shown the strip. */
    public static final TractorShipReadiness NONE = new TractorShipReadiness(TractorTuning.DEFAULT_AUTO_LEVEL,
            List.of());

    public TractorShipReadiness {
        Objects.requireNonNull(level, "level");
        catches = List.copyOf(Objects.requireNonNull(catches, "catches"));
        TacticalReadinessProjection.requireRange(catches.size(), 0, TractorShipSettings.MAXIMUM_CATCHES, "catches");
        for (int index = 0; index < catches.size(); index++) {
            if (catches.get(index).slot() != index + 1) {
                throw new IllegalArgumentException("catches ride in slot order from 1");
            }
        }
    }
}
