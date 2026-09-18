package dev.voidcraft.adapter.vs.client.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.weapon.WeaponBeamDetail;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponTracerStyle;
import java.util.List;
import org.joml.Matrix4d;
import org.joml.Quaterniond;
import org.joml.Vector3d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WeaponTracerGeometryTest {

    private static final ModelPoint ORIGIN_MODEL = new ModelPoint(0.0, 0.0, 0.0);
    private static final ModelPoint ENDPOINT_MODEL = new ModelPoint(10.0, 0.0, 0.0);
    private static final WeaponTracerStyle BEAM = WeaponTracerStyle.forKind(WeaponKind.BEAM);
    private static final WeaponTracerStyle SPINAL = WeaponTracerStyle.forKind(WeaponKind.SPINAL);
    private static final double EPSILON = 1.0e-9;

    @Test
    @DisplayName("an identity transform maps model points straight through to world coordinates")
    void identityTransformMapsThrough() {
        WeaponTracerGeometry.Tracer tracer = WeaponTracerGeometry.build(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, 0.1);

        assertEquals(new Vector3d(0.0, 0.0, 0.0), tracer.origin());
        assertEquals(new Vector3d(10.0, 0.0, 0.0), tracer.endpoint());
    }

    @Test
    @DisplayName("the right offset is perpendicular to the beam and exactly the requested half width")
    void rightOffsetIsPerpendicularAndSized() {
        WeaponTracerGeometry.Tracer tracer = WeaponTracerGeometry.build(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, 0.25);

        Vector3d beamDir = new Vector3d(tracer.endpoint()).sub(tracer.origin()).normalize();
        double dot = beamDir.dot(tracer.right());
        assertEquals(0.0, dot, EPSILON, "right must be perpendicular to the beam direction");
        assertEquals(0.25, tracer.right().length(), EPSILON);
    }

    @Test
    @DisplayName("a beam parallel to world-up still produces a non-degenerate perpendicular")
    void verticalBeamFallsBackToEastCross() {
        ModelPoint straightUp = new ModelPoint(0.0, 10.0, 0.0);

        WeaponTracerGeometry.Tracer tracer = WeaponTracerGeometry.build(
                new Matrix4d(), ORIGIN_MODEL, straightUp, 0.1);

        assertTrue(tracer.right().length() > 0.0, "the perpendicular must not collapse to zero");
        assertEquals(0.1, tracer.right().length(), EPSILON);
    }

    @Test
    @DisplayName("a zero-length shot still produces a drawable, non-degenerate ribbon")
    void zeroLengthShotStillProducesARibbon() {
        WeaponTracerGeometry.Tracer tracer = WeaponTracerGeometry.build(
                new Matrix4d(), ORIGIN_MODEL, ORIGIN_MODEL, 0.1);

        assertEquals(tracer.origin(), tracer.endpoint());
        assertEquals(0.1, tracer.right().length(), EPSILON);
    }

    @Test
    @DisplayName("the corner accessors offset origin and endpoint by exactly +/- right")
    void cornerAccessorsOffsetByRight() {
        WeaponTracerGeometry.Tracer tracer = WeaponTracerGeometry.build(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, 0.2);

        assertEquals(new Vector3d(tracer.origin()).sub(tracer.right()), tracer.originLeft());
        assertEquals(new Vector3d(tracer.origin()).add(tracer.right()), tracer.originRight());
        assertEquals(new Vector3d(tracer.endpoint()).sub(tracer.right()), tracer.endpointLeft());
        assertEquals(new Vector3d(tracer.endpoint()).add(tracer.right()), tracer.endpointRight());
    }

    @Test
    @DisplayName("a translated and rotated ship transform carries both points and stays welded")
    void translatedAndRotatedTransformCarriesBothPoints() {
        Matrix4d transform = new Matrix4d()
                .translate(1_000_000.0, 64.0, -500_000.0)
                .rotate(new Quaterniond().rotateY(Math.PI / 2.0));

        WeaponTracerGeometry.Tracer tracer = WeaponTracerGeometry.build(
                transform, ORIGIN_MODEL, ENDPOINT_MODEL, 0.1);

        double length = new Vector3d(tracer.endpoint()).sub(tracer.origin()).length();
        assertEquals(10.0, length, EPSILON, "rotation and translation must not change the beam length");
    }

    @Test
    @DisplayName("the viewpoint is subtracted from both endpoints")
    void viewpointIsSubtracted() {
        Vector3d viewpoint = new Vector3d(1.0, 2.0, 3.0);

        WeaponTracerGeometry.Tracer tracer = WeaponTracerGeometry.build(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, 0.1, viewpoint);

        assertEquals(new Vector3d(-1.0, -2.0, -3.0), tracer.origin());
        assertEquals(new Vector3d(9.0, -2.0, -3.0), tracer.endpoint());
    }

    @Test
    @DisplayName("a non-positive half width is refused")
    void nonPositiveHalfWidthIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> WeaponTracerGeometry.build(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, 0.0));
        assertThrows(IllegalArgumentException.class, () -> WeaponTracerGeometry.build(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, -1.0));
    }

    // ------------------------------------------------------------------
    // Issue #149: layered geometry.
    // ------------------------------------------------------------------

    @Test
    @DisplayName("the layered build gives the core and the glow the style's own half widths")
    void layeredBuildUsesTheStyleHalfWidths() {
        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, WeaponTracerGeometry.ORIGIN);

        assertEquals(BEAM.coreHalfWidthMetres(), layered.core().right().length(), EPSILON);
        assertEquals(BEAM.glowHalfWidthMetres(), layered.glow().right().length(), EPSILON);
        assertTrue(
                layered.core().right().length() < layered.glow().right().length(),
                "the core must be the narrower ribbon");
    }

    @Test
    @DisplayName("the core and the glow share one centreline, so the core sits inside the glow")
    void coreAndGlowShareOneCentreline() {
        Matrix4d transform = new Matrix4d()
                .translate(120.0, -40.0, 8.0)
                .rotate(new Quaterniond().rotateXYZ(0.3, -1.1, 0.7));

        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                transform, ORIGIN_MODEL, ENDPOINT_MODEL, SPINAL, WeaponTracerGeometry.ORIGIN);

        assertEquals(layered.core().origin(), layered.glow().origin());
        assertEquals(layered.core().endpoint(), layered.glow().endpoint());
        Vector3d coreDir = new Vector3d(layered.core().right()).normalize();
        Vector3d glowDir = new Vector3d(layered.glow().right()).normalize();
        assertEquals(1.0, coreDir.dot(glowDir), EPSILON, "both ribbons share one perpendicular");
    }

    @Test
    @DisplayName("the muzzle flash sits on the mount and the impact flash sits on the endpoint")
    void flashesSitOnTheRealFiringPointAndEndpoint() {
        Vector3d viewpoint = new Vector3d(3.0, -2.0, 11.0);

        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, viewpoint);

        assertEquals(layered.core().origin(), layered.muzzleFlash().centre());
        assertEquals(layered.core().endpoint(), layered.impactFlash().centre());
    }

    @Test
    @DisplayName("a flash is camera-facing: its plane is square to the line from the viewpoint")
    void flashesAreCameraFacing() {
        Vector3d viewpoint = new Vector3d(5.0, 7.0, -13.0);

        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, viewpoint);

        for (WeaponTracerGeometry.Billboard flash :
                List.of(layered.muzzleFlash(), layered.impactFlash())) {
            Vector3d toFlash = new Vector3d(flash.centre()).normalize();
            assertEquals(0.0, toFlash.dot(flash.right()), EPSILON, "right faces the viewer");
            assertEquals(0.0, toFlash.dot(flash.up()), EPSILON, "up faces the viewer");
            assertEquals(0.0, flash.right().dot(flash.up()), EPSILON, "the basis is orthogonal");
        }
    }

    @Test
    @DisplayName("each flash is sized by its own half size from the style")
    void flashesAreSizedByTheStyle() {
        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, SPINAL, new Vector3d(0.0, 0.0, -50.0));

        assertEquals(
                SPINAL.muzzleFlashHalfSizeMetres(), layered.muzzleFlash().right().length(), EPSILON);
        assertEquals(
                SPINAL.muzzleFlashHalfSizeMetres(), layered.muzzleFlash().up().length(), EPSILON);
        assertEquals(
                SPINAL.impactFlashHalfSizeMetres(), layered.impactFlash().right().length(), EPSILON);
        assertEquals(
                SPINAL.impactFlashHalfSizeMetres(), layered.impactFlash().up().length(), EPSILON);
    }

    @Test
    @DisplayName("a spinal discharge is built heavier than a turret discharge from the same shot")
    void spinalGeometryIsHeavierThanBeamGeometry() {
        WeaponTracerGeometry.Layered turret = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, WeaponTracerGeometry.ORIGIN);
        WeaponTracerGeometry.Layered spinal = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, SPINAL, WeaponTracerGeometry.ORIGIN);

        assertTrue(spinal.core().right().length() > turret.core().right().length());
        assertTrue(spinal.glow().right().length() > turret.glow().right().length());
        assertTrue(
                spinal.muzzleFlash().right().length() > turret.muzzleFlash().right().length());
    }

    @Test
    @DisplayName("a translated ship carries the whole layered effect with it")
    void translationCarriesEveryLayer() {
        Matrix4d transform = new Matrix4d().translate(500.0, 70.0, -250.0);

        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                transform, ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, WeaponTracerGeometry.ORIGIN);

        assertEquals(new Vector3d(500.0, 70.0, -250.0), layered.core().origin());
        assertEquals(new Vector3d(510.0, 70.0, -250.0), layered.core().endpoint());
        assertEquals(new Vector3d(500.0, 70.0, -250.0), layered.muzzleFlash().centre());
        assertEquals(new Vector3d(510.0, 70.0, -250.0), layered.impactFlash().centre());
    }

    @Test
    @DisplayName("a rotated ship rotates the whole layered effect and keeps the beam length")
    void rotationCarriesEveryLayer() {
        Matrix4d transform = new Matrix4d().rotate(new Quaterniond().rotateY(Math.PI / 2.0));

        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                transform, ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, WeaponTracerGeometry.ORIGIN);

        assertEquals(0.0, layered.core().origin().length(), EPSILON);
        assertEquals(10.0, layered.core().endpoint().length(), EPSILON);
        assertEquals(
                0.0, layered.core().endpoint().x(), EPSILON, "a quarter turn takes +x off the x axis");
        assertEquals(layered.core().endpoint(), layered.impactFlash().centre());
    }

    @Test
    @DisplayName("a simultaneously translated and rotated ship keeps every layer welded to the hull")
    void translatedAndRotatedCarriesEveryLayer() {
        Matrix4d transform = new Matrix4d()
                .translate(1_000_000.0, 64.0, -500_000.0)
                .rotate(new Quaterniond().rotateXYZ(0.4, 1.3, -0.9));
        Vector3d expectedOrigin =
                transform.transformPosition(new Vector3d(0.0, 0.0, 0.0), new Vector3d());
        Vector3d expectedEndpoint =
                transform.transformPosition(new Vector3d(10.0, 0.0, 0.0), new Vector3d());

        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                transform, ORIGIN_MODEL, ENDPOINT_MODEL, SPINAL, WeaponTracerGeometry.ORIGIN);

        assertEquals(0.0, new Vector3d(expectedOrigin).sub(layered.core().origin()).length(), 1.0e-6);
        assertEquals(
                0.0, new Vector3d(expectedEndpoint).sub(layered.core().endpoint()).length(), 1.0e-6);
        assertEquals(
                0.0, new Vector3d(expectedOrigin).sub(layered.muzzleFlash().centre()).length(), 1.0e-6);
        assertEquals(
                0.0,
                new Vector3d(expectedEndpoint).sub(layered.impactFlash().centre()).length(),
                1.0e-6);
        assertEquals(
                10.0,
                new Vector3d(layered.core().endpoint()).sub(layered.core().origin()).length(),
                1.0e-6);
    }

    @Test
    @DisplayName("a flash sitting exactly on the viewpoint still gets a usable, sized basis")
    void flashOnTheViewpointIsNotDegenerate() {
        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, WeaponTracerGeometry.ORIGIN);

        WeaponTracerGeometry.Billboard muzzle = layered.muzzleFlash();
        assertEquals(new Vector3d(0.0, 0.0, 0.0), muzzle.centre());
        assertEquals(BEAM.muzzleFlashHalfSizeMetres(), muzzle.right().length(), EPSILON);
        assertEquals(BEAM.muzzleFlashHalfSizeMetres(), muzzle.up().length(), EPSILON);
        assertEquals(0.0, muzzle.right().dot(muzzle.up()), EPSILON);
    }

    @Test
    @DisplayName("a zero-length layered shot is still drawable rather than refused")
    void zeroLengthLayeredShotIsDrawable() {
        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ORIGIN_MODEL, BEAM, new Vector3d(0.0, 0.0, -9.0));

        assertEquals(layered.core().origin(), layered.core().endpoint());
        assertEquals(BEAM.coreHalfWidthMetres(), layered.core().right().length(), EPSILON);
        assertEquals(4, layered.quads(WeaponBeamDetail.FULL).size());
    }

    @Test
    @DisplayName("the billboard corners are the centre offset by +/- right and +/- up")
    void billboardCornersOffsetByTheBasis() {
        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, new Vector3d(0.0, 0.0, -30.0));
        WeaponTracerGeometry.Billboard flash = layered.impactFlash();

        Vector3d centre = flash.centre();
        Vector3d right = flash.right();
        Vector3d up = flash.up();
        assertEquals(new Vector3d(centre).sub(right).sub(up), flash.bottomLeft());
        assertEquals(new Vector3d(centre).add(right).sub(up), flash.bottomRight());
        assertEquals(new Vector3d(centre).add(right).add(up), flash.topRight());
        assertEquals(new Vector3d(centre).sub(right).add(up), flash.topLeft());
    }

    // ------------------------------------------------------------------
    // Issue #149: level of detail and the per-frame budget.
    // ------------------------------------------------------------------

    @Test
    @DisplayName("FULL detail emits the core, the glow, and both flashes, in back-to-front order")
    void fullDetailEmitsEveryLayer() {
        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, new Vector3d(0.0, 0.0, -20.0));

        List<WeaponTracerGeometry.Quad> quads = layered.quads(WeaponBeamDetail.FULL);

        assertEquals(4, quads.size());
        assertEquals(WeaponTracerGeometry.Layer.GLOW, quads.get(0).layer());
        assertEquals(WeaponTracerGeometry.Layer.CORE, quads.get(1).layer());
        assertEquals(WeaponTracerGeometry.Layer.MUZZLE_FLASH, quads.get(2).layer());
        assertEquals(WeaponTracerGeometry.Layer.IMPACT_FLASH, quads.get(3).layer());
    }

    @Test
    @DisplayName("CORE_ONLY detail degrades to the single core quad")
    void coreOnlyDetailEmitsOneQuad() {
        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, new Vector3d(0.0, 0.0, -20.0));

        List<WeaponTracerGeometry.Quad> quads = layered.quads(WeaponBeamDetail.CORE_ONLY);

        assertEquals(1, quads.size());
        assertEquals(WeaponTracerGeometry.Layer.CORE, quads.get(0).layer());
    }

    @Test
    @DisplayName("CULLED detail emits nothing at all")
    void culledDetailEmitsNothing() {
        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, new Vector3d(0.0, 0.0, -20.0));

        assertTrue(layered.quads(WeaponBeamDetail.CULLED).isEmpty());
    }

    @Test
    @DisplayName("a ribbon quad's corners follow the ribbon, not the billboard basis")
    void ribbonQuadCornersFollowTheRibbon() {
        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, new Vector3d(0.0, 0.0, -20.0));

        WeaponTracerGeometry.Quad core = layered.quads(WeaponBeamDetail.CORE_ONLY).get(0);

        assertEquals(layered.core().originLeft(), core.a());
        assertEquals(layered.core().originRight(), core.b());
        assertEquals(layered.core().endpointRight(), core.c());
        assertEquals(layered.core().endpointLeft(), core.d());
    }

    @Test
    @DisplayName("a full live set at the cap stays inside the per-frame quad budget")
    void aFullLiveSetStaysInsideTheQuadBudget() {
        int quads = 0;
        for (int tracer = 0; tracer < WeaponTracerStyle.MAX_ACTIVE_TRACERS; tracer++) {
            WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                    new Matrix4d().translate(tracer * 3.0, 0.0, 0.0),
                    ORIGIN_MODEL,
                    ENDPOINT_MODEL,
                    SPINAL,
                    new Vector3d(0.0, 0.0, -20.0));
            quads += layered.quads(WeaponBeamDetail.FULL).size();
        }

        assertEquals(
                WeaponTracerStyle.MAX_ACTIVE_TRACERS * WeaponTracerStyle.QUADS_PER_TRACER, quads);
        assertTrue(
                quads <= WeaponTracerStyle.MAX_QUADS_PER_FRAME,
                "a client with every tracer slot full must still fit the budget");
    }

    @Test
    @DisplayName("distance culling drops the far half of a full live set to nothing")
    void distantTracersAreCulledEntirely() {
        WeaponBeamDetail near = WeaponBeamDetail.select(
                1.0, BEAM.lodCoreOnlyMetres(), WeaponTracerStyle.MAX_LOD_CORE_ONLY_METRES);
        WeaponBeamDetail far = WeaponBeamDetail.select(
                BEAM.lodCoreOnlyMetres() + 1.0,
                BEAM.lodCoreOnlyMetres(),
                WeaponTracerStyle.MAX_LOD_CORE_ONLY_METRES);
        WeaponBeamDetail beyond = WeaponBeamDetail.select(
                WeaponTracerStyle.MAX_LOD_CORE_ONLY_METRES + 1.0,
                BEAM.lodCoreOnlyMetres(),
                WeaponTracerStyle.MAX_LOD_CORE_ONLY_METRES);
        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, new Vector3d(0.0, 0.0, -20.0));

        assertEquals(4, layered.quads(near).size());
        assertEquals(1, layered.quads(far).size());
        assertEquals(0, layered.quads(beyond).size());
        assertNotEquals(near, far);
    }

    @Test
    @DisplayName("the layered build refuses a null transform, point, style, or viewpoint")
    void layeredBuildRefusesNulls() {
        assertThrows(NullPointerException.class, () -> WeaponTracerGeometry.buildLayered(
                null, ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, WeaponTracerGeometry.ORIGIN));
        assertThrows(NullPointerException.class, () -> WeaponTracerGeometry.buildLayered(
                new Matrix4d(), null, ENDPOINT_MODEL, BEAM, WeaponTracerGeometry.ORIGIN));
        assertThrows(NullPointerException.class, () -> WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, null, BEAM, WeaponTracerGeometry.ORIGIN));
        assertThrows(NullPointerException.class, () -> WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, null, WeaponTracerGeometry.ORIGIN));
        assertThrows(NullPointerException.class, () -> WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, null));
    }

    @Test
    @DisplayName("quads refuses a null detail level rather than guessing one")
    void quadsRefusesANullDetail() {
        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, WeaponTracerGeometry.ORIGIN);

        assertThrows(NullPointerException.class, () -> layered.quads(null));
    }
}
