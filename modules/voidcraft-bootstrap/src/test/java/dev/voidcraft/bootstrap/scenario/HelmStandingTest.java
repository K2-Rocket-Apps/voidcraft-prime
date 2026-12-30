package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * A live test of 2026-12-30 (screens-0-helm.png): {@code chase-fly} said "You are at the Endeavour's Helm" and put the
 * player on the bridge's centreline facing the bow, with the Helm 45 degrees to the right, out of the picture. A
 * player told they are at a Helm is given a free cell to stand in, with head room and a deck under it, and looks at
 * the Helm itself: the ray from their eyes meets the Helm's own block before any other, within reach, so one press of
 * use opens it. Every hull {@code chase-fly} can cast, and the hangar's boarded craft, which says the same.
 */
class HelmStandingTest {

    @Test
    void chaseFlyPutsThePlayerInFrontOfHerHelmLookingAtItOnEveryHullItCasts() {
        for (CastHull hull : List.of(CastHull.ENDEAVOUR, CastHull.RESOLUTION, CastHull.RESOLUTION_2,
                CastHull.RESOLUTION_3, CastHull.RESOLUTION_4, CastHull.RESOLUTION_5)) {
            assertAtHelm(hull.shipName(), hull.blueprint(), ChaseScenario.standFor(hull, ChaseScenario.Mode.FLY));
        }
    }

    @Test
    void theChasesThatAreWatchedStillStandOnTheBridgeFacingTheBow() {
        for (ChaseScenario.Mode mode : List.of(ChaseScenario.Mode.CHASER, ChaseScenario.Mode.QUARRY)) {
            Standing endeavour = ChaseScenario.standFor(CastHull.ENDEAVOUR, mode);
            assertEquals(EndeavourHull.BRIDGE_STANDING, endeavour.feet(), mode.name());
            assertTrue(endeavour.look().z() > endeavour.feet().z() + 30, mode + ": facing the bow");
        }
    }

    @Test
    void theHangarsBoardedPilotLooksAtTheCraftsHelm() {
        assertAtHelm(HangarCraft.SHUTTLE.name(), HangarCraft.SHUTTLE.hull(),
                HangarService.cockpitStanding(HangarCraft.SHUTTLE));
    }

    private static void assertAtHelm(String name, Blueprint blueprint, Standing standing) {
        Map<BlockCell, Blueprint.Placement> blocks = blueprint.blocks();
        BlockCell feet = standing.feet();
        assertFalse(blocks.containsKey(feet), name + ": the cell they stand in is free at " + feet);
        assertFalse(blocks.containsKey(feet.offset(0, 1, 0)), name + ": head room above " + feet);
        assertTrue(blocks.containsKey(feet.offset(0, -1, 0)), name + ": a deck under " + feet);
        Hit hit = firstMet(blocks, standing.eyeInModel(), standing.look().centreInModel());
        assertNotNull(hit, name + ": their look meets nothing within reach from " + feet);
        Blueprint.Placement met = blocks.get(hit.cell());
        assertEquals(ScenarioHulls.HELM_CONSOLE, met.type(), name + ": the first block their look meets, at "
                + hit.cell() + ", is " + met.type() + ", not the Helm");
        assertTrue(hit.distance() <= Standing.REACH,
                name + ": the Helm is " + hit.distance() + " blocks from their eyes, beyond reach");
    }

    private record Hit(BlockCell cell, double distance) {
    }

    /** The first occupied cell a ray from the eyes toward a point enters, within reach (a voxel walk). */
    private static Hit firstMet(Map<BlockCell, Blueprint.Placement> blocks, ModelPoint eye, ModelPoint toward) {
        double dx = toward.x() - eye.x();
        double dy = toward.y() - eye.y();
        double dz = toward.z() - eye.z();
        double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
        dx /= length;
        dy /= length;
        dz /= length;
        int x = (int) Math.floor(eye.x());
        int y = (int) Math.floor(eye.y());
        int z = (int) Math.floor(eye.z());
        int sx = (int) Math.signum(dx);
        int sy = (int) Math.signum(dy);
        int sz = (int) Math.signum(dz);
        double tx = next(eye.x(), dx);
        double ty = next(eye.y(), dy);
        double tz = next(eye.z(), dz);
        double ux = dx == 0 ? Double.POSITIVE_INFINITY : Math.abs(1 / dx);
        double uy = dy == 0 ? Double.POSITIVE_INFINITY : Math.abs(1 / dy);
        double uz = dz == 0 ? Double.POSITIVE_INFINITY : Math.abs(1 / dz);
        double t = 0;
        while (t <= Standing.REACH + 1) {
            BlockCell cell = new BlockCell(x, y, z);
            if (blocks.containsKey(cell)) {
                return new Hit(cell, t);
            }
            if (tx <= ty && tx <= tz) {
                t = tx;
                tx += ux;
                x += sx;
            } else if (ty <= tz) {
                t = ty;
                ty += uy;
                y += sy;
            } else {
                t = tz;
                tz += uz;
                z += sz;
            }
        }
        return null;
    }

    private static double next(double start, double direction) {
        if (direction > 0) {
            return (Math.floor(start) + 1 - start) / direction;
        }
        if (direction < 0) {
            return (start - Math.floor(start)) / -direction;
        }
        return Double.POSITIVE_INFINITY;
    }
}
