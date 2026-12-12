package dev.voidcraft.model.celestial;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * Issue #40's validated body data: every value a look can carry is range-checked by name, the traits compose, and the
 * numbers the wire depends on (category ordinals, the night side's step) are pinned.
 */
class BodyLookTest {

    private static BodyLook look(SurfaceCategory category, int night) {
        return new BodyLook(1_000L, 2_400L, 0L, 409, category, 0x6FB4FF, 700, 40, 450, 0, 0, 0, night);
    }

    @Test
    @DisplayName("the categories are the nine the issue names, in an order the wire depends on")
    void categoriesArePinned() {
        assertEquals(List.of("terran", "desert", "frozen", "volcanic", "oceanic", "barren", "irradiated", "gas_giant",
                "stellar"), java.util.Arrays.stream(SurfaceCategory.values()).map(SurfaceCategory::id).toList());
        for (SurfaceCategory category : SurfaceCategory.values()) {
            assertEquals(Optional.of(category), SurfaceCategory.fromId(category.id()));
            assertTrue(category.ordinal() < 16, "a category rides in four bits beside the night side's light");
        }
        assertEquals(Optional.empty(), SurfaceCategory.fromId("cheese"));
        assertEquals(Optional.empty(), SurfaceCategory.fromId("GAS_GIANT"), "identifiers are lower case");
    }

    @Test
    @DisplayName("a body kind with no category named is drawn as what it usually is")
    void defaultsByKind() {
        assertEquals(SurfaceCategory.STELLAR, SurfaceCategory.defaultFor(CelestialKind.STAR));
        assertEquals(SurfaceCategory.TERRAN, SurfaceCategory.defaultFor(CelestialKind.PLANET));
        assertEquals(SurfaceCategory.BARREN, SurfaceCategory.defaultFor(CelestialKind.MOON));
    }

    @Test
    @DisplayName("the night side's light is 0 to 375 permille, and a plain look keeps the dim default it always had")
    void nightLightRange() {
        assertEquals(0, look(SurfaceCategory.VOLCANIC, 0).nightLightPermille());
        assertEquals(375, look(SurfaceCategory.OCEANIC, 375).nightLightPermille());
        IllegalArgumentException tooBright = assertThrows(IllegalArgumentException.class,
                () -> look(SurfaceCategory.OCEANIC, 376));
        assertTrue(tooBright.getMessage().contains("night light"), tooBright.getMessage());
        assertThrows(IllegalArgumentException.class, () -> look(SurfaceCategory.OCEANIC, -1));
        assertEquals(75, BodyLook.plain(CelestialKind.PLANET).nightLightPermille());
        BodyLook oldArity = new BodyLook(0L, 0L, 0L, 0, SurfaceCategory.BARREN, 0, 0, 0, 0, 0, 0, 0);
        assertEquals(BodyLook.DEFAULT_NIGHT_LIGHT_PERMILLE, oldArity.nightLightPermille());
    }

    @Test
    @DisplayName("every other value is range-checked and refused out of range: tilt, spin, air, cloud, ring, colour")
    void everyValueIsChecked() {
        assertThrows(IllegalArgumentException.class, () -> new BodyLook(0, 3, 0, 0, SurfaceCategory.BARREN, 0, 0, 0,
                0, 0, 0, 0), "a turn faster than a quarter turn a tick is refused");
        assertThrows(IllegalArgumentException.class, () -> new BodyLook(0, BodyLook.MAX_ROTATION_PERIOD_TICKS + 1, 0,
                0, SurfaceCategory.BARREN, 0, 0, 0, 0, 0, 0, 0));
        IllegalArgumentException tilted = assertThrows(IllegalArgumentException.class,
                () -> new BodyLook(0, 0, 0, 3_143, SurfaceCategory.BARREN, 0, 0, 0, 0, 0, 0, 0),
                "a tilt past a half turn");
        assertTrue(tilted.getMessage().contains("tilt"), "the refusal names the value: " + tilted.getMessage());
        IllegalArgumentException cloudy = assertThrows(IllegalArgumentException.class, () -> new BodyLook(0, 0, 0, 0,
                SurfaceCategory.BARREN, 0, 0, 0, 1_001, 0, 0, 0));
        assertTrue(cloudy.getMessage().contains("cloud"), "and so does this one: " + cloudy.getMessage());
        assertThrows(IllegalArgumentException.class, () -> new BodyLook(0, 0, 0, 0, SurfaceCategory.BARREN, 0, 1_001,
                0, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new BodyLook(0, 0, 0, 0, SurfaceCategory.BARREN, 0, 0, 501,
                0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new BodyLook(0, 0, 0, 0, SurfaceCategory.BARREN, 0, 0, 0,
                1_001, 0, 0, 0));
        assertThrows(IllegalArgumentException.class, () -> new BodyLook(0, 0, 0, 0, SurfaceCategory.BARREN, 0, 0, 0,
                0, 2_000, 1_500, 0), "a ring's outer edge must be beyond its inner edge");
        assertThrows(IllegalArgumentException.class, () -> new BodyLook(0, 0, 0, 0, SurfaceCategory.BARREN, 0, 0, 0,
                0, 900, 1_500, 0), "a ring cannot start inside the body");
        assertThrows(IllegalArgumentException.class, () -> new BodyLook(0, 0, 0, 0, SurfaceCategory.BARREN, 0x1000000,
                0, 0, 0, 0, 0, 0));
    }

    @Test
    @DisplayName("traits compose: a ringed, clouded, atmosphered, retrograde-tilted body is one valid look")
    void compose() {
        BodyLook everything = new BodyLook(3_800_000_000L, 1_100L, 100L, 3_132, SurfaceCategory.GAS_GIANT, 0xE6C79A,
                500, 30, 400, 1_300, 2_100, 0xCDB48C, 200);
        assertTrue(everything.hasRing());
        assertEquals(3_800_000_000L, everything.drawnRadiusMetres(69_900_000L));
        assertEquals(69_900_000L, BodyLook.plain(CelestialKind.PLANET).drawnRadiusMetres(69_900_000L),
                "no visual radius means the true one");
        // The ring reaches farther than the cube's corners, so it sets the extent clearance judges.
        assertEquals(Math.ceil(3_800_000_000L * 2.1), everything.outerExtentMetres(69_900_000L), 1.0);
        BodyLook bare = look(SurfaceCategory.BARREN, 75);
        assertFalse(bare.hasRing());
        assertEquals(Math.ceil(1_000 * Math.sqrt(3.0) * 1.04), bare.outerExtentMetres(1L), 1.0,
                "a cube's corners and its air, not its inscribed radius");
    }

    @Test
    @DisplayName("a presentation carries the night side in steps of 25 permille and clamps at the wire's top step")
    void presentationNightLight() {
        assertEquals(0, BodyPresentation.of(look(SurfaceCategory.VOLCANIC, 0), new WorldVector(0, 1, 0), 0, 0,
                Optional.empty(), 0).nightLight());
        assertEquals(3, BodyPresentation.of(look(SurfaceCategory.TERRAN, 75), new WorldVector(0, 1, 0), 0, 0,
                Optional.empty(), 0).nightLight(), "the default is step 3");
        assertEquals(8, BodyPresentation.of(look(SurfaceCategory.OCEANIC, 200), new WorldVector(0, 1, 0), 0, 0,
                Optional.empty(), 0).nightLight());
        assertEquals(15, BodyPresentation.of(look(SurfaceCategory.OCEANIC, 375), new WorldVector(0, 1, 0), 0, 0,
                Optional.empty(), 0).nightLight(), "the brightest the wire's four bits hold");
        assertEquals(0.2, BodyPresentation.of(look(SurfaceCategory.OCEANIC, 200), new WorldVector(0, 1, 0), 0, 0,
                Optional.empty(), 0).nightLightFraction(), 1.0e-12);
        BodyPresentation ranked = BodyPresentation.of(look(SurfaceCategory.OCEANIC, 200), new WorldVector(0, 1, 0), 0,
                0, Optional.empty(), 0).withDepthRank(4);
        assertEquals(8, ranked.nightLight(), "ranking a body keeps its night side");
        assertThrows(IllegalArgumentException.class, () -> new BodyPresentation(SurfaceCategory.BARREN,
                new WorldVector(0, 1, 0), 0, 0, Optional.empty(), 0, 0, 0, 0, 0, 0, 0, 0, 16));
    }
}
