package dev.voidcraft.engine.contact;

import static dev.voidcraft.engine.contact.Small.ARMOR;
import static dev.voidcraft.engine.contact.Small.ONE;
import static dev.voidcraft.engine.contact.Small.TWO;
import static dev.voidcraft.engine.contact.Small.lost;
import static dev.voidcraft.engine.contact.Small.region;
import static dev.voidcraft.engine.contact.Small.run;
import static dev.voidcraft.engine.contact.Small.worn;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.body.Activity;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.body.CellDepth;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.force.ForceFrame;
import dev.voidcraft.engine.force.Gravity;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.lab.LabFeet;
import dev.voidcraft.engine.lab.LabGround;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.rule.BreakRules;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

/** Landing feet: each gives half a block at 7 MN before it is crushed, and none of them throws a ship back up. */
class StrutTest {

    private static final BlockTypeId GEAR = LabTables.block("voidcraft:landing_gear");
    private static final int SECOND = 60;

    /** A box of armour from height 1 up, with feet under it at these places of x and z. */
    private static LabHull hull(int x, int y, int z, int[]... feet) {
        LabHull.Builder hull = LabHull.builder("box on feet");
        for (int[] foot : feet) {
            hull.put(foot[0], 0, foot[1], GEAR);
        }
        for (int cy = 1; cy <= y; cy++) {
            for (int cz = 0; cz < z; cz++) {
                for (int cx = 0; cx < x; cx++) {
                    hull.put(cx, cy, cz, ARMOR);
                }
            }
        }
        return hull.build();
    }

    @Test
    void aForkAndAPublishedSnapshotKeepTheirOwnPadPositions() {
        BlockCell here = new BlockCell(0, 0, 0);
        BlockCell there = new BlockCell(1, 0, 0);
        var legs = List.of(new Strut(here, BlockFacing.DOWN, 0.5, 7e6, 0.1),
                new Strut(there, BlockFacing.DOWN, 0.5, 7e6, 0.1));
        var ship = hull(2, 1, 1, new int[] {0, 0}, new int[] {1, 0});
        var parent = new EngineBody(new BodyStart(ONE, BodyKind.HULL, ship.with(Small.TABLE), down(0, 0),
                List.of(), legs), Small.TABLE);
        var child = parent.fork();
        parent.footIn(here, 0.2);
        child.footIn(there, 0.3);
        var shown = child.feet();
        child.footIn(here, 0.4);
        child.foot(there, null);
        assertEquals(0.2, parent.foot(0, 0, 0).in());
        assertEquals(0, parent.foot(1, 0, 0).in());
        assertEquals(0, shown.get(here).in());
        assertEquals(0.3, shown.get(there).in());
        assertEquals(0.4, child.foot(0, 0, 0).in());
        assertTrue(child.feet().get(there) == null);
    }

    /** Her feet touch the rock already, and she goes down at this speed. */
    private static EngineRegion landing(LabHull hull, double speed, int[]... feet) {
        EngineRegion region = region(LabGround.rock(Small.TABLE), Gravity.DOWN);
        List<Strut> struts = new ArrayList<>();
        for (int[] foot : feet) {
            struts.add(new Strut(new BlockCell(foot[0], 0, foot[1]), BlockFacing.DOWN, LabFeet.GIVE, LabFeet.PUSH,
                    0.1));
        }
        region.add(new BodyStart(ONE, BodyKind.HULL, hull.with(Small.TABLE), down(0, speed), List.of(), struts));
        return region;
    }

    private static BodyMotion down(double y, double speed) {
        return BodyMotion.still(new WorldPoint(0, y, 0), Rotation.IDENTITY).moving(new WorldVector(0, -speed, 0));
    }

    private static double spent(List<StepResult> results, EnergyLine line) {
        return results.stream().flatMap(result -> result.groups().stream())
                .mapToDouble(group -> group.ledger().spent(line)).sum();
    }

    /** How a cell of hers looks after the last step. */
    private static CellDepth depth(List<StepResult> results, BlockCell cell) {
        return results.stream().flatMap(result -> result.changes().stream())
                .filter(change -> change instanceof Change.CellDamaged worn && worn.cell().equals(cell))
                .map(change -> ((Change.CellDamaged) change).depth()).reduce(CellDepth.NONE, (one, next) -> next);
    }

    private static double up(StepResult result, BodyId body) {
        return result.view().body(body).motion().velocity().y();
    }

    /** Runs her down, and checks that nobody comes up with more than a twentieth of the speed she came with. */
    private static List<StepResult> lands(EngineRegion region, double speed, int seconds) {
        List<StepResult> results = run(region, StepInput.NONE, seconds * SECOND);
        for (StepResult result : results) {
            for (BodyId body : result.view().bodies().keySet()) {
                assertTrue(up(result, body) <= 0.05 * speed, () -> body + " goes up at " + up(result, body));
            }
        }
        return results;
    }

