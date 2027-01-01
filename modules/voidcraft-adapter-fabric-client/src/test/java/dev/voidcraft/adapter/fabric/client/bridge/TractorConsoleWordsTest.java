package dev.voidcraft.adapter.fabric.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Role;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Status;
import dev.voidcraft.adapter.fabric.client.bridge.TractorConsoleView.Tile;
import dev.voidcraft.model.tractor.TractorEmitterPhase;
import dev.voidcraft.model.tractor.TractorMode;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The Tractor console says what the tractor's rules call for, word for word (TRACTOR_LOGIC, what the players see). */
class TractorConsoleWordsTest {

    private static String word(TractorEmitterPhase phase, double progress, double seconds, boolean quick,
            boolean again, TractorMode mode, int strain) {
        return EnglishWords.of(TractorConsoleWords.state(new Tile(1, 1, phase, progress, seconds, quick, again, mode,
                strain, 0, Role.NONE, false, false, Optional.empty())));
    }

    @Test
    @DisplayName("every state of an emitter has the rules' own word")
    void states() {
        assertEquals("COLD", word(TractorEmitterPhase.COLD, 0, 0, false, false, TractorMode.RELEASE, 0));
        assertEquals("BOOTING 62%", word(TractorEmitterPhase.BOOTING, 0.624, 0.7, false, false, TractorMode.TOW, 0));
        assertEquals("READY", word(TractorEmitterPhase.READY, 0, 0, false, false, TractorMode.RELEASE, 0));
        assertEquals("CHARGING 0.8 s", word(TractorEmitterPhase.CHARGING, 0.3, 0.8, false, false, TractorMode.TOW, 0));
        assertEquals("QUICK START", word(TractorEmitterPhase.CHARGING, 0.3, 0.8, true, false, TractorMode.TOW, 0));
        assertEquals("QUICK START", word(TractorEmitterPhase.BOOTING, 0.3, 0.8, true, false, TractorMode.TOW, 0));
        assertEquals("LATCHING", word(TractorEmitterPhase.LATCHING, 0.3, 0.8, false, false, TractorMode.TOW, 0));
        assertEquals("AUTO RE-LATCH", word(TractorEmitterPhase.LATCHING, 0.3, 0.8, false, true, TractorMode.TOW, 0));
        assertEquals("HOLDING · TOW", word(TractorEmitterPhase.HOLDING, 0, 0, false, false, TractorMode.TOW, 3));
        assertEquals("STRAIN 14/20", word(TractorEmitterPhase.HOLDING, 0, 0, false, false, TractorMode.TOW, 14));
        assertEquals("WARM 3.4 s", word(TractorEmitterPhase.WARM, 0.3, 3.44, false, false, TractorMode.TOW, 0));
        assertEquals("CLOSING", word(TractorEmitterPhase.CLOSING, 0.3, 0.8, false, false, TractorMode.RELEASE, 0));
        assertEquals("TRIPPED · cooling", word(TractorEmitterPhase.TRIPPED, 0, 0, false, false, TractorMode.TOW, 0));
        assertEquals("NO POWER", word(TractorEmitterPhase.NO_POWER, 0, 0, false, false, TractorMode.TOW, 0));
        assertEquals("OFFLINE", word(TractorEmitterPhase.OFFLINE, 0, 0, false, false, TractorMode.TOW, 0));
    }

    @Test
    @DisplayName("strain is called out from half way to the break, and each mode is named while it holds")
    void strainAndModes() {
        assertEquals("HOLDING · HOLD", word(TractorEmitterPhase.HOLDING, 0, 0, false, false, TractorMode.HOLD, 9));
        assertEquals("STRAIN 10/20", word(TractorEmitterPhase.HOLDING, 0, 0, false, false, TractorMode.HOLD, 10));
        assertEquals("HOLDING · PULL", word(TractorEmitterPhase.HOLDING, 0, 0, false, false, TractorMode.PULL, 0));
        assertEquals("HOLDING · PUSH", word(TractorEmitterPhase.HOLDING, 0, 0, false, false, TractorMode.PUSH, 0));
        assertEquals("HOLDING · DOCK", word(TractorEmitterPhase.HOLDING, 0, 0, false, false, TractorMode.DOCK, 0));
    }

    @Test
    @DisplayName("a group says how it stands, and which emitter came in")
    void groups() {
        assertEquals("CAN'T HOLD HER", EnglishWords.of(TractorConsoleWords.status(Status.CANT_HOLD, 0)));
        assertEquals("UNDER CAP", EnglishWords.of(TractorConsoleWords.status(Status.UNDER_CAP, 0)));
        assertEquals("SYNC 0.4 s", EnglishWords.of(TractorConsoleWords.status(Status.SYNC, 0.4)));
        assertEquals("", EnglishWords.of(TractorConsoleWords.status(Status.NONE, 0)));
        assertEquals("T2 came in", EnglishWords.of(TractorConsoleWords.cameIn(2)));
    }

    @Test
    @DisplayName("force reads in kilonewtons, and in meganewtons from a thousand")
    void force() {
        assertEquals("90 / 400 kN", EnglishWords.of(TractorConsoleWords.force(90, 400)));
        assertEquals("2.9 / 2.5 MN", EnglishWords.of(TractorConsoleWords.force(2900, 2500)));
        assertEquals("0.4 / 2.5 MN", EnglishWords.of(TractorConsoleWords.force(400, 2500)));
    }
}
