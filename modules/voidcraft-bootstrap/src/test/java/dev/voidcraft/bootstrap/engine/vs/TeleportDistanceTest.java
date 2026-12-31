package dev.voidcraft.bootstrap.engine.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.bootstrap.engine.ShipMoves;
import org.junit.jupiter.api.Test;

class TeleportDistanceTest {

    @Test
    void theServerAndTheClientTakeTheSameDistanceForATeleport() {
        assertEquals(dev.voidcraft.adapter.vs.client.drag.VsClientDragGuard.TELEPORT_METRES,
                dev.voidcraft.adapter.vs.VsEntityDragging.TELEPORT_METRES);
        assertEquals(ShipMoves.TELEPORT_METRES, dev.voidcraft.adapter.vs.VsEntityDragging.TELEPORT_METRES);
    }
}
