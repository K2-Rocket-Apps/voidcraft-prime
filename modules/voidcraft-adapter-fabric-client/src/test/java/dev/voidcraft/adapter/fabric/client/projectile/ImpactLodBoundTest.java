package dev.voidcraft.adapter.fabric.client.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.projectile.ProjectileBroadcast;
import dev.voidcraft.model.projectile.ImpactDetail;
import dev.voidcraft.model.projectile.ImpactEffectStyle;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The one place Issue #155's own draw-range bound and the transport's interest radius can be
 * checked against each other, mirroring {@code TorpedoTrailLodBoundTest}. {@code voidcraft-model}
 * may not name a transport module, so {@link ImpactEffectStyle#MAX_DRAW_RANGE_METRES} restates
 * {@link ProjectileBroadcast#INTEREST_RADIUS_METRES} rather than importing it; this module is
 * allowed to see both, so this is where they are pinned together.
 */
class ImpactLodBoundTest {

    @Test
    @DisplayName("the model's draw-range bound is the transport's own interest radius")
    void theModelBoundMatchesTheInterestRadius() {
        assertEquals(
                ProjectileBroadcast.INTEREST_RADIUS_METRES,
                ImpactEffectStyle.MAX_DRAW_RANGE_METRES,
                0.0,
                "a drifted bound would either cull impacts a server still broadcasts or draw ones "
                        + "it never sent");
    }

    @Test
    @DisplayName("the reduced-detail threshold still draws, never culls, inside the radius the caller uses")
    void theReducedThresholdDegradesInsideTheRadiusTheCallerUses() {
        assertTrue(
                ImpactEffectStyle.REDUCED_BEYOND_METRES < ProjectileBroadcast.INTEREST_RADIUS_METRES,
                "a sequence must reach REDUCED before it is culled");
        assertEquals(
                ImpactDetail.FULL,
                ImpactDetail.select(
                        0.0, ImpactEffectStyle.REDUCED_BEYOND_METRES,
                        ProjectileBroadcast.INTEREST_RADIUS_METRES));
        assertEquals(
                ImpactDetail.REDUCED,
                ImpactDetail.select(
                        ImpactEffectStyle.REDUCED_BEYOND_METRES, ImpactEffectStyle.REDUCED_BEYOND_METRES,
                        ProjectileBroadcast.INTEREST_RADIUS_METRES));
        assertEquals(
                ImpactDetail.CULLED,
                ImpactDetail.select(
                        ProjectileBroadcast.INTEREST_RADIUS_METRES, ImpactEffectStyle.REDUCED_BEYOND_METRES,
                        ProjectileBroadcast.INTEREST_RADIUS_METRES));
    }
}
