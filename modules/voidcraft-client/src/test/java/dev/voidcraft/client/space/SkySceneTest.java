package dev.voidcraft.client.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.bridge.AccessibilityConfig;
import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.CelestialKind;
import dev.voidcraft.model.celestial.CelestialProjection;
import dev.voidcraft.model.celestial.SkyAppearance;
import dev.voidcraft.model.celestial.SpaceLod;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * ADR-0109 D14: the sky as pure data. A projection and some settings become a list of draw
 * primitives, with no Minecraft in sight, so everything the renderer decides is testable here.
 */
class SkySceneTest {

    private static final double PIXEL = 0.001;
    private static final SkySettings FANCY = new SkySettings(true, false, PIXEL, false, false, false);
    private static final SkySettings FAST = new SkySettings(false, false, PIXEL, false, false, false);

    private static WorldVector unit(double x, double y, double z) {
        double length = Math.sqrt(x * x + y * y + z * z);
        return new WorldVector(x / length, y / length, z / length);
    }

    private static CelestialProjection entry(String path, CelestialKind kind, WorldVector direction, double angular,
            SpaceLod lod, SkyAppearance look) {
        return new CelestialProjection(new CelestialKey("voidcraft", path), kind, direction, angular, lod, look);
    }

    private static SkyProjection sky(CelestialProjection... bodies) {
        return new SkyProjection(true, 1L, List.of(bodies), 0);
    }

    private static List<SkyDraw> bodiesOnly(SkyScene.Frame frame) {
        return frame.draws().subList(frame.starCount() + frame.dustCount(), frame.draws().size());
    }

    @Nested
    @DisplayName("stars and the omitted sky")
    class Stars {

        @Test
        @DisplayName("an omitted projection draws only the client's own stars")
        void omitted() {
            SkyScene.Frame frame = SkyScene.build(SkyProjection.omitted(), FANCY);
            assertEquals(2_400, frame.starCount());
            assertEquals(0, frame.dustCount());
            assertEquals(0, frame.bodyCount());
            assertEquals(2_400, frame.draws().size());
            assertTrue(frame.draws().stream().allMatch(draw -> draw instanceof SkyDraw.Point));
        }

        @Test
        @DisplayName("ADR-0194: in Andromeda the stars are Andromeda's")
        void andromeda() {
            SkyProjection there = new SkyProjection(true, 1L, List.of(), 0,
                    java.util.Optional.of(ViewerGalaxy.ANDROMEDA));
            assertEquals(((SkyDraw.Point) SkyScene.build(there, FANCY).draws().get(7)).direction(),
                    Starfield.generate(2_400, false, GalaxyBackdrop.Sky.ANDROMEDA).get(7).direction());
        }

        @Test
        @DisplayName("fancy draws 2,400 stars, fast draws 800, and a secondary pass draws 800 even when fancy")
        void starCounts() {
            assertEquals(2_400, SkyScene.build(SkyProjection.omitted(), FANCY).starCount());
            assertEquals(800, SkyScene.build(SkyProjection.omitted(), FAST).starCount());
            SkySettings secondary = new SkySettings(true, true, PIXEL, false, false, false);
            assertEquals(800, SkyScene.build(SkyProjection.omitted(), secondary).starCount());
        }

        @Test
        @DisplayName("no star is smaller than three quarters of a pixel, and a larger one is left alone")
        void starSizeFloor() {
            for (SkyDraw draw : SkyScene.build(SkyProjection.omitted(), FANCY).draws()) {
                assertTrue(((SkyDraw.Point) draw).radiusRadians() >= 0.75 * PIXEL - 1.0e-15);
            }
            SkySettings fine = new SkySettings(true, false, 1.0e-6, false, false, false);
            for (SkyDraw draw : SkyScene.build(SkyProjection.omitted(), fine).draws()) {
                assertTrue(((SkyDraw.Point) draw).radiusRadians() >= Starfield.MIN_RADIUS_RADIANS - 1.0e-15);
            }
        }
    }

    @Nested
    @DisplayName("levels of detail")
    class Levels {

