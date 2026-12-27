package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.sensor.SensorArrayRuntime;
import dev.voidcraft.domain.sensor.SensorTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.component.ComponentTypeId;
import dev.voidcraft.model.power.PowerConsumerShare;
import dev.voidcraft.model.power.PowerPriority;
import dev.voidcraft.model.power.PowerShedReason;
import dev.voidcraft.model.sensor.SensorArrayState;
import dev.voidcraft.model.sensor.SensorExtension;
import dev.voidcraft.model.sensor.SensorMode;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * {@code /voidcraftdev inspect sensors <ship>} (ADR-0183): one line per sensor array, saying what it is, which class,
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

    private static ComponentRecord fit(ComponentRegistry registry, ComponentTypeId type, ComponentGrade grade,
            int z, SensorMode mode) {
        return registry.registerGraded(SHIP, type, grade,
                new ComponentPlacement(new BlockCell(0, 0, z), new ModelVector(0, 0, -1)), grade.freshHealth(),
                ComponentOperatingState.OPERATIONAL,
                Optional.of(new SensorExtension(type, mode)), ComponentCause.EXPLICIT_MUTATION, new TickStamp(1L))
                .orElseThrow();
    }
}
