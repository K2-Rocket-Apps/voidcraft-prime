package dev.voidcraft.bootstrap.scenario;

import static dev.voidcraft.bootstrap.scenario.ShipworksFit.v;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.launcher.LauncherTypes;
import org.junit.jupiter.api.Test;

class AeternumOutfitTest {

    @Test
    void everyShieldFaceHasEightPhysicalStrategicEmitters() {
        var b = AeternumHull.build().hull();
        var geometry = AeternumOutfit.shieldGeometry(b);
        var counts = new java.util.EnumMap<dev.voidcraft.model.shield.ShieldRegion, Integer>(
                dev.voidcraft.model.shield.ShieldRegion.class);
        var type = v(dev.voidcraft.domain.shield.ShieldEmitterTypes.EMITTER_BLOCK, AeternumFrame.GRADE);
        b.ship.blocks().forEach((cell, placement) -> {
            if (placement.type().equals(type)) {
                var region = dev.voidcraft.model.shield.ShieldClassifier.classifyLocalPoint(
                        geometry, cell.centreInModel()).orElseThrow();
                counts.merge(region, 1, Integer::sum);
            }
        });
        for (var region : dev.voidcraft.model.shield.ShieldRegion.values()) {
            assertEquals(8, counts.getOrDefault(region, 0).intValue(), region.toString());
        }
    }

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
