package dev.voidcraft.domain.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.block.BlockTypeId;
import org.junit.jupiter.api.Test;

class ProductionMaterialCatalogTest {

    @Test
    void productionRowsChooseStableArmorAndOnlyDeclaredOrdnanceDetonates() {
        var catalog = ProductionMaterialCatalog.create();
        var stone = catalog.profileOf(new BlockTypeId("minecraft", "stone"));
        var obsidian = catalog.profileOf(new BlockTypeId("minecraft", "obsidian"));
        var tnt = catalog.profileOf(new BlockTypeId("minecraft", "tnt"));

        assertTrue(obsidian.destroyCost() > stone.destroyCost());
        assertFalse(stone.secondary().detonates());
        assertTrue(tnt.secondary().detonates());
        assertEquals(4, tnt.secondary().radiusCells());
        assertEquals("voidcraft:ship_system", catalog.profileOf(
                new BlockTypeId("voidcraft", "helm_console")).id().toString());
        assertEquals("voidcraft:ship_system", catalog.profileOf(
                new BlockTypeId("voidcraft", "engineering_console")).id().toString());
        // Issue #163's console is the same block with a different screen, so a shot that would
        // wreck a Helm console has to wreck this one too; falling through to the unknown default
        // would make it eight times more fragile than the identical block beside it.
        assertEquals("voidcraft:ship_system", catalog.profileOf(
                new BlockTypeId("voidcraft", "tactical_console")).id().toString());
        assertEquals("voidcraft:structural", catalog.profileOf(
                new BlockTypeId("thirdparty", "unknown_hull")).id().toString());
    }
}
