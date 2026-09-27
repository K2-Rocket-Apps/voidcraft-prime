package dev.voidcraft.adapter.vs.client.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
        assertEquals(WeaponTracerStyle.QUADS_PER_TRACER, layered.quads(WeaponBeamDetail.FULL, true).size());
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
    @DisplayName("FULL detail emits the halo and glow as feathered halves, the core, and both flashes, "
            + "in back-to-front order")
    void fullDetailEmitsEveryLayer() {
        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, new Vector3d(0.0, 0.0, -20.0));

        List<WeaponTracerGeometry.Quad> quads = layered.quads(WeaponBeamDetail.FULL, true);

        assertEquals(7, quads.size());
        assertEquals(WeaponTracerGeometry.Layer.HALO, quads.get(0).layer());
        assertEquals(WeaponTracerGeometry.Layer.HALO, quads.get(1).layer());
        assertEquals(WeaponTracerGeometry.Layer.GLOW, quads.get(2).layer());
        assertEquals(WeaponTracerGeometry.Layer.GLOW, quads.get(3).layer());
        assertEquals(WeaponTracerGeometry.Layer.CORE, quads.get(4).layer());
        assertEquals(WeaponTracerGeometry.Layer.MUZZLE_FLASH, quads.get(5).layer());
        assertEquals(WeaponTracerGeometry.Layer.IMPACT_FLASH, quads.get(6).layer());
        for (int i = 0; i < 4; i++) {
            assertTrue(quads.get(i).feathered(), "the halo and glow have no hard edge: " + i);
        }
        assertFalse(quads.get(4).feathered(), "the core is a crisp line");
    }

    @Test
    @DisplayName("a feathered half runs from the beam's centreline to one edge of its layer")
    void featheredHalvesSpanCentreToEdge() {
        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, SPINAL, new Vector3d(0.0, 0.0, -20.0));
        List<WeaponTracerGeometry.Quad> quads = layered.quads(WeaponBeamDetail.FULL, true);
        WeaponTracerGeometry.Quad left = quads.get(2);
        WeaponTracerGeometry.Quad right = quads.get(3);
        assertEquals(layered.glow().endpoint(), left.a());
        assertEquals(layered.glow().origin(), left.b());
        assertEquals(layered.glow().originLeft(), left.c());
        assertEquals(layered.glow().endpointLeft(), left.d());
        assertEquals(layered.glow().origin(), right.a());
        assertEquals(layered.glow().endpoint(), right.b());
        assertEquals(layered.glow().endpointRight(), right.c());
        assertEquals(layered.glow().originRight(), right.d());
        assertEquals(SPINAL.haloHalfWidthMetres(), layered.halo().right().length(), EPSILON);
    }

    @Test
    @DisplayName("CORE_ONLY detail degrades to the single far-field quad")
    void coreOnlyDetailEmitsOneQuad() {
        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, new Vector3d(0.0, 0.0, -20.0));

        List<WeaponTracerGeometry.Quad> quads = layered.quads(WeaponBeamDetail.CORE_ONLY, true);

        assertEquals(1, quads.size());
        assertEquals(
                WeaponTracerGeometry.Layer.DISTANT, quads.get(0).layer(),
                "the far-field ribbon is its own layer, so the renderer can colour it as the beam "
                        + "rather than as the white core it is not");
    }

    @Test
    @DisplayName("CULLED detail emits nothing at all")
    void culledDetailEmitsNothing() {
        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, new Vector3d(0.0, 0.0, -20.0));

        assertTrue(layered.quads(WeaponBeamDetail.CULLED, true).isEmpty());
    }

    @Test
    @DisplayName("a ribbon quad's corners follow the ribbon, not the billboard basis")
    void ribbonQuadCornersFollowTheRibbon() {
        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, new Vector3d(0.0, 0.0, -20.0));

        WeaponTracerGeometry.Quad near = layered.quads(WeaponBeamDetail.FULL, true).get(4);
        WeaponTracerGeometry.Quad far = layered.quads(WeaponBeamDetail.CORE_ONLY, true).get(0);

        assertEquals(WeaponTracerGeometry.Layer.CORE, near.layer());
        assertEquals(layered.core().originLeft(), near.a());
        assertEquals(layered.core().endpointLeft(), near.b());
        assertEquals(layered.core().endpointRight(), near.c());
        assertEquals(layered.core().originRight(), near.d());
        // At CORE_ONLY it is the wider far-field ribbon that is drawn, not the thin core.
        assertEquals(WeaponTracerGeometry.Layer.DISTANT, far.layer());
        assertEquals(layered.distant().originLeft(), far.a());
        assertEquals(layered.distant().originRight(), far.d());
    }

    @Test
    @DisplayName("a ribbon is widened across the line of sight, so it cannot collapse edge-on")
    void ribbonIsWidenedAcrossTheLineOfSight() {
        // The first cut widened every ribbon along beam x world-up, which put the whole quad in a
        // horizontal plane: a viewer level with a horizontal beam saw it edge-on and it thinned to
        // a stipple of sub-pixel slivers. Screenshots of a real client are what caught it.
        Matrix4d transform = new Matrix4d()
                .translate(20.0, 5.0, -9.0)
                .rotate(new Quaterniond().rotateXYZ(0.2, 0.9, -0.4));
        Vector3d viewpoint = new Vector3d(4.0, -7.0, 13.0);

        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                transform, ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, viewpoint);

        Vector3d right = new Vector3d(layered.core().right()).normalize();
        Vector3d beamDirection = new Vector3d(layered.core().endpoint())
                .sub(layered.core().origin()).normalize();
        Vector3d lineOfSight = new Vector3d(layered.core().origin())
                .add(layered.core().endpoint()).mul(0.5).normalize();

        assertEquals(0.0, right.dot(beamDirection), EPSILON, "the width is across the beam");
        assertEquals(
                0.0, right.dot(lineOfSight), EPSILON,
                "and across the line of sight, which is what keeps the quad facing the viewer");
    }

    @Test
    @DisplayName("the ribbon is face-on from above, from below, and from the side alike")
    void ribbonFacesEveryQuarter() {
        // Every viewpoint here is off the plane the beam and world-up span, which is what makes the
        // case discriminating: a viewpoint with the beam's own z would have the old world-up cross
        // land perpendicular to the line of sight by luck, and pass while pinning nothing.
        for (Vector3d viewpoint : List.of(
                new Vector3d(5.0, 30.0, 12.0),
                new Vector3d(5.0, -30.0, -9.0),
                new Vector3d(5.0, 0.0, 30.0),
                new Vector3d(0.5, 0.2, 4.0))) {
            WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                    new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, SPINAL, viewpoint);

            Vector3d right = new Vector3d(layered.glow().right()).normalize();
            Vector3d lineOfSight = new Vector3d(layered.glow().origin())
                    .add(layered.glow().endpoint()).mul(0.5).normalize();

            assertEquals(
                    0.0, right.dot(lineOfSight), EPSILON,
                    "a ribbon seen from " + viewpoint + " must still present its face");
        }
    }

    @Test
    @DisplayName("a beam fired straight down the line of sight still has a drawable ribbon")
    void beamAlongTheLineOfSightIsStillDrawable() {
        // Beam direction and line of sight are the same vector here, so the camera-facing cross is
        // degenerate and the fixed basis has to take over. A NaN here would reach a vertex buffer.
        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), new ModelPoint(10.0, 0.0, 0.0), new ModelPoint(30.0, 0.0, 0.0),
                BEAM, WeaponTracerGeometry.ORIGIN);

        Vector3d right = layered.core().right();
        assertTrue(
                Double.isFinite(right.x) && Double.isFinite(right.y) && Double.isFinite(right.z),
                "a degenerate cross must not reach a renderer as NaN");
        assertEquals(BEAM.coreHalfWidthMetres(), right.length(), EPSILON);
        Vector3d beamDirection = new Vector3d(layered.core().endpoint())
                .sub(layered.core().origin()).normalize();
        assertEquals(
                0.0, new Vector3d(right).normalize().dot(beamDirection), EPSILON,
                "the fallback is still perpendicular to the beam");
    }

    @Test
    @DisplayName("the far-field ribbon keeps the mount's own colour, so a kind still reads at range")
    void theFarFieldRibbonKeepsTheMountColour() {
        // Before Issue #149 a distant shot was one ribbon in the kind's own colour. Layering kept
        // that ribbon's width but handed it the near-white core colour, which made a distant
        // spinal and a distant turret the same white line: the one thing the LOD fallback must not
        // do is delete the difference the issue asks a screenshot to judge.
        assertEquals(
                BEAM.glowColorArgb(), WeaponTracerGeometry.Layer.DISTANT.colorArgb(BEAM),
                "the far-field ribbon is the pre-layering beam in colour as well as in width");
        assertEquals(
                SPINAL.glowColorArgb(), WeaponTracerGeometry.Layer.DISTANT.colorArgb(SPINAL));
        assertNotEquals(
                WeaponTracerGeometry.Layer.DISTANT.colorArgb(BEAM),
                WeaponTracerGeometry.Layer.DISTANT.colorArgb(SPINAL),
                "two kinds told apart by colour up close must still be told apart at range");
        assertNotEquals(
                BEAM.coreColorArgb(), WeaponTracerGeometry.Layer.DISTANT.colorArgb(BEAM),
                "a near-white far-field ribbon is the defect this pins against");
    }

    @Test
    @DisplayName("every layer names its own colour and its own clock")
    void everyLayerNamesItsColourAndClock() {
        // The renderer holds no colour table of its own: it asks the layer. That is what makes the
        // mapping testable at all, since nothing about a GL buffer is.
        assertEquals(BEAM.coreColorArgb(), WeaponTracerGeometry.Layer.CORE.colorArgb(BEAM));
        assertEquals(BEAM.glowColorArgb(), WeaponTracerGeometry.Layer.GLOW.colorArgb(BEAM));
        assertEquals(
                BEAM.glowColorArgb(), WeaponTracerGeometry.Layer.MUZZLE_FLASH.colorArgb(BEAM));
        assertEquals(
                BEAM.glowColorArgb(), WeaponTracerGeometry.Layer.IMPACT_FLASH.colorArgb(BEAM));

        assertEquals(BEAM.coreAlphaScale(), WeaponTracerGeometry.Layer.CORE.alphaScale(BEAM), EPSILON);
        assertEquals(BEAM.glowAlphaScale(), WeaponTracerGeometry.Layer.GLOW.alphaScale(BEAM), EPSILON);
        assertEquals(
                BEAM.distantAlphaScale(), WeaponTracerGeometry.Layer.DISTANT.alphaScale(BEAM),
                EPSILON);

        assertFalse(WeaponTracerGeometry.Layer.CORE.fadesOnTheFlashClock());
        assertFalse(WeaponTracerGeometry.Layer.GLOW.fadesOnTheFlashClock());
        assertFalse(
                WeaponTracerGeometry.Layer.DISTANT.fadesOnTheFlashClock(),
                "the far-field ribbon is a beam, and fades on the beam's clock");
        assertTrue(WeaponTracerGeometry.Layer.MUZZLE_FLASH.fadesOnTheFlashClock());
        assertTrue(WeaponTracerGeometry.Layer.IMPACT_FLASH.fadesOnTheFlashClock());
    }

    @Test
    @DisplayName("a layer refuses a null style rather than colouring a quad from nothing")
    void aLayerRefusesANullStyle() {
        for (WeaponTracerGeometry.Layer layer : WeaponTracerGeometry.Layer.values()) {
            assertThrows(NullPointerException.class, () -> layer.colorArgb(null));
            assertThrows(NullPointerException.class, () -> layer.alphaScale(null));
        }
    }

    @Test
    @DisplayName("a ribbon quad's face points at the viewer, not away from it")
    void ribbonQuadFacesTheViewer() {
        // Once the perpendicular became beam x lineOfSight, the winding stopped being
        // camera-independent: origin-first gave a normal pointing away from the camera at every
        // viewpoint. Culling is off for this pass, so this pins intent rather than pixels.
        for (Vector3d viewpoint : List.of(
                new Vector3d(5.0, 30.0, 12.0),
                new Vector3d(-14.0, -3.0, 7.0),
                new Vector3d(5.0, 0.0, 30.0))) {
            WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                    new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, SPINAL, viewpoint);

            for (WeaponTracerGeometry.Quad quad : layered.quads(WeaponBeamDetail.FULL, true)) {
                Vector3d normal = new Vector3d(quad.b()).sub(quad.a())
                        .cross(new Vector3d(quad.c()).sub(quad.b()));
                // Every coordinate is viewpoint-relative, so the way back to the viewer from a
                // corner is that corner negated.
                Vector3d towardsViewer = new Vector3d(quad.a()).negate();
                assertTrue(
                        normal.dot(towardsViewer) > 0.0,
                        quad.layer() + " seen from " + viewpoint + " must present its front face");
            }
        }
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
            quads += layered.quads(WeaponBeamDetail.FULL, true).size();
        }

        assertEquals(
                WeaponTracerStyle.MAX_ACTIVE_TRACERS * WeaponTracerStyle.QUADS_PER_TRACER, quads);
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

        assertEquals(WeaponTracerStyle.QUADS_PER_TRACER, layered.quads(near, true).size());
        assertEquals(1, layered.quads(far, true).size());
        assertEquals(0, layered.quads(beyond, true).size());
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

        assertThrows(NullPointerException.class, () -> layered.quads(null, true));
    }

    @Test
    @DisplayName("every layer is measured from the viewpoint, not from the world origin")
    void everyLayerIsMeasuredFromTheViewpoint() {
        // The reason this class exists: a ship a few hundred thousand blocks out must hand the
        // renderer camera-relative doubles, because the renderer's next act is a cast to float.
        // Asserting absolute coordinates under a NON-ZERO viewpoint is the only thing that pins it;
        // every other layered case here passes ORIGIN, which makes the subtraction a no-op.
        Matrix4d transform = new Matrix4d().translate(1_000_000.0, 64.0, -500_000.0);
        Vector3d viewpoint = new Vector3d(1_000_003.0, 60.0, -500_002.0);

        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                transform, ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, viewpoint);

        assertEquals(new Vector3d(-3.0, 4.0, 2.0), layered.core().origin());
        assertEquals(new Vector3d(7.0, 4.0, 2.0), layered.core().endpoint());
        assertEquals(new Vector3d(-3.0, 4.0, 2.0), layered.glow().origin());
        assertEquals(new Vector3d(-3.0, 4.0, 2.0), layered.distant().origin());
        assertEquals(new Vector3d(-3.0, 4.0, 2.0), layered.muzzleFlash().centre());
        assertEquals(new Vector3d(7.0, 4.0, 2.0), layered.impactFlash().centre());
    }

    @Test
    @DisplayName("the far-field ribbon is the mean of the core and the glow, for each kind")
    void farFieldRibbonIsThePreLayeringWidth() {
        WeaponTracerGeometry.Layered turret = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, WeaponTracerGeometry.ORIGIN);
        WeaponTracerGeometry.Layered spinal = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, SPINAL, WeaponTracerGeometry.ORIGIN);

        assertEquals((BEAM.coreHalfWidthMetres() + BEAM.glowHalfWidthMetres()) / 2.0,
                turret.distant().right().length(), EPSILON);
        assertEquals((SPINAL.coreHalfWidthMetres() + SPINAL.glowHalfWidthMetres()) / 2.0,
                spinal.distant().right().length(), EPSILON);
        assertTrue(
                turret.distant().right().length() > turret.core().right().length(),
                "the far-field ribbon must be wider than the bare core it replaces");
    }

    @Test
    @DisplayName("a miss draws no impact flash, so nothing blooms in empty space")
    void aMissDrawsNoImpactFlash() {
        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, new Vector3d(0.0, 0.0, -20.0));

        List<WeaponTracerGeometry.Quad> miss = layered.quads(WeaponBeamDetail.FULL, false);

        assertEquals(WeaponTracerStyle.QUADS_PER_TRACER - 1, miss.size());
        assertEquals(WeaponTracerGeometry.Layer.CORE, miss.get(4).layer());
        assertEquals(WeaponTracerGeometry.Layer.MUZZLE_FLASH, miss.get(5).layer());
        assertTrue(
                miss.stream().noneMatch(
                        q -> q.layer() == WeaponTracerGeometry.Layer.IMPACT_FLASH),
                "a shot that hit nothing must not draw a flash where it hit nothing");
    }

    @Test
    @DisplayName("a miss still keeps its muzzle flash, which happened whatever the shot hit")
    void aMissKeepsItsMuzzleFlash() {
        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, SPINAL, new Vector3d(0.0, 0.0, -20.0));

        assertTrue(layered.quads(WeaponBeamDetail.FULL, false).stream().anyMatch(
                q -> q.layer() == WeaponTracerGeometry.Layer.MUZZLE_FLASH));
    }

    @Test
    @DisplayName("the far-field fallback is one quad whether the shot hit or missed")
    void farFieldFallbackIgnoresTheHitFlag() {
        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, new Vector3d(0.0, 0.0, -20.0));

        assertEquals(1, layered.quads(WeaponBeamDetail.CORE_ONLY, true).size());
        assertEquals(1, layered.quads(WeaponBeamDetail.CORE_ONLY, false).size());
    }

    @Test
    @DisplayName("a flash quad is wound so its own face points back at the viewer")
    void flashQuadFacesTheViewer() {
        Vector3d viewpoint = new Vector3d(4.0, -6.0, 15.0);
        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, viewpoint);

        for (WeaponTracerGeometry.Quad quad : layered.quads(WeaponBeamDetail.FULL, true)) {
            if (quad.layer() != WeaponTracerGeometry.Layer.MUZZLE_FLASH
                    && quad.layer() != WeaponTracerGeometry.Layer.IMPACT_FLASH) {
                continue;
            }
            Vector3d faceNormal = new Vector3d(quad.b()).sub(quad.a())
                    .cross(new Vector3d(quad.c()).sub(quad.b()));
            Vector3d centreToViewer = new Vector3d(quad.a()).add(quad.c()).mul(0.5).negate();
            assertTrue(
                    faceNormal.dot(centreToViewer) > 0.0,
                    quad.layer() + " must not be wound back-to-front");
        }
    }

    // ------------------------------------------------------------------
    // Issue #187: the far-field ribbon's screen-space floor.
    // ------------------------------------------------------------------

    /** The vertical field of view {@code verification/issue-149-beam-vfx} was captured at. */
    private static final double REFERENCE_FOV_DEGREES = 70.0;

    /** {@code m11} of a standard perspective projection at {@link #REFERENCE_FOV_DEGREES}. */
    private static final double REFERENCE_PROJECTION_SCALE =
            1.0 / Math.tan(Math.toRadians(REFERENCE_FOV_DEGREES) / 2.0);

    /** The framebuffer height {@code verification/issue-149-beam-vfx} was captured at. */
    private static final int REFERENCE_HEIGHT_PIXELS = 720;

    private static WeaponTracerGeometry.ScreenSpaceFloor referenceFloor() {
        return new WeaponTracerGeometry.ScreenSpaceFloor(
                REFERENCE_PROJECTION_SCALE, REFERENCE_HEIGHT_PIXELS,
                WeaponTracerStyle.MIN_DISTANT_RIBBON_HALF_WIDTH_PIXELS);
    }

    /** The apparent half width, in pixels, of a world half width at a reference-config range. */
    private static double halfWidthPixels(double halfWidthMetres, double distanceMetres) {
        return halfWidthMetres * REFERENCE_PROJECTION_SCALE * REFERENCE_HEIGHT_PIXELS
                / (2.0 * distanceMetres);
    }

    @Test
    @DisplayName("a screen-space floor refuses a non-positive projection scale, viewport, or pixel floor")
    void screenSpaceFloorRefusesNonPositiveInputs() {
        assertThrows(IllegalArgumentException.class,
                () -> new WeaponTracerGeometry.ScreenSpaceFloor(0.0, 720, 1.0));
        assertThrows(IllegalArgumentException.class,
                () -> new WeaponTracerGeometry.ScreenSpaceFloor(-1.4, 720, 1.0));
        assertThrows(IllegalArgumentException.class,
                () -> new WeaponTracerGeometry.ScreenSpaceFloor(Double.NaN, 720, 1.0));
        assertThrows(IllegalArgumentException.class,
                () -> new WeaponTracerGeometry.ScreenSpaceFloor(1.4, 0, 1.0));
        assertThrows(IllegalArgumentException.class,
                () -> new WeaponTracerGeometry.ScreenSpaceFloor(1.4, -720, 1.0));
        assertThrows(IllegalArgumentException.class,
                () -> new WeaponTracerGeometry.ScreenSpaceFloor(1.4, 720, 0.0));
        assertThrows(IllegalArgumentException.class,
                () -> new WeaponTracerGeometry.ScreenSpaceFloor(1.4, 720, Double.POSITIVE_INFINITY));
    }

    @Test
    @DisplayName("minHalfWidthMetres inverts the projection: the width it returns projects back "
            + "to exactly the pixel floor")
    void minHalfWidthMetresInvertsTheProjection() {
        WeaponTracerGeometry.ScreenSpaceFloor floor = referenceFloor();
        for (double distance : new double[] {10.0, 48.0, 120.0, 192.0, 1000.0}) {
            double metres = floor.minHalfWidthMetres(distance);
            assertEquals(
                    WeaponTracerStyle.MIN_DISTANT_RIBBON_HALF_WIDTH_PIXELS,
                    halfWidthPixels(metres, distance), 1.0e-9,
                    "the returned half width must project back to the pixel floor at " + distance);
        }
    }

    @Test
    @DisplayName("minHalfWidthMetres never divides by zero, at zero range or closer")
    void minHalfWidthMetresHandlesDegenerateRanges() {
        WeaponTracerGeometry.ScreenSpaceFloor floor = referenceFloor();
        for (double distance : new double[] {0.0, -5.0, Double.NaN, Double.NEGATIVE_INFINITY}) {
            double metres = floor.minHalfWidthMetres(distance);
            assertTrue(Double.isFinite(metres) && metres > 0.0, "distance " + distance + " gave " + metres);
        }
    }

    @Test
    @DisplayName("with no floor, buildLayered draws the far-field ribbon at exactly the style's own width")
    void noFloorLeavesTheFarFieldRibbonUnwidened() {
        WeaponTracerGeometry.Layered withoutOverload = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, new Vector3d(0.0, 0.0, -200.0));
        WeaponTracerGeometry.Layered withNullFloor = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, BEAM, new Vector3d(0.0, 0.0, -200.0),
                null);

        assertEquals(BEAM.distantHalfWidthMetres(), withoutOverload.distant().right().length(), EPSILON);
        assertEquals(
                withoutOverload.distant().right().length(),
                withNullFloor.distant().right().length(), EPSILON,
                "the five-argument overload must be exactly the six-argument one with a null floor");
    }

    @Test
    @DisplayName("a floor that the natural width already clears leaves the far-field ribbon alone")
    void floorBelowTheNaturalWidthDoesNotWiden() {
        // At 10m a turret's natural 6cm far-field half width already projects to well over the 1px
        // floor — the crossover for BEAM is around 31m, comfortably below its own 48m level-of-detail
        // threshold, which is exactly why the floor is what fixes the far range rather than the near
        // one. This test pins the formula below that crossover; no in-game frame reaches it, because
        // the far-field ribbon is never drawn before 48m.
        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, new ModelPoint(10.0, 0.0, 0.0), BEAM,
                WeaponTracerGeometry.ORIGIN, referenceFloor());

        assertEquals(BEAM.distantHalfWidthMetres(), layered.distant().right().length(), EPSILON);
    }

    @Test
    @DisplayName("a floor the natural width cannot clear widens the far-field ribbon to hold it")
    void floorAboveTheNaturalWidthWidensTheRibbon() {
        double distance = 120.0;
        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, new ModelPoint(distance, 0.0, 0.0), BEAM,
                WeaponTracerGeometry.ORIGIN, referenceFloor());

        double widened = layered.distant().right().length();
        assertTrue(widened > BEAM.distantHalfWidthMetres(), "the floor must have widened the ribbon");
        assertEquals(
                WeaponTracerStyle.MIN_DISTANT_RIBBON_HALF_WIDTH_PIXELS, halfWidthPixels(widened, distance),
                1.0e-6, "the widened ribbon must read at exactly the pixel floor, not more");
    }

    @Test
    @DisplayName("the floor is measured from the farther end, so the whole ribbon clears it")
    void floorUsesTheFartherEndOfTheBeam() {
        // The origin sits close to the viewer and the endpoint far away: a floor keyed to the
        // nearer end would under-widen the ribbon at the far tip.
        ModelPoint nearOrigin = new ModelPoint(2.0, 0.0, 0.0);
        ModelPoint farEndpoint = new ModelPoint(180.0, 0.0, 0.0);
        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), nearOrigin, farEndpoint, BEAM, WeaponTracerGeometry.ORIGIN,
                referenceFloor());

        double expected = referenceFloor().minHalfWidthMetres(180.0);
        assertEquals(
                Math.max(BEAM.distantHalfWidthMetres(), expected),
                layered.distant().right().length(), 1.0e-9);
    }

    @Test
    @DisplayName("Measured: at 120m a turret's floored far-field ribbon reads several times wider "
            + "on screen than the unfloored one the evidence showed as a hairline")
    void floorMeasurablyWidensTheHairlineAt120Metres() {
        double distance = 120.0;
        // Measured on the turret style the Issue #149 evidence was captured with (a 3 cm core in a
        // 9 cm glow), kept here as a fixture: the beam presentation upgrade has since widened the
        // shipped turret, but the floor is a mechanism, and this is the case that motivated it.
        WeaponTracerStyle hairline = new WeaponTracerStyle(
                WeaponKind.BEAM, 0.03, 0.09, 0.22, 0.30, 6L, 3L,
                0xFFFFFFFF, 0xFFAEEFFF, 1.0, 0.45, 48.0, 6);
        double beforePixels = halfWidthPixels(hairline.distantHalfWidthMetres(), distance) * 2.0;
        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), ORIGIN_MODEL, new ModelPoint(distance, 0.0, 0.0), hairline,
                WeaponTracerGeometry.ORIGIN, referenceFloor());
        double afterPixels = halfWidthPixels(layered.distant().right().length(), distance) * 2.0;

        // verification/issue-149-beam-vfx's own README: "at 120m a turret's 12cm fallback subtends
        // about one pixel". This pins that starting point before pinning the fix.
        assertEquals(0.514, beforePixels, 0.01, "the pre-#187 width, matching the evidence's own claim");
        assertEquals(2.0, afterPixels, 1.0e-6, "the floored width: the pixel floor, doubled to a full width");
        assertTrue(afterPixels > beforePixels * 3.0, "a several-times-wider line, not a token increase");
    }

    @Test
    @DisplayName("Measured: the floored far-field ribbon never costs more fill than the near-field "
            + "discharge already spends at the range they hand off")
    void floorNeverExceedsTheNearFieldFillBudgetAtTheLodThreshold() {
        for (WeaponTracerStyle style : List.of(BEAM, SPINAL)) {
            double lod = style.lodCoreOnlyMetres();
            WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                    new Matrix4d(), ORIGIN_MODEL, new ModelPoint(lod, 0.0, 0.0), style,
                    WeaponTracerGeometry.ORIGIN, referenceFloor());
            double flooredHalfWidth = layered.distant().right().length();
            // The floored single ribbon must not draw wider than the core and glow together at the
            // very range detail hands off from one to the other, which — since a ribbon's on-screen
            // area falls monotonically with range in both the unfloored (1/d^2) and floored (1/d)
            // regimes, so its worst case is at the nearest range it is ever drawn — bounds the
            // floored ribbon's fill for every legal range out to the interest radius, not only at
            // this threshold. The halo only adds to what full detail spends, so leaving it out keeps
            // the comparison conservative.
            double fullDetailCombinedWidth = style.coreHalfWidthMetres() + style.glowHalfWidthMetres();
            assertTrue(
                    flooredHalfWidth <= fullDetailCombinedWidth,
                    style.kind() + ": floored half width " + flooredHalfWidth
                            + " must not exceed the near-field combined width " + fullDetailCombinedWidth
                            + " at the " + lod + "m hand-off");
        }
    }

    @Test
    @DisplayName("Measured: the floored ribbon's on-screen area falls as range grows, never rises")
    void floorKeepsFillFallingWithRange() {
        // A fixed-length beam (the file's own 10m ORIGIN_MODEL/ENDPOINT_MODEL pair) viewed from a
        // camera placed increasingly far along the perpendicular, so the beam stays roughly
        // side-on — the framing every reference screenshot in verification/issue-149-beam-vfx uses
        // — and each end's range from the camera is close to the sweep distance itself.
        double beamLengthMetres = ENDPOINT_MODEL.x() - ORIGIN_MODEL.x();
        for (WeaponTracerStyle style : List.of(BEAM, SPINAL)) {
            double previousArea = Double.MAX_VALUE;
            // Sorted, because an unsorted scan would compare a farther sample's area against a nearer
            // one's and fail on the nearer one's larger, entirely expected, area; which sweeps are
            // nearer depends on each kind's own threshold.
            double[] sweeps = {style.lodCoreOnlyMetres(), style.lodCoreOnlyMetres() * 1.5, 150.0, 170.0, 192.0};
            java.util.Arrays.sort(sweeps);
            for (double sweep : sweeps) {
                Vector3d viewpoint = new Vector3d(0.0, 0.0, -sweep);
                WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(
                        new Matrix4d(), ORIGIN_MODEL, ENDPOINT_MODEL, style, viewpoint,
                        referenceFloor());
                double rangeMetres = Math.max(
                        layered.core().origin().length(), layered.core().endpoint().length());
                double widthPixels = halfWidthPixels(layered.distant().right().length(), rangeMetres) * 2.0;
                double lengthPixels = halfWidthPixels(beamLengthMetres, rangeMetres);
                double area = widthPixels * lengthPixels;
                assertTrue(
                        area <= previousArea + 1.0e-9,
                        style.kind() + " at " + sweep + "m: area " + area
                                + " rose above the previous, nearer sweep's " + previousArea);
                previousArea = area;
            }
        }
    }

    @Test
    @DisplayName("ADR-0067: a shot from a ship this client does not render is drawn from the server's world span")
    void aWorldSpanIsDrawnThroughTheIdentity() {
        WeaponTracerStyle style = WeaponTracerStyle.beamDefaults();
        Vector3d viewpoint = new Vector3d(10.0, 70.0, 0.0);
        WeaponTracerGeometry.Layered layered = WeaponTracerGeometry.buildLayered(new Matrix4d(),
                new ModelPoint(0.5, 71.5, 3.5), new ModelPoint(0.5, 71.5, 38.0), style, viewpoint, null);
        assertEquals(new Vector3d(-9.5, 1.5, 3.5), layered.core().origin(), "the muzzle, where the server fired from");
        assertEquals(new Vector3d(-9.5, 1.5, 38.0), layered.core().endpoint(),
                "the terminus, where the server resolved the shot to: the beam ends there, not at its reach");
    }

    @Test
    @DisplayName("ADR-0067: at 90 m through a 512x288 viewscreen the near-field layers hold pixel floors")
    void nearFieldLayersHoldAPixelFloorInASmallTarget() {
        WeaponTracerStyle style = WeaponTracerStyle.beamDefaults();
        // A 70-degree vertical field of view, drawn into the viewscreen's 288-pixel-high target.
        double m11 = 1.0 / Math.tan(Math.toRadians(35.0));
        WeaponTracerGeometry.ScreenSpaceFloor viewscreen =
                new WeaponTracerGeometry.ScreenSpaceFloor(
                        m11, 288, WeaponTracerStyle.MIN_DISTANT_RIBBON_HALF_WIDTH_PIXELS);
        Vector3d viewpoint = new Vector3d(0.0, 0.0, 0.0);
        ModelPoint origin = new ModelPoint(0.0, -2.0, 4.0);
        ModelPoint endpoint = new ModelPoint(0.0, -2.0, 94.0);
        WeaponTracerGeometry.Layered floored = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), origin, endpoint, style, viewpoint, viewscreen);
        WeaponTracerGeometry.Layered natural = WeaponTracerGeometry.buildLayered(
                new Matrix4d(), origin, endpoint, style, viewpoint, null);
        double far = new Vector3d(0.0, -2.0, 94.0).length();
        double metresPerPixel = viewscreen.minHalfWidthMetres(far);
        double glowPixels = floored.glow().right().length() / metresPerPixel;
        assertTrue(glowPixels >= WeaponTracerStyle.MIN_GLOW_HALF_WIDTH_PIXELS - 1e-9,
                "the glow is at least " + WeaponTracerStyle.MIN_GLOW_HALF_WIDTH_PIXELS
                        + " px either side at the far end,"
                        + " got " + glowPixels);
        assertTrue(floored.glow().right().length() >= natural.glow().right().length(), "a floor only ever widens");
        double impactPixels = floored.impactFlash().right().length() / metresPerPixel;
        assertTrue(impactPixels >= WeaponTracerStyle.MIN_FLASH_HALF_SIZE_PIXELS - 1e-9, "impact flare " + impactPixels);
        // In a full-height window at the same range the natural glow already exceeds the floor, so
        // nothing changes there: the floor is a property of the target drawn into, not a restyle.
        WeaponTracerGeometry.ScreenSpaceFloor window =
                new WeaponTracerGeometry.ScreenSpaceFloor(
                        m11, 2160, WeaponTracerStyle.MIN_DISTANT_RIBBON_HALF_WIDTH_PIXELS);
        assertEquals(natural.glow().right().length(), WeaponTracerGeometry.buildLayered(
                new Matrix4d(), origin, endpoint, style, viewpoint, window).glow().right().length(), 1e-12);
    }
}
