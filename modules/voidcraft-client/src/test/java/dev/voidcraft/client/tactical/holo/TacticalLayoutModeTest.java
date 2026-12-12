package dev.voidcraft.client.tactical.holo;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Issue #505: the classic console is kept for a release, and only the word {@code classic} asks for it. */
class TacticalLayoutModeTest {

    @Test
    @DisplayName("only 'classic' chooses the classic console; nothing, or anything else, is the holo console")
    void parse() {
        assertEquals(TacticalLayoutMode.CLASSIC, TacticalLayoutMode.parse("classic"));
        assertEquals(TacticalLayoutMode.CLASSIC, TacticalLayoutMode.parse(" Classic "));
        assertEquals(TacticalLayoutMode.HOLO, TacticalLayoutMode.parse("holo"));
        assertEquals(TacticalLayoutMode.HOLO, TacticalLayoutMode.parse(null));
        assertEquals(TacticalLayoutMode.HOLO, TacticalLayoutMode.parse(""));
        assertEquals(TacticalLayoutMode.HOLO, TacticalLayoutMode.parse("classical"));
    }

    @Test
    @DisplayName("a choice made in the session holds for the session")
    void sessionChoice() {
        TacticalLayoutMode before = TacticalLayoutMode.current();
        try {
            TacticalLayoutMode.choose(TacticalLayoutMode.CLASSIC);
            assertEquals(TacticalLayoutMode.CLASSIC, TacticalLayoutMode.current());
            TacticalLayoutMode.choose(TacticalLayoutMode.HOLO);
            assertEquals(TacticalLayoutMode.HOLO, TacticalLayoutMode.current());
        } finally {
            TacticalLayoutMode.choose(before);
        }
    }
}
