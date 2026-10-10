package dev.voidcraft.adapter.fabric.space;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.content.SlabBand;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * ADR-0113 D3: whether a dimension holds a band. Which {@code ServerLevel} methods feed it cannot be built in a unit
 * test; {@code scripts/space-taller-live-smoke.sh} proves that wiring on a real server in both directions (a generation
 * 2 world on the 1,024 m dimension realizes, one on the 384 m dimension is refused).
 */
class SpaceRealizationWorldBandTest {

    @Test
    @DisplayName("the 1,024 m dimension (min_y -384, top 640 exclusive) holds both bands, to the metre")
    void theTallDimensionHoldsBoth() {
        assertTrue(SpaceRealizationWorld.holds(SlabBand.G1, -384, 640));
        assertTrue(SpaceRealizationWorld.holds(SlabBand.G2, -384, 640));
        assertFalse(SpaceRealizationWorld.holds(SlabBand.G2, -383, 640), "one metre short at the bottom");
        assertFalse(SpaceRealizationWorld.holds(SlabBand.G2, -384, 639), "one metre short at the top");
    }

    @Test
    @DisplayName("the old 384 m dimension (min_y -64, top 320 exclusive) holds generation 1 only")
    void theOldDimensionHoldsOnlyTheFirst() {
        assertTrue(SpaceRealizationWorld.holds(SlabBand.G1, -64, 320));
        assertFalse(SpaceRealizationWorld.holds(SlabBand.G2, -64, 320));
        assertFalse(SpaceRealizationWorld.holds(SlabBand.G1, -64, 319), "an inclusive top would be a metre short");
    }
}
