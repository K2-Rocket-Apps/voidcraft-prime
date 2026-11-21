package dev.voidcraft.client.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.contract.space.SkyProjectionCodec;
import dev.voidcraft.model.celestial.BodyLook;
import dev.voidcraft.model.celestial.BodyPresentation;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.celestial.SpaceLod;
import dev.voidcraft.model.celestial.SurfaceCategory;
import dev.voidcraft.model.space.WorldVector;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * Issue #40's client half, pure: the level of detail, culling, day and night, the inspection record, two clients that
 * agree on a turn, and the cost of a sky full of bodies. Nothing here needs a game; the renderer only emits what
 * these decide, so these are the decisions the live frames are then checked against.
 */
class PlanetVisualsTest {

    /** One pixel of a 1080-line view at a 70 degree field: the size below which nothing can be seen. */
    private static final double PIXEL = Math.toRadians(70.0) / 1080.0;

    private static final SkySettings SETTINGS = new SkySettings(true, false, PIXEL, false, false, false);

    private static WorldVector unit(double x, double y, double z) {
        double length = Math.sqrt(x * x + y * y + z * z);
        return new WorldVector(x / length, y / length, z / length);
    }

    /** A direction at an angle from straight ahead (+Z) toward +X. */
    private static WorldVector at(double angleRadians) {
        return unit(Math.sin(angleRadians), 0.0, Math.cos(angleRadians));
    }

    private static BodyPresentation look(SurfaceCategory category, int rank, int air, int thickness, int ringOuter) {
        return new BodyPresentation(category, new WorldVector(0, 1, 0), 0.0, 0.0,
                category == SurfaceCategory.STELLAR ? Optional.empty() : Optional.of(new WorldVector(1, 0, 0)), rank,
                0x6FB4FF, air, thickness, 100, ringOuter == 0 ? 0 : 60, ringOuter, 0xCDB48C);
    }

    private static SkyDraw.Celestial body(String path, CelestialKind kind, WorldVector direction, double radius,
            BodyPresentation presentation) {
        SkyDraw.Disc fallback = new SkyDraw.Disc(direction, radius, 0x6FB4FF, 1.0f, kind == CelestialKind.STAR,
                Optional.empty(), false);
        return new SkyDraw.Celestial(new CelestialKey("voidcraft", path), kind, direction, radius, 0x6FB4FF,
                presentation, fallback);
    }

    private static SkySmoother.Pose still(SkyDraw.Celestial body) {
        return new SkySmoother.Pose(body.direction(), body.radiusRadians());
    }

    @Nested
    @DisplayName("level of detail by pixels across")
    class Detail {

        @Test
        @DisplayName("a body is a disc under 10 px, simple under 96 px and full from there")
        void tiers() {
            assertEquals(BodyDetail.DISC, BodyDetail.choose(9.9, null, BodyDetail.FULL));
            assertEquals(BodyDetail.SIMPLE, BodyDetail.choose(10.0, null, BodyDetail.FULL));
            assertEquals(BodyDetail.SIMPLE, BodyDetail.choose(95.9, null, BodyDetail.FULL));
            assertEquals(BodyDetail.FULL, BodyDetail.choose(96.0, null, BodyDetail.FULL));
            assertEquals(BodyDetail.FULL, BodyDetail.choose(5_000.0, null, BodyDetail.FULL));
            assertEquals(BodyDetail.DISC, BodyDetail.choose(Double.NaN, null, BodyDetail.FULL),
                    "a size that is not a number is the cheapest, the safe direction");
        }

        @Test
        @DisplayName("a cap lowers the tier and never raises it: fast graphics, the viewscreen, a setting")
        void cap() {
            assertEquals(BodyDetail.SIMPLE, BodyDetail.choose(2_000.0, null, BodyDetail.SIMPLE));
            assertEquals(BodyDetail.DISC, BodyDetail.choose(2_000.0, null, BodyDetail.DISC));
            assertEquals(BodyDetail.DISC, BodyDetail.choose(3.0, null, BodyDetail.SIMPLE));
        }

        @Test
        @DisplayName("a body sitting on a boundary does not flicker: it must go 25% past it to change back")
        void hysteresis() {
            BodyDetail tier = BodyDetail.choose(96.0, null, BodyDetail.FULL);
            assertEquals(BodyDetail.FULL, tier);
            // Shrinking through 96 px: still full until 96 / 1.25 = 76.8.
            assertEquals(BodyDetail.FULL, BodyDetail.choose(80.0, tier, BodyDetail.FULL));
            assertEquals(BodyDetail.SIMPLE, BodyDetail.choose(76.0, tier, BodyDetail.FULL));
            // And growing back, it must reach 96 * 1.25 = 120 to be full again.
            assertEquals(BodyDetail.SIMPLE, BodyDetail.choose(110.0, BodyDetail.SIMPLE, BodyDetail.FULL));
            assertEquals(BodyDetail.FULL, BodyDetail.choose(121.0, BodyDetail.SIMPLE, BodyDetail.FULL));
            // The same at the disc boundary.
            assertEquals(BodyDetail.DISC, BodyDetail.choose(11.0, BodyDetail.DISC, BodyDetail.FULL));
            assertEquals(BodyDetail.SIMPLE, BodyDetail.choose(12.6, BodyDetail.DISC, BodyDetail.FULL));
            assertEquals(BodyDetail.SIMPLE, BodyDetail.choose(8.5, BodyDetail.SIMPLE, BodyDetail.FULL));
            assertEquals(BodyDetail.DISC, BodyDetail.choose(7.9, BodyDetail.SIMPLE, BodyDetail.FULL));
        }

