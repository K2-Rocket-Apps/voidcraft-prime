package dev.voidcraft.model.time;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The command-freshness token ADR-0002 deferred to this issue.
 *
 * <p>ADR-0002 deleted three revisions' worth of stage 8 because the version it measured against was
 * one the solvers rewrote every tick, so no client with latency could satisfy it, and the scenario
 * passed only because a test helper read the value out of the server. These tests pin the two
 * properties that made it wrong, so a future implementation cannot reintroduce either.
 *
 * <p>They do not claim stage 8 is implemented. ADR-0006 specifies the token and leaves the check
 * switched off until Issue #8 persists it and Issue #49 replicates it, because ADR-0002 requires
 * its scenario to be driven only by wire payloads and no wire carries it yet.
 */
class ControlVersionTest {

    @Test
    @DisplayName("only an applied command or a structure change can move the version")
    void twoCausesOnly() {
        assertEquals(2, ControlVersionCause.values().length,
                "a third cause is how a solver-driven version gets back in; adding one is a reviewed change");
        assertEquals(ControlVersionCause.COMMAND_APPLIED, ControlVersionCause.valueOf("COMMAND_APPLIED"));
        assertEquals(ControlVersionCause.STRUCTURE_CHANGED, ControlVersionCause.valueOf("STRUCTURE_CHANGED"));
    }

    @Test
    @DisplayName("there is no way to advance the version without naming a cause")
    void noCauselessAdvance() {
        boolean causeless = java.util.Arrays.stream(ControlVersion.class.getDeclaredMethods())
                .anyMatch(method -> method.getName().startsWith("advance")
                        && method.getParameterCount() == 0);
        assertFalse(causeless, "an argument-free advance is a solver's way in");
    }

    @Test
    @DisplayName("a version advances by one per cause and starts at zero")
    void advancesByOne() {
        assertEquals(0L, ControlVersion.INITIAL.value());
        assertEquals(1L, ControlVersion.INITIAL.advancedBy(ControlVersionCause.COMMAND_APPLIED).value());
        assertEquals(2L, ControlVersion.INITIAL
                .advancedBy(ControlVersionCause.COMMAND_APPLIED)
                .advancedBy(ControlVersionCause.STRUCTURE_CHANGED)
                .value());
    }

    @Test
    @DisplayName("a client one tick behind is accepted, which is the whole point of the window")
    void latencyIsTolerated() {
        ControlVersion current = new ControlVersion(10);
        assertTrue(ControlVersion.acceptsEcho(current, new ControlVersion(9), 2));
        assertTrue(ControlVersion.acceptsEcho(current, new ControlVersion(8), 2));
        assertTrue(ControlVersion.acceptsEcho(current, current, 2));
    }

    @Test
    @DisplayName("an echo older than the window is refused")
    void staleEchoRefused() {
        assertFalse(ControlVersion.acceptsEcho(new ControlVersion(10), new ControlVersion(7), 2));
    }

    @Test
    @DisplayName("an echo from the future is refused, because a client cannot have seen it")
    void futureEchoRefused() {
        assertFalse(ControlVersion.acceptsEcho(new ControlVersion(10), new ControlVersion(11), 100));
    }

    @Test
    @DisplayName("a zero window accepts only an exact match")
    void zeroWindowIsExact() {
        assertTrue(ControlVersion.acceptsEcho(new ControlVersion(5), new ControlVersion(5), 0));
        assertFalse(ControlVersion.acceptsEcho(new ControlVersion(5), new ControlVersion(4), 0));
    }

    @Test
    @DisplayName("a negative window is a caller defect, not a permissive setting")
    void negativeWindowRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> ControlVersion.acceptsEcho(ControlVersion.INITIAL, ControlVersion.INITIAL, -1));
    }

    @Test
    @DisplayName("a negative version cannot be constructed")
    void negativeVersionRefused() {
        assertThrows(IllegalArgumentException.class, () -> new ControlVersion(-1));
    }
}
