package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** ADR-0151: the Endeavour carries one light Nullstar on her starboard nose cheek, firing forward. */
class EndeavourNullstarTest {

    @Test
    void endeavourCarriesOneLightNullstarFacingForward() {
        Blueprint ship = EndeavourHull.blueprint();
        Blueprint.Placement placed = ship.blocks().get(EndeavourHull.NULLSTAR);
        assertEquals(GradedBlocks.variant(WeaponTypes.NULLSTAR_LAUNCHER_BLOCK, ComponentGrade.LIGHT), placed.type());
        assertEquals(Optional.of(BlockFacing.SOUTH), placed.facing());
        assertEquals(1, ship.blocks().values().stream()
                .filter(p -> GradedBlocks.isVariantOf(p.type(), WeaponTypes.NULLSTAR_LAUNCHER_BLOCK,
                        WeaponTypes.NULLSTAR_GRADES))
                .count());
    }

    @Test
    void nothingOfHersStandsAheadOfTheMuzzle() {
        Blueprint ship = EndeavourHull.blueprint();
        BlockCell at = EndeavourHull.NULLSTAR;
        for (int z = at.z() + 1; z <= at.z() + 32; z++) {
            assertFalse(ship.blocks().containsKey(new BlockCell(at.x(), at.y(), z)), "own hull at z=" + z);
        }
    }

    @Test
    void theTorpedoTubeIsStillAboard() {
        assertTrue(EndeavourHull.blueprint().blocks().containsKey(EndeavourHull.LAUNCHER));
    }
}
