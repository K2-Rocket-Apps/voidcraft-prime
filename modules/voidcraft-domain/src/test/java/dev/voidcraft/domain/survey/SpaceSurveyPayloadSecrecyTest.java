package dev.voidcraft.domain.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.survey.SurveyReading;
import java.lang.reflect.RecordComponent;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Plan 8.3: no loot, no block contents and no interior ever reaches a survey reading, because a reading has nowhere
 * to put one. A new field here is a disclosure decision, so this test names every field there is.
 */
class SpaceSurveyPayloadSecrecyTest {

    @Test
    @DisplayName("a survey reading carries kind, place, size and the class's facts, and nothing else")
    void readingFields() {
        List<String> names = Arrays.stream(SurveyReading.class.getRecordComponents()).map(RecordComponent::getName)
                .toList();
        assertEquals(List.of("object", "contentClass", "state", "position", "uncertaintyMetres", "radiusMetres",
                "realized", "lifeSigns", "anomalyStrengthMilli", "anomalyEdgeExact", "instrument", "instrumentClass"),
                names);
    }
}
