package dev.voidcraft.adapter.fabric.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.content.SpaceMaterial;
import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SpaceMaterialIdsTest {

    @Test
    @DisplayName("every abstract material is a block with its own id, in the form namespace:path")
    void everyMaterialHasABlock() {
        Set<String> seen = new HashSet<>();
        for (SpaceMaterial material : SpaceMaterial.values()) {
            String id = SpaceMaterialIds.of(material);
            assertTrue(id.matches("[a-z0-9_.-]+:[a-z0-9_./-]+"), material + " -> " + id);
            assertTrue(seen.add(id), material + " shares " + id + " with another material");
        }
    }

    @Test
    @DisplayName("the palette is the one the ADR names: vanilla rock and ore, the mod's own hull blocks")
    void palette() {
        assertEquals("minecraft:deepslate", SpaceMaterialIds.of(SpaceMaterial.ROCK_DEEP));
        assertEquals("minecraft:stone", SpaceMaterialIds.of(SpaceMaterial.ROCK_STONE));
        assertEquals("minecraft:tuff", SpaceMaterialIds.of(SpaceMaterial.ROCK_TUFF));
        assertEquals("minecraft:deepslate_iron_ore", SpaceMaterialIds.of(SpaceMaterial.ORE_IRON));
        assertEquals("minecraft:deepslate_copper_ore", SpaceMaterialIds.of(SpaceMaterial.ORE_COPPER));
        assertEquals("voidcraft:hull_plate", SpaceMaterialIds.of(SpaceMaterial.HULL_PLATE));
        assertEquals("voidcraft:structural_rib", SpaceMaterialIds.of(SpaceMaterial.HULL_RIB));
        assertEquals("voidcraft:wall_panel", SpaceMaterialIds.of(SpaceMaterial.HULL_PANEL));
        assertEquals("voidcraft:viewport_panel", SpaceMaterialIds.of(SpaceMaterial.HULL_WINDOW));
        assertEquals("voidcraft:light_strip", SpaceMaterialIds.of(SpaceMaterial.HULL_LIGHT));
        assertEquals("voidcraft:catwalk", SpaceMaterialIds.of(SpaceMaterial.WALKWAY));
        assertEquals("voidcraft:grate", SpaceMaterialIds.of(SpaceMaterial.GRATING));
        assertEquals("voidcraft:slag", SpaceMaterialIds.of(SpaceMaterial.SLAG));
        assertEquals("minecraft:chest", SpaceMaterialIds.of(SpaceMaterial.LOOT_CHEST));
    }
}
