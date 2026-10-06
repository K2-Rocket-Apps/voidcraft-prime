package dev.voidcraft.bootstrap.scenario.cosco;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.shield.ShieldClassifier;
import dev.voidcraft.model.shield.ShieldFieldGeometry;
import dev.voidcraft.model.shield.ShieldRegion;
import dev.voidcraft.model.space.BlockCell;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Every face of her shield has capital emitters spread along her: each emitter the production rule
 * authors from her blocks is given the region ADR-0048 gives it — the region of her field its position
 * falls in, the field fitted to her block extent exactly as {@code ShieldSystem} fits it — and every one
 * of the six regions must be held up by at least four capital emitters backed by at least three
 * pressure zones, so no one hit or lost zone takes a face down.
 */
class CoscoShieldsTest {

    @ParameterizedTest(name = "{0}")
    @EnumSource(HullProfile.class)
    void everyFaceHasFourCapitalEmittersAcrossThreeZones(HullProfile profile) {
        CoscoRaster raster = CoscoRaster.of(profile);
        ShieldFieldGeometry field = ShieldFieldGeometry.fittedTo(raster.hull.bounds(), ShieldFieldGeometry.standard());
        Map<ShieldRegion, Integer> count = new EnumMap<>(ShieldRegion.class);
        Map<ShieldRegion, Set<Integer>> zones = new EnumMap<>(ShieldRegion.class);
        int emitters = 0;
        for (CoscoComponents.Found f : CoscoComponents.discover(raster)) {
            if (!f.component().typeId().equals(ShieldEmitterTypes.EMITTER)) {
                continue;
            }
            emitters++;
            assertEquals(ComponentGrade.CAPITAL, f.component().grade(), "a capital emitter at " + f.cell());
            ShieldRegion region = ShieldClassifier.classifyLocalPoint(field, f.component().placement().modelCentre())
                    .orElseThrow(() -> new AssertionError("an emitter outside her field at " + f.cell()));
            count.merge(region, 1, Integer::sum);
            zones.computeIfAbsent(region, r -> new HashSet<>()).add(zoneBehind(raster, f.cell()));
        }
        assertTrue(emitters >= HullExpectations.of(profile).minShieldEmitters(), "she carries " + emitters
                + " emitters");
        for (ShieldRegion region : ShieldRegion.values()) {
            assertTrue(count.getOrDefault(region, 0) >= 4, region + " has " + count.getOrDefault(region, 0)
                    + " emitters: " + count);
            assertTrue(zones.get(region).size() >= 3, region + " is backed by zones " + zones.get(region));
        }
    }

    /** The pressure zone an emitter stands in or is set into: the nearest zone within six cells. */
    private static int zoneBehind(CoscoRaster raster, BlockCell c) {
        CoscoLayout layout = raster.hull.layout();
        int best = 0;
        int bestDistance = Integer.MAX_VALUE;
        for (int dx = -6; dx <= 6; dx++) {
            for (int dy = -6; dy <= 6; dy++) {
                for (int dz = -6; dz <= 6; dz++) {
                    int zone = layout.zoneOf(c.x() + dx, c.y() + dy, c.z() + dz);
                    int distance = Math.abs(dx) + Math.abs(dy) + Math.abs(dz);
                    if (zone != 0 && distance < bestDistance) {
                        best = zone;
                        bestDistance = distance;
                    }
                }
            }
        }
        return best;
    }
}