        @Test
        @DisplayName("an impostor is a point, and a shell and near-field entry are discs")
        void onePerLevel() {
            WorldVector a = unit(1, 0, 0);
            WorldVector b = unit(0, 1, 0);
            WorldVector c = unit(0, 0, 1);
            SkyScene.Frame frame = SkyScene.build(sky(
                    entry("impostor", CelestialKind.PLANET, a, 4.0e-5, SpaceLod.IMPOSTOR, SkyAppearance.OCEAN_BLUE),
                    entry("shell", CelestialKind.PLANET, b, 5.0e-3, SpaceLod.SHELL, SkyAppearance.ROCKY_RED),
                    entry("near", CelestialKind.PLANET, c, 0.05, SpaceLod.NEAR_FIELD, SkyAppearance.CLOUDY_PALE)),
                    FANCY);
            List<SkyDraw> bodies = bodiesOnly(frame);
            assertEquals(3, frame.bodyCount());
            assertTrue(bodies.get(0) instanceof SkyDraw.Point);
            assertTrue(bodies.get(1) instanceof SkyDraw.Disc);
            assertTrue(bodies.get(2) instanceof SkyDraw.Disc);
            assertEquals(a, ((SkyDraw.Point) bodies.get(0)).direction());
            assertEquals(5.0e-3, ((SkyDraw.Disc) bodies.get(1)).radiusRadians());
            assertEquals(0.05, ((SkyDraw.Disc) bodies.get(2)).radiusRadians());
        }

        @Test
        @DisplayName("a body smaller than three quarters of a pixel is raised to that, so it can be seen")
        void pixelFloor() {
            SkyScene.Frame frame = SkyScene.build(sky(entry("tiny", CelestialKind.PLANET, unit(1, 0, 0), 2.0e-5,
                    SpaceLod.IMPOSTOR, SkyAppearance.OCEAN_BLUE)), FANCY);
            assertEquals(0.75 * PIXEL, ((SkyDraw.Point) bodiesOnly(frame).get(0)).radiusRadians(), 1.0e-15);
        }

        @Test
        @DisplayName("an entry below the defensive floor is not drawn, and one just above it is")
        void defensiveFloor() {
            SkyScene.Frame frame = SkyScene.build(sky(
                    entry("gone", CelestialKind.PLANET, unit(1, 0, 0), 1.0e-9, SpaceLod.IMPOSTOR,
                            SkyAppearance.OCEAN_BLUE),
                    entry("seen", CelestialKind.PLANET, unit(0, 1, 0), 1.0e-5, SpaceLod.IMPOSTOR,
                            SkyAppearance.OCEAN_BLUE)), FANCY);
            assertEquals(1, frame.bodyCount());
            assertEquals(unit(0, 1, 0), ((SkyDraw.Point) bodiesOnly(frame).get(0)).direction());
        }

        @Test
        @DisplayName("a star disc glows, and a planet disc is lit from the largest star's direction")
        void lighting() {
            WorldVector sun = unit(0, 0, -1);
            SkyScene.Frame lit = SkyScene.build(sky(
                    entry("sun", CelestialKind.STAR, sun, 0.07, SpaceLod.NEAR_FIELD, SkyAppearance.STAR_YELLOW),
                    entry("planet", CelestialKind.PLANET, unit(1, 0, 0), 0.01, SpaceLod.SHELL,
                            SkyAppearance.ROCKY_RED)), FANCY);
            SkyDraw.Disc star = (SkyDraw.Disc) bodiesOnly(lit).get(0);
            SkyDraw.Disc planet = (SkyDraw.Disc) bodiesOnly(lit).get(1);
            assertTrue(star.glow());
            assertEquals(Optional.empty(), star.lightDirection());
            assertFalse(planet.glow());
            assertEquals(Optional.of(sun), planet.lightDirection());

            SkyScene.Frame unlit = SkyScene.build(sky(entry("planet", CelestialKind.PLANET, unit(1, 0, 0), 0.01,
                    SpaceLod.SHELL, SkyAppearance.ROCKY_RED)), FANCY);
            assertEquals(Optional.empty(), ((SkyDraw.Disc) bodiesOnly(unlit).get(0)).lightDirection());
        }

        @Test
        @DisplayName("an asteroid and a station are drawn like any other body, by their level of detail")
        void otherKinds() {
            SkyScene.Frame frame = SkyScene.build(sky(
                    entry("rock", CelestialKind.ASTEROID, unit(1, 0, 0), 3.0e-3, SpaceLod.SHELL,
                            SkyAppearance.ROCK_DARK),
                    entry("far_rock", CelestialKind.ASTEROID, unit(0, 1, 0), 5.0e-5, SpaceLod.IMPOSTOR,
                            SkyAppearance.ROCK_DARK)), FANCY);
            assertTrue(bodiesOnly(frame).get(0) instanceof SkyDraw.Disc);
            assertTrue(bodiesOnly(frame).get(1) instanceof SkyDraw.Point);
        }
    }

