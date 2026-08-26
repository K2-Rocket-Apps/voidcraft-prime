package dev.voidcraft.domain.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.model.atmosphere.DamageControlTask;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.bridge.AlertSource;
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

class HazardBridgeAlertTest {

    private static final ShipKey SHIP = new ShipKey(72L);

    @Test
    @DisplayName("a retained fire produces a localized critical bridge alert")
    void fireProducesLocalizedAlert() {
        HazardShipView hazards = new HazardShipView(
                SHIP,
                new TickStamp(8L),
                1L,
                List.of(new HazardState(
                        HazardKind.FIRE, new BlockCell(6, 5, 4), 0.9, "damage:9", new TickStamp(8L))),
                List.<DamageControlTask>of(),
                false);
        BridgeAlertSystem alerts = new BridgeAlertSystem(
                DecompressionBridgeAlertTest.emptyReactors(),
                Optional.empty(),
                Optional.empty(),
                Optional.of(ship -> ship.equals(SHIP) ? Optional.of(hazards) : Optional.empty()));

        var view = alerts.view(SHIP);

        assertEquals(AlertLevel.CRITICAL, view.shipLevel());
        assertEquals(AlertSource.HAZARD, view.alerts().get(0).source());
        assertEquals(new BlockCell(6, 5, 4), view.alerts().get(0).hazardCell().orElseThrow());
        assertEquals("voidcraft:hazard.fire", view.alerts().get(0).causeKey());
    }
}
