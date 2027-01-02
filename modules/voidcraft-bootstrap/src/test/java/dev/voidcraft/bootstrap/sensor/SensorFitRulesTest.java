package dev.voidcraft.bootstrap.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.schematic.SensorFitReport.Family;
import dev.voidcraft.client.schematic.SensorFitReport.Kind;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.domain.sensor.WarpScannerTypes;
import dev.voidcraft.domain.survey.SurveyInstrumentTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentOrigin;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentRevision;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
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
                    case WARP -> warpLeastHealthPermille(grade);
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

    @Test
    @DisplayName("a warp scanner's least health is where the server's own rule lets it read, at every health")
    void warpLeastHealthIsTheServersRule() {
        List<String> wrong = new ArrayList<>();
        for (ComponentGrade grade : ComponentGrade.values()) {
            long least = Kind.WARP_SCANNER.leastHealthPermille(grade);
            for (int health = 1; health <= grade.maxHealth(); health++) {
                boolean reads = WarpScannerTypes.blindness(scanner(grade, health), true, false)
                        == WarpScannerTypes.Blindness.NONE;
                // The client's rule in the server's terms: the true health's share of the whole, not rounded.
                boolean client = 1_000L * health >= least * grade.maxHealth();
                if (reads != client) {
                    wrong.add(grade + " at " + health + "/" + grade.maxHealth() + ": server reads " + reads);
                }
            }
        }
        assertTrue(wrong.isEmpty(), String.join("\n", wrong));
    }

    /**
     * @param grade a warp scanner's class
     * @return the least health, in permille of its whole, at which {@link WarpScannerTypes#blindness} lets it read
     */
    private static int warpLeastHealthPermille(ComponentGrade grade) {
        for (int health = 1; health <= grade.maxHealth(); health++) {
            if (WarpScannerTypes.blindness(scanner(grade, health), true, false) == WarpScannerTypes.Blindness.NONE) {
                return (int) Math.ceil(1_000.0 * health / grade.maxHealth());
            }
        }
        throw new AssertionError(grade + " never reads");
    }

    private static ComponentRecord scanner(ComponentGrade grade, int health) {
        return new ComponentRecord(new ComponentKey(1L), new ShipKey(1L), WarpScannerTypes.WARP_SCANNER,
                ComponentOrigin.EXPLICIT, new ComponentPlacement(new BlockCell(0, 0, 0), new ModelVector(0, 1, 0)),
                new ComponentHealth(health, grade.maxHealth()), ComponentOperatingState.OPERATIONAL,
                new ComponentRevision(1L), Optional.empty(), new TickStamp(1L), ComponentCause.EXPLICIT_MUTATION,
                grade);
    }

    private static ComponentTypeId typeOf(Kind kind) {
        String id = kind.typeId();
        int colon = id.indexOf(':');
        return new ComponentTypeId(id.substring(0, colon), id.substring(colon + 1));
    }
}