    @Nested
    @DisplayName("dust: a flat region drawn from a direction and an angle")
    class Dust {

        private SkyScene.Frame dustOf(double angular, SkySettings settings) {
            return SkyScene.build(sky(entry("belt", CelestialKind.FIELD, unit(0.3, -0.9, 0.2), angular,
                    SpaceLod.NEAR_FIELD, SkyAppearance.DUST_GREY)), settings);
        }

        @Test
        @DisplayName("the grain count is round(angle / 0.0004), at least 24, at most 600 fancy and 200 fast")
        void counts() {
            assertEquals(50, dustOf(0.02, FANCY).dustCount());
            assertEquals(50, dustOf(0.02, FAST).dustCount());
            assertEquals(24, dustOf(1.0e-4, FANCY).dustCount());
            assertEquals(600, dustOf(0.5, FANCY).dustCount());
            assertEquals(200, dustOf(0.5, FAST).dustCount());
        }

        @Test
        @DisplayName("every grain lies on the horizontal disc: u + tan(a) * r * (cos t, 0, sin t), normalised")
        void geometry() {
            double angular = 0.15;
            WorldVector u = unit(0.3, -0.9, 0.2);
            SkyScene.Frame frame = dustOf(angular, FANCY);
            double t = Math.tan(angular);
            double maxOffset = 0;
            double sumX = 0;
            double sumZ = 0;
            int grains = 0;
            for (SkyDraw draw : frame.draws().subList(frame.starCount(), frame.starCount() + frame.dustCount())) {
                SkyDraw.Point grain = (SkyDraw.Point) draw;
                WorldVector d = grain.direction();
                assertEquals(1.0, d.length(), 1.0e-9);
                double scale = u.y() / d.y();
                double offsetX = d.x() * scale - u.x();
                double offsetY = d.y() * scale - u.y();
                double offsetZ = d.z() * scale - u.z();
                assertEquals(0.0, offsetY, 1.0e-9, "a grain left the horizontal plane");
                double offset = Math.hypot(offsetX, offsetZ);
                assertTrue(offset <= t + 1.0e-9, "a grain is outside the disc: " + offset + " > " + t);
                maxOffset = Math.max(maxOffset, offset);
                sumX += offsetX;
                sumZ += offsetZ;
                grains++;
            }
            assertTrue(maxOffset > 0.85 * t, "the grains do not reach the rim: " + maxOffset + " of " + t);
            assertTrue(Math.hypot(sumX, sumZ) / grains < 0.2 * t, "the grains are not centred on the disc");
        }

        @Test
        @DisplayName("grains are deterministic from the region's key, and two regions differ")
        void deterministicPerKey() {
            assertEquals(dustOf(0.05, FANCY), dustOf(0.05, FANCY));
            SkyScene.Frame other = SkyScene.build(sky(entry("other_belt", CelestialKind.FIELD, unit(0.3, -0.9, 0.2),
                    0.05, SpaceLod.NEAR_FIELD, SkyAppearance.DUST_GREY)), FANCY);
            assertNotEquals(dustOf(0.05, FANCY).draws(), other.draws());
        }

        @Test
        @DisplayName("dust is drawn after the stars and before the bodies, so a body is never hidden by dust")
        void order() {
            SkyScene.Frame frame = SkyScene.build(sky(
                    entry("belt", CelestialKind.FIELD, unit(1, -1, 0), 0.05, SpaceLod.NEAR_FIELD,
                            SkyAppearance.DUST_GREY),
                    entry("planet", CelestialKind.PLANET, unit(0, 1, 0), 0.01, SpaceLod.SHELL,
                            SkyAppearance.OCEAN_BLUE)), FANCY);
            List<SkyDraw> draws = frame.draws();
            assertTrue(draws.get(frame.starCount() + frame.dustCount()) instanceof SkyDraw.Disc);
            assertTrue(draws.get(frame.starCount()) instanceof SkyDraw.Point);
        }
    }

