package dev.voidcraft.adapter.fabric.client.seat.holo;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.replication.sensor.TacticalPictures;
import org.junit.jupiter.api.Test;

/**
 * The bystander's client draws a chair's rig from the distance the server sends its picture from: a client radius
 * larger than the server's would boot a rig with no picture to paint, a smaller one would hide a picture it was sent.
 */
class CrewRigRadiusTest {

    @Test
    void theClientDrawsAChairFromTheServersReadRadius() {
        assertEquals(TacticalPictures.CHAIR_READ_RADIUS_METRES, CrewRigRenderer.READ_RADIUS_METRES);
    }
}
