package dev.voidcraft.engine.contact;

import static dev.voidcraft.engine.contact.Small.ARMOR;
import static dev.voidcraft.engine.contact.Small.ONE;
import static dev.voidcraft.engine.contact.Small.PLATE;
import static dev.voidcraft.engine.contact.Small.TABLE;
import static dev.voidcraft.engine.contact.Small.THREE;
import static dev.voidcraft.engine.contact.Small.TWO;
import static dev.voidcraft.engine.contact.Small.at;
import static dev.voidcraft.engine.contact.Small.box;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.RegionView;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.TickResult;
import dev.voidcraft.engine.body.Activity;
import dev.voidcraft.engine.body.BodyCells;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.body.BodyView;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.force.ForceFrame;
import dev.voidcraft.engine.force.Gravity;
import dev.voidcraft.engine.force.OutsideForce;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.ground.GroundState;
import dev.voidcraft.engine.lab.LabGround;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.lab.Turn;
import dev.voidcraft.engine.material.Place;
import dev.voidcraft.engine.memory.GroupMemory;
import dev.voidcraft.engine.memory.MemoryValue;
import dev.voidcraft.engine.memory.Remembered;
import dev.voidcraft.engine.rule.BreakRule;
import dev.voidcraft.engine.rule.BreakRules;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** A crash is saved in its middle, crash by crash, and read back into a region that knows nothing. It goes on. */
class SavedCrashTest {

    /**
     * One crash to save.
     *
     * @param empty  a region without bodies
     * @param bodies puts them in
     * @param first  the input of the first step
     * @param rest   the input of all others
     * @param saves  the steps after which it is saved
     */
    private record Case(String name, Supplier<EngineRegion> empty, Consumer<EngineRegion> bodies, StepInput first,
            StepInput rest, int steps, List<Integer> saves) {

        EngineRegion region() {
            return filled(empty, bodies);
        }

        /** The last of so many steps. */
        StepResult after(int steps) {
            EngineRegion region = region();
            StepResult last = region.step(first);
            for (int step = 1; step < steps; step++) {
                last = region.step(rest);
            }
            return last;
        }

        @Override
        public String toString() {
            return name;
        }
    }

    private static EngineRegion filled(Supplier<EngineRegion> empty, Consumer<EngineRegion> bodies) {
        EngineRegion region = empty.get();
        bodies.accept(region);
        return region;
    }

    private static EngineRegion region(GroundSource ground, OutsideForce... outside) {
        return new EngineRegion(RegionConfig.STANDARD, TABLE, ground, List.of(outside));
    }

    private static EngineRegion space() {
        return region(GroundSource.space());
    }

    private static EngineRegion bars() {
        return filled(SavedCrashTest::space, SavedCrashTest::threeBars);
    }

    /**
     * A beam flies sideways into the end of a bar, a bit aside, and snaps there in step 12. Exactly in front of it the
     * sides of their blocks would be in one plane, and rounding would say which of them touch.
     */
    private static void snaps(EngineRegion region) {
        Small.add(region, ONE, BodyKind.HULL, box(ARMOR, 33, 1, 2), at(-16.3, 0.2, -2.01, 80));
        Small.add(region, TWO, BodyKind.FIXED, box(PLATE, 1, 1, 24), at(0, 0, 0, 0));
    }

    /** A corner of armor goes through a beam and breaks it into pieces. */
    private static void corner(EngineRegion region) {
        corner(region, new WorldPoint(0.31, 0.17, -11.7), Turn.about(1, 2, 0.4, 40));
    }

    /** The same from the middle. This one breaks off crumbs that some hooks held on to. */
    private static void crumbs(EngineRegion region) {
        corner(region, new WorldPoint(0, 0, -12), Turn.about(1, 1, 0, 40));
    }

