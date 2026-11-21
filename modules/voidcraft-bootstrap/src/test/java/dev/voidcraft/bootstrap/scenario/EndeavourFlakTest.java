package dev.voidcraft.bootstrap.scenario;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.GradedBlocks;
import dev.voidcraft.domain.power.PowerTypes;
import dev.voidcraft.domain.weapon.WeaponTypes;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.weapon.FlakTuning;
import dev.voidcraft.model.weapon.WeaponKind;
import dev.voidcraft.model.weapon.WeaponTuning;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * Issue #716: the Endeavour carries one LIGHT flak cannon on her dorsal spine, facing up, fed off the
 * dorsal trunk, with nothing of her own inside its arc; Endeavour 2 carries the CAPITAL cannon in the
 * same cell through her capital refit.
 */
class EndeavourFlakTest {

    @Test
    void endeavourCarriesOneLightFlakCannonFacingUp() {
        Blueprint ship = EndeavourHull.blueprint();
        Blueprint.Placement placed = ship.blocks().get(EndeavourHull.FLAK);
        assertEquals(GradedBlocks.variant(WeaponTypes.FLAK_CANNON_BLOCK, ComponentGrade.LIGHT), placed.type());
        assertEquals(Optional.of(BlockFacing.UP), placed.facing());
        assertEquals(1, count(ship, null));
    }

    @Test
    void endeavourTwoCarriesTheCapitalCannonInTheSameCell() {
        Blueprint two = EndeavourTwoHull.blueprint();
        assertEquals(GradedBlocks.variant(WeaponTypes.FLAK_CANNON_BLOCK, ComponentGrade.CAPITAL),
                two.blocks().get(EndeavourHull.FLAK).type());
        assertEquals(Optional.of(BlockFacing.UP), two.blocks().get(EndeavourHull.FLAK).facing());
        assertEquals(1, count(two, ComponentGrade.CAPITAL));
        assertEquals(0, count(two, ComponentGrade.LIGHT) + count(two, ComponentGrade.STANDARD));
    }

    @Test
    void itsFeedIsAnUnbrokenConduitRunFromTheDorsalTrunk() {
        Map<BlockCell, Blueprint.Placement> blocks = EndeavourHull.blueprint().blocks();
        BlockCell under = new BlockCell(EndeavourHull.FLAK.x(), EndeavourHull.FLAK.y() - 1, EndeavourHull.FLAK.z());
        assertEquals(PowerTypes.CONDUIT_BLOCK, blocks.get(under).type(), "the turret stands on its feed");
        for (BlockCell feed : EndeavourHull.FLAK_FEED) {
            assertEquals(PowerTypes.CONDUIT_BLOCK, blocks.get(feed).type(), "feed at " + feed);
        }
        assertEquals(PowerTypes.CONDUIT_BLOCK, blocks.get(new BlockCell(0, 6, 2)).type(),
                "the run joins the dorsal trunk");
        for (int z = -2; z <= 2; z++) {
            assertEquals(PowerTypes.CONDUIT_BLOCK, blocks.get(new BlockCell(0, 6, z)).type(), "gap at z=" + z);
        }
    }

    @Test
    void nothingOfHersStandsInsideEitherClassArc() {
        for (ComponentGrade grade : new ComponentGrade[] {ComponentGrade.LIGHT, ComponentGrade.CAPITAL}) {
            Blueprint ship = grade == ComponentGrade.LIGHT ? EndeavourHull.blueprint() : EndeavourTwoHull.blueprint();
            double arc = WeaponTuning.forKind(WeaponKind.FLAK, grade).arcToleranceMilliDegrees() / 1000.0;
            double limit = arc + (grade == ComponentGrade.CAPITAL ? FlakTuning.BARRAGE_SPREAD_DEGREES : 0.0);
            BlockCell at = EndeavourHull.FLAK;
            double cx = at.x() + 0.5;
            double cy = at.y() + 0.5;
            double cz = at.z() + 0.5;
            for (BlockCell cell : ship.blocks().keySet()) {
                if (cell.equals(at)) {
                    continue;
                }
                double dx = cell.x() + 0.5 - cx;
                double dy = cell.y() + 0.5 - cy;
                double dz = cell.z() + 0.5 - cz;
                double length = Math.sqrt(dx * dx + dy * dy + dz * dz);
                // The block's nearest edge to the line of fire: its centre's angle off vertical less the
                // angle its half-diagonal subtends.
                double offVertical = Math.toDegrees(Math.acos(dy / length))
                        - Math.toDegrees(Math.asin(Math.min(1.0, Math.sqrt(3) / 2 / length)));
                assertTrue(offVertical > limit, grade + " arc (" + limit + " deg) holds her own " + cell + " at "
                        + offVertical + " deg");
            }
        }
    }

    @Test
    void sheKeepsTheRestOfHerArmament() {
        Map<BlockCell, Blueprint.Placement> blocks = EndeavourHull.blueprint().blocks();
        assertTrue(blocks.containsKey(EndeavourHull.NULLSTAR));
        assertTrue(blocks.containsKey(EndeavourHull.BEAM));
        assertTrue(blocks.containsKey(EndeavourHull.POINT_DEFENSE));
        assertTrue(blocks.containsKey(EndeavourHull.LAUNCHER));
    }

    private static long count(Blueprint ship, ComponentGrade grade) {
        return ship.blocks().values().stream()
                .filter(p -> grade == null
                        ? GradedBlocks.isVariantOf(p.type(), WeaponTypes.FLAK_CANNON_BLOCK, WeaponTypes.FLAK_GRADES)
                        : p.type().equals(GradedBlocks.variant(WeaponTypes.FLAK_CANNON_BLOCK, grade)))
                .count();
    }
}