    private static double lowest(List<StepResult> results) {
        return lowest(results, ONE);
    }

    private static double lowest(List<StepResult> results, BodyId body) {
        return results.stream().mapToDouble(result -> result.view().body(body).motion().pivot().y()).min()
                .orElseThrow();
    }

    /** 301 t at 3 m/s on one foot: her motion, 1.354 MJ, over 7 MN less her weight of 3.01 MN is 0.34 of a block. */
    @Test
    void oneFootStopsHerWhereTheSumSays() {
        int[] foot = {2, 2};
        EngineRegion region = landing(hull(5, 12, 5, foot), 3.0, foot);
        List<StepResult> results = lands(region, 3.0, 1);
        assertEquals(-0.3395, lowest(results), 0.01);
        assertEquals(0, lost(results, ONE));
        assertEquals(0.0, worn(results, ONE));
        assertEquals(7.0e6 * 0.3395, spent(results, EnergyLine.FOOT_OR_PAD), 0.03 * 7.0e6 * 0.3395);
        assertEquals(0.0, spent(results, EnergyLine.CRUSHING));
        results.stream().flatMap(result -> result.groups().stream()).forEach(group ->
                assertEquals(0.0, group.ledger().energyResidual(), 1.0));
        List<ContactPatch> patches = results.get(0).groups().get(0).patches();
        assertEquals(PatchKind.GEAR, patches.get(0).kind());
    }

    /** 644 t at 5 m/s on four feet: 8.05 MJ over 28 MN less 6.44 MN is 0.373. Then she stands there. */
    @Test
    void fourFeetTakeHerDownAndHoldHer() {
        int[][] feet = {{0, 0}, {7, 0}, {0, 7}, {7, 7}};
        EngineRegion region = landing(hull(8, 10, 8, feet), 5.0, feet);
        List<StepResult> results = lands(region, 5.0, 5);
        assertEquals(-0.373, lowest(results), 0.01);
        assertEquals(lowest(results), region.view().body(ONE).motion().pivot().y(), 0.005, "where she stands");
        assertEquals(Activity.RESTING, region.view().body(ONE).activity());
        assertEquals(0, lost(results, ONE));
        assertEquals(CellDepth.of(BlockFacing.DOWN, 2), depth(results, new BlockCell(7, 0, 7)));
    }

    /** With feet on one side only she lands on them and goes over to the other side, and is not thrown up. */
    @Test
    void feetOnOneSideOnlyDoNotThrowHer() {
        int[][] feet = {{0, 1}, {0, 6}};
        EngineRegion region = landing(hull(8, 4, 8, feet), 3.0, feet);
        List<StepResult> results = lands(region, 3.0, 8);
        assertEquals(0, lost(results, ONE));
        assertEquals(Activity.RESTING, region.view().body(ONE).activity());
    }

    /** At 5 m/s the foot cannot take it all: it pays for its half block, is crushed after that, and is gone. */
    @Test
    void aFootThatIsUsedUpIsCrushed() {
        int[] foot = {2, 2};
        EngineRegion region = landing(hull(5, 12, 5, foot), 5.0, foot);
        List<StepResult> results = run(region, StepInput.NONE, SECOND);
        assertEquals(7.0e6 * 0.5, spent(results, EnergyLine.FOOT_OR_PAD), 0.02 * 7.0e6 * 0.5);
        assertEquals(List.of(new BlockCell(2, 0, 2)), results.stream().flatMap(result -> result.changes().stream())
                .filter(change -> change instanceof Change.CellLost).map(change -> ((Change.CellLost) change).cell())
                .toList());
    }

    /** Her engines lift her with 2 m/s each second. The foot comes out again by itself, 0.1 m each second. */
    @Test
    void aFootComesOutSlowlyAndDoesNotPush() {
        int[][] feet = {{0, 0}, {7, 0}, {0, 7}, {7, 7}};
        EngineRegion region = landing(hull(8, 10, 8, feet), 5.0, feet);
        run(region, StepInput.NONE, 5 * SECOND);
        double in = -region.view().body(ONE).motion().pivot().y();
        double weight = 644e3 * 10.0;
        List<StepResult> results = new ArrayList<>();
        for (int step = 0; step < 6 * SECOND; step++) {
            results.addAll(run(region, StepInput.of(ForceFrame.of(ONE, step,
                    new WorldVector(0, weight + 644e3 * 2.0, 0))), 1));
        }
        for (int step = 0; step < results.size(); step++) {
            assertEquals(2.0 * (step + 1) / SECOND, up(results.get(step), ONE), 0.01, "after " + (step + 1) + " steps");
        }
        List<Integer> out = new ArrayList<>();
        for (int step = 0; step < results.size(); step++) {
            for (Change change : results.get(step).changes()) {
                if (change instanceof Change.CellDamaged foot && foot.cell().equals(new BlockCell(0, 0, 0))) {
                    out.add(foot.depth().quarters());
                    if (foot.depth().quarters() == 0) {
                        assertEquals(in / 0.1, (step + 1.0) / SECOND, 0.1, "seconds until it is out");
                    }
                }
            }
        }
        assertEquals(List.of(1, 0), out);
        assertEquals(0.0, spent(results, EnergyLine.FOOT_OR_PAD), 1e3);
    }

