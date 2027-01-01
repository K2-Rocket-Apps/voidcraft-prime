package dev.voidcraft.adapter.fabric.client.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;

import dev.voidcraft.client.audio.PunchThroughSounds;
import dev.voidcraft.model.shield.ShieldHitSource;
import org.joml.Vector3d;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * A punch-through's explosion is heard as the picture bursts it, on the picture's own clock, in normal time and
 * under the developer timescale (review finding 6).
 */
class PunchThroughSoundClockTest {

    private static final double[] METRES = {0.0, 3.0, 60.0, 135.0, 5_000.0};
    private static final float[] FRAMES = {0.0f, 0.25f, 0.5f, 0.75f, 0.99f};

    @AfterEach
    void normalTime() {
        ProjectileClientState.resetTimescale();
    }

    @Test
    @DisplayName("in normal time the sound is played at the end of the tick after which the burst is first drawn")
    void normalTimeAgrees() {
        for (double metres : METRES) {
            for (int told = 0; told < 3; told++) {
                assertAgrees(1_000, metres, told);
            }
        }
    }

    @Test
    @DisplayName("slowed to 0.25 by /voidcraftdev timescale, the sound waits as long as the picture does")
    void slowMotionAgrees() {
        for (int scale : new int[] {250, 500, 100}) {
            for (double metres : METRES) {
                for (int told = 0; told < 7; told++) {
                    assertAgrees(scale, metres, told);
                }
            }
        }
    }

    /**
     * Plays one client tick at a time as the client does: the packet is handed over in the tick's tasks, the sound's
     * moment is asked at the end of the tick before the clocks advance (this class's receiver registers before the
     * client bootstrap's clock handler), then the frames are drawn.
     */
    private static void assertAgrees(int thousandths, double metres, int toldTick) {
        ProjectileClientState.resetTimescale();
        ProjectileClientState.timescale(thousandths);
        PunchThroughs picture = new PunchThroughs();
        PunchThroughSounds sounds = new PunchThroughSounds();
        Vector3d strike = new Vector3d(0.5, 8.5 + metres, 0.5);
        Vector3d hull = new Vector3d(0.5, 8.5, 0.5);
        long heardAt = -1;
        long drawnAfter = -1;
        for (long tick = 0; tick < 200 && (heardAt < 0 || drawnAfter < 0); tick++) {
            if (tick == toldTick) {
                double start = PunchThroughClientNetworking.told();
                picture.accept(9L, strike, hull, 0.75, ShieldHitSource.TORPEDO, 1L, start);
                sounds.queue(9L, hull.x, hull.y, hull.z, 0.75, tick, start,
                        PunchThroughSounds.travelSeconds(strike.distance(hull)));
            }
            long now = tick;
            if (heardAt < 0) {
                boolean[] heard = {false};
                sounds.due(tick, PunchThroughClientNetworking.heardBy(), due -> heard[0] = true);
                heardAt = heard[0] ? now : -1;
            }
            ProjectileClientState.advanceTick();
            for (float frame : FRAMES) {
                double seen = PunchThroughRenderer.seconds(frame);
                if (drawnAfter < 0 && picture.live(seen).stream().anyMatch(punch -> punch.bursts(seen))) {
                    drawnAfter = now;
                }
            }
        }
        assertEquals(drawnAfter, heardAt, "timescale " + thousandths + ", " + metres + " m, told in tick " + toldTick
                + ": the sound's tick against the tick after which the burst is first drawn");
    }
}
