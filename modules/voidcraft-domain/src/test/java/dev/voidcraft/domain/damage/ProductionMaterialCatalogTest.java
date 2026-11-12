package dev.voidcraft.domain.damage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.viewscreen.HullCameraTypes;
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
        // A camera's component health is 100 and the degraded boundary is 50%. Its material
        // must therefore survive a 51-point component strike: otherwise every real hit that can
        // produce DEGRADED destroys the physical block first and discovery changes the signal to
        // NO_SIGNAL instead. This is intentionally a dedicated row rather than the eight-point
        // generic system material.
        var camera = catalog.profileOf(HullCameraTypes.HULL_CAMERA_BLOCK);
        assertEquals("voidcraft:viewscreen_camera", camera.id().toString());
        assertEquals(100, camera.integrity());
        assertEquals(1, camera.toughness());
        assertEquals(0, camera.armorClass());
        assertEquals("voidcraft:structural", catalog.profileOf(
                new BlockTypeId("thirdparty", "unknown_hull")).id().toString());
    }

    @Test
    void ordinaryTerrainFallsToTheHandheldSettingsTheOwnerExpects() {
        var catalog = ProductionMaterialCatalog.create();
        // ADR-0149 Amendment 3: the pistol's low (3 EU), standard (6) and maximum (12) settings against terrain.
        int low = 3;
        int standard = 6;
        int maximum = 12;
        for (String soil : new String[] {"dirt", "grass_block", "sand", "gravel", "oak_leaves", "snow_block"}) {
            assertTrue(breaks(catalog, soil, low), soil + " falls to any shot");
        }
        for (String block : new String[] {"oak_log", "spruce_log", "netherrack", "oak_planks"}) {
            assertTrue(breaks(catalog, block, standard), block + " falls to a pistol's standard setting");
            assertFalse(block.equals("oak_log") && breaks(catalog, block, low), "a log stands a low shot");
        }
        for (String block : new String[] {"stone", "white_concrete", "red_terracotta", "sandstone"}) {
            assertTrue(breaks(catalog, block, maximum), block + " falls to a pistol's maximum");
            assertFalse(breaks(catalog, block, standard), block + " stands a pistol's standard");
        }
        assertFalse(breaks(catalog, "obsidian", 22), "obsidian stands even the rifle's maximum");
    }

    private static boolean breaks(dev.voidcraft.model.damage.MaterialCatalog catalog, String path, int energy) {
        return dev.voidcraft.model.damage.PenetrationMath.strike(energy,
                catalog.profileOf(new BlockTypeId("minecraft", path))).destroyed();
    }
}
