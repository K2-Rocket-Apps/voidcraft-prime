package dev.voidcraft.model.pointdefense;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponTracerStyle;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class PointDefenseTracerStyleTest {

    /** The Euclidean distance between two packed-ARGB colours in RGB, ignoring alpha. */
    private static double colourDistance(int first, int second) {
        double red = ((first >> 16) & 0xFF) - ((second >> 16) & 0xFF);
        double green = ((first >> 8) & 0xFF) - ((second >> 8) & 0xFF);
        double blue = (first & 0xFF) - (second & 0xFF);
        return Math.sqrt(red * red + green * green + blue * blue);
    }

    @Test
    @DisplayName("a burst draws two quads per streak and one muzzle flash")
    void aBurstDrawsTwoQuadsPerStreakAndAMuzzleFlash() {
        assertEquals(
                PointDefenseTracerStyle.TRACERS_PER_BURST * PointDefenseTracerStyle.QUADS_PER_STREAK
                        + PointDefenseTracerStyle.MUZZLE_FLASH_QUADS,
                PointDefenseTracerStyle.QUADS_PER_BURST);
    }

    @Test
    @DisplayName("the per-frame quad worst case is derived from the burst cap, so the two cannot drift")
    void theQuadWorstCaseIsDerivedFromTheBurstCap() {
        assertEquals(
                PointDefenseTracerStyle.MAX_ACTIVE_BURSTS * PointDefenseTracerStyle.QUADS_PER_BURST,
                PointDefenseTracerStyle.MAX_QUADS_PER_FRAME);
    }

    @Test
    @DisplayName("a burst is several tracers, because one is a beam")
    void aBurstIsSeveralTracers() {
        assertTrue(PointDefenseTracerStyle.TRACERS_PER_BURST >= 3);
    }

    @Test
    @DisplayName("a point-defense tracer is thinner than a beam of either kind, core and glow")
    void aPointDefenseTracerIsThinnerThanAnyBeam() {
        for (WeaponKind kind : WeaponKind.values()) {
            WeaponTracerStyle beam = WeaponTracerStyle.forKind(kind);
            assertTrue(PointDefenseTracerStyle.CORE_HALF_WIDTH_METRES < beam.coreHalfWidthMetres(),
                    kind + " core is " + beam.coreHalfWidthMetres());
            assertTrue(PointDefenseTracerStyle.GLOW_HALF_WIDTH_METRES < beam.glowHalfWidthMetres(),
                    kind + " glow is " + beam.glowHalfWidthMetres());
        }
    }

    @Test
    @DisplayName("a point-defense tracer's colour is nowhere near either beam's, so a side-by-side reads at a glance")
    void aPointDefenseTracersColourIsNotABeamsColour() {
        for (WeaponKind kind : WeaponKind.values()) {
            double apart = colourDistance(
                    PointDefenseTracerStyle.GLOW_COLOR_ARGB, WeaponTracerStyle.forKind(kind).glowColorArgb());
            assertTrue(apart >= PointDefenseTracerStyle.MINIMUM_COLOUR_DISTANCE_FROM_A_BEAM,
                    kind + " glow is only " + apart + " away");
        }
    }

    @Test
    @DisplayName("a streak is shorter than the shortest beam a mount can throw")
    void aStreakIsShorterThanTheBeamLodThreshold() {
        // A beam is drawn as one line from its mount to wherever it ends; a streak is a short
        // moving dash. The shortest level-of-detail threshold any beam has is a stand-in for "a
        // beam is at least this long to be worth a level of detail at all".
        for (WeaponKind kind : WeaponKind.values()) {
            assertTrue(PointDefenseTracerStyle.STREAK_LENGTH_METRES
                    < WeaponTracerStyle.forKind(kind).lodCoreOnlyMetres());
        }
    }

    @Test
    @DisplayName("nothing is drawn past the broadcast interest radius, and the level of detail sits inside it")
    void nothingIsDrawnPastTheInterestRadius() {
        assertTrue(PointDefenseTracerStyle.LOD_CORE_ONLY_METRES
                < WeaponTracerStyle.MAX_LOD_CORE_ONLY_METRES);
        assertTrue(PointDefenseTracerStyle.MAX_SHOT_RANGE_METRES
                <= WeaponTracerStyle.MAX_LOD_CORE_ONLY_METRES);
    }

    @Test
    @DisplayName("a shot the engagement range cannot produce is out of range for drawing too")
    void theShotRangeCoversTheEngagementRangeWithRoomToSpare() {
        assertTrue(PointDefenseTracerStyle.MAX_SHOT_RANGE_METRES
                > PointDefenseTuning.defaults().engagementRangeMetres());
    }

    @Test
    @DisplayName("a miss scatters wider than a hit converges")
    void aMissScattersWiderThanAHitConverges() {
        assertTrue(PointDefenseTracerStyle.MISS_SPREAD_METRES > PointDefenseTracerStyle.HIT_SPREAD_METRES * 4);
        assertTrue(PointDefenseTracerStyle.MISS_OVERSHOOT > 1.0);
    }

    @Test
    @DisplayName("the kill flash is compact and brief, so it cannot be mistaken for a hull explosion")
    void theKillFlashIsCompactAndBrief() {
        assertTrue(InterceptFlashStyle.GLOW_HALF_SIZE_METRES <= InterceptFlashStyle.MAX_HALF_SIZE_METRES);
        assertTrue(InterceptFlashStyle.CORE_HALF_SIZE_METRES < InterceptFlashStyle.GLOW_HALF_SIZE_METRES);
        assertTrue(InterceptFlashStyle.LIFETIME_TICKS <= InterceptFlashStyle.MAX_LIFETIME_TICKS);
        assertEquals(
                InterceptFlashStyle.MAX_ACTIVE_FLASHES * InterceptFlashStyle.QUADS_PER_FLASH,
                InterceptFlashStyle.MAX_QUADS_PER_FRAME);
    }
}