        @Test
        @DisplayName("the cap: Fast graphics and the viewscreen's pass lower it, a setting lowers it more, none "
                + "raises it")
        void capFor() {
            assertEquals(BodyDetail.FULL, BodyDetail.capFor(true, false, BodyDetail.FULL), "fancy, main view");
            assertEquals(BodyDetail.SIMPLE, BodyDetail.capFor(false, false, BodyDetail.FULL), "Fast graphics");
            assertEquals(BodyDetail.SIMPLE, BodyDetail.capFor(true, true, BodyDetail.FULL),
                    "the viewscreen's nested pass is always the reduced one, whatever the setting");
            assertEquals(BodyDetail.SIMPLE, BodyDetail.capFor(false, true, BodyDetail.FULL));
            assertEquals(BodyDetail.SIMPLE, BodyDetail.capFor(true, false, BodyDetail.SIMPLE), "the setting lowers it");
            assertEquals(BodyDetail.DISC, BodyDetail.capFor(true, false, BodyDetail.DISC));
            assertEquals(BodyDetail.DISC, BodyDetail.capFor(false, true, BodyDetail.DISC),
                    "a setting lowers the reduced pass too");
            for (boolean fancy : new boolean[] {true, false}) {
                for (boolean nested : new boolean[] {true, false}) {
                    for (BodyDetail setting : BodyDetail.values()) {
                        BodyDetail cap = BodyDetail.capFor(fancy, nested, setting);
                        assertTrue(cap.ordinal() <= setting.ordinal(), "never above the setting");
                        assertTrue(cap.ordinal() <= (fancy && !nested ? BodyDetail.FULL : BodyDetail.SIMPLE).ordinal(),
                                "never above what the graphics setting and the pass allow");
                    }
                }
            }
        }

        @Test
        @DisplayName("a setting names a tier in any case and anything else falls back")
        void parse() {
            assertEquals(BodyDetail.SIMPLE, BodyDetail.parse(" Simple ", BodyDetail.FULL));
            assertEquals(BodyDetail.DISC, BodyDetail.parse("DISC", BodyDetail.FULL));
            assertEquals(BodyDetail.FULL, BodyDetail.parse("ultra", BodyDetail.FULL));
            assertEquals(BodyDetail.FULL, BodyDetail.parse(null, BodyDetail.FULL));
        }
    }

    @Nested
    @DisplayName("culling")
    class Culling {

        private final ViewCone cone = ViewCone.of(new WorldVector(0, 0, 1), Math.toRadians(70.0), 16.0 / 9.0);

        @Test
        @DisplayName("the cone holds the whole frustum: its corner is inside, the far side of the sky is not")
        void cone() {
            double vertical = Math.toRadians(35.0);
            double horizontal = Math.atan(Math.tan(vertical) * 16.0 / 9.0);
            assertFalse(cone.excludes(unit(Math.tan(horizontal), Math.tan(vertical), 1.0), 0.0),
                    "the frustum's own corner is never culled");
            assertTrue(cone.excludes(new WorldVector(0, 0, -1), 0.05), "directly behind the camera");
            assertTrue(cone.excludes(new WorldVector(1, 0, 0), 0.0), "90 degrees off is past a 70 degree view");
            assertFalse(cone.excludes(new WorldVector(1, 0, 0), 0.8), "unless its drawing reaches back into the view");
        }

        /** A symmetric perspective's four far corners in view space, the camera looking down -Z, stretched in x. */
        private double[][] corners(double verticalFov, double aspect, double stretchX, double rollRadians) {
            double t = Math.tan(verticalFov / 2.0);
            double[][] corners = new double[4][];
            int i = 0;
            for (int sx = -1; sx <= 1; sx += 2) {
                for (int sy = -1; sy <= 1; sy += 2) {
                    double x = sx * aspect * t * stretchX;
                    double y = sy * t;
                    corners[i++] = new double[] {x * Math.cos(rollRadians) - y * Math.sin(rollRadians),
                            x * Math.sin(rollRadians) + y * Math.cos(rollRadians), -1.0};
                }
            }
            return corners;
        }

        @Test
        @DisplayName("unprojected corners give the two-scale cone for a plain frustum, plus a margin")
        void unprojectedPlain() {
            ViewCone corners = ViewCone.containing(new WorldVector(0, 0, 1),
                    corners(Math.toRadians(70.0), 16.0 / 9.0, 1.0, 0.0));
            assertEquals(cone.halfAngleRadians() + ViewCone.CORNER_MARGIN_RADIANS, corners.halfAngleRadians(),
                    1.0e-9);
        }

        @Test
        @DisplayName("a stretched view (vanilla's nausea) widens the cone, so its stretched corner is never culled")
        void unprojectedStretched() {
            double vertical = Math.toRadians(70.0);
            double aspect = 16.0 / 9.0;
            double stretch = 1.6;
            ViewCone stretched = ViewCone.containing(new WorldVector(0, 0, 1), corners(vertical, aspect, stretch, 0.3));
            double t = Math.tan(vertical / 2.0);
            // The stretched picture's corner, in the world: the camera looks along +Z, so view -Z is world +Z.
            WorldVector edge = unit(aspect * t * stretch, t, 1.0);
            assertTrue(cone.excludes(edge, 0.01), "the two-scale cone would cull a body at the stretched corner");
            assertFalse(stretched.excludes(edge, 0.01), "the unprojected cone keeps it");
        }

        @Test
        @DisplayName("a corner that is not in front of the camera, or not a number, culls nothing off screen")
        void unprojectedDegenerate() {
            assertEquals(Math.PI, ViewCone.containing(new WorldVector(0, 0, 1),
                    new double[][] {{0.1, 0.1, -1.0}, {0.1, 0.1, 0.5}}).halfAngleRadians());
            assertEquals(Math.PI, ViewCone.containing(new WorldVector(0, 0, 1),
                    new double[][] {{Double.NaN, 0.0, -1.0}}).halfAngleRadians());
        }

        @Test
        @DisplayName("a body whose drawing reaches into view is kept, one wholly outside it is culled")
        void offScreen() {
            BodyCulling.Candidate ahead = new BodyCulling.Candidate(new CelestialKey("t", "a"), at(0.0), 0.1, 0.05, 0);
            BodyCulling.Candidate behind = new BodyCulling.Candidate(new CelestialKey("t", "b"), at(Math.PI), 0.1,
                    0.05, 1);
            Map<CelestialKey, BodyCulling.Reason> reasons = BodyCulling.cull(List.of(ahead, behind),
                    Optional.of(cone));
            assertEquals(BodyCulling.Reason.VISIBLE, reasons.get(ahead.key()));
            assertEquals(BodyCulling.Reason.OFF_SCREEN, reasons.get(behind.key()));
        }

        @Test
        @DisplayName("without a camera nothing is culled for being off screen")
        void noCone() {
            BodyCulling.Candidate behind = new BodyCulling.Candidate(new CelestialKey("t", "b"), at(Math.PI), 0.1,
                    0.05, 1);
            assertEquals(BodyCulling.Reason.VISIBLE,
                    BodyCulling.cull(List.of(behind), Optional.empty()).get(behind.key()));
        }

