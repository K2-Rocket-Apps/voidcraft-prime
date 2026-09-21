package dev.voidcraft.client.bridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** The one bar-fill maths every bridge console gauge shares. */
class ConsoleBarTest {

    @Test
    @DisplayName("fill width scales linearly with the permille reading")
    void fillWidthScalesLinearly() {
        assertEquals(0, ConsoleBar.filledWidth(160, 0));
        assertEquals(80, ConsoleBar.filledWidth(160, 500));
        assertEquals(160, ConsoleBar.filledWidth(160, 1000));
    }

    @Test
    @DisplayName("an out-of-range permille reading is clamped, not overflowed or negative")
    void fillWidthIsClamped() {
        assertEquals(160, ConsoleBar.filledWidth(160, 5000), "a reading past its own ceiling still fills fully");
        assertEquals(0, ConsoleBar.filledWidth(160, -100), "a negative reading never draws a negative fill");
    }

    @Test
    @DisplayName("a negative width is refused rather than silently producing a negative fill")
    void negativeWidthIsValidated() {
        assertThrows(IllegalArgumentException.class, () -> ConsoleBar.filledWidth(-1, 500));
    }

    @Test
    @DisplayName("fill level bands into normal, warning, and critical at the given thresholds")
    void statesBandAtTheGivenThresholds() {
        assertEquals(ConsoleState.NORMAL, ConsoleBar.stateFor(699, 700, 1000));
        assertEquals(ConsoleState.WARNING, ConsoleBar.stateFor(700, 700, 1000));
        assertEquals(ConsoleState.WARNING, ConsoleBar.stateFor(999, 700, 1000));
        assertEquals(ConsoleState.CRITICAL, ConsoleBar.stateFor(1000, 700, 1000));
        assertEquals(ConsoleState.CRITICAL, ConsoleBar.stateFor(5000, 700, 1000));
    }

    @Test
    @DisplayName("a critical threshold below the warning threshold is refused")
    void thresholdOrderIsValidated() {
        assertThrows(IllegalArgumentException.class, () -> ConsoleBar.stateFor(500, 1000, 700));
    }
}
