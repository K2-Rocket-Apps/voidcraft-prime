package dev.voidcraft.engine.solver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.body.CellDepth;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.lab.LabGround;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.rule.BreakRule;
import dev.voidcraft.engine.rule.BreakRules;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** What one cell of the ground holds. Soil: 300 kN and 300 kJ, 32 kN by shear on each side. Rock: 8 MN and 8 MJ. */
class GroundCellsTest {

    private static final long SHE = 1;
    private static final MaterialTable TABLE = LabTables.named(LabTables.TODAY);
    private static final GroundSource SOIL = LabGround.soil(TABLE);

    @Test
    void roundingBackToTheSameWearCannotTakeTheFirstWritersCredit() {
        var cell = new BlockCell(0, -1, 0);
        var prior = new GroundCells.Damage(false, 0.125, CellDepth.NONE, 2L, 0);
        var soil = new GroundCells(SOIL, new Materials(TABLE), Map.of(cell, prior), Set.of(SHE));
        assertTrue(soil.there(cell));
        soil.damage(0, -1, 0, 0.125 + 1e-10, 0, SHE);
        assertTrue(soil.changed().isEmpty());
    }

    @Test
    void twoShipsPackingOneCellKeepTheirOwnColumnsButNobodyElseGetsSupport() {
        var cell = new BlockCell(0, -1, 0);
        var hit = new GroundCells.Damage(false, 0.25, CellDepth.NONE, SHE, 2);
        var other = new GroundCells(SOIL, new Materials(TABLE), Map.of(), Set.of(2L), Map.of(cell, hit));
        assertTrue(other.there(cell));
        other.damage(0, -1, 0, 0.75, 0, 2L);
        other.remove(0, -1, 0, 2L);
        assertEquals(2L, other.changed().get(cell).by());
        assertEquals(3, new GroundCells(SOIL, new Materials(TABLE), other.changed(), Set.of(SHE)).packed(0, -2, 0));
        assertEquals(1, new GroundCells(SOIL, new Materials(TABLE), other.changed(), Set.of(2L)).packed(0, -2, 0));
        assertEquals(0, new GroundCells(SOIL, new Materials(TABLE), other.changed(), Set.of(3L)).packed(0, -2, 0));
    }

    /** Soil with a shaft dug down to a height by one body. */
    private static Map<BlockCell, GroundCells.Damage> shaft(int bottom, long by) {
        Map<BlockCell, GroundCells.Damage> kept = new HashMap<>();
        for (int y = -1; y >= bottom; y--) {
            kept.put(new BlockCell(0, y, 0), new GroundCells.Damage(true, 1.0, CellDepth.NONE, by, -1 - y));
        }
        return kept;
    }

    private static Strength strength(GroundSource source, Map<BlockCell, GroundCells.Damage> kept, int y,
            boolean down) {
        GroundCells cells = new GroundCells(source, new Materials(TABLE), kept, Set.of(SHE));
        return cells.strength(0, y, 0, source.material(0, y, 0), down, down ? cells.packed(0, y, 0) : 0);
    }

    private static Patches press(int y, double dy, Map<BlockCell, GroundCells.Damage> kept) {
        Materials materials = new Materials(TABLE);
        GroundCells ground = new GroundCells(SOIL, materials, kept, Set.of(SHE));
        var cells = LabHull.box("plate", LabTables.block("voidcraft:hull_plating"), 1, 1, 1).with(TABLE);
        var state = BodyMotion.still(new WorldPoint(0.9, y + dy, 0), Rotation.IDENTITY);
        Mover plate = new Mover(new EngineBody(BodyStart.hull(new BodyId(SHE), cells, state), TABLE),
                0, Outside.NONE, false);
        Mover soil = new Mover(ground, 1);
        plate.index = 0;
        soil.index = 1;
        plate.before[0] = -1;
        plate.before[1] = -1;
        var rules = new BreakRules(new TreeMap<>(), new TreeMap<>(), Map.of(
                new BlockCell(-1, y, 0), BreakRule.HOLDS, new BlockCell(0, y - 1, 0), BreakRule.HOLDS));
        var patches = new Patches(new Giving(materials, rules), new PushSolve(new Mover[] {plate, soil}));
        Touching pair = new Touching(plate, soil, null);
        pair.look(new Marks(), 0);
        patches.add(pair, RegionConfig.STEP);
        return patches;
    }

    @Test
    void aDiagonalCornerOutsideTheDownwardConeDoesNotPackSoil() {
        assertFalse(Giving.down(0.9, 1.0, 0.9));
        assertTrue(Giving.down(0.6, 1.0, 0.6));
    }

    @Test
    void aPackedShaftTakesTheVerticalFaceEvenWhenItsCentreIsOffToTheSide() {
        var patches = press(-21, 0.8, shaft(-20, SHE));
        // The pressure is vertical. The packed 6.3 MN column can crush the 4 MN plate.
        var top = patches.list.stream().filter(p -> p.holder.ground != null && p.holderX == 0
                && p.holderY == -21 && p.holderZ == 0 && p.closing > 0).findFirst().orElseThrow();
        assertEquals(4e6, top.giver.strength.push());
        assertEquals(0.1, top.face, 1e-8);
    }