        @Test
        @DisplayName("a body the camera is inside, or that fills the sky, is never culled however the camera looks")
        void insideIsNeverCulled() {
            // An airless planet 50 degrees in angular radius: its cube's half-extent is tan 50 = 1.19 > 1, so the
            // camera is inside it for some turn, and it is drawn on a box round the camera. Looking away must not
            // cull it.
            SkyDraw.Celestial huge = body("huge", CelestialKind.PLANET, at(0.0), Math.toRadians(50.0),
                    look(SurfaceCategory.BARREN, 5, 0, 0, 0));
            ViewCone lookingAway = ViewCone.of(new WorldVector(0, 0, -1), Math.toRadians(70.0), 16.0 / 9.0);
            CelestialPlan.Decision decision = CelestialPlan.plan(List.of(huge), PlanetVisualsTest::still, SETTINGS,
                    Optional.of(lookingAway), BodyDetail.FULL, new HashMap<>()).get(0);
            assertEquals(BodyCulling.Reason.VISIBLE, decision.culling(),
                    "drawn on a box round the camera, it has pixels in every direction");
            assertEquals(Math.PI, CelestialPlan.cullReachRadians(huge, Math.toRadians(50.0), decision.reachRadians()),
                    0.0);
            // A low approach: the cube's corner is just outside the camera, and the air is wide.
            SkyDraw.Celestial low = body("low", CelestialKind.PLANET, at(0.0), Math.toRadians(42.0),
                    look(SurfaceCategory.TERRAN, 5, 200, 40, 0));
            assertEquals(Math.PI, CelestialPlan.cullReachRadians(low, Math.toRadians(42.0),
                    CelestialPlan.reachRadians(low, Math.toRadians(42.0), PIXEL)), 0.0,
                    "a cube whose corner and air could hold the camera is never culled");
        }

        @Test
        @DisplayName("the culling reach always holds the cube's true extent and the square that draws it")
        void cullReachHoldsTheDrawing() {
            for (int hundredths = 1; hundredths <= 100; hundredths++) {
                double radius = hundredths / 100.0;
                SkyDraw.Celestial planet = body("sweep", CelestialKind.PLANET, at(0.0), radius,
                        look(SurfaceCategory.TERRAN, 5, 180, 20, hundredths % 2 == 0 ? 90 : 0));
                double reach = CelestialPlan.reachRadians(planet, radius, PIXEL);
                double cull = CelestialPlan.cullReachRadians(planet, radius, reach);
                assertTrue(cull >= reach, "never less than the drawing's own reach at " + radius);
                double h = Math.tan(radius);
                if (Math.sqrt(3.0) * h < 1.0) {
                    assertTrue(cull >= Math.asin(Math.sqrt(3.0) * h) - 1.0e-12,
                            "holds the turning cube's true extent at " + radius + ": " + cull);
                }
                if (reach <= CelestialPlan.BOX_ABOVE) {
                    assertTrue(cull >= Math.atan(Math.sqrt(2.0) * Math.tan(reach)) - 1.0e-12,
                            "and the corner of the square that draws it at " + radius);
                }
            }
        }

        @Test
        @DisplayName("a moon wholly behind its planet is culled, one beside it or half behind it is not")
        void moonOcclusion() {
            // The planet is nearer (higher rank) and fills 0.3 rad; the moon's drawing reaches 0.04 rad.
            BodyCulling.Candidate planet = new BodyCulling.Candidate(new CelestialKey("t", "planet"), at(0.0), 0.5,
                    0.3, 5);
            BodyCulling.Candidate hidden = new BodyCulling.Candidate(new CelestialKey("t", "hidden"), at(0.1), 0.04,
                    0.02, 2);
            BodyCulling.Candidate edge = new BodyCulling.Candidate(new CelestialKey("t", "edge"), at(0.29), 0.04,
                    0.02, 2);
            BodyCulling.Candidate beside = new BodyCulling.Candidate(new CelestialKey("t", "beside"), at(0.6), 0.04,
                    0.02, 2);
            Map<CelestialKey, BodyCulling.Reason> reasons = BodyCulling.cull(
                    List.of(planet, hidden, edge, beside), Optional.of(cone));
            assertEquals(BodyCulling.Reason.OCCLUDED, reasons.get(hidden.key()));
            assertEquals(BodyCulling.Reason.VISIBLE, reasons.get(edge.key()), "half behind the limb is still seen");
            assertEquals(BodyCulling.Reason.VISIBLE, reasons.get(beside.key()));
            assertEquals(BodyCulling.Reason.VISIBLE, reasons.get(planet.key()), "the nearer body is never hidden by "
                    + "the farther");
        }

        @Test
        @DisplayName("a star is never an occluder, and a nearer body hides a farther star's whole drawing only if it "
                + "covers its glare too")
        void starsDoNotOcclude() {
            BodyCulling.Candidate star = new BodyCulling.Candidate(new CelestialKey("t", "sun"), at(0.0), 0.2, 0.0,
                    9);
            BodyCulling.Candidate planet = new BodyCulling.Candidate(new CelestialKey("t", "p"), at(0.0), 0.05,
                    0.03, 3);
            Map<CelestialKey, BodyCulling.Reason> reasons = BodyCulling.cull(List.of(star, planet),
                    Optional.of(cone));
            assertEquals(BodyCulling.Reason.VISIBLE, reasons.get(planet.key()),
                    "a star has no solid disc to hide a planet with");
            BodyCulling.Candidate farStar = new BodyCulling.Candidate(new CelestialKey("t", "far"), at(0.0), 0.05,
                    0.0, 0);
            BodyCulling.Candidate bigPlanet = new BodyCulling.Candidate(new CelestialKey("t", "big"), at(0.0), 0.5,
                    0.4, 3);
            assertEquals(BodyCulling.Reason.OCCLUDED,
                    BodyCulling.cull(List.of(farStar, bigPlanet), Optional.of(cone)).get(farStar.key()));
        }
    }

    @Nested
    @DisplayName("day and night")
    class DayAndNight {

        @Test
        @DisplayName("air widens the terminator: no air is a hard line, a thick atmosphere a broad twilight")
        void terminator() {
            DayNightLook airless = DayNightLook.of(look(SurfaceCategory.BARREN, 0, 0, 0, 0));
            DayNightLook thick = DayNightLook.of(look(SurfaceCategory.TERRAN, 0, 255, 40, 0));
            assertEquals(DayNightLook.HARD_FROM, airless.terminatorFrom(), 1.0e-12);
            assertEquals(DayNightLook.HARD_TO, airless.terminatorTo(), 1.0e-12);
            assertTrue(thick.terminatorTo() - thick.terminatorFrom() > 2.0 * (airless.terminatorTo()
                    - airless.terminatorFrom()), "a thick atmosphere's twilight is more than twice as wide");
            assertTrue(thick.terminatorFrom() < airless.terminatorFrom() && thick.terminatorTo()
                    > airless.terminatorTo(), "wider on both sides");
        }

