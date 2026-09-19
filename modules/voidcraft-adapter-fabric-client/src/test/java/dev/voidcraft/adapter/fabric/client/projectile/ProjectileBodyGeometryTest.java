package dev.voidcraft.adapter.fabric.client.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.projectile.MunitionKind;
import dev.voidcraft.model.projectile.MunitionVisualStyle;
import dev.voidcraft.model.projectile.ProjectileBodyDetail;
import java.util.List;
import org.joml.Vector3d;
import org.joml.Vector3dc;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The shape of one drawn round, with no client running: how many quads it costs, which way its body
 * points, and that nothing it produces can reach a vertex buffer as a NaN.
 */
class ProjectileBodyGeometryTest {

    private static final MunitionVisualStyle TORPEDO = MunitionVisualStyle.of(MunitionKind.TORPEDO);
    private static final MunitionVisualStyle MISSILE = MunitionVisualStyle.of(MunitionKind.MISSILE);

    private static List<ProjectileBodyGeometry.Quad> full(Vector3dc centre, Vector3dc heading) {
        return ProjectileBodyGeometry.build(centre, heading, TORPEDO, ProjectileBodyDetail.FULL);
    }

    private static long countOf(List<ProjectileBodyGeometry.Quad> quads, ProjectileBodyGeometry.Layer layer) {
        return quads.stream().filter(quad -> quad.layer() == layer).count();
    }

    private static void assertAllFinite(List<ProjectileBodyGeometry.Quad> quads, String why) {
        for (ProjectileBodyGeometry.Quad quad : quads) {
            for (Vector3dc corner : List.of(quad.a(), quad.b(), quad.c(), quad.d())) {
                assertTrue(Double.isFinite(corner.x()) && Double.isFinite(corner.y())
                        && Double.isFinite(corner.z()), why + ": " + corner);
            }
        }
    }

    @Test
    @DisplayName("a near round costs exactly the quads the per-frame budget is derived from")
    void aNearRoundCostsTheBudgetedQuads() {
        List<ProjectileBodyGeometry.Quad> quads = full(new Vector3d(10, 0, 0), new Vector3d(1, 0, 0));

        assertEquals(MunitionVisualStyle.QUADS_PER_ROUND, quads.size());
        assertEquals(2, countOf(quads, ProjectileBodyGeometry.Layer.BODY), "two crossed slabs");
        assertEquals(1, countOf(quads, ProjectileBodyGeometry.Layer.GLOW), "one engine glow");
    }

    @Test
    @DisplayName("past the body's level of detail only the engine glow is built")
    void aDistantRoundIsItsGlowAlone() {
        List<ProjectileBodyGeometry.Quad> quads = ProjectileBodyGeometry.build(
                new Vector3d(120, 0, 0), new Vector3d(1, 0, 0), TORPEDO, ProjectileBodyDetail.GLOW_ONLY);

        assertEquals(MunitionVisualStyle.QUADS_PER_DISTANT_ROUND, quads.size());
        assertEquals(ProjectileBodyGeometry.Layer.GLOW, quads.get(0).layer());
    }

    @Test
    @DisplayName("a culled round builds nothing at all")
    void aCulledRoundBuildsNothing() {
        assertTrue(ProjectileBodyGeometry.build(
                new Vector3d(500, 0, 0), new Vector3d(1, 0, 0), TORPEDO, ProjectileBodyDetail.CULLED)
                .isEmpty());
    }

    @Test
    @DisplayName("the body lies along the heading it was given, whatever direction that is")
    void theBodyIsOrientedAlongItsHeading() {
        for (Vector3dc heading : List.of(
                new Vector3d(1, 0, 0), new Vector3d(0, 1, 0), new Vector3d(0, 0, 1),
                new Vector3d(-3, 2, 7), new Vector3d(0.5, -0.5, 0.0))) {
            Vector3d unit = new Vector3d(heading).normalize();
            List<ProjectileBodyGeometry.Quad> quads = full(new Vector3d(0, 40, 0), heading);

            for (ProjectileBodyGeometry.Quad quad : quads) {
                if (quad.layer() != ProjectileBodyGeometry.Layer.BODY) {
                    continue;
                }
                // a is a nose corner and d the tail corner directly behind it.
                Vector3d alongBody = new Vector3d(quad.a()).sub(quad.d());
                assertEquals(2.0 * TORPEDO.bodyHalfLengthMetres(), alongBody.length(), 1e-9,
                        "the body spans its whole length along the heading");
                assertEquals(1.0, new Vector3d(alongBody).normalize().dot(unit), 1e-9,
                        "the body must point the way the round is travelling, heading " + heading);
            }
        }
    }

