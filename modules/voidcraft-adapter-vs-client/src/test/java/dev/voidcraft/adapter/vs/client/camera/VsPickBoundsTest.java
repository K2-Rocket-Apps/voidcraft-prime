package dev.voidcraft.adapter.vs.client.camera;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.List;
import java.util.Map;
import org.joml.primitives.AABBd;
import org.joml.primitives.AABBdc;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0064 Amendment 1: a client pick judges a ship by where she is drawn, any other ship as before. */
class VsPickBoundsTest {

    /** A pick 1.6 m above a deck, looking 5 m straight down. */
    private static final AABBdc PICK = new AABBd(0, 95, 0, 0, 100, 0);
    /** Where she is drawn: her deck at y 98. */
    private static final AABBdc DRAWN = new AABBd(-10, 90, -30, 10, 98, 30);
    /** Where her newest network transform has her, climbing at 110 m/s: 16 m higher. */
    private static final AABBdc NEWEST = new AABBd(-10, 106, -30, 10, 114, 30);

    @Test
    @DisplayName("the newest world box misses the pick, the drawn box meets it: the drawn box is what a client judges")
    void aClimbingHullIsJudgedWhereSheIsDrawn() {
        assertFalse(VsPickBounds.meets(NEWEST, PICK), "the defect: her newest box has climbed clear of the ray");
        assertSame(DRAWN, VsPickBounds.boundsFor(DRAWN, NEWEST));
        assertEquals(List.of("endeavour"), VsPickBounds.candidates(List.<String>of(), List.of("endeavour"),
                Map.of("endeavour", DRAWN)::get, PICK),
                "her world-box query found nothing; the drawn box puts her back");
    }

    @Test
    @DisplayName("a found ship is tried once, a drawn box clear of the pick adds nothing, an undrawn ship is as before")
    void candidatesAreTheFoundAndTheDrawn() {
        Map<String, AABBdc> drawn = Map.of("here", DRAWN, "elsewhere", new AABBd(500, 0, 500, 510, 10, 510));
        assertEquals(List.of("here"), VsPickBounds.candidates(List.of("here"), List.of("here", "elsewhere", "server"),
                drawn::get, PICK));
        assertEquals(List.of("server"), VsPickBounds.candidates(List.of("server"), List.of("server"), drawn::get, PICK),
                "a ship with no drawn box is never added");
        assertSame(NEWEST, VsPickBounds.boundsFor(null, NEWEST), "nor judged by anything but her world box");
    }

    @Test
    @DisplayName("the search box reaches 256 m past the pick")
    void searchBox() {
        AABBdc box = VsPickBounds.searchBox(PICK);
        assertEquals(PICK.minY() - VsPickBounds.SEARCH_MARGIN_METRES, box.minY(), 1e-9);
        assertEquals(PICK.maxX() + VsPickBounds.SEARCH_MARGIN_METRES, box.maxX(), 1e-9);
    }
}
