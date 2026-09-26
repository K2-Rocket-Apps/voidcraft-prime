package dev.voidcraft.adapter.fabric.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.application.time.SimulationClock;
import dev.voidcraft.application.time.SimulationTimescale;
import dev.voidcraft.model.time.TickStamp;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0059 D2: what a physical console stamps while the developer timescale has slowed things. */
class BridgeStationBridgeClockTest {

    @AfterEach
    void uninstall() {
        BridgeStationBridge.uninstall();
    }

    @Test
    @DisplayName("with no clock, and at 1.0, a console stamps the server tick exactly as before")
    void identityWithoutAClockAndAtNormal() {
        assertEquals(new TickStamp(1L), BridgeStationBridge.simulationTick(0L));
        assertEquals(new TickStamp(500L), BridgeStationBridge.simulationTick(500L));
        SimulationClock clock = new SimulationClock();
        BridgeStationBridge.installClock(clock);
        for (long serverTick = 1; serverTick <= 100; serverTick++) {
            clock.advance();
            assertEquals(new TickStamp(serverTick), BridgeStationBridge.simulationTick(serverTick));
        }
    }

    @Test
    @DisplayName("slowed, a console's stamp trails the server tick by the ticks skipped; uninstall clears it")
    void slowedStampsTrailAndUninstallClears() {
        SimulationClock clock = new SimulationClock();
        BridgeStationBridge.installClock(clock);
        clock.set(SimulationTimescale.parse("0.25"));
        long serverTick = 1000;
        for (int i = 0; i < 40; i++) {
            serverTick++;
            clock.advance();
        }
        assertEquals(new TickStamp(1000L + 10L), BridgeStationBridge.simulationTick(serverTick));
        BridgeStationBridge.uninstall();
        assertEquals(new TickStamp(serverTick), BridgeStationBridge.simulationTick(serverTick),
                "a stopped server's clock never leaks into the next world's consoles");
    }
}
