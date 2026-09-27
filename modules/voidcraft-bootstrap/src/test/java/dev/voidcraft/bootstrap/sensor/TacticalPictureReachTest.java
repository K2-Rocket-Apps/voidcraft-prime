package dev.voidcraft.bootstrap.sensor;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.client.viewscreen.ViewscreenRenderPlan;
import dev.voidcraft.replication.sensor.TacticalPictures;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0065 D2: the server discloses a ship's tactical picture to exactly the players whose client would
 * draw one of its screens. The two numbers live on opposite sides of the wire (the dedicated server has
 * no client classes), so this pins them equal.
 */
class TacticalPictureReachTest {

    @Test
    @DisplayName("the read radius is the distance within which a client renders a viewscreen at all")
    void readRadiusIsTheRenderDistance() {
        assertEquals(ViewscreenRenderPlan.MAX_DISTANCE_METRES, TacticalPictures.DISPLAY_READ_RADIUS_METRES);
    }
}
