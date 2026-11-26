package dev.voidcraft.adapter.vs.client.shield;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.shield.ShieldBubbleShape;
import dev.voidcraft.model.shield.ShieldBubbleSpec;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.ArrayList;
import java.util.List;
import org.joml.Matrix4d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The shield bubble's mesh (ADR-0063 D10): an impact lights part of the shell around where it
 * landed, a collapse lights all of it, the mesh follows the ship's transform, and it never costs
 * more than its stated budget.
 */
class ShieldBubbleGeometryTest {

    private static final ShieldBubbleShape SHAPE =
            new ShieldBubbleShape(new ModelPoint(100.0, 64.0, -40.0), new ModelVector(12.0, 6.0, 25.0));

    private static final int FIELD = 0xFF5CF08A;
    private static final int ORIGIN = 0xFFFFFFFF;

    private static ShieldBubbleSpec impact(double front, double reach, double intensity) {
        // A hit on the bow.
        ModelPoint origin = SHAPE.surface(0.1, 0.0, 1.0);
        return new ShieldBubbleSpec(ShieldBubbleSpec.Kind.IMPACT, ShieldRegion.FORWARD, origin, front, reach,
                intensity, 0.0, 0.0, ORIGIN, FIELD);
    }

    private static ShieldBubbleSpec collapse(double intensity) {
        return new ShieldBubbleSpec(ShieldBubbleSpec.Kind.COLLAPSE, ShieldRegion.PORT, SHAPE.surface(1, 0, 0),
                0.3, 1.0, intensity, 0.0, 0.0, 0xFFFF4040, FIELD);
    }

    private static int quads(List<ShieldBubbleGeometry.Vertex> vertices) {
        assertEquals(0, vertices.size() % 4, "four vertices a quad");
        return vertices.size() / 4;
    }

    @Test
    @DisplayName("nothing live, nothing drawn")
    void emptyIsEmpty() {
        assertTrue(ShieldBubbleGeometry.build(new Matrix4d(), SHAPE, List.of(), new Vector3d()).isEmpty());
    }

    @Test
    @DisplayName("an impact lights part of the shell, around where it landed, and not the rest")
    void anImpactLightsPartOfTheShell() {
        ShieldBubbleSpec spec = impact(0.2, 0.27, 1.0);
        List<ShieldBubbleGeometry.Vertex> vertices =
                ShieldBubbleGeometry.build(new Matrix4d(), SHAPE, List.of(spec), new Vector3d());
        int lit = quads(vertices);
        assertTrue(lit > 0, "the impact lights something");
        assertTrue(lit < ShieldBubbleGeometry.MAX_QUADS / 2, "but well under half the shell: " + lit);
        ModelVector from = SHAPE.direction(spec.origin());
        double reachWithRing = spec.reachFraction() + 2.0 / ShieldBubbleGeometry.GRID;
        for (ShieldBubbleGeometry.Vertex vertex : vertices) {
            if (((vertex.argb() >>> 24) & 0xFF) < 3) {
                continue;
            }
            ModelPoint at = new ModelPoint(vertex.x(), vertex.y(), vertex.z());
            double away = ShieldBubbleShape.fractionBetween(from, SHAPE.direction(at));
            assertTrue(away <= reachWithRing, "a lit vertex " + away + " of the way round, reach " + reachWithRing);
        }
    }