    @Nested
    @DisplayName("bounds")
    class Bounds {

        @Test
        @DisplayName("stars plus dust plus bodies never exceed 3,200 draws: 250 bodies trim the dust to exactly 550")
        void drawCap() {
            List<CelestialProjection> bodies = new ArrayList<>();
            for (int i = 0; i < 250; i++) {
                bodies.add(entry("rock_" + i, CelestialKind.ASTEROID, unit(1, 0.01 * i, 1), 3.0e-3, SpaceLod.SHELL,
                        SkyAppearance.ROCK_DARK));
            }
            for (int i = 0; i < 6; i++) {
                bodies.add(entry("belt_" + i, CelestialKind.FIELD, unit(1, -1, i * 0.1), 0.5, SpaceLod.NEAR_FIELD,
                        SkyAppearance.DUST_GREY));
            }
            SkyScene.Frame frame = SkyScene.build(new SkyProjection(true, 1L, bodies, 0), FANCY);
            assertEquals(2_400, frame.starCount());
            assertEquals(256, frame.bodyCount());
            assertEquals(550, frame.dustCount());
            assertEquals(250, bodiesOnly(frame).size());
            assertEquals(SkyScene.MAX_DRAWS, frame.draws().size());
            assertEquals(3_200, SkyScene.MAX_DRAWS);
        }

        @Test
        @DisplayName("with no bodies drawn the dust is held at its own cap of 600")
        void dustCap() {
            List<CelestialProjection> belts = new ArrayList<>();
            for (int i = 0; i < 6; i++) {
                belts.add(entry("belt_" + i, CelestialKind.FIELD, unit(1, -1, i * 0.1), 0.5, SpaceLod.NEAR_FIELD,
                        SkyAppearance.DUST_GREY));
            }
            SkyScene.Frame frame = SkyScene.build(new SkyProjection(true, 1L, belts, 0), FANCY);
            assertEquals(600, frame.dustCount());
            assertEquals(2_400 + 600, frame.draws().size());
        }

        @Test
        @DisplayName("building the same input twice gives equal frames")
        void deterministic() {
            SkyProjection projection = sky(
                    entry("sun", CelestialKind.STAR, unit(0, 0, -1), 0.07, SpaceLod.NEAR_FIELD,
                            SkyAppearance.STAR_YELLOW),
                    entry("belt", CelestialKind.FIELD, unit(1, -1, 0), 0.05, SpaceLod.NEAR_FIELD,
                            SkyAppearance.DUST_GREY));
            assertEquals(SkyScene.build(projection, FANCY), SkyScene.build(projection, FANCY));
        }
    }

    @Nested
    @DisplayName("accessibility")
    class Accessibility {

        private boolean anyTwinkle(SkySettings settings) {
            return SkyScene.build(sky(entry("sun", CelestialKind.STAR, unit(0, 0, -1), 0.07, SpaceLod.NEAR_FIELD,
                    SkyAppearance.STAR_YELLOW)), settings).draws().stream().anyMatch(draw ->
                            draw instanceof SkyDraw.Point point && point.twinkle());
        }

        @Test
        @DisplayName("stars twinkle by default, and neither reduced motion nor reduced flash allows it")
        void twinkle() {
            assertTrue(anyTwinkle(FANCY));
            assertFalse(anyTwinkle(new SkySettings(true, false, PIXEL, true, false, false)));
            assertFalse(anyTwinkle(new SkySettings(true, false, PIXEL, false, true, false)));
        }

        @Test
        @DisplayName("the colour-safe palette changes a body's colour")
        void colourSafe() {
            SkyProjection projection = sky(entry("mars", CelestialKind.PLANET, unit(1, 0, 0), 5.0e-3, SpaceLod.SHELL,
                    SkyAppearance.ROCKY_RED));
            int normal = ((SkyDraw.Disc) bodiesOnly(SkyScene.build(projection, FANCY)).get(0)).rgb();
            int safe = ((SkyDraw.Disc) bodiesOnly(SkyScene.build(projection,
                    new SkySettings(true, false, PIXEL, false, false, true))).get(0)).rgb();
            assertEquals(SkyPalette.rgbOf(SkyAppearance.ROCKY_RED, false), normal);
            assertEquals(SkyPalette.rgbOf(SkyAppearance.ROCKY_RED, true), safe);
            assertNotEquals(normal, safe);
        }
    }

