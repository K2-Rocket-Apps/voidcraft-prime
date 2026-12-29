package dev.voidcraft.adapter.vs.client.propulsion;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.propulsion.ActuatorClass;
import dev.voidcraft.model.propulsion.ActuatorPlumeSample;
import dev.voidcraft.model.propulsion.ThrusterPlumeDetail;
import dev.voidcraft.model.propulsion.ThrusterPlumeOrigin;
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

    @Test
    void layeredJetIsTaperedAnimatedAndFreezesUnderReducedMotion() {
        var emissions = List.of(engine(0.0, 0.0, 1.0));
        var first = ThrusterPlumeGeometry.buildShip(new Matrix4d(), emissions,
                ThrusterPlumeDetail.FULL, ThrusterPlumeGeometry.ORIGIN, 2.0, false);
        var later = ThrusterPlumeGeometry.buildShip(new Matrix4d(), emissions,
                ThrusterPlumeDetail.FULL, ThrusterPlumeGeometry.ORIGIN, 2.5, false);
        var still = ThrusterPlumeGeometry.buildShip(new Matrix4d(), emissions,
                ThrusterPlumeDetail.FULL, ThrusterPlumeGeometry.ORIGIN, 2.5, true);

        assertEquals(ThrusterPlumeStyle.QUADS_PER_PLUME, first.size());
        assertTrue(quadsOf(first, ThrusterPlumeGeometry.Layer.CORE).size() > 1);
        assertTrue(quadsOf(first, ThrusterPlumeGeometry.Layer.GLOW).size() > 1);
        assertTrue(quadsOf(first, ThrusterPlumeGeometry.Layer.HALO).size() > 1);
        assertTrue(first.stream().anyMatch(q -> q.alphaA() > q.alphaB()));
        assertTrue(first.stream().anyMatch(q -> q.layer() == ThrusterPlumeGeometry.Layer.SHOCK));
        assertTrue(!quadsOf(first, ThrusterPlumeGeometry.Layer.SHOCK).get(0).a()
                .equals(quadsOf(later, ThrusterPlumeGeometry.Layer.SHOCK).get(0).a()));
        assertEquals(still, ThrusterPlumeGeometry.buildShip(new Matrix4d(), emissions,
                ThrusterPlumeDetail.FULL, ThrusterPlumeGeometry.ORIGIN, 500.0, true));
    }

    @Test
    void flameHasFacetedColoredBodyAndFrayedTransparentTip() {
        var emission = new ThrusterPlumeGeometry.Emission(
                engine(0.0, 0.0, 1.0).sample(), 1.0,
                ThrusterPlumeStyle.Palette.MINT);
        var quads = ThrusterPlumeGeometry.buildShip(new Matrix4d(), List.of(emission),
                ThrusterPlumeDetail.FULL, ThrusterPlumeGeometry.ORIGIN, 4.0, false);
        assertTrue(quads.size() <= 40);
        assertTrue(quadsOf(quads, ThrusterPlumeGeometry.Layer.GLOW).size() >= 12);
        assertTrue(quadsOf(quads, ThrusterPlumeGeometry.Layer.HALO).size() >= 6);
        assertTrue(quadsOf(quads, ThrusterPlumeGeometry.Layer.CORE).size() >= 2);
        assertTrue(quads.stream().allMatch(q -> q.palette() == ThrusterPlumeStyle.Palette.MINT));
        assertTrue(quadsOf(quads, ThrusterPlumeGeometry.Layer.GLOW).stream()
                .anyMatch(q -> q.alphaB() < 0.2));
        assertTrue(quadsOf(quads, ThrusterPlumeGeometry.Layer.GLOW).stream()
                .anyMatch(q -> q.alphaA() > 0.5));
    }

    @Test
    void hotCoreBreaksIntoFragmentsInsteadOfRunningThroughTheWholeFlame() {
        var quads = ThrusterPlumeGeometry.buildShip(new Matrix4d(), List.of(engine(0, 0, 1)),
                ThrusterPlumeDetail.FULL, ThrusterPlumeGeometry.ORIGIN);
        double longest = quadsOf(quads, ThrusterPlumeGeometry.Layer.CORE).stream()
                .mapToDouble(q -> new Vector3d(q.a()).add(q.d()).mul(0.5)
                        .distance(new Vector3d(q.b()).add(q.c()).mul(0.5)))
                .max().orElseThrow();
        assertTrue(longest < ThrusterPlumeStyle.forClass(ActuatorClass.MAIN_ENGINE).lengthFor(1) * 0.5);
    }

    @Test
    void octagonalFlareStaysCenteredOnNozzleForEveryFacing() {
        for (ModelVector force : List.of(new ModelVector(1, 0, 0), new ModelVector(-1, 0, 0),
                new ModelVector(0, 1, 0), new ModelVector(0, -1, 0),
                new ModelVector(0, 0, 1), new ModelVector(0, 0, -1))) {
            var sample = ActuatorPlumeSample.of(ModelPoint.ORIGIN, force,
                    ActuatorClass.MAIN_ENGINE, 1.0, false);
            var quads = ThrusterPlumeGeometry.buildShip(new Matrix4d(),
                    List.of(new ThrusterPlumeGeometry.Emission(sample, 1.0)),
                    ThrusterPlumeDetail.FULL, ThrusterPlumeGeometry.ORIGIN);
            var rim = quadsOf(quads, ThrusterPlumeGeometry.Layer.NOZZLE);
            assertEquals(8, rim.size());
            Vector3d nozzle = new Vector3d(-force.x(), -force.y(), -force.z())
                    .mul(ThrusterPlumeStyle.NOZZLE_OFFSET_METRES);
            for (var sector : rim) {
                assertEquals(nozzle.x, sector.a().x, 1e-9);
                assertEquals(nozzle.y, sector.a().y, 1e-9);
                assertEquals(nozzle.z, sector.a().z, 1e-9);
                assertEquals(0.0, new Vector3d(sector.b()).sub(nozzle)
                        .dot(new Vector3d(force.x(), force.y(), force.z())), 1e-9);
            }
        }
    }

    @Test
    void invalidAndHugeClockValuesKeepGeometryFinite() {
        var emissions = List.of(engine(0.0, 0.0, 1.0));
        for (double time : List.of(Double.NaN, Double.POSITIVE_INFINITY,
                Double.NEGATIVE_INFINITY, Double.MAX_VALUE)) {
            var quads = ThrusterPlumeGeometry.buildShip(new Matrix4d(), emissions,
                    ThrusterPlumeDetail.FULL, ThrusterPlumeGeometry.ORIGIN, time, false);
            assertEquals(ThrusterPlumeStyle.QUADS_PER_PLUME, quads.size());
            for (var quad : quads) {
                for (Vector3d vertex : List.of(quad.a(), quad.b(), quad.c(), quad.d())) {
                    assertTrue(Double.isFinite(vertex.x));
                    assertTrue(Double.isFinite(vertex.y));
                    assertTrue(Double.isFinite(vertex.z));
                }
            }
        }
    }

    @Test
    void fractionalMassCentreDoesNotQuantizeHalfCellNozzlesAwayFromTheirPhysicalMouths() {
        ModelPoint massAnchor = new ModelPoint(-28700000.21, 128.109, 12300000.083);
        ModelPoint rawCell = new ModelPoint(-28699998.5, 129.5, 12299992.5);
        ModelPoint publicationAnchor = ThrusterPlumeOrigin.snapAnchor(massAnchor);
        ModelPoint oldRelative = ThrusterPlumeOrigin.relative(rawCell, massAnchor);
        ModelPoint oldQuantized = ActuatorPlumeSample.quantizePosition(oldRelative);
        assertTrue(ThrusterPlumeOrigin.absolute(oldQuantized, massAnchor).minus(rawCell).length() > 0.05,
                "an unsnapped mass centre reproduces the real-client tenth-metre alignment failure");
        Matrix4d rawToWorld = new Matrix4d().translation(80, 64, -120).rotateXYZ(0.1, 0.4, -0.2)
                .translate(-massAnchor.x(), -massAnchor.y(), -massAnchor.z());
        var anchored = ThrusterPlumeGeometry.anchoredTransform(rawToWorld, publicationAnchor);
        Vector3d eye = new Vector3d(84, 66, -118);
        for (ModelVector force : List.of(new ModelVector(1, 0, 0), new ModelVector(-1, 0, 0),
                new ModelVector(0, 1, 0), new ModelVector(0, -1, 0),
                new ModelVector(0, 0, 1), new ModelVector(0, 0, -1))) {
            var sample = ActuatorPlumeSample.of(ThrusterPlumeOrigin.relative(rawCell, publicationAnchor),
                    force, ActuatorClass.MAIN_ENGINE, 1.0, false);
            var core = ThrusterPlumeGeometry.buildShip(anchored,
                            List.of(new ThrusterPlumeGeometry.Emission(sample, 1.0)), ThrusterPlumeDetail.FULL, eye)
                    .stream().filter(quad -> quad.layer() == ThrusterPlumeGeometry.Layer.CORE)
                    .findFirst().orElseThrow();
            Vector3d root = new Vector3d(core.a()).add(core.d()).mul(0.5);
            Vector3d expected = rawToWorld.transformPosition(new Vector3d(rawCell.x(), rawCell.y(), rawCell.z())
                    .sub(force.x() * 0.55, force.y() * 0.55, force.z() * 0.55)).sub(eye);
            assertEquals(expected.x, root.x, 1e-7);
            assertEquals(expected.y, root.y, 1e-7);
            assertEquals(expected.z, root.z, 1e-7);
        }
    }

    @Test
    void cachedPublicationKeepsItsPhysicalCellWhenTheCurrentMassAnchorChanges() {
        ModelPoint publishedAnchor = new ModelPoint(-28700000.25, 128.25, 12300000.25);
        Vector3d relativeCell = new Vector3d(2.25, 1.25, -8.75);
        Vector3d rawCell = new Vector3d(publishedAnchor.x(), publishedAnchor.y(), publishedAnchor.z())
                .add(relativeCell);
        // A block edit moved the current mass anchor; the raw model-to-world map still places the hull cells.
        Vector3d currentMassAnchor = new Vector3d(publishedAnchor.x() + 4, publishedAnchor.y(),
                publishedAnchor.z() - 3);
        Matrix4d rawModelToWorld = new Matrix4d().translation(80, 64, -120).rotateY(Math.PI / 2)
                .translate(new Vector3d(currentMassAnchor).negate());
        var anchored = ThrusterPlumeGeometry.anchoredTransform(rawModelToWorld, publishedAnchor);
        Vector3d expected = rawModelToWorld.transformPosition(new Vector3d(rawCell));
        Vector3d actual = anchored.transformPosition(new Vector3d(relativeCell));
        assertEquals(expected.x, actual.x, 1e-8);
        assertEquals(expected.y, actual.y, 1e-8);
        assertEquals(expected.z, actual.z, 1e-8);
        assertEquals(rawCell, new Vector3d(publishedAnchor.x(), publishedAnchor.y(), publishedAnchor.z())
                .add(relativeCell), "the held sample remains tied to the physical cell");
    }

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
        assertEquals(-8.0 - ThrusterPlumeStyle.NOZZLE_OFFSET_METRES, nozzleZ, 1e-9);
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

        // A quarter turn about Y takes the ship's +Z onto world +X, so a nozzle at ship (0,0,-8)
        // lands at world (-8,0,0) and its exhaust — which runs against the thrust — continues
        // down world -X. Nothing is left on world z.
        assertEquals(0.0, centre(core).z, 1e-6);
        assertTrue(centre(core).x < -8.0, "the exhaust ran down world -X, got " + centre(core).x);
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
    void distantGlowKeepsTheVisibleNozzlePalette() {
        for (var palette : List.of(ThrusterPlumeStyle.Palette.MINT, ThrusterPlumeStyle.Palette.ORANGE)) {
            var emission = new ThrusterPlumeGeometry.Emission(engine(0, 0, 1).sample(), 1, palette);
            var quads = ThrusterPlumeGeometry.buildShip(new Matrix4d(), List.of(emission),
                    ThrusterPlumeDetail.AGGREGATE, ThrusterPlumeGeometry.ORIGIN);
            assertFalse(quads.isEmpty());
            assertTrue(quads.stream().allMatch(q -> q.palette() == palette));
        }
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
    @DisplayName("a plume starts outside the block its actuator sits in")
    void plumeStartsOutsideItsBlock() {
        List<ThrusterPlumeGeometry.Quad> quads = ThrusterPlumeGeometry.buildShip(
                new Matrix4d(), List.of(engine(0.0, 0.0, 1.0)), ThrusterPlumeDetail.FULL,
                ThrusterPlumeGeometry.ORIGIN);

        ThrusterPlumeGeometry.Quad core =
                quadsOf(quads, ThrusterPlumeGeometry.Layer.CORE).get(0);
        double rootZ = Math.max(core.a().z, core.d().z);
        assertEquals(-ThrusterPlumeStyle.NOZZLE_OFFSET_METRES, rootZ, 1e-9);

        for (ThrusterPlumeGeometry.Quad flare :
                quadsOf(quads, ThrusterPlumeGeometry.Layer.NOZZLE)) {
            assertEquals(-ThrusterPlumeStyle.NOZZLE_OFFSET_METRES, centre(flare).z, 1e-9);
        }
    }

    @Test
    @DisplayName("a plume and its wake start at the mouth of a nozzle that stands out of its block")
    void plumeStartsAtAStandingNozzlesMouth() {
        double mouth = ThrusterPlumeStyle.NOZZLE_OFFSET_METRES + 6 / 16.0;
        ThrusterPlumeGeometry.Emission emission = new ThrusterPlumeGeometry.Emission(
                engine(0.0, 0.0, 1.0).sample(), 1.0, ThrusterPlumeStyle.Palette.PURPLE, mouth);
        List<ThrusterPlumeGeometry.Quad> quads = ThrusterPlumeGeometry.buildShip(
                new Matrix4d(), List.of(emission), ThrusterPlumeDetail.FULL,
                ThrusterPlumeGeometry.ORIGIN);

        for (ThrusterPlumeGeometry.Quad flare :
                quadsOf(quads, ThrusterPlumeGeometry.Layer.NOZZLE)) {
            assertEquals(-mouth, centre(flare).z, 1e-9);
        }
        for (ThrusterPlumeGeometry.Quad quad : quads) {
            for (Vector3d corner : List.of(quad.a(), quad.b(), quad.c(), quad.d())) {
                assertTrue(corner.z <= -mouth + 1e-9, quad.layer() + " starts inside the nozzle: " + corner);
            }
        }
        assertEquals(-mouth,
                ThrusterPlumeGeometry.nozzleWorld(new Matrix4d(), emission.sample(), mouth).z(), 1e-9);
    }

    @Test
    @DisplayName("a plume cannot be asked to start inside its own block")
    void plumeInsideItsBlockIsRefused() {
        var sample = engine(0.0, 0.0, 1.0).sample();
        for (double inside : new double[] {0.0, 0.5, Double.NaN, Double.POSITIVE_INFINITY}) {
            assertThrows(IllegalArgumentException.class, () -> new ThrusterPlumeGeometry.Emission(
                    sample, 1.0, ThrusterPlumeStyle.Palette.PURPLE, inside));
        }
    }

    @Test
    @DisplayName("a plume tapers away from the hull instead of ending as a slab")
    void plumeTapersTowardsItsTip() {
        List<ThrusterPlumeGeometry.Quad> quads = ThrusterPlumeGeometry.buildShip(
                new Matrix4d(), List.of(engine(0.0, 0.0, 1.0)), ThrusterPlumeDetail.FULL,
                ThrusterPlumeGeometry.ORIGIN);

        for (ThrusterPlumeGeometry.Layer layer : List.of(
                ThrusterPlumeGeometry.Layer.CORE, ThrusterPlumeGeometry.Layer.GLOW)) {
            var ribbons = quadsOf(quads, layer);
            ThrusterPlumeGeometry.Quad root = ribbons.get(0);
            ThrusterPlumeGeometry.Quad tip = ribbons.stream().min(java.util.Comparator.comparingDouble(
                    q -> (q.b().z + q.c().z) * 0.5)).orElseThrow();
            double atRoot = new Vector3d(root.a()).sub(root.d()).length();
            double atTip = new Vector3d(tip.b()).sub(tip.c()).length();
            assertTrue(atTip < atRoot, layer + " ended as wide as it started");
            assertTrue(atTip > 0.0, layer + " ended at zero width");
        }
    }

    @Test
    @DisplayName("the nozzle flare stays in the physical nozzle plane from every viewer")
    void nozzleFlareFacesTheViewer() {
        Vector3d viewer = new Vector3d(30.0, 12.0, -5.0);

        List<ThrusterPlumeGeometry.Quad> quads = ThrusterPlumeGeometry.buildShip(
                new Matrix4d(), List.of(engine(0.0, 0.0, 1.0)), ThrusterPlumeDetail.FULL, viewer);
        for (ThrusterPlumeGeometry.Quad flare :
                quadsOf(quads, ThrusterPlumeGeometry.Layer.NOZZLE)) {
            assertEquals(-ThrusterPlumeStyle.NOZZLE_OFFSET_METRES - viewer.z,
                    centre(flare).z, 1e-9);
        }
    }

    @Test
    @DisplayName("aggregate glows keep a hull's separate banks separate")
    void aggregateGlowsKeepBanksApart() {
        List<ThrusterPlumeGeometry.Emission> bowAndStern = new ArrayList<>();
        for (int index = 0; index < 4; index++) {
            bowAndStern.add(engine(index, 60.0, 0.9));
            bowAndStern.add(engine(index, -60.0, 0.9));
        }

        List<ThrusterPlumeGeometry.Quad> quads = ThrusterPlumeGeometry.buildShip(
                new Matrix4d(), bowAndStern, ThrusterPlumeDetail.AGGREGATE,
                ThrusterPlumeGeometry.ORIGIN);

        boolean nearBow = false;
        boolean nearStern = false;
        for (ThrusterPlumeGeometry.Quad quad : quads) {
            double z = centre(quad).z;
            nearBow |= z > 30.0;
            nearStern |= z < -30.0;
            assertTrue(
                    Math.abs(z) > 30.0,
                    "a glow averaged two banks into the middle of the hull at z = " + z);
        }
        assertTrue(nearBow && nearStern, "both banks kept a glow of their own");
    }

    @Test
    @DisplayName("a plume too far to put in a vertex buffer is dropped, even on a near ship")
    void unreachablePlumeIsDroppedFromANearShip() {
        // A near ship whose set carries one coordinate no renderer can cast to a float: the level
        // of detail follows the nearest nozzle, so only a per-plume guard catches this one.
        ThrusterPlumeGeometry.Emission unreachable = new ThrusterPlumeGeometry.Emission(
                ActuatorPlumeSample.of(
                        new ModelPoint(ActuatorPlumeSample.MAX_POSITION_METRES, 0.0, 0.0),
                        FORWARD, ActuatorClass.MAIN_ENGINE, 1.0, false),
                1.0);

        List<ThrusterPlumeGeometry.Quad> quads = ThrusterPlumeGeometry.buildShip(
                new Matrix4d(), List.of(engine(0.0, -8.0, 1.0), unreachable),
                ThrusterPlumeDetail.FULL, ThrusterPlumeGeometry.ORIGIN);

        assertEquals(ThrusterPlumeStyle.QUADS_PER_PLUME, quads.size());
        for (ThrusterPlumeGeometry.Quad quad : quads) {
            assertTrue(Math.abs(centre(quad).x) < 64.0);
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
