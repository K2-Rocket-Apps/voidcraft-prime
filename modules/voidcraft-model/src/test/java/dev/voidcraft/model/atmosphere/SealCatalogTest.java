package dev.voidcraft.model.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SealCatalogTest {

    private static final BlockCell CELL = new BlockCell(2, 3, 4);

    private static BlockSample sample(String path, boolean solid) {
        return new BlockSample(CELL, new BlockTypeId("minecraft", path), solid);
    }

    @Test
    @DisplayName("an empty cell classifies as air whatever the catalog holds")
    void airIsAlwaysAir() {
        SealCatalog catalog = SealCatalog.sealingByDefault();
        assertEquals(CellState.AIR, catalog.classify(BlockSample.empty(CELL)));
        assertThrows(
                IllegalArgumentException.class,
                () -> catalog.register(BlockTypeId.AIR, CellState.SOLID));
    }

    @Test
    @DisplayName("an unregistered block seals when the sample reports it solid")
    void unregisteredSolidSeals() {
        SealCatalog catalog = SealCatalog.sealingByDefault();
        assertEquals(CellState.SOLID, catalog.classify(sample("deepslate", true)));
        assertEquals(CellState.AIR, catalog.classify(sample("torch", false)));
        assertTrue(catalog.registrationOf(new BlockTypeId("minecraft", "deepslate")).isEmpty());
    }

    @Test
    @DisplayName("a registered block answers with its registered state, solid flag or not")
    void registrationWins() {
        SealCatalog catalog = SealCatalog.sealingByDefault();
        BlockTypeId vent = new BlockTypeId("voidcraft", "atmosphere_vent");
        catalog.register(vent, CellState.VENT);
        assertEquals(CellState.VENT, catalog.classify(new BlockSample(CELL, vent, true)));
        assertEquals(CellState.VENT, catalog.classify(new BlockSample(CELL, vent, false)));
        assertEquals(1, catalog.size());
        assertEquals(CellState.VENT, catalog.registrationOf(vent).orElseThrow());
    }

    @Test
    @DisplayName("a block may be registered permeable, but the catalog-wide default may not be")
    void permeabilityIsPerBlock() {
        SealCatalog catalog = SealCatalog.sealingByDefault();
        BlockTypeId torch = new BlockTypeId("minecraft", "torch");
        catalog.register(torch, CellState.AIR);
        assertEquals(CellState.AIR, catalog.classify(new BlockSample(CELL, torch, true)));
        assertThrows(IllegalArgumentException.class, () -> new SealCatalog(CellState.AIR));
    }

    @Test
    @DisplayName("the default state is configurable for a hull that grades everything bulkhead")
    void defaultIsConfigurable() {
        SealCatalog catalog = new SealCatalog(CellState.BULKHEAD);
        assertEquals(CellState.BULKHEAD, catalog.classify(sample("obsidian", true)));
    }
}