    private static void corner(EngineRegion region, WorldPoint from, Rotation turn) {
        Small.add(region, ONE, BodyKind.HULL, box(ARMOR, 6, 6, 6), new BodyMotion(from, turn,
                new WorldVector(0, 0, 70), new WorldVector(0.3, 0, 1)));
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 33, 3, 3), at(-12, 1, 0, -10));
    }

    private static void threeBars(EngineRegion region) {
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 5, 5, 12), at(0.4, 0.3, -12.3, 45));
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 5, 5, 12), at(0, 0, 0, 0));
        Small.add(region, THREE, BodyKind.HULL, box(PLATE, 5, 5, 6), at(-0.3, 1.4, 12.1, 0));
    }

    /** She digs into soil on her side under weight, while her engines still push. */
    private static void tilted(EngineRegion region) {
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 6, 4, 9), new BodyMotion(new WorldPoint(0.3, 0.6, 0.2),
                Turn.about(1, 0, 0, 20), new WorldVector(4, -25, 18), WorldVector.ZERO));
    }

    /** Three boxes on each other, on rock. After six seconds they rest. */
    private static void pile(EngineRegion region) {
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 8, 2, 8), at(0, 0.02, 0, 0));
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 4, 2, 4), at(3, 2.04, 1, 0));
        Small.add(region, THREE, BodyKind.HULL, box(PLATE, 2, 2, 2), at(4, 4.06, 2, 0));
    }

    /** Three stone blocks in the air. */
    private static final GroundSource STONES = new GroundSource() {
        @Override
        public GroundState state(int x, int y, int z) {
            return x == 2 && y == 2 && z >= 5 && z <= 7 ? GroundState.BREAKABLE : GroundState.EMPTY;
        }

        @Override
        public int material(int x, int y, int z) {
            return state(x, y, z) == GroundState.EMPTY ? 0
                    : TABLE.number(LabTables.block("minecraft:stone"), Place.GROUND);
        }
    };

    /** A hull flies out of stone that was built inside her. */
    private static void marked(EngineRegion region) {
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 5, 5, 12), at(0.1, 0.2, 0.3, 6));
    }

    /** Two that hang on each other turn round their common centre, and one flies alone. */
    private static void coasting(EngineRegion region) {
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 5, 5, 12), at(0.4, 0.3, -14, 45));
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 5, 5, 12), at(0, 0, 0, 0));
        Small.add(region, THREE, BodyKind.WRECK, box(PLATE, 3, 4, 9), new BodyMotion(new WorldPoint(500, 20, 30),
                Turn.about(1, 2, 3, 40), new WorldVector(3, -2, 11), new WorldVector(0.5, 0.2, -0.3)));
    }

    /** She comes down on four landing feet at 5 m/s. They give way, and nothing throws her back. */
    private static void feet(EngineRegion region) {
        LabHull.Builder hull = LabHull.builder("box on feet");
        List<Strut> feet = new ArrayList<>();
        for (int[] at : new int[][] {{0, 0}, {7, 0}, {0, 7}, {7, 7}}) {
            hull.put(at[0], 0, at[1], LabTables.block("voidcraft:landing_gear"));
            feet.add(new Strut(new BlockCell(at[0], 0, at[1]), BlockFacing.DOWN, 0.5, 7e6, 0.1));
        }
        for (int cell = 0; cell < 8 * 10 * 8; cell++) {
            hull.put(cell % 8, 1 + cell / 64, cell / 8 % 8, ARMOR);
        }
        region.add(new BodyStart(ONE, BodyKind.HULL, hull.build().with(TABLE), BodyMotion.still(
                new WorldPoint(0, 0.1, 0), Rotation.IDENTITY).moving(new WorldVector(0, -5, 0)), List.of(), feet));
    }

    /** What a face has to spend does not stop her, so she is inside the shield with what is left of her speed. */
    private static void throughAShield(EngineRegion region) {
        Small.add(region, ONE, BodyKind.HULL, box(ARMOR, 3, 3, 3), at(3.4, 3.7, -6.2, 10));
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 10, 10, 10), at(0, 0, 0, 0));
    }

    private static StepInput shielded() {
        Map<BlockFacing, Double> faces = new TreeMap<>();
        for (BlockFacing face : BlockFacing.values()) {
            faces.put(face, 0.5e6);
        }
        return new StepInput(List.of(), BreakRules.ALL_BREAK, List.of(new FacePool(TWO, PatchKind.SHIELD,
                new ModelPoint(-3, -3, -3), new ModelPoint(13, 13, 13), faces)), Set.of(), new TreeMap<>());
    }

    /** One stands on the floor and holds another one up beside her. */
    private static void clamped(EngineRegion region) {
        Small.add(region, ONE, BodyKind.HULL, box(ARMOR, 5, 5, 5), at(0, 0, 0, 0));
        Small.add(region, TWO, BodyKind.HULL, box(ARMOR, 5, 2, 5), at(5.1, 3, 0, 0));
    }

    private static List<Joint> clamps() {
        List<Joint> clamps = new ArrayList<>();
        for (int y = 0; y < 2; y++) {
            for (int z = 0; z < 5; z += 4) {
                clamps.add(Joint.clamp(new Joint.Anchor(ONE, new BlockCell(4, y + 3, z),
                        new ModelPoint(5.05, y + 3.5, z + 0.5)), new Joint.Anchor(TWO, new BlockCell(0, y, z),
                        new ModelPoint(-0.05, y + 0.5, z + 0.5)), 20e6));
            }
        }
        return clamps;
    }

    private static StepInput with(Map<BodyId, BreakRule> rules, Set<BodyId> alone, ForceFrame... frames) {
        return new StepInput(List.of(frames), new BreakRules(new TreeMap<>(rules), new TreeMap<>(), Map.of()),
                List.of(), alone, new TreeMap<>());
    }

    static Stream<Case> cases() {
        StepInput none = StepInput.NONE;
        StepInput protectedTwo = with(Map.of(TWO, BreakRule.HOLDS_UNLESS_SHE_DROVE), Set.of());
        StepInput alone = with(Map.of(), Set.of(ONE, TWO, THREE));
        StepInput engines = with(Map.of(), Set.of(), new ForceFrame(ONE, 7, new WorldVector(2e6, 0, 0),
                new WorldVector(0, 3e5, 0), new WorldVector(0, 0, 1e5), new WorldVector(1e4, 0, 0)));
        Supplier<EngineRegion> space = SavedCrashTest::space;
        Supplier<EngineRegion> soil = () -> region(LabGround.soil(TABLE), Gravity.DOWN);
        Supplier<EngineRegion> rock = () -> region(LabGround.rock(TABLE), Gravity.DOWN);
        return Stream.of(new Case("a corner through a beam", space, SavedCrashTest::corner, none, none, 160,
                        List.of(0, 1, 4, 9, 20, 60)),
                new Case("a corner through a beam that did not drive", space, SavedCrashTest::corner, protectedTwo,
                        protectedTwo, 80, List.of(3, 12)),
                new Case("a beam that snaps", space, SavedCrashTest::snaps, none, none, 120,
                        List.of(3, 9, 10, 11, 12, 30)),
                new Case("a corner that breaks off crumbs", space, SavedCrashTest::crumbs, none, none, 80,
                        List.of(5, 9, 12)),
                new Case("three in a row, with hooks", space, SavedCrashTest::threeBars, none, none, 160,
                        List.of(2, 8, 40, 100)),
                new Case("into soil under power", soil, SavedCrashTest::tilted, engines, none, 240,
                        List.of(1, 5, 14, 40, 150)),
                new Case("a pile that goes to rest", rock, SavedCrashTest::pile, none, none, 400,
                        List.of(30, 100, 390)),
                new Case("out of stone", () -> region(STONES), SavedCrashTest::marked, none, none, 140,
                        List.of(1, 20)),
                new Case("down on feet, on rock", rock, SavedCrashTest::feet, none, none, 400,
                        List.of(1, 6, 12, 60, 390)),
                new Case("through a shield that ran out", space, SavedCrashTest::throughAShield, shielded(),
                        shielded(), 160, List.of(1, 5, 20, 60)),
                new Case("clamped, on rock", rock, SavedCrashTest::clamped, none.with(clamps()),
                        none.with(clamps()), 400, List.of(20, 390)),
                new Case("coasting", space, SavedCrashTest::coasting, alone, alone, 400, List.of(100, 200, 330)));
    }

    private static Case named(String name) {
        return cases().filter(one -> one.name().equals(name)).findFirst().orElseThrow();
    }

    /** All crashes of a region, each of them once. */
    private static List<GroupMemory> save(EngineRegion region) {
        List<GroupMemory> crashes = new ArrayList<>();
        Set<BodyId> done = new HashSet<>();
        for (BodyId id : region.view().bodies().keySet()) {
            if (done.contains(id)) {
                continue;
            }
            GroupMemory crash = region.remember(id);
            assertTrue(crash.bodies().contains(id), () -> crash.bodies() + " without " + id);
            done.addAll(crash.bodies());
            crashes.add(crash);
        }
        return crashes;
    }

    /** A new region at the same step with the same bodies, and then with what was saved of their crashes. */
    private static EngineRegion readBack(EngineRegion saved, Supplier<EngineRegion> empty,
            UnaryOperator<GroupMemory> by) {
        List<GroupMemory> crashes = save(saved);
        EngineRegion region = empty.get();
        // Empty steps, so that both count the same steps.
        while (region.view().step() < saved.view().step()) {
            region.step(StepInput.NONE);
        }
        saved.view().bodies().keySet().forEach(id -> region.add(saved.start(id)));
        crashes.forEach(crash -> region.recall(by.apply(crash)));
        return region;
    }

    private static StepResult withoutAdded(StepResult result) {
        return new StepResult(result.view(), result.changes().stream().filter(change ->
                !(change instanceof Change.Added)).toList(), result.groups(), result.faces());
    }

    @ParameterizedTest
    @MethodSource("cases")
    void itEndsWithTheSameBits(Case crash) {
        EngineRegion kept = crash.region();
        Map<Integer, EngineRegion> read = new TreeMap<>();
        for (int step = 0; step <= crash.steps(); step++) {
            if (crash.saves().contains(step)) {
                EngineRegion copy = readBack(kept, crash.empty(), memory -> memory);
                assertEquals(bare(kept.view()), bare(copy.view()), "saved after step " + step);
                assertEquals(save(kept), save(copy), "written out once more after step " + step);
                read.put(step, copy);
            }
            StepInput input = step == 0 ? crash.first() : crash.rest();
            StepResult result = withoutAdded(kept.step(input));
            for (Map.Entry<Integer, EngineRegion> copy : read.entrySet()) {
                same(result, withoutAdded(copy.getValue().step(input)), "saved after step " + copy.getKey()
                        + ", now in step " + (step + 1));
            }
        }
        assertTrue(read.size() == crash.saves().size());
    }

    /** The bodies without what the last step reported of them. That is told once and not remembered. */
    private static List<BodyView> bare(RegionView view) {
        return view.bodies().values().stream().map(body -> new BodyView(body.id(), body.kind(), body.motion(),
                body.mass(), body.cells(), body.activity(), body.finishedSteps(), body.given(), List.of(), List.of(),
                body.held())).toList();
    }

    private static void same(StepResult kept, StepResult read, String when) {
        assertEquals(kept.changes(), read.changes(), when);
        assertEquals(kept.groups(), read.groups(), when);
        assertEquals(kept.view(), read.view(), when);
    }

    /** Nothing is remembered of a block that is not there any more. */
    @ParameterizedTest
    @MethodSource("cases")
    void whatIsRememberedOfABlockIsOfOneThatIsThere(Case crash) {
        EngineRegion region = crash.region();
        for (int step = 1; step <= crash.steps(); step++) {
            region.step(step == 1 ? crash.first() : crash.rest());
            String when = " after step " + step;
            Map<BodyId, BodyCells> cells = new TreeMap<>();
            region.view().bodies().keySet().forEach(id -> cells.put(id, region.start(id).cells()));
            save(region).stream().flatMap(group -> group.values().stream()).forEach(value -> value.cell().ifPresent(
                    cell -> assertTrue(cells.get(value.body()).materialAt(cell.x(), cell.y(), cell.z()) != 0,
                            () -> value + when)));
        }
    }

    /** The cases have to be about something: wrecks, hooks, engines, broken ground, marks, rest and coasting. */
    @Test
    void theCasesAreAboutWhatTheySay() {
        assertTrue(after(named("a corner through a beam").region(), StepInput.NONE, 160).view().bodies().size() > 2,
                "nothing broke off the beam");
        assertTrue(told(Small.run(named("a beam that snaps").region(), StepInput.NONE, 20), Change.Split.class) > 0,
                "the beam did not snap");
        EngineRegion soil = named("into soil under power").region();
        assertTrue(told(Small.run(soil, StepInput.NONE, 240), Change.GroundLost.class) > 0, "no ground broke");
        assertEquals(Activity.RESTING, after(named("a pile that goes to rest").region(), StepInput.NONE,
                390).view().body(TWO).activity());
        assertTrue(after(named("out of stone").region(), StepInput.NONE, 20).groups().stream()
                .anyMatch(group -> !group.marked().isEmpty()));
        assertEquals(2, Small.run(named("down on feet, on rock").region(), StepInput.NONE, 20).stream()
                .flatMap(result -> result.changes().stream()).filter(Change.CellDamaged.class::isInstance)
                .map(change -> ((Change.CellDamaged) change).depth().quarters()).max(Integer::compare).orElse(0),
                "her feet did not give way");
        List<FaceSpent> spent = Small.run(named("through a shield that ran out").region(), shielded(), 20).stream()
                .flatMap(result -> result.faces().stream()).toList();
        assertEquals(List.of(new FaceSpent(TWO, PatchKind.SHIELD, Map.of(BlockFacing.NORTH, 0.5e6))), spent);
        StepResult asleep = named("clamped, on rock").after(390);
        assertEquals(Activity.RESTING, asleep.view().body(TWO).activity());
        assertEquals(3.0, asleep.view().body(TWO).motion().pivot().y(), 0.05);
        RegionView coasts = after(named("coasting").region(), with(Map.of(), Set.of(ONE, TWO, THREE)), 330).view();
        assertTrue(coasts.bodies().values().stream().allMatch(body -> body.activity() == Activity.COASTING));
    }

    private static StepResult after(EngineRegion region, StepInput input, int steps) {
        return Small.run(region, input, steps).get(steps - 1);
    }

    private static long told(List<StepResult> results, Class<? extends Change> kind) {
        return results.stream().flatMap(result -> result.changes().stream()).filter(kind::isInstance).count();
    }

    private static final Rotation TURN = Turn.about(1, 2, -1, 73);
    private static final WorldVector SHIFT = new WorldVector(310, -45, 77);

    /** The group is written out, turned and shifted by a whole pose and read back: it ends the same, turned. */
    @Test
    void aGroupThatWasTurnedAndShiftedEndsTheSame() {
        for (Case crash : cases().filter(one -> !one.name().contains("soil") && !one.name().contains("pile")
                && !one.name().contains("rock") && !one.name().contains("stone")
                && !one.name().contains("crumbs")).toList()) {
            for (int save : crash.saves()) {
                EngineRegion kept = crash.region();
                for (int step = 0; step < save; step++) {
                    kept.step(step == 0 ? crash.first() : crash.rest());
                }
                EngineRegion moved = readBack(kept, crash.empty(), memory -> memory.moved(TURN, SHIFT));
                List<StepResult> there = Small.run(moved, crash.rest(), 100);
                List<StepResult> here = Small.run(kept, crash.rest(), 100);
                String when = crash.name() + ", saved after step " + save;
                assertEquals(told(here, Change.CellLost.class), told(there, Change.CellLost.class), when);
                for (BodyId id : List.of(ONE, TWO)) {
                    BodyView one = kept.view().body(id);
                    BodyView other = moved.view().body(id);
                    assertEquals(0.0, there(one.motion().toRegion(one.mass().centre())).minus(other.motion()
                            .toRegion(other.mass().centre())).length(), 1e-8, when);
                    assertEquals(0.0, turned(one.motion().velocity()).minus(other.motion().velocity()).length(), 1e-8,
                            when);
                    assertEquals(0.0, turned(one.motion().spin()).minus(other.motion().spin()).length(), 1e-8, when);
                }
            }
        }
    }

    private static WorldVector turned(WorldVector way) {
        return TURN.rotate(new ModelVector(way.x(), way.y(), way.z()));
    }

    private static WorldPoint there(WorldPoint point) {
        return WorldPoint.ORIGIN.plus(turned(point.minus(WorldPoint.ORIGIN))).plus(SHIFT);
    }

    /** Crashes saved while they run in slow motion, with blocks that wait and with a step half done. */
    @Test
    void slowMotionGoesOnWhereItWas() {
        Set<String> found = new HashSet<>();
        for (BodyKind armor : List.of(BodyKind.HULL, BodyKind.FIXED)) {
            RegionConfig tight = new RegionConfig(1, 3, 15, 10, 400L, 800L, 8, 24);
            Supplier<EngineRegion> empty = () -> new EngineRegion(tight, TABLE, GroundSource.space(), List.of());
            EngineRegion kept = filled(empty, region -> {
                Small.add(region, ONE, BodyKind.HULL, box(PLATE, 8, 8, 9), at(0, 0, -9.35, 55));
                Small.add(region, TWO, armor, box(ARMOR, 10, 10, 2), at(-1, -1, 0, 0));
            });
            List<EngineRegion> read = new ArrayList<>();
            for (int tick = 0; tick < 90; tick++) {
                if (tick < 60 && tick % 5 == 4) {
                    kept.remember(ONE).values().stream().filter(value -> value.value() instanceof MemoryValue.Plain
                            plain && plain.value() != (value.what().equals("left of the step") ? 1.0 : 0.0))
                            .forEach(value -> found.add(value.what()));
                    read.add(readBack(kept, empty, memory -> memory));
                }
                TickResult result = kept.tick(StepInput.NONE);
                for (EngineRegion copy : read) {
                    same(result, copy.tick(StepInput.NONE), armor + " in tick " + tick);
                }
            }
        }
        assertTrue(found.containsAll(Set.of("left of the step", "crowded", "work owed",
                "parts of blocks to write")), () -> "only " + found);
    }

    private static void same(TickResult kept, TickResult read, String when) {
        assertEquals(kept.steps().size(), read.steps().size(), when);
        for (int step = 0; step < kept.steps().size(); step++) {
            same(withoutAdded(kept.steps().get(step)), withoutAdded(read.steps().get(step)), when);
        }
        assertEquals(kept.work(), read.work(), when);
    }

    /** Two that are tied are one crash, also when they do not touch. */
    @Test
    void whoIsTiedIsSavedTogether() {
        EngineRegion region = space();
        clamped(region);
        region.step(StepInput.NONE);
        assertEquals(List.of(TWO), region.remember(TWO).bodies());
        region.step(StepInput.NONE.with(clamps()));
        assertEquals(List.of(ONE, TWO), region.remember(TWO).bodies());
    }

    /** The other ship may be gone when a crash is read back. What was between the two is over then. */
    @Test
    void theOtherBodyMayBeMissing() {
        EngineRegion kept = bars();
        Small.run(kept, StepInput.NONE, 40);
        GroupMemory crash = kept.remember(ONE);
        assertEquals(List.of(ONE, TWO, THREE), crash.bodies());
        assertTrue(crash.values().stream().anyMatch(value -> value.what().startsWith("hook")));
        EngineRegion region = space();
        region.add(kept.start(TWO));
        region.recall(crash);
        BodyView before = region.view().body(TWO);
        assertEquals(bare(kept.view()).get(1), before);
        List<StepResult> results = Small.run(region, StepInput.NONE, 60);
        assertTrue(results.stream().allMatch(result -> result.groups().isEmpty()));
        assertEquals(before.motion().velocity(), region.view().body(TWO).motion().velocity());
        assertEquals(before.id().value() + 2, region.nextId().value(), "3 was used already");
    }

    /** Each value says what has to happen to it. */
    @Test
    void eachValueIsMarked() {
        EngineRegion region = named("into soil under power").region();
        Small.run(region, StepInput.NONE, 40);
        GroupMemory crash = region.remember(ONE);
        assertEquals(TABLE.name() + " v" + TABLE.version(), crash.table());
        EngineRegion hooked = bars();
        Small.run(hooked, StepInput.NONE, 40);
        Map<String, Class<?>> kinds = new TreeMap<>();
        for (Remembered value : Stream.concat(crash.values().stream(), hooked.remember(ONE).values().stream())
                .toList()) {
            Class<?> before = kinds.put(value.what(), value.value().getClass());
            assertTrue(before == null || before == value.value().getClass(), value.what());
        }
        assertEquals(MemoryValue.Point.class, kinds.get("place"));
        assertEquals(MemoryValue.Attitude.class, kinds.get("attitude"));
        assertEquals(MemoryValue.Direction.class, kinds.get("speed"));
        assertEquals(MemoryValue.Direction.class, kinds.get("spin"));
        assertEquals(MemoryValue.Plain.class, kinds.get("wear"));
        assertEquals(MemoryValue.Point.class, kinds.get("ground cell"));
        BodyView body = region.view().body(ONE);
        GroupMemory moved = crash.moved(TURN, SHIFT);
        assertEquals(there(body.motion().pivot()), value(moved, "place"));
        assertEquals(turned(body.motion().velocity()), value(moved, "speed"));
        // A shift alone changes no bit of anything else.
        GroupMemory shifted = crash.moved(Rotation.IDENTITY, SHIFT);
        for (int at = 0; at < crash.values().size(); at++) {
            if (!(crash.values().get(at).value() instanceof MemoryValue.Point)) {
                assertEquals(crash.values().get(at), shifted.values().get(at));
            }
        }
    }

    private static Object value(GroupMemory memory, String what) {
        MemoryValue value = memory.values().stream().filter(one -> one.what().equals(what)).findFirst().orElseThrow()
                .value();
        return value instanceof MemoryValue.Point point ? point.value() : ((MemoryValue.Direction) value).value();
    }

    /** What cannot be read back is refused as a whole, and nothing has changed. */
    @Test
    void whatIsBrokenIsRefusedAsAWhole() {
        EngineRegion kept = bars();
        Small.run(kept, StepInput.NONE, 40);
        GroupMemory crash = kept.remember(ONE);
        EngineRegion region = bars();
        RegionView before = region.view();
        assertTrue(crash.values().size() > 50);
        List<Remembered> cut = crash.values().subList(0, crash.values().size() - 1);
        assertThrows(IllegalArgumentException.class, () -> region.recall(new GroupMemory(crash.bodies(), crash.table(),
                cut)));
        assertThrows(IllegalArgumentException.class, () -> region.recall(new GroupMemory(crash.bodies(), "other v9",
                crash.values())));
        assertEquals(before, region.view());
        List<StepResult> after = Small.run(region, StepInput.NONE, 30);
        assertEquals(Small.run(bars(), StepInput.NONE, 30), after);
    }

    /** The server changed the wreck while the crash was saved: a block that was worn is not there any more. */
    @Test
    void aBlockThatIsGoneIsLeftOut() {
        EngineRegion kept = bars();
        Small.run(kept, StepInput.NONE, 40);
        GroupMemory crash = kept.remember(ONE);
        EngineRegion region = space();
        for (BodyId id : crash.bodies()) {
            region.add(kept.start(id));
        }
        List<BlockCell> worn = crash.values().stream().filter(value -> value.what().equals("wear")
                && value.body().equals(TWO)).map(value -> value.cell().orElseThrow()).toList();
        assertTrue(worn.size() > 5);
        worn.forEach(cell -> region.removeCell(TWO, cell));
        region.recall(crash);
        worn.forEach(cell -> assertEquals(0.0, region.wear(TWO, cell)));
        Small.run(region, StepInput.NONE, 60);
    }
}
