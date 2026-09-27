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
    @DisplayName("a point-defense tracer is materially thinner than a beam of either kind, core and glow")
    void aPointDefenseTracerIsThinnerThanAnyBeam() {
        // Not merely narrower: a glow a hair under a beam's would pass a bare comparison and still read
        // as the same thing at a glance. A quarter thinner is the floor.
        for (WeaponKind kind : WeaponKind.values()) {
            WeaponTracerStyle beam = WeaponTracerStyle.forKind(kind);
            assertTrue(PointDefenseTracerStyle.CORE_HALF_WIDTH_METRES <= 0.75 * beam.coreHalfWidthMetres(),
                    kind + " core is " + beam.coreHalfWidthMetres());
            assertTrue(PointDefenseTracerStyle.GLOW_HALF_WIDTH_METRES <= 0.75 * beam.glowHalfWidthMetres(),
                    kind + " glow is " + beam.glowHalfWidthMetres());
        }
    }

    @Test
    @DisplayName("a point-defense tracer's colour is well clear of either beam's, so a side-by-side reads at a glance")
    void aPointDefenseTracersColourIsNotABeamsColour() {
        // 120 is over a quarter of the RGB cube's 441-long diagonal. The shipped colour is 157 from the
        // turret beam's and 197 from the spinal's, so the floor has room and still fails a colour that
        // has drifted toward either.
        for (WeaponKind kind : WeaponKind.values()) {
            double apart = colourDistance(
                    PointDefenseTracerStyle.GLOW_COLOR_ARGB, WeaponTracerStyle.forKind(kind).glowColorArgb());
            assertTrue(apart >= 120.0, kind + " glow is only " + apart + " away");
        }
    }

    @Test
    @DisplayName("a streak is a short fixed dash, not a line spanning its path")
    void aStreakIsAShortFixedDash() {
        assertTrue(PointDefenseTracerStyle.STREAK_LENGTH_METRES <= 5.0,
                "a beam spans the whole distance to wherever it ends; a streak is a few metres of it");
    }

    @Test
    @DisplayName("the budgets are the ones ADR-0043 states, so raising one is a decision and not an edit")
    void theBudgetsAreTheOnesTheAdrStates() {
        // Literals on purpose. Every other test here derives a quad budget from its cap, so the cap
        // and its budget move together and nothing fails; this one is what makes moving a cap mean
        // updating the record that justifies it.
        assertEquals(32, PointDefenseTracerStyle.MAX_ACTIVE_BURSTS);
        assertEquals(9, PointDefenseTracerStyle.QUADS_PER_BURST);
        assertEquals(288, PointDefenseTracerStyle.MAX_QUADS_PER_FRAME);
        assertEquals(16, InterceptFlashStyle.MAX_ACTIVE_FLASHES);
        assertEquals(64, InterceptFlashStyle.MAX_QUADS_PER_FRAME);
        assertEquals(64, PointDefenseTracerStyle.MAX_SHOTS_PER_VOLLEY);
        assertEquals(12, WeaponTracerStyle.MAX_ACTIVE_TRACERS,
                "the beams' own budget, which this feature must not touch");
        // ADR-0060 D6 raised the beams' quads each from four to seven (halo, feathered glow).
        assertEquals(84, WeaponTracerStyle.MAX_QUADS_PER_FRAME);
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
        // 1.5 m and eight ticks, as literals: see InterceptFlashStyle.
        assertTrue(InterceptFlashStyle.GLOW_HALF_SIZE_METRES <= 1.5);
        assertTrue(InterceptFlashStyle.CORE_HALF_SIZE_METRES < InterceptFlashStyle.GLOW_HALF_SIZE_METRES);
        assertTrue(InterceptFlashStyle.LIFETIME_TICKS <= 8);
        assertEquals(
                InterceptFlashStyle.MAX_ACTIVE_FLASHES * InterceptFlashStyle.QUADS_PER_FLASH,
                InterceptFlashStyle.MAX_QUADS_PER_FRAME);
    }
}
