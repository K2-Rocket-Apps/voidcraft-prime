package dev.voidcraft.client.space;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.model.celestial.BodyPresentation;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.celestial.SpaceLod;
import dev.voidcraft.model.celestial.SurfaceCategory;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/** ADR-0126's pure client pieces: the backdrop, the face maps, eclipses, smoothing, motes and draw order. */
class SpaceVisualsTest {

    private static final CelestialKey EARTH = new CelestialKey("voidcraft", "sol/earth");

    private static BodyPresentation presentation(SurfaceCategory category, int rank) {
        return new BodyPresentation(category, new WorldVector(0, 1, 0), 0.0, 0.0,
                category == SurfaceCategory.STELLAR ? Optional.empty() : Optional.of(new WorldVector(1, 0, 0)), rank,
                0x6FB4FF, 179, 31, 100, 0, 0, 0);
    }

    private static CelestialProjection presented(String path, CelestialKind kind, WorldVector direction,
            double radius, SurfaceCategory category, int rank) {
        return new CelestialProjection(new CelestialKey("voidcraft", path), kind, direction, radius,
                SpaceLod.NEAR_FIELD, kind == CelestialKind.STAR ? SkyAppearance.STAR_YELLOW : SkyAppearance.OCEAN_BLUE,
                Optional.of(presentation(category, rank)));
    }

    @Nested
    @DisplayName("galaxy backdrop")
    class Backdrop {

        @Test
        @DisplayName("the picture is deterministic, faint, and brighter along the band than away from it")
        void deterministicFaintAndBanded() {
            int[] a = GalaxyBackdrop.paint(128, 64, false);
            assertArrayEquals(a, GalaxyBackdrop.paint(128, 64, false));
            int max = 0;
            for (int pixel : a) {
                max = Math.max(max, Math.max((pixel >> 16) & 0xFF, Math.max((pixel >> 8) & 0xFF, pixel & 0xFF)));
            }
            assertTrue(max < 200, "the backdrop is light behind the stars, not a ceiling: max channel " + max);
            WorldVector inBand = GalaxyBackdrop.BAND_NORMAL.cross(new WorldVector(1, 0, 0));
            inBand = inBand.scaled(1.0 / inBand.length());
            assertTrue(GalaxyBackdrop.starDensity(inBand)
                    > 2.0 * GalaxyBackdrop.starDensity(GalaxyBackdrop.BAND_NORMAL));
            assertTrue(luminance(GalaxyBackdrop.shade(GalaxyBackdrop.Sky.MILKY_WAY, inBand, false))
                    > luminance(GalaxyBackdrop.shade(GalaxyBackdrop.Sky.MILKY_WAY, GalaxyBackdrop.BAND_NORMAL,
                    false)));
        }

        private static int luminance(int pixel) {
            return ((pixel >> 16) & 0xFF) + ((pixel >> 8) & 0xFF) + (pixel & 0xFF);
        }
    }

    @Nested
    @DisplayName("face maps")
    class Faces {

        @Test
        @DisplayName("an atlas is 3 x 2 faces, the same every time for one key, different for another")
        void atlas() {
            int[] earth = CelestialTextures.paint(EARTH, SurfaceCategory.TERRAN);
            assertEquals(CelestialTextures.WIDTH * CelestialTextures.HEIGHT, earth.length);
            assertArrayEquals(earth, CelestialTextures.paint(EARTH, SurfaceCategory.TERRAN));
            assertFalse(java.util.Arrays.equals(earth,
                    CelestialTextures.paint(new CelestialKey("voidcraft", "other"), SurfaceCategory.TERRAN)));
        }

