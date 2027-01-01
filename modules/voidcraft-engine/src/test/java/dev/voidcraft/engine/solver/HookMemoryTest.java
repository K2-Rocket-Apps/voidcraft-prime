package dev.voidcraft.engine.solver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.body.EngineBody;
import dev.voidcraft.engine.contact.ContactId;
import dev.voidcraft.engine.contact.ContactPatch;
import dev.voidcraft.engine.contact.EnergyLine;
import dev.voidcraft.engine.contact.Joint;
import dev.voidcraft.engine.contact.LossCause;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.lab.Turn;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.memory.MemoryReader;
import dev.voidcraft.engine.memory.MemoryValue;
import dev.voidcraft.engine.memory.MemoryWriter;
import dev.voidcraft.engine.memory.Remembered;
import dev.voidcraft.engine.rule.BreakRules;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Two hulls that are pulled out of each other are saved in the middle of it, and go on from what was written out. */
class HookMemoryTest {

    private static final MaterialTable TABLE = LabTables.named(LabTables.TODAY);
    private static final BodyId ONE = new BodyId(1);
    private static final BodyId TWO = new BodyId(2);

    private RegionSolver solver;
    private List<EngineBody> bodies;
    private long step;
    private LiveContact contact;

    @Test
    void mergingHooksPreservesTheDeepBitesOwnRemainingWorkAndAnchors() {
        HookList hooks = new HookList();
        Hook deep = new Hook();
        deep.first = new BlockCell(0, 0, 0);
        deep.second = new BlockCell(5, 0, 0);
        deep.depth = 0.2;
        deep.area = 0.5;
        deep.firstDrives = true;
        deep.way = new double[] {1, 0, 0};
        deep.place = new double[] {1, 0.5, 0.5};
        deep.deepest = new double[] {5.2, 0.5, 0.5};
        Hook shallow = deep.copy();
        shallow.first = new BlockCell(1, 0, 0);
        shallow.firstDrives = false;
        shallow.area = 0.01;
        shallow.depth = 0.01;
        shallow.taken = 16_000;
        hooks.add(deep);
        hooks.add(shallow);
        hooks.lost(true, deep.first, hook -> shallow.first);
        assertEquals(1, hooks.size());
        Hook left = hooks.iterator().next();
        assertEquals(0.2, left.depth);
        assertEquals(0.5, left.area);
        assertEquals(0, left.taken);
        assertTrue(left.firstDrives);
        assertEquals(shallow.first, left.first);
    }

