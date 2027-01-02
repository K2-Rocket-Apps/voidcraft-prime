package dev.voidcraft.client.schematic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.JsonObject;
import dev.voidcraft.client.schematic.CaptainFootKeys.State;
import dev.voidcraft.client.schematic.CaptainHoloLayout.Key;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The switch between the Captain's two consoles, the second console's pages, and its foot keys. */
class CaptainConsoleSwitchTest {

    @Test
    @DisplayName("only holo opens the second console: anything else, or nothing, is the classic one")
    void parse() {
        assertEquals(CaptainLayoutMode.HOLO, CaptainLayoutMode.parse("holo"));
        assertEquals(CaptainLayoutMode.HOLO, CaptainLayoutMode.parse(" HOLO "));
        assertEquals(CaptainLayoutMode.CLASSIC, CaptainLayoutMode.parse(null));
        assertEquals(CaptainLayoutMode.CLASSIC, CaptainLayoutMode.parse(""));
        assertEquals(CaptainLayoutMode.CLASSIC, CaptainLayoutMode.parse("classic"));
        assertEquals(CaptainLayoutMode.CLASSIC, CaptainLayoutMode.parse("hologram"));
        assertEquals("voidcraft.captain.layout", CaptainLayoutMode.PROPERTY);
    }

    @Test
    @DisplayName("the console chosen with H is the one the session opens next")
    void chosenForTheSession() {
        CaptainLayoutMode before = CaptainLayoutMode.current();
        try {
            CaptainLayoutMode.choose(CaptainLayoutMode.HOLO);
            assertEquals(CaptainLayoutMode.HOLO, CaptainLayoutMode.current());
            CaptainLayoutMode.choose(CaptainLayoutMode.CLASSIC);
            assertEquals(CaptainLayoutMode.CLASSIC, CaptainLayoutMode.current());
        } finally {
            CaptainLayoutMode.choose(before);
        }
    }

    @Test
    @DisplayName("a held swap key swaps once, and again only after it is let go")
    void heldSwapKeySwapsOnce() {
        CaptainConsoleSwap swap = new CaptainConsoleSwap();
        assertTrue(swap.pressed(), "the first press swaps");
        swap.swapping(false);
        assertFalse(swap.opened(), "a swap from the ship opens on the ship");
        for (int repeat = 0; repeat < 5; repeat++) {
            assertFalse(swap.pressed(), "the key still held in the console just opened does not swap back");
        }
        swap.released();
        assertTrue(swap.pressed(), "a new press swaps again");
    }

    @Test
    @DisplayName("a console opened afresh starts with the key up, though it was let go while no console was open")
    void freshOpenForgetsTheKey() {
        CaptainConsoleSwap swap = new CaptainConsoleSwap();
        assertTrue(swap.pressed());
        // The console closed with H down, and H was let go before another opened.
        assertFalse(swap.opened());
        assertTrue(swap.pressed(), "the first press in a fresh console swaps");
    }

    @Test
    @DisplayName("the crew page survives a swap, and only the swap's own console opens on it")
    void crewPageSurvivesASwap() {
        CaptainConsoleSwap swap = new CaptainConsoleSwap();
        assertTrue(swap.pressed());
        swap.swapping(true);
        assertTrue(swap.opened(), "the console a swap opens shows the crew the other was showing");
        assertFalse(swap.pressed(), "and H is still known to be down there");
        assertFalse(swap.opened(), "a console opened afresh after it starts on the ship");
        swap.swapping(true);
        swap.swapping(false);
        assertFalse(swap.opened(), "the last swap's page is the one carried");
    }

    @Test
    @DisplayName("the pages are the display's modes in their tab order, then the viewer and the crew")
    void pageOrder() {
        List<Optional<SystemsDisplayMode>> modes = new ArrayList<>();
        for (CaptainPage page : CaptainPage.values()) {
            modes.add(page.mode());
        }
        List<Optional<SystemsDisplayMode>> expected = new ArrayList<>();
        Arrays.stream(SystemsDisplayMode.values()).forEach(mode -> expected.add(Optional.of(mode)));
        expected.add(Optional.empty());
        expected.add(Optional.empty());
        assertEquals(expected, modes);
        assertEquals(CaptainPage.VIEWER, CaptainPage.values()[SystemsDisplayMode.values().length]);
        assertEquals(CaptainPage.CREW, CaptainPage.values()[SystemsDisplayMode.values().length + 1]);
        for (SystemsDisplayMode mode : SystemsDisplayMode.values()) {
            assertEquals(Optional.of(mode), CaptainPage.of(mode).mode());
            assertTrue(CaptainPage.of(mode).hologram());
        }
        assertFalse(CaptainPage.VIEWER.hologram());
        assertFalse(CaptainPage.CREW.hologram());
    }

    @Test
    @DisplayName("PREVIOUS and NEXT walk all ten pages and wrap at both ends")
    void stepping() {
        assertEquals(10, CaptainPage.values().length);
        assertEquals(CaptainPage.CREW, CaptainPage.OVERVIEW.step(-1));
        assertEquals(CaptainPage.OVERVIEW, CaptainPage.CREW.step(1));
        assertEquals(CaptainPage.SHIELDS, CaptainPage.OVERVIEW.step(1));
        assertEquals(CaptainPage.VIEWER, CaptainPage.CREW.step(-1));
        CaptainPage page = CaptainPage.SENSORS;
        for (int i = 0; i < CaptainPage.values().length; i++) {
            page = page.step(1);
        }
        assertEquals(CaptainPage.SENSORS, page);
        assertEquals(CaptainPage.SENSORS, CaptainPage.SENSORS.step(-30));
    }

