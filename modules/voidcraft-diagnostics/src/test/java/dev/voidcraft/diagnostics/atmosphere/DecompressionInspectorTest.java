package dev.voidcraft.diagnostics.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.diagnostics.component.InspectionRefusal;
import dev.voidcraft.domain.atmosphere.DecompressionTuning;
import dev.voidcraft.model.atmosphere.BulkheadOutcome;
import dev.voidcraft.model.atmosphere.BulkheadStatus;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.atmosphere.DamageControlTask;
import dev.voidcraft.model.atmosphere.DamageControlTaskKind;
import dev.voidcraft.model.atmosphere.DecompressionDegradeReason;
import dev.voidcraft.model.atmosphere.DecompressionEntityCategory;
import dev.voidcraft.model.atmosphere.DecompressionEntityEffect;
import dev.voidcraft.model.atmosphere.DecompressionEntityKey;
import dev.voidcraft.model.atmosphere.DecompressionShipView;
import dev.voidcraft.model.atmosphere.DecompressionSource;
import dev.voidcraft.model.atmosphere.DoorControlMode;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DecompressionInspectorTest {

    private static final ShipKey SHIP = new ShipKey(30L);
    private static final String OPERATOR = "operator";

    @Test
    @DisplayName("diagnostics retain pressure cause, flow direction, cap, decision, and entity")
    void describesTheAuthoritativeChain() {
        DecompressionInspector inspector = inspector();
        List<String> lines = inspector.describe(SHIP);

        assertTrue(lines.stream().anyMatch(line -> line.contains("cause=BREACH")
                && line.contains("to=vacuum") && line.contains("force<=")), lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.contains("outcome=OBSTRUCTED")
                && line.contains("power=0/12W")), lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.contains("category=ITEM")
                && line.contains("sources=1")), lines.toString());
        assertTrue(lines.stream().anyMatch(line -> line.contains("BUDGET EXHAUSTED")),
                lines.toString());
    }

    @Test
    @DisplayName("permission and rate gates disclose no hidden ship state")
    void permissionAndRateGate() {
        PermissionedDecompressionInspector gate = new PermissionedDecompressionInspector(
                inspector(), OPERATOR::equals, 2, 1);
        TickStamp tick = new TickStamp(10L);

        assertEquals(
                InspectionRefusal.UNAUTHORIZED,
                gate.inspect("intruder", SHIP, tick).refusal().orElseThrow());
        assertTrue(gate.inspect(OPERATOR, SHIP, tick).value().isPresent());
        assertEquals(
                InspectionRefusal.RATE_LIMITED,
                gate.inspect(OPERATOR, SHIP, tick).refusal().orElseThrow());
        assertEquals(
                InspectionRefusal.STALE_TICK,
                gate.inspect(OPERATOR, SHIP, new TickStamp(1L)).refusal().orElseThrow());
    }

    private static DecompressionInspector inspector() {
        DecompressionShipView view = view();
        return new DecompressionInspector(
                ship -> ship.equals(SHIP) ? Optional.of(view) : Optional.empty(),
                DecompressionTuning.defaults(),
                16);
    }

    private static DecompressionShipView view() {
        ConnectionId connection = new ConnectionId(7L);
        BlockCell cell = new BlockCell(4, 5, 6);
        DecompressionSource source = new DecompressionSource(
                connection,
                ConnectionKind.BREACH,
                cell.centreInModel(),
                new CompartmentId(1L),
                Optional.empty(),
                true,
                2,
                90_000.0,
                1.0);
        BulkheadStatus bulkhead = new BulkheadStatus(
                new ComponentKey(8L),
                cell,
                DoorControlMode.AUTOMATIC,
                true,
                BulkheadOutcome.OBSTRUCTED,
                Optional.of(connection),
                12,
                0);
        DamageControlTask task = new DamageControlTask(
                DamageControlTaskKind.CLEAR_BULKHEAD,
                cell,
                Optional.of(connection),
                Optional.of(new ComponentKey(8L)),
                1.0);
        DecompressionEntityEffect effect = new DecompressionEntityEffect(
                new DecompressionEntityKey(1L, 2L),
                DecompressionEntityCategory.ITEM,
                new ModelVector(0.5, 0.0, 0.0),
                2.0,
                1);
        return new DecompressionShipView(
                SHIP,
                new TickStamp(9L),
                5L,
                6L,
                DecompressionDegradeReason.NONE,
                List.of(source),
                List.of(effect),
                List.of(bulkhead),
                List.of(task),
                64,
                true,
                true,
                false);
    }
}