    @Test
    @DisplayName("the field stays thin and the hit itself burns: the hot spot is far brighter than the glow")
    void theHotSpotBurnsAtTheHit() {
        ModelPoint origin = SHAPE.surface(0.1, 0.0, 1.0);
        ShieldBubbleSpec hit = new ShieldBubbleSpec(ShieldBubbleSpec.Kind.IMPACT, ShieldRegion.FORWARD, origin, 0.2,
                0.27, 0.3, 0.0, 0.95, ORIGIN, FIELD);
        ShieldBubbleSpec noSpot = new ShieldBubbleSpec(ShieldBubbleSpec.Kind.IMPACT, ShieldRegion.FORWARD, origin,
                0.2, 0.27, 0.3, 0.0, 0.0, ORIGIN, FIELD);
        Vector3d camera = new Vector3d(100.0, 64.0, 200.0);
        double withSpot = brightestNear(ShieldBubbleGeometry.build(new Matrix4d(), SHAPE, List.of(hit), camera),
                origin, camera);
        double without = brightestNear(ShieldBubbleGeometry.build(new Matrix4d(), SHAPE, List.of(noSpot), camera),
                origin, camera);
        assertTrue(withSpot > 2.0 * without, "hot spot " + withSpot + " against the thin glow " + without);
    }

    private static double brightestNear(List<ShieldBubbleGeometry.Vertex> vertices, ModelPoint at, Vector3d camera) {
        double best = 0.0;
        for (ShieldBubbleGeometry.Vertex vertex : vertices) {
            double dx = vertex.x() + camera.x - at.x();
            double dy = vertex.y() + camera.y - at.y();
            double dz = vertex.z() + camera.z - at.z();
            if (dx * dx + dy * dy + dz * dz < 36.0) {
                best = Math.max(best, ((vertex.argb() >>> 24) & 0xFF) / 255.0);
            }
        }
        return best;
    }

    @Test
    @DisplayName("a heavier hit that reaches further lights more of the shell")
    void furtherReachLightsMore() {
        int glancing = quads(ShieldBubbleGeometry.build(new Matrix4d(), SHAPE, List.of(impact(0.15, 0.15, 1.0)),
                new Vector3d()));
        int heavy = quads(ShieldBubbleGeometry.build(new Matrix4d(), SHAPE, List.of(impact(0.4, 0.4, 1.0)),
                new Vector3d()));
        assertTrue(heavy > glancing, glancing + " then " + heavy);
    }

    @Test
    @DisplayName("a collapse lights the whole shell, and a dark flicker frame costs nothing")
    void aCollapseLightsTheWholeShell() {
        assertEquals(ShieldBubbleGeometry.MAX_QUADS,
                quads(ShieldBubbleGeometry.build(new Matrix4d(), SHAPE, List.of(collapse(1.0)), new Vector3d())));
        assertEquals(0,
                quads(ShieldBubbleGeometry.build(new Matrix4d(), SHAPE, List.of(collapse(0.0)), new Vector3d())));
    }

    @Test
    @DisplayName("the shell rides the ship's transform and is camera-relative")
    void followsTheShip() {
        Matrix4d shipToWorld = new Matrix4d()
                .translation(-1234.5, 90.0, 777.25)
                .rotate(new Quaterniond().rotateY(0.9).rotateX(0.2));
        Vector3d camera = new Vector3d(-1200.0, 95.0, 760.0);
        List<ShieldBubbleGeometry.Vertex> local =
                ShieldBubbleGeometry.build(new Matrix4d(), SHAPE, List.of(collapse(1.0)), new Vector3d());
        List<ShieldBubbleGeometry.Vertex> moved =
                ShieldBubbleGeometry.build(shipToWorld, SHAPE, List.of(collapse(1.0)), camera);
        assertEquals(local.size(), moved.size());
        for (int i = 0; i < local.size(); i += 37) {
            Vector3d expected = shipToWorld.transformPosition(
                    new Vector3d(local.get(i).x(), local.get(i).y(), local.get(i).z())).sub(camera);
            assertEquals(expected.x, moved.get(i).x(), 1.0e-2);
            assertEquals(expected.y, moved.get(i).y(), 1.0e-2);
            assertEquals(expected.z, moved.get(i).z(), 1.0e-2);
        }
    }

