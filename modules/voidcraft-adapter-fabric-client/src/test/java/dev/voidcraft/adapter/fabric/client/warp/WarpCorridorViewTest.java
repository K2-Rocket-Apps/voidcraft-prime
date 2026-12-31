package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A camera in the subspace corridor sees the tunnel and nothing of ordinary space: far hulls and distant ground are not
 * drawn there (ADR-0171 D2, ADR-0182). Red if either pass asked the wrong question.
 */
class WarpCorridorViewTest {

    @Test
    void theCorridorOfTheSpaceDimensionIsBlind() {
        assertTrue(WarpCorridorView.blind("voidcraft:space", 5_600_000.5, 5_600_000.5), "her slot");
        assertTrue(WarpCorridorView.blind("voidcraft:space", 5_640_000.5, 5_620_100), "another slot");
    }

    @Test
    void everywhereElseSees() {
        assertFalse(WarpCorridorView.blind("voidcraft:space", 600.5, 40_003.4), "where she spun up");
        // The same coordinates in another dimension are ordinary ground far out.
        assertFalse(WarpCorridorView.blind("minecraft:overworld", 5_600_000.5, 5_600_000.5));
        assertFalse(WarpCorridorView.blind((String) null, 5_600_000.5, 5_600_000.5), "no level");
    }
}
