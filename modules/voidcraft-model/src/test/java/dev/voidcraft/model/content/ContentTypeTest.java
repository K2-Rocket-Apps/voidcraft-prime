package dev.voidcraft.model.content;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.celestial.SkyAppearance;
import java.util.OptionalLong;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ContentTypeTest {

    private static final CelestialKey ROCK = new CelestialKey("voidcraft", "rock");

    private static ContentType type(long min, long max, long range) {
        return new ContentType(ROCK, ContentClass.ASTEROID, min, max, SkyAppearance.ROCK_DARK, range,
                OptionalLong.empty());
    }

    @Test
    @DisplayName("a valid type keeps every field")
    void valid() {
        ContentType type = type(6, 40, 4_000);
        assertEquals(ROCK, type.key());
        assertEquals(ContentClass.ASTEROID, type.contentClass());
        assertEquals(6, type.minRadiusMetres());
        assertEquals(40, type.maxRadiusMetres());
        assertEquals(SkyAppearance.ROCK_DARK, type.appearance());
        assertEquals(4_000, type.individualRangeMetres());
    }

    @Test
    @DisplayName("a minimum above the maximum is refused")
    void minAboveMax() {
        assertThrows(IllegalArgumentException.class, () -> type(10, 9, 4_000));
        assertDoesNotThrow(() -> type(10, 10, 4_000));
    }

    @Test
    @DisplayName("a radius must be at least one metre")
    void radiusZero() {
        assertThrows(IllegalArgumentException.class, () -> type(0, 5, 4_000));
        assertThrows(IllegalArgumentException.class, () -> type(-3, 5, 4_000));
    }

    @Test
    @DisplayName("the radius ceiling is the largest any band allows, and every band holds an object of its own ceiling")
    void radiusCeiling() {
        assertEquals(Math.max(SlabBand.G1.maxObjectRadiusMetres(), SlabBand.G2.maxObjectRadiusMetres()),
                ContentType.MAX_RADIUS_METRES);
        assertThrows(IllegalArgumentException.class, () -> type(6, ContentType.MAX_RADIUS_METRES + 1, 4_000));
        assertDoesNotThrow(() -> type(6, ContentType.MAX_RADIUS_METRES, 4_000));
        for (SlabBand band : new SlabBand[] {SlabBand.G1, SlabBand.G2}) {
            long diameterWithMargins = 2 * band.maxObjectRadiusMetres() + 2L * band.edgeMarginMetres();
            assertTrue(diameterWithMargins <= band.height(), band.describe());
        }
    }

    @Test
    @DisplayName("the individual range is bounded on both sides")
    void rangeBounds() {
        assertThrows(IllegalArgumentException.class,
                () -> type(6, 40, ContentType.MIN_INDIVIDUAL_RANGE_METRES - 1));
        assertThrows(IllegalArgumentException.class,
                () -> type(6, 40, ContentType.MAX_INDIVIDUAL_RANGE_METRES + 1));
        assertDoesNotThrow(() -> type(6, 40, ContentType.MIN_INDIVIDUAL_RANGE_METRES));
        assertDoesNotThrow(() -> type(6, 40, ContentType.MAX_INDIVIDUAL_RANGE_METRES));
    }

    @Test
    @DisplayName("an activation range override is one to 512 m, and a type without one has none")
    void activationRange() {
        assertEquals(OptionalLong.empty(), type(6, 40, 4_000).activationRangeMetres());
        assertEquals(512, ContentType.MAX_ACTIVATION_RANGE_METRES);
        assertThrows(IllegalArgumentException.class, () -> withRange(0));
        assertThrows(IllegalArgumentException.class, () -> withRange(-1));
        assertThrows(IllegalArgumentException.class, () -> withRange(ContentType.MAX_ACTIVATION_RANGE_METRES + 1));
        assertEquals(OptionalLong.of(1), withRange(1).activationRangeMetres());
        assertEquals(OptionalLong.of(512), withRange(512).activationRangeMetres());
        assertThrows(NullPointerException.class, () -> new ContentType(
                ROCK, ContentClass.ASTEROID, 6, 40, SkyAppearance.ROCK_DARK, 4_000, null));
    }

    private static ContentType withRange(long range) {
        return new ContentType(ROCK, ContentClass.ASTEROID, 6, 40, SkyAppearance.ROCK_DARK, 4_000,
                OptionalLong.of(range));
    }

    @Test
    @DisplayName("null fields are refused")
    void nulls() {
        assertThrows(NullPointerException.class,
                () -> new ContentType(null, ContentClass.ASTEROID, 6, 40, SkyAppearance.ROCK_DARK, 4_000,
                        OptionalLong.empty()));
        assertThrows(NullPointerException.class,
                () -> new ContentType(ROCK, null, 6, 40, SkyAppearance.ROCK_DARK, 4_000, OptionalLong.empty()));
        assertThrows(NullPointerException.class,
                () -> new ContentType(ROCK, ContentClass.ASTEROID, 6, 40, null, 4_000, OptionalLong.empty()));
    }
}
