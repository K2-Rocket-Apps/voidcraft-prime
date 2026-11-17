package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Issue #513: a hull whose look-ahead would take her footprint past the cap keeps the chunks under her and loses only
 * look-ahead, never the whole footprint.
 *
 * <p>Before, a footprint over {@link ShipPhysicsResidency#MAX_WORLD_CHUNKS} was refused whole and every ticket she held
 * was given back, the chunks under her own hull with them. The USS Cosco flying a diagonal at 250 m/s is such a hull:
 * her 523 m length turned 45 degrees spans about 476 m on each axis, and three seconds at 250 m/s adds 530 m to each.
 */
class ShipPhysicsResidencyBudgetTest {

    /** The Cosco's world bound at a 45-degree heading, centred on the origin. */
    private static final double HALF = 476.0 / 2.0;

    @Test
    void theCoscoOnADiagonalAt250WouldHaveBeenDroppedWhole() {
        double along = 250.0 / Math.sqrt(2.0);
        ShipPhysicsResidency.ChunkRect full =
                ShipPhysicsResidency.worldFootprint(-HALF, -HALF, HALF, HALF, along, along);
        assertTrue(full.count() > ShipPhysicsResidency.MAX_WORLD_CHUNKS,
                "the case the issue named: " + full.count() + " chunks");
    }

    @Test
    void overTheCapSheKeepsHerOwnFootprintAndAsMuchLookAheadAsFits() {
        double along = 250.0 / Math.sqrt(2.0);
        ShipPhysicsResidency.Fitted fitted =
                ShipPhysicsResidency.fittedFootprint(-HALF, -HALF, HALF, HALF, along, along);
        ShipPhysicsResidency.ChunkRect under =
                ShipPhysicsResidency.worldFootprint(-HALF, -HALF, HALF, HALF, along, along, 0.0);

        assertTrue(fitted.overBudget());
        assertTrue(fitted.rect().count() <= ShipPhysicsResidency.MAX_WORLD_CHUNKS, "bounded: " + fitted.rect().count());
        assertTrue(fitted.lookaheadSeconds() > 0.0
                && fitted.lookaheadSeconds() < ShipPhysicsResidency.LOOKAHEAD_SECONDS,
                "look-ahead shortened, not dropped: " + fitted.lookaheadSeconds());
        for (int x = under.minX(); x <= under.maxX(); x++) {
            for (int z = under.minZ(); z <= under.maxZ(); z++) {
                assertTrue(fitted.rect().contains(x, z), "every chunk under her is kept: " + x + "," + z);
            }
        }
    }

    @Test
    void withinTheCapNothingChanges() {
        ShipPhysicsResidency.Fitted fitted = ShipPhysicsResidency.fittedFootprint(-140.0, -1400.0, 140.0, -877.0,
                0.0, -25.0);
        assertFalse(fitted.overBudget());
        assertEquals(ShipPhysicsResidency.LOOKAHEAD_SECONDS, fitted.lookaheadSeconds());
        assertEquals(ShipPhysicsResidency.worldFootprint(-140.0, -1400.0, 140.0, -877.0, 0.0, -25.0), fitted.rect());
    }

    @Test
    void aHullWhoseOwnFootprintIsOverTheCapIsStillGivenItWithNoLookAhead() {
        // 1,100 m square: 72 chunks a side with the margin, 5,184 in all.
        ShipPhysicsResidency.Fitted fitted =
                ShipPhysicsResidency.fittedFootprint(-550.0, -550.0, 550.0, 550.0, 100.0, 0.0);
        assertTrue(fitted.overBudget());
        assertEquals(0.0, fitted.lookaheadSeconds());
        assertEquals(ShipPhysicsResidency.worldFootprint(-550.0, -550.0, 550.0, 550.0, 100.0, 0.0, 0.0),
                fitted.rect(), "what she stands on is required, so it is never refused");
    }

    @Test
    void aBrokenBoundFarPastAnyHullIsRefused() {
        ShipPhysicsResidency.Fitted fitted =
                ShipPhysicsResidency.fittedFootprint(-5_000.0, -5_000.0, 5_000.0, 5_000.0, 0.0, 0.0);
        assertTrue(fitted.refused(), "a 10 km bound is no hull: " + fitted.rect().count());
        assertFalse(ShipPhysicsResidency.fittedFootprint(-550.0, -550.0, 550.0, 550.0, 100.0, 0.0).refused());
    }
}
