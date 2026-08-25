package dev.voidcraft.domain.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentRegistry;
import dev.voidcraft.domain.component.ComponentTypeCatalog;
import dev.voidcraft.domain.power.PowerAllocationSystem;
import dev.voidcraft.domain.power.PowerNetworkSystem;
import dev.voidcraft.domain.power.PowerTopologyBudgets;
import dev.voidcraft.domain.power.PowerTopologyScheduler;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.power.ReactorThermalSystem;
import dev.voidcraft.domain.power.SpanningForestEngine;
import dev.voidcraft.model.atmosphere.CompartmentId;
import dev.voidcraft.model.atmosphere.ConnectionId;
import dev.voidcraft.model.atmosphere.ConnectionKind;
import dev.voidcraft.model.atmosphere.DecompressionDegradeReason;
import dev.voidcraft.model.atmosphere.DecompressionShipView;
import dev.voidcraft.model.atmosphere.DecompressionSource;
import dev.voidcraft.model.bridge.AlertLevel;
import dev.voidcraft.model.bridge.AlertSource;
import dev.voidcraft.model.power.ReactorTuning;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class DecompressionBridgeAlertTest {

    private static final ShipKey SHIP = new ShipKey(30L);

    @Test
    @DisplayName("a real decompression source becomes a localized critical atmosphere alert")
    void decompressionSourceBecomesAnAlert() {
        ReactorThermalSystem reactors = emptyReactors();
        DecompressionShipView decompression = view(0.8);
        BridgeAlertSystem alerts = new BridgeAlertSystem(
                reactors,
                Optional.empty(),
                Optional.of(ship -> ship.equals(SHIP)
                        ? Optional.of(decompression)
                        : Optional.empty()));

        var view = alerts.view(SHIP);

        assertEquals(AlertLevel.CRITICAL, view.shipLevel());
        assertEquals(1, view.alerts().size());
        assertEquals(AlertSource.ATMOSPHERE, view.alerts().get(0).source());
        assertEquals(new ConnectionId(7L),
                view.alerts().get(0).atmosphereConnection().orElseThrow());
        assertTrue(view.alerts().get(0).causeKey().endsWith(".breach"));
    }

    private static ReactorThermalSystem emptyReactors() {
        ComponentTypeCatalog catalog = new ComponentTypeCatalog();
        PowerTypes.registerInto(catalog);
        ComponentRegistry components = new ComponentRegistry(catalog);
        PowerNetworkSystem topology = new PowerNetworkSystem(
                components,
                new PowerTopologyScheduler(
                        PowerTopologyBudgets.tierS(), SpanningForestEngine::new));
        PowerAllocationSystem allocation = new PowerAllocationSystem(components, topology);
        return new ReactorThermalSystem(
                components, topology, allocation, ReactorTuning.defaults(), Optional.empty());
    }

    static DecompressionShipView view(double severity) {
        DecompressionSource source = new DecompressionSource(
                new ConnectionId(7L),
                ConnectionKind.BREACH,
                new ModelPoint(4.5, 5.5, 6.5),
                new CompartmentId(1L),
                Optional.empty(),
                true,
                1,
                90_000.0,
                severity);
        return new DecompressionShipView(
                SHIP,
                new TickStamp(10L),
                5L,
                9L,
                DecompressionDegradeReason.NONE,
                List.of(source),
                List.of(),
                List.of(),
                List.of(),
                0,
                false,
                false,
                false);
    }
}
