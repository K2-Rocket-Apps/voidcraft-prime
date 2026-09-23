package dev.voidcraft.model.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.model.component.ComponentKey;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The tally every named exclusion reason gets, and its invariants. */
class ActuatorExclusionSummaryTest {

    @Test
    @DisplayName("EMPTY carries no actuator under any reason")
    void emptyIsZero() {
        assertEquals(0, ActuatorExclusionSummary.EMPTY.total());
        assertEquals(new ActuatorExclusionSummary(0, 0, 0, 0, 0, 0), ActuatorExclusionSummary.EMPTY);
    }

    @Test
    @DisplayName("tally counts each reason independently, in a mixed map")
    void tallyCountsEachReasonIndependently() {
        Map<ComponentKey, ActuatorExclusionReason> exclusions = new LinkedHashMap<>();
        exclusions.put(new ComponentKey(1), ActuatorExclusionReason.DESTROYED);
        exclusions.put(new ComponentKey(2), ActuatorExclusionReason.DESTROYED);
        exclusions.put(new ComponentKey(3), ActuatorExclusionReason.INOPERATIVE);
        exclusions.put(new ComponentKey(4), ActuatorExclusionReason.DISABLED);
        exclusions.put(new ComponentKey(5), ActuatorExclusionReason.HEAT_LOCKED);
        exclusions.put(new ComponentKey(6), ActuatorExclusionReason.POWER_STARVED);
        exclusions.put(new ComponentKey(7), ActuatorExclusionReason.POWER_STARVED);
        exclusions.put(new ComponentKey(8), ActuatorExclusionReason.POWER_STARVED);
        exclusions.put(new ComponentKey(9), ActuatorExclusionReason.ALIGNMENT_EXCLUDED);

        ActuatorExclusionSummary summary = ActuatorExclusionSummary.tally(exclusions);

        assertEquals(2, summary.destroyed());
        assertEquals(1, summary.inoperative());
        assertEquals(1, summary.disabled());
        assertEquals(1, summary.heatLocked());
        assertEquals(3, summary.powerStarved());
        assertEquals(1, summary.alignmentExcluded());
        assertEquals(9, summary.total());
    }

    @Test
    @DisplayName("tallying an empty map is EMPTY")
    void tallyOfEmptyMapIsEmpty() {
        assertEquals(ActuatorExclusionSummary.EMPTY, ActuatorExclusionSummary.tally(Map.of()));
    }

    @Test
    @DisplayName("a negative count is refused")
    void negativeCountRefused() {
        assertThrows(IllegalArgumentException.class, () -> new ActuatorExclusionSummary(-1, 0, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new ActuatorExclusionSummary(0, 0, 0, 0, 0, -1));
    }
}
