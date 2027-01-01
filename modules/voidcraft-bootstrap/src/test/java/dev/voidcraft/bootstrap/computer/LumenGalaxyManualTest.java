package dev.voidcraft.bootstrap.computer;

import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** ADR-0194: Lumen's manual explains the second galaxy, the lane only Transwarp flies and the map's level above. */
class LumenGalaxyManualTest {

    @Test
    void theNavigationTopicExplainsAndromedaAndItsLane() {
        String text = LumenManual.text("navigation");
        for (String word : new String[] {"Andromeda", "Vael", "Ilith", "Transwarp core", "Known Space"}) {
            assertTrue(text.contains(word), word + " in: " + text);
        }
    }

    @Test
    void theWarpTopicSaysTheDriveRefusesTheLaneAndACoreLostThereIsRepaired() {
        String text = LumenManual.text("warp");
        assertTrue(text.contains("only Transwarp flies"), text);
        assertTrue(text.contains("repaired"), text);
    }
}