    @Test
    void aPlateOverFourPackedColumnsGivesToTheSameSupportWhenMakingRoom() {
        // 45 cm of vertical overlap, 50 cm on each horizontal axis.
        checkBed(BodyMotion.still(new WorldPoint(0.5, -21 + 0.55, 0.5), Rotation.IDENTITY));
    }

    @Test
    void clearingTheLargestOverlapAlsoClearsTheShallowCornersOfTheSameBed() {
        for (double offset : List.of(0.25, 0.75)) {
            for (double degrees : List.of(-5.0, 0.0, 5.0)) {
                var turn = Rotation.ofAxisAngle(0, 0, 1, Math.toRadians(degrees));
                var bottom = new WorldPoint(offset + 0.5, -21 + 0.60, 1);
                // The plate bridges the seam. After its bottom gives one quarter of a block,
                // even its lowest corner is less than 20 cm into any undamaged column.
                checkBed(BodyMotion.still(bottom.plus(turn.rotate(new ModelVector(-0.5, 0, -0.5))), turn));
            }
        }
    }

    private static void checkBed(BodyMotion state) {
        var kept = new HashMap<BlockCell, GroundCells.Damage>();
        for (int x = 0; x <= 1; x++) {
            for (int z = 0; z <= 1; z++) {
                for (int y = -1; y >= -20; y--) {
                    var gone = new GroundCells.Damage(true, 1, CellDepth.NONE, SHE, -1 - y);
                    kept.put(new BlockCell(x, y, z), gone);
                }
            }
        }
        var materials = new Materials(TABLE);
        var ground = new GroundCells(SOIL, materials, kept, Set.of(SHE));
        var cells = LabHull.box("plate", LabTables.block("voidcraft:hull_plating"), 1, 1, 1).with(TABLE);
        var body = new EngineBody(BodyStart.hull(new BodyId(SHE), cells, state), TABLE);
        var plate = new Mover(body.fork(), 0, Outside.NONE, false);
        plate.was = body;
        var rules = BreakRules.ALL_BREAK;
        var input = new RegionSolver.Input(1, List.of(body), Map.of(), Set.of(), Map.of(), Map.of(), Set.of(),
                Set.of(), SHE, rules, false, List.of(), List.of());
        var group = new GroupStep(input, 1, false, RegionConfig.STANDARD, new Giving(materials, rules),
                new ContactBook(), new Marks(), List.of(plate), ground);
        // Replay a previous step's driven overlap. An arbitrary initial intersection is marked
        // as a world edit instead and left untouched until the blocks part.
        var soil = group.pairs.get(0).other;
        for (int x = 0; x <= 1; x++) {
            for (int z = 0; z <= 1; z++) {
                group.marks.motionDid(plate, 0, 0, 0, soil, x, -21, z);
            }
        }
        assertTrue(group.run());
        // Each packed column can push at 6.3 MN/m². The 4 MN/m² plate should give.
        assertEquals(CellDepth.of(BlockFacing.DOWN, 1), plate.cells.depthAt(0, 0, 0));
        assertTrue(ground.changed().isEmpty());
    }

    @Test
    void startingTheNextQuarterCannotRestoreTheSideOfACrushedLayer() {
        // The bottom of the plate is 10 cm above the bottom of the soil block.
        assertEquals(0.90, exposedSide(0.1, 0.2499, 1), 1e-9);
        assertEquals(0.65, exposedSide(0.1, 0.25, 1), 1e-9);
        assertEquals(0.65, exposedSide(0.1, 0.2501, 2), 1e-9);
        assertEquals(0.40, exposedSide(0.1, 0.5001, 3), 1e-9);
        assertEquals(0.15, exposedSide(0.1, 0.75, 3), 1e-9);
        // A dent limits how far the top can move, even if the side itself is badly worn.
        assertEquals(0.65, exposedSide(0.1, 0.75, 1), 1e-9);
    }

    @Test
    void aPlateAboveTheRemainingSoilCannotPressItsSide() {
        assertEquals(0, exposedSide(0.6, 0.5, 2), 1e-9);
        assertEquals(0, exposedSide(0.6, 0.5001, 3), 1e-9);
    }

    private static double exposedSide(double height, double wear, int quarters) {
        var depth = CellDepth.of(BlockFacing.UP, quarters);
        var cell = new GroundCells.Damage(false, wear, depth, SHE, 0);
        var patches = press(-1, height, Map.of(new BlockCell(0, -1, 0), cell));
        return patches.list.stream().filter(p -> p.owner.ground != null && !p.giver.down && p.closing > 0
                && p.giver.x == 0 && p.giver.y == -1 && p.giver.z == 0).mapToDouble(p -> p.face).sum();
    }