    @Test
    void bothFacesOfAWornCornerHoldTheirOwnShareOfTheLoad() {
        var cells = LabHull.box("tooth", LabTables.block("voidcraft:hull_plating"), 1, 1, 1).with(TABLE);
        Mover a = new Mover(new EngineBody(BodyStart.hull(ONE, cells,
                BodyMotion.still(new WorldPoint(-0.9, 0, -0.9), Rotation.IDENTITY)), TABLE), 0, Outside.NONE, false);
        Mover b = new Mover(new EngineBody(BodyStart.hull(TWO, cells,
                BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY)), TABLE), 1, Outside.NONE, false);
        a.index = 0;
        b.index = 1;
        a.before[0] = 1;
        a.before[2] = 1;
        LiveContact caught = new LiveContact(contact.id, contact.answer);
        Giving giving = new Giving(new Materials(TABLE), new BreakRules(new TreeMap<>(), new TreeMap<>(), Map.of()));
        PushSolve solve = new PushSolve(new Mover[] {a, b});
        Touching pair = new Touching(a, b, caught);
        pair.look(new Marks(), 0);
        Patches patches = new Patches(giving, solve);
        patches.add(pair, RegionConfig.STEP);
        Hooks hooks = new Hooks(giving);
        assertEquals(2, patches.list.size());
        for (Patches.Patch patch : patches.list) {
            assertEquals(0.1, patch.face, 1e-8);
            hooks.worn(patch, solve, 5000);
        }
        hooks.hook();
        hooks.add(pair, solve, RegionConfig.STEP);
        // Two perpendicular 0.1 m² strips at 180 kPa, for a sixtieth of a second.
        assertEquals(600, hooks.pulls.stream().mapToDouble(pull -> pull.maximum).sum(), 1e-6);
        assertEquals(2, caught.hooks.size());
    }

    @Test
    void aSmallSecondPressDoesNotEraseTheRestOfAnEmbeddedFace() {
        var cells = LabHull.box("tooth", LabTables.block("voidcraft:hull_plating"), 1, 1, 1).with(TABLE);
        Mover a = new Mover(new EngineBody(BodyStart.hull(ONE, cells,
                BodyMotion.still(new WorldPoint(-0.9, 0, 0), Rotation.IDENTITY)), TABLE), 0, Outside.NONE, false);
        Mover b = new Mover(new EngineBody(BodyStart.hull(TWO, cells,
                BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY)), TABLE), 1, Outside.NONE, false);
        a.index = 0;
        b.index = 1;
        a.before[0] = 1;
        LiveContact caught = new LiveContact(contact.id, contact.answer);
        Giving giving = new Giving(new Materials(TABLE), new BreakRules(new TreeMap<>(), new TreeMap<>(), Map.of()));
        Touching pair = new Touching(a, b, caught);
        for (double slide : new double[] {0, 0.04}) {
            a.body.motion(BodyMotion.still(new WorldPoint(-0.9, slide, 0), Rotation.IDENTITY));
            a.look(a.body.motion());
            pair.look(new Marks(), 0);
            PushSolve solve = new PushSolve(new Mover[] {a, b});
            Patches patches = new Patches(giving, solve);
            patches.add(pair, RegionConfig.STEP);
            Hooks hooks = new Hooks(giving);
            hooks.add(pair, solve, RegionConfig.STEP);
            var face = patches.list.stream().filter(p -> p.face > 0.9).findFirst().orElseThrow();
            hooks.worn(face, solve, slide == 0 ? 400000 : 10);
            hooks.hook();
        }
        assertEquals(1, caught.hooks.size());
        Hook bite = caught.hooks.iterator().next();
        // All four original anchors remain embedded. The second press touched only 96% of the face.
        assertEquals(1, bite.area, 1e-9);
        assertEquals(0.5, bite.place[1], 1e-9);
        assertEquals(0.5, bite.deepest[1], 1e-9);
    }

    @Test
    void aSlidingPressSpreadsItsCrushWorkAcrossTheStillBuriedFace() {
        checkSlide(38400, 0.1096);
        checkSlide(40000, 0.11);
        checkSlide(44000, 0.11);
    }

    @Test
    void aNewPressCannotGiveReleasedPointsTheirOldDepthBack() {
        checkSlide(38400, 0.1096, 14);
    }

    private void checkSlide(double work, double expectedDepth) {
        checkSlide(work, expectedDepth, 0);
    }

    @Test
    void returningToTheFullFaceDoesNotRepayPreviousSlackForFree() {
        checkSlide(38400, 0.1096, 0, true);
    }

    private void checkSlide(double work, double expectedDepth, int released) {
        checkSlide(work, expectedDepth, released, false);
    }

    private void checkSlide(double work, double expectedDepth, int released, boolean pressAgain) {
        var cells = LabHull.box("tooth", LabTables.block("voidcraft:hull_plating"), 1, 1, 1).with(TABLE);
        Mover a = new Mover(new EngineBody(BodyStart.hull(ONE, cells,
                BodyMotion.still(new WorldPoint(-0.9, 0, 0), Rotation.IDENTITY)), TABLE), 0, Outside.NONE, false);
        Mover b = new Mover(new EngineBody(BodyStart.hull(TWO, cells,
                BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY)), TABLE), 1, Outside.NONE, false);
        a.index = 0;
        b.index = 1;
        a.before[0] = 1;
        LiveContact caught = new LiveContact(contact.id, contact.answer);
        Giving giving = new Giving(new Materials(TABLE), new BreakRules(new TreeMap<>(), new TreeMap<>(), Map.of()));
        Touching pair = new Touching(a, b, caught);
        for (double slide : new double[] {0, 0.04}) {
            a.body.motion(BodyMotion.still(new WorldPoint(-0.9 + slide / 4, slide, 0), Rotation.IDENTITY));
            a.look(a.body.motion());
            pair.look(new Marks(), 0);
            PushSolve solve = new PushSolve(new Mover[] {a, b});
            Patches patches = new Patches(giving, solve);
            patches.add(pair, RegionConfig.STEP);
            Hooks hooks = new Hooks(giving);
            hooks.add(pair, solve, RegionConfig.STEP);
            var face = patches.list.stream().filter(p -> p.face > 0.9).findFirst().orElseThrow();
            hooks.worn(face, solve, slide == 0 ? 400000 : work);
            hooks.hook();
            if (slide == 0) {
                caught.hooks.iterator().next().clear = released;
            }
        }
        assertEquals(1, caught.hooks.size());
        Hook bite = caught.hooks.iterator().next();
        // The face moved in one centimetre while sliding four. The second contact covers
        // 96% of the square metre. Only 40 kJ can drive the whole face in by that centimetre.
        assertEquals(1, bite.area, 1e-9);
        assertEquals(0.5, bite.place[1], 1e-9);
        assertEquals(0.5, bite.deepest[1], 1e-9);
        assertEquals(0.11, a.body.motion().pivot().x() + bite.place[0], 1e-9);
        assertEquals(expectedDepth, bite.depth, 1e-9);
        assertEquals(expectedDepth, bite.deepest[0], 1e-9);
        var saved = HookMemory.write(caught);
        HookMemory.read(caught, saved);
        assertEquals(saved, HookMemory.write(caught));
        if (pressAgain) {
            a.body.motion(BodyMotion.still(new WorldPoint(-0.89, 0, 0), Rotation.IDENTITY));
            a.look(a.body.motion());
            pair.look(new Marks(), 0);
            var solve = new PushSolve(new Mover[] {a, b});
            var patches = new Patches(giving, solve);
            patches.add(pair, RegionConfig.STEP);
            var hooks = new Hooks(giving);
            hooks.add(pair, solve, RegionConfig.STEP);
            var face = patches.list.stream().filter(p -> p.face > 0.99).findFirst().orElseThrow();
            hooks.worn(face, solve, 1);
            hooks.hook();
            assertEquals(expectedDepth + 1.0 / 4e6, caught.hooks.iterator().next().depth, 1e-9);
        }
        // At 0.1098 m the 38.4 kJ press has not started pulling on the buried face yet.
        // One step at 3 mm/s cannot cross the remaining 0.2 mm gap.
        if (expectedDepth < 0.1098) {
            a.body.motion(BodyMotion.still(new WorldPoint(-0.8902, 0.04, 0), Rotation.IDENTITY));
            a.look(a.body.motion());
            a.before[0] = -0.003;
            pair.look(new Marks(), 0);
            Hooks hooks = new Hooks(giving);
            Mover[] movers = {a, b};
            PushSolve solve = new PushSolve(movers);
            hooks.add(pair, solve, RegionConfig.STEP);
            double[] inertia = {1e8, 0, 0, 0, 1e8, 0, 0, 0, 1e8};
            double[] inverse = {1e-8, 0, 0, 0, 1e-8, 0, 0, 0, 1e-8};
            for (Mover mover : movers) {
                solve.body(mover.index, 1e8, inertia, mover.before, new double[9], new double[9], mover.before);
            }
            solve.solve(movers, new double[] {1e8, 1e8}, new double[][] {inverse, inverse});
            hooks.limit(solve);
            for (var pull : hooks.pulls) {
                assertEquals(0, solve.most[pull.number], 1e-9);
            }
        }
        a.body.motion(BodyMotion.still(new WorldPoint(-0.91, 0.04, 0), Rotation.IDENTITY));
        a.look(a.body.motion());
        pair.look(new Marks(), 0);
        Hooks later = new Hooks(giving);
        later.add(pair, new PushSolve(new Mover[] {a, b}), RegionConfig.STEP);
        assertEquals(4 - Integer.bitCount(released), later.pulls.size());
    }

    @Test
    void crossingTheMiddleOfThePlateCannotStartWithdrawalOver() {
        checkRelease(-1.0 / 32);
        checkRelease(-1.0 / 16);
    }

    @Test
    void aFullSecondPressCannotDriveTheBiteDeeperThanTheWorkPaid() {
        double start = 0;
        var cells = LabHull.box("tooth", LabTables.block("voidcraft:hull_plating"), 1, 1, 1).with(TABLE);
        Mover a = new Mover(new EngineBody(BodyStart.hull(ONE, cells,
                BodyMotion.still(new WorldPoint(-0.9, start, 0), Rotation.IDENTITY)), TABLE), 0, Outside.NONE, false);
        Mover b = new Mover(new EngineBody(BodyStart.hull(TWO, cells,
                BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY)), TABLE), 1, Outside.NONE, false);
        a.index = 0;
        b.index = 1;
        a.before[0] = 1;
        LiveContact caught = new LiveContact(contact.id, contact.answer);
        Giving giving = new Giving(new Materials(TABLE), new BreakRules(new TreeMap<>(), new TreeMap<>(), Map.of()));
        Touching pair = new Touching(a, b, caught);
        for (double slide : new double[] {0, 0.01}) {
            a.body.motion(BodyMotion.still(new WorldPoint(slide == 0 ? -0.9 : -0.89, start, 0),
                    Rotation.IDENTITY));
            a.look(a.body.motion());
            pair.look(new Marks(), 0);
            PushSolve solve = new PushSolve(new Mover[] {a, b});
            Patches patches = new Patches(giving, solve);
            patches.add(pair, RegionConfig.STEP);
            Hooks hooks = new Hooks(giving);
            hooks.add(pair, solve, RegionConfig.STEP);
            var face = patches.list.stream().filter(p -> p.face > 0.9).findFirst().orElseThrow();
            hooks.worn(face, solve, (slide == 0 ? 400000 : 4000) * face.face);
            hooks.hook();
        }
        assertEquals(1, caught.hooks.size());
        Hook bite = caught.hooks.iterator().next();
        // One tenth of a centimetre was paid for. The rest of the centimetre is still free travel.
        assertEquals(0.101, bite.depth, 1e-9);
        assertEquals(0.009, bite.slack, 1e-9);
    }

    private void checkRelease(double start) {
        var cells = LabHull.box("tooth", LabTables.block("voidcraft:hull_plating"), 1, 1, 1).with(TABLE);
        Mover a = new Mover(new EngineBody(BodyStart.hull(ONE, cells,
                BodyMotion.still(new WorldPoint(-0.9, start, 0), Rotation.IDENTITY)), TABLE), 0, Outside.NONE, false);
        Mover b = new Mover(new EngineBody(BodyStart.hull(TWO, cells,
                BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY)), TABLE), 1, Outside.NONE, false);
        a.index = 0;
        b.index = 1;
        a.before[0] = 1;
        LiveContact caught = new LiveContact(contact.id, contact.answer);
        Giving giving = new Giving(new Materials(TABLE), new BreakRules(new TreeMap<>(), new TreeMap<>(), Map.of()));
        Touching pair = new Touching(a, b, caught);
        for (double slide : new double[] {0, 0.0625}) {
            a.body.motion(BodyMotion.still(new WorldPoint(slide == 0 ? -0.9 : -0.89, start + slide, 0),
                    Rotation.IDENTITY));
            a.look(a.body.motion());
            pair.look(new Marks(), 0);
            PushSolve solve = new PushSolve(new Mover[] {a, b});
            Patches patches = new Patches(giving, solve);
            patches.add(pair, RegionConfig.STEP);
            Hooks hooks = new Hooks(giving);
            hooks.add(pair, solve, RegionConfig.STEP);
            var face = patches.list.stream().filter(p -> p.face > 0.9).findFirst().orElseThrow();
            hooks.worn(face, solve, (slide == 0 ? 400000 : 40000) * face.face);
            hooks.hook();
        }
        assertEquals(1, caught.hooks.size());
        Hook bite = caught.hooks.iterator().next();
        assertEquals(0.11, bite.depth, 1e-9);
        // Across the two presses the same tooth has moved sideways by 1/8 m.
        // Its first 1/16 m must still count, even if the second footprint grew.
        a.body.motion(BodyMotion.still(new WorldPoint(-0.89, start + 0.125, 0), Rotation.IDENTITY));
        a.look(a.body.motion());
        pair.look(new Marks(), 0);
        Hooks hooks = new Hooks(giving);
        hooks.add(pair, new PushSolve(new Mover[] {a, b}), RegionConfig.STEP);
        assertTrue(caught.hooks.isEmpty());
    }

    @Test
    void anObliquePartialPressLeavesADifferentGapAtEachEdge() {
        checkTiltedPress(0.001, false);
    }

    @Test
    void aSecondPressCannotReopenTheTwoEngagedCorners() {
        checkTiltedPress(0.002, true);
    }

    private void checkTiltedPress(double tilt, boolean again) {
        var cells = LabHull.box("tooth", LabTables.block("voidcraft:hull_plating"), 1, 1, 1).with(TABLE);
        Mover a = new Mover(new EngineBody(BodyStart.hull(ONE, cells,
                BodyMotion.still(new WorldPoint(-0.9, 0, 0), Rotation.IDENTITY)), TABLE), 0, Outside.NONE, false);
        Mover b = new Mover(new EngineBody(BodyStart.hull(TWO, cells,
                BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY)), TABLE), 1, Outside.NONE, false);
        a.index = 0;
        b.index = 1;
        a.before[0] = 1;
        var caught = new LiveContact(contact.id, contact.answer);
        var giving = new Giving(new Materials(TABLE), BreakRules.ALL_BREAK);
        var pair = new Touching(a, b, caught);
        for (int pass = 0; pass < (again ? 3 : 2); pass++) {
            if (pass != 0) {
                double x = pass == 1 ? -0.89 : -0.8902;
                a.body.motion(BodyMotion.still(new WorldPoint(x, pass == 1 ? 0.04 : 0, 0), Rotation.IDENTITY));
                a.look(a.body.motion());
            }
            pair.look(new Marks(), 0);
            var solve = new PushSolve(new Mover[] {a, b});
            var patches = new Patches(giving, solve);
            patches.add(pair, RegionConfig.STEP);
            var hooks = new Hooks(giving);
            hooks.add(pair, solve, RegionConfig.STEP);
            var face = patches.list.stream().filter(p -> p.face > 0.9).findFirst().orElseThrow();
            hooks.worn(face, solve, pass == 0 ? 400000 : pass == 1 ? 38400 : 1);
            // At the end of the part the centre moved in 10 mm and the pressure paid for 9.6 mm.
            if (pass == 1) {
                var turn = Turn.about(0, 0, 1, Math.toDegrees(tilt));
                var at = new WorldPoint(0.1, 0.5, 0.5).plus(turn.rotate(new ModelVector(-0.99, -0.46, -0.5)));
                a.body.motion(BodyMotion.still(at, turn));
                a.look(a.body.motion());
            }
            hooks.hook();
            var saved = HookMemory.write(caught);
            HookMemory.read(caught, saved);
            assertEquals(saved, HookMemory.write(caught));
        }
        assertEquals(1, caught.hooks.size());
        Hook bite = caught.hooks.iterator().next();
        double offset = Math.sin(tilt) / Math.sqrt(12);
        // The paid 9.6 mm was along the tilted normal. Project it back onto x for the parallel press.
        double high = again ? 0.0098 - 0.0096 * Math.cos(tilt) - 1.0 / 4e6 : 0.0004 + offset;
        double low = again ? 0 : 0.0004 - offset;
        double[] gaps = java.util.stream.IntStream.range(0, 4).mapToDouble(bite::gap).sorted().toArray();
        for (int i = 0; i < 4; i++) {
            assertEquals(i < 2 ? low : high, gaps[i], 1e-9, "point " + i);
        }
    }

    @Test
    void anEdgeWithdrawingDuringAPressCannotMakeTheOtherEndBiteForFree() {
        var cells = LabHull.box("tooth", LabTables.block("voidcraft:hull_plating"), 1, 1, 1).with(TABLE);
        Mover a = new Mover(new EngineBody(BodyStart.hull(ONE, cells,
                BodyMotion.still(new WorldPoint(-0.9, 0, 0), Rotation.IDENTITY)), TABLE), 0, Outside.NONE, false);
        Mover b = new Mover(new EngineBody(BodyStart.hull(TWO, cells,
                BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY)), TABLE), 1, Outside.NONE, false);
        a.index = 0;
        b.index = 1;
        a.before[0] = 1;
        var caught = new LiveContact(contact.id, contact.answer);
        var giving = new Giving(new Materials(TABLE), BreakRules.ALL_BREAK);
        var pair = new Touching(a, b, caught);
        for (int pass = 0; pass < 2; pass++) {
            pair.look(new Marks(), 0);
            var solve = new PushSolve(new Mover[] {a, b});
            var patches = new Patches(giving, solve);
            patches.add(pair, RegionConfig.STEP);
            var hooks = new Hooks(giving);
            hooks.add(pair, solve, RegionConfig.STEP);
            var face = patches.list.stream().filter(p -> p.face > 0.99).findFirst().orElseThrow();
            hooks.worn(face, solve, pass == 0 ? 400000 : 4);
            if (pass == 1) {
                // The centre advances 0.1 mm. The near edge advances further and the far one withdraws.
                var turn = Turn.about(0, 0, 1, Math.toDegrees(0.001));
                var at = new WorldPoint(0.1, 0.5, 0.5).plus(turn.rotate(new ModelVector(-0.9999, -0.5, -0.5)));
                a.body.motion(BodyMotion.still(at, turn));
                a.look(a.body.motion());
            }
            hooks.hook();
        }
        assertEquals(1, caught.hooks.size());
        var bite = caught.hooks.iterator().next();
        // Four joules can drive one square metre only one micrometre further into this plate.
        assertTrue(bite.depth <= 0.100001 + 1e-12, "unpaid depth " + bite.depth);
        assertTrue(bite.slack > 0.0003, "the advancing edge must cross its own gap on return");
        HookMemory.read(caught, HookMemory.write(caught));
        assertEquals(bite.slack, caught.hooks.iterator().next().slack);
    }

    @Test
    void aBackingToothCannotPayForTearingTwiceWhenTheFaceInFrontGoes() {
        Mover a = new Mover(box(ONE, new WorldPoint(0.002, 0, 0), Rotation.IDENTITY, WorldVector.ZERO),
                0, Outside.NONE, false);
        Mover b = new Mover(box(TWO, WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO), 1, Outside.NONE, false);
        var caught = new LiveContact(contact.id, contact.answer);
        var pair = new Touching(a, b, caught);
        Hook front = new Hook();
        front.first = new BlockCell(0, 0, 0);
        front.second = new BlockCell(0, 0, 0);
        front.firstDrives = true;
        front.depth = 0.1;
        front.area = 0.25;
        front.way = new double[] {1, 0, 0};
        front.place = new double[] {1, 0.5, 0.5};
        front.deepest = new double[] {1, 0.5, 0.5};
        front.uniform(0.002);
        Hook back = front.copy();
        back.second = new BlockCell(1, 0, 0);
        back.depth = 0.003;
        back.deepest = new double[] {1.002, 0.5, 0.5};
        back.uniform(0);
        var materials = new Materials(TABLE);
        back.taken = back.area * materials.tear[b.body.materialAt(1, 0, 0)];
        caught.hooks.add(front);
        caught.hooks.add(back);
        assertFalse(Hooks.engaged(back, a.body, b.body, materials));
        Hooks.lost(List.of(pair), b, front.second);
        assertTrue(caught.hooks.stream().noneMatch(h -> Hooks.engaged(h, a.body, b.body, materials)),
                "losing the plate in front cannot refill the backing tooth");
    }

    @Test
    void aPartlySpentBackingToothKeepsItsReleasedCornersAcrossTheBreakAndRestart() {
        Mover a = new Mover(box(ONE, new WorldPoint(0.002, 0, 0), Rotation.IDENTITY, WorldVector.ZERO),
                0, Outside.NONE, false);
        Mover b = new Mover(box(TWO, WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO), 1, Outside.NONE, false);
        var caught = new LiveContact(contact.id, contact.answer);
        var pair = new Touching(a, b, caught);
        Hook front = new Hook();
        front.first = new BlockCell(0, 0, 0);
        front.second = new BlockCell(0, 0, 0);
        front.firstDrives = true;
        front.depth = 0.1;
        front.area = 0.25;
        front.way = new double[] {1, 0, 0};
        front.place = new double[] {1, 0.5, 0.5};
        front.deepest = new double[] {1, 0.5, 0.5};
        var u = new ModelVector(0, 0.125, 0);
        var v = new ModelVector(0, 0, 0.125);
        front.span = new Hook.Span(u, v, u, v);
        front.uniform(0.002);
        Hook back = front.copy();
        back.second = new BlockCell(1, 0, 0);
        back.depth = 0.003;
        back.deepest = new double[] {1.002, 0.5, 0.5};
        back.uniform(0);
        back.clear = 5;
        var materials = new Materials(TABLE);
        double spent = 0.9 * back.area * materials.tear[b.body.materialAt(1, 0, 0)];
        back.taken = spent;
        caught.hooks.add(front);
        caught.hooks.add(back);
        Hooks.lost(List.of(pair), b, front.second);
        HookMemory.read(caught, HookMemory.write(caught));
        assertEquals(1, caught.hooks.size());
        var bite = caught.hooks.iterator().next();
        assertEquals(spent, bite.taken, 1e-9);
        assertEquals(5, bite.clear);
        assertTrue(Hooks.engaged(bite, a.body, b.body, materials));
    }

    @Test
    void aDeeperFrontBiteThatJustSlidClearCannotEraseAnEngagedBackingBite() {
        keepEngagedBite(true);
    }

    @Test
    void aDeeperBackingBiteThatJustSlidClearCannotEraseAnEngagedFrontBite() {
        keepEngagedBite(false);
    }

    private void keepEngagedBite(boolean frontReleased) {
        Mover a = new Mover(box(ONE, new WorldPoint(0.002, 0.101, 0), Rotation.IDENTITY, WorldVector.ZERO),
                0, Outside.NONE, false);
        Mover b = new Mover(box(TWO, WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO), 1, Outside.NONE, false);
        var materials = new Materials(TABLE);
        Hook front = new Hook();
        front.first = new BlockCell(0, 0, 0);
        front.second = new BlockCell(0, 0, 0);
        front.firstDrives = true;
        front.area = 0.25;
        front.way = new double[] {1, 0, 0};
        Hook back = front.copy();
        back.second = new BlockCell(1, 0, 0);
        // Two different parts of this face. Its last slide took the deeper bite past 0.100 m.
        Hook released = frontReleased ? front : back;
        released.depth = 0.1;
        released.place = new double[] {1, 0.25, 0.5};
        released.deepest = new double[] {1, 0.25, 0.5};
        Hook live = frontReleased ? back : front;
        live.depth = 0.02;
        live.place = new double[] {1, 0.65, 0.5};
        live.deepest = new double[] {1.002, 0.751, 0.5};
        assertFalse(Hooks.engaged(released, a.body, b.body, materials));
        assertTrue(Hooks.engaged(live, a.body, b.body, materials));
        var caught = new LiveContact(contact.id, contact.answer);
        caught.hooks.add(front);
        caught.hooks.add(back);
        Hooks.lost(List.of(new Touching(a, b, caught)), b, front.second);
        HookMemory.read(caught, HookMemory.write(caught));
        assertEquals(1, caught.hooks.size());
        Hook remaining = caught.hooks.iterator().next();
        assertTrue(Hooks.engaged(remaining, a.body, b.body, materials));
        assertEquals(0.02, remaining.depth);
    }

    @Test
    void aBackingPlateThatJustPulledClearCannotCloseTheRemainingGap() {
        var a = new Mover(box(ONE, new WorldPoint(0.002, 0.004, 0), Rotation.IDENTITY, WorldVector.ZERO),
                0, Outside.NONE, false);
        var b = new Mover(box(TWO, WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO), 1, Outside.NONE, false);
        var materials = new Materials(TABLE);
        var front = new Hook();
        front.first = new BlockCell(0, 0, 0);
        front.second = new BlockCell(0, 0, 0);
        front.firstDrives = true;
        front.depth = 0.1;
        front.area = 0.25;
        front.way = new double[] {1, 0, 0};
        front.place = new double[] {1, 0.5, 0.5};
        front.deepest = new double[] {1, 0.5, 0.5};
        front.uniform(0.002);
        Hook back = front.copy();
        back.second = new BlockCell(1, 0, 0);
        back.depth = 0.003;
        back.deepest = new double[] {1.002, 0.5, 0.5};
        back.uniform(0);
        var caught = new LiveContact(contact.id, contact.answer);
        caught.hooks.add(front);
        caught.hooks.add(back);
        assertFalse(Hooks.engaged(front, a.body, b.body, materials));
        assertFalse(Hooks.engaged(back, a.body, b.body, materials));
        Hooks.lost(List.of(new Touching(a, b, caught)), b, front.second);
        HookMemory.read(caught, HookMemory.write(caught));
        var remaining = caught.hooks.iterator().next();
        assertEquals(0.1, remaining.depth);
        assertEquals(0.002, remaining.slack, 1e-12);
        assertFalse(Hooks.engaged(remaining, a.body, b.body, materials));
    }

    @Test
    void theDeeperBackingPlateKeepsReleasedSamplesFromTheFront() {
        joinedBite(10, 5, 0, 0);
    }

    @Test
    void theDeeperBackingPlateCannotSpendFrontTearingWorkAgain() {
        joinedBite(0, 0, 0.6, 0.4);
    }

    private void joinedBite(int clearFront, int clearBack, double spentFront, double spentBack) {
        Mover a = new Mover(box(ONE, new WorldPoint(0.002, 0, 0), Rotation.IDENTITY, WorldVector.ZERO),
                0, Outside.NONE, false);
        Mover b = new Mover(box(TWO, WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO), 1, Outside.NONE, false);
        var materials = new Materials(TABLE);
        Hook front = new Hook();
        front.first = new BlockCell(0, 0, 0);
        front.second = new BlockCell(0, 0, 0);
        front.firstDrives = true;
        front.depth = 0.097;
        front.area = 0.25;
        front.way = new double[] {1, 0, 0};
        front.place = new double[] {1, 0.5, 0.5};
        front.deepest = new double[] {1, 0.5, 0.5};
        var u = new ModelVector(0, 0.125, 0);
        var v = new ModelVector(0, 0, 0.125);
        front.span = new Hook.Span(u, v, u, v);
        front.uniform(0.002);
        Hook back = front.copy();
        back.second = new BlockCell(1, 0, 0);
        back.depth = 0.1;
        back.deepest = new double[] {1.002, 0.5, 0.5};
        back.uniform(0);
        front.clear = clearFront;
        back.clear = clearBack;
        double capacity = back.area * materials.tear[b.body.materialAt(1, 0, 0)];
        front.taken = spentFront * capacity;
        back.taken = spentBack * capacity;
        for (boolean reverse : List.of(false, true)) {
            var caught = new LiveContact(contact.id, contact.answer);
            caught.hooks.add((reverse ? back : front).copy());
            caught.hooks.add((reverse ? front : back).copy());
            Hooks.lost(List.of(new Touching(a, b, caught)), b, front.second);
            HookMemory.read(caught, HookMemory.write(caught));
            assertEquals(1, caught.hooks.size());
            var survivor = caught.hooks.iterator().next();
            assertEquals(0.1, survivor.depth);
            assertEquals(clearFront | clearBack, survivor.clear);
            assertEquals((spentFront + spentBack) * capacity, survivor.taken, 1e-9);
            assertFalse(Hooks.engaged(survivor, a.body, b.body, materials));
        }
    }

    @Test
    void aChangeInWhichBlockYieldsCannotPayForACentimetreWithFourJoules() {
        var pair = toothPair();
        var plate = pair.one;
        var materials = new Materials(TABLE);
        press(pair, 400000);
        var original = pair.contact.hooks.iterator().next();
        var point = original.place;
        original.place = original.deepest;
        original.deepest = point;
        original.firstDrives = !original.firstDrives;
        original.way = new double[] {-original.way[0], -original.way[1], -original.way[2]};
        original.clear = 1;
        plate.body.motion(BodyMotion.still(new WorldPoint(-0.89, 0, 0), Rotation.IDENTITY));
        press(pair, 4);
        HookMemory.read(pair.contact, HookMemory.write(pair.contact));
        assertEquals(1, pair.contact.hooks.size());
        var next = pair.contact.hooks.iterator().next();
        assertEquals(0.100001, next.depth, 1e-9);
        assertEquals(0.009999, next.slack, 1e-9);
        assertEquals(1, next.clear);
        assertFalse(Hooks.engaged(next, pair.first().body, pair.against(pair.first()).body, materials));
    }

    @Test
    void aTiltingCornerCannotForgetItsPreviousSidewaysWithdrawal() {
        var pair = toothPair();
        var drive = pair.one;
        drive.body.motion(BodyMotion.still(new WorldPoint(-0.9, -0.0625, 0), Rotation.IDENTITY));
        press(pair, 400000);
        Rotation rotation = Rotation.ofAxisAngle(0, 0, 1, 0.001);
        var arm = rotation.rotate(new ModelVector(1, 0.5, 0.5));
        var pivot = new WorldPoint(0.09996, 0.5, 0.5).plus(arm.scaled(-1));
        drive.body.motion(BodyMotion.still(pivot, rotation));
        press(pair, 40000);
        HookMemory.read(pair.contact, HookMemory.write(pair.contact));
        drive.body.motion(BodyMotion.still(pivot.plus(new WorldVector(0, 0.0625, 0)), rotation));
        drive.look(drive.body.motion());
        pair.look(new Marks(), 0);
        var hooks = new Hooks(new Giving(new Materials(TABLE), BreakRules.ALL_BREAK));
        hooks.add(pair, new PushSolve(new Mover[] {drive, pair.other}), RegionConfig.STEP);
        assertTrue(pair.contact.hooks.isEmpty(), "the plate has slid 125 mm out of a bite at most 110 mm deep");
    }

    private Touching toothPair() {
        var cells = LabHull.box("tooth", LabTables.block("voidcraft:hull_plating"), 1, 1, 1).with(TABLE);
        Mover a = new Mover(new EngineBody(BodyStart.hull(ONE, cells,
                BodyMotion.still(new WorldPoint(-0.9, 0, 0), Rotation.IDENTITY)), TABLE), 0, Outside.NONE, false);
        Mover b = new Mover(new EngineBody(BodyStart.hull(TWO, cells,
                BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY)), TABLE), 1, Outside.NONE, false);
        a.index = 0;
        b.index = 1;
        a.before[0] = 1;
        return new Touching(a, b, new LiveContact(contact.id, contact.answer));
    }

    private void press(Touching pair, double joulesPerMetreSquared) {
        pair.one.look(pair.one.body.motion());
        pair.look(new Marks(), 0);
        var solve = new PushSolve(new Mover[] {pair.one, pair.other});
        var giving = new Giving(new Materials(TABLE), BreakRules.ALL_BREAK);
        var patches = new Patches(giving, solve);
        patches.add(pair, RegionConfig.STEP);
        var hooks = new Hooks(giving);
        hooks.add(pair, solve, RegionConfig.STEP);
        var face = patches.list.stream().filter(p -> p.face > 0.9).findFirst().orElseThrow();
        hooks.worn(face, solve, joulesPerMetreSquared * face.face);
        hooks.hook();
        assertEquals(1, pair.contact.hooks.size());
    }

    @Test
    void aGrowingPatchKeepsTheWorkThatEmbeddedTheNewPartOfTheFace() {
        var pair = narrowBite();
        pair.one.body.motion(BodyMotion.still(new WorldPoint(-0.89, 0, 0), Rotation.IDENTITY));
        press(pair, 40_000);
        HookMemory.read(pair.contact, HookMemory.write(pair.contact));
        var bite = pair.contact.hooks.iterator().next();
        // A 0.01 square metre bite was 0.1 m deep. 40 kJ on the whole face pays for 0.01 cubic metre.
        assertEquals(0.11, bite.depth, 1e-9);
        assertEquals(0.001 + 40_000.0 / 4e6, bite.area * bite.depth, 1e-9);
    }

    @Test
    void aLightPressCannotGiveTheWholeFaceTheDepthOfAnEarlierSmallBite() {
        var pair = narrowBite();
        pair.one.body.motion(BodyMotion.still(new WorldPoint(-0.901, 0, 0), Rotation.IDENTITY));
        press(pair, 40);
        HookMemory.read(pair.contact, HookMemory.write(pair.contact));
        var bite = pair.contact.hooks.iterator().next();
        assertTrue(bite.depth >= 0.099 - 1e-9);
        assertTrue(bite.area * bite.depth <= 0.001 + 40.0 / 4e6 + 1e-12, "volume " + bite.area * bite.depth);
    }

    @Test
    void wideningWhileWithdrawingDoesNotForgiveTheFirstHalfOfASidewaysSlide() {
        var pair = narrowBite();
        var a = pair.one;
        a.body.motion(BodyMotion.still(new WorldPoint(-0.901, 0.0625, 0), Rotation.IDENTITY));
        press(pair, 40);
        HookMemory.read(pair.contact, HookMemory.write(pair.contact));
        a.body.motion(BodyMotion.still(new WorldPoint(-0.901, 0.125, 0), Rotation.IDENTITY));
        a.look(a.body.motion());
        pair.look(new Marks(), 0);
        var hooks = new Hooks(new Giving(new Materials(TABLE), BreakRules.ALL_BREAK));
        hooks.add(pair, new PushSolve(new Mover[] {a, pair.other}), RegionConfig.STEP);
        assertTrue(pair.contact.hooks.isEmpty(), "the slide exceeds the deepest paid bite");
    }

    private Touching narrowBite() {
        var pair = toothPair();
        press(pair, 400_000);
        Hook bite = pair.contact.hooks.iterator().next();
        bite.area = 0.01;
        var u = new ModelVector(0, 0.025, 0);
        var v = new ModelVector(0, 0, 0.025);
        bite.span = new Hook.Span(u, v, u, v);
        return pair;
    }

    @Test
    void aTinyTiltOnAWideningPressCannotEraseTheSidewaysWithdrawal() {
        double start = -1.0 / 16;
        Rotation tilt = Turn.about(0, 0, 1, Math.toDegrees(1e-5));
        var cells = LabHull.box("tooth", LabTables.block("voidcraft:hull_plating"), 1, 1, 1).with(TABLE);
        Mover a = new Mover(new EngineBody(BodyStart.hull(ONE, cells,
                BodyMotion.still(new WorldPoint(-0.9, start, 0), Rotation.IDENTITY)), TABLE), 0, Outside.NONE, false);
        Mover b = new Mover(new EngineBody(BodyStart.hull(TWO, cells,
                BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY)), TABLE), 1, Outside.NONE, false);
        a.index = 0;
        b.index = 1;
        a.before[0] = 1;
        LiveContact caught = new LiveContact(contact.id, contact.answer);
        Giving giving = new Giving(new Materials(TABLE), new BreakRules(new TreeMap<>(), new TreeMap<>(), Map.of()));
        Touching pair = new Touching(a, b, caught);
        for (double slide : new double[] {0, 0.0625}) {
            a.body.motion(BodyMotion.still(new WorldPoint(slide == 0 ? -0.9 : -0.89, start + slide, 0),
                    slide == 0 ? Rotation.IDENTITY : tilt));
            a.look(a.body.motion());
            pair.look(new Marks(), 0);
            PushSolve solve = new PushSolve(new Mover[] {a, b});
            Patches patches = new Patches(giving, solve);
            patches.add(pair, RegionConfig.STEP);
            Hooks hooks = new Hooks(giving);
            hooks.add(pair, solve, RegionConfig.STEP);
            var face = patches.list.stream().filter(p -> p.face > 0.9).findFirst().orElseThrow();
            hooks.worn(face, solve, (slide == 0 ? 400000 : 40000) * face.face);
            hooks.hook();
        }
        Hook bite = caught.hooks.iterator().next();
        assertEquals(0.11, bite.depth, 0.00001);
        // Across the two presses the same tooth has moved sideways by 1/8 m.
        // Its first 1/16 m must still count, even if the second footprint grew.
        a.body.motion(BodyMotion.still(new WorldPoint(-0.89, start + 0.125, 0), tilt));
        a.look(a.body.motion());
        pair.look(new Marks(), 0);
        Hooks hooks = new Hooks(giving);
        hooks.add(pair, new PushSolve(new Mover[] {a, b}), RegionConfig.STEP);
        assertTrue(caught.hooks.isEmpty());
    }

    @Test
    void theCornerCanKeepGoingInWhileTheMiddleOfTheFaceComesOut() {
        var cells = LabHull.box("tooth", LabTables.block("voidcraft:hull_plating"), 1, 1, 1).with(TABLE);
        Mover a = new Mover(new EngineBody(BodyStart.hull(ONE, cells,
                BodyMotion.still(new WorldPoint(-0.975, 0, 0), Rotation.IDENTITY)), TABLE), 0, Outside.NONE, false);
        Mover b = new Mover(new EngineBody(BodyStart.hull(TWO, cells,
                BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY)), TABLE), 1, Outside.NONE, false);
        a.index = 0;
        b.index = 1;
        a.before[0] = 1;
        LiveContact caught = new LiveContact(contact.id, contact.answer);
        Giving giving = new Giving(new Materials(TABLE), new BreakRules(new TreeMap<>(), new TreeMap<>(), Map.of()));
        Touching pair = new Touching(a, b, caught);
        for (double angle : new double[] {0, 0.2}) {
            Rotation turn = Rotation.ofAxisAngle(0, 0, 1, angle);
            // Pull the centre 15 mm back but pivot the lower edge further into the plate.
            WorldPoint centre = new WorldPoint(angle == 0 ? 0.025 : 0.010, 0.5, 0.5);
            WorldVector arm = turn.rotate(new ModelVector(1, 0.5, 0.5));
            a.body.motion(BodyMotion.still(centre.plus(arm.scaled(-1)), turn));
            a.look(a.body.motion());
            pair.look(new Marks(), 0);
            PushSolve solve = new PushSolve(new Mover[] {a, b});
            Patches patches = new Patches(giving, solve);
            patches.add(pair, RegionConfig.STEP);
            Hooks hooks = new Hooks(giving);
            hooks.add(pair, solve, RegionConfig.STEP);
            var face = patches.list.stream().filter(p -> p.holder == a && p.face > 0.1).findFirst().orElseThrow();
            hooks.worn(face, solve, angle == 0 ? 100000 : 10);
            hooks.hook();
        }
        assertEquals(1, caught.hooks.size());
        Hook bite = caught.hooks.iterator().next();
        assertTrue(bite.place[1] < 0.5, "the lower edge is still being driven in");
        assertTrue(bite.depth > 0.025, "the edge has gone deeper");
    }

    @Test
    void pressingBeyondAllFourRecedingPointsCannotReleaseTheBuriedFace() {
        for (double angle : List.of(-0.075, 0.075)) {
            var pair = toothPair();
            var a = pair.one;
            var b = pair.other;
            a.body.motion(BodyMotion.still(new WorldPoint(-0.975, 0, 0), Rotation.IDENTITY));
            press(pair, 100_000);
            var initial = pair.contact.hooks.iterator().next();
            initial.area = 0.01;
            var u = new ModelVector(0, 0.025, 0);
            var v = new ModelVector(0, 0, 0.025);
            initial.span = new Hook.Span(u, v, u, v);
            // The four points are 25 mm from the middle. With a 2.1 mm retreat they all
            // withdraw slightly, while the corner outside that small dent moves further in.
            var turn = Rotation.ofAxisAngle(0, 0, 1, angle);
            var centre = new WorldPoint(0.0229, 0.5, 0.5);
            var arm = turn.rotate(new ModelVector(1, 0.5, 0.5));
            a.body.motion(BodyMotion.still(centre.plus(arm.scaled(-1)), turn));
            a.look(a.body.motion());
            pair.look(new Marks(), 0);
            var solve = new PushSolve(new Mover[] {a, b});
            var giving = new Giving(new Materials(TABLE), BreakRules.ALL_BREAK);
            var patches = new Patches(giving, solve);
            patches.add(pair, RegionConfig.STEP);
            var hooks = new Hooks(giving);
            hooks.add(pair, solve, RegionConfig.STEP);
            var face = patches.list.stream().filter(p -> p.holder == a && p.face > 0.1).findFirst().orElseThrow();
            var old = pair.contact.hooks.iterator().next();
            assertTrue(Hooks.engaged(old, a.body, b.body, new Materials(TABLE)));
            hooks.worn(face, solve, 10);
            hooks.hook();
            HookMemory.read(pair.contact, HookMemory.write(pair.contact));
            var bite = pair.contact.hooks.iterator().next();
            assertTrue(Hooks.engaged(bite, a.body, b.body, new Materials(TABLE)),
                    "none of the four original points has cleared the plate");
            assertEquals(0, bite.clear);
            assertTrue(bite.area * bite.depth <= 0.00025 + 10.0 / 4e6 + 1e-12);
        }
    }

    @Test
    void aPivotingCornerDoesNotReleaseTheOppositeEmbeddedEdge() {
        var cells = LabHull.box("tooth", LabTables.block("voidcraft:hull_plating"), 1, 1, 1).with(TABLE);
        for (double angle : List.of(-0.075, 0.075)) {
            var a = new Mover(new EngineBody(BodyStart.hull(ONE, cells,
                    BodyMotion.still(new WorldPoint(-0.975, 0, 0), Rotation.IDENTITY)), TABLE), 0, Outside.NONE, false);
            var b = new Mover(new EngineBody(BodyStart.hull(TWO, cells,
                    BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY)), TABLE), 1, Outside.NONE, false);
            a.index = 0;
            b.index = 1;
            a.before[0] = 1;
            var caught = new LiveContact(contact.id, contact.answer);
            var pair = new Touching(a, b, caught);
            var giving = new Giving(new Materials(TABLE), BreakRules.ALL_BREAK);
            for (double turn : List.of(0.0, angle)) {
                Rotation rotation = Rotation.ofAxisAngle(0, 0, 1, turn);
                WorldPoint centre = new WorldPoint(turn == 0 ? 0.025 : 0.02499, 0.5, 0.5);
                WorldVector arm = rotation.rotate(new ModelVector(1, 0.5, 0.5));
                a.body.motion(BodyMotion.still(centre.plus(arm.scaled(-1)), rotation));
                a.look(a.body.motion());
                pair.look(new Marks(), 0);
                var solve = new PushSolve(new Mover[] {a, b});
                var patches = new Patches(giving, solve);
                patches.add(pair, RegionConfig.STEP);
                var hooks = new Hooks(giving);
                hooks.add(pair, solve, RegionConfig.STEP);
                var face = patches.list.stream().filter(p -> p.holder == a && p.face > 0.1).findFirst().orElseThrow();
                if (turn != 0) {
                    // The opposite edge has withdrawn about 21.6 mm of its 25 mm bite.
                    var old = caught.hooks.iterator().next();
                    assertTrue(Hooks.engaged(old, a.body, b.body, new Materials(TABLE)));
                }
                hooks.worn(face, solve, turn == 0 ? 100000 : 10);
                hooks.hook();
                if (turn != 0) {
                    HookMemory.read(caught, HookMemory.write(caught));
                    var bite = caught.hooks.iterator().next();
                    assertTrue(Hooks.engaged(bite, a.body, b.body, new Materials(TABLE)),
                            "the old edge has neither torn out nor slid free");
                    assertTrue(bite.area <= face.face + 1e-12,
                            "the newly pressed area cannot pull over the whole former footprint");
                    assertTrue(bite.slack > 0, "the advancing edge still has to retreat before it can pull");
                    assertTrue(bite.depth * bite.area <= 0.025 + 10 / 4e6 + 1e-12);
                }
            }
        }
    }

    @Test
    void tenJoulesCannotPayForTheWholeAdvanceOfAPivotingCorner() {
        var cells = LabHull.box("tooth", LabTables.block("voidcraft:hull_plating"), 1, 1, 1).with(TABLE);
        for (double angle : List.of(-0.2, 0.2)) {
            var a = new Mover(new EngineBody(BodyStart.hull(ONE, cells,
                    BodyMotion.still(new WorldPoint(-0.975, 0, 0), Rotation.IDENTITY)), TABLE), 0, Outside.NONE, false);
            var b = new Mover(new EngineBody(BodyStart.hull(TWO, cells,
                    BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY)), TABLE), 1, Outside.NONE, false);
            a.index = 0;
            b.index = 1;
            a.before[0] = 1;
            var caught = new LiveContact(contact.id, contact.answer);
            var pair = new Touching(a, b, caught);
            var giving = new Giving(new Materials(TABLE), BreakRules.ALL_BREAK);
            for (double turn : List.of(0.0, angle)) {
                Rotation rotation = Rotation.ofAxisAngle(0, 0, 1, turn);
                WorldPoint centre = new WorldPoint(turn == 0 ? 0.025 : 0.010, 0.5, 0.5);
                WorldVector arm = rotation.rotate(new ModelVector(1, 0.5, 0.5));
                a.body.motion(BodyMotion.still(centre.plus(arm.scaled(-1)), rotation));
                a.look(a.body.motion());
                pair.look(new Marks(), 0);
                var solve = new PushSolve(new Mover[] {a, b});
                var patches = new Patches(giving, solve);
                patches.add(pair, RegionConfig.STEP);
                var hooks = new Hooks(giving);
                hooks.add(pair, solve, RegionConfig.STEP);
                var face = patches.list.stream().filter(p -> p.holder == a && p.face > 0.1).findFirst().orElseThrow();
                hooks.worn(face, solve, turn == 0 ? 100000 : 10);
                hooks.hook();
                if (turn != 0) {
                    HookMemory.read(caught, HookMemory.write(caught));
                    var bite = caught.hooks.iterator().next();
                    assertTrue(bite.depth > 0.025);
                    assertTrue(bite.depth <= 0.025 + 10 / (4e6 * face.face) + 1e-12, "unpaid depth " + bite.depth);
                    assertTrue(bite.slack > 0, "the corner has to travel back before it can pull");
                    assertFalse(Hooks.engaged(bite, a.body, b.body, new Materials(TABLE)));
                }
            }
        }
    }

    @Test
    void aCornerStillOnTwoFacesAfterOneBlockBreaksKeepsBothBites() {
        HookList hooks = new HookList();
        Hook x = new Hook();
        x.first = new BlockCell(0, 0, 0);
        x.second = new BlockCell(5, 0, 0);
        x.depth = 0.2;
        x.area = 0.1;
        x.firstDrives = true;
        x.way = new double[] {1, 0, 0};
        Hook z = x.copy();
        z.first = new BlockCell(1, 0, 0);
        z.way = new double[] {0, 0, 1};
        hooks.add(x);
        hooks.add(z);
        hooks.lost(true, x.first, hook -> z.first);
        assertEquals(2, hooks.size());
    }

    @Test
    void aBackingPlateCannotReceiveTheSameBiteOnTwoPerpendicularFaces() {
        for (boolean turned : List.of(false, true)) {
            Rotation yaw = turned ? Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2) : Rotation.IDENTITY;
            Mover a = new Mover(box(ONE, WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO),
                    0, Outside.NONE, false);
            Mover b = new Mover(box(TWO, WorldPoint.ORIGIN, yaw, WorldVector.ZERO), 1, Outside.NONE, false);
            for (boolean firstX : List.of(false, true)) {
                LiveContact caught = new LiveContact(contact.id, contact.answer);
                Touching pair = new Touching(a, b, caught);
                Hook x = new Hook();
                x.first = new BlockCell(1, 2, 2);
                x.second = new BlockCell(3, 2, 2);
                x.depth = 0.1;
                x.area = 0.2;
                x.firstDrives = true;
                x.way = new double[] {1, 0, 0};
                Hook z = x.copy();
                z.way = new double[] {0, 0, 1};
                Hook incoming = x.copy();
                incoming.first = new BlockCell(2, 2, 2);
                incoming.firstDrives = false;
                incoming.depth = 0.3;
                incoming.area = 0.4;
                incoming.way = turned ? new double[] {0, 0, -1} : new double[] {-1, 0, 0};
                caught.hooks.add(firstX ? x : z);
                caught.hooks.add(firstX ? z : x);
                caught.hooks.add(incoming);
                Hooks.lost(List.of(pair), a, incoming.first);
                assertEquals(2, caught.hooks.size());
                assertEquals(0.3, x.depth);
                assertEquals(0.1, z.depth, "the other face must keep its own bite");
                assertEquals(0.6, x.area + z.area, 1e-12);
            }
        }
    }

    @Test
    void wearingTheNextPlateCannotDetachAStillPullingHookFromItsNeighbour() {
        Mover first = new Mover(box(ONE, new WorldPoint(1.01, 0, -4.99), Rotation.IDENTITY, WorldVector.ZERO),
                0, Outside.NONE, false);
        Mover second = new Mover(box(TWO, WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO),
                1, Outside.NONE, false);
        first.index = 0;
        second.index = 1;
        first.before[2] = 1;
        LiveContact caught = new LiveContact(contact.id, contact.answer);
        Hook old = new Hook();
        old.first = new BlockCell(0, 0, 4);
        old.second = new BlockCell(0, 0, 0);
        old.firstDrives = true;
        old.area = 0.04;
        old.depth = 0.2;
        old.way = new double[] {0, 0, 1};
        old.place = new double[] {0.02, 0.5, 5};
        old.deepest = new double[] {0.98, 0.5, 0};
        caught.hooks.add(old);
        Giving giving = new Giving(new Materials(TABLE), new BreakRules(new TreeMap<>(), new TreeMap<>(), Map.of()));
        PushSolve solve = new PushSolve(new Mover[] {first, second});
        Touching pair = new Touching(first, second, caught);
        pair.look(new Marks(), 0);
        Patches patches = new Patches(giving, solve);
        patches.add(pair, RegionConfig.STEP);
        Hooks hooks = new Hooks(giving);
        hooks.add(pair, solve, RegionConfig.STEP);
        assertEquals(4, hooks.pulls.size());
        Patches.Patch onNext = patches.list.stream().filter(p -> p.holder == first
                ? p.holderX == 0 && p.holderY == 0 && p.giver.x == 1 && p.giver.y == 0
                : p.giver.x == 0 && p.giver.y == 0 && p.holderX == 1 && p.holderY == 0).findFirst().orElseThrow();
        hooks.worn(onNext, solve, 100);
        hooks.hook();
        assertEquals(2, caught.hooks.size(), "two worn plates, neither torn nor withdrawn");
        assertEquals(new BlockCell(0, 0, 0), old.second);
        assertEquals(0.2, old.depth);
    }

    @Test
    void aNewBiteAcrossAGapDoesNotInheritWorkFromTheMissingPlate() {
        Mover first = new Mover(box(ONE, new WorldPoint(1.01, 0, -4.99), Rotation.IDENTITY, WorldVector.ZERO),
                0, Outside.NONE, false);
        Mover second = new Mover(box(TWO, WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO),
                1, Outside.NONE, false);
        first.index = 0;
        second.index = 1;
        first.before[2] = 1;
        LiveContact caught = new LiveContact(contact.id, contact.answer);
        Hook old = new Hook();
        old.first = new BlockCell(0, 0, 4);
        old.second = null;
        old.firstDrives = true;
        old.area = 1;
        old.taken = 20_000;
        old.depth = 0.2;
        old.way = new double[] {0, 0, 1};
        old.place = new double[] {0.02, 0.5, 5};
        old.deepest = new double[] {0.98, 0.5, 0};
        caught.hooks.add(old);
        Giving giving = new Giving(new Materials(TABLE), new BreakRules(new TreeMap<>(), new TreeMap<>(), Map.of()));
        PushSolve solve = new PushSolve(new Mover[] {first, second});
        Touching pair = new Touching(first, second, caught);
        pair.look(new Marks(), 0);
        Patches patches = new Patches(giving, solve);
        patches.add(pair, RegionConfig.STEP);
        Hooks hooks = new Hooks(giving);
        hooks.add(pair, solve, RegionConfig.STEP);
        assertTrue(hooks.pulls.isEmpty());
        Patches.Patch onNext = patches.list.stream().filter(p -> p.holder == first
                ? p.holderX == 0 && p.holderY == 0 && p.giver.x == 1 && p.giver.y == 0
                : p.giver.x == 0 && p.giver.y == 0 && p.holderX == 1 && p.holderY == 0).findFirst().orElseThrow();
        onNext.face = 0.01;
        hooks.worn(onNext, solve, 100);
        hooks.hook();
        Hook bite = caught.hooks.stream().filter(Hook::holds).findFirst().orElseThrow();
        assertEquals(0, bite.taken, "the old plate already paid those joules");
        assertEquals(0.01, bite.area);
        assertEquals(100 / (giving.materials.push[onNext.giver.row] * onNext.face), bite.depth);
        Hooks next = new Hooks(giving);
        next.add(pair, new PushSolve(new Mover[] {first, second}), RegionConfig.STEP);
        assertEquals(4, next.pulls.size());
    }

    @Test
    void aHookCannotKeepItsDepthAfterLosingOneEndAndSlidingClear() {
        Mover first = new Mover(box(ONE, new WorldPoint(0.3, 0, -5), Rotation.IDENTITY, WorldVector.ZERO),
                0, Outside.NONE, false);
        Mover second = new Mover(box(TWO, WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO),
                1, Outside.NONE, false);
        LiveContact caught = new LiveContact(contact.id, contact.answer);
        Hook hook = new Hook();
        hook.first = new BlockCell(0, 0, 4);
        hook.firstDrives = true;
        hook.area = 1;
        hook.depth = 0.1;
        hook.way = new double[] {0, 0, 1};
        hook.place = new double[] {0.5, 0.5, 5};
        hook.deepest = new double[] {0.5, 0.5, 0};
        caught.hooks.add(hook);
        Hooks hooks = new Hooks(new Giving(new Materials(TABLE), new BreakRules(
                new TreeMap<>(), new TreeMap<>(), Map.of())));
        hooks.add(new Touching(first, second, caught), new PushSolve(new Mover[] {first, second}), RegionConfig.STEP);
        assertTrue(caught.hooks.isEmpty());
    }

    @Test
    void aSlidingToothMeasuresWithdrawalInTheFrameOfItsFace() {
        Mover first = new Mover(box(ONE, new WorldPoint(0.2, 0, -5), Rotation.IDENTITY, WorldVector.ZERO),
                0, Outside.NONE, false);
        Mover second = new Mover(box(TWO, WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO),
                1, Outside.NONE, false);
        first.index = 0;
        second.index = 1;
        LiveContact caught = new LiveContact(contact.id, contact.answer);
        Hook hook = new Hook();
        hook.first = new BlockCell(0, 0, 4);
        hook.second = new BlockCell(0, 0, 0);
        hook.firstDrives = true;
        hook.area = 1;
        hook.depth = 0.225;
        hook.way = new double[] {0, 0, 1};
        hook.place = new double[] {0.5, 0.5, 5};
        hook.deepest = new double[] {0.5, 0.5, 0};
        caught.hooks.add(hook);
        Hooks hooks = new Hooks(new Giving(new Materials(TABLE), new BreakRules(
                new TreeMap<>(), new TreeMap<>(), Map.of())));
        PushSolve solve = new PushSolve(new Mover[] {first, second});
        hooks.add(new Touching(first, second, caught), solve, RegionConfig.STEP);
        // The face moved 20 cm right of the caught plate. It spins around -Y.
        // Its middle advances at 0.1 m/s, but at the old bite it withdraws at 0.1 m/s.
        first.before[4] = -1;
        first.before[2] = 0.1 - (0.7 - first.centre[0]);
        double withdrawal = 0;
        for (int n = 0; n < 4; n++) {
            withdrawal -= solve.apart(n, first.before, second.before)[2] / 4;
            for (int axis = 0; axis < 3; axis++) {
                assertEquals(first.centre[axis] + solve.armOne[3 * n + axis],
                        second.centre[axis] + solve.armTwo[3 * n + axis], 1e-12);
            }
        }
        assertEquals(0.1, withdrawal, 1e-12);
    }

    @Test
    void aToothMovingBackIntoTheBiteCanBrakeForTheWholeStep() {
        Mover first = new Mover(box(ONE, new WorldPoint(0.224, 0, -5), Rotation.IDENTITY, WorldVector.ZERO),
                0, Outside.NONE, false);
        Mover second = new Mover(box(TWO, WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO),
                1, Outside.NONE, false);
        first.index = 0;
        second.index = 1;
        LiveContact caught = new LiveContact(contact.id, contact.answer);
        Hook hook = new Hook();
        hook.first = new BlockCell(0, 0, 4);
        hook.second = new BlockCell(0, 0, 0);
        hook.firstDrives = true;
        hook.area = 1;
        hook.depth = 0.225;
        hook.way = new double[] {0, 0, 1};
        hook.place = new double[] {0.5, 0.5, 5};
        hook.deepest = new double[] {0.5, 0.5, 0};
        caught.hooks.add(hook);
        Hooks hooks = new Hooks(new Giving(new Materials(TABLE), new BreakRules(
                new TreeMap<>(), new TreeMap<>(), Map.of())));
        PushSolve solve = new PushSolve(new Mover[] {first, second});
        hooks.add(new Touching(first, second, caught), solve, RegionConfig.STEP);
        double full = solve.most[0];
        assertTrue(full > 0);
        // One millimetre from the rim. Heading back into the plate or across the
        // chord, the point has at least 21 mm to go. Heading out it has just 1.
        first.before[0] = first.after[0] = -1;
        hooks.limit(solve);
        assertEquals(full, solve.most[0], 1e-7);
        first.before[0] = first.after[0] = 0;
        first.before[1] = first.after[1] = 1;
        hooks.limit(solve);
        assertEquals(full, solve.most[0], 1e-7);
        first.before[1] = first.after[1] = 0;
        first.before[0] = first.after[0] = 1;
        hooks.limit(solve);
        assertEquals(full * 0.001 / RegionConfig.STEP, solve.most[0], 1e-7);
    }

    @Test
    void identicalSpinOnDifferentAxesNeedsTheRestOfTheFreeTurn() {
        // The two free angular accelerations about Y start at -0.8 and +0.6 rad/s².
        // At a one-metre X arm that difference appears in the Z velocity.
        double dt = RegionConfig.STEP;
        WorldVector spin = new WorldVector(1, 0, 1);
        Mover[] pair = new Mover[2];
        double missing = 0;
        for (int i = 0; i < pair.length; i++) {
            var armor = LabTables.block("voidcraft:capital_armor");
            var hull = i == 0 ? LabHull.box("rod", armor, 1, 1, 3) : LabHull.box("plate", armor, 4, 4, 2);
            var motion = new BodyMotion(WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO, spin);
            var body = new EngineBody(BodyStart.hull(i == 0 ? ONE : TWO, hull.with(TABLE), motion), TABLE);
            Mover mover = new Mover(body, i, Outside.NONE, false);
            mover.index = i;
            pair[i] = mover;
            mover.free = new FreeMotion(motion, body.mass(), dt, Outside.NONE, true);
            Mover.put(mover.before, WorldVector.ZERO, spin);
            BodyMotion halfway = new FreeMotion(motion, body.mass(), dt / 2, Outside.NONE, true).finish();
            mover.look(halfway);
            missing += (i == 0 ? 1 : -1) * (halfway.spin().y() - mover.free.finish().spin().y());
        }
        var solve = new PushSolve(pair);
        int sample = solve.patch(0, 1, 0, 0, 1, 1000);
        solve.arm(solve.armOne, sample, 1, 0, 0);
        solve.arm(solve.armTwo, sample, 1, 0, 0);
        Hooks.turning(solve, sample, pair[0], solve.armOne, dt / 2);
        Hooks.turning(solve, sample, pair[1], solve.armTwo, -dt / 2);
        assertEquals(1.4 * dt / 2, missing, 1e-5);
        assertEquals(missing, solve.lead[2], 1e-10);
    }

    @Test
    void aTwistCanPullTheEdgesClearOfTheBite() {
        // Leave a gap between the faces to isolate the hooks from further crushing at the edges.
        LabHull hull = LabHull.box("plate", LabTables.block("voidcraft:hull_plating"), 1, 1, 1);
        EngineBody first = new EngineBody(BodyStart.hull(ONE, hull.with(TABLE),
                new BodyMotion(new WorldPoint(0, 0, -1.01), Rotation.IDENTITY, WorldVector.ZERO,
                        new WorldVector(0, 0, 20))), TABLE);
        EngineBody second = new EngineBody(BodyStart.hull(TWO, hull.with(TABLE),
                new BodyMotion(WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO,
                        new WorldVector(0, 0, -20))), TABLE);
        LiveContact caught = new LiveContact(contact.id, contact.answer);
        Hook hook = new Hook();
        hook.first = new BlockCell(0, 0, 0);
        hook.second = hook.first;
        hook.firstDrives = true;
        hook.area = 1;
        hook.depth = 0.225;
        hook.way = new double[] {0, 0, 1};
        hook.place = new double[] {0.5, 0.5, 1};
        hook.deepest = new double[] {0.5, 0.5, -0.01};
        caught.hooks.add(hook);
        RegionSolver next = solver();
        next.book.keep(caught);
        List<EngineBody> after = run(next, List.of(first, second), 1, 6);
        // The .225 m bite has run out after the samples at radius sqrt(1/6)
        // turn through 2 asin(.225 / (2 r)). Even along the arc this takes under 42 kJ.
        double spin = after.get(0).motion().spin().z();
        double work = 1000.0 / 6 * (400 - spin * spin);
        assertTrue(work > 30_000 && work < 42_000, "work against twisting " + work);
        assertTrue(spin > 10);
    }

    @Test
    void aSlackTowCannotPayForAnotherShipsImpact() {
        BodyId third = new BodyId(3);
        LabHull beam = LabHull.box("beam", LabTables.block("voidcraft:capital_armor"), 33, 1, 2);
        LabHull post = LabHull.box("post", LabTables.block("voidcraft:hull_plating"), 1, 1, 170);
        WorldVector speed = new WorldVector(0, 0, 80);
        EngineBody first = new EngineBody(BodyStart.hull(ONE, beam.with(TABLE),
                new BodyMotion(new WorldPoint(-16, 0, -2.01), Rotation.IDENTITY, speed, WorldVector.ZERO)), TABLE);
        EngineBody second = new EngineBody(new BodyStart(TWO, BodyKind.FIXED, post.with(TABLE),
                BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY), List.of(), List.of()), TABLE);
        EngineBody barge = new EngineBody(BodyStart.hull(third, beam.with(TABLE),
                new BodyMotion(new WorldPoint(-16, 0, -100), Rotation.IDENTITY,
                        speed.scaled(-1), WorldVector.ZERO)), TABLE);
        BlockCell end = new BlockCell(0, 0, 0);
        ModelPoint middle = new ModelPoint(0.5, 0.5, 0.5);
        Joint slack = Joint.tow(new Joint.Anchor(ONE, end, middle), new Joint.Anchor(third, end, middle), 500, 1e6);
        RegionSolver next = solver();
        LiveContact past = new LiveContact(next.book.next(1, 3), contact.answer);
        past.quiet = 1;
        past.hit = 400e6;
        next.book.keep(past);
        BreakRules rules = new BreakRules(new TreeMap<>(), new TreeMap<>(), Map.of());
        List<EngineBody> all = List.of(first, second, barge);
        for (long tick = 1; tick <= 15; tick++) {
            RegionSolver.Outcome after = next.step(new RegionSolver.Input(tick, all, Map.of(), Set.of(),
                    Map.of(), Map.of(), Set.of(), Set.of(), 3, rules, false, List.of(), List.of(slack)));
            assertEquals(-80.0, after.bodies().get(third).motion().velocity().z(), 1e-9, "step " + tick);
            for (Change change : after.changes()) {
                if (change instanceof Change.Split split && split.parent().equals(ONE)) {
                    assertEquals(TWO, split.brokenBy().orElseThrow());
                    return;
                }
            }
            all = List.copyOf(after.bodies().values());
        }
        throw new AssertionError("the beam did not snap across the post");
    }

    @Test
    void twoTeethShareTheLastWorkOfOnePlate() {
        EngineBody teeth = new EngineBody(BodyStart.hull(ONE,
                LabHull.box("teeth", LabTables.block("voidcraft:capital_armor"), 2, 1, 1).with(TABLE),
                new BodyMotion(new WorldPoint(-0.5, 0, -1), Rotation.IDENTITY,
                        new WorldVector(0, 0, -10), WorldVector.ZERO)), TABLE);
        EngineBody plate = new EngineBody(BodyStart.hull(TWO,
                LabHull.box("plate", LabTables.block("voidcraft:hull_plating"), 1, 1, 1).with(TABLE),
                new BodyMotion(WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO, WorldVector.ZERO)), TABLE);
        plate.damage(0, 0, 0, 0.9999, 0);
        LiveContact caught = twoTeeth();
        RegionSolver next = solver();
        next.book.keep(caught);
        BreakRules rules = new BreakRules(new TreeMap<>(), new TreeMap<>(), Map.of());
        RegionSolver.Outcome after = next.step(new RegionSolver.Input(1, List.of(teeth, plate), Map.of(), Set.of(),
                Map.of(), Map.of(), Set.of(), Set.of(), 2, rules, false, List.of(), List.of()));
        // Both teeth pull through the same distance until the plate's last 0.01% of 4 MJ is spent.
        assertEquals(400, after.groups().get(0).ledger().spent(EnergyLine.TEARING), 1);
        assertEquals(1, after.bodies().size());
    }

    @Test
    void aPlateCanOnlySpendItsLastWorkOnceWhilePressedAndPulled() {
        EngineBody teeth = new EngineBody(BodyStart.hull(ONE,
                LabHull.box("teeth", LabTables.block("voidcraft:capital_armor"), 2, 1, 1).with(TABLE),
                new BodyMotion(new WorldPoint(-0.5, 0, -1), Rotation.IDENTITY,
                        new WorldVector(0, 0, -10), WorldVector.ZERO)), TABLE);
        EngineBody plate = new EngineBody(BodyStart.hull(TWO,
                LabHull.box("plate", LabTables.block("voidcraft:hull_plating"), 1, 1, 1).with(TABLE),
                new BodyMotion(WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO, WorldVector.ZERO)), TABLE);
        plate.damage(0, 0, 0, 0.9999, 0);
        EngineBody ram = new EngineBody(BodyStart.hull(new BodyId(3),
                LabHull.box("ram", LabTables.block("voidcraft:capital_armor"), 1, 1, 1).with(TABLE),
                new BodyMotion(new WorldPoint(0, 0, 1), Rotation.IDENTITY,
                        new WorldVector(0, 0, -3), WorldVector.ZERO)), TABLE);
        LiveContact caught = twoTeeth();
        RegionSolver next = solver();
        next.book.keep(caught);
        BreakRules rules = new BreakRules(new TreeMap<>(), new TreeMap<>(), Map.of());
        RegionSolver.Outcome after = next.step(new RegionSolver.Input(1, List.of(teeth, plate, ram), Map.of(),
                Set.of(), Map.of(), Map.of(), Set.of(), Set.of(), 3, rules, false, List.of(), List.of()));
        // One remaining 0.01% share of a 4 MJ plate, including both the teeth and the ram.
        double crushing = after.groups().stream().mapToDouble(group -> group.ledger().spent(EnergyLine.CRUSHING)).sum();
        double tearing = after.groups().stream().mapToDouble(group -> group.ledger().spent(EnergyLine.TEARING)).sum();
        assertEquals(2, after.groups().stream().flatMap(group -> group.patches().stream())
                .filter(patch -> patch.work() > 0).map(ContactPatch::contact).distinct().count());
        assertEquals(400, crushing + tearing, 1, () -> crushing + " crushed and " + tearing + " torn");
        assertEquals(2, after.bodies().size());
    }

    @Test
    void aCrushedBlockCannotSpendTheWorkThatItsBackingPlateHasAlreadyTornAway() {
        EngineBody teeth = new EngineBody(BodyStart.hull(ONE,
                LabHull.box("teeth", LabTables.block("voidcraft:capital_armor"), 2, 1, 1).with(TABLE),
                new BodyMotion(new WorldPoint(-0.5, 0, -1), Rotation.IDENTITY,
                        new WorldVector(0, 0, -10), WorldVector.ZERO)), TABLE);
        EngineBody plate = new EngineBody(BodyStart.hull(TWO,
                LabHull.box("plate", LabTables.block("voidcraft:hull_plating"), 1, 1, 2).with(TABLE),
                new BodyMotion(WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO, WorldVector.ZERO)), TABLE);
        plate.damage(0, 0, 0, 0.9999, 0);
        plate.damage(0, 0, 1, 0.99999, 0);
        EngineBody ram = new EngineBody(BodyStart.hull(new BodyId(3),
                LabHull.box("ram", LabTables.block("voidcraft:capital_armor"), 1, 1, 1).with(TABLE),
                new BodyMotion(new WorldPoint(0, 0, 2), Rotation.IDENTITY,
                        new WorldVector(0, 0, -6), WorldVector.ZERO)), TABLE);
        LiveContact caught = twoTeeth();
        RegionSolver next = solver();
        next.book.keep(caught);
        BreakRules rules = new BreakRules(new TreeMap<>(), new TreeMap<>(), Map.of());
        RegionSolver.Outcome after = next.step(new RegionSolver.Input(1, List.of(teeth, plate, ram), Map.of(),
                Set.of(), Map.of(), Map.of(), Set.of(), Set.of(), 3, rules, false, List.of(), List.of()));
        // The ram reaches the rear plate after using the last 40 J of the front one.
        double crushing = after.groups().stream().mapToDouble(group -> group.ledger().spent(EnergyLine.CRUSHING)).sum();
        double tearing = after.groups().stream().mapToDouble(group -> group.ledger().spent(EnergyLine.TEARING)).sum();
        assertTrue(crushing > 40, "the front alone took the load");
        assertEquals(440, crushing + tearing, 1, () -> crushing + " crushed and " + tearing + " torn");
    }

    @Test
    void theSameBackingPlateCannotBeSpentFromBothSides() {
        EngineBody plate = new EngineBody(BodyStart.hull(TWO,
                LabHull.box("plate", LabTables.block("voidcraft:hull_plating"), 1, 1, 3).with(TABLE),
                BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY)), TABLE);
        for (int z = 0; z < 3; z++) {
            plate.damage(0, 0, z, 0.9999, 0);
        }
        var ram = LabHull.box("ram", LabTables.block("voidcraft:capital_armor"), 1, 1, 1).with(TABLE);
        EngineBody a = new EngineBody(BodyStart.hull(ONE, ram,
                new BodyMotion(new WorldPoint(0, 0, -1), Rotation.IDENTITY,
                        new WorldVector(0, 0, 6), WorldVector.ZERO)), TABLE);
        EngineBody b = new EngineBody(BodyStart.hull(new BodyId(3), ram,
                new BodyMotion(new WorldPoint(0, 0, 3), Rotation.IDENTITY,
                        new WorldVector(0, 0, -6), WorldVector.ZERO)), TABLE);
        BreakRules rules = new BreakRules(new TreeMap<>(), new TreeMap<>(), Map.of());
        RegionSolver.Outcome after = solver().step(new RegionSolver.Input(1, List.of(a, plate, b), Map.of(),
                Set.of(), Map.of(), Map.of(), Set.of(), Set.of(), 3, rules, false, List.of(), List.of()));
        double crushing = after.groups().stream().mapToDouble(group -> group.ledger().spent(EnergyLine.CRUSHING)).sum();
        double tearing = after.groups().stream().mapToDouble(group -> group.ledger().spent(EnergyLine.TEARING)).sum();
        assertTrue(crushing + tearing > 800, "both rams reach the same middle plate");
        assertTrue(crushing + tearing <= 1201, () -> crushing + " crushed and " + tearing + " torn");
    }

    private LiveContact twoTeeth() {
        LiveContact caught = new LiveContact(contact.id, contact.answer);
        for (int x = 0; x < 2; x++) {
            Hook hook = new Hook();
            hook.first = new BlockCell(x, 0, 0);
            hook.second = new BlockCell(0, 0, 0);
            hook.firstDrives = true;
            hook.area = 0.5;
            hook.depth = 0.2;
            hook.way = new double[] {0, 0, 1};
            hook.place = new double[] {0.75 + 0.5 * x, 0.5, 1};
            hook.deepest = new double[] {0.25 + 0.5 * x, 0.5, 0};
            caught.hooks.add(hook);
        }
        return caught;
    }

    @Test
    void theToothGoingFurtherInCannotSpendThePlateThatTheOtherPullsOn() {
        EngineBody teeth = new EngineBody(BodyStart.hull(ONE,
                LabHull.box("teeth", LabTables.block("voidcraft:capital_armor"), 2, 1, 1).with(TABLE),
                BodyMotion.still(new WorldPoint(-0.5, 0, -1), Rotation.IDENTITY)), TABLE);
        EngineBody plate = new EngineBody(BodyStart.hull(TWO,
                LabHull.box("plate", LabTables.block("voidcraft:hull_plating"), 1, 1, 1).with(TABLE),
                BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY)), TABLE);
        plate.damage(0, 0, 0, 0.9999, 0);
        Mover one = new Mover(teeth, 0, Outside.NONE, false);
        Mover two = new Mover(plate, 1, Outside.NONE, false);
        one.index = 0;
        two.index = 1;
        Mover[] movers = {one, two};
        Hooks hooks = new Hooks(new Giving(new Materials(TABLE), new BreakRules(
                new TreeMap<>(), new TreeMap<>(), Map.of())));
        PushSolve solve = new PushSolve(movers);
        hooks.add(new Touching(one, two, twoTeeth()), solve, RegionConfig.STEP);
        // Turning about Y sends the two teeth in opposite directions, both slipping sideways.
        one.before[4] = 20;
        double[] inertia = {1e8, 0, 0, 0, 1e8, 0, 0, 0, 1e8};
        double[] inverse = {1e-8, 0, 0, 0, 1e-8, 0, 0, 0, 1e-8};
        for (Mover mover : movers) {
            solve.body(mover.index, 1e8, inertia, mover.before, new double[9], new double[9], mover.before);
        }
        solve.solve(movers, new double[] {1e8, 1e8}, new double[][] {inverse, inverse});
        hooks.limit(solve);
        hooks.hold(solve);
        double left = 0;
        int in = 0;
        for (Hooks.Pull pull : hooks.pulls) {
            if (solve.closing(pull.number) < -PushSolve.SOFT) {
                assertEquals(0, solve.mostSlide[pull.number]);
                assertEquals(0, solve.push[pull.number]);
                in++;
            } else {
                left += pull.work(solve) * solve.most[pull.number];
            }
        }
        assertEquals(4, in);
        assertEquals(400, left, 1);
    }

    private Hook onlyTooth() {
        var caught = new LiveContact(contact.id, contact.answer);
        Hook hook = new Hook();
        hook.first = new BlockCell(2, 2, 4);
        hook.second = new BlockCell(2, 2, 0);
        hook.firstDrives = true;
        hook.area = 0.01;
        hook.depth = 0.05;
        hook.way = new double[] {0, 0, 1};
        hook.place = new double[] {2.5, 2.5, 5};
        hook.deepest = new double[] {2.5, 2.5, 0};
        hook.span = new Hook.Span(ModelVector.ZERO, ModelVector.ZERO, ModelVector.ZERO, ModelVector.ZERO);
        caught.hooks.add(hook);
        solver = solver();
        solver.book.keep(caught);
        return hook;
    }

    private boolean reportedAt(double z) {
        var first = box(ONE, new WorldPoint(0, 0, z), Rotation.IDENTITY, WorldVector.ZERO);
        var second = box(TWO, WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO);
        return solver.hooked(Map.of(ONE, first, TWO, second)).contains(contact.id);
    }

    @Test
    void slidingPastAnEdgeWithOnlySlackTeethDoesNotReportAnImpact() {
        Hook tooth = onlyTooth();
        tooth.first = new BlockCell(0, 2, 4);
        tooth.second = new BlockCell(4, 2, 0);
        tooth.place[0] = 0.001;
        tooth.deepest[0] = 4.999;
        tooth.uniform(0.001);
        var first = box(ONE, new WorldPoint(5.01, 0, -4.999), Rotation.IDENTITY, new WorldVector(0.1, 0, 0));
        var second = box(TWO, WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO);
        var out = solver.step(new RegionSolver.Input(1, List.of(first, second), Map.of(), Set.of(), Map.of(),
                Map.of(), Set.of(), Set.of(), 2, BreakRules.ALL_BREAK, false, List.of(), List.of()));
        assertTrue(solver.hooked(out.bodies()).isEmpty());
        assertTrue(out.fromContacts().getOrDefault(ONE, List.of()).isEmpty(), out.fromContacts()::toString);
        assertTrue(out.fromContacts().getOrDefault(TWO, List.of()).isEmpty(), out.fromContacts()::toString);
    }

    @Test
    void aToothClearAtTheEndOfTheLastPartIsNotAHeldPair() {
        Hook tooth = onlyTooth();
        assertTrue(reportedAt(-5.049));
        assertFalse(reportedAt(-5.051));
        assertEquals(0, tooth.clear, "reading the result may not mutate contact memory");
    }

    @Test
    void aSmallToothCanRunOutOfWorkBeforeThePlateFails() {
        Hook tooth = onlyTooth();
        tooth.taken = 15999;
        assertTrue(reportedAt(-5));
        tooth.taken = 16000;
        assertFalse(reportedAt(-5));
    }

    @Test
    void teethStillBehindTheirGapDoNotHoldTwoBodiesTogether() {
        Hook tooth = onlyTooth();
        tooth.uniform(0.001);
        assertFalse(reportedAt(-4.999));
        assertTrue(reportedAt(-5.01));
        assertEquals(0.001, tooth.slack);
    }

    @Test
    void oneRemainingPointCanUseTheRemainingWorkOfTheHook() {
        EngineBody plate = new EngineBody(new BodyStart(TWO, BodyKind.FIXED,
                LabHull.box("wall", LabTables.block("voidcraft:hull_plating"), 5, 5, 5).with(TABLE),
                BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY), List.of(), List.of()), TABLE);
        Mover a = new Mover(box(ONE, new WorldPoint(0, 0, -5), Rotation.IDENTITY, WorldVector.ZERO),
                0, Outside.NONE, false);
        Mover b = new Mover(plate, 1, Outside.NONE, false);
        a.index = 0;
        b.index = 1;
        Mover[] movers = {a, b};
        LiveContact caught = new LiveContact(contact.id, contact.answer);
        Hook hook = new Hook();
        hook.first = new BlockCell(2, 2, 4);
        hook.second = new BlockCell(2, 2, 0);
        hook.firstDrives = true;
        hook.area = 1;
        hook.depth = 0.25;
        hook.way = new double[] {0, 0, 1};
        hook.place = new double[] {2.5, 2.5, 5};
        hook.deepest = new double[] {2.5, 2.5, 0};
        hook.clear = 14;
        hook.taken = 1599900;
        hook.span = new Hook.Span(ModelVector.ZERO, ModelVector.ZERO, ModelVector.ZERO, ModelVector.ZERO);
        caught.hooks.add(hook);
        Hooks hooks = new Hooks(new Giving(new Materials(TABLE), new BreakRules(
                new TreeMap<>(), new TreeMap<>(), Map.of())));
        PushSolve solve = new PushSolve(movers);
        hooks.add(new Touching(a, b, caught), solve, RegionConfig.STEP);
        assertEquals(1, hooks.pulls.size());
        a.before[2] = -1;
        double[] inertia = {1e8, 0, 0, 0, 1e8, 0, 0, 0, 1e8};
        double[] inverse = {1e-8, 0, 0, 0, 1e-8, 0, 0, 0, 1e-8};
        solve.body(0, 1e8, inertia, a.before, new double[9], new double[9], a.before);
        solve.solve(movers, new double[] {1e8, 0}, new double[][] {inverse, null});
        hooks.limit(solve);
        Hooks.Pull pull = hooks.pulls.get(0);
        // Only one point can spend the final 100 J. Its own shear limit is 750 N s.
        assertEquals(100.0, pull.work(solve) * solve.most[pull.number], 1e-6);
    }

    @Test
    void eachCornerClosesOnlyItsOwnGapAcrossATurnAndARestart() {
        Mover a = new Mover(box(ONE, new WorldPoint(0, 0, -5), Rotation.IDENTITY, WorldVector.ZERO),
                0, Outside.NONE, false);
        Mover b = new Mover(box(TWO, WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO),
                1, Outside.NONE, false);
        a.index = 0;
        b.index = 1;
        var caught = new LiveContact(contact.id, contact.answer);
        Hook hook = new Hook();
        hook.first = new BlockCell(2, 2, 4);
        hook.second = new BlockCell(2, 2, 0);
        hook.firstDrives = true;
        hook.area = 1;
        hook.depth = 0.1096;
        hook.slack = 0.0004;
        hook.way = new double[] {0, 0, 1};
        hook.place = new double[] {2.5, 2.5, 5};
        hook.deepest = new double[] {2.5, 2.5, 0};
        caught.hooks.add(hook);
        // Remember both face axes from before the relative turn.
        double arm = Math.sqrt(1.0 / 12);
        ModelVector u = new ModelVector(arm, 0, 0);
        ModelVector v = new ModelVector(0, arm, 0);
        hook.span = new Hook.Span(u, v, u, v);
        var turn = Turn.about(0, 1, 0, Math.toDegrees(0.001));
        var centre = new WorldPoint(2.5, 2.5, 0.0002);
        a.body.motion(BodyMotion.still(centre.plus(turn.rotate(new ModelVector(-2.5, -2.5, -5))), turn));
        a.look(a.body.motion());
        for (int pass = 0; pass < 2; pass++) {
            var hooks = new Hooks(new Giving(new Materials(TABLE), BreakRules.ALL_BREAK));
            var solve = new PushSolve(new Mover[] {a, b});
            hooks.add(new Touching(a, b, caught), solve, RegionConfig.STEP);
            assertEquals(4, hooks.pulls.size());
            assertEquals(2, hooks.pulls.stream().filter(pull -> pull.slack > 0.0001).count());
            var saved = HookMemory.write(caught);
            HookMemory.read(caught, saved);
            assertEquals(saved, HookMemory.write(caught));
            // Returning to parallel cannot give the two already engaged corners another free gap.
            a.body.motion(BodyMotion.still(new WorldPoint(0, 0, -4.9998), Rotation.IDENTITY));
            a.look(a.body.motion());
        }
    }

    @Test
    void crossingSlackCannotAlternateBetweenNoGripAndAFullStop() {
        Mover a = new Mover(box(ONE, new WorldPoint(0, 0, -4.999), Rotation.IDENTITY, WorldVector.ZERO),
                0, Outside.NONE, false);
        Mover b = new Mover(box(TWO, WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO),
                1, Outside.NONE, false);
        a.index = 0;
        b.index = 1;
        Mover[] movers = {a, b};
        LiveContact caught = new LiveContact(contact.id, contact.answer);
        Hook hook = new Hook();
        hook.first = new BlockCell(2, 2, 4);
        hook.second = new BlockCell(2, 2, 0);
        hook.firstDrives = true;
        hook.area = 1;
        hook.depth = 0.25;
        hook.slack = 0.001;
        hook.way = new double[] {0, 0, 1};
        hook.place = new double[] {2.5, 2.5, 5};
        hook.deepest = new double[] {2.5, 2.5, 0};
        caught.hooks.add(hook);
        Hooks hooks = new Hooks(new Giving(new Materials(TABLE), BreakRules.ALL_BREAK));
        PushSolve solve = new PushSolve(movers);
        hooks.add(new Touching(a, b, caught), solve, RegionConfig.STEP);
        assertEquals(4, hooks.pulls.size());
        // Free travel is 1.5 mm. An immediate full stop would travel 0.75 mm and never engage.
        a.before[2] = -0.09;
        double moment = 1000.0 / 6;
        double[] inertia = {moment, 0, 0, 0, moment, 0, 0, 0, moment};
        double[] inverse = {0.006, 0, 0, 0, 0.006, 0, 0, 0, 0.006};
        for (int round = 0; round < 17; round++) {
            solve.body(0, 1000, inertia, a.before, new double[9], new double[9], round == 0 ? a.before : a.after);
            solve.body(1, 1000, inertia, b.before, new double[9], new double[9], round == 0 ? b.before : b.after);
            if (round > 0) {
                hooks.hold(solve);
            }
            solve.solve(movers, new double[] {1000, 1000}, new double[][] {inverse, inverse});
            boolean changed = hooks.limit(solve);
            if (round >= 15) {
                double separation = 0.5 * (0.09 + b.after[2] - a.after[2]);
                double allowed = 180000 * Math.max(0, RegionConfig.STEP - 0.001 / separation);
                double total = 0;
                for (var pull : hooks.pulls) {
                    total += solve.push[pull.number];
                }
                assertTrue(total > 0, "the buried points crossed their slack gap");
                assertEquals(allowed, total, 0.001);
                assertFalse(changed);
            }
        }
    }

    @Test
    void aSlippingCornerStopsPullingAtTheTransitionIntoClosure() {
        EngineBody plate = new EngineBody(new BodyStart(TWO, BodyKind.FIXED,
                LabHull.box("wall", LabTables.block("voidcraft:hull_plating"), 5, 5, 5).with(TABLE),
                BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY), List.of(), List.of()), TABLE);
        Mover a = new Mover(box(ONE, new WorldPoint(0, 0, -5), Rotation.IDENTITY, WorldVector.ZERO),
                0, Outside.NONE, false);
        Mover b = new Mover(plate, 1, Outside.NONE, false);
        a.index = 0;
        b.index = 1;
        Mover[] movers = {a, b};
        LiveContact caught = new LiveContact(contact.id, contact.answer);
        Hook hook = new Hook();
        hook.first = new BlockCell(2, 2, 4);
        hook.second = new BlockCell(2, 2, 0);
        hook.firstDrives = true;
        hook.area = 1;
        hook.depth = 0.25;
        hook.way = new double[] {0, 0, 1};
        hook.place = new double[] {2.5, 2.5, 5};
        hook.deepest = new double[] {2.5, 2.5, 0};
        hook.clear = 14;
        hook.span = new Hook.Span(ModelVector.ZERO, ModelVector.ZERO, ModelVector.ZERO, ModelVector.ZERO);
        caught.hooks.add(hook);
        Hooks hooks = new Hooks(new Giving(new Materials(TABLE), new BreakRules(
                new TreeMap<>(), new TreeMap<>(), Map.of())));
        PushSolve solve = new PushSolve(movers);
        hooks.add(new Touching(a, b, caught), solve, RegionConfig.STEP);
        assertEquals(1, hooks.pulls.size());
        // Isolate one sample at the corner of a 1000 kg cube. One N s sideways turns it
        // back in by 0.0015 m/s. The full 750 N s would take it past zero to -0.1875 m/s.
        solve.arm(solve.armOne, 0, 0.5, 0, 0.5);
        a.before[0] = 6;
        a.before[2] = -0.9375;
        double moment = 1000.0 / 6;
        double[] inertia = {moment, 0, 0, 0, moment, 0, 0, 0, moment};
        double[] inverse = {0.006, 0, 0, 0, 0.006, 0, 0, 0, 0.006};
        for (int round = 0; round < 17; round++) {
            solve.body(0, 1000, inertia, a.before, new double[9], new double[9], round == 0 ? a.before : a.after);
            if (round > 0) {
                hooks.hold(solve);
            }
            solve.solve(movers, new double[] {1000, 0}, new double[][] {inverse, null});
            boolean changed = hooks.limit(solve);
            if (round >= 15) {
                assertEquals(0, solve.closing(0), PushSolve.SOFT);
                assertEquals(625, solve.slide[0], 0.1);
                assertEquals(0, solve.push[0], 0.1);
                assertFalse(changed);
            }
        }
    }

    @Test
    void theToothCanSlideClearBeforeTakingUpItsSlack() {
        // The rim is 8.33 ms away, but the anchor is 15 ms away.
        slidingAcrossSlack(0.009, 0);
    }

    @Test
    void onlyTheChordLeftAfterTakingUpSlackCanPull() {
        // At 5 ms the tooth reaches the anchor, already 6 mm across a 10 mm bite.
        // (0.006 + 1.2 t)^2 + (0.6 t)^2 = 0.010^2, with t measured from engagement.
        double time = (Math.sqrt(0.0072 * 0.0072 + 1.8 * 0.000064) - 0.0072) / 1.8;
        slidingAcrossSlack(0.003, 180_000 * time);
    }

    private void slidingAcrossSlack(double slack, double impulse) {
        Mover a = new Mover(box(ONE, new WorldPoint(0, 0, -5 + slack), Rotation.IDENTITY, WorldVector.ZERO),
                0, Outside.NONE, false);
        Mover b = new Mover(box(TWO, WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO),
                1, Outside.NONE, false);
        a.index = 0;
        b.index = 1;
        Mover[] movers = {a, b};
        LiveContact caught = new LiveContact(contact.id, contact.answer);
        Hook hook = new Hook();
        hook.first = new BlockCell(2, 2, 4);
        hook.second = new BlockCell(2, 2, 0);
        hook.firstDrives = true;
        hook.area = 1;
        hook.depth = 0.010;
        hook.slack = slack;
        hook.way = new double[] {0, 0, 1};
        hook.place = new double[] {2.5, 2.5, 5};
        hook.deepest = new double[] {2.5, 2.5, 0};
        caught.hooks.add(hook);
        Hooks hooks = new Hooks(new Giving(new Materials(TABLE), new BreakRules(
                new TreeMap<>(), new TreeMap<>(), Map.of())));
        PushSolve solve = new PushSolve(movers);
        hooks.add(new Touching(a, b, caught), solve, RegionConfig.STEP);
        assertEquals(4, hooks.pulls.size());
        a.before[0] = 1.2;
        a.before[2] = -0.6;
        double[] inertia = {1e8, 0, 0, 0, 1e8, 0, 0, 0, 1e8};
        double[] inverse = {1e-8, 0, 0, 0, 1e-8, 0, 0, 0, 1e-8};
        for (Mover mover : movers) {
            solve.body(mover.index, 1e8, inertia, mover.before, new double[9], new double[9], mover.before);
        }
        for (int round = 0; round < 12; round++) {
            solve.solve(movers, new double[] {1e8, 1e8}, new double[][] {inverse, inverse});
            hooks.limit(solve);
            hooks.hold(solve);
        }
        double normal = 0;
        double sideways = 0;
        double work = 0;
        for (Hooks.Pull pull : hooks.pulls) {
            normal += solve.push[pull.number];
            sideways += solve.slide[3 * pull.number];
            work += pull.joules;
        }
        double tolerance = impulse == 0 ? 1e-8 : 0.3;
        assertEquals(impulse, Math.hypot(normal, sideways), tolerance);
        assertEquals(impulse * Math.hypot(1.2, 0.6), work, tolerance);
    }

    @Test
    void anObliqueWithdrawalPaysForSlidingAndPartingWithOneShearForce() {
        Mover a = new Mover(box(ONE, new WorldPoint(0, 0, -5), Rotation.IDENTITY, WorldVector.ZERO),
                0, Outside.NONE, false);
        Mover b = new Mover(box(TWO, WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO),
                1, Outside.NONE, false);
        a.index = 0;
        b.index = 1;
        Mover[] movers = {a, b};
        LiveContact caught = new LiveContact(contact.id, contact.answer);
        Hook hook = new Hook();
        hook.first = new BlockCell(2, 2, 4);
        hook.second = new BlockCell(2, 2, 0);
        hook.firstDrives = true;
        hook.area = 1;
        hook.depth = 0.225;
        hook.way = new double[] {0, 0, 1};
        hook.place = new double[] {2.5, 2.5, 5};
        hook.deepest = new double[] {2.5, 2.5, 0};
        caught.hooks.add(hook);
        Hooks hooks = new Hooks(new Giving(new Materials(TABLE), new BreakRules(
                new TreeMap<>(), new TreeMap<>(), Map.of())));
        PushSolve solve = new PushSolve(movers);
        hooks.add(new Touching(a, b, caught), solve, RegionConfig.STEP);
        a.before[0] = 4;
        a.before[2] = -3;
        double[] inertia = {1e8, 0, 0, 0, 1e8, 0, 0, 0, 1e8};
        double[] inverse = {1e-8, 0, 0, 0, 1e-8, 0, 0, 0, 1e-8};
        for (Mover mover : movers) {
            solve.body(mover.index, 1e8, inertia, mover.before, new double[9], new double[9], mover.before);
        }
        for (int round = 0; round < 3; round++) {
            solve.solve(movers, new double[] {1e8, 1e8}, new double[][] {inverse, inverse});
            hooks.limit(solve);
            hooks.hold(solve);
        }
        double normal = 0;
        double sideways = 0;
        double work = 0;
        for (Hooks.Pull pull : hooks.pulls) {
            normal += solve.push[pull.number];
            sideways += solve.slide[3 * pull.number];
            work += pull.joules;
        }
        // 180 kPa over one square metre for a sixtieth of a second. A 3-4-5 triangle.
        assertEquals(3000, Math.hypot(normal, sideways), 1);
        assertEquals(2400, sideways, 1);
        assertEquals(1800, normal, 1);
        assertEquals(15000, work, 2);
    }

    @Test
    void removingACellDoesNotAlsoRemoveTheOneTwoMillionBlocksFurtherAlong() {
        HookList list = new HookList();
        Hook near = new Hook();
        near.first = new BlockCell(0, 0, 0);
        near.second = new BlockCell(1, 0, 0);
        Hook far = new Hook();
        far.first = new BlockCell(1 << 21, 0, 0);
        far.second = new BlockCell(1, 0, 0);
        list.add(near);
        list.add(far);
        list.lost(true, near.first, hook -> null);
        assertEquals(new BlockCell(1 << 21, 0, 0), far.first);
    }

    @Test
    void anIdlePatchKeepsItsGeometricArmUntilItActuallyCarriesPressure() {
        var a = new Mover(box(ONE, WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO), 0, Outside.NONE, false);
        var b = new Mover(box(TWO, WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO), 1, Outside.NONE, false);
        var solve = new PushSolve(new Mover[] {a, b});
        var patches = new Patches(null, solve);
        var patch = new Patches.Patch();
        patch.holder = a;
        patch.owner = b;
        patch.closing = 1.5;
        patch.number = solve.patch(0, 1, 0, 0, 1, 5);
        patch.enters = 0.125;
        patch.mean = 0.4;
        a.after[0] = 2;
        solve.arm(solve.armOne, patch.number, -a.centre[0], -a.centre[1], -a.centre[2]);
        solve.arm(solve.armTwo, patch.number, -b.centre[0], -b.centre[1], -b.centre[2]);
        double[] still = new double[6];
        assertFalse(patches.timeArms(patch, still, still, 0.01));
        assertEquals(-a.centre[0], solve.armOne[0], 1e-12);
        // Once loaded, even the next iterate at zero follows the limiting time of the hit.
        solve.push[0] = 1;
        patches.timeArms(patch, still, still, 0.01);
        solve.push[0] = 0;
        patches.timeArms(patch, still, still, 0.01);
        double shift = (0.5 - patch.enters) * 0.01;
        assertEquals(shift - a.centre[0], solve.armOne[0], 1e-12);
        assertEquals(-shift - b.centre[0], solve.armTwo[0], 1e-12);
    }

    @Test
    void zeroCapacityContactHasNoTimingCorrection() {
        PushSolve solve = new PushSolve(new Mover[0]);
        Giving giving = new Giving(new Materials(TABLE), new BreakRules(new TreeMap<>(), new TreeMap<>(), Map.of()));
        Patches patches = new Patches(giving, solve);
        Patches.Patch patch = new Patches.Patch();
        patch.closing = 1.5;
        patch.number = solve.patch(0, 1, 0, 0, 1, 0.0);
        assertEquals(0.5, patches.when(patch, new double[6], new double[6], 0.5));
    }

    @Test
    void aTornCellMovesEachContactsOwnWorkToTearing() {
        Mover a = new Mover(box(ONE, WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO), 0, Outside.NONE, false);
        Mover b = new Mover(box(TWO, WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO), 1, Outside.NONE, false);
        BodyId three = new BodyId(3);
        Mover c = new Mover(box(three, WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO), 2, Outside.NONE, false);
        Touching ab = new Touching(a, b, new LiveContact(new ContactId(ONE, Optional.of(TWO), 1), contact.answer));
        Touching bc = new Touching(b, c, new LiveContact(new ContactId(TWO, Optional.of(three), 1), contact.answer));
        int row = b.cells.materialAt(0, 0, 0);
        for (boolean reverse : List.of(false, true)) {
            Notes notes = new Notes(new Materials(TABLE));
            Notes.Spot first = notes.named(ab, b, 0, 0, 0, row, a, row);
            Notes.Spot second = notes.named(bc, b, 0, 0, 0, row, c, row);
            notes.crushed(reverse ? second : first, b, 0, 0, 0, reverse ? 20 : 10);
            notes.crushed(reverse ? first : second, b, 0, 0, 0, reverse ? 10 : 20);
            notes.torn(b, 0, 0, 0);
            List<ContactPatch> patches = new ArrayList<>();
            notes.patches(1, 24, patches);
            assertEquals(2, patches.size());
            for (ContactPatch patch : patches) {
                assertEquals(0, patch.crushing());
                assertEquals(patch.contact().equals(ab.contact.id) ? 10 : 20, patch.tearing());
            }
            assertEquals(30, notes.spent().get(EnergyLine.TEARING));
            assertEquals(0, notes.spent().get(EnergyLine.CRUSHING));
        }
    }

    @Test
    void twoTornCellsCannotLeaveNegativeCrushingOrEraseAThirdCellsWork() {
        Mover a = new Mover(box(ONE, WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO), 0, Outside.NONE, false);
        Mover b = new Mover(box(TWO, WorldPoint.ORIGIN, Rotation.IDENTITY, WorldVector.ZERO), 1, Outside.NONE, false);
        Touching pair = new Touching(a, b, new LiveContact(new ContactId(ONE, Optional.of(TWO), 1), contact.answer));
        int row = a.cells.materialAt(0, 0, 0);
        for (double remaining : List.of(0.0, 1e-12)) {
            for (int limit : List.of(0, 24)) {
                Notes notes = new Notes(new Materials(TABLE));
                Notes.Spot spot = notes.named(pair, a, 0, 0, 0, row, b, row);
                notes.crushed(spot, a, 0, 0, 0, 1_000_000);
                notes.crushed(spot, a, 1, 0, 0, 0.1);
                notes.crushed(spot, a, 2, 0, 0, remaining);
                notes.torn(a, 0, 0, 0);
                notes.torn(a, 1, 0, 0);
                List<ContactPatch> patches = new ArrayList<>();
                var rest = notes.patches(1, limit, patches);
                assertEquals(remaining, limit == 0 ? rest.crushing() : patches.get(0).crushing());
                assertEquals(1_000_000.1, limit == 0 ? rest.tearing() : patches.get(0).tearing());
                assertEquals(remaining, notes.spent().get(EnergyLine.CRUSHING));
                assertEquals(1_000_000.1, notes.spent().get(EnergyLine.TEARING));
            }
        }
    }

    private static RegionSolver solver() {
        return new RegionSolver(RegionConfig.STANDARD, TABLE, GroundSource.space());
    }

    private static EngineBody box(BodyId id, WorldPoint at, Rotation turn, WorldVector speed) {
        LabHull hull = LabHull.box("box", LabTables.block("voidcraft:hull_plating"), 5, 5, 5);
        return new EngineBody(BodyStart.hull(id, hull.with(TABLE), new BodyMotion(at, turn, speed,
                WorldVector.ZERO)), TABLE);
    }

    /** Lets some steps go by and gives the bodies as they are then. */
    private static List<EngineBody> run(RegionSolver solver, List<EngineBody> bodies, long from, int steps) {
        BreakRules rules = new BreakRules(new TreeMap<>(), new TreeMap<>(), Map.of());
        List<EngineBody> now = bodies;
        for (int at = 0; at < steps; at++) {
            now = List.copyOf(solver.step(new RegionSolver.Input(from + at, now, Map.of(), Set.of(), Map.of(),
                    Map.of(), Set.of(), Set.of(), 2, rules, false, List.of(), List.of())).bodies().values());
        }
        return now;
    }

    private static LiveContact contact(RegionSolver solver, List<EngineBody> bodies) {
        return solver.book.get(new Mover(bodies.get(0), 0, Outside.NONE, false),
                new Mover(bodies.get(1), 1, Outside.NONE, false));
    }

    /** One flies into the other a little askew. Then the other gets away at 5 m/s, and the hooks pull on her. */
    @BeforeEach
    void inTheMiddleOfAPull() {
        solver = solver();
        bodies = run(solver, List.of(box(ONE, new WorldPoint(0.3, 0.2, -5.5), Turn.about(0, 0, 1, 7),
                new WorldVector(0, 0, 40)), box(TWO, new WorldPoint(0, 0, 0), Rotation.IDENTITY, WorldVector.ZERO)),
                1, 30);
        EngineBody other = bodies.get(1).fork();
        other.motion(new BodyMotion(other.motion().pivot(), other.motion().rotation(),
                other.motion().velocity().plus(new WorldVector(0.5, 0, 5)), new WorldVector(0.2, 0.1, 0)));
        bodies = run(solver, List.of(bodies.get(0), other), 31, 2);
        step = 33;
        contact = contact(solver, bodies);
        assertTrue(contact.hooks.size() > 9, "there are only " + contact.hooks.size() + " hooks");
        assertTrue(contact.hooks.stream().anyMatch(hook -> hook.taken > 0.0), "nothing pulls");
    }

    /** Everything there is of the contact but the hooks, and those only from what was written. */
    private RegionSolver readBack(List<Remembered> written) {
        LiveContact read = contact.copy();
        read.hooks.clear();
        HookMemory.read(read, written);
        RegionSolver next = solver();
        next.book.keep(read);
        return next;
    }

    @Test
    void thePullGoesOnWithTheSameBits() {
        List<EngineBody> read = run(readBack(HookMemory.write(contact)), bodies, step, 40);
        List<EngineBody> kept = run(solver, bodies, step, 40);
        for (int at = 0; at < kept.size(); at++) {
            assertEquals(kept.get(at).motion(), read.get(at).motion());
        }
    }

    /** A place and a way of a hook belong to a ship, so they turn and move with her without being touched. */
    @Test
    void thePullGoesOnTurnedAndSomewhereElse() {
        Rotation turn = Turn.about(1, 2, -1, 73);
        WorldVector shift = new WorldVector(310, -45, 77);
        List<EngineBody> moved = new ArrayList<>();
        for (EngineBody body : bodies) {
            EngineBody copy = body.fork();
            BodyMotion motion = body.motion();
            copy.motion(new BodyMotion(moved(motion.pivot(), turn, shift), Vec.times(turn, motion.rotation()),
                    turned(motion.velocity(), turn), turned(motion.spin(), turn)));
            moved.add(copy);
        }
        List<Remembered> written = HookMemory.write(contact);
        assertTrue(written.stream().allMatch(value -> value.value() instanceof MemoryValue.Plain
                || value.value() instanceof MemoryValue.InShip));
        moved = run(readBack(written), moved, step, 40);
        List<EngineBody> kept = run(solver, bodies, step, 40);
        for (int at = 0; at < kept.size(); at++) {
            assertEquals(0, moved(kept.get(at).motion().pivot(), turn, shift).minus(moved.get(at).motion().pivot())
                    .length(), 1e-6);
            assertEquals(0, turned(kept.get(at).motion().velocity(), turn).minus(moved.get(at).motion().velocity())
                    .length(), 1e-6);
        }
    }

    private static WorldPoint moved(WorldPoint point, Rotation turn, WorldVector shift) {
        return WorldPoint.ORIGIN.plus(turned(point.minus(WorldPoint.ORIGIN), turn)).plus(shift);
    }

    private static WorldVector turned(WorldVector way, Rotation turn) {
        return turn.rotate(new ModelVector(way.x(), way.y(), way.z()));
    }

    @Test
    void aSharedPlateThatWaitedSlowsBothShipsAndComesOffOnce() {
        RegionSolver resumed = solver();
        BodyId third = new BodyId(3);
        var left = single(ONE, -1, 10);
        var middle = single(TWO, 0, 0);
        var right = single(third, 1, -10);
        BlockCell plate = new BlockCell(0, 0, 0);
        int row = left.materialAt(0, 0, 0);
        var a = new LiveContact(resumed.book.next(1, 2), contact.answer);
        var b = new LiveContact(resumed.book.next(2, 3), contact.answer);
        a.waiting.add(new LiveContact.Waiting(false, plate, LossCause.CRUSHED, row, 1_000, true));
        b.waiting.add(new LiveContact.Waiting(true, plate, LossCause.CRUSHED, row, 1_000, false));
        resumed.book.keep(a);
        resumed.book.keep(b);
        var after = run(resumed, List.of(left, middle, right), 1, 1);
        assertEquals(2, after.size());
        for (var body : after) {
            assertEquals(10.0 / 1.5, Math.abs(body.motion().velocity().z()), 1e-8);
        }
    }

    private static EngineBody single(BodyId id, double z, double speed) {
        LabHull hull = LabHull.box("plate", LabTables.block("voidcraft:hull_plating"), 1, 1, 1);
        var at = new BodyMotion(new WorldPoint(0, 0, z), Rotation.IDENTITY, new WorldVector(0, 0, speed),
                WorldVector.ZERO);
        return new EngineBody(BodyStart.hull(id, hull.with(TABLE), at), TABLE);
    }

    @Test
    void aDeferredShareFollowsItsPlateWhenTheBodiesChangeOrder() {
        var cell = new BlockCell(4, 4, 3);
        var owed = new LiveContact.Waiting(true, cell, LossCause.CRUSHED, 7, 825.0, false);
        LiveContact other = contact.of(contact.id, true, List.of(), List.of(owed));
        assertEquals(List.of(new LiveContact.Waiting(false, cell, LossCause.CRUSHED, 7, 825.0, false)),
                other.waiting);
    }

    @Test
    void theContributionToADeferredPlateSurvivesReload() {
        contact.waiting.add(new LiveContact.Waiting(true, new BlockCell(4, 4, 3), LossCause.CRUSHED, 7, 825, false));
        contact.waiting.add(new LiveContact.Waiting(false, new BlockCell(2, 4, 4), LossCause.CRUSHED, 3, 1250, true));
        MemoryWriter out = new MemoryWriter();
        solver.write(out, bodies, step);
        RegionSolver other = solver();
        List<Runnable> deeds = new ArrayList<>();
        other.read(new MemoryReader(out.values()), Map.of(ONE, bodies.get(0), TWO, bodies.get(1)), step, deeds);
        deeds.forEach(Runnable::run);
        assertEquals(contact.waiting, contact(other, bodies).waiting);
    }

    /** Blocks that wait to come off are written down in their order. One that is gone by then is left out. */
    @Test
    void blocksThatWaitAreReadBack() {
        contact.waiting.add(new LiveContact.Waiting(true, new BlockCell(4, 4, 3), LossCause.CRUSHED, 7));
        contact.waiting.add(new LiveContact.Waiting(false, new BlockCell(2, 4, 4), LossCause.TORN, 3));
        contact.waiting.add(new LiveContact.Waiting(true, new BlockCell(9, 9, 9), LossCause.CRUSHED, 3));
        contact.crowded = true;
        MemoryWriter out = new MemoryWriter();
        solver.write(out, bodies, step);
        RegionSolver other = solver();
        List<Runnable> deeds = new ArrayList<>();
        other.read(new MemoryReader(out.values()), Map.of(ONE, bodies.get(0), TWO, bodies.get(1)), step, deeds);
        assertTrue(other.book.pairs().isEmpty(), "reading alone changes nothing");
        deeds.forEach(Runnable::run);
        LiveContact read = contact(other, bodies);
        assertEquals(contact.waiting.subList(0, 2), read.waiting);
        assertTrue(read.crowded);
        assertEquals(contact.hooks.size(), read.hooks.size());
    }
}