    @Nested
    @DisplayName("settings")
    class Settings {

        @Test
        @DisplayName("from() derives the pixel angle from the field of view and the viewport, and maps the flags")
        void from() {
            AccessibilityConfig config = new AccessibilityConfig(true, true, false, 1.0, true, true);
            SkySettings settings = SkySettings.from(config, true, true, 1.2, 1_200);
            assertEquals(0.001, settings.pixelAngleRadians(), 1.0e-12);
            assertTrue(settings.fancy());
            assertTrue(settings.secondaryPass());
            assertTrue(settings.motionReduced());
            assertTrue(settings.flashReduced());
            assertTrue(settings.colorSafePalette());
            SkySettings defaults = SkySettings.from(AccessibilityConfig.defaults(), false, false, 1.2, 1_200);
            assertFalse(defaults.fancy() || defaults.secondaryPass() || defaults.motionReduced()
                    || defaults.flashReduced() || defaults.colorSafePalette());
        }

        @Test
        @DisplayName("a viewport of no pixels or a field of view that is not positive and finite is refused")
        void refusals() {
            AccessibilityConfig config = AccessibilityConfig.defaults();
            assertThrows(IllegalArgumentException.class, () -> SkySettings.from(config, true, false, 1.2, 0));
            assertThrows(IllegalArgumentException.class, () -> SkySettings.from(config, true, false, 0.0, 1_080));
            assertThrows(IllegalArgumentException.class,
                    () -> SkySettings.from(config, true, false, Double.NaN, 1_080));
            assertThrows(IllegalArgumentException.class, () -> new SkySettings(true, false, 0.0, false, false, false));
        }
    }

    @Nested
    @DisplayName("an object that is real blocks")
    class Simulated {

        @Test
        @DisplayName("a SIMULATED entry draws nothing and is not counted, while a neighbour of the same size still "
                + "draws")
        void noGlyphForRealBlocks() {
            CelestialProjection real = entry("real_rock", CelestialKind.ASTEROID, unit(1, 0, 0), 0.2,
                    SpaceLod.SIMULATED, SkyAppearance.ROCK_DARK);
            CelestialProjection glyph = entry("far_rock", CelestialKind.ASTEROID, unit(0, 0, 1), 0.2,
                    SpaceLod.NEAR_FIELD, SkyAppearance.ROCK_DARK);
            SkyScene.Frame without = SkyScene.build(sky(glyph), FANCY);
            SkyScene.Frame with = SkyScene.build(sky(real, glyph), FANCY);
            assertEquals(without.bodyCount(), with.bodyCount());
            assertEquals(without.draws(), with.draws());
            assertEquals(1, bodiesOnly(with).size());
            SkyScene.Frame onlyReal = SkyScene.build(sky(real), FANCY);
            assertEquals(0, onlyReal.bodyCount());
            assertEquals(0, bodiesOnly(onlyReal).size());
        }

        @Test
        @DisplayName("a SIMULATED entry does not become the light the other bodies are shaded by")
        void notALightSource() {
            CelestialProjection sun = entry("sun", CelestialKind.STAR, unit(0, 1, 0), 0.01, SpaceLod.NEAR_FIELD,
                    SkyAppearance.STAR_YELLOW);
            CelestialProjection rock = entry("rock", CelestialKind.ASTEROID, unit(1, 0, 0), 0.05,
                    SpaceLod.NEAR_FIELD, SkyAppearance.ROCK_DARK);
            CelestialProjection real = entry("station", CelestialKind.STATION, unit(0, 0, 1), 0.2,
                    SpaceLod.SIMULATED, SkyAppearance.STATION_STEEL);
            assertEquals(SkyScene.build(sky(sun, rock), FANCY).draws(),
                    SkyScene.build(sky(sun, rock, real), FANCY).draws());
        }
    }

    @Nested
    @DisplayName("an anomaly and a vessel (Issue #38 slice 3)")
    class AnomaliesAndVessels {

