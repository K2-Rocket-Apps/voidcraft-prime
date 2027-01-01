package dev.voidcraft.adapter.fabric.client.tractor.look;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.client.bridge.EnglishWords;
import dev.voidcraft.adapter.fabric.client.tractor.look.TractorShots.Shot;
import dev.voidcraft.model.tractor.TractorMode;
import org.junit.jupiter.api.Test;

/** What the movie says under its shots. */
class TractorCaptionsTest {

    @Test
    void everyShotOfABeamSaysWhatHappensInItInWordsTheModShips() {
        for (Shot shot : Shot.values()) {
            TractorCaptions.Line line = TractorCaptions.of(shot, 2, 46.6);
            String first = EnglishWords.of(line.first());
            String second = EnglishWords.of(line.second());
            assertFalse(first.isBlank() && !second.isBlank(), shot + " says only its second line");
            assertFalse((first + second).toLowerCase(java.util.Locale.ROOT).contains("planned"),
                    "what the films only planned is in the game: " + shot);
            assertFalse((first + second).contains("%"), shot + " leaves a gap: " + first + second);
        }
    }

    @Test
    void theNumbersAreTheBeamsOwn() {
        assertTrue(EnglishWords.of(TractorCaptions.of(Shot.HOLD, 1, 46.6).second()).startsWith("One beam, 47 m"));
        assertTrue(EnglishWords.of(TractorCaptions.of(Shot.HOLD, 3, 46.6).second()).startsWith("3 beams, 47 m"));
        assertTrue(EnglishWords.of(TractorCaptions.of(Shot.SECOND, 4, 20.0).first()).startsWith("4 beams"));
        assertTrue(EnglishWords.of(TractorCaptions.of(Shot.TOW, 1, 12.2).second()).startsWith("12 m"));
    }

    @Test
    void aCaptionComesAndGoesWithItsShotAndDoesNotStayUpThroughALongOne() {
        assertEquals(0.0, TractorCaptions.shows(Shot.HOLD, 0.0));
        assertEquals(1.0, TractorCaptions.shows(Shot.HOLD, 2.0));
        assertEquals(0.0, TractorCaptions.shows(Shot.HOLD, 6.4));
        assertEquals(0.0, TractorCaptions.shows(Shot.TOW, 6.0), "read by then, and a tow goes on for minutes");
        assertEquals(1.0, TractorCaptions.shows(Shot.ALARM, 0.8), "the shortest shot can be read too");
    }

    @Test
    void theTitleIsTheFilmsForWhatTheBeamDoes() {
        assertEquals("Tow line", EnglishWords.of(TractorCaptions.title(null, TractorMode.TOW)));
        assertEquals("Push off", EnglishWords.of(TractorCaptions.title(null, TractorMode.PUSH)));
        assertEquals("Bringing her in", EnglishWords.of(TractorCaptions.title(null, TractorMode.DOCK)));
        // A hold is how all three films begin, so it says nothing about which one this is.
        assertEquals("The tractor beam", EnglishWords.of(TractorCaptions.title(null, TractorMode.HOLD)));
        assertEquals("The tractor beam", EnglishWords.of(TractorCaptions.title(null, null)));
        assertEquals("Push off", EnglishWords.of(TractorCaptions.title(TractorFilmPicker.Film.PUSHOFF,
                TractorMode.HOLD)), "the film the viewer started has its own title from its first shot on");
        assertEquals(0.0, TractorCaptions.titleShows(0.0, -1.0));
        assertEquals(1.0, TractorCaptions.titleShows(2.5, -1.0));
        assertEquals(0.0, TractorCaptions.titleShows(5.2, -1.0));
        assertEquals(1.0, TractorCaptions.titleShows(2.5, 0.0), "a beam breaks");
        assertEquals(0.0, TractorCaptions.titleShows(2.9, 0.4), "and the title is out of its way");
    }
}