        @Test
        @DisplayName("a body with no air in a stated thickness but none of it dense keeps a hard line")
        void thickButEmpty() {
            DayNightLook empty = DayNightLook.of(look(SurfaceCategory.TERRAN, 0, 0, 40, 0));
            assertEquals(DayNightLook.HARD_TO, empty.terminatorTo(), 1.0e-12);
        }

        @Test
        @DisplayName("the night side's light is the body's own, and the default is a dim shape against black")
        void nightLight() {
            BodyPresentation dark = new BodyPresentation(SurfaceCategory.VOLCANIC, new WorldVector(0, 1, 0), 0, 0,
                    Optional.of(new WorldVector(1, 0, 0)), 0, 0, 0, 0, 0, 0, 0, 0, 0);
            BodyPresentation lit = new BodyPresentation(SurfaceCategory.OCEANIC, new WorldVector(0, 1, 0), 0, 0,
                    Optional.of(new WorldVector(1, 0, 0)), 0, 0, 0, 0, 0, 0, 0, 0, 8);
            BodyPresentation plain = look(SurfaceCategory.TERRAN, 0, 100, 30, 0);
            assertEquals(0.0, DayNightLook.of(dark).nightLight(), 1.0e-12);
            assertEquals(0.2, DayNightLook.of(lit).nightLight(), 1.0e-12);
            assertEquals(0.075, DayNightLook.of(plain).nightLight(), 1.0e-12, "75 permille, as it always was");
        }
    }

    @Nested
    @DisplayName("the plan for a frame")
    class Plan {

        @Test
        @DisplayName("each body gets its size in pixels, its tier and its reach, and a star is always whole")
        void decides() {
            SkyDraw.Celestial star = body("sun", CelestialKind.STAR, at(0.2), 0.0005,
                    look(SurfaceCategory.STELLAR, 0, 150, 150, 0));
            SkyDraw.Celestial planet = body("p", CelestialKind.PLANET, at(0.0), 0.2,
                    look(SurfaceCategory.TERRAN, 3, 180, 40, 0));
            SkyDraw.Celestial speck = body("speck", CelestialKind.PLANET, at(-0.2), 0.0004,
                    look(SurfaceCategory.BARREN, 2, 0, 0, 0));
            Map<CelestialKey, BodyDetail> tiers = new HashMap<>();
            List<CelestialPlan.Decision> plan = CelestialPlan.plan(List.of(star, planet, speck),
                    PlanetVisualsTest::still, SETTINGS, Optional.empty(), BodyDetail.FULL, tiers);
            assertEquals(3, plan.size());
            assertEquals(BodyDetail.FULL, plan.get(0).detail(), "a star, however small, is drawn whole");
            assertEquals(BodyDetail.FULL, plan.get(1).detail());
            assertEquals(BodyDetail.DISC, plan.get(2).detail(), "0.0004 rad is under 10 px across");
            assertEquals(2.0 * 0.2 / PIXEL, plan.get(1).diameterPixels(), 1.0e-9);
            assertTrue(plan.get(1).reachRadians() > 0.2, "a cube's corners and its air reach past the radius");
            assertTrue(plan.get(0).reachRadians() >= PIXEL * 28.0, "a star's glare is never smaller than a few pixels");
            assertEquals(Map.of(star.key(), BodyDetail.FULL, planet.key(), BodyDetail.FULL, speck.key(),
                    BodyDetail.DISC), tiers);
        }

        @Test
        @DisplayName("the tiers of bodies that left the sky are forgotten, so the memory stays the size of the sky")
        void forgetsDepartures() {
            Map<CelestialKey, BodyDetail> tiers = new HashMap<>();
            SkyDraw.Celestial a = body("a", CelestialKind.PLANET, at(0.0), 0.1,
                    look(SurfaceCategory.TERRAN, 1, 0, 0, 0));
            SkyDraw.Celestial b = body("b", CelestialKind.PLANET, at(0.3), 0.1,
                    look(SurfaceCategory.DESERT, 0, 0, 0, 0));
            CelestialPlan.plan(List.of(a, b), PlanetVisualsTest::still, SETTINGS, Optional.empty(), BodyDetail.FULL,
                    tiers);
            assertEquals(2, tiers.size());
            CelestialPlan.plan(List.of(a), PlanetVisualsTest::still, SETTINGS, Optional.empty(), BodyDetail.FULL,
                    tiers);
            assertEquals(1, tiers.size());
        }

        @Test
        @DisplayName("a moon behind its planet is culled and a planet behind the camera is culled, by the plan")
        void culls() {
            SkyDraw.Celestial planet = body("planet", CelestialKind.PLANET, at(0.0), 0.3,
                    look(SurfaceCategory.TERRAN, 5, 0, 0, 0));
            SkyDraw.Celestial moon = body("moon", CelestialKind.MOON, at(0.05), 0.01,
                    look(SurfaceCategory.BARREN, 2, 0, 0, 0));
            SkyDraw.Celestial behind = body("behind", CelestialKind.PLANET, at(Math.PI), 0.1,
                    look(SurfaceCategory.DESERT, 1, 0, 0, 0));
            ViewCone cone = ViewCone.of(new WorldVector(0, 0, 1), Math.toRadians(70.0), 16.0 / 9.0);
            List<CelestialPlan.Decision> plan = CelestialPlan.plan(List.of(behind, moon, planet),
                    PlanetVisualsTest::still, SETTINGS, Optional.of(cone), BodyDetail.FULL, new HashMap<>());
            assertEquals(BodyCulling.Reason.OFF_SCREEN, plan.get(0).culling());
            assertEquals(BodyCulling.Reason.OCCLUDED, plan.get(1).culling());
            assertEquals(BodyCulling.Reason.VISIBLE, plan.get(2).culling());
            assertFalse(plan.get(0).drawn());
            assertTrue(plan.get(2).drawn());
        }

