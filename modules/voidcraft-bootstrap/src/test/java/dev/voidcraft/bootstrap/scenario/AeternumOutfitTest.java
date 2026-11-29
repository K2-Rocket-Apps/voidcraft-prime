package dev.voidcraft.bootstrap.scenario;

import static dev.voidcraft.bootstrap.scenario.ShipworksFit.v;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.launcher.LauncherTypes;
import org.junit.jupiter.api.Test;

class AeternumOutfitTest {

    @Test
    void carriesEverySpecifiedCombatComponent() {
        ShipworksBuild b = AeternumFrame.build();
        AeternumOutfit.install(b);
        AeternumOutfit.COMBAT.forEach((type, count) ->
                assertEquals(count.longValue(), b.count(v(type, AeternumFrame.GRADE)), type.toString()));
        assertEquals(24L, b.count(v(LauncherTypes.MAGAZINE_BLOCK, AeternumFrame.GRADE)));
        assertTrue(b.ship.size() <= AeternumFrame.MAX_BLOCKS);
    }
}
