package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.adapter.fabric.client.warp.WarpCamera.Act;
import org.junit.jupiter.api.Test;

/** What the camera outside shows of her while she is in the lane: her going, her warp, her coming; one at a time. */
class WarpCameraActTest {

    @Test
    void sheIsWatchedGoingThenUnderWayThenComing() {
        assertEquals(Act.GOING, WarpCamera.act(0, 0, 30, 0.8));
        assertEquals(Act.GOING, WarpCamera.act(1.99, 0, 28, 0.8));
        assertEquals(Act.UNDER_WAY, WarpCamera.act(2, 0, 28, 0.8));
        assertEquals(Act.UNDER_WAY, WarpCamera.act(Double.NaN, 0, 28, 0.8), "the jump's clock has run out");
        assertEquals(Act.UNDER_WAY, WarpCamera.act(Double.NaN, 0, 0.81, 0.8));
        assertEquals(Act.COMING, WarpCamera.act(Double.NaN, 0, 0.8, 0.8));
        assertEquals(Act.COMING, WarpCamera.act(Double.NaN, 0, 2.4, 2.4), "by Transwarp sooner");
    }

    @Test
    void aGroupBehindHerIsWatchedGoingToo() {
        assertEquals(Act.GOING, WarpCamera.act(2.1, 0.5, 28, 0.8));
        assertEquals(Act.COMING, WarpCamera.act(2.1, 0.5, 0.7, 0.8), "but not into her own coming, on a short trip");
        assertEquals(Act.GOING, WarpCamera.act(1, 0.5, 0.7, 0.8), "and her own going is never cut off");
    }

    @Test
    void whenItIsNotKnownHowLongSheHasSheIsUnderWay() {
        assertEquals(Act.UNDER_WAY, WarpCamera.act(Double.NaN, 0, Double.NaN, 0.8));
    }
}
