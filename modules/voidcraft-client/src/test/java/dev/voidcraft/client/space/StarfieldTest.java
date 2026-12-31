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
    @DisplayName("they cover the whole sphere: each axis averages near zero and each octant holds 8 to 17 percent")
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
        // ADR-0126 D3 made the field denser along the galaxy's band, so the octants are no longer equal; no octant is
        // emptied or crowded, and the band crosses the sky, so the mean direction stays near zero.
        assertTrue(Math.abs(sx / stars.size()) < 0.08);
        assertTrue(Math.abs(sy / stars.size()) < 0.08);
        assertTrue(Math.abs(sz / stars.size()) < 0.08);
        for (int count : octants) {
            assertTrue(count >= 2_400 * 0.08 && count <= 2_400 * 0.17, "an octant holds " + count);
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

    @Test
    @DisplayName("ADR-0126 D3: the field is denser along the galaxy's band than across its poles")
    void denserOnTheBand() {
        int onBand = 0;
        int offBand = 0;
        for (SkyDraw.Point star : Starfield.generate(2_400)) {
            double b = Math.abs(star.direction().dot(GalaxyBackdrop.BAND_NORMAL));
            if (b < 0.2) {
                onBand++;
            } else if (b > 0.8) {
                offBand++;
            }
        }
        // Equal-area bands: |b| < 0.2 and |b| > 0.8 each cover a fifth of the sphere.
        assertTrue(onBand > 1.5 * offBand, onBand + " stars on the band, " + offBand + " near its poles");
    }

    /** Andromeda has stars of its own, thickest along its own band; home's are the ones they always were. */
    @Test
    void eachGalaxyHasItsOwnStars() {
        List<SkyDraw.Point> home = Starfield.generate(2_400, false, GalaxyBackdrop.Sky.MILKY_WAY);
        List<SkyDraw.Point> there = Starfield.generate(2_400, false, GalaxyBackdrop.Sky.ANDROMEDA);
        assertEquals(Starfield.generate(2_400), home);
        assertEquals(there, Starfield.generate(2_400, false, GalaxyBackdrop.Sky.ANDROMEDA));
        assertEquals(there.subList(0, 800), Starfield.generate(800, false, GalaxyBackdrop.Sky.ANDROMEDA));
        for (int i = 0; i < 100; i++) {
            assertTrue(there.get(i).direction().dot(home.get(i).direction()) < 0.999999, "star " + i);
        }
        assertTrue(near(there, GalaxyBackdrop.Sky.ANDROMEDA) > 1.4 * near(home, GalaxyBackdrop.Sky.ANDROMEDA));
        assertTrue(near(home, GalaxyBackdrop.Sky.MILKY_WAY) > 1.4 * near(there, GalaxyBackdrop.Sky.MILKY_WAY));
    }

    private static long near(List<SkyDraw.Point> stars, GalaxyBackdrop.Sky sky) {
        return stars.stream().filter(star -> Math.abs(star.direction().dot(sky.normal())) < 0.12).count();
    }
}
