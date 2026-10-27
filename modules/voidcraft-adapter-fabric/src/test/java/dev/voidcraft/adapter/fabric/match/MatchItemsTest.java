package dev.voidcraft.adapter.fabric.match;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/** Issue #316: a match item never becomes an item entity, alive or dead; anything else drops as it always did. */
class MatchItemsTest {

    @Test
    void aMatchItemIsKeptByTheLivingAndGoneWithTheDead() {
        assertEquals(MatchItems.Verdict.KEEP, MatchItems.verdict(true, true));
        assertEquals(MatchItems.Verdict.DESTROY, MatchItems.verdict(true, false));
        assertEquals(MatchItems.Verdict.DROP, MatchItems.verdict(false, true));
        assertEquals(MatchItems.Verdict.DROP, MatchItems.verdict(false, false));
    }
}
