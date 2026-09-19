package dev.voidcraft.adapter.vs.client.pointdefense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.pointdefense.InterceptFlashStyle;
import dev.voidcraft.model.pointdefense.PointDefenseTracerStyle;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.weapon.WeaponBeamDetail;
import java.util.List;
import java.util.Optional;
import org.joml.Matrix4d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PointDefenseGeometryTest {

    private static final double EPSILON = 1.0e-9;
    private static final ModelPoint TAIL = new ModelPoint(0.0, 0.0, 10.0);
    private static final ModelPoint HEAD = new ModelPoint(0.0, 0.0, 13.0);

    private static double halfWidth(PointDefenseGeometry.Quad ribbon) {
        return ribbon.a().distance(ribbon.b()) / 2.0;
    }

    private static Vector3d midOfTailEdge(PointDefenseGeometry.Quad ribbon) {
        return new Vector3d(ribbon.a()).add(ribbon.b()).mul(0.5);
    }

    private static Vector3d midOfHeadEdge(PointDefenseGeometry.Quad ribbon) {
        return new Vector3d(ribbon.c()).add(ribbon.d()).mul(0.5);
    }

    private static boolean allFinite(List<PointDefenseGeometry.Quad> quads) {
        for (PointDefenseGeometry.Quad quad : quads) {
            for (Vector3d corner : new Vector3d[] {quad.a(), quad.b(), quad.c(), quad.d()}) {
                if (!Double.isFinite(corner.x) || !Double.isFinite(corner.y) || !Double.isFinite(corner.z)) {
                    return false;
                }
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ streaks

    @Test
    @DisplayName("a streak at full detail is a glow ribbon and a core ribbon, and nothing else")
    void aStreakIsAGlowAndACore() {
        PointDefenseGeometry.Streak streak =
                PointDefenseGeometry.streak(new Matrix4d(), HEAD, TAIL, PointDefenseGeometry.ORIGIN);

        List<PointDefenseGeometry.Quad> quads = streak.quads(WeaponBeamDetail.FULL);

        assertEquals(PointDefenseTracerStyle.QUADS_PER_STREAK, quads.size());
        assertEquals(PointDefenseGeometry.Layer.STREAK_GLOW, quads.get(0).layer());
        assertEquals(PointDefenseGeometry.Layer.STREAK_CORE, quads.get(1).layer());
    }

    @Test
    @DisplayName("the glow and the core take the style's half widths and share one centreline")
    void theRibbonsTakeTheStyleWidthsAndShareACentreline() {
        Matrix4d transform = new Matrix4d()
                .translate(120.0, -40.0, 8.0)
                .rotate(new Quaterniond().rotateXYZ(0.3, -1.1, 0.7));
        List<PointDefenseGeometry.Quad> quads = PointDefenseGeometry
                .streak(transform, HEAD, TAIL, PointDefenseGeometry.ORIGIN)
                .quads(WeaponBeamDetail.FULL);
        PointDefenseGeometry.Quad glow = quads.get(0);
        PointDefenseGeometry.Quad core = quads.get(1);

        assertEquals(PointDefenseTracerStyle.GLOW_HALF_WIDTH_METRES, halfWidth(glow), EPSILON);
        assertEquals(PointDefenseTracerStyle.CORE_HALF_WIDTH_METRES, halfWidth(core), EPSILON);
        assertTrue(midOfTailEdge(glow).distance(midOfTailEdge(core)) < EPSILON, "one tail centre");
        assertTrue(midOfHeadEdge(glow).distance(midOfHeadEdge(core)) < EPSILON, "one head centre");
    }

    @Test
    @DisplayName("head and tail go through the ship's transform, and are measured from the viewpoint")
    void pointsGoThroughTheTransformAndAreViewpointRelative() {
        Matrix4d transform = new Matrix4d()
                .translate(500.0, 64.0, -200.0)
                .rotate(new Quaterniond().rotateXYZ(0.2, 0.9, -0.4));
        Vector3d viewpoint = new Vector3d(510.0, 60.0, -190.0);
        Vector3d expectedHead = transform.transformPosition(new Vector3d(HEAD.x(), HEAD.y(), HEAD.z())).sub(viewpoint);
        Vector3d expectedTail = transform.transformPosition(new Vector3d(TAIL.x(), TAIL.y(), TAIL.z())).sub(viewpoint);

        PointDefenseGeometry.Quad ribbon = PointDefenseGeometry
                .streak(transform, HEAD, TAIL, viewpoint)
                .quads(WeaponBeamDetail.FULL).get(1);

        assertTrue(midOfHeadEdge(ribbon).distance(expectedHead) < 1e-6);
        assertTrue(midOfTailEdge(ribbon).distance(expectedTail) < 1e-6);
    }

    @Test
    @DisplayName("a shipyard-scale model point is still drawn where the ship's transform puts it")
    void aShipyardScalePointIsDrawnWhereTheTransformPutsIt() {
        // The transform takes model coordinates near -28.7 million to a world point near the
        // viewer; the geometry must not lose the metres to a float on the way through.
        ModelPoint head = new ModelPoint(-28_669_955.5, 64.5, 1_213.5);
        ModelPoint tail = new ModelPoint(-28_669_955.5, 64.5, 1_210.5);
        Matrix4d transform = new Matrix4d().translate(28_669_955.5 + 100.0, 0.0, -1_210.5 + 20.0);
        Vector3d viewpoint = new Vector3d(100.0, 64.5, 20.0);

        PointDefenseGeometry.Quad ribbon = PointDefenseGeometry
                .streak(transform, head, tail, viewpoint)
                .quads(WeaponBeamDetail.FULL).get(1);

        assertEquals(3.0, midOfHeadEdge(ribbon).distance(midOfTailEdge(ribbon)), 1e-6);
        assertEquals(0.0, midOfTailEdge(ribbon).length(), 1e-6, "the tail is on the viewpoint");
    }

    @Test
    @DisplayName("past the level-of-detail range a streak is one ribbon at the old pre-layering width")
    void distanceDegradesToOneRibbon() {
        PointDefenseGeometry.Streak streak =
                PointDefenseGeometry.streak(new Matrix4d(), HEAD, TAIL, PointDefenseGeometry.ORIGIN);

        List<PointDefenseGeometry.Quad> quads = streak.quads(WeaponBeamDetail.CORE_ONLY);

        assertEquals(1, quads.size());
        assertEquals(PointDefenseGeometry.Layer.STREAK_CORE, quads.get(0).layer());
        assertEquals(
                (PointDefenseTracerStyle.CORE_HALF_WIDTH_METRES + PointDefenseTracerStyle.GLOW_HALF_WIDTH_METRES) / 2.0,
                halfWidth(quads.get(0)), EPSILON,
                "a filament a few centimetres wide is under a pixel at this range, so the fallback is wider");
    }

    @Test
    @DisplayName("a culled streak draws nothing")
    void aCulledStreakDrawsNothing() {
        assertTrue(PointDefenseGeometry
                .streak(new Matrix4d(), HEAD, TAIL, PointDefenseGeometry.ORIGIN)
                .quads(WeaponBeamDetail.CULLED).isEmpty());
    }

    @Test
    @DisplayName("a horizontal streak at the viewer's own height is turned to face them, not left edge-on")
    void aStreakIsTurnedToFaceTheViewer() {
        // Head and tail level with the camera and symmetric about the line of sight, so the streak is
        // exactly across the view. A ribbon widened against world-up lies in the horizontal plane
        // here, which is exactly edge-on: four to twelve centimetres wide, and gone.
        PointDefenseGeometry.Quad ribbon = PointDefenseGeometry
                .streak(new Matrix4d(), new ModelPoint(1.5, 0.0, 20.0), new ModelPoint(-1.5, 0.0, 20.0),
                        PointDefenseGeometry.ORIGIN)
                .quads(WeaponBeamDetail.FULL).get(1);

        Vector3d normal = new Vector3d(ribbon.b()).sub(ribbon.a()).cross(new Vector3d(ribbon.d()).sub(ribbon.a()));
        normal.normalize();
        Vector3d sight = new Vector3d(0.0, 0.0, 20.0).normalize();
        assertEquals(1.0, Math.abs(normal.dot(sight)), 1e-9, "the ribbon must be square to the line of sight");
    }

    @Test
    @DisplayName("at any orientation the ribbon faces the part of the line of sight that is across the streak")
    void aStreakFacesTheViewerAtAnyOrientation() {
        Matrix4d transform = new Matrix4d()
                .translate(40.0, -12.0, 90.0)
                .rotate(new Quaterniond().rotateXYZ(0.7, -0.4, 1.9));
        Vector3d viewpoint = new Vector3d(3.0, 5.0, -8.0);
        PointDefenseGeometry.Streak streak = PointDefenseGeometry.streak(
                transform, new ModelPoint(2.0, 1.0, 12.0), new ModelPoint(0.5, -0.5, 9.5), viewpoint);
        PointDefenseGeometry.Quad ribbon = streak.quads(WeaponBeamDetail.FULL).get(1);

        Vector3d along = new Vector3d(streak.head()).sub(streak.tail()).normalize();
        Vector3d sight = new Vector3d(streak.head()).add(streak.tail()).mul(0.5).normalize();
        Vector3d across = new Vector3d(sight).sub(new Vector3d(along).mul(sight.dot(along))).normalize();
        Vector3d normal = new Vector3d(ribbon.b()).sub(ribbon.a()).cross(new Vector3d(ribbon.d()).sub(ribbon.a()));
        normal.normalize();
        assertEquals(1.0, Math.abs(normal.dot(across)), 1e-9);
    }

    @Test
    @DisplayName("a streak seen end-on has no facing to be had and still draws a full-width ribbon")
    void aStreakSeenEndOnStillDraws() {
        List<PointDefenseGeometry.Quad> quads = PointDefenseGeometry
                .streak(new Matrix4d(), new ModelPoint(0, 0, 23), new ModelPoint(0, 0, 20), PointDefenseGeometry.ORIGIN)
                .quads(WeaponBeamDetail.FULL);

        assertTrue(allFinite(quads));
        assertEquals(PointDefenseTracerStyle.GLOW_HALF_WIDTH_METRES, halfWidth(quads.get(0)), EPSILON);
    }

    @Test
    @DisplayName("a streak with no length, and a vertical one, both stay finite and keep their width")
    void degenerateStreaksStayFinite() {
        List<PointDefenseGeometry.Quad> point = PointDefenseGeometry
                .streak(new Matrix4d(), HEAD, HEAD, PointDefenseGeometry.ORIGIN)
                .quads(WeaponBeamDetail.FULL);
        List<PointDefenseGeometry.Quad> vertical = PointDefenseGeometry
                .streak(new Matrix4d(), new ModelPoint(0, 13, 0), new ModelPoint(0, 10, 0), PointDefenseGeometry.ORIGIN)
                .quads(WeaponBeamDetail.FULL);

        assertTrue(allFinite(point));
        assertTrue(allFinite(vertical));
        assertEquals(PointDefenseTracerStyle.GLOW_HALF_WIDTH_METRES, halfWidth(vertical.get(0)), EPSILON);
    }

    // ------------------------------------------------------------------ muzzle flash

    @Test
    @DisplayName("the muzzle flash sits on the mount, faces the viewer, and has the style's size")
    void theMuzzleFlashSitsOnTheMountAndFacesTheViewer() {
        Matrix4d transform = new Matrix4d().translate(30.0, 0.0, 0.0);
        ModelPoint mount = new ModelPoint(0.5, 0.5, 0.5);
        Vector3d viewpoint = new Vector3d(0.0, 5.0, -20.0);

        Optional<PointDefenseGeometry.Quad> flash = PointDefenseGeometry.muzzleFlash(transform, mount, viewpoint);

        assertTrue(flash.isPresent());
        PointDefenseGeometry.Quad quad = flash.get();
        assertEquals(PointDefenseGeometry.Layer.MUZZLE_FLASH, quad.layer());
        Vector3d centre = new Vector3d(quad.a()).add(quad.c()).mul(0.5);
        Vector3d expected = transform.transformPosition(new Vector3d(0.5, 0.5, 0.5)).sub(viewpoint);
        assertTrue(centre.distance(expected) < 1e-9);
        assertEquals(PointDefenseTracerStyle.MUZZLE_FLASH_HALF_SIZE_METRES * 2.0, quad.a().distance(quad.b()), 1e-9);
        assertTrue(facesTheViewer(quad, expected));
    }

    @Test
    @DisplayName("a muzzle flash past the interest radius, or at an undrawable coordinate, is not drawn")
    void aFarMuzzleFlashIsNotDrawn() {
        assertTrue(PointDefenseGeometry.muzzleFlash(
                new Matrix4d(), new ModelPoint(0, 0, PointDefenseGeometry.CULL_BEYOND_METRES + 1.0),
                PointDefenseGeometry.ORIGIN).isEmpty());
        assertTrue(PointDefenseGeometry.muzzleFlash(
                new Matrix4d(), new ModelPoint(1e39, 0, 0), PointDefenseGeometry.ORIGIN).isEmpty());
    }

    // ------------------------------------------------------------------ kill flash

    @Test
    @DisplayName("a kill flash is a glow, a core and two crossed spikes: four quads")
    void aKillFlashIsFourQuads() {
        List<PointDefenseGeometry.Quad> quads = PointDefenseGeometry.interceptFlash(new Vector3d(3.0, 2.0, 40.0));

        assertEquals(InterceptFlashStyle.QUADS_PER_FLASH, quads.size());
        assertEquals(1, quads.stream().filter(q -> q.layer() == PointDefenseGeometry.Layer.FLASH_GLOW).count());
        assertEquals(1, quads.stream().filter(q -> q.layer() == PointDefenseGeometry.Layer.FLASH_CORE).count());
        assertEquals(2, quads.stream().filter(q -> q.layer() == PointDefenseGeometry.Layer.FLASH_SPIKE).count());
    }

    @Test
    @DisplayName("a kill flash is centred where the server put it and stays inside the compact bound")
    void aKillFlashIsCompactAndCentred() {
        Vector3d centre = new Vector3d(3.0, 2.0, 40.0);

        List<PointDefenseGeometry.Quad> quads = PointDefenseGeometry.interceptFlash(centre);

        double reach = 0.0;
        for (PointDefenseGeometry.Quad quad : quads) {
            for (Vector3d corner : new Vector3d[] {quad.a(), quad.b(), quad.c(), quad.d()}) {
                reach = Math.max(reach, corner.distance(centre));
            }
        }
        assertTrue(reach <= 1.5 * Math.sqrt(2.0) + EPSILON,
                "a kill flash must stay compact, reached " + reach);
        assertTrue(reach >= InterceptFlashStyle.GLOW_HALF_SIZE_METRES - EPSILON, "and must actually be drawn at size");
    }

    @Test
    @DisplayName("every quad of a kill flash faces the viewer")
    void aKillFlashFacesTheViewer() {
        Vector3d centre = new Vector3d(-12.0, 7.0, 55.0);

        for (PointDefenseGeometry.Quad quad : PointDefenseGeometry.interceptFlash(centre)) {
            assertTrue(facesTheViewer(quad, centre), quad.layer().toString());
        }
    }

    @Test
    @DisplayName("the two spikes are perpendicular to each other and both lie across the line of sight")
    void theSpikesAreCrossed() {
        Vector3d centre = new Vector3d(0.0, 0.0, 30.0);
        List<PointDefenseGeometry.Quad> spikes = PointDefenseGeometry.interceptFlash(centre).stream()
                .filter(q -> q.layer() == PointDefenseGeometry.Layer.FLASH_SPIKE).toList();

        Vector3d first = longAxis(spikes.get(0));
        Vector3d second = longAxis(spikes.get(1));

        assertEquals(0.0, first.dot(second), 1e-9, "the spikes cross at a right angle");
        assertEquals(0.0, first.dot(new Vector3d(centre).normalize()), 1e-9, "and lie across the line of sight");
        assertEquals(InterceptFlashStyle.GLOW_HALF_SIZE_METRES * 2.0, longLength(spikes.get(0)), 1e-9);
    }

    @Test
    @DisplayName("a kill flash past the drawing range, or at an undrawable coordinate, is not drawn")
    void aFarKillFlashIsNotDrawn() {
        assertTrue(PointDefenseGeometry.interceptFlash(
                new Vector3d(0, 0, InterceptFlashStyle.MAX_DRAW_RANGE_METRES + 1.0)).isEmpty());
        assertTrue(PointDefenseGeometry.interceptFlash(new Vector3d(1e39, 0, 0)).isEmpty());
        assertTrue(PointDefenseGeometry.interceptFlash(new Vector3d(Double.NaN, 0, 0)).isEmpty());
    }

    @Test
    @DisplayName("a kill flash exactly on the viewpoint is still finite")
    void aFlashOnTheViewpointIsFinite() {
        assertTrue(allFinite(PointDefenseGeometry.interceptFlash(new Vector3d(0.0, 0.0, 0.0))));
    }

    // ------------------------------------------------------------------ helpers

    /** Whether a quad's plane is square to the line of sight to {@code centre}. */
    private static boolean facesTheViewer(PointDefenseGeometry.Quad quad, Vector3d centre) {
        Vector3d edgeOne = new Vector3d(quad.b()).sub(quad.a());
        Vector3d edgeTwo = new Vector3d(quad.d()).sub(quad.a());
        Vector3d normal = edgeOne.cross(edgeTwo);
        if (normal.lengthSquared() < 1e-18) {
            return false;
        }
        normal.normalize();
        Vector3d sight = new Vector3d(centre).normalize();
        return Math.abs(Math.abs(normal.dot(sight)) - 1.0) < 1e-9;
    }

    private static Vector3d longAxis(PointDefenseGeometry.Quad quad) {
        Vector3d ab = new Vector3d(quad.b()).sub(quad.a());
        Vector3d ad = new Vector3d(quad.d()).sub(quad.a());
        return (ab.length() >= ad.length() ? ab : ad).normalize();
    }

    private static double longLength(PointDefenseGeometry.Quad quad) {
        return Math.max(quad.a().distance(quad.b()), quad.a().distance(quad.d()));
    }

    @Test
    @DisplayName("the culling radius is the broadcast interest radius, so nothing is drawn a server never announced")
    void theCullingRadiusIsTheInterestRadius() {
        assertEquals(192.0, PointDefenseGeometry.CULL_BEYOND_METRES);
        assertFalse(PointDefenseGeometry.CULL_BEYOND_METRES > InterceptFlashStyle.MAX_DRAW_RANGE_METRES);
    }
}