    @Test
    @DisplayName("the surface swells and sinks as a ring passes, never further than its amplitude")
    void theRippleStaysNearTheShell() {
        List<ShieldBubbleGeometry.Vertex> vertices =
                ShieldBubbleGeometry.build(new Matrix4d(), SHAPE, List.of(collapse(1.0)), new Vector3d());
        // A collapse lights every quad, so the mesh is the whole grid in order: face, row, cell, corner.
        assertEquals(4 * ShieldBubbleGeometry.MAX_QUADS, vertices.size());
        int grid = ShieldBubbleGeometry.GRID;
        int[][] corners = {{0, 0}, {1, 0}, {1, 1}, {0, 1}};
        double amplitude = ShieldBubbleGeometry.UNDULATION * 6.0;
        double largest = 0.0;
        for (int index = 0; index < vertices.size(); index++) {
            int quad = index / 4;
            int face = quad / (grid * grid);
            int i = quad % grid + corners[index % 4][0];
            int j = (quad % (grid * grid)) / grid + corners[index % 4][1];
            double[] cube = ShieldBubbleGeometry.cubePoint(face, -1.0 + 2.0 * i / grid, -1.0 + 2.0 * j / grid);
            ModelPoint onShell = SHAPE.surface(cube[0], cube[1], cube[2]);
            // The camera is at the origin and the ship untransformed, so a vertex is its model point.
            ShieldBubbleGeometry.Vertex vertex = vertices.get(index);
            double off = Math.sqrt(Math.pow(vertex.x() - onShell.x(), 2) + Math.pow(vertex.y() - onShell.y(), 2)
                    + Math.pow(vertex.z() - onShell.z(), 2));
            assertTrue(off <= amplitude + 1.0e-4, "a vertex " + off + " m off the shell");
            largest = Math.max(largest, off);
        }
        assertTrue(largest > 0.5 * amplitude, "the ring moves the surface: " + largest);
    }

    @Test
    @DisplayName("the bubble is brighter seen edge on than face on, as a lit shell of gas is")
    void brighterAtTheRim() {
        // Looking straight down the long axis from far off the bow: the middle of the forward face
        // is seen face on, the waist edge on.
        Vector3d camera = new Vector3d(100.0, 64.0, 400.0);
        List<ShieldBubbleGeometry.Vertex> vertices =
                ShieldBubbleGeometry.build(new Matrix4d(), SHAPE, List.of(collapse(1.0)), camera);
        double centre = 0.0;
        double rim = 0.0;
        for (ShieldBubbleGeometry.Vertex vertex : vertices) {
            double x = vertex.x() + camera.x - SHAPE.centre().x();
            double y = vertex.y() + camera.y - SHAPE.centre().y();
            double z = vertex.z() + camera.z - SHAPE.centre().z();
            double alpha = ((vertex.argb() >>> 24) & 0xFF) / 255.0;
            if (z > 0.95 * SHAPE.radii().z() && Math.abs(x) < 2.0 && Math.abs(y) < 2.0) {
                centre = Math.max(centre, alpha);
            }
            if (Math.abs(z) < 3.0 && Math.abs(y) < 1.0) {
                rim = Math.max(rim, alpha);
            }
        }
        assertTrue(rim > centre * 1.3, "edge on " + rim + " against face on " + centre);
    }