        @Test
        @DisplayName("a terran world has sea and land; a star's face glows; lava glows and rock does not")
        void categories() {
            int[] earth = CelestialTextures.paint(EARTH, SurfaceCategory.TERRAN);
            long sea = java.util.Arrays.stream(earth).filter(p -> (p & 0xFF) > ((p >> 8) & 0xFF) + 40).count();
            assertTrue(sea > earth.length / 5 && sea < earth.length * 9 / 10, "sea texels: " + sea);
            for (int pixel : CelestialTextures.paint(new CelestialKey("voidcraft", "sol"), SurfaceCategory.STELLAR)) {
                assertEquals(0xFF, pixel >>> 24, "a photosphere emits");
            }
            int[] lava = CelestialTextures.paint(new CelestialKey("voidcraft", "io"), SurfaceCategory.VOLCANIC);
            assertTrue(java.util.Arrays.stream(lava).anyMatch(p -> (p >>> 24) > 0));
            assertTrue(java.util.Arrays.stream(lava).anyMatch(p -> (p >>> 24) == 0));
        }

        @Test
        @DisplayName("faces meet without a seam: the texels either side of an edge sample neighbouring points")
        void edgesAreContinuous() {
            double[] plusX = CelestialTextures.pointOn(0, 1.0, 0.2);
            double[] plusZ = CelestialTextures.pointOn(4, 1.0, 0.2);
            assertArrayEquals(plusX, plusZ, 1.0e-12);
        }
    }

    @Nested
    @DisplayName("eclipses")
    class Eclipses {

        @Test
        @DisplayName("disc overlap: apart, grazing, half and total")
        void overlap() {
            WorldVector a = new WorldVector(0, 0, 1);
            assertEquals(0.0, SunVisibility.covered(a, 0.01, new WorldVector(0.1, 0, Math.sqrt(0.99)), 0.01));
            assertEquals(1.0, SunVisibility.covered(a, 0.01, a, 0.05), 1.0e-12);
            double half = SunVisibility.covered(a, 0.01, new WorldVector(Math.sin(1.0), 0, Math.cos(1.0)), 1.0);
            assertEquals(0.5, half, 0.02, "a huge disc whose edge crosses the centre covers about half");
            double small = SunVisibility.covered(a, 0.02, a, 0.01);
            assertEquals(0.25, small, 1.0e-9, "a disc half the radius inside covers a quarter");
        }

        @Test
        @DisplayName("a nearer planet across the star dims its light; one behind it does not")
        void nearerPlanetDims() {
            WorldVector toSun = new WorldVector(0, 0, 1);
            SkyProjection eclipse = new SkyProjection(true, 1L, List.of(
                    presented("sol", CelestialKind.STAR, toSun, 0.05, SurfaceCategory.STELLAR, 0),
                    presented("sol/earth", CelestialKind.PLANET, toSun, 0.2, SurfaceCategory.TERRAN, 1)), 0);
            assertEquals(0.0, SunVisibility.of(eclipse, false).orElseThrow().visible(), 1.0e-12);
            SkyProjection behind = new SkyProjection(true, 1L, List.of(
                    presented("sol", CelestialKind.STAR, toSun, 0.05, SurfaceCategory.STELLAR, 1),
                    presented("sol/earth", CelestialKind.PLANET, toSun, 0.2, SurfaceCategory.TERRAN, 0)), 0);
            assertEquals(1.0, SunVisibility.of(behind, false).orElseThrow().visible(), 1.0e-12);
            assertTrue(SunVisibility.of(SkyProjection.omitted(), false).isEmpty());
        }

        @Test
        @DisplayName("a star sent without its presentation has no depth rank, so nothing is said to eclipse it")
        void noRankNoEclipse() {
            WorldVector toSun = new WorldVector(0, 0, 1);
            CelestialProjection plainStar = new CelestialProjection(new CelestialKey("voidcraft", "sol"),
                    CelestialKind.STAR, toSun, 0.05, SpaceLod.NEAR_FIELD, SkyAppearance.STAR_YELLOW, Optional.empty());
            SkyProjection sky = new SkyProjection(true, 1L, List.of(plainStar,
                    presented("sol/earth", CelestialKind.PLANET, toSun, 0.2, SurfaceCategory.TERRAN, 1)), 0);
            assertEquals(1.0, SunVisibility.of(sky, false).orElseThrow().visible(), 1.0e-12);
        }
    }

    @Nested
    @DisplayName("spin")
    class Spin {

