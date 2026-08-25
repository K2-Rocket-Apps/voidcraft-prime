package dev.voidcraft.diagnostics.hazard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.diagnostics.component.InspectionRefusal;
import dev.voidcraft.model.atmosphere.DamageControlTask;
import dev.voidcraft.model.atmosphere.DamageControlTaskAccessibility;
import dev.voidcraft.model.atmosphere.DamageControlTaskContext;
import dev.voidcraft.model.atmosphere.DamageControlTaskKind;
import dev.voidcraft.model.hazard.HazardKind;
import dev.voidcraft.model.hazard.HazardShipView;
import dev.voidcraft.model.hazard.HazardState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class HazardInspectorTest {

    private static final ShipKey SHIP = new ShipKey(32L);

    @Test
    @DisplayName("hazard diagnostics retain causal fire detail and bound output")
    void describesCausalFireAndTask() {
        HazardInspector inspector = inspector(3);

        List<String> lines = inspector.describe(SHIP);

        assertEquals(3, lines.size());
        assertTrue(lines.stream().anyMatch(line -> line.contains("fires=1")
                && line.contains("active-budget-exhausted=true")), lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.contains("cell=cell(4, 5, 6)")
                && line.contains("cause=weapon:impact:7")), lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.contains("task=SUPPRESS_HAZARD")), lines.toString());
    }

    @Test
    @DisplayName("permission and rate limits withhold hazard state")
    void permissionAndRateGate() {
        PermissionedHazardInspector gate = new PermissionedHazardInspector(
                inspector(16), "engineer"::equals, 2, 1);
        TickStamp tick = new TickStamp(10L);

        assertEquals(InspectionRefusal.UNAUTHORIZED,
                gate.inspect("intruder", SHIP, tick).refusal().orElseThrow());
        assertTrue(gate.inspect("engineer", SHIP, tick).value().isPresent());
        assertEquals(InspectionRefusal.RATE_LIMITED,
                gate.inspect("engineer", SHIP, tick).refusal().orElseThrow());
    }

    private static HazardInspector inspector(int lineLimit) {
        BlockCell cell = new BlockCell(4, 5, 6);
        HazardShipView view = new HazardShipView(
                SHIP,
                new TickStamp(9L),
                5L,
                List.of(new HazardState(HazardKind.FIRE, cell, 0.9, "weapon:impact:7", new TickStamp(8L))),
                List.of(new DamageControlTask(
                        DamageControlTaskKind.SUPPRESS_HAZARD,
                        cell,
                        Optional.empty(),
                        Optional.empty(),
                        0.9,
                        new DamageControlTaskContext(
                                "weapon:impact:7",
                                List.of("hazard:fire"),
                                List.of("reachability:verify"),
                                List.of("voidcraft:fire_suppression"),
                                DamageControlTaskAccessibility.UNKNOWN,
                                "suppress"))),
                true);
        return new HazardInspector(ship -> ship.equals(SHIP) ? Optional.of(view) : Optional.empty(), lineLimit);
    }
}
