package dev.voidcraft.bootstrap.scenario;

import static dev.voidcraft.bootstrap.scenario.ShipworksFit.v;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.launcher.LauncherTypes;
import org.junit.jupiter.api.Test;

class AeternumOutfitTest {

    @Test
    void carriesEverySpecifiedCombatComponent() {
        ShipworksBuild b = AeternumHull.build().hull();
        AeternumOutfit.COMBAT.forEach((type, count) ->
                assertEquals(count.longValue(), b.count(v(type, AeternumFrame.GRADE)), type.toString()));
        assertEquals(24L, b.count(v(LauncherTypes.MAGAZINE_BLOCK, AeternumFrame.GRADE)));
        assertTrue(b.ship.size() >= AeternumFrame.MIN_BLOCKS);
        assertTrue(b.ship.size() <= AeternumFrame.MAX_BLOCKS);
        long lifts = b.count(v(dev.voidcraft.domain.propulsion.ThrusterTypes.LIFT_ENGINE_BLOCK,
                AeternumFrame.GRADE));
        double mass = AeternumMass.kilograms(b);
        double acceleration = lifts * AeternumMass.thrust() / mass / AeternumMass.GRAVITY;
        System.out.printf("Aeternum blocks=%d estimated mass=%.0f kg lift=%.3f g%n",
                b.ship.size(), mass, acceleration);
        assertTrue(acceleration >= AeternumMass.TARGET_G, "insufficient installed lift: " + acceleration);
    }
}
