package dev.voidcraft.adapter.fabric.client.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.projectile.ProjectileBroadcast;
import dev.voidcraft.model.projectile.TorpedoTrailDetail;
import dev.voidcraft.model.projectile.TorpedoTrailStyle;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The one place the emission cull radius and the model's own bound on it can be checked against
 * each other, mirroring {@code WeaponBeamLodBoundTest}. {@code voidcraft-model} may not name a
 * transport module, so {@link TorpedoTrailStyle#MAX_DRAW_RANGE_METRES} restates {@link
 * ProjectileBroadcast#INTEREST_RADIUS_METRES} rather than importing it; this module is allowed to
 * see both, so this is where they are pinned together.
 */
class TorpedoTrailLodBoundTest {

    @Test
    @DisplayName("the model's draw-range bound is the transport's own interest radius")
    void theModelBoundMatchesTheInterestRadius() {
        assertEquals(
                ProjectileBroadcast.INTEREST_RADIUS_METRES,
                TorpedoTrailStyle.MAX_DRAW_RANGE_METRES,
                0.0,
                "a drifted bound would either cull rounds a server still broadcasts or emit for "
                        + "ones it never sent");
    }

    @Test
    @DisplayName("the reduced-detail threshold still throttles, never culls, inside the radius the caller uses")
    void theReducedThresholdDegradesInsideTheRadiusTheCallerUses() {
        assertTrue(
                TorpedoTrailStyle.REDUCED_BEYOND_METRES < ProjectileBroadcast.INTEREST_RADIUS_METRES,
                "a trail must reach REDUCED before it is culled");
        assertEquals(
                TorpedoTrailDetail.FULL,
                TorpedoTrailDetail.select(
                        0.0, TorpedoTrailStyle.REDUCED_BEYOND_METRES,
                        ProjectileBroadcast.INTEREST_RADIUS_METRES));
        assertEquals(
                TorpedoTrailDetail.REDUCED,
                TorpedoTrailDetail.select(
                        TorpedoTrailStyle.REDUCED_BEYOND_METRES, TorpedoTrailStyle.REDUCED_BEYOND_METRES,
                        ProjectileBroadcast.INTEREST_RADIUS_METRES));
        assertEquals(
                TorpedoTrailDetail.CULLED,
                TorpedoTrailDetail.select(
                        ProjectileBroadcast.INTEREST_RADIUS_METRES, TorpedoTrailStyle.REDUCED_BEYOND_METRES,
                        ProjectileBroadcast.INTEREST_RADIUS_METRES));
    }
}
