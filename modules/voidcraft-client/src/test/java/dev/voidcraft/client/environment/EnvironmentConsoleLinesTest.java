package dev.voidcraft.client.environment;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.environment.EnvironmentReadout;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class EnvironmentConsoleLinesTest {

    @Test
    @DisplayName("the console says what is outside, what the hull feels and whether a shelter helps, in words")
    void lines() {
        int[] words = EnvironmentReadout.absentWords();
        words[EnvironmentReadout.WORD_PRESENT] = 1;
        words[EnvironmentReadout.WORD_HULL_BAND] = 3;
        words[EnvironmentReadout.WORD_HULL_CELSIUS] = 112;
        words[EnvironmentReadout.WORD_INTERIOR_CELSIUS] = 61;
        words[EnvironmentReadout.WORD_SOLAR_CENTI] = 1_250;
        words[EnvironmentReadout.WORD_EXTERNAL_RATE] = 250;
        words[EnvironmentReadout.WORD_CREW_RATE] = 45;
        words[EnvironmentReadout.WORD_THERMAL_BLOCK] = 425;
        words[EnvironmentReadout.WORD_RADIATION_BLOCK] = 350;
        words[EnvironmentReadout.WORD_SHELTER_PERMILLE] = 0;

        List<EnvironmentConsoleLines.Line> lines = EnvironmentConsoleLines.of(words);
        assertEquals(2, lines.size());
        assertEquals("voidcraft.environment.console.outside", lines.get(0).key());
        assertEquals(List.of("12.5", "250", "45"), lines.get(0).args());
        assertEquals("voidcraft.environment.console.hull", lines.get(1).key());
        assertEquals(List.of("112", "STRAIN", "61", "43", "35"), lines.get(1).args());
        assertEquals(2, lines.get(1).severity());

        words[EnvironmentReadout.WORD_SHELTER_PERMILLE] = 1_000;
        assertEquals("voidcraft.environment.console.shelter",
                EnvironmentConsoleLines.of(words).get(2).key());

        words[EnvironmentReadout.WORD_HOTTEST_CELSIUS] = 74;
        EnvironmentConsoleLines.Line room = EnvironmentConsoleLines.of(words).get(2);
        assertEquals("voidcraft.environment.console.rooms", room.key());
        assertEquals(List.of("74"), room.args());
    }

    @Test
    @DisplayName("no sample, no lines")
    void absent() {
        assertTrue(EnvironmentConsoleLines.of(EnvironmentReadout.absentWords()).isEmpty());
        assertTrue(EnvironmentConsoleLines.of(new int[2]).isEmpty());
    }
}
