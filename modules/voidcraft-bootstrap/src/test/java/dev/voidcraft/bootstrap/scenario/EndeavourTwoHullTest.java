package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.launcher.LauncherTypes;
import dev.voidcraft.domain.pointdefense.PointDefenseTypes;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.propulsion.ThrusterTypes;
import dev.voidcraft.domain.shield.ShieldEmitterTypes;
import dev.voidcraft.domain.tractor.TractorTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.component.ComponentGrade;
import java.util.Map;
import org.junit.jupiter.api.Test;

class EndeavourTwoHullTest {

    @Test
    void sameHullBlockForBlockWithEverythingCapitalWhereACapitalTwinExists() {
        Blueprint original = EndeavourHull.blueprint();
        Blueprint two = EndeavourTwoHull.blueprint();
        assertEquals(original.size(), two.size());
        assertEquals(original.blocks().keySet(), two.blocks().keySet());

        var capitalPhaser = GradedBlocks.variant(WeaponTypes.PHASER_ARRAY_BLOCK, ComponentGrade.CAPITAL);
        assertEquals(capitalPhaser, two.blocks().get(EndeavourHull.PORT_PHASER).type());
        assertEquals(capitalPhaser, two.blocks().get(EndeavourHull.STARBOARD_PHASER).type());
        assertEquals(TractorTypes.EMITTER_CAPITAL_BLOCK, two.blocks().get(EndeavourHull.LIGHT_TRACTOR).type());
        assertEquals(GradedBlocks.variant(WeaponTypes.BEAM_MOUNT_BLOCK, ComponentGrade.CAPITAL),
                two.blocks().get(EndeavourHull.BEAM).type());
        assertEquals(GradedBlocks.variant(LauncherTypes.LAUNCHER_MOUNT_BLOCK, ComponentGrade.CAPITAL),
                two.blocks().get(EndeavourHull.LAUNCHER).type());
        assertEquals(GradedBlocks.variant(PointDefenseTypes.MOUNT_BLOCK, ComponentGrade.CAPITAL),
                two.blocks().get(EndeavourHull.POINT_DEFENSE).type());
        assertEquals(GradedBlocks.variant(ThrusterTypes.MAIN_ENGINE_BLOCK, ComponentGrade.CAPITAL),
                two.blocks().get(EndeavourHull.MAIN_ENGINES.get(0)).type());
        assertEquals(GradedBlocks.variant(ShieldEmitterTypes.EMITTER_BLOCK, ComponentGrade.CAPITAL),
                two.blocks().get(EndeavourHull.FORWARD_EMITTER).type());

        for (Map.Entry<dev.voidcraft.model.space.BlockCell, Blueprint.Placement> block : original.blocks().entrySet()) {
            Blueprint.Placement after = two.blocks().get(block.getKey());
            assertEquals(block.getValue().facing(), after.facing());
            // No light or standard block with a capital twin is left on her.
            assertFalse(EndeavourTwoHull.CAPITAL.containsKey(after.type()),
                    "non-capital " + after.type() + " left at " + block.getKey());
            // Every block either became its capital twin or had none and stayed; her deck trunk alone became the
            // supercapital trunk, which has no capital class (ADR-0174 D7).
            BlockTypeId expected = EndeavourTwoHull.DECK_TRUNK.contains(block.getKey())
                    ? EndeavourTwoHull.TRUNK
                    : EndeavourTwoHull.CAPITAL.getOrDefault(block.getValue().type(), block.getValue().type());
            assertEquals(expected, after.type(), "at " + block.getKey());
        }
    }

    /**
     * ADR-0185's follow-up: her 16,384 W capital plant stood on plain conduit rated 7,520 W, so a burst of every gun
     * while her coils charged overloaded it and tripped her breaker. The run of the deck trunk every branch hangs off,
     * and only that, is the supercapital trunk; no cell, facing or room moves.
     */
    @Test
    void herDeckTrunkIsTheSupercapitalTrunk() {
        Blueprint original = EndeavourHull.blueprint();
        Blueprint two = EndeavourTwoHull.blueprint();
        assertEquals(GradedBlocks.variant(PowerTypes.CONDUIT_BLOCK, ComponentGrade.SUPERCAPITAL),
                EndeavourTwoHull.TRUNK);
        assertEquals(EndeavourHull.FRONT - EndeavourHull.STERN + 1, EndeavourTwoHull.DECK_TRUNK.size());
        for (var cell : EndeavourTwoHull.DECK_TRUNK) {
            assertEquals(0, cell.x());
            assertEquals(1, cell.y());
            assertEquals(PowerTypes.CONDUIT_BLOCK, original.blocks().get(cell).type(), "a conduit at " + cell);
            assertEquals(EndeavourTwoHull.TRUNK, two.blocks().get(cell).type(), "the trunk at " + cell);
        }
        long trunk = two.blocks().values().stream().filter(p -> p.type().equals(EndeavourTwoHull.TRUNK)).count();
        assertEquals(EndeavourTwoHull.DECK_TRUNK.size(), trunk, "no other conduit is graded");
    }

    @Test
    void originalEndeavourIsUntouched() {
        assertEquals(
                EndeavourHull.PHASER_ARRAY_LIGHT,
                EndeavourHull.blueprint().blocks().get(EndeavourHull.PORT_PHASER).type());
        assertEquals(TractorTypes.EMITTER_LIGHT_BLOCK,
                EndeavourHull.blueprint().blocks().get(EndeavourHull.LIGHT_TRACTOR).type());
    }

    @Test
    void offeredInTheSandboxPickerAndSpawnable() {
        assertTrue(new SandboxScenario().ships().contains(CommandShips.ENDEAVOUR_2));
        assertTrue(new SandboxScenario().ships().contains(CommandShips.ENDEAVOUR));
        assertFalse(CommandShips.ENDEAVOUR_2.id().equals(CommandShips.ENDEAVOUR.id()));
        assertEquals("endeavour2", ShipSpawnService.Kind.ENDEAVOUR_2.id);
    }

    @Test
    void endeavourTwoCarriesOneCapitalNullstar() {
        var capital = GradedBlocks.variant(WeaponTypes.NULLSTAR_LAUNCHER_BLOCK, ComponentGrade.CAPITAL);
        assertEquals(capital, EndeavourTwoHull.blueprint().blocks().get(EndeavourHull.NULLSTAR).type());
        assertEquals(1, EndeavourTwoHull.blueprint().blocks().values().stream()
                .filter(p -> GradedBlocks.isVariantOf(p.type(), WeaponTypes.NULLSTAR_LAUNCHER_BLOCK,
                        WeaponTypes.NULLSTAR_GRADES))
                .count());
    }
}
