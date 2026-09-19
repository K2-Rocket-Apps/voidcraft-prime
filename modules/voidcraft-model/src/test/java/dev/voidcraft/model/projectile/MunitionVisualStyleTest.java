package dev.voidcraft.model.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The presentation table itself: that every family has one, that a torpedo and a missile cannot be
 * mistaken for one another, and that an ordinal this client cannot read still draws something.
 */
class MunitionVisualStyleTest {

    @Test
    @DisplayName("every munition family has a style, and it is the one it names")
    void everyFamilyHasItsOwnStyle() {
        for (MunitionKind kind : MunitionKind.values()) {
            assertEquals(kind, MunitionVisualStyle.of(kind).kind(),
                    kind + " must resolve to its own style");
        }
    }

    @Test
    @DisplayName("a torpedo and a missile are told apart by size and by colour, not by one alone")
    void familiesAreVisuallyDistinguishable() {
        MunitionVisualStyle torpedo = MunitionVisualStyle.of(MunitionKind.TORPEDO);
        MunitionVisualStyle missile = MunitionVisualStyle.of(MunitionKind.MISSILE);

        assertTrue(torpedo.bodyHalfLengthMetres() > missile.bodyHalfLengthMetres() * 1.5,
                "a torpedo must read as a visibly larger object, not a marginally longer one");
        assertTrue(torpedo.bodyHalfWidthMetres() > missile.bodyHalfWidthMetres());
        assertTrue(torpedo.glowHalfSizeMetres() > missile.glowHalfSizeMetres());
        assertNotEquals(torpedo.glowColorArgb(), missile.glowColorArgb(),
                "the engine glow is what survives to the far LOD, so it must differ by family");
    }

    @Test
    @DisplayName("every style stays inside the broadcast interest radius it degrades within")
    void everyStyleDegradesInsideTheInterestRadius() {
        for (MunitionKind kind : MunitionKind.values()) {
            MunitionVisualStyle style = MunitionVisualStyle.of(kind);
            assertTrue(style.lodGlowOnlyMetres() > 0.0
                            && style.lodGlowOnlyMetres() < MunitionVisualStyle.MAX_LOD_GLOW_ONLY_METRES,
                    kind + " must drop its body before the range the server stops telling us about it");
        }
    }

    @Test
    @DisplayName("a larger body is always the one with the larger glow, so range does not invert them")
    void theLargerFamilyStaysLargerAtEveryLevelOfDetail() {
        MunitionVisualStyle torpedo = MunitionVisualStyle.of(MunitionKind.TORPEDO);
        MunitionVisualStyle missile = MunitionVisualStyle.of(MunitionKind.MISSILE);

        assertTrue(torpedo.bodyHalfLengthMetres() > missile.bodyHalfLengthMetres());
        assertTrue(torpedo.glowHalfSizeMetres() > missile.glowHalfSizeMetres(),
                "past the body's LOD only the glow is left, and it must still say which family it is");
    }

    @Test
    @DisplayName("an unreadable munition ordinal draws the default family rather than throwing")
    void unknownOrdinalsFallBackToTheDefaultFamily() {
        MunitionVisualStyle fallback = MunitionVisualStyle.of(MunitionVisualStyle.DEFAULT_KIND);

        assertEquals(fallback, MunitionVisualStyle.forOrdinal(-1), "no launch named a family");
        assertEquals(fallback, MunitionVisualStyle.forOrdinal(120), "a newer server's family");
        assertEquals(fallback, MunitionVisualStyle.forOrdinal(Integer.MIN_VALUE));
    }

    @Test
    @DisplayName("a known ordinal resolves to exactly that family's style")
    void knownOrdinalsResolveExactly() {
        for (MunitionKind kind : MunitionKind.values()) {
            assertEquals(MunitionVisualStyle.of(kind), MunitionVisualStyle.forOrdinal(kind.ordinal()));
        }
    }

    @Test
    @DisplayName("the default family is the smaller one, so an unknown round is never oversized")
    void theDefaultFamilyIsTheConservativeOne() {
        MunitionVisualStyle fallback = MunitionVisualStyle.of(MunitionVisualStyle.DEFAULT_KIND);
        for (MunitionKind kind : MunitionKind.values()) {
            assertTrue(fallback.bodyHalfLengthMetres() <= MunitionVisualStyle.of(kind).bodyHalfLengthMetres(),
                    "drawing an unidentified round as " + kind + " would overstate what is known");
        }
    }

    @Test
    @DisplayName("a style that is not a drawable round is refused at construction")
    void degenerateStylesAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new MunitionVisualStyle(
                MunitionKind.TORPEDO, 0.0, 0.3, 0.5, 0xFFFFFFFF, 0xFFFFFFFF, 96.0));
        assertThrows(IllegalArgumentException.class, () -> new MunitionVisualStyle(
                MunitionKind.TORPEDO, 0.3, 0.3, 0.5, 0xFFFFFFFF, 0xFFFFFFFF, 96.0),
                "a round as wide as it is long has no heading a viewer could read");
        assertThrows(IllegalArgumentException.class, () -> new MunitionVisualStyle(
                MunitionKind.TORPEDO, 1.5, 0.3, 0.5, 0xFFFFFFFF, 0xFFFFFFFF,
                MunitionVisualStyle.MAX_LOD_GLOW_ONLY_METRES),
                "a body drawn all the way out to the interest radius never degrades at all");
        assertThrows(NullPointerException.class, () -> new MunitionVisualStyle(
                null, 1.5, 0.3, 0.5, 0xFFFFFFFF, 0xFFFFFFFF, 96.0));
    }

    @Test
    @DisplayName("the per-round quad counts are the ones the renderer's budget is derived from")
    void quadCountsAreFixedPerDetailLevel() {
        assertEquals(3, MunitionVisualStyle.QUADS_PER_ROUND, "two body slabs and one engine glow");
        assertEquals(1, MunitionVisualStyle.QUADS_PER_DISTANT_ROUND, "the engine glow alone");
    }
}
