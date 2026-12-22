package dev.voidcraft.model.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.component.ComponentCause;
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
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ThermalStrikeOrderTest {

    @Test
    @DisplayName("sensors, then computers, then life support, and a dead component is skipped")
    void order() {
        ComponentRecord sensor = record(1, "sensor/search_array", 10);
        ComponentRecord dead = record(2, "sensor/survey_array", 0);
        ComponentRecord thruster = record(3, "thruster/nozzle", 10);
        ComponentRecord life = record(4, "atmosphere/life_support", 10);
        ComponentRecord computer = record(5, "computer/core", 10);
        List<ComponentRecord> chosen = ThermalStrikeOrder.choose(
                List.of(thruster, dead, life, computer, sensor), 2);
        assertEquals(List.of(sensor, computer), chosen);
        assertEquals(0.0f, CrewRadiationHarm.amount(RadiationBand.NOTICE));
        assertEquals(1.0f, CrewRadiationHarm.amount(RadiationBand.STRAIN));
        assertEquals(4.0f, CrewRadiationHarm.amount(RadiationBand.ACUTE));
    }

    private static ComponentRecord record(long key, String path, int health) {
        return new ComponentRecord(
                new ComponentKey(key),
                new ShipKey(9),
                new ComponentTypeId("voidcraft", path),
                ComponentOrigin.EXPLICIT,
                new ComponentPlacement(new BlockCell(0, 0, 0), new ModelVector(0, 0, 1)),
                new ComponentHealth(health, 10),
                health == 0 ? ComponentOperatingState.DESTROYED : ComponentOperatingState.OPERATIONAL,
                new ComponentRevision(1),
                Optional.empty(),
                new TickStamp(0),
                ComponentCause.FIXTURE);
    }
}
