package dev.voidcraft.domain.atmosphere;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.ewar.EwarDiscoveryRules;
import dev.voidcraft.domain.launcher.LauncherDiscoveryRules;
import dev.voidcraft.domain.pointdefense.PointDefenseDiscoveryRules;
import dev.voidcraft.domain.power.PowerDiscoveryRules;
import dev.voidcraft.domain.propulsion.ThrusterDiscoveryRules;
import dev.voidcraft.domain.shield.ShieldDiscoveryRules;
import dev.voidcraft.domain.viewscreen.HullCameraDiscoveryRules;
import dev.voidcraft.domain.weapon.WeaponDiscoveryRules;
import dev.voidcraft.model.atmosphere.CellState;
import dev.voidcraft.model.block.BlockSample;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import java.util.List;
import org.junit.jupiter.api.Test;

/** The Issue #134 blocks consume existing seal and discovery rules, without new simulation. */
class HullPaletteContractTest {

    private static final BlockCell CELL = new BlockCell(0, 0, 0);

    @Test
    void threePlacedSealingTypesHaveTheirDeclaredStatesAndAirIsNeverSealed() {
        var seals = ProductionSealCatalog.create();
        assertEquals(CellState.BULKHEAD, seals.classify(sample(AtmosphereTypes.BULKHEAD_PLATING)));
        assertEquals(CellState.SOLID, seals.classify(sample(AtmosphereTypes.VIEWPORT_PANEL)));
        assertEquals(CellState.VENT, seals.classify(sample(AtmosphereTypes.ATMOSPHERE_VENT)));
        assertEquals(CellState.AIR, seals.classify(BlockSample.empty(CELL)));
        assertEquals(CellState.AIR, seals.classify(new BlockSample(
                CELL, new BlockTypeId("thirdparty", "non_solid_fitting"), false)));
        assertFalse(seals.classify(sample(AtmosphereTypes.VIEWPORT_PANEL)).bulkhead());
        assertFalse(seals.classify(sample(AtmosphereTypes.ATMOSPHERE_VENT)).bulkhead());
    }

    @Test
    void everyArmourAndDecorativeBlockHasNoComponentRule() {
        ComponentDiscoveryCatalog catalog = new ComponentDiscoveryCatalog();
        PowerDiscoveryRules.registerInto(catalog);
        AtmosphereDiscoveryRules.registerInto(catalog);
        EwarDiscoveryRules.registerInto(catalog);
        HullCameraDiscoveryRules.registerInto(catalog);
        ThrusterDiscoveryRules.registerInto(catalog);
        ShieldDiscoveryRules.registerInto(catalog);
        WeaponDiscoveryRules.registerInto(catalog);
        LauncherDiscoveryRules.registerInto(catalog);
        PointDefenseDiscoveryRules.registerInto(catalog);
        assertTrue(catalog.find(AtmosphereTypes.PRESSURE_DOOR).isPresent(),
                "the composed catalog must have real discovery rules");
        for (String path : List.of(
                "ablative_plate", "slag", "hull_plate", "belt_armor", "spall_liner",
                "structural_rib", "reactive_plate", "grate", "catwalk", "wall_panel",
                "light_strip", "hull_plating", "bulkhead_plating", "viewport_panel",
                "atmosphere_vent")) {
            assertTrue(catalog.find(new BlockTypeId("voidcraft", path)).isEmpty(), path);
        }
    }

    private static BlockSample sample(BlockTypeId type) {
        return new BlockSample(CELL, type, true);
    }
}