    @Test
    @DisplayName("the two body slabs cross each other, so a round reads from any viewing angle")
    void theTwoBodySlabsAreCrossed() {
        List<ProjectileBodyGeometry.Quad> body = full(new Vector3d(0, 0, 20), new Vector3d(0, 0, 1))
                .stream().filter(quad -> quad.layer() == ProjectileBodyGeometry.Layer.BODY).toList();

        Vector3d firstAcross = new Vector3d(body.get(0).a()).sub(body.get(0).b()).normalize();
        Vector3d secondAcross = new Vector3d(body.get(1).a()).sub(body.get(1).b()).normalize();

        assertEquals(0.0, firstAcross.dot(secondAcross), 1e-9, "the slabs are ninety degrees apart");
    }

    @Test
    @DisplayName("the engine glow sits at the tail and faces the viewer")
    void theGlowIsAtTheTailAndFacesTheViewer() {
        Vector3d centre = new Vector3d(0, 0, 30);
        Vector3d heading = new Vector3d(0, 0, 1);
        ProjectileBodyGeometry.Quad glow = full(centre, heading).stream()
                .filter(quad -> quad.layer() == ProjectileBodyGeometry.Layer.GLOW)
                .findFirst()
                .orElseThrow();

        Vector3d glowCentre = new Vector3d(glow.a()).add(glow.c()).mul(0.5);
        Vector3d expectedTail = new Vector3d(centre).sub(
                new Vector3d(heading).mul(TORPEDO.bodyHalfLengthMetres()));
        assertEquals(0.0, new Vector3d(glowCentre).sub(expectedTail).length(), 1e-9,
                "the glow is the engine, so it sits behind the body, not in front of it");

        Vector3d normal = new Vector3d(glow.b()).sub(glow.a())
                .cross(new Vector3d(glow.d()).sub(glow.a())).normalize();
        Vector3d toViewer = new Vector3d(glowCentre).negate().normalize();
        assertEquals(1.0, Math.abs(normal.dot(toViewer)), 1e-9, "a billboard faces the camera");
    }

    @Test
    @DisplayName("a torpedo is built visibly larger than a missile from the same pose")
    void familiesAreBuiltAtDifferentSizes() {
        Vector3d centre = new Vector3d(0, 0, 20);
        Vector3d heading = new Vector3d(0, 0, 1);

        double torpedoSpan = spanOfBody(
                ProjectileBodyGeometry.build(centre, heading, TORPEDO, ProjectileBodyDetail.FULL));
        double missileSpan = spanOfBody(
                ProjectileBodyGeometry.build(centre, heading, MISSILE, ProjectileBodyDetail.FULL));

        assertTrue(torpedoSpan > missileSpan,
                "a torpedo and a smaller round must not be the same object on screen");
    }

    private static double spanOfBody(List<ProjectileBodyGeometry.Quad> quads) {
        ProjectileBodyGeometry.Quad slab = quads.stream()
                .filter(quad -> quad.layer() == ProjectileBodyGeometry.Layer.BODY)
                .findFirst()
                .orElseThrow();
        return new Vector3d(slab.a()).sub(slab.d()).length();
    }

    @Test
    @DisplayName("a degenerate heading falls back to a fixed basis rather than a NaN in the buffer")
    void degenerateHeadingsStayDrawable() {
        assertAllFinite(full(new Vector3d(0, 0, 20), new Vector3d(0, 0, 0)), "a zero heading");
        assertAllFinite(full(new Vector3d(0, 0, 20), new Vector3d(Double.NaN, 0, 0)), "a NaN heading");
        assertAllFinite(full(new Vector3d(0, 20, 0), new Vector3d(0, 1, 0)),
                "a round flying straight up, whose perpendicular against world-up is degenerate");
    }

    @Test
    @DisplayName("a round drawn exactly at the camera still builds a quad rather than a NaN")
    void aRoundAtTheViewpointStaysDrawable() {
        // Placed so the glow — which sits at the tail — lands exactly on the viewpoint, which is
        // the one case with no line of sight for a billboard to be square to.
        Vector3d centre = new Vector3d(TORPEDO.bodyHalfLengthMetres(), 0, 0);
        assertAllFinite(full(centre, new Vector3d(1, 0, 0)),
                "a glow with no line of sight to be square to");
        assertAllFinite(full(new Vector3d(0, 0, 0), new Vector3d(1, 0, 0)), "a round at the camera");
    }
}
