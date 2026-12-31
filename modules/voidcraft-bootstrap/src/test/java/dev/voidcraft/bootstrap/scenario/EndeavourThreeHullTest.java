package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.transporter.TransporterTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.BlockCell;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EndeavourThreeHullTest {

    @Test
    void identicalHullAndFacingsWithStandardEquipmentAndCapitalCores() {
        Blueprint original = EndeavourHull.blueprint();
        Blueprint three = EndeavourThreeHull.blueprint();
        assertEquals(original.size(), three.size());
        assertEquals(original.blocks().keySet(), three.blocks().keySet());

        for (Map.Entry<BlockCell, Blueprint.Placement> block : original.blocks().entrySet()) {
            Blueprint.Placement after = three.blocks().get(block.getKey());
            assertEquals(block.getValue().facing(), after.facing(), "facing at " + block.getKey());
            if (EndeavourHull.WARP_CORE.contains(block.getKey())) {
                assertEquals(EndeavourHull.CAPITAL_CORE, after.type());
                continue;
            }
            assertEquals(EndeavourThreeHull.standard(block.getValue().type()), after.type(),
                    "standard refit at " + block.getKey());
            assertFalse(EndeavourThreeHull.STANDARD.containsKey(after.type()),
                    "graded block not refitted at " + block.getKey() + ": " + after.type());
        }
    }

    @Test
    void weaponsPropulsionShieldsAndTransporterAreStandard() {
        Blueprint three = EndeavourThreeHull.blueprint();
        assertEquals(WeaponTypes.PHASER_ARRAY_BLOCK, three.blocks().get(EndeavourHull.PORT_PHASER).type());
        assertEquals(WeaponTypes.PHASER_ARRAY_BLOCK, three.blocks().get(EndeavourHull.STARBOARD_PHASER).type());
        assertEquals(WeaponTypes.BEAM_MOUNT_BLOCK, three.blocks().get(EndeavourHull.BEAM).type());
        assertEquals(WeaponTypes.NULLSTAR_LAUNCHER_BLOCK, three.blocks().get(EndeavourHull.NULLSTAR).type());
        assertEquals(LauncherTypes.LAUNCHER_MOUNT_BLOCK, three.blocks().get(EndeavourHull.LAUNCHER).type());
        assertEquals(LauncherTypes.MAGAZINE_BLOCK, three.blocks().get(EndeavourHull.MAGAZINES.get(0)).type());
        assertEquals(PointDefenseTypes.MOUNT_BLOCK, three.blocks().get(EndeavourHull.POINT_DEFENSE).type());
        assertEquals(TractorTypes.EMITTER_BLOCK, three.blocks().get(EndeavourHull.LIGHT_TRACTOR).type());
        assertEquals(ThrusterTypes.MAIN_ENGINE_BLOCK, three.blocks().get(EndeavourHull.MAIN_ENGINES.get(0)).type());
        assertEquals(ThrusterTypes.LIFT_ENGINE_BLOCK, three.blocks().get(EndeavourHull.LIFT_ENGINES.get(0)).type());
        assertEquals(ShieldEmitterTypes.EMITTER_BLOCK, three.blocks().get(EndeavourHull.FORWARD_EMITTER).type());
        assertEquals(EndeavourHull.CAPITAL_CORE, three.blocks().get(EndeavourHull.WARP_CORE.get(0)).type());
        assertEquals(TransporterTypes.CORE_BLOCK, three.blocks().get(EndeavourHull.TRANSPORTER_CORE).type());
        assertEquals(TransporterTypes.BUFFER_BLOCK, three.blocks().get(EndeavourHull.PATTERN_BUFFER).type());
        assertEquals(EndeavourHull.HULL_PLATE,
                EndeavourThreeHull.standard(EndeavourTwoHull.CAPITAL_HULL_PLATE));
        assertEquals(1, three.blocks().values().stream()
                .filter(p -> GradedBlocks.isVariantOf(p.type(), WeaponTypes.NULLSTAR_LAUNCHER_BLOCK,
                        WeaponTypes.NULLSTAR_GRADES)).count());
    }

    @Test
    void originalAndCapitalEndeavoursRemainUnmodified() {
        assertEquals(EndeavourHull.PHASER_ARRAY_LIGHT,
                EndeavourHull.blueprint().blocks().get(EndeavourHull.PORT_PHASER).type());
        assertEquals(TransporterTypes.CORE_LIGHT_BLOCK,
                EndeavourHull.blueprint().blocks().get(EndeavourHull.TRANSPORTER_CORE).type());
        assertEquals(GradedBlocks.variant(WeaponTypes.PHASER_ARRAY_BLOCK, ComponentGrade.CAPITAL),
                EndeavourTwoHull.blueprint().blocks().get(EndeavourHull.PORT_PHASER).type());
    }

    @Test
    void offeredInSandboxAndSpawningUnderItsOwnId() {
        assertTrue(new SandboxScenario().ships().contains(CommandShips.ENDEAVOUR_3));
        assertTrue(new SandboxScenario().ships().contains(CommandShips.ENDEAVOUR_2));
        assertTrue(new SandboxScenario().ships().contains(CommandShips.ENDEAVOUR));
        assertEquals("endeavour3", ShipSpawnService.Kind.ENDEAVOUR_3.id);
        assertFalse(CommandShips.ENDEAVOUR_3.id().equals(CommandShips.ENDEAVOUR_2.id()));
    }
}
