package dev.voidcraft.bootstrap.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.shield.ShieldFeedbackTuning;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldImpactSurface;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.shield.ShieldSurfaceAnchor;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.ModelPoint;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Where a collapse, strain or recovery is shown: the region's last real impact, not its face
 * centre. The screenshots behind this change had a recovery and a strain patch metres from every
 * crater, because every region-level transition was drawn at the face centre.
 */
class ShieldStrikeMemoryTest {

    private static final ShieldFeedbackTuning TUNING = ShieldFeedbackTuning.defaults();

    private static ShieldSurfaceAnchor at(ShieldRegion region, double x, double y, double z) {
        return ShieldImpactSurface.anchor(
                ShieldFieldGeometry.standard(), region, new ModelPoint(x, y, z), TUNING);
    }

    @Test
    @DisplayName("a region's latest impact is what a later transition on it is shown at")
    void theLatestImpactWins() {
        ShieldStrikeMemory memory = new ShieldStrikeMemory(8);
        ShipKey ship = new ShipKey(7L);
        memory.remember(ship, ShieldRegion.PORT, at(ShieldRegion.PORT, -16.0, 2.0, 3.0));
        ShieldSurfaceAnchor latest = at(ShieldRegion.PORT, -16.0, -3.0, -9.0);
        memory.remember(ship, ShieldRegion.PORT, latest);
        assertEquals(latest, memory.lastStruck(ship, ShieldRegion.PORT).orElseThrow());
        assertTrue(memory.lastStruck(ship, ShieldRegion.STARBOARD).isEmpty(),
                "a region never struck has no remembered point, so it falls back to its face centre");
        assertTrue(memory.lastStruck(new ShipKey(8L), ShieldRegion.PORT).isEmpty());
    }

    @Test
    @DisplayName("memory is bounded: the least recently struck ship is forgotten first")
    void memoryIsBounded() {
        ShieldStrikeMemory memory = new ShieldStrikeMemory(3);
        for (long ship = 1; ship <= 3; ship++) {
            memory.remember(new ShipKey(ship), ShieldRegion.FORWARD, at(ShieldRegion.FORWARD, 0, 0, 16));
        }
        // Ship 1 struck again, so ship 2 is now the least recently struck.
        memory.remember(new ShipKey(1L), ShieldRegion.AFT, at(ShieldRegion.AFT, 0, 0, -16));
        memory.remember(new ShipKey(4L), ShieldRegion.FORWARD, at(ShieldRegion.FORWARD, 0, 0, 16));
        assertEquals(3, memory.ships());
        assertTrue(memory.lastStruck(new ShipKey(2L), ShieldRegion.FORWARD).isEmpty());
        assertTrue(memory.lastStruck(new ShipKey(1L), ShieldRegion.FORWARD).isPresent());
        assertTrue(memory.lastStruck(new ShipKey(4L), ShieldRegion.FORWARD).isPresent());
    }
}
