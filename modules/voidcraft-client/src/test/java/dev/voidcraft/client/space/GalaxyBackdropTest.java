package dev.voidcraft.client.space;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.space.GalaxyBackdrop.Sky;
import dev.voidcraft.contract.space.SkyProjection;
import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Optional;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** The two galaxies' skies: home's as it always was, and Andromeda's one a crew can tell from it at a glance. */
class GalaxyBackdropTest {

    @Test
    void homesSkyIsPixelForPixelWhatItWasBeforeThereWasAnother() {
        assertEquals(0x7b1eeeb7L, sum(GalaxyBackdrop.paint(1024, 512, false)));
        assertEquals(0x581bddedL, sum(GalaxyBackdrop.paint(1024, 512, true)));
        assertArrayEquals(GalaxyBackdrop.paint(64, 32, false), GalaxyBackdrop.paint(Sky.MILKY_WAY, 64, 32, false));
    }

    @ParameterizedTest
    @EnumSource(Sky.class)
    void theCoreLiesInTheBandAndIsTheBrightestOfIt(Sky sky) {
        assertEquals(0, sky.core().dot(sky.normal()), 0.02);
        WorldVector across = new WorldVector(-sky.core().x(), -sky.core().y(), -sky.core().z());
        assertTrue(light(sky, sky.core(), false) > 1.5 * light(sky, across, false));
        assertTrue(GalaxyBackdrop.starDensity(sky, sky.core()) > GalaxyBackdrop.starDensity(sky, sky.normal()));
    }

    @ParameterizedTest
    @EnumSource(Sky.class)
    void itStaysFaintEnoughToBeLightBehindTheStars(Sky sky) {
        long total = 0;
        int[] pixels = GalaxyBackdrop.paint(sky, 256, 128, false);
        for (int pixel : pixels) {
            total += Math.max(pixel >> 16 & 0xFF, Math.max(pixel >> 8 & 0xFF, pixel & 0xFF));
        }
        assertTrue(total / (double) pixels.length < 40, sky + " " + total / (double) pixels.length);
    }

    @Test
    void andromedasBandRunsAnotherWayAndItsCoreIsWarmBesideBlueArms() {
        assertTrue(Math.abs(Sky.ANDROMEDA.normal().dot(Sky.MILKY_WAY.normal())) < 0.6);
        int core = GalaxyBackdrop.shade(Sky.ANDROMEDA, Sky.ANDROMEDA.core(), false);
        assertTrue((core >> 16 & 0xFF) > 1.3 * (core & 0xFF), Integer.toHexString(core));
        double red = 0;
        double blue = 0;
        for (int i = 0; i < 40; i++) {
            // Round the far half of the band, clear of the core.
            int arm = GalaxyBackdrop.shade(Sky.ANDROMEDA, along(Math.PI / 2 + Math.PI * i / 39), true);
            red += arm >> 16 & 0xFF;
            blue += arm & 0xFF;
        }
        assertTrue(blue > 1.2 * red, blue + " against " + red);
    }

    /** ADR-0194: what the server names decides the picture, and one it does not know looks like home. */
    @Test
    void theSkyIsTheOneOfTheGalaxyTheViewerStandsIn() {
        assertEquals(Sky.ANDROMEDA, Sky.of(named(ViewerGalaxy.ANDROMEDA)));
        assertEquals(Sky.MILKY_WAY, Sky.of(named(ViewerGalaxy.MILKY_WAY)));
        assertEquals(Sky.MILKY_WAY, Sky.of(named(new CelestialKey("myserver", "triangulum"))));
        assertEquals(Sky.MILKY_WAY, Sky.of(SkyProjection.omitted()));
        assertEquals(Sky.MILKY_WAY, Sky.of(null));
    }

    /** Several threads paint a strip each, so that the sky is ready soon after she arrives. */
    @Test
    void stripsMakeTheSamePictureAsOnePainting() {
        int[] strips = new int[64 * 33];
        for (int part = 3; part >= 0; part--) {
            GalaxyBackdrop.paintStrip(Sky.ANDROMEDA, 64, 33, false, part, 4, strips);
        }
        assertArrayEquals(GalaxyBackdrop.paint(Sky.ANDROMEDA, 64, 33, false), strips);
    }

    private static SkyProjection named(CelestialKey galaxy) {
        return new SkyProjection(true, 1L, List.of(), 0, Optional.of(galaxy));
    }

    /** The charts have Andromeda at (49, 1, 3) light-years from home, so home lies the other way from there. */
    @Test
    void homeHangsWhereTheChartsHaveIt() {
        double far = Math.sqrt(49 * 49 + 1 + 9);
        assertEquals(1, GalaxyBackdrop.HOME_SEEN.dot(new WorldVector(-49 / far, -1 / far, -3 / far)), 1e-9);
    }

    @Test
    void homeHangsThereAsASmallSpiralClearOfTheBand() {
        assertTrue(Math.abs(GalaxyBackdrop.HOME_SEEN.dot(Sky.ANDROMEDA.normal())) > 0.5);
        assertTrue(GalaxyBackdrop.homeSeen(GalaxyBackdrop.HOME_SEEN) > 1);
        assertEquals(0, GalaxyBackdrop.homeSeen(Sky.ANDROMEDA.core()));
        assertEquals(0, GalaxyBackdrop.homeSeen(new WorldVector(-GalaxyBackdrop.HOME_SEEN.x(),
                -GalaxyBackdrop.HOME_SEEN.y(), -GalaxyBackdrop.HOME_SEEN.z())));
    }

    private static WorldVector along(double turn) {
        WorldVector c = Sky.ANDROMEDA.core();
        WorldVector n = Sky.ANDROMEDA.normal();
        double sx = n.y() * c.z() - n.z() * c.y();
        double sy = n.z() * c.x() - n.x() * c.z();
        double sz = n.x() * c.y() - n.y() * c.x();
        return new WorldVector(c.x() * Math.cos(turn) + sx * Math.sin(turn),
                c.y() * Math.cos(turn) + sy * Math.sin(turn), c.z() * Math.cos(turn) + sz * Math.sin(turn));
    }

    private static int light(Sky sky, WorldVector direction, boolean colorSafe) {
        int c = GalaxyBackdrop.shade(sky, direction, colorSafe);
        return (c >> 16 & 0xFF) + (c >> 8 & 0xFF) + (c & 0xFF);
    }

    private static long sum(int[] pixels) {
        CRC32 crc = new CRC32();
        for (int pixel : pixels) {
            crc.update(pixel >> 16 & 0xFF);
            crc.update(pixel >> 8 & 0xFF);
            crc.update(pixel & 0xFF);
        }
        return crc.getValue();
    }
}
