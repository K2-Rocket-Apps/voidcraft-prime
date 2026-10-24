package dev.voidcraft.bootstrap.computer;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** A ship's engine name read back as her crew would say it (ADR-0140 D4). */
class ShipNameWordsTest {

    @Test
    @DisplayName("a slug reads as words: prefixes in capitals, every other word with a capital first letter")
    void words() {
        assertEquals("USS Endeavour 2", ServerLumenCallers.words("uss-endeavour-2"));
        assertEquals("Raider A", ServerLumenCallers.words("raider-a"));
        assertEquals("Cosco", ServerLumenCallers.words("cosco"));
        assertEquals("Strake", ServerLumenCallers.words("  STRAKE "));
        assertEquals("-", ServerLumenCallers.words("-"), "a slug with no word is kept as it is");
    }
}
