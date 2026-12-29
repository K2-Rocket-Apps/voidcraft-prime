package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A coil's face is drawn in what its block wears now: the coil's glow and charge change its texture between two
 * looks for her lamps, which are ten seconds apart.
 */
class WarpWindowsCoilTest {

    /** Stands for a block state: one object for each, compared by identity as Minecraft's are. */
    private static final Object IDLE = new Object();
    private static final Object CHARGED = new Object();
    private static final Object GONE = new Object();

    private final List<Object> fetched = new ArrayList<>();

    private String wear(Object state) {
        fetched.add(state);
        if (state == GONE) {
            return null;
        }
        return state == IDLE ? "idle skin" : "charged skin";
    }

    @Test
    @DisplayName("while the coil is as it was found, the skin kept for it is drawn and nothing is fetched")
    void unchangedKeepsItsSkin() {
        Object[] states = {IDLE};
        String[] skins = {"idle skin"};

        for (int frame = 0; frame < 3; frame++) {
            assertEquals("idle skin", WarpWindows.current(states, skins, 0, IDLE, this::wear));
        }

        assertEquals(List.of(), fetched);
    }

    @Test
    @DisplayName("when it charges, its new skin is fetched once, kept beside its state, and drawn")
    void changedFetchesOnceAndKeeps() {
        Object[] states = {IDLE};
        String[] skins = {"idle skin"};

        assertEquals("charged skin", WarpWindows.current(states, skins, 0, CHARGED, this::wear));
        assertEquals("charged skin", WarpWindows.current(states, skins, 0, CHARGED, this::wear));

        assertEquals(List.of(CHARGED), fetched, "once, not every frame");
        assertSame(CHARGED, states[0]);
        assertEquals("charged skin", skins[0]);

        assertEquals("idle skin", WarpWindows.current(states, skins, 0, IDLE, this::wear), "and back again");
        assertEquals(List.of(CHARGED, IDLE), fetched);
    }

    @Test
    @DisplayName("a block that no longer wears a skin there draws nothing, and is not asked again each frame")
    void noSkinDrawsNothing() {
        Object[] states = {IDLE, IDLE};
        String[] skins = {"idle skin", "idle skin"};

        assertNull(WarpWindows.current(states, skins, 0, GONE, this::wear));
        assertNull(WarpWindows.current(states, skins, 0, GONE, this::wear));

        assertEquals(List.of(GONE), fetched);
        assertEquals("idle skin", skins[1], "another face is its own");
    }
}