    @Test
    @DisplayName("the page shown is the crew page over the viewer over the display's mode")
    void showing() {
        assertEquals(CaptainPage.POWER, CaptainPage.showing(SystemsDisplayMode.POWER, false, false));
        assertEquals(CaptainPage.VIEWER, CaptainPage.showing(SystemsDisplayMode.POWER, true, false));
        assertEquals(CaptainPage.CREW, CaptainPage.showing(SystemsDisplayMode.POWER, true, true));
        assertEquals(CaptainPage.CREW, CaptainPage.showing(SystemsDisplayMode.POWER, false, true));
    }

    @Test
    @DisplayName("the page keys and CLASSIC always work; the cutaway and deck keys only where there is a deck to show")
    void live() {
        State overview = new State(CaptainPage.OVERVIEW, 3, -1, false);
        assertTrue(CaptainFootKeys.live(Key.PREVIOUS, overview));
        assertTrue(CaptainFootKeys.live(Key.NEXT, overview));
        assertTrue(CaptainFootKeys.live(Key.CLASSIC, overview));
        assertFalse(CaptainFootKeys.live(Key.OVERVIEW, overview), "nothing to go back to");
        assertTrue(CaptainFootKeys.live(Key.CUTAWAY, overview));
        assertFalse(CaptainFootKeys.live(Key.DECK_UP, overview), "no deck is cut");
        assertFalse(CaptainFootKeys.live(Key.DECK_DOWN, overview));
        assertTrue(CaptainFootKeys.live(Key.FULL_VIEW, overview));

        State bottom = new State(CaptainPage.POWER, 3, 0, false);
        assertTrue(CaptainFootKeys.live(Key.OVERVIEW, bottom));
        assertTrue(CaptainFootKeys.live(Key.DECK_UP, bottom));
        assertFalse(CaptainFootKeys.live(Key.DECK_DOWN, bottom), "no deck below the lowest");
        State top = new State(CaptainPage.POWER, 3, 2, false);
        assertFalse(CaptainFootKeys.live(Key.DECK_UP, top), "no deck above the highest");
        assertTrue(CaptainFootKeys.live(Key.DECK_DOWN, top));
        assertTrue(CaptainFootKeys.live(Key.OVERVIEW, new State(CaptainPage.OVERVIEW, 3, 1, false)),
                "OVERVIEW closes a cutaway on the overview page");

        State noDecks = new State(CaptainPage.SHIELDS, 0, -1, false);
        assertFalse(CaptainFootKeys.live(Key.CUTAWAY, noDecks), "a hull with no deck read has nothing to cut");

        for (CaptainPage page : List.of(CaptainPage.VIEWER, CaptainPage.CREW)) {
            State flat = new State(page, 3, -1, true);
            assertTrue(CaptainFootKeys.live(Key.PREVIOUS, flat));
            assertTrue(CaptainFootKeys.live(Key.OVERVIEW, flat));
            assertTrue(CaptainFootKeys.live(Key.CLASSIC, flat));
            assertFalse(CaptainFootKeys.live(Key.CUTAWAY, flat), "no hologram on " + page);
            assertFalse(CaptainFootKeys.live(Key.FULL_VIEW, flat), "no hologram on " + page);
            assertFalse(CaptainFootKeys.live(Key.DECK_UP, flat));
        }
    }

    @Test
    @DisplayName("a key is lit only while what it sets holds")
    void lit() {
        assertTrue(CaptainFootKeys.lit(Key.OVERVIEW, new State(CaptainPage.OVERVIEW, 2, -1, false)));
        assertFalse(CaptainFootKeys.lit(Key.OVERVIEW, new State(CaptainPage.OVERVIEW, 2, 0, false)));
        assertFalse(CaptainFootKeys.lit(Key.OVERVIEW, new State(CaptainPage.WEAPONS, 2, -1, false)));
        assertTrue(CaptainFootKeys.lit(Key.CUTAWAY, new State(CaptainPage.WEAPONS, 2, 1, false)));
        assertFalse(CaptainFootKeys.lit(Key.CUTAWAY, new State(CaptainPage.WEAPONS, 2, -1, false)));
        assertTrue(CaptainFootKeys.lit(Key.FULL_VIEW, new State(CaptainPage.WEAPONS, 2, -1, true)));
        assertFalse(CaptainFootKeys.lit(Key.FULL_VIEW, new State(CaptainPage.CREW, 2, -1, true)),
                "full view is not lit where it does not apply");
        for (Key key : List.of(Key.PREVIOUS, Key.NEXT, Key.DECK_UP, Key.DECK_DOWN, Key.CLASSIC)) {
            assertFalse(CaptainFootKeys.lit(key, new State(CaptainPage.POWER, 2, 1, true)), key.name());
        }
    }

    @Test
    @DisplayName("a state names a deck the hull has, or none")
    void stateBounds() {
        assertThrows(IllegalArgumentException.class, () -> new State(CaptainPage.POWER, 2, 2, false));
        assertThrows(IllegalArgumentException.class, () -> new State(CaptainPage.POWER, 2, -2, false));
        assertThrows(IllegalArgumentException.class, () -> new State(CaptainPage.POWER, -1, -1, false));
        assertThrows(IllegalArgumentException.class, () -> new State(CaptainPage.POWER, 0, 0, false));
        assertThrows(NullPointerException.class, () -> new State(null, 0, -1, false));
    }

    @Test
    @DisplayName("every foot key has an English label and tooltip")
    void labels() throws IOException {
        JsonObject lang = SystemsFixtures.lang();
        for (Key key : Key.values()) {
            assertTrue(lang.has(CaptainFootKeys.labelKey(key)), CaptainFootKeys.labelKey(key));
            assertTrue(lang.has(CaptainFootKeys.tooltipKey(key)), CaptainFootKeys.tooltipKey(key));
        }
    }
}
