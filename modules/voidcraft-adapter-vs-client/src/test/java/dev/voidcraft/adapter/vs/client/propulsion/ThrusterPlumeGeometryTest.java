package dev.voidcraft.adapter.vs.client.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.propulsion.ThrusterPlumeDetail;
import dev.voidcraft.model.propulsion.ThrusterPlumeStyle;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.List;
import org.joml.Matrix4d;
import org.joml.Vector3d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ThrusterPlumeGeometryTest {

    private static final ModelVector FORWARD = new ModelVector(0.0, 0.0, 1.0);

    private static ThrusterPlumeGeometry.Emission engine(
            double x, double z, double intensity) {
        return new ThrusterPlumeGeometry.Emission(
                ActuatorPlumeSample.of(
                        new ModelPoint(x, 0.0, z), FORWARD, ActuatorClass.MAIN_ENGINE, intensity,
                        false),
                intensity);
    }

    private static List<ThrusterPlumeGeometry.Quad> quadsOf(
            List<ThrusterPlumeGeometry.Quad> quads, ThrusterPlumeGeometry.Layer layer) {
        List<ThrusterPlumeGeometry.Quad> matching = new ArrayList<>();
        for (ThrusterPlumeGeometry.Quad quad : quads) {
            if (quad.layer() == layer) {
                matching.add(quad);
            }
        }
        return matching;
    }

    private static Vector3d centre(ThrusterPlumeGeometry.Quad quad) {
        return new Vector3d(quad.a()).add(quad.b()).add(quad.c()).add(quad.d()).mul(0.25);
    }

    @Test
    @DisplayName("a plume leaves the nozzle opposite the force the actuator puts on the hull")
    void plumeLeavesTheNozzleOppositeTheThrust() {
        List<ThrusterPlumeGeometry.Quad> quads = ThrusterPlumeGeometry.buildShip(
                new Matrix4d(), List.of(engine(0.0, -8.0, 1.0)), ThrusterPlumeDetail.FULL,
                ThrusterPlumeGeometry.ORIGIN);

        ThrusterPlumeGeometry.Quad core =
                quadsOf(quads, ThrusterPlumeGeometry.Layer.CORE).get(0);
        // The nozzle end is the pair of corners at z = -8; the tip end must be further aft.
        double nozzleZ = Math.max(core.a().z, core.d().z);
        double tipZ = Math.min(core.b().z, core.c().z);
        assertEquals(-8.0, nozzleZ, 1e-9);
        assertTrue(tipZ < nozzleZ, "the exhaust goes aft of a nozzle that pushes forward");
    }

    @Test
    @DisplayName("every plume costs exactly the quads the frame budget is derived from")
    void quadCountPerPlumeIsTheBudgetedOne() {
        List<ThrusterPlumeGeometry.Quad> quads = ThrusterPlumeGeometry.buildShip(
                new Matrix4d(), List.of(engine(0.0, -8.0, 1.0), engine(2.0, -8.0, 0.5)),
                ThrusterPlumeDetail.FULL, ThrusterPlumeGeometry.ORIGIN);

        assertEquals(2 * ThrusterPlumeStyle.QUADS_PER_PLUME, quads.size());
    }

    @Test
    @DisplayName("a harder burn draws a longer plume")
    void lengthTracksIntensity() {
        double soft = plumeLength(0.2);
        double hard = plumeLength(1.0);

        assertTrue(hard > soft, "full burn " + hard + " was not longer than trim " + soft);
    }

    private static double plumeLength(double intensity) {
        List<ThrusterPlumeGeometry.Quad> quads = ThrusterPlumeGeometry.buildShip(
                new Matrix4d(), List.of(engine(0.0, 0.0, intensity)), ThrusterPlumeDetail.FULL,
                ThrusterPlumeGeometry.ORIGIN);
        ThrusterPlumeGeometry.Quad core =
                quadsOf(quads, ThrusterPlumeGeometry.Layer.CORE).get(0);
        return Math.abs(Math.min(core.b().z, core.c().z));
    }

    @Test
    @DisplayName("rotating the hull rotates its exhaust, so a plume stays welded to its nozzle")
    void plumeFollowsRotation() {
        Matrix4d yawed = new Matrix4d().rotateY(Math.PI / 2.0);

        List<ThrusterPlumeGeometry.Quad> quads = ThrusterPlumeGeometry.buildShip(
                yawed, List.of(engine(0.0, -8.0, 1.0)), ThrusterPlumeDetail.FULL,
                ThrusterPlumeGeometry.ORIGIN);
        ThrusterPlumeGeometry.Quad core =
                quadsOf(quads, ThrusterPlumeGeometry.Layer.CORE).get(0);

        // A quarter turn about Y sends the ship's +Z down world -X... which puts the nozzle on the
        // world x axis and its exhaust further along it, with nothing left on world z.
        assertEquals(0.0, centre(core).z, 1e-6);
        assertTrue(Math.abs(centre(core).x) > 1.0, "the plume followed the hull round");
    }

    @Test
    @DisplayName("coordinates are viewpoint-relative, so a distant hull does not lose precision")
    void coordinatesAreViewpointRelative() {
        double far = 400_000.0;
        Matrix4d distant = new Matrix4d().translate(far, 0.0, 0.0);
        Vector3d viewer = new Vector3d(far + 10.0, 0.0, 0.0);

        List<ThrusterPlumeGeometry.Quad> quads = ThrusterPlumeGeometry.buildShip(
                distant, List.of(engine(0.0, -8.0, 1.0)), ThrusterPlumeDetail.FULL, viewer);

        for (ThrusterPlumeGeometry.Quad quad : quads) {
            assertTrue(
                    centre(quad).length() < 64.0,
                    "a coordinate near the viewer stayed near it: " + centre(quad));
        }
    }

    @Test
    @DisplayName("a distant ship collapses to a bounded number of glows, never to every nozzle")
    void distantShipCollapsesToAggregateGlows() {
        List<ThrusterPlumeGeometry.Emission> bank = new ArrayList<>();
        for (int index = 0; index < ThrusterPlumeStyle.MAX_PLUMES_PER_SHIP; index++) {
            bank.add(engine(index, -8.0, 0.5));
        }

        List<ThrusterPlumeGeometry.Quad> quads = ThrusterPlumeGeometry.buildShip(
                new Matrix4d(), bank, ThrusterPlumeDetail.AGGREGATE,
                ThrusterPlumeGeometry.ORIGIN);

        assertEquals(ThrusterPlumeStyle.AGGREGATE_GLOWS_PER_SHIP, quads.size());
        assertEquals(
                ThrusterPlumeStyle.AGGREGATE_GLOWS_PER_SHIP,
                quadsOf(quads, ThrusterPlumeGeometry.Layer.AGGREGATE).size());
    }

    @Test
    @DisplayName("a culled ship draws nothing at all")
    void culledShipDrawsNothing() {
        assertTrue(ThrusterPlumeGeometry.buildShip(
                new Matrix4d(), List.of(engine(0.0, -8.0, 1.0)), ThrusterPlumeDetail.CULLED,
                ThrusterPlumeGeometry.ORIGIN).isEmpty());
    }

    @Test
    @DisplayName("a ship with nothing burning draws nothing at either level of detail")
    void emptyShipDrawsNothing() {
        assertTrue(ThrusterPlumeGeometry.buildShip(
                new Matrix4d(), List.of(), ThrusterPlumeDetail.FULL,
                ThrusterPlumeGeometry.ORIGIN).isEmpty());
        assertTrue(ThrusterPlumeGeometry.buildShip(
                new Matrix4d(), List.of(), ThrusterPlumeDetail.AGGREGATE,
                ThrusterPlumeGeometry.ORIGIN).isEmpty());
    }

    @Test
    @DisplayName("looking straight down a plume still produces drawable geometry")
    void degenerateViewDirectionStaysDrawable() {
        // The viewer sits exactly on the exhaust axis, where the perpendicular the ribbon is
        // widened along would otherwise be the zero vector.
        Vector3d onAxis = new Vector3d(0.0, 0.0, -20.0);

        List<ThrusterPlumeGeometry.Quad> quads = ThrusterPlumeGeometry.buildShip(
                new Matrix4d(), List.of(engine(0.0, 0.0, 1.0)), ThrusterPlumeDetail.FULL, onAxis);

        assertFalse(quads.isEmpty());
        for (ThrusterPlumeGeometry.Quad quad : quads) {
            for (Vector3d corner : List.of(quad.a(), quad.b(), quad.c(), quad.d())) {
                assertTrue(Double.isFinite(corner.x), "x was " + corner.x);
                assertTrue(Double.isFinite(corner.y), "y was " + corner.y);
                assertTrue(Double.isFinite(corner.z), "z was " + corner.z);
            }
        }
    }

    @Test
    @DisplayName("a quad carries what the renderer needs to colour it, and nothing more")
    void quadsCarryTheirOwnPresentationState() {
        ThrusterPlumeGeometry.Emission impaired = new ThrusterPlumeGeometry.Emission(
                ActuatorPlumeSample.of(
                        ModelPoint.ORIGIN, FORWARD, ActuatorClass.MANEUVERING_THRUSTER, 0.6, true),
                0.6);

        List<ThrusterPlumeGeometry.Quad> quads = ThrusterPlumeGeometry.buildShip(
                new Matrix4d(), List.of(impaired), ThrusterPlumeDetail.FULL,
                ThrusterPlumeGeometry.ORIGIN);

        for (ThrusterPlumeGeometry.Quad quad : quads) {
            assertTrue(quad.impaired());
            assertEquals(ActuatorClass.MANEUVERING_THRUSTER, quad.actuatorClass());
            assertEquals(0.6, quad.intensity(), 0.01);
        }
    }

    @Test
    @DisplayName("the nearest range is what a ship's level of detail is chosen from")
    void nearestRangeIsTheNearestNozzle() {
        double range = ThrusterPlumeGeometry.nearestRangeMetres(
                new Matrix4d(),
                List.of(engine(0.0, -40.0, 1.0), engine(0.0, -10.0, 1.0)),
                ThrusterPlumeGeometry.ORIGIN);

        assertEquals(10.0, range, 1e-9);
        assertEquals(
                Double.POSITIVE_INFINITY,
                ThrusterPlumeGeometry.nearestRangeMetres(
                        new Matrix4d(), List.of(), ThrusterPlumeGeometry.ORIGIN));
    }
}
