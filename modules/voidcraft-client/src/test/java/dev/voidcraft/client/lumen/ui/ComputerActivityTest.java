package dev.voidcraft.client.lumen.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class ComputerActivityTest {

    @Test
    void hearingThePlayerComesFirstThenTheShipThenTheVoiceThenThinking() {
        assertEquals(ComputerActivity.IDLE, ComputerActivity.of(false, false, false, false, false));
        assertEquals(ComputerActivity.LISTENING, ComputerActivity.of(true, false, true, true, true));
        assertEquals(ComputerActivity.LISTENING, ComputerActivity.of(false, true, false, false, false));
        assertEquals(ComputerActivity.EXECUTING, ComputerActivity.of(false, false, true, true, true));
        assertEquals(ComputerActivity.EXECUTING, ComputerActivity.of(false, false, false, true, false));
        assertEquals(ComputerActivity.SPEAKING, ComputerActivity.of(false, false, true, false, true));
        assertEquals(ComputerActivity.THINKING, ComputerActivity.of(false, false, true, false, false));
    }

    @Test
    void eachStateHasItsOwnKey() {
        assertEquals("screen.voidcraft.lumen.activity.executing", ComputerActivity.EXECUTING.key());
    }
}
