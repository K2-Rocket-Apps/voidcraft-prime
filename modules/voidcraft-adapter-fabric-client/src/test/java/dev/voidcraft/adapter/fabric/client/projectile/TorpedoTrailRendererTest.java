package dev.voidcraft.adapter.fabric.client.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.client.projectile.LaunchFlashEffects;
import dev.voidcraft.client.projectile.TorpedoTrailEffects;
import dev.voidcraft.model.projectile.LaunchFlashStyle;
import dev.voidcraft.model.projectile.TorpedoTrailStyle;
import java.util.ArrayList;
import java.util.List;
import org.joml.Vector3d;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * What one frame draws for the trail and launch-flash stores, decided with no graphics pipeline
 * running — mirroring {@code ProjectileRendererTest}'s shape.
 */
class TorpedoTrailRendererTest {

    private static final Vector3d CAMERA = new Vector3d(0.0, 64.0, 0.0);

    private static List<TorpedoTrailRenderer.Prepared> prepared(
            TorpedoTrailEffects trails, LaunchFlashEffects flashes, long tick) {
        List<TorpedoTrailRenderer.Prepared> out = new ArrayList<>();
        TorpedoTrailRenderer.prepare(trails, flashes, tick, 0.0, CAMERA, out);
        return out;
    }

    @Test
    @DisplayName("a round with two or more trail points is chained into one quad per segment")
    void aRoundWithMultiplePointsIsChained() {
        TorpedoTrailEffects trails = new TorpedoTrailEffects();
        LaunchFlashEffects flashes = new LaunchFlashEffects();
        long interval = TorpedoTrailStyle.EMISSION_INTERVAL_TICKS;
        trails.observeTick(1L, 0, CAMERA.x + 10.0, CAMERA.y, CAMERA.z, 10.0, 0L);
        trails.observeTick(1L, 0, CAMERA.x + 11.0, CAMERA.y, CAMERA.z, 10.0, interval);
        trails.observeTick(1L, 0, CAMERA.x + 12.0, CAMERA.y, CAMERA.z, 10.0, 2 * interval);

        List<TorpedoTrailRenderer.Prepared> out = prepared(trails, flashes, 2 * interval);

        assertEquals(2, out.size(), "three points chain into two segments");
    }

    @Test
    @DisplayName("a round with only one point draws nothing yet, since it has no segment")
    void aRoundWithOnePointDrawsNothing() {
        TorpedoTrailEffects trails = new TorpedoTrailEffects();
        LaunchFlashEffects flashes = new LaunchFlashEffects();
        trails.observeTick(1L, 0, CAMERA.x + 10.0, CAMERA.y, CAMERA.z, 10.0, 0L);

        assertTrue(prepared(trails, flashes, 0L).isEmpty());
    }

    @Test
    @DisplayName("a live launch flash draws its core and glow quads")
    void aLaunchFlashDrawsCoreAndGlow() {
        TorpedoTrailEffects trails = new TorpedoTrailEffects();
        LaunchFlashEffects flashes = new LaunchFlashEffects();
        flashes.accept(1L, 0, CAMERA.x + 5.0, CAMERA.y, CAMERA.z, 0L);

        List<TorpedoTrailRenderer.Prepared> out = prepared(trails, flashes, 0L);

        assertEquals(LaunchFlashStyle.QUADS_PER_FLASH, out.size());
    }

    @Test
    @DisplayName("a launch flash whose lifetime has fully elapsed draws nothing")
    void anExpiredLaunchFlashDrawsNothing() {
        TorpedoTrailEffects trails = new TorpedoTrailEffects();
        LaunchFlashEffects flashes = new LaunchFlashEffects();
        flashes.accept(1L, 0, CAMERA.x + 5.0, CAMERA.y, CAMERA.z, 0L);

        assertTrue(prepared(trails, flashes, LaunchFlashStyle.LIFETIME_TICKS).isEmpty());
    }

    @Test
    @DisplayName("a full store of trail points and launch flashes still costs no more than the budget")
    void theWorstCaseFrameStaysInsideTheBudget() {
        TorpedoTrailEffects trails = new TorpedoTrailEffects();
        LaunchFlashEffects flashes = new LaunchFlashEffects();
        long interval = TorpedoTrailStyle.EMISSION_INTERVAL_TICKS;
        long tick = 0L;
        // Force the whole point budget onto one round's chain: the theoretical worst case for
        // segment count, since it costs points - 1 quads rather than fewer points spread thinner
        // across more rounds.
        for (int emitted = 0; emitted < TorpedoTrailStyle.MAX_ACTIVE_POINTS; emitted++) {
            trails.observeTick(1L, 0, CAMERA.x + emitted, CAMERA.y, CAMERA.z, 10.0, tick);
            tick += interval;
        }
        for (long id = 0; id < LaunchFlashStyle.MAX_ACTIVE_FLASHES; id++) {
            flashes.accept(id, 0, CAMERA.x, CAMERA.y, CAMERA.z, tick);
        }

        int quads = prepared(trails, flashes, tick).size();

        assertTrue(quads <= TorpedoTrailRenderer.MAX_QUADS_PER_FRAME,
                "the stores' own caps are what bound the frame, whatever the engagement size was");
    }

    @Test
    @DisplayName("preparing a frame clears whatever the last frame left, so nothing is drawn twice")
    void preparingReusesTheCallersList() {
        TorpedoTrailEffects trails = new TorpedoTrailEffects();
        LaunchFlashEffects flashes = new LaunchFlashEffects();
        flashes.accept(1L, 0, CAMERA.x + 5.0, CAMERA.y, CAMERA.z, 0L);
        List<TorpedoTrailRenderer.Prepared> out = new ArrayList<>();

        TorpedoTrailRenderer.prepare(trails, flashes, 0L, 0.0, CAMERA, out);
        TorpedoTrailRenderer.prepare(trails, flashes, 0L, 0.0, CAMERA, out);

        assertEquals(LaunchFlashStyle.QUADS_PER_FLASH, out.size());
    }
}
