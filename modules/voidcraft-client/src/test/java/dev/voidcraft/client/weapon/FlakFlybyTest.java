package dev.voidcraft.client.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class FlakFlybyTest {

    @Test
    @DisplayName("a shell is heard once, on the tick after its closest pass")
    void aCloseShellIsHeardOnceAtItsClosestPass() {
        FlakFlyby flyby = new FlakFlyby();
        double[] path = {60, 40, 20, 6, 9, 30, 50};
        int heard = 0;
        int at = -1;
        for (int i = 0; i < path.length; i++) {
            if (flyby.observe(7L, path[i])) {
                heard++;
                at = i;
            }
            flyby.endTick();
        }
        assertEquals(1, heard);
        assertEquals(4, at, "heard on the first tick it draws away");
    }

    @Test
    @DisplayName("a distant shell, and one fired away from the listener, are never heard")
    void distantAndOutgoingShellsAreSilent() {
        FlakFlyby flyby = new FlakFlyby();
        for (double d : new double[] {80, 50, 30, 25, 40}) {
            assertFalse(flyby.observe(1L, d));
            flyby.endTick();
        }
        for (double d : new double[] {2, 10, 30, 60}) {
            assertFalse(flyby.observe(2L, d), "an outgoing shell never closes on the listener");
            flyby.endTick();
        }
    }

    @Test
    @DisplayName("shells not seen are forgotten, and the store is bounded")
    void forgottenAndBounded() {
        FlakFlyby flyby = new FlakFlyby();
        for (long id = 0; id < FlakFlyby.MAX_TRACKED + 40; id++) {
            flyby.observe(id, 50);
        }
        assertEquals(FlakFlyby.MAX_TRACKED, flyby.tracked());
        flyby.endTick();
        flyby.endTick();
        assertEquals(0, flyby.tracked());
    }
}
