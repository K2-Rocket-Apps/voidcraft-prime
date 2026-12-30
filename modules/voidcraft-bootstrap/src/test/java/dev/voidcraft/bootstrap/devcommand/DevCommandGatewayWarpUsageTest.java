package dev.voidcraft.bootstrap.devcommand;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.application.devcommand.DevCommandGatewayException;
import dev.voidcraft.application.devcommand.WarpShortForm;
import dev.voidcraft.application.time.SimulationClock;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * The owner, 2026-12-29: a warp order the gateway cannot read is answered with the easy form first
 * ({@code /voidcraftdev warp 7 sends seven ships to warp}) and then the ship orders, not "expected: warp status | ...",
 * and a ship that is not a number is that answer too rather than an unexpected error.
 */
class DevCommandGatewayWarpUsageTest {

    @Test
    void anOrderItCannotReadNamesTheEasyFormFirst() {
        DevCommandFixtureHarness harness = new DevCommandFixtureHarness();
        DevCommandGatewayImpl gateway = new DevCommandGatewayImpl(
                harness.context(), DevScenarioControl.NONE, new SimulationClock());
        for (String request : List.of("12", "foo", "foo engage", "stop now", "watch 7 extra", "12 fly", "12 watch")) {
            DevCommandGatewayException refused = assertThrows(DevCommandGatewayException.class,
                    () -> gateway.warp(request), request);
            assertEquals(WarpShortForm.usage("warp"), refused.getMessage(), request);
        }
        // An order it can read still reaches the warp runtime, which this server has not composed.
        assertEquals("warp is not composed", assertThrows(DevCommandGatewayException.class,
                () -> gateway.warp("12 engage")).getMessage());
        assertEquals("warp is not composed", assertThrows(DevCommandGatewayException.class,
                () -> gateway.warp("12 turbulence")).getMessage(), "turbulence is an order it reads");
    }
}
