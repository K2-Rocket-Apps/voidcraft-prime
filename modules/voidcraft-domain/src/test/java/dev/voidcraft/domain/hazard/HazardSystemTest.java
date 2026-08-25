package dev.voidcraft.domain.hazard;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.atmosphere.DamageControlTaskKind;
import dev.voidcraft.model.damage.DamageKind;
import dev.voidcraft.model.damage.DamagePlan;
import dev.voidcraft.model.damage.EnergyAccount;
import dev.voidcraft.model.damage.PartitionVerdict;
import dev.voidcraft.model.damage.SplitObservation;
import dev.voidcraft.model.hazard.HazardTuning;
import dev.voidcraft.model.hazard.CombustionConditions;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.ship.ShipLifecycleTransition;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class HazardSystemTest {

    private static final ShipKey SHIP = new ShipKey(71L);
    private static final ShipHandle HANDLE = new ShipHandle(SHIP, new ShipEpoch(2L));

    @Test
    @DisplayName("only a committed blast on an active ship creates a bounded causal fire task")
    void committedBlastCreatesCausalTask() {
        HazardSystem hazards = active(new HazardTuning(4, 2, 0.1));
        hazards.onDamageCommitted(plan(DamageKind.BLAST, List.of(new BlockCell(3, 4, 5))), new TickStamp(3L));

        hazards.solve(SHIP, new TickStamp(4L));

        var view = hazards.last(SHIP).orElseThrow();
        assertEquals(1, view.hazards().size());
        assertEquals(0.8, view.hazards().get(0).severity(), 1.0e-9);
        assertEquals("weapon:impact:7", view.hazards().get(0).causeRef());
        assertEquals(DamageControlTaskKind.SUPPRESS_HAZARD, view.tasks().get(0).kind());
        assertEquals(new BlockCell(3, 4, 5), view.tasks().get(0).cell());
    }

    @Test
    @DisplayName("repeated ignition is capped and inactive ships never retain fire")
    void repeatedIgnitionCapsAndLifecycleFenceClears() {
        HazardSystem hazards = active(new HazardTuning(1, 8, 0.1));
        hazards.onDamageCommitted(plan(DamageKind.RAY, List.of(new BlockCell(1, 1, 1))), new TickStamp(3L));
        hazards.onDamageCommitted(plan(DamageKind.RAY, List.of(new BlockCell(1, 1, 1))), new TickStamp(4L));
        hazards.onDamageCommitted(plan(DamageKind.BLAST, List.of(new BlockCell(2, 2, 2))), new TickStamp(5L));
        hazards.solve(SHIP, new TickStamp(6L));

        var capped = hazards.last(SHIP).orElseThrow();
        assertEquals(1, capped.hazards().size());
        assertTrue(capped.activeBudgetExhausted());
        assertEquals(0.8, capped.hazards().get(0).severity(), 1.0e-9);

        hazards.onLifecycleTransition(new ShipLifecycleTransition(
                HANDLE,
                new ShipHandle(SHIP, new ShipEpoch(3L)),
                ShipLifecycleState.ACTIVE,
                ShipLifecycleState.QUIESCING,
                LifecycleReason.ABSENT_FROM_LOADED_SET,
                new TickStamp(7L)));
        hazards.onDamageCommitted(plan(DamageKind.BLAST, List.of(new BlockCell(9, 9, 9))), new TickStamp(8L));

        assertFalse(hazards.last(SHIP).isPresent());
    }

    @Test
    @DisplayName("vacuum extinguishes faster and only the server suppression hook closes its task")
    void vacuumAndSuppressionCloseTheTask() {
        HazardSystem hazards = active(
                new HazardTuning(4, 2, 0.1, 0.3, 0.12, 20_000.0),
                (ship, cell) -> new CombustionConditions(true, 0.0, 0.0));
        BlockCell cell = new BlockCell(2, 3, 4);
        hazards.onDamageCommitted(plan(DamageKind.BLAST, List.of(cell)), new TickStamp(3L));

        hazards.solve(SHIP, new TickStamp(4L));
        assertEquals(0.6, hazards.last(SHIP).orElseThrow().hazards().get(0).severity(), 1.0e-9);

        assertTrue(hazards.suppress(SHIP, cell));
        assertFalse(hazards.suppress(SHIP, cell));
        hazards.solve(SHIP, new TickStamp(5L));
        assertTrue(hazards.last(SHIP).orElseThrow().tasks().isEmpty());
    }

    @Test
    @DisplayName("configured fuel targets spread in deterministic order under the per-tick cap")
    void configuredFuelSpreadsUnderBudget() {
        BlockCell source = new BlockCell(1, 1, 1);
        BlockCell first = new BlockCell(1, 1, 2);
        BlockCell second = new BlockCell(2, 1, 1);
        HazardSystem hazards = active(
                new HazardTuning(4, 2, 0.1, 0.2, 0.12, 20_000.0, 1, 0.25, 0.6),
                (ship, cell) -> new CombustionConditions(true, 0.21, 101_325.0),
                (ship, cell, limit) -> List.of(second, first));
        hazards.onDamageCommitted(plan(DamageKind.BLAST, List.of(source)), new TickStamp(3L));

        hazards.solve(SHIP, new TickStamp(4L));

        var view = hazards.last(SHIP).orElseThrow();
        assertEquals(2, view.hazards().size());
        assertEquals(first, view.hazards().get(1).cell());
        assertEquals(0.25, view.hazards().get(1).severity(), 1.0e-9);
    }

    private static HazardSystem active(HazardTuning tuning) {
        return active(tuning, (ship, cell) -> new CombustionConditions(true, 1.0, 100_000.0));
    }

    private static HazardSystem active(HazardTuning tuning, HazardEnvironment environment) {
        return active(tuning, environment, (ship, cell, limit) -> List.of());
    }

    private static HazardSystem active(
            HazardTuning tuning, HazardEnvironment environment, HazardSpreadPort spread) {
        HazardSystem hazards = new HazardSystem(tuning, environment, spread);
        hazards.onLifecycleTransition(new ShipLifecycleTransition(
                new ShipHandle(SHIP, ShipEpoch.INITIAL),
                HANDLE,
                ShipLifecycleState.DISCOVERED,
                ShipLifecycleState.ACTIVE,
                LifecycleReason.INDEX_BUILD_PUBLISHED,
                new TickStamp(1L)));
        return hazards;
    }

    private static DamagePlan plan(DamageKind kind, List<BlockCell> cells) {
        return new DamagePlan(
                DamagePlan.SCHEMA_VERSION,
                HANDLE,
                7L,
                7L,
                kind,
                "weapon:impact:7",
                List.of(),
                List.of(),
                List.of(),
                EnergyAccount.afterShield(1, 0, 0),
                new SplitObservation(PartitionVerdict.CONNECTED, 0, 1),
                cells,
                List.of(),
                false);
    }
}