        @Test
        @DisplayName("seven presented bodies are planned, tiered and culled in well under a tenth of a millisecond")
        void cost() {
            List<SkyDraw.Celestial> bodies = new ArrayList<>();
            for (int i = 0; i < BodyPresentation.MAX_PER_SKY; i++) {
                bodies.add(body("b" + i, i == 0 ? CelestialKind.STAR : CelestialKind.PLANET, at(i * 0.4 - 1.0),
                        0.002 * (i + 1) * (i + 1), look(i == 0 ? SurfaceCategory.STELLAR : SurfaceCategory.TERRAN, i,
                                150, 40, i % 3 == 0 ? 90 : 0)));
            }
            ViewCone cone = ViewCone.of(new WorldVector(0, 0, 1), Math.toRadians(70.0), 16.0 / 9.0);
            Map<CelestialKey, BodyDetail> tiers = new HashMap<>();
            for (int warm = 0; warm < 20_000; warm++) {
                CelestialPlan.plan(bodies, PlanetVisualsTest::still, SETTINGS, Optional.of(cone), BodyDetail.FULL,
                        tiers);
            }
            int frames = 100_000;
            long started = System.nanoTime();
            int drawn = 0;
            for (int frame = 0; frame < frames; frame++) {
                for (CelestialPlan.Decision decision : CelestialPlan.plan(bodies, PlanetVisualsTest::still, SETTINGS,
                        Optional.of(cone), BodyDetail.FULL, tiers)) {
                    if (decision.drawn()) {
                        drawn++;
                    }
                }
            }
            double microseconds = (System.nanoTime() - started) / 1_000.0 / frames;
            System.out.printf("planet plan: %.2f us a frame for %d bodies (%d drawn over %d frames)%n", microseconds,
                    bodies.size(), drawn / frames, frames);
            // A 60 fps frame is 16,667 us; the plan may take a fraction of a percent of it. The bound is about nine
            // times what one machine measured (11.3 us), loose enough that a loaded runner does not fail it and tight
            // enough that an accidental quadratic or an allocation per body would.
            assertTrue(microseconds < 100.0, "the plan took " + microseconds + " us");
        }
    }

    @Nested
    @DisplayName("two clients agree")
    class TwoClients {

        private BodyPresentation turning() {
            return new BodyPresentation(SurfaceCategory.TERRAN, new WorldVector(0, 1, 0), 1.25, 2.0 * Math.PI / 2_400.0,
                    Optional.of(new WorldVector(1, 0, 0)), 3, 0x6FB4FF, 180, 40, 100, 0, 0, 0);
        }

        @Test
        @DisplayName("the turn is a function of the game time alone: closed form, continuous across ticks, and a "
                + "whole turn at the period")
        void spinIsGameTime() {
            BodyPresentation earth = turning();
            double a = BodySpin.angleAt(earth, 5_000L, 0.25f);
            double expected = 1.25 + 2.0 * Math.PI * ((5_000L % 2_400L) + 0.25) / 2_400.0;
            assertEquals(expected, a, 1.0e-12);
            assertEquals(2.0 * Math.PI / 2_400.0, BodySpin.angleAt(earth, 5_001L, 0.25f) - a, 1.0e-9,
                    "one tick turns it one tick's worth");
            // The end of one tick is the start of the next, however a frame's time is split between them.
            // (At the period the sum wraps by a whole turn, which is the same angle on the body.)
            for (long tick : new long[] {0L, 17L, 2_399L, 5_000L}) {
                double step = BodySpin.angleAt(earth, tick + 1, 0.0f) - BodySpin.angleAt(earth, tick, 1.0f);
                assertEquals(0.0, Math.IEEEremainder(step, 2.0 * Math.PI), 1.0e-9, "at tick " + tick);
            }
            // At the period it has turned once, which is the same angle on the body.
            double wrapped = BodySpin.angleAt(earth, 2_399L, 1.0f) - BodySpin.angleAt(earth, 2_400L, 0.0f);
            assertEquals(2.0 * Math.PI, wrapped, 1.0e-9, "a whole turn exactly at the period");
            // A partial tick outside 0 to 1 is clamped, not extrapolated.
            assertEquals(BodySpin.angleAt(earth, 100L, 1.0f), BodySpin.angleAt(earth, 100L, 7.0f), 0.0);
            assertEquals(BodySpin.angleAt(earth, 100L, 0.0f), BodySpin.angleAt(earth, 100L, -3.0f), 0.0);
        }

        @Test
        @DisplayName("a client that reconnects holds no glide, shows the server's place at once, and turns the same")
        void reconnect() {
            CelestialKey key = new CelestialKey("voidcraft", "sol/earth");
            WorldVector first = at(0.0);
            WorldVector second = at(0.05);
            SkySmoother staying = new SkySmoother();
            staying.pose(key, first, 0.1, 0.0);
            SkySmoother.Pose gliding = staying.pose(key, second, 0.1, 1.0);
            // Two seconds is the glide, so at the instant a sky arrives the staying client is still where it was.
            assertEquals(first.x(), gliding.direction().x(), 1.0e-9);
            SkySmoother returning = new SkySmoother();
            SkySmoother.Pose rejoined = returning.pose(key, second, 0.1, 1.0);
            assertEquals(second.x(), rejoined.direction().x(), 1.0e-12, "a new client is drawn where the sky says");
            SkySmoother.Pose settled = staying.pose(key, second, 0.1, 3.5);
            assertEquals(second.x(), settled.direction().x(), 1.0e-9,
                    "and the staying client arrives at the same place");
            // A client that was gone for longer than the smoother remembers is a new client too: no stale glide.
            SkySmoother.Pose afterAbsence = staying.pose(key, first, 0.1, 3.5 + SkySmoother.FORGET_SECONDS + 1.0);
            assertEquals(first.x(), afterAbsence.direction().x(), 1.0e-12, "a long absence is a fresh start");
        }

        @Test
        @DisplayName("the turn stays exact at game times far past what a float holds")
        void largeGameTime() {
            BodyPresentation earth = turning();
            long late = 1L << 42;
            double got = BodySpin.angleAt(earth, late, 0.0f);
            double want = 1.25 + 2.0 * Math.PI * (late % 2_400L) / 2_400.0;
            assertEquals(want, got, 1.0e-9);
            assertEquals(got, BodySpin.angleAt(earth, late + 2_400L, 0.0f), 1.0e-9,
                    "one period later is the same turn");
            assertEquals(BodySpin.angleAt(earth, 0L, 0.0f), BodySpin.angleAt(earth, 2_400L, 0.0f), 1.0e-9);
        }