        private BodyPresentation turning(double phase, long periodTicks) {
            return new BodyPresentation(SurfaceCategory.TERRAN, new WorldVector(0, 1, 0), phase,
                    periodTicks == 0L ? 0.0 : 2.0 * Math.PI / periodTicks, Optional.empty(), 0, 0x6FB4FF, 0, 0, 0, 0,
                    0, 0);
        }

        @Test
        @DisplayName("a body turns by the game time from its phase at tick zero, at every period the wire carries")
        void turnsByGameTime() {
            BodyPresentation earth = turning(0.5, 2_400L);
            assertEquals(0.5, BodySpin.angleAt(earth, 0L, 0.0f), 1.0e-12);
            assertEquals(0.5 + Math.PI / 2.0, BodySpin.angleAt(earth, 600L, 0.0f), 1.0e-9, "a quarter of 2,400");
            assertEquals(0.5 + Math.PI / 2.0, BodySpin.angleAt(earth, 600L + 2_400L * 1_000_000L, 0.0f), 1.0e-9,
                    "a million turns later, the same angle");
            assertEquals(0.5 + 2.0 * Math.PI * 600.5 / 2_400.0, BodySpin.angleAt(earth, 600L, 0.5f), 1.0e-9,
                    "the frame's partial tick");
            assertEquals(0.5 + Math.PI * 3.0 / 2.0, BodySpin.angleAt(earth, -600L, 0.0f), 1.0e-9,
                    "a negative game time wraps forward");
            for (long period : new long[] {4L, 7L, 2_400L, 0xFFFFFFL}) {
                BodyPresentation body = turning(0.0, period);
                assertEquals(2.0 * Math.PI * 3.0 / period, BodySpin.angleAt(body, period + 3L, 0.0f), 1.0e-9,
                        "period " + period + " recovered from its rate");
            }
            assertEquals(1.25, BodySpin.angleAt(turning(1.25, 0L), 12_345L, 0.7f), 1.0e-12, "a body with no turn");
        }
    }

    @Nested
    @DisplayName("smoothing")
    class Smoothing {

        @Test
        @DisplayName("a new sky glides the body over two seconds; a first sight and a big jump do not glide")
        void glides() {
            SkySmoother smoother = new SkySmoother();
            WorldVector a = new WorldVector(0, 0, 1);
            WorldVector b = new WorldVector(Math.sin(0.02), 0, Math.cos(0.02));
            assertEquals(a, smoother.pose(EARTH, a, 0.1, 10.0).direction());
            SkySmoother.Pose start = smoother.pose(EARTH, b, 0.1, 10.0);
            assertEquals(a.x(), start.direction().x(), 1.0e-12, "a glide starts where the body was");
            double mid = smoother.pose(EARTH, b, 0.1, 11.0).direction().x();
            assertTrue(mid > 0.0 && mid < b.x(), "half way through it is between");
            assertEquals(b.x(), smoother.pose(EARTH, b, 0.1, 12.5).direction().x(), 1.0e-12);
            WorldVector far = new WorldVector(1, 0, 0);
            assertEquals(far, smoother.pose(EARTH, far, 0.1, 13.0).direction(), "a jump is not glided");
            smoother.prune(100.0);
            assertEquals(0, smoother.size());
        }
    }

    @Nested
    @DisplayName("motes")
    class Motes {

        @Test
        @DisplayName("bounded, fixed in the world, faded near the camera, and streaked only when moving")
        void motes() {
            List<SpaceMotes.Mote> still = SpaceMotes.around(1000.5, 64.0, -200.25, 0, 0, 0, false);
            assertTrue(still.size() <= SpaceMotes.MAX_MOTES);
            assertFalse(still.isEmpty());
            for (SpaceMotes.Mote mote : still) {
                double distance = Math.sqrt(mote.x() * mote.x() + mote.y() * mote.y() + mote.z() * mote.z());
                assertTrue(distance >= SpaceMotes.NEAR_FADE_METRES, "a mote inside the near fade: " + distance);
                assertEquals(0.0f, mote.sx());
            }
            List<SpaceMotes.Mote> moved = SpaceMotes.around(1001.5, 64.0, -200.25, 0, 0, 0, false);
            SpaceMotes.Mote first = still.get(0);
            assertTrue(moved.stream().anyMatch(m -> Math.abs(m.x() - (first.x() - 1.0f)) < 1.0e-3
                    && Math.abs(m.y() - first.y()) < 1.0e-3), "the same mote, a metre nearer");
            SpaceMotes.Mote fast = SpaceMotes.around(0, 0, 0, 400, 0, 0, false).get(0);
            assertEquals(SpaceMotes.MAX_STREAK, fast.sx(), 1.0e-4);
            assertEquals(0.0f, SpaceMotes.around(0, 0, 0, 400, 0, 0, true).get(0).sx(), "motion reduced: dots");
        }
    }

