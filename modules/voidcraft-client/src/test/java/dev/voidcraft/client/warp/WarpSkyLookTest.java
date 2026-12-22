package dev.voidcraft.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import dev.voidcraft.client.warp.WarpSkyLook.Kind;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Which of the warp sky's pictures is drawn, and what the view's field does. */
class WarpSkyLookTest {

    @Test
    @DisplayName("the player's own picture is the full one, smoothed")
    void full() {
        assertEquals(new WarpSkyLook(Kind.SHADER, false, true, 46), WarpSkyLook.of(true, true, false, false, true));
    }

    @Test
    @DisplayName("Fast graphics and every viewscreen get the cheaper one")
    void cheaper() {
        WarpSkyLook cheap = new WarpSkyLook(Kind.SHADER, true, false, 18);
        assertEquals(cheap, WarpSkyLook.of(true, true, false, false, false), "Fast graphics");
        assertEquals(cheap, WarpSkyLook.of(true, true, false, true, true), "a viewscreen");
        assertEquals(cheap, WarpSkyLook.of(true, true, false, true, false), "a viewscreen with Fast graphics");
    }

    @Test
    @DisplayName("a shader pack, or a shader that did not load, gets the plain walls and never the shader")
    void plain() {
        for (boolean viewscreen : new boolean[] {false, true}) {
            for (boolean fancy : new boolean[] {false, true}) {
                assertEquals(Kind.PLAIN, WarpSkyLook.of(true, true, true, viewscreen, fancy).kind(), "a pack");
                assertEquals(Kind.PLAIN, WarpSkyLook.of(true, false, false, viewscreen, fancy).kind(), "no shader");
            }
        }
    }

    @Test
    @DisplayName("nothing shown is nothing drawn, and no picture makes an object")
    void nothing() {
        assertEquals(Kind.NONE, WarpSkyLook.of(false, true, false, false, true).kind());
        assertEquals(Kind.NONE, WarpSkyLook.of(false, false, true, true, false).kind());
        assertSame(WarpSkyLook.of(true, true, false, false, true), WarpSkyLook.of(true, true, false, false, true));
        assertSame(WarpSkyLook.of(true, true, true, false, true), WarpSkyLook.of(true, false, false, false, true));
    }

    @Test
    @DisplayName("the view kick follows the player's own FOV Effects setting")
    void kick() {
        assertEquals(70 * 1.24, WarpViewKick.apply(70, .24, 1), 1e-9, "all of it");
        assertEquals(70 * 1.12, WarpViewKick.apply(70, .24, .5), 1e-9, "half of it");
        assertEquals(70, WarpViewKick.apply(70, .24, 0), 0, "none of it");
        assertEquals(70 * .95, WarpViewKick.apply(70, -.05, 1), 1e-9, "the hush draws the view in");
        assertEquals(63.4, WarpViewKick.apply(63.4, 0, 1), 0, "no kick leaves the field exactly as it was");
        assertEquals(160, WarpViewKick.apply(140, .24, 1), 1e-9, "never past what the game can draw");
        assertEquals(170, WarpViewKick.apply(170, 0, 1), 0, "and another mod's own choice is not touched");
        assertEquals(70, WarpViewKick.apply(70, Double.NaN, 1), 0, "a broken number does nothing");
    }
}