    /** In space nobody is stepped who coasts. She does not coast before her foot is out again. */
    @Test
    void aFootComesOutBeforeSheCoasts() {
        int[] foot = {2, 2};
        EngineRegion region = region(GroundSource.space());
        region.add(new BodyStart(ONE, BodyKind.HULL, hull(5, 12, 5, foot).with(Small.TABLE), down(0, 4.5), List.of(),
                List.of(new Strut(new BlockCell(2, 0, 2), BlockFacing.DOWN, LabFeet.GIVE, LabFeet.PUSH, 0.1))));
        Small.add(region, TWO, BodyKind.HULL, LabHull.box("other", ARMOR, 5, 12, 5), down(-12.01, 0));
        StepInput nobodyNear = new StepInput(List.of(), BreakRules.ALL_BREAK, List.of(), Set.of(ONE, TWO),
                new TreeMap<>());
        List<StepResult> results = run(region, nobodyNear, SECOND);
        assertEquals(1, depth(results, new BlockCell(2, 0, 2)).quarters());
        // The other one leaves with 1 m/s.
        results.add(region.step(new StepInput(List.of(new ForceFrame(TWO, 1, WorldVector.ZERO, WorldVector.ZERO,
                new WorldVector(0, -300e3, 0), WorldVector.ZERO)), BreakRules.ALL_BREAK, List.of(), Set.of(ONE, TWO),
                new TreeMap<>())));
        while (region.view().body(ONE).activity() != Activity.COASTING && results.size() < 20 * SECOND) {
            results.addAll(run(region, nobodyNear, 1));
        }
        assertEquals(Activity.COASTING, region.view().body(ONE).activity());
        assertEquals(0, depth(results, new BlockCell(2, 0, 2)).quarters());
    }

    /** A pad on the deck of a ship that lies on rock takes a small one that comes down on it: 0.34 of a block again. */
    @Test
    void aPadTakesAShipThatLandsOnIt() {
        EngineRegion region = region(LabGround.rock(Small.TABLE), Gravity.DOWN);
        LabHull.Builder deck = LabHull.builder("deck");
        for (int x = 0; x < 9; x++) {
            for (int z = 0; z < 9; z++) {
                for (int y = 0; y < 3; y++) {
                    deck.put(x, y, z, ARMOR);
                }
            }
        }
        deck.put(4, 3, 4, GEAR);
        region.add(new BodyStart(ONE, BodyKind.HULL, deck.build().with(Small.TABLE), down(0, 0), List.of(),
                List.of(new Strut(new BlockCell(4, 3, 4), BlockFacing.UP, 0.5, 7.0e6, 0.1))));
        run(region, StepInput.NONE, 2 * SECOND);
        Small.add(region, TWO, BodyKind.HULL, LabHull.box("tower", ARMOR, 5, 12, 5),
                BodyMotion.still(new WorldPoint(2, 4, 2), Rotation.IDENTITY).moving(new WorldVector(0, -3, 0)));
        List<StepResult> results = lands(region, 3.0, 1);
        double deckHeight = region.view().body(ONE).motion().pivot().y();
        assertEquals(4 + deckHeight - 1.35e6 / 4.0e6, lowest(results, TWO), 0.015);
        assertEquals(0, lost(results, ONE) + lost(results, TWO));
        assertEquals(0.0, worn(results, ONE));
    }

    /**
     * A gear block that is not a strut is a block like any other: 0.8 MJ crush it. What the step had left to spend, at
     * most 7 MN over 5 cm, goes on the armour behind it.
     */
    @Test
    void aGearBlockThatIsNoStrutIsCrushed() {
        int[] foot = {2, 2};
        EngineRegion region = landing(hull(5, 12, 5, foot), 3.0);
        List<StepResult> results = new ArrayList<>();
        while (lost(results, ONE) == 0 && results.size() < SECOND) {
            results.addAll(run(region, StepInput.NONE, 1));
        }
        assertEquals(1, lost(results, ONE));
        double behind = 80e6 * worn(results, ONE);
        assertTrue(behind < 0.35e6, () -> behind + " J on the armour");
        assertEquals(0.8e6 + behind, spent(results, EnergyLine.CRUSHING), 1.0);
        assertEquals(0.0, spent(results, EnergyLine.FOOT_OR_PAD));
    }
}
