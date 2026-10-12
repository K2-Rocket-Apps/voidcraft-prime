package dev.voidcraft.client.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class StarfieldTest {

    @Test
    @DisplayName("generate(n) returns exactly n stars, each a unit direction")
    void count() {
        for (int n : new int[] {0, 1, 800, 2_400}) {
            List<SkyDraw.Point> stars = Starfield.generate(n);
            assertEquals(n, stars.size());
            for (SkyDraw.Point star : stars) {
                assertEquals(1.0, star.direction().length(), 1.0e-9);
            }
        }
        assertThrows(IllegalArgumentException.class, () -> Starfield.generate(-1));
    }

    @Test
    @DisplayName("the stars are the same on every call, and a smaller field is a prefix of a larger one")
    void deterministic() {
        assertEquals(Starfield.generate(2_400), Starfield.generate(2_400));
        assertEquals(Starfield.generate(800), Starfield.generate(2_400).subList(0, 800));
    }

    @Test
    @DisplayName("they cover the sphere evenly: each axis averages near zero and each octant holds 10 to 15 percent")
    void uniform() {
        List<SkyDraw.Point> stars = Starfield.generate(2_400);
        double sx = 0;
        double sy = 0;
        double sz = 0;
        int[] octants = new int[8];
        for (SkyDraw.Point star : stars) {
            sx += star.direction().x();
            sy += star.direction().y();
            sz += star.direction().z();
            octants[(star.direction().x() >= 0 ? 1 : 0) + (star.direction().y() >= 0 ? 2 : 0)
                    + (star.direction().z() >= 0 ? 4 : 0)]++;
        }
        assertTrue(Math.abs(sx / stars.size()) < 0.05);
        assertTrue(Math.abs(sy / stars.size()) < 0.05);
        assertTrue(Math.abs(sz / stars.size()) < 0.05);
        for (int count : octants) {
            assertTrue(count >= 2_400 * 0.10 && count <= 2_400 * 0.15, "an octant holds " + count);
        }
    }

    @Test
    @DisplayName("brightness is in (0, 1], size is within the star range, and a good share twinkle")
    void properties() {
        int twinkling = 0;
        Set<Integer> colours = new HashSet<>();
        for (SkyDraw.Point star : Starfield.generate(2_400)) {
            assertTrue(star.alpha() > 0.0f && star.alpha() <= 1.0f, "alpha " + star.alpha());
            assertTrue(star.radiusRadians() >= Starfield.MIN_RADIUS_RADIANS
                    && star.radiusRadians() <= Starfield.MAX_RADIUS_RADIANS);
            assertTrue(star.rgb() >= 0 && star.rgb() <= 0xFFFFFF);
            twinkling += star.twinkle() ? 1 : 0;
            colours.add(star.rgb());
        }
        assertTrue(twinkling > 400 && twinkling < 1_000, "twinkling stars: " + twinkling);
        assertTrue(colours.size() >= 3, "stars have " + colours.size() + " colours");
    }

    @Test
    @DisplayName("the field's seed is fixed, so every client and every world sees the same stars")
    void seedIsFixed() {
        assertEquals(0x5EED0F5BACEL, Starfield.SEED);
    }
}
