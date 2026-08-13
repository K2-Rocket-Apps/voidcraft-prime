package dev.voidcraft.diagnostics.component;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.fixture.ProbeExtension;
import dev.voidcraft.domain.component.fixture.ProbeTypes;
import dev.voidcraft.model.component.ComponentCause;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentOperatingState;
import dev.voidcraft.model.component.ComponentPlacement;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ComponentInspectorTest {

    @Test
    @DisplayName("inspection is bounded and never returns a raw extension payload")
    void inspectionIsBounded() {
        ComponentRegistry registry = new ComponentRegistry(ProbeTypes.catalog());
        ShipKey ship = new ShipKey(1L);
        for (int i = 0; i < 3; i++) {
            registry.register(
                    ship,
                    ProbeTypes.PROBE,
                    new ComponentPlacement(new BlockCell(i, 0, 0), new ModelVector(1, 0, 0)),
                    new ComponentHealth(10, 10),
                    ComponentOperatingState.OPERATIONAL,
                    Optional.of(new ProbeExtension(i)),
                    ComponentCause.FIXTURE,
                    new TickStamp(0L)).orElseThrow();
        }
        ComponentInspector inspector = new ComponentInspector(registry, 2);
        ComponentInspector.ShipInspection inspection = inspector.inspectShip(ship);
        assertEquals(3, inspection.liveCount());
        assertTrue(inspection.truncated());
        assertEquals(2, inspection.inspections().size());
        assertEquals("probe:reading=0", inspection.inspections().get(0).extensionSummary());
        assertTrue(inspector.inspect(inspection.inspections().get(0).key()).isPresent());
        assertFalse(inspector.inspect(new dev.voidcraft.model.component.ComponentKey(99L)).isPresent());
    }
}
