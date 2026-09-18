package dev.voidcraft.adapter.fabric.client.weapon;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.adapter.fabric.weapon.WeaponFireBroadcast;
import dev.voidcraft.model.weapon.WeaponBeamDetail;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponTracerStyle;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * The one place the renderer's cull radius and the model's own bound on it can be checked against
 * each other. {@code voidcraft-model} may not name a transport module, so
 * {@link WeaponTracerStyle#MAX_LOD_CORE_ONLY_METRES} restates
 * {@link WeaponFireBroadcast#INTEREST_RADIUS_METRES} rather than importing it; this module is
 * allowed to see both, so this is where they are pinned together.
 */
class WeaponBeamLodBoundTest {

    @Test
    @DisplayName("the model's LOD bound is the transport's own interest radius")
    void theModelBoundMatchesTheInterestRadius() {
        assertEquals(
                WeaponFireBroadcast.INTEREST_RADIUS_METRES,
                WeaponTracerStyle.MAX_LOD_CORE_ONLY_METRES,
                0.0,
                "a drifted bound would either cull shots a server still broadcasts or draw ones "
                        + "it never sent");
    }

    @Test
    @DisplayName("every style still degrades and culls inside the radius the renderer passes")
    void everyStyleDegradesInsideTheRadiusTheRendererUses() {
        for (WeaponKind kind : WeaponKind.values()) {
            WeaponTracerStyle style = WeaponTracerStyle.forKind(kind);
            assertTrue(
                    style.lodCoreOnlyMetres() < WeaponFireBroadcast.INTEREST_RADIUS_METRES,
                    kind + " must reach CORE_ONLY before it is culled");
            assertEquals(
                    WeaponBeamDetail.FULL,
                    WeaponBeamDetail.select(
                            0.0, style.lodCoreOnlyMetres(),
                            WeaponFireBroadcast.INTEREST_RADIUS_METRES));
            assertEquals(
                    WeaponBeamDetail.CORE_ONLY,
                    WeaponBeamDetail.select(
                            style.lodCoreOnlyMetres(), style.lodCoreOnlyMetres(),
                            WeaponFireBroadcast.INTEREST_RADIUS_METRES));
            assertEquals(
                    WeaponBeamDetail.CULLED,
                    WeaponBeamDetail.select(
                            WeaponFireBroadcast.INTEREST_RADIUS_METRES,
                            style.lodCoreOnlyMetres(),
                            WeaponFireBroadcast.INTEREST_RADIUS_METRES));
        }
    }
}