        private SkyDraw.Disc theDisc(SkySettings settings, SpaceLod lod, CelestialProjection... others) {
            CelestialProjection[] bodies = new CelestialProjection[others.length + 1];
            bodies[0] = entry("ion", CelestialKind.ANOMALY, unit(1, 0, 0), 0.16, lod, SkyAppearance.ION_CURRENT);
            System.arraycopy(others, 0, bodies, 1, others.length);
            List<SkyDraw> drawn = bodiesOnly(SkyScene.build(sky(bodies), settings));
            return (SkyDraw.Disc) drawn.stream().filter(draw -> draw instanceof SkyDraw.Disc disc
                    && disc.direction().equals(unit(1, 0, 0))).findFirst().orElseThrow();
        }

        @Test
        @DisplayName("an anomaly in the near field is one translucent glowing disc with no lit side, and it pulses")
        void anomalyDisc() {
            CelestialProjection sun = entry("sun", CelestialKind.STAR, unit(0, 0, -1), 0.07, SpaceLod.NEAR_FIELD,
                    SkyAppearance.STAR_YELLOW);
            SkyScene.Frame frame = SkyScene.build(sky(
                    entry("ion", CelestialKind.ANOMALY, unit(1, 0, 0), 0.16, SpaceLod.NEAR_FIELD,
                            SkyAppearance.ION_CURRENT), sun), FANCY);
            assertEquals(2, frame.bodyCount());
            // Found by its direction: an unpresented star is drawn before every other glyph (behind), an anomaly after.
            SkyDraw.Disc ion = bodiesOnly(frame).stream().map(SkyDraw.Disc.class::cast)
                    .filter(disc -> disc.direction().x() > 0.99).findFirst().orElseThrow();
            assertTrue(ion.glow());
            assertEquals(0.30f, ion.alpha());
            assertTrue(ion.pulses());
            assertEquals(Optional.empty(), ion.lightDirection(), "it is not a lit sphere, so a star does not light it");
            assertEquals(0.16, ion.radiusRadians());
            assertEquals(SkyPalette.rgbOf(SkyAppearance.ION_CURRENT, false), ion.rgb());
        }

        @Test
        @DisplayName("less motion or less flashing stops the pulse and changes nothing else")
        void reducedMotionDoesNotPulse() {
            SkyDraw.Disc normal = theDisc(FANCY, SpaceLod.SHELL);
            SkyDraw.Disc stillMotion = theDisc(new SkySettings(true, false, PIXEL, true, false, false), SpaceLod.SHELL);
            SkyDraw.Disc stillFlash = theDisc(new SkySettings(true, false, PIXEL, false, true, false), SpaceLod.SHELL);
            assertTrue(normal.pulses());
            assertFalse(stillMotion.pulses());
            assertFalse(stillFlash.pulses());
            assertEquals(normal, new SkyDraw.Disc(stillMotion.direction(), stillMotion.radiusRadians(),
                    stillMotion.rgb(), stillMotion.alpha(), stillMotion.glow(), stillMotion.lightDirection(), true));
            assertEquals(normal, new SkyDraw.Disc(stillFlash.direction(), stillFlash.radiusRadians(),
                    stillFlash.rgb(), stillFlash.alpha(), stillFlash.glow(), stillFlash.lightDirection(), true));
        }

        @Test
        @DisplayName("a pulsing disc swings between half and full opacity in a period of a few seconds, a still one "
                + "never changes, and the star's corona is not a pulse")
        void pulseFactor() {
            SkyDraw.Disc pulsing = theDisc(FANCY, SpaceLod.NEAR_FIELD);
            double low = Double.MAX_VALUE;
            double high = -Double.MAX_VALUE;
            for (int i = 0; i < 2_000; i++) {
                double factor = pulsing.opacityFactor(i * 0.01);
                low = Math.min(low, factor);
                high = Math.max(high, factor);
            }
            assertEquals(0.5, low, 1.0e-3);
            assertEquals(1.0, high, 1.0e-3);
            assertEquals(0.75, pulsing.opacityFactor(0.0), 1.0e-12);
            SkyDraw.Disc still = theDisc(new SkySettings(true, false, PIXEL, true, false, false), SpaceLod.NEAR_FIELD);
            for (int i = 0; i < 100; i++) {
                assertEquals(1.0, still.opacityFactor(i * 0.37), 0.0);
            }
            SkyDraw.Disc star = (SkyDraw.Disc) bodiesOnly(SkyScene.build(sky(
                    entry("sun", CelestialKind.STAR, unit(0, 1, 0), 0.07, SpaceLod.NEAR_FIELD,
                            SkyAppearance.STAR_YELLOW)), FANCY)).get(0);
            assertFalse(star.pulses());
            assertEquals(1.0, star.opacityFactor(3.3), 0.0);
        }