    @Test
    void twoDirectionsCannotSpendTheLastWorkOfOneSoilBlockTwice() {
        var worn = new GroundCells.Damage(false, 0.9999, CellDepth.NONE, SHE, 0);
        Patches patches = press(-1, 0.9, Map.of(new BlockCell(0, -1, 0), worn));
        patches.limit();
        var contacts = patches.order.stream().filter(g -> g.owner.ground != null && g.x == 0
                && g.y == -1 && g.z == 0 && g.planned > 0).toList();
        assertEquals(2, contacts.size());
        double planned = contacts.stream().mapToDouble(g -> g.planned * g.share / g.strength.crush()).sum();
        assertEquals(1 - contacts.get(0).wear, planned, 1e-10);
    }

    @Test
    void aPackedTopAndAPlainSideShareWearEvenWhenTheWorkPerCellDiffers() {
        var kept = shaft(-3, SHE);
        kept.put(new BlockCell(0, -4, 0), new GroundCells.Damage(false, 0.9999, CellDepth.NONE, SHE, 3));
        var patches = press(-4, 0.9, kept);
        patches.limit();
        var loaded = patches.order.stream().filter(g -> g.owner.ground != null && g.x == 0
                && g.y == -4 && g.z == 0 && g.planned > 0).toList();
        assertEquals(2, loaded.size());
        assertEquals(1.5e6, loaded.stream().mapToDouble(g -> g.strength.crush()).sum());
        double spent = loaded.stream().mapToDouble(g -> g.planned * g.share / g.strength.crush()).sum();
        assertEquals(1 - loaded.get(0).wear, spent, 1e-10);
    }

    @Test
    void aReplayedSoilCellHasTheSameWearAsTheSectionItCameFrom() {
        BlockCell soil = new BlockCell(0, -1, 0);
        GroundCells first = new GroundCells(SOIL, new Materials(TABLE), Map.of(), Set.of(SHE));
        first.there(soil);
        first.damage(0, -1, 0, 0.123456789, 0, SHE);
        GroundCells next = new GroundCells(SOIL, new Materials(TABLE), first.changed(), Set.of(SHE));
        next.there(soil);
        assertEquals(first.wearAt(0, -1, 0), next.before(soil).wear());
        assertEquals(next.before(soil).wear(), next.wearAt(0, -1, 0));
    }

    @Test
    void eachPackedBlockAddsItsRowOnceMore() {
        assertEquals(300e3, strength(SOIL, Map.of(), -1, true).push());
        assertEquals(300e3 * 4, strength(SOIL, shaft(-3, SHE), -4, true).push());
        assertEquals(300e3 * 4, strength(SOIL, shaft(-3, SHE), -4, true).crush());
        assertEquals(120e3 * 4, strength(SOIL, shaft(-3, SHE), -4, true).tear());
    }

    @Test
    void itNeverHoldsMoreThanRock() {
        Strength rock = strength(LabGround.rock(TABLE), Map.of(), -1, true);
        assertEquals(8e6, rock.push());
        assertEquals(rock, strength(SOIL, shaft(-40, SHE), -41, true));
        assertEquals(rock, strength(LabGround.rock(TABLE), shaft(-3, SHE), -4, true), "rock does not get harder");
    }

    /** What lies in the ground has to be torn out to give way sideways, and packed soil holds more there as well. */
    @Test
    void whatLiesInTheGroundIsTornOutSideways() {
        assertEquals(120e3, strength(SOIL, Map.of(), -1, true).shear());
        assertEquals(120e3 * 4, strength(SOIL, shaft(-3, SHE), -4, true).shear());
        assertEquals(3.2e6, strength(LabGround.rock(TABLE), Map.of(), -1, false).shear());
    }

    @Test
    void whatIsPushedFromTheSideOrWasPackedBySomebodyElseHoldsItsRow() {
        assertEquals(300e3, strength(SOIL, shaft(-3, SHE), -4, false).push());
        assertEquals(300e3, strength(SOIL, shaft(-3, 7), -4, true).push());
    }

    @Test
    void aCellThatHangsOrStandsBareHoldsWhatItsSidesCarry() {
        double side = strength(SOIL, Map.of(), -1, false).shear();
        assertEquals(32_020, side);
        assertEquals(4 * side, strength(LabGround.cave(TABLE, 1), Map.of(), -1, true).push());
        Map<BlockCell, GroundCells.Damage> beside = new HashMap<>();
        beside.put(new BlockCell(1, -1, 0), new GroundCells.Damage(true, 1.0, CellDepth.NONE, 7, 0));
        assertEquals(3 * side, strength(SOIL, beside, -1, true).push());
        beside.put(new BlockCell(1, -1, 0), new GroundCells.Damage(true, 1.0, CellDepth.NONE, SHE, 0));
        assertEquals(300e3, strength(SOIL, beside, -1, true).push(), "what she broke herself fills the hole beside it");
        for (BlockCell cell : new BlockCell[] {new BlockCell(1, -1, 0), new BlockCell(-1, -1, 0),
                new BlockCell(0, -1, 1), new BlockCell(0, -1, -1)}) {
            beside.put(cell, new GroundCells.Damage(true, 1.0, CellDepth.NONE, 7, 0));
        }
        assertEquals(side, strength(SOIL, beside, -1, true).push(), "a lone block on the ground");
    }
}
