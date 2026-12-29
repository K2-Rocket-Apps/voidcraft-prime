package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.sensor.ContactRecord;
import dev.voidcraft.domain.sensor.SensorArrayRuntime;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.sensor.Confidence;
import dev.voidcraft.model.sensor.ContactEstimate;
import dev.voidcraft.model.sensor.ContactState;
import dev.voidcraft.model.sensor.ContactToken;
import dev.voidcraft.model.sensor.ObserverId;
import dev.voidcraft.model.sensor.Provenance;
import dev.voidcraft.model.sensor.ScanTier;
import dev.voidcraft.model.sensor.SensorArrayState;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.sensor.SharePolicy;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.station.ControlLease;
import dev.voidcraft.model.station.ControlSharing;
import dev.voidcraft.model.station.SessionKey;
import dev.voidcraft.model.station.StationId;
import dev.voidcraft.model.station.StationRoles;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@code /voidcraftdev inspect sensors <ship>} (ADR-0192): one line per sensor array, saying what it is, which class,
 * which console sets its mode, the mode, its heat against its limit, and the watts it was served of what it asked.
 */
class DevSensorsTest {

    private static final ShipKey SHIP = new ShipKey(5L);

    @Test
    @DisplayName("every array is a line naming its type, class, console, mode, heat and power; none is said plainly")
    void oneLinePerArray() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        SensorTypes.registerInto(catalog);
        ComponentRegistry registry = new ComponentRegistry(catalog);
        SensorArrayRuntime runtime = new SensorArrayRuntime();
        assertEquals(List.of("sensors of " + SHIP + ": none fitted"),
                DevSensors.inspect(registry, runtime, Map.of(), SHIP));

        ComponentRecord search =
                fit(registry, SensorTypes.SEARCH_ARRAY, ComponentGrade.STANDARD, 1, SensorMode.ACTIVE);
        ComponentRecord fireControl =
                fit(registry, SensorTypes.FIRE_CONTROL_ARRAY, ComponentGrade.CAPITAL, 2, SensorMode.FOCUSED);
        runtime.put(SHIP, fireControl.key(), new SensorArrayState(SensorMode.FOCUSED, 37, 2));
        List<String> lines = DevSensors.inspect(registry, runtime,
                Map.of(fireControl.key(), new PowerConsumerShare(90, 90, PowerPriority.NORMAL, PowerShedReason.NONE)),
                SHIP);

        assertEquals(3, lines.size(), String.join("\n", lines));
        assertEquals("sensors of " + SHIP + ": 2 arrays", lines.get(0));
        assertTrue(lines.get(1).contains("voidcraft:sensor/search_array") && lines.get(1).contains("standard")
                && lines.get(1).contains("console=science") && lines.get(1).contains("mode=ACTIVE")
                && lines.get(1).contains("heat=unswept") && lines.get(1).contains("power=unserved"), lines.get(1));
        assertTrue(lines.get(2).contains("voidcraft:sensor/fire_control_array") && lines.get(2).contains("capital")
                && lines.get(2).contains("console=tactical") && lines.get(2).contains("mode=FOCUSED")
                && lines.get(2).contains("heat=37/") && lines.get(2).contains("power=90/90W"), lines.get(2));
        assertTrue(runtime.peek(SHIP, search.key()).isEmpty(), "reading the inspector seeds no runtime state");
    }

    @Test
    void inspectReportsTransientFocusSeparatelyFromTheSavedMode() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        SensorTypes.registerInto(catalog);
        ComponentRegistry registry = new ComponentRegistry(catalog);
        SensorArrayRuntime runtime = new SensorArrayRuntime();
        ComponentRecord dish = fit(registry, SensorTypes.SURVEY_ARRAY, ComponentGrade.STANDARD, 1, SensorMode.PASSIVE);
        ControlLease lease = new ControlLease(1, SHIP, new StationId(1), StationRoles.TACTICAL, new SessionKey(1, 1),
                new ActorKey(1), ControlSharing.EXCLUSIVE, 1, 1000);
        ContactRecord contact = new ContactRecord(new ContactToken(7), new ShipKey(9), ContactState.TRACKED,
                ScanTier.BASIC, ScanTier.BASIC, Confidence.FULL, new TickStamp(1), Provenance.OWN_SENSORS,
                SharePolicy.CREW, new ContactEstimate(new WorldPoint(0, 0, -100), WorldVector.ZERO, 1, 1, 20),
                List.of(), 20, false);
        assertTrue(runtime.surveyLoans().borrow(dish.key(), new ObserverId(1), lease, () -> Optional.of(contact)));
        String line = DevSensors.inspect(registry, runtime, Map.of(), SHIP).get(1);
        assertTrue(line.contains("mode=FOCUSED borrowed=tactical saved=PASSIVE"), line);
        runtime.surveyLoans().revoke(lease);
        assertTrue(DevSensors.inspect(registry, runtime, Map.of(), SHIP).get(1).contains("mode=PASSIVE"));
        assertTrue(runtime.peek(SHIP, dish.key()).isEmpty());
    }

    private static ComponentRecord fit(ComponentRegistry registry, ComponentTypeId type, ComponentGrade grade,
            int z, SensorMode mode) {
        return registry.registerGraded(SHIP, type, grade,
                new ComponentPlacement(new BlockCell(0, 0, z), new ModelVector(0, 0, -1)), grade.freshHealth(),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new SensorExtension(type, mode)), ComponentCause.EXPLICIT_MUTATION, new TickStamp(1L))
                .orElseThrow();
    }
}
