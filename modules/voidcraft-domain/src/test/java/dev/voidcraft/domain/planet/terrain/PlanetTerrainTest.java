package dev.voidcraft.domain.planet.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.planet.CubeFace;
import dev.voidcraft.model.planet.PlanetBinding;
import dev.voidcraft.model.planet.PlanetProfile;
import dev.voidcraft.model.planet.PlanetProfiles;
import dev.voidcraft.model.space.WorldPoint;
import org.junit.jupiter.api.Test;

class PlanetTerrainTest {

    /** Every sample is 2,000 m above the reference surface. */
    private static final HeightField FLAT_2000 = new HeightField() {
        @Override
        public int faceSamples() {
            return 4;
        }

        @Override
        public int sample(CubeFace face, int column, int row) {
            return 2000;
        }

        @Override
        public int material(CubeFace face, int column, int row) {
            return 2;
        }
    };

    @Test
    void realHeightBecomesBlocksAtEarthsScale() {
        PlanetTerrain mars = new PlanetTerrain(PlanetProfiles.MARS, FLAT_2000);
        double expected = PlanetProfile.DATUM_Y + 2000 / PlanetProfile.EARTH_SCALE_DIVISOR; // 64 + 45.5
        int below = 0;
        int above = 0;
        for (int x = 0; x < 400; x += 7) {
            for (int z = 0; z < 400; z += 7) {
                dev.voidcraft.model.planet.SurfaceSource.Column c = mars.column(x, z).orElseThrow();
                assertEquals(2000, c.realMetres(), 1e-9, "bicubic of a constant is the constant");
                double offset = c.surfaceY() - expected;
                assertTrue(offset > -20 && offset < 6, "detail stays within craters and roughness: " + offset);
                if (offset < -1) {
                    below++;
                } else if (offset > 1) {
                    above++;
                }
            }
        }
        assertTrue(below > 0 && above > 0, "procedural detail moves the surface both ways");
    }

    @Test
    void theSameColumnIsTheSameEveryTime() {
        PlanetTerrain a = new PlanetTerrain(PlanetProfiles.LUNA, FLAT_2000);
        PlanetTerrain b = new PlanetTerrain(PlanetProfiles.LUNA, FLAT_2000);
        for (int i = -5000; i < 5000; i += 313) {
            assertEquals(a.column(i, -i / 2), b.column(i, -i / 2));
        }
    }

    @Test
    void gutterAndOutsideTheAtlasStayEmpty() {
        PlanetTerrain luna = new PlanetTerrain(PlanetProfiles.LUNA, FLAT_2000);
        PlanetBinding layout = luna.layout();
        WorldPoint home = layout.chartCentre(CubeFace.POS_Y);
        double r = layout.radiusMetres();
        assertTrue(luna.column((int) home.x(), (int) home.z()).isPresent());
        assertTrue(luna.column((int) (home.x() + r + 30), (int) home.z()).isEmpty(), "the 64 m gutter is empty");
        assertTrue(luna.column((int) (home.x() + 5 * r), (int) home.z()).isEmpty(), "beyond the atlas is empty");
    }

    @Test
    void theWorldsAreTheRealSizeAtEarthsScale() {
        assertEquals(77_143, PlanetProfiles.MARS.radiusBlocks(), 1);
        assertEquals(39_542, PlanetProfiles.LUNA.radiusBlocks(), 1);
        assertEquals(483, PlanetProfiles.MARS.reliefCeilingBlocks(), 1, "Olympus Mons");
        assertEquals(-187, PlanetProfiles.MARS.blocksFor(-8_206), 1, "Hellas");
    }
}
