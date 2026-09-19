package dev.voidcraft.model.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The level-of-detail rule Issue #153's LOD acceptance criteria state, as arithmetic. */
class ProjectileBodyDetailTest {

    private static final double GLOW_ONLY_BEYOND = 96.0;
    private static final double CULL_BEYOND = 192.0;

    private static ProjectileBodyDetail at(double distanceMetres) {
        return ProjectileBodyDetail.select(distanceMetres, GLOW_ONLY_BEYOND, CULL_BEYOND);
    }

    @Test
    @DisplayName("inside the near threshold the whole round is drawn")
    void nearRoundsDrawInFull() {
        assertEquals(ProjectileBodyDetail.FULL, at(0.0));
        assertEquals(ProjectileBodyDetail.FULL, at(GLOW_ONLY_BEYOND - 1.0));
    }

    @Test
    @DisplayName("at and past the near threshold only the glow draws")
    void distantRoundsDegradeToTheGlow() {
        assertEquals(ProjectileBodyDetail.GLOW_ONLY, at(GLOW_ONLY_BEYOND));
        assertEquals(ProjectileBodyDetail.GLOW_ONLY, at(CULL_BEYOND - 0.5));
    }

    @Test
    @DisplayName("at and past the interest radius nothing draws at all")
    void roundsPastTheInterestRadiusAreCulled() {
        assertEquals(ProjectileBodyDetail.CULLED, at(CULL_BEYOND));
        assertEquals(ProjectileBodyDetail.CULLED, at(CULL_BEYOND * 2.0));
    }

    @Test
    @DisplayName("a negative range is treated as zero rather than culling a round at the camera")
    void negativeRangeDrawsInFull() {
        assertEquals(ProjectileBodyDetail.FULL, at(-1.0));
    }

    @Test
    @DisplayName("a range that cannot be drawn is culled rather than guessed at")
    void undrawableRangesAreCulled() {
        assertEquals(ProjectileBodyDetail.CULLED, at(Double.NaN));
        assertEquals(ProjectileBodyDetail.CULLED, at(Double.POSITIVE_INFINITY));
        assertEquals(ProjectileBodyDetail.CULLED,
                at(ProjectileBodyDetail.MAX_DRAWABLE_RANGE_METRES + 1.0),
                "a finite coordinate is not the same as a drawable one");
    }

    @Test
    @DisplayName("thresholds that do not bracket each other are a programming error, not a guess")
    void degenerateThresholdsThrow() {
        assertThrows(IllegalArgumentException.class,
                () -> ProjectileBodyDetail.select(10.0, 0.0, CULL_BEYOND));
        assertThrows(IllegalArgumentException.class,
                () -> ProjectileBodyDetail.select(10.0, CULL_BEYOND, GLOW_ONLY_BEYOND));
        assertThrows(IllegalArgumentException.class,
                () -> ProjectileBodyDetail.select(10.0, GLOW_ONLY_BEYOND, Double.NaN));
    }

    @Test
    @DisplayName("each level says exactly which layers it draws")
    void levelsReportTheirLayers() {
        assertTrue(ProjectileBodyDetail.FULL.drawsBody());
        assertTrue(ProjectileBodyDetail.FULL.drawsGlow());
        assertFalse(ProjectileBodyDetail.GLOW_ONLY.drawsBody());
        assertTrue(ProjectileBodyDetail.GLOW_ONLY.drawsGlow());
        assertFalse(ProjectileBodyDetail.CULLED.drawsBody());
        assertFalse(ProjectileBodyDetail.CULLED.drawsGlow());
    }
}