        @Test
        @DisplayName("the main view and the viewscreen's nested pass, each with its own glide, judge one body at one "
                + "place all through a glide, and differ only in detail")
        void samePlaceInEveryView() {
            SkySettings nested = new SkySettings(false, true, PIXEL * 2.0, false, false, false);
            SkySmoother mainGlide = new SkySmoother();
            SkySmoother nestedGlide = new SkySmoother();
            WorldVector first = at(0.10);
            WorldVector moved = at(0.14);
            boolean glided = false;
            for (double now : new double[] {0.0, 1.0, 1.5, 2.0, 4.0}) {
                // The sky the server sent at second 0 puts the body at `first`; the one at second 1, at `moved`.
                SkyDraw.Celestial earth = body("sol/earth", CelestialKind.PLANET, now >= 1.0 ? moved : first, 0.15,
                        turning());
                CelestialPlan.Decision main = CelestialPlan.plan(List.of(earth),
                        sky -> mainGlide.pose(sky.key(), sky.direction(), sky.radiusRadians(), now), SETTINGS,
                        Optional.empty(), BodyDetail.FULL, new HashMap<>()).get(0);
                CelestialPlan.Decision viewscreen = CelestialPlan.plan(List.of(earth),
                        sky -> nestedGlide.pose(sky.key(), sky.direction(), sky.radiusRadians(), now), nested,
                        Optional.empty(), BodyDetail.SIMPLE, new HashMap<>()).get(0);
                assertEquals(main.pose(), viewscreen.pose(), "one direction and size for every view, at " + now);
                glided |= !main.pose().direction().equals(first) && !main.pose().direction().equals(moved);
                assertEquals(BodyDetail.FULL, main.detail());
                assertEquals(BodyDetail.SIMPLE, viewscreen.detail(), "only the detail differs, by the pass's own cap");
            }
            assertTrue(glided, "and the comparison included the middle of a glide, not only its ends");
            // The turn is one function of the game time, whichever pass asks.
            assertEquals(BodySpin.angleAt(turning(), 777L, 0.5f), 1.25 + 2.0 * Math.PI * (777.5 % 2_400.0) / 2_400.0,
                    1.0e-12);
        }
    }

    @Nested
    @DisplayName("the inspection record")
    class Inspection {

        @Test
        @DisplayName("a disc is CAPPED only when the cap is a disc and the body is big enough to be more")
        void discOutcome() {
            assertEquals(SkyDiagnostics.Outcome.DISC_CAPPED, SkyDiagnostics.discOutcome(40.0, BodyDetail.DISC));
            assertEquals(SkyDiagnostics.Outcome.DISC_SMALL, SkyDiagnostics.discOutcome(4.0, BodyDetail.DISC));
            // Held a disc by the hysteresis just past the boundary, with no setting asking for it: small, not capped.
            assertEquals(BodyDetail.DISC, BodyDetail.choose(11.0, BodyDetail.DISC, BodyDetail.FULL));
            assertEquals(SkyDiagnostics.Outcome.DISC_SMALL, SkyDiagnostics.discOutcome(11.0, BodyDetail.FULL));
            assertEquals(SkyDiagnostics.Outcome.DISC_SMALL, SkyDiagnostics.discOutcome(11.0, BodyDetail.SIMPLE));
        }

        @Test
        @DisplayName("a committed frame reads back whole, and a reset forgets it")
        void records() {
            SkyDiagnostics diagnostics = new SkyDiagnostics();
            assertTrue(diagnostics.last().isEmpty());
            diagnostics.begin();
            diagnostics.record(new SkyDiagnostics.Entry(new CelestialKey("voidcraft", "sol/earth"),
                    SurfaceCategory.TERRAN, false, 3, 412.5, BodyDetail.FULL, SkyDiagnostics.Outcome.CUBE, 1.5, true,
                    0.075));
            diagnostics.record(new SkyDiagnostics.Entry(new CelestialKey("voidcraft", "sol/luna"),
                    SurfaceCategory.BARREN, false, 2, 6.0, BodyDetail.DISC, SkyDiagnostics.Outcome.CULLED_OCCLUDED,
                    0.0, true, 0.075));
            diagnostics.commit(48_000L, 0.5f, false, 17L, true, 85_000L, Optional.of("unsupported sky version"));
            SkyDiagnostics.Frame frame = diagnostics.last().orElseThrow();
            assertEquals(1L, frame.number());
            assertEquals(2, frame.entries().size());
            assertEquals(1, frame.count(SkyDiagnostics.Outcome.CUBE));
            assertEquals(1, frame.drawn(), "one drawn, one culled");
            List<String> lines = frame.lines();
            assertTrue(lines.get(0).contains("game time 48000") && lines.get(0).contains("main view")
                    && lines.get(0).contains("sky revision 17"), lines.get(0));
            assertTrue(lines.stream().anyMatch(line -> line.contains("voidcraft:sol/earth terran rank 3")
                    && line.contains("412.5 px") && line.contains("FULL") && line.contains("CUBE")), lines.toString());
            assertTrue(lines.stream().anyMatch(line -> line.contains("CULLED_OCCLUDED")), lines.toString());
            assertTrue(lines.stream().anyMatch(line -> line.contains("refused: unsupported sky version")),
                    "a sky the client could not read is named with its reason");
            diagnostics.begin();
            diagnostics.commit(1L, 0.0f, true, 1L, false, 0L, Optional.empty());
            assertEquals(2L, diagnostics.last().orElseThrow().number());
            assertTrue(diagnostics.last().orElseThrow().secondaryPass());
            assertTrue(diagnostics.last().orElseThrow().lines().get(0).contains("no sky from the server"));
            diagnostics.reset();
            assertTrue(diagnostics.last().isEmpty());
        }

        @Test
        @DisplayName("a body with no star to light it says so, since it will be drawn dark")
        void unlit() {
            SkyDiagnostics diagnostics = new SkyDiagnostics();
            diagnostics.begin();
            diagnostics.record(new SkyDiagnostics.Entry(new CelestialKey("voidcraft", "rogue"),
                    SurfaceCategory.FROZEN, false, 0, 50.0, BodyDetail.SIMPLE, SkyDiagnostics.Outcome.CUBE, 0.0, false,
                    0.075));
            diagnostics.commit(0L, 0.0f, false, 1L, true, 0L, Optional.empty());
            assertTrue(diagnostics.last().orElseThrow().lines().stream()
                    .anyMatch(line -> line.contains("no star to light it")));
        }

