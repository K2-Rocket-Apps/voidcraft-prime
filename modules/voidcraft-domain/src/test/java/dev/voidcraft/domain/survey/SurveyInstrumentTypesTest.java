package dev.voidcraft.domain.survey;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.survey.SurveyCapability;
import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Plan 8.4 and 8.6 to 8.11: four survey instruments, each in five classes, each class adding a capability. */
class SurveyInstrumentTypesTest {

    private static final List<ComponentGrade> ORDER = List.of(ComponentGrade.LIGHT, ComponentGrade.STANDARD,
            ComponentGrade.CAPITAL, ComponentGrade.SUPERCAPITAL, ComponentGrade.STRATEGIC);

    @Test
    @DisplayName("every row of every instrument is sustainable at its once-a-second pass")
    void everyRowIsSustainable() {
        for (ComponentTypeId type : SurveyInstrumentTypes.TYPES) {
            for (ComponentGrade grade : ORDER) {
                SurveyInstrumentTypes.Row row = SurveyInstrumentTypes.rowOf(type, grade).orElseThrow();
                assertTrue(row.tuning().sustainable(SurveyInstrumentTypes.PASS_TICKS), type + " " + grade);
            }
        }
    }

    @Test
    @DisplayName("each class reveals what the class below does and one thing more, and reaches at least as far")
    void eachClassAddsACapability() {
        for (ComponentTypeId type : SurveyInstrumentTypes.TYPES) {
            Set<SurveyCapability> below = EnumSet.noneOf(SurveyCapability.class);
            long reach = 0;
            for (ComponentGrade grade : ORDER) {
                SurveyInstrumentTypes.Row row = SurveyInstrumentTypes.rowOf(type, grade).orElseThrow();
                assertTrue(row.reveals().containsAll(below), type + " " + grade + " keeps the class below's");
                assertTrue(row.tuning().rangeMetres() >= reach, type + " " + grade + " reaches as far");
                if (grade != ComponentGrade.LIGHT) {
                    assertTrue(row.reveals().size() > below.size() || row.tuning().rangeMetres() > reach,
                            type + " " + grade + " adds something");
                }
                below = row.reveals();
                reach = row.tuning().rangeMetres();
            }
        }
    }

    @Test
    @DisplayName("the space sensor's rows are the plan's table")
    void spaceSensorTable() {
        long[] objects = {5_000, 10_000, 20_000, 50_000, 100_000};
        long[] anomalies = {500, 1_000, 2_000, 5_000, 10_000};
        for (int i = 0; i < ORDER.size(); i++) {
            SurveyInstrumentTypes.Row row =
                    SurveyInstrumentTypes.rowOf(SurveyInstrumentTypes.SPACE_SENSOR, ORDER.get(i)).orElseThrow();
            assertEquals(objects[i], row.tuning().rangeMetres());
            assertEquals(anomalies[i], row.tuning().secondaryRangeMetres());
        }
        assertEquals(EnumSet.of(SurveyCapability.OBJECTS, SurveyCapability.ANOMALIES),
                SurveyInstrumentTypes.rowOf(SurveyInstrumentTypes.SPACE_SENSOR, ComponentGrade.LIGHT).orElseThrow()
                        .reveals());
        assertTrue(SurveyInstrumentTypes.rowOf(SurveyInstrumentTypes.SPACE_SENSOR, ComponentGrade.STRATEGIC)
                .orElseThrow().reveals().contains(SurveyCapability.ANOMALY_EDGE));
        assertFalse(SurveyInstrumentTypes.rowOf(SurveyInstrumentTypes.SPACE_SENSOR, ComponentGrade.SUPERCAPITAL)
                .orElseThrow().reveals().contains(SurveyCapability.ANOMALY_EDGE));
    }

    @Test
    @DisplayName("the standard draws are the plan's, the same at light and capital, four and ten times above")
    void draws() {
        Map<ComponentTypeId, Integer> standard = Map.of(
                SurveyInstrumentTypes.PLANET_SCANNER, 80,
                SurveyInstrumentTypes.DEEP_PLANET_SCANNER, 150,
                SurveyInstrumentTypes.STELLAR_SCANNER, 100,
                SurveyInstrumentTypes.SPACE_SENSOR, 80);
        standard.forEach((type, watts) -> {
            assertEquals(watts, draw(type, ComponentGrade.LIGHT));
            assertEquals(watts, draw(type, ComponentGrade.STANDARD));
            assertEquals(watts, draw(type, ComponentGrade.CAPITAL));
            assertEquals(watts * 4, draw(type, ComponentGrade.SUPERCAPITAL));
            assertEquals(watts * 10, draw(type, ComponentGrade.STRATEGIC));
        });
    }

    @Test
    @DisplayName("the solar system scanner warns of a flare 5, 10, 15, 30 and 60 minutes ahead")
    void flareWarnings() {
        long[] minutes = {5, 10, 15, 30, 60};
        for (int i = 0; i < ORDER.size(); i++) {
            assertEquals(minutes[i] * 60 * 20, SurveyInstrumentTypes.rowOf(SurveyInstrumentTypes.STELLAR_SCANNER,
                    ORDER.get(i)).orElseThrow().flareWarningTicks());
        }
    }

    @Test
    @DisplayName("every class of every instrument is registered and discovered from its own block")
    void registration() {
        ComponentTypeCatalog types = new ComponentTypeCatalog();
        SurveyInstrumentTypes.registerInto(types);
        ComponentDiscoveryCatalog discovery = new ComponentDiscoveryCatalog();
        SurveyInstrumentTypes.registerDiscoveryInto(discovery);
        for (ComponentTypeId type : SurveyInstrumentTypes.TYPES) {
            assertTrue(types.find(type).isPresent(), type.toString());
            for (ComponentGrade grade : ORDER) {
                assertTrue(discovery.find(GradedBlocks.variant(SurveyInstrumentTypes.blockOf(type), grade))
                        .isPresent(), type + " " + grade);
            }
        }
        assertTrue(SurveyInstrumentTypes.rowOf(SensorTypesProbe.SEARCH, ComponentGrade.STANDARD).isEmpty());
    }

    private static int draw(ComponentTypeId type, ComponentGrade grade) {
        return SurveyInstrumentTypes.rowOf(type, grade).orElseThrow().tuning().powerDrawWatts();
    }

    /** A sensor array type is not a survey instrument. */
    private static final class SensorTypesProbe {
        static final ComponentTypeId SEARCH = dev.voidcraft.domain.sensor.SensorTypes.SEARCH_ARRAY;
    }
}
