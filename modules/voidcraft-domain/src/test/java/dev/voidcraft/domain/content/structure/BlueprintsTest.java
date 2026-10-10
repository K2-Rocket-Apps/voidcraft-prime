package dev.voidcraft.domain.content.structure;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.ContentClass;
import dev.voidcraft.model.content.ContentType;
import dev.voidcraft.model.content.SpaceMaterial;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class BlueprintsTest {

    private static final CelestialKey KEY = new CelestialKey("voidcraft", "thing");
    private static final CelestialKey OTHER = new CelestialKey("voidcraft", "other");

    @Test
    @DisplayName("each class gets its own blueprint")
    void dispatch() {
        assertTrue(Blueprints.of(ContentClass.ASTEROID, KEY, 5L, 20) instanceof RockBlueprint);
        assertTrue(Blueprints.of(ContentClass.STATION, KEY, 5L, 30) instanceof StationBlueprint);
        assertTrue(Blueprints.of(ContentClass.DERELICT, KEY, 5L, 20) instanceof DerelictBlueprint);
    }

    @Test
    @DisplayName("the key is part of the design: the same seed under two keys builds two different things")
    void keyMatters() {
        for (ContentClass contentClass : ContentClass.values()) {
            if (!contentClass.blockBuilt()) {
                continue;
            }
            Map<SpaceMaterial, Long> a = Cells.census(Blueprints.of(contentClass, KEY, 5L, 24));
            Map<SpaceMaterial, Long> b = Cells.census(Blueprints.of(contentClass, OTHER, 5L, 24));
            assertTrue(!a.equals(b), contentClass + " ignores the key");
            assertEquals(a, Cells.census(Blueprints.of(contentClass, KEY, 5L, 24)), contentClass + " is not stable");
        }
    }

    @Test
    @DisplayName("an anomaly and a vessel are not made of blocks, so asking for their blueprint is refused")
    void notMadeOfBlocks() {
        for (ContentClass contentClass : ContentClass.values()) {
            if (!contentClass.blockBuilt()) {
                assertThrows(IllegalArgumentException.class, () -> Blueprints.of(contentClass, KEY, 5L, 24),
                        contentClass + " has no blueprint");
            }
        }
    }

    @Test
    @DisplayName("a radius a class cannot honour, and a radius past the ceiling, are refused")
    void radii() {
        assertThrows(IllegalArgumentException.class, () -> Blueprints.of(ContentClass.STATION, KEY, 5L, 15));
        assertThrows(IllegalArgumentException.class, () -> Blueprints.of(ContentClass.ASTEROID, KEY, 5L, 0));
        long over = ContentType.MAX_RADIUS_METRES + 1;
        assertThrows(IllegalArgumentException.class, () -> Blueprints.of(ContentClass.ASTEROID, KEY, 5L, over));
        assertTrue(Blueprints.of(ContentClass.ASTEROID, KEY, 5L, 1).bounds().volume() >= 1);
    }

    @Test
    @DisplayName("every material has a producer: some blueprint of some class places it (AGENTS.md: nothing "
            + "without a producer)")
    void everyMaterialIsProduced() {
        Set<SpaceMaterial> produced = EnumSet.noneOf(SpaceMaterial.class);
        for (ContentClass contentClass : ContentClass.values()) {
            if (!contentClass.blockBuilt()) {
                continue;
            }
            long radius = contentClass == ContentClass.ASTEROID ? 30 : 40;
            for (long seed = 1; seed <= 6; seed++) {
                produced.addAll(Cells.census(Blueprints.of(contentClass, KEY, seed, radius)).keySet());
            }
        }
        Set<SpaceMaterial> unproduced = EnumSet.allOf(SpaceMaterial.class);
        unproduced.removeAll(produced);
        assertEquals(Set.of(), unproduced, "constants no blueprint places");
    }
}