        @Test
        @DisplayName("a committed frame is immutable: later records do not leak into it")
        void immutable() {
            SkyDiagnostics diagnostics = new SkyDiagnostics();
            diagnostics.begin();
            diagnostics.commit(1L, 0.0f, false, 1L, true, 0L, Optional.empty());
            SkyDiagnostics.Frame first = diagnostics.last().orElseThrow();
            diagnostics.begin();
            diagnostics.record(new SkyDiagnostics.Entry(new CelestialKey("a", "b"), SurfaceCategory.BARREN, false, 0,
                    1.0, BodyDetail.DISC, SkyDiagnostics.Outcome.DISC_SMALL, 0.0, false, 0.0));
            assertSame(first, diagnostics.last().orElseThrow());
            assertEquals(0, first.entries().size());
        }
    }

    @Nested
    @DisplayName("every category with every trait")
    class Combinations {

        @Test
        @DisplayName("1,296 looks (every category x air x clouds x ring x night side x tilt x spin) validate, present, "
                + "round-trip the wire, and plan to something finite and drawable")
        void everyCombination() {
            SkyProjectionCodec codec = new SkyProjectionCodec();
            int combinations = 0;
            for (SurfaceCategory category : SurfaceCategory.values()) {
                for (int air : new int[] {0, 800}) {
                    for (int clouds : new int[] {0, 800}) {
                        for (boolean ring : new boolean[] {false, true}) {
                            for (int night : new int[] {0, 75, 375}) {
                                for (int tilt : new int[] {0, 2_900, 3_132}) {
                                    for (long period : new long[] {0L, 1_800L}) {
                                        BodyLook look = new BodyLook(3_000_000_000L, period, 100L, tilt, category,
                                                0x6FB4FF, air, air == 0 ? 0 : 40, clouds, ring ? 1_350 : 0,
                                                ring ? 1_900 : 0, ring ? 0xDDEEFF : 0, night);
                                        BodyPresentation presentation = BodyPresentation.of(look,
                                                new WorldVector(0.0, Math.cos(tilt / 1_000.0),
                                                        Math.sin(tilt / 1_000.0)), 0.5, period == 0L ? 0.0
                                                        : 2.0 * Math.PI / period, Optional.of(new WorldVector(1, 0, 0)),
                                                3);
                                        CelestialProjection projection = new CelestialProjection(
                                                new CelestialKey("voidcraft", "combination"), CelestialKind.PLANET,
                                                at(0.1), 0.05, SpaceLod.NEAR_FIELD, SkyAppearance.OCEAN_BLUE,
                                                Optional.of(presentation));
                                        SkyProjection decoded = codec.decode(codec.encode(
                                                new SkyProjection(true, 1L, List.of(projection), 0)));
                                        BodyPresentation back = decoded.bodies().get(0).presentation().orElseThrow();
                                        String what = category + " air " + air + " clouds " + clouds + " ring " + ring
                                                + " night " + night + " tilt " + tilt + " period " + period;
                                        assertEquals(category, back.category(), what);
                                        assertEquals(presentation.nightLight(), back.nightLight(), what);
                                        assertEquals(presentation.cloudCover(), back.cloudCover(), what);
                                        assertEquals(presentation.atmosphereDensity(), back.atmosphereDensity(), what);
                                        assertEquals(presentation.hasRing(), back.hasRing(), what);
                                        assertEquals(period == 0L, back.spinRadiansPerTick() == 0.0, what);

                                        SkyDraw.Celestial body = body("combination", CelestialKind.PLANET, at(0.1),
                                                0.05, back);
                                        CelestialPlan.Decision plan = CelestialPlan.plan(List.of(body),
                                                PlanetVisualsTest::still, SETTINGS, Optional.empty(), BodyDetail.FULL,
                                                new HashMap<>()).get(0);
                                        assertTrue(Double.isFinite(plan.reachRadians()) && plan.reachRadians() > 0.05,
                                                what + ": reach " + plan.reachRadians());
                                        DayNightLook day = DayNightLook.of(back);
                                        assertTrue(day.terminatorFrom() < day.terminatorTo()
                                                && day.nightLight() >= 0.0 && day.nightLight() <= 0.375, what);
                                        combinations++;
                                    }
                                }
                            }
                        }
                    }
                }
            }
            assertEquals(9 * 2 * 2 * 2 * 3 * 3 * 2, combinations);
        }
    }

    @Nested
    @DisplayName("accessibility")
    class Accessibility {

        private SkySettings settings(boolean secondary, boolean motionReduced, boolean flashReduced) {
            return new SkySettings(true, secondary, PIXEL, motionReduced, flashReduced, false);
        }

        @Test
        @DisplayName("less flashing caps a star's glare, and the viewscreen's nested pass draws it dimmer still")
        void glare() {
            assertEquals(1.0f, BodyEffects.glare(settings(false, false, false)), 0.0f);
            assertEquals(0.45f, BodyEffects.glare(settings(false, false, true)), 0.0f);
            assertEquals(0.6f, BodyEffects.glare(settings(true, false, false)), 1.0e-6f);
            assertEquals(0.27f, BodyEffects.glare(settings(true, false, true)), 1.0e-6f);
            assertTrue(BodyEffects.glare(settings(false, true, false)) == BodyEffects.GLARE_PEAK,
                    "reduced motion is not reduced flashing: the glare does not change with it");
        }

        @Test
        @DisplayName("less motion stops the cloud deck's drift and leaves only its turn with the body")
        void cloudDeck() {
            SkySettings moving = settings(false, false, false);
            SkySettings still = settings(false, true, false);
            double spin = 2.0;
            double atZero = BodyEffects.cloudDeck(still, spin, 0.0);
            assertEquals(spin * BodyEffects.DECK_SPIN_RATIO, atZero, 1.0e-12, "the deck turns 15% faster than the "
                    + "ground, by the authoritative spin alone");
            assertEquals(atZero, BodyEffects.cloudDeck(still, spin, 12_345.678), 0.0,
                    "with reduced motion no clock moves it");
            assertTrue(BodyEffects.cloudDeck(moving, spin, 500.0) != BodyEffects.cloudDeck(moving, spin, 0.0),
                    "without it the deck drifts on the client's clock");
            double drifted = BodyEffects.cloudDeck(moving, spin, 100.0);
            assertEquals(atZero + 100.0 * BodyEffects.DECK_DRIFT_RADIANS_PER_SECOND, drifted, 1.0e-12);
        }

