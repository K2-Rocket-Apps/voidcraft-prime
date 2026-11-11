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
    private static final double CULL_BEYOND = TorpedoTrailStyle.MAX_DRAW_RANGE_METRES;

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
        trails.observeTick(1L, 0, CAMERA.x + 10.0, CAMERA.y, CAMERA.z, 10.0, CULL_BEYOND, 0L);
        trails.observeTick(1L, 0, CAMERA.x + 11.0, CAMERA.y, CAMERA.z, 10.0, CULL_BEYOND, interval);
        trails.observeTick(1L, 0, CAMERA.x + 12.0, CAMERA.y, CAMERA.z, 10.0, CULL_BEYOND, 2 * interval);

        List<TorpedoTrailRenderer.Prepared> out = prepared(trails, flashes, 2 * interval);

        assertEquals(2, out.size(), "three points chain into two segments");
    }

    @Test
    void particleBudgetLimitsTrailPointsButRetainsLaunchFlashes() {
        TorpedoTrailEffects trails = new TorpedoTrailEffects();
        LaunchFlashEffects flashes = new LaunchFlashEffects();
        for (int i = 0; i < 3; i++) {
            trails.observeTick(1L, 0, CAMERA.x + 10 + i, CAMERA.y, CAMERA.z, 10.0, CULL_BEYOND, i * 2L);
        }
        flashes.accept(2L, 0, CAMERA.x + 5, CAMERA.y, CAMERA.z, 4L);
        List<TorpedoTrailRenderer.Prepared> out = new ArrayList<>();
        TorpedoTrailRenderer.prepare(trails, flashes, 4L, 0.0, CAMERA, out, 2);
        assertEquals(1 + LaunchFlashStyle.QUADS_PER_FLASH, out.size());
    }

    @Test
    void budgetSharesPointsBetweenActiveRounds() {
        TorpedoTrailEffects trails = new TorpedoTrailEffects();
        LaunchFlashEffects flashes = new LaunchFlashEffects();
        for (int step = 0; step < 4; step++) {
            trails.observeTick(1L, 0, CAMERA.x + 10 + step, CAMERA.y, CAMERA.z, 10.0, CULL_BEYOND, step * 2L);
            trails.observeTick(2L, 0, CAMERA.x + 20 + step, CAMERA.y, CAMERA.z, 10.0, CULL_BEYOND, step * 2L);
        }
        List<TorpedoTrailRenderer.Prepared> out = new ArrayList<>();
        TorpedoTrailRenderer.prepare(trails, flashes, 6L, 0.0, CAMERA, out, 4);
        assertEquals(2, out.size(), "each round receives enough points for one segment");
    }

    @Test
    @DisplayName("a round with only one point draws nothing yet, since it has no segment")
    void aRoundWithOnePointDrawsNothing() {
        TorpedoTrailEffects trails = new TorpedoTrailEffects();
        LaunchFlashEffects flashes = new LaunchFlashEffects();
        trails.observeTick(1L, 0, CAMERA.x + 10.0, CAMERA.y, CAMERA.z, 10.0, CULL_BEYOND, 0L);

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
    @DisplayName("a launch flash past the draw range is not drawn, whatever the store held")
    void aLaunchFlashPastDrawRangeDrawsNothing() {
        TorpedoTrailEffects trails = new TorpedoTrailEffects();
        LaunchFlashEffects flashes = new LaunchFlashEffects();
        double farAway = CAMERA.x + LaunchFlashStyle.MAX_DRAW_RANGE_METRES * 2.0;
        flashes.accept(1L, 0, farAway, CAMERA.y, CAMERA.z, 0L);

        assertTrue(prepared(trails, flashes, 0L).isEmpty(),
                "a launch this far from the viewer is either stale or was never meant for this "
                        + "client, so nothing may be inferred from a stored-but-undrawable flash");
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
    @DisplayName("many simultaneous rounds saturate the point budget, and the frame still stays inside it")
    void manySimultaneousRoundsSaturateTheBudget() {
        TorpedoTrailEffects trails = new TorpedoTrailEffects();
        LaunchFlashEffects flashes = new LaunchFlashEffects();
        long interval = TorpedoTrailStyle.EMISSION_INTERVAL_TICKS;
        // One round can never hold more than POINT_LIFETIME_TICKS / EMISSION_INTERVAL_TICKS points
        // alive at once, however long it keeps emitting: older points of the same round expire on
        // their own lifetime long before 512 of them could ever accumulate. So the worst case this
        // budget actually has to hold is spread across enough simultaneous rounds to saturate it,
        // each near its own steady-state ceiling, not piled onto one round's chain.
        long pointsPerRoundAtSteadyState = TorpedoTrailStyle.POINT_LIFETIME_TICKS / interval;
        int rounds = (int) (TorpedoTrailStyle.MAX_ACTIVE_POINTS / pointsPerRoundAtSteadyState) + 1;
        long tick = 0L;
        for (long step = 0; step < pointsPerRoundAtSteadyState + 5; step++) {
            for (int round = 0; round < rounds; round++) {
                trails.observeTick(round, 0, CAMERA.x + step, CAMERA.y, CAMERA.z, 10.0, CULL_BEYOND, tick);
            }
            if (step < pointsPerRoundAtSteadyState + 4) {
                // Advance to the next emission tick, but stop before overshooting the last pass:
                // ageing even one interval past the final emission would expire each round's oldest
                // surviving point and understate the saturated count this case needs to prove.
                tick += interval;
            }
        }
        for (long id = 0; id < LaunchFlashStyle.MAX_ACTIVE_FLASHES; id++) {
            flashes.accept(id, 0, CAMERA.x, CAMERA.y, CAMERA.z, tick);
        }
        assertEquals(TorpedoTrailStyle.MAX_ACTIVE_POINTS, trails.activeCount(tick),
                "this case must actually saturate the shared budget, or it proves nothing");

        // The exact quad count this saturated state must produce, computed from the store's own
        // reported points rather than assumed: one segment fewer than each round's own point count.
        int expectedRibbonSegments = trails.pointsByRound(tick).values().stream()
                .mapToInt(points -> Math.max(0, points.size() - 1))
                .sum();
        int expectedFlashQuads = LaunchFlashStyle.MAX_ACTIVE_FLASHES * LaunchFlashStyle.QUADS_PER_FLASH;

        int quads = prepared(trails, flashes, tick).size();

        assertEquals(expectedRibbonSegments + expectedFlashQuads, quads);
        assertTrue(quads <= TorpedoTrailRenderer.MAX_QUADS_PER_FRAME,
                "the stores' own caps are what bound the frame, whatever the engagement size was");
        assertTrue(quads > TorpedoTrailStyle.MAX_ACTIVE_POINTS - rounds - expectedFlashQuads,
                "this case must genuinely approach the worst case, not merely stay under it");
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