    @Nested
    @DisplayName("the scene")
    class Scene {

        @Test
        @DisplayName("presented bodies are drawn as themselves, farthest first, before every glyph")
        void order() {
            SkyProjection sky = new SkyProjection(true, 1L, List.of(
                    presented("sol/earth", CelestialKind.PLANET, new WorldVector(0, 0, 1), 0.1, SurfaceCategory.TERRAN,
                            2),
                    presented("sol", CelestialKind.STAR, new WorldVector(1, 0, 0), 0.05, SurfaceCategory.STELLAR, 0),
                    new CelestialProjection(new CelestialKey("voidcraft", "station"), CelestialKind.STATION,
                            new WorldVector(0, 1, 0), 0.01, SpaceLod.SHELL),
                    presented("sol/luna", CelestialKind.MOON, new WorldVector(0, 0.6, 0.8), 0.02,
                            SurfaceCategory.BARREN, 1)), 0);
            SkyScene.Frame frame = SkyScene.build(sky, new SkySettings(true, false, 0.001, false, false, false));
            List<SkyDraw> bodies = frame.draws().subList(frame.starCount() + frame.dustCount(), frame.draws().size());
            assertEquals(4, bodies.size());
            assertEquals("sol", ((SkyDraw.Celestial) bodies.get(0)).key().path());
            assertEquals("sol/luna", ((SkyDraw.Celestial) bodies.get(1)).key().path());
            assertEquals("sol/earth", ((SkyDraw.Celestial) bodies.get(2)).key().path());
            assertTrue(bodies.get(3) instanceof SkyDraw.Disc);
            assertNotEquals(null, ((SkyDraw.Celestial) bodies.get(2)).fallback().lightDirection().orElse(null));
        }

        @Test
        @DisplayName("an unpresented planet or moon is drawn behind the presented ones, a station after them")
        void unpresentedBehind() {
            SkyProjection sky = new SkyProjection(true, 1L, List.of(
                    presented("sol/earth", CelestialKind.PLANET, new WorldVector(0, 0, 1), 0.1, SurfaceCategory.TERRAN,
                            0),
                    new CelestialProjection(new CelestialKey("voidcraft", "station"), CelestialKind.STATION,
                            new WorldVector(0, 1, 0), 0.01, SpaceLod.SHELL),
                    // A moon with no presentation, seen across its planet's face: it has no depth rank, and drawn after
                    // the planet it would be a dark spot on it whether it was in front or behind.
                    new CelestialProjection(new CelestialKey("voidcraft", "sol/earth/luna"), CelestialKind.MOON,
                            new WorldVector(0, 0, 1), 0.005, SpaceLod.SHELL)), 0);
            SkyScene.Frame frame = SkyScene.build(sky, new SkySettings(true, false, 0.001, false, false, false));
            List<SkyDraw> bodies = frame.draws().subList(frame.starCount() + frame.dustCount(), frame.draws().size());
            assertEquals(3, bodies.size());
            assertTrue(bodies.get(0) instanceof SkyDraw.Disc, "the unpresented moon first, behind");
            assertEquals("sol/earth", ((SkyDraw.Celestial) bodies.get(1)).key().path());
            assertTrue(bodies.get(2) instanceof SkyDraw.Disc, "the station after, over everything");
            assertEquals(0.0, ((SkyDraw.Disc) bodies.get(0)).direction().x(), 1.0e-12);
            assertEquals(1.0, ((SkyDraw.Disc) bodies.get(2)).direction().y(), 1.0e-12);
        }
    }
}
