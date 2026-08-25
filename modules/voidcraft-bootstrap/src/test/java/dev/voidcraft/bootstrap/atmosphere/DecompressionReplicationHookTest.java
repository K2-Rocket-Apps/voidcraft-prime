package dev.voidcraft.bootstrap.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.atmosphere.DamageControlTask;
import dev.voidcraft.model.atmosphere.DamageControlTaskAccessibility;
import dev.voidcraft.model.atmosphere.DamageControlTaskContext;
import dev.voidcraft.model.atmosphere.DamageControlTaskKind;
import dev.voidcraft.model.hazard.HazardShipView;
import dev.voidcraft.model.hazard.HazardKind;
import dev.voidcraft.model.hazard.HazardState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.contract.component.ObserverRelation;
import dev.voidcraft.replication.atmosphere.DecompressionProjector;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DecompressionReplicationHookTest {

    private static final ShipKey SHIP = new ShipKey(32L);

    @Test
    @DisplayName("hazards replicate to Damage Control without a decompression solve and stay hidden from enemies")
    void hazardOnlyViewIsRoleScoped() {
        var merged = DecompressionReplicationHook.merge(Optional.empty(), Optional.of(hazardView()));
        assertEquals(1, merged.orElseThrow().tasks().size());
        DecompressionProjector projector = new DecompressionProjector();

        var crew = projector.project(ship -> merged, SHIP, ObserverRelation.OWNER, true);
        assertTrue(crew.available());
        assertEquals("SUPPRESS_HAZARD", crew.tasks().get(0).kind());
        assertEquals("weapon:impact:7", crew.tasks().get(0).causeRef());

        var enemy = projector.project(ship -> merged, SHIP, ObserverRelation.UNAUTHORIZED, true);
        assertFalse(enemy.available());
        assertTrue(enemy.tasks().isEmpty());
    }

    @Test
    @DisplayName("clearing the final hazard still advances the composite version and removes its task")
    void hazardRemovalChangesCompositeVersion() {
        var base = new dev.voidcraft.model.atmosphere.DecompressionShipView(
                SHIP,
                new TickStamp(8L),
                3L,
                7L,
                dev.voidcraft.model.atmosphere.DecompressionDegradeReason.NONE,
                List.of(), List.of(), List.of(), List.of(), 0, false, false, false);
        long active = DecompressionReplicationHook.merge(Optional.of(base), Optional.of(hazardView()))
                .orElseThrow().stateVersion();
        var cleared = DecompressionReplicationHook.merge(Optional.of(base), Optional.empty()).orElseThrow();

        assertTrue(active != cleared.stateVersion());
        assertTrue(cleared.tasks().isEmpty());
    }

    private static HazardShipView hazardView() {
        BlockCell cell = new BlockCell(4, 5, 6);
        DamageControlTask task = new DamageControlTask(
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
                        "suppress"));
        return new HazardShipView(
                SHIP,
                new TickStamp(8L),
                9L,
                List.of(new HazardState(HazardKind.FIRE, cell, 0.9, "weapon:impact:7", new TickStamp(8L))),
                List.of(task),
                false);
    }
}
