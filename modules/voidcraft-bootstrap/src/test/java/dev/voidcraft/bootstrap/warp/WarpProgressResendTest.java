package dev.voidcraft.bootstrap.warp;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.warp.Warp;
import dev.voidcraft.model.warp.Warp.DropCause;
import dev.voidcraft.model.warp.Warp.Kind;
import dev.voidcraft.model.warp.Warp.Refusal;
import dev.voidcraft.model.warp.Warp.State;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * ADR-0185: what the warp panel shows of a ship at rest (her drive, her factor, her top factor, the drives she can
 * choose) is sent again when it changes. A ship at rest is told only what changed, so each of these must count as a
 * change, or a factor pressed, a drive chosen or a core fitted or lost never reaches her crew's panel.
 */
class WarpProgressResendTest {

    private static Warp.Progress idle(Kind kind, int factor, int top, int drives) {
        return new Warp.Progress(0, State.IDLE, Refusal.NONE, DropCause.NONE, "", "", 0, 0, 0, 0, false, 0f, 0f,
                List.of(), false, 4, 4, Refusal.NO_ROUTE, List.of(), 0.0, kind, factor, top, drives);
    }

    @Test
    void theSameDriveAndFactorAreNotSentAgain() {
        assertTrue(WarpRuntime.sameReadiness(idle(Kind.NORMAL, 5, 7, 0b111), idle(Kind.NORMAL, 5, 7, 0b111)));
    }

    @Test
    void aFactorPressedAtRestIsSent() {
        assertFalse(WarpRuntime.sameReadiness(idle(Kind.NORMAL, 7, 7, 0b111), idle(Kind.NORMAL, 4, 7, 0b111)));
    }

    @Test
    void aDriveChosenAtRestIsSent() {
        assertFalse(WarpRuntime.sameReadiness(idle(Kind.NORMAL, 7, 7, 0b111), idle(Kind.TRANSWARP, 7, 7, 0b111)));
    }

    @Test
    void aCoreFittedOrLostIsSent() {
        assertFalse(WarpRuntime.sameReadiness(idle(Kind.NORMAL, 7, 7, 0b111), idle(Kind.NORMAL, 7, 7, 0b011)),
                "her Riptide core lost");
        assertFalse(WarpRuntime.sameReadiness(idle(Kind.TRANSWARP, 3, 3, 0b011), idle(Kind.TRANSWARP, 3, 7, 0b011)),
                "a light Transwarp core replaced by a capital one raises her top");
    }
}
