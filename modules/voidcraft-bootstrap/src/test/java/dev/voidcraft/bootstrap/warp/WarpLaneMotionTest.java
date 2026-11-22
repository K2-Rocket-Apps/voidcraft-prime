package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import dev.voidcraft.model.planet.PlanetFrames.Motion;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Owner playtest, 2026-11-22: after an emergency drop-out (40 m/s) and after an arrival (120 m/s) the player was put
 * aboard and the hull flew on without them. A hull carrying anyone is put at her lane point at rest.
 */
class WarpLaneMotionTest {

    private static final Motion LANE = new Motion(new ShipFrame(new DimensionKey("voidcraft", "space"),
            new ModelPoint(-28_669_951.5, 130.0, 12_290_057.5), new WorldPoint(4_915_147.2, 128.5, -4_915_147.2),
            Rotation.IDENTITY, 1.0), new WorldVector(84.85, 0, -84.85), WorldVector.ZERO);

    @Test
    void aCrewedHullDropsOutAtRestWhereTheLaneSaid() {
        Motion placed = WarpRuntime.laneMotion(LANE, List.of("WarpWitness"));
        assertEquals(LANE.frame(), placed.frame(), "same pose");
        assertEquals(WorldVector.ZERO, placed.linearVelocity(), "at rest, so the crew placed aboard stay aboard");
        assertEquals(WorldVector.ZERO, placed.angularVelocity());
    }

    @Test
    void anEmptyHullKeepsTheLanesVelocity() {
        assertSame(LANE, WarpRuntime.laneMotion(LANE, List.of()));
    }
}