    @Test
    @DisplayName("a hit's flash sits on the bubble where the shot met it, and faces the camera")
    void flaresSitOnTheBubble() {
        ModelPoint origin = SHAPE.surface(0.2, 0.1, 1.0);
        ShieldBubbleSpec hit = new ShieldBubbleSpec(ShieldBubbleSpec.Kind.IMPACT, ShieldRegion.FORWARD, origin, 0.1,
                0.3, 1.0, 0.8, 0.0, ORIGIN, FIELD);
        Vector3d right = new Vector3d(1.0, 0.0, 0.0);
        Vector3d up = new Vector3d(0.0, 1.0, 0.0);
        List<ShieldBubbleGeometry.Vertex> flares = ShieldBubbleGeometry.flares(
                new Matrix4d(), SHAPE, List.of(hit, collapse(1.0)), new Vector3d(), right, up);
        assertEquals(4 * ShieldBubbleGeometry.FLARE_QUADS, flares.size(), "one flare, for the one spec with a flash");
        for (int quad = 0; quad < 2; quad++) {
            double cx = 0.0;
            double cy = 0.0;
            double cz = 0.0;
            for (int corner = 0; corner < 4; corner++) {
                ShieldBubbleGeometry.Vertex vertex = flares.get(quad * 4 + corner);
                cx += vertex.x() / 4.0;
                cy += vertex.y() / 4.0;
                cz += vertex.z() / 4.0;
                assertEquals(flares.get(quad * 4).z(), vertex.z(), 1.0e-4, "square to a camera looking down z");
            }
            assertEquals(origin.x(), cx, 1.0e-3);
            assertEquals(origin.y(), cy, 1.0e-3);
            assertEquals(origin.z(), cz, 1.0e-3);
        }
        assertTrue(ShieldBubbleGeometry.flares(new Matrix4d(), SHAPE, List.of(collapse(1.0)), new Vector3d(), right, up)
                .isEmpty(), "no flash, no flare");
    }

    @Test
    @DisplayName("a ship resting on the ground: the bubble fades out just above it instead of being sliced by it")
    void fadesIntoTheGround() {
        // The bubble's centre is at y 64 with a vertical radius of 6: its bottom is at 58.
        double ground = 61.0;
        List<ShieldBubbleGeometry.Vertex> vertices = ShieldBubbleGeometry.build(new Matrix4d(), SHAPE,
                List.of(collapse(1.0)), new Vector3d(), ground);
        assertTrue(quads(vertices) < ShieldBubbleGeometry.MAX_QUADS, "the underground part is not drawn");
        double brightestLow = 0.0;
        double brightestHigh = 0.0;
        for (ShieldBubbleGeometry.Vertex vertex : vertices) {
            double alpha = ((vertex.argb() >>> 24) & 0xFF) / 255.0;
            if (vertex.y() <= ground + ShieldBubbleGeometry.GROUND_FADE_FLOOR) {
                brightestLow = Math.max(brightestLow, alpha);
            }
            double full = ground + ShieldBubbleGeometry.GROUND_FADE_FLOOR + ShieldBubbleGeometry.GROUND_FADE_HEIGHT;
            if (vertex.y() >= full) {
                brightestHigh = Math.max(brightestHigh, alpha);
            }
        }
        assertEquals(0.0, brightestLow, 1.0e-9, "dark at and below the ground");
        assertTrue(brightestHigh > 0.3, "full strength above it: " + brightestHigh);
        assertEquals(ShieldBubbleGeometry.MAX_QUADS, quads(ShieldBubbleGeometry.build(new Matrix4d(), SHAPE,
                List.of(collapse(1.0)), new Vector3d(), ShieldBubbleGeometry.NO_GROUND)),
                "in open space the whole bubble is drawn");
        ShieldBubbleSpec low = new ShieldBubbleSpec(ShieldBubbleSpec.Kind.IMPACT, ShieldRegion.VENTRAL,
                SHAPE.surface(0, -1, 0), 0.1, 0.3, 1.0, 1.0, 1.0, ORIGIN, FIELD);
        assertTrue(ShieldBubbleGeometry.flares(new Matrix4d(), SHAPE, List.of(low), new Vector3d(),
                new Vector3d(1, 0, 0), new Vector3d(0, 1, 0), ground).isEmpty(), "no flash in the ground");
    }

