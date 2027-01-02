package dev.voidcraft.bootstrap.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.schematic.SensorFitReport.Family;
import dev.voidcraft.client.schematic.SensorFitReport.Kind;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.sensor.WarpScannerTypes;
import dev.voidcraft.domain.survey.SurveyInstrumentTypes;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentTypeId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The Captain's sensor report runs on the client, which cannot see the server's sensor tables, so it keeps its own
 * copy of which types sense and the least health each works at. This holds that copy to the tables it was taken from.
 */
class SensorFitRulesTest {

    @Test
    @DisplayName("the report's kinds are exactly the sweep arrays, the survey instruments and the warp scanner")
    void kindsAreTheServersTypes() {
        List<ComponentTypeId> sweep = List.of(SensorTypes.SEARCH_ARRAY, SensorTypes.SURVEY_ARRAY,
                SensorTypes.FIRE_CONTROL_ARRAY, SensorTypes.STRUCTURAL_SCANNER, SensorTypes.LONG_RANGE_ARRAY);
        Set<String> expected = new TreeSet<>();
        sweep.forEach(type -> expected.add(type.toString()));
        SurveyInstrumentTypes.TYPES.forEach(type -> expected.add(type.toString()));
        expected.add(WarpScannerTypes.WARP_SCANNER.toString());
        Set<String> kinds = new TreeSet<>();
        for (Kind kind : Kind.values()) {
            kinds.add(kind.typeId());
        }
        assertEquals(expected, kinds);
        for (ComponentTypeId type : sweep) {
            assertEquals(Family.SHIP, Kind.ofType(type.toString()).orElseThrow().family(), type.toString());
            assertTrue(SensorTypes.tuningOf(type).isPresent(), type + " is in the sweep's table");
        }
        for (ComponentTypeId type : SurveyInstrumentTypes.TYPES) {
            assertEquals(Family.SURVEY, Kind.ofType(type.toString()).orElseThrow().family(), type.toString());
        }
        assertEquals(Family.WARP, Kind.ofType(WarpScannerTypes.WARP_SCANNER.toString()).orElseThrow().family());
    }

    @Test
    @DisplayName("each kind's least working health is the server's, in every class")
    void leastHealthIsTheServers() {
        List<String> wrong = new ArrayList<>();
        for (Kind kind : Kind.values()) {
            ComponentTypeId type = typeOf(kind);
            for (ComponentGrade grade : ComponentGrade.values()) {
                int server = switch (kind.family()) {
                    case SHIP -> SensorTypes.tuningOf(type, grade).orElseThrow().minimumHealthPermille();
                    case SURVEY -> SurveyInstrumentTypes.rowOf(type, grade).orElseThrow().tuning()
                            .minimumHealthPermille();
                    // WarpScannerTypes.blindness: damaged below half its maximum health.
                    case WARP -> 500;
                };
                if (kind.leastHealthPermille(grade) != server) {
                    wrong.add(kind + " " + grade + ": " + kind.leastHealthPermille(grade) + " against " + server);
                }
                // The feed rounds health to 10 permille; a least health off that grid would be read wrongly.
                if (server % 10 != 0) {
                    wrong.add(kind + " " + grade + ": " + server + " is not a whole step of the feed");
                }
            }
        }
        assertTrue(wrong.isEmpty(), String.join("\n", wrong));
    }

    private static ComponentTypeId typeOf(Kind kind) {
        String id = kind.typeId();
        int colon = id.indexOf(':');
        return new ComponentTypeId(id.substring(0, colon), id.substring(colon + 1));
    }
}