        @Test
        @DisplayName("an impostor anomaly is a point that does not twinkle, with or without reduced motion")
        void impostorAnomaly() {
            for (SkySettings settings : List.of(FANCY, new SkySettings(true, false, PIXEL, true, true, false))) {
                SkyScene.Frame frame = SkyScene.build(sky(entry("far_ion", CelestialKind.ANOMALY, unit(0, 1, 0),
                        4.0e-5, SpaceLod.IMPOSTOR, SkyAppearance.ION_CURRENT)), settings);
                SkyDraw.Point point = (SkyDraw.Point) bodiesOnly(frame).get(0);
                assertFalse(point.twinkle());
                assertEquals(SkyPalette.rgbOf(SkyAppearance.ION_CURRENT, settings.colorSafePalette()), point.rgb());
            }
        }

        @Test
        @DisplayName("a SIMULATED anomaly and a SIMULATED vessel draw nothing, count for nothing, and are not a light")
        void simulatedDrawsNothing() {
            CelestialProjection ion = entry("ion", CelestialKind.ANOMALY, unit(1, 0, 0), 0.4, SpaceLod.SIMULATED,
                    SkyAppearance.ION_CURRENT);
            CelestialProjection hull = entry("hull", CelestialKind.VESSEL, unit(0, 0, 1), 0.2, SpaceLod.SIMULATED,
                    SkyAppearance.VESSEL_HULL);
            SkyScene.Frame frame = SkyScene.build(sky(ion, hull), FANCY);
            assertEquals(0, frame.bodyCount());
            assertEquals(0, bodiesOnly(frame).size());
            assertEquals(SkyScene.build(SkyProjection.omitted(), FANCY).draws(), frame.draws());
        }

        @Test
        @DisplayName("a vessel is an ordinary lit disc up close, a point far away, and the sun lights it")
        void vessel() {
            WorldVector sun = unit(0, 0, -1);
            SkyScene.Frame frame = SkyScene.build(sky(
                    entry("sun", CelestialKind.STAR, sun, 0.07, SpaceLod.NEAR_FIELD, SkyAppearance.STAR_YELLOW),
                    entry("near_hull", CelestialKind.VESSEL, unit(1, 0, 0), 2.0e-3, SpaceLod.SHELL,
                            SkyAppearance.VESSEL_HULL),
                    entry("far_hull", CelestialKind.VESSEL, unit(0, 1, 0), 3.0e-5, SpaceLod.IMPOSTOR,
                            SkyAppearance.VESSEL_HULL)), FANCY);
            List<SkyDraw> bodies = bodiesOnly(frame);
            SkyDraw.Disc near = (SkyDraw.Disc) bodies.get(1);
            assertFalse(near.glow());
            assertFalse(near.pulses());
            assertEquals(1.0f, near.alpha());
            assertEquals(Optional.of(sun), near.lightDirection());
            assertEquals(SkyPalette.rgbOf(SkyAppearance.VESSEL_HULL, false), near.rgb());
            assertTrue(bodies.get(2) instanceof SkyDraw.Point);
            assertFalse(((SkyDraw.Point) bodies.get(2)).twinkle());
        }

        @Test
        @DisplayName("the colour-safe palette changes both new looks, and not into black")
        void colourSafe() {
            SkySettings safe = new SkySettings(true, false, PIXEL, false, false, true);
            for (SkyAppearance look : List.of(SkyAppearance.ION_CURRENT, SkyAppearance.VESSEL_HULL)) {
                CelestialKind kind = look == SkyAppearance.ION_CURRENT ? CelestialKind.ANOMALY : CelestialKind.VESSEL;
                CelestialProjection body = entry("thing", kind, unit(1, 0, 0), 0.05, SpaceLod.NEAR_FIELD, look);
                SkyDraw.Disc natural = (SkyDraw.Disc) bodiesOnly(SkyScene.build(sky(body), FANCY)).get(0);
                SkyDraw.Disc adjusted = (SkyDraw.Disc) bodiesOnly(SkyScene.build(sky(body), safe)).get(0);
                assertNotEquals(natural.rgb(), adjusted.rgb(), look.name());
                assertNotEquals(0, adjusted.rgb(), look.name());
            }
        }
    }
}
