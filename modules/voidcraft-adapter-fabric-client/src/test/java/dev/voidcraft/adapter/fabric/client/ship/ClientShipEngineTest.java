package dev.voidcraft.adapter.fabric.client.ship;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ClientShipEngineTest {

    @Test
    @DisplayName("between two worlds there is no hull anywhere, and asking is no fault")
    void noWorldHasNoShips() {
        assertEquals(List.of(), ClientShips.engine().shipsNear(null, 600, 64, 40_000, 200));
    }
}