        @Test
        @DisplayName("the deck's turn is always one turn's worth, however long the session or the spin")
        void cloudDeckStaysInATurn() {
            SkySettings moving = settings(false, false, false);
            for (double spin : new double[] {0.0, 1.0, 50.0, 1.0e6}) {
                for (double clock : new double[] {0.0, 99_999.9, 100_000.0, 1.0e9}) {
                    double deck = BodyEffects.cloudDeck(moving, spin, clock);
                    assertTrue(deck >= 0.0 && deck < 2.0 * Math.PI, "deck " + deck + " at spin " + spin + " clock "
                            + clock);
                }
            }
        }

        @Test
        @DisplayName("the colour-safe palette changes every appearance's colour and, through the scene, never a "
                + "body's place or size")
        void colourSafe() {
            for (SkyAppearance appearance : SkyAppearance.values()) {
                int normal = SkyPalette.rgbOf(appearance, false);
                int safe = SkyPalette.rgbOf(appearance, true);
                assertTrue(normal >= 0 && normal <= 0xFFFFFF && safe >= 0 && safe <= 0xFFFFFF, appearance.toString());
                assertNotEquals(normal, safe, appearance + " has a colour-safe colour of its own");
            }
            CelestialProjection planet = new CelestialProjection(new CelestialKey("voidcraft", "sol/earth"),
                    CelestialKind.PLANET, at(0.1), 0.15, SpaceLod.NEAR_FIELD, SkyAppearance.OCEAN_BLUE,
                    Optional.of(look(SurfaceCategory.TERRAN, 3, 180, 40, 0)));
            SkyProjection sky = new SkyProjection(true, 1L, List.of(planet), 0);
            SkyDraw.Celestial normal = celestial(SkyScene.build(sky, SETTINGS));
            SkyDraw.Celestial safe = celestial(SkyScene.build(sky, new SkySettings(true, false, PIXEL, false, false,
                    true)));
            assertNotEquals(normal.rgb(), safe.rgb(), "the colour changes");
            assertEquals(normal.direction(), safe.direction(), "a palette never moves a body");
            assertEquals(normal.radiusRadians(), safe.radiusRadians(), 0.0, "or resizes it");
            assertEquals(normal.presentation(), safe.presentation(), "or changes how it turns or is lit");
        }

        private SkyDraw.Celestial celestial(SkyScene.Frame frame) {
            return frame.draws().stream().filter(SkyDraw.Celestial.class::isInstance)
                    .map(SkyDraw.Celestial.class::cast).findFirst().orElseThrow();
        }
    }

    @Nested
    @DisplayName("golden face maps")
    class Golden {

        /**
         * The SHA-256 of each category's atlas for one fixed key, pinned so a change to what a category looks like is
         * a deliberate one: it fails here, and the pinned digest is updated in the same change as the pictures that
         * show the difference.
         */
        private final Map<SurfaceCategory, String> pinned = new EnumMap<>(SurfaceCategory.class);

        {
            pinned.put(SurfaceCategory.TERRAN, "3c816621723d1550f43e4f12be6f4ad0a7610ef0783e6dccdceab38f23d5cf51");
            pinned.put(SurfaceCategory.DESERT, "6ebd1927fef3b249bc2be6cef8c6581f98481298ff5faa29aaa7c2cbbedf1e2e");
            pinned.put(SurfaceCategory.FROZEN, "8d62fac886135188ffd5b79ca4b29494059bd03039d3d3cc36ed9f25e2a8a2e6");
            pinned.put(SurfaceCategory.VOLCANIC, "6ff8ce3465ce93ecf672892fc35374829e1fd1a6c3bbd0f73b287c00407a4887");
            pinned.put(SurfaceCategory.OCEANIC, "2ddccd47f8563787b598e05635280a8ace3921f2073e4a883f02505b34cb272f");
            pinned.put(SurfaceCategory.BARREN, "139a2906ed6f0ff3c9da231a0f08a9febb2060b4bd9cf331ccd89cbaf538534d");
            pinned.put(SurfaceCategory.IRRADIATED, "f36011ca61cb03b920547dc25e1585dc95c3f1f763af63b485f16160b00263dc");
            pinned.put(SurfaceCategory.GAS_GIANT, "6750630619d9b791ec5df769ef95dd2f576bac59adea266c55ba0a38aa17e4cd");
            pinned.put(SurfaceCategory.STELLAR, "d3871b7034891f924d3a4aa2728e7b71c9989f5b2c683cb1aa1d20c849318b1b");
        }

        private String digest(SurfaceCategory category) {
            int[] pixels = CelestialTextures.paint(new CelestialKey("voidcraft", "golden/" + category.id()), category);
            ByteBuffer bytes = ByteBuffer.allocate(pixels.length * 4);
            for (int pixel : pixels) {
                bytes.putInt(pixel);
            }
            try {
                byte[] hash = MessageDigest.getInstance("SHA-256").digest(bytes.array());
                StringBuilder hex = new StringBuilder();
                for (byte b : hash) {
                    hex.append(String.format("%02x", b));
                }
                return hex.toString();
            } catch (NoSuchAlgorithmException impossible) {
                throw new AssertionError(impossible);
            }
        }

        @Test
        @DisplayName("every category paints its own picture, the same every time, and no two are alike")
        void everyCategory() {
            Map<String, SurfaceCategory> seen = new HashMap<>();
            for (SurfaceCategory category : SurfaceCategory.values()) {
                String first = digest(category);
                assertEquals(first, digest(category), category + " is deterministic");
                SurfaceCategory other = seen.put(first, category);
                assertEquals(null, other, category + " paints the same picture as " + other);
            }
            assertNotEquals(digest(SurfaceCategory.TERRAN), digest(SurfaceCategory.OCEANIC));
        }

        @Test
        @DisplayName("every category's atlas is the one pinned: a change to a look is a deliberate change")
        void pinnedDigests() {
            List<String> mismatches = new ArrayList<>();
            for (SurfaceCategory category : SurfaceCategory.values()) {
                String actual = digest(category);
                if (!actual.equals(pinned.get(category))) {
                    mismatches.add("pinned.put(SurfaceCategory." + category + ", \"" + actual + "\");");
                }
            }
            assertEquals(List.of(), mismatches, "an atlas changed; if that was meant, pin the new digests");
        }
    }
}