    @Test
    void flareBudgetCountsOnlyVisibleSources() {
        ShieldBubbleSpec low = new ShieldBubbleSpec(ShieldBubbleSpec.Kind.IMPACT, ShieldRegion.VENTRAL,
                SHAPE.surface(0, -1, 0), 0.1, 0.3, 1.0, 1.0, 1.0, ORIGIN, FIELD);
        ShieldBubbleSpec high = new ShieldBubbleSpec(ShieldBubbleSpec.Kind.IMPACT, ShieldRegion.DORSAL,
                SHAPE.surface(0, 1, 0), 0.1, 0.3, 1.0, 1.0, 1.0, ORIGIN, FIELD);
        var result = ShieldBubbleGeometry.flares(new Matrix4d(), SHAPE, List.of(collapse(1.0), low, high, high),
                new Vector3d(), new Vector3d(1, 0, 0), new Vector3d(0, 1, 0), 61.0, 1);
        assertEquals(1, result.sources());
        assertEquals(4 * ShieldBubbleGeometry.FLARE_QUADS, result.vertices().size());
    }

    @Test
    @DisplayName("six live events on one ship never cost more than one shell's budget")
    void boundedByOneShell() {
        List<ShieldBubbleSpec> specs = new ArrayList<>();
        for (ShieldRegion region : ShieldRegion.values()) {
            specs.add(new ShieldBubbleSpec(ShieldBubbleSpec.Kind.IMPACT, region,
                    SHAPE.surface(region.outwardAxis().x(), region.outwardAxis().y(), region.outwardAxis().z()),
                    0.35, 0.4, 1.0, 1.0, 1.0, ORIGIN, FIELD));
        }
        specs.set(0, collapse(1.0));
        List<ShieldBubbleGeometry.Vertex> vertices =
                ShieldBubbleGeometry.build(new Matrix4d(), SHAPE, specs, new Vector3d());
        assertTrue(quads(vertices) <= ShieldBubbleGeometry.MAX_QUADS);
        assertEquals(600, ShieldBubbleGeometry.MAX_QUADS, "the recorded budget: six faces of a ten-cell grid");
    }
    @Test
    void plasmaOnlyRevealsItsGrowingHitArea() {
        Matrix4d transform = new Matrix4d();
        Vector3d camera = new Vector3d(100.0, 64.0, 200.0);
        List<ShieldBubbleGeometry.Vertex> light = ShieldBubbleGeometry.build(
                transform, SHAPE, List.of(impact(0.08, 0.2, 0.6)), camera,
                ShieldBubbleGeometry.NO_GROUND, true);
        List<ShieldBubbleGeometry.Vertex> heavy = ShieldBubbleGeometry.build(
                transform, SHAPE, List.of(impact(0.35, 0.4, 1.0)), camera,
                ShieldBubbleGeometry.NO_GROUND, true);
        assertTrue(quads(light) > 0, "a weak hit lights its local area");
        assertTrue(quads(heavy) > quads(light), "a heavy hit reveals more surface");
        assertTrue(quads(heavy) < ShieldBubbleGeometry.MAX_PLASMA_QUADS / 2,
                "the untouched half of the field must stay invisible");
        assertTrue(ShieldBubbleGeometry.build(transform, SHAPE, List.of(), camera,
                ShieldBubbleGeometry.NO_GROUND, true).isEmpty());
    }

    @Test
    void plasmaRetainsCollapsedFieldAndLegacyPath() {
        Matrix4d transform = new Matrix4d();
        Vector3d camera = new Vector3d();
        assertEquals(ShieldBubbleGeometry.MAX_PLASMA_QUADS, quads(ShieldBubbleGeometry.build(
                transform, SHAPE, List.of(collapse(1.0)), camera,
                ShieldBubbleGeometry.NO_GROUND, true)));
        ShieldBubbleSpec hit = impact(0.2, 0.27, 1.0);
        assertEquals(ShieldBubbleGeometry.build(transform, SHAPE, List.of(hit), camera),
                ShieldBubbleGeometry.build(transform, SHAPE, List.of(hit), camera,
                        ShieldBubbleGeometry.NO_GROUND, false),
                "Legacy geometry must stay byte-for-byte unchanged");
    }

}
