package dev.voidcraft.adapter.fabric.content;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import org.junit.jupiter.api.Test;

/**
 * The creative tab shows every Voidcraft item but the ones withheld on purpose. Issue #134's real-client
 * check ({@code verification/issue-134-layered-hull/HullPreview.java.txt}) reads the same list, so this test
 * pins it: hiding another item by accident fails here.
 */
class VoidcraftCreativeTabTest {

    private static ResourceLocation voidcraft(String path) {
        return new ResourceLocation("voidcraft", path);
    }

    @Test
    void onlyTheOperatorAnnihilatorIsWithheld() {
        assertEquals(Set.of(voidcraft("annihilator")), VoidcraftCreativeTab.WITHHELD);
    }

    @Test
    void theTabShowsEveryOtherVoidcraftItemAndNothingElse() {
        assertFalse(VoidcraftCreativeTab.shows(voidcraft("annihilator")));
        assertTrue(VoidcraftCreativeTab.shows(voidcraft("annihilator_player")));
        assertTrue(VoidcraftCreativeTab.shows(voidcraft("phaser_rifle")));
        assertTrue(VoidcraftCreativeTab.shows(voidcraft("hull_plate")));
        assertFalse(VoidcraftCreativeTab.shows(new ResourceLocation("minecraft", "stone")));
        assertFalse(VoidcraftCreativeTab.shows(new ResourceLocation("other", "annihilator")));
        assertFalse(VoidcraftCreativeTab.shows(null));
    }
}
