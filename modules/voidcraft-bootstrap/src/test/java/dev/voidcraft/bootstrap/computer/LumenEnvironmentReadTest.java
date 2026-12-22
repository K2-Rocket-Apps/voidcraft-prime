package dev.voidcraft.bootstrap.computer;

import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.bridge.BridgeStationBridge;
import dev.voidcraft.application.computer.ComputerTool;
import dev.voidcraft.application.computer.LumenCaller;
import dev.voidcraft.application.computer.ToolReply;
import dev.voidcraft.model.computer.ComputerStatus;
import dev.voidcraft.model.environment.EnvironmentReadout;
import dev.voidcraft.model.environment.RadiationBand;
import dev.voidcraft.model.environment.ShelterKind;
import dev.voidcraft.model.environment.ShelterStatus;
import dev.voidcraft.model.environment.ThermalBand;
import dev.voidcraft.model.json.JsonValue;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.ActorKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class LumenEnvironmentReadTest {

    private static final ShipKey SHIP = new ShipKey(8);

    @Test
    @DisplayName("Lumen reads the environment with the same words the consoles show")
    void environment() {
        BridgeStationBridge.installEnvironmentViews(ship -> Optional.of(new EnvironmentReadout(
                1.0, 99.0, 1_000, 20.0, 12.0, 400L, false, 29.0, 24.0, 0, 0, ThermalBand.WARM,
                RadiationBand.CLEAR, Optional.of(new ShelterStatus("voidcraft:cradle_field",
                        "Cradle Field deflector screen", ShelterKind.FIELD, 1_000, 99.0)))));
        ComputerTool status = new SystemReadTools(ship -> Optional.empty(), ship -> Optional.empty()).all()
                .stream().filter(tool -> tool.descriptor().name().equals("ship_system_status"))
                .findFirst().orElseThrow();
        LumenCaller caller = new LumenCaller(new ActorKey(1), "Ana", Optional.of(SHIP), ComputerStatus.NO_CORE,
                Optional.empty());
        ToolReply reply = status.invoke(caller, JsonValue.object().put("system", "environment").build(),
                new TickStamp(1L));
        String body = reply.toString();
        assertTrue(body.contains("Cradle Field deflector screen"), body);
        assertTrue(body.contains("unshelteredSunlight"), body);
        assertTrue(body.contains("hullCelsius"), body);
        assertTrue(status.descriptor().description().contains("environment"));
    }
}
