package dev.voidcraft.adapter.fabric.client.warp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.warp.Warp;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Live finding, 2026-12-29 (client.log 23:13:45 to 23:13:53, "WARP-CAMERA closed: state=READY off=61"): the Warp
 * camera flipped to the player's eyes and back and then closed by itself while she charged, because nothing counted
 * a player whose feet were off her deck as aboard before ENGAGING. Once open the camera belongs to the ship it was
 * opened on: it stays with her until the key, a hurt, a real step out of her bubble, or the end of the trip, and every
 * frame between has a camera. These drive it a client tick and a frame at a time.
 */
class WarpCameraKeeperTest {

    private static final long TICK = 50_000_000L;
    private static final double WATCHED = 5.0;
    private static final long SHIP = 7;

    private final WarpCameraKeeper keeper = new WarpCameraKeeper();
    private long now = 1_000_000_000L;

    private Optional<WarpCameraKeeper.Close> tick(Warp.State state, double past, boolean hurt) {
        now += TICK;
        return keeper.tick(now, state, past, hurt, WATCHED);
    }

    @ParameterizedTest
    @EnumSource(value = Warp.State.class, names = {"VALIDATING", "CHARGING", "READY", "ENGAGING", "TRANSIT",
            "DROPPING_OUT", "ARRIVING"})
    void carriedNotCarriedAndCarriedAgainItStaysWithHerEveryFrame(Warp.State state) {
        keeper.open(SHIP, now);
        String hull = "her hull";
        for (int i = 0; i < 10; i++) {
            // Carried: her deck under their feet.
            assertEquals(Optional.empty(), tick(state, 0, false), state + " carried");
            assertEquals(Optional.of(hull), keeper.frame(Optional.of(hull)));
        }
        for (int i = 0; i < 15; i++) {
            // Not carried: jumping, flying over her, gravity let go; still in her bubble.
            assertEquals(Optional.empty(), tick(state, 0, false), state + " not carried");
            assertEquals(Optional.of(hull), keeper.frame(Optional.of(hull)));
        }
        for (int i = 0; i < 10; i++) {
            assertEquals(Optional.empty(), tick(state, 0, false), state + " carried again");
        }
        assertTrue(keeper.isOpen());
        assertEquals(SHIP, keeper.ship());
    }

    @ParameterizedTest
    @EnumSource(value = Warp.State.class, names = {"VALIDATING", "CHARGING", "READY", "ENGAGING", "TRANSIT"})
    void theJumpsOwnFramesKeepTheCameraOnHer(Warp.State state) {
        keeper.open(SHIP, now);
        assertEquals(Optional.of("before"), keeper.frame(Optional.of("before")));
        // She is moved 5,000 km: for some frames this client has her nowhere, or her new place beside their old one.
        for (int i = 0; i < 40; i++) {
            assertEquals(Optional.empty(), tick(state, i % 2 == 0 ? Double.POSITIVE_INFINITY : 5_000_000, false));
            assertEquals(Optional.of("before"), keeper.frame(Optional.empty()), "frame " + i);
        }
        assertEquals(Optional.of("after"), keeper.frame(Optional.of("after")));
        assertEquals(Optional.empty(), tick(state, 0, false));
        assertTrue(keeper.isOpen());
    }

    @Test
    void aRealStepOutOfHerBubbleClosesIt() {
        keeper.open(SHIP, now);
        Optional<WarpCameraKeeper.Close> closed = Optional.empty();
        int ticks = 0;
        while (closed.isEmpty() && ticks < 100) {
            closed = tick(Warp.State.READY, 3.0, false);
            ticks++;
        }
        assertEquals(Optional.of(WarpCameraKeeper.Close.LEFT_BUBBLE), closed);
        assertEquals(WarpCameraKeeper.OUT_TICKS, ticks);
        assertTrue(!keeper.isOpen());
    }

    @Test
    void aMomentAtTheEdgeOfHerBubbleDoesNotCloseIt() {
        keeper.open(SHIP, now);
        for (int i = 0; i < 50; i++) {
            double past = i % WarpCameraKeeper.OUT_TICKS == 0 ? 0 : 0.6;
            assertEquals(Optional.empty(), tick(Warp.State.CHARGING, past, false), "tick " + i);
        }
    }

    @Test
    void aHurtClosesItAtOnce() {
        keeper.open(SHIP, now);
        tick(Warp.State.TRANSIT, 0, false);
        assertEquals(Optional.of(WarpCameraKeeper.Close.HURT), tick(Warp.State.TRANSIT, 0, true));
    }

    @Test
    void theTripsEndClosesItOnceSheHasBeenWatchedArriving() {
        keeper.open(SHIP, now);
        tick(Warp.State.TRANSIT, 0, false);
        int ticks = 0;
        Optional<WarpCameraKeeper.Close> closed = Optional.empty();
        while (closed.isEmpty() && ticks < 1000) {
            closed = tick(Warp.State.IDLE, 0, false);
            ticks++;
        }
        assertEquals(Optional.of(WarpCameraKeeper.Close.TRIP_OVER), closed);
        assertEquals(WATCHED, ticks * TICK / 1e9, 0.051);
    }

    @Test
    void aWarpCalledOffBeforeTheSnapClosesItAfterASecond() {
        keeper.open(SHIP, now);
        tick(Warp.State.CHARGING, 0, false);
        int ticks = 0;
        Optional<WarpCameraKeeper.Close> closed = Optional.empty();
        while (closed.isEmpty() && ticks < 1000) {
            closed = tick(Warp.State.IDLE, 0, false);
            ticks++;
        }
        assertEquals(Optional.of(WarpCameraKeeper.Close.TRIP_OVER), closed);
        assertEquals(1.0, ticks * TICK / 1e9, 0.051);
    }

    @Test
    void herNeverComingBackClosesItAfterTenSeconds() {
        keeper.open(SHIP, now);
        int ticks = 0;
        Optional<WarpCameraKeeper.Close> closed = Optional.empty();
        while (closed.isEmpty() && ticks < 1000) {
            closed = tick(Warp.State.TRANSIT, Double.POSITIVE_INFINITY, false);
            ticks++;
        }
        assertEquals(Optional.of(WarpCameraKeeper.Close.LOST), closed);
        assertEquals(WarpCameraKeeper.LOST_NANOS / 1e9, ticks * TICK / 1e9, 0.051);
    }

    @Test
    void closedItHasNoShipAndNoFrame() {
        assertEquals(-1, keeper.ship());
        assertEquals(Optional.empty(), keeper.frame(Optional.of("hull")));
        keeper.open(SHIP, now);
        keeper.frame(Optional.of("hull"));
        keeper.close();
        assertEquals(-1, keeper.ship());
        assertEquals(Optional.empty(), keeper.frame(Optional.empty()));
    }
}
