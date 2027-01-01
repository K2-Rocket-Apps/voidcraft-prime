package dev.voidcraft.engine.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.BodyStart;
import dev.voidcraft.engine.force.ForceFrame;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.rule.BreakRules;
import dev.voidcraft.model.hull.Activity;
import dev.voidcraft.model.hull.CellBox;
import dev.voidcraft.model.hull.EngineView;
import dev.voidcraft.model.hull.HullPose;
import dev.voidcraft.model.hull.HullState;
import dev.voidcraft.model.hull.HullView;
import dev.voidcraft.model.hull.RegionId;
import dev.voidcraft.model.hull.ShipBand;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.ship.InertiaTensor;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.junit.jupiter.api.Test;

class RegionRestTest {

    private static final RegionId HERE = RegionId.local(new DimensionKey("voidcraft", "space"));
    private static final ShipId TUG = new ShipId(400, 81);
    private static final ShipId TOW = new ShipId(300, 21);
    private static final BodyId ONE = new BodyId(10);
    private static final BodyId TWO = new BodyId(17);
    private static final StepInput EMPTY = new StepInput(List.of(), BreakRules.ALL_BREAK, List.of(),
            Set.of(ONE, TWO), new TreeMap<>());

    private EngineView view = view(Activity.AWAKE, 2);
    private final RegionRest rest = new RegionRest(() -> view);
    private final LiveRegion live;

    RegionRestTest() {
        var region = new EngineRegion(RegionConfig.STANDARD, LabTables.named("today"), GroundSource.space(), List.of());
        var plate = LabHull.box("plate", LabTables.block("voidcraft:hull_plating"), 1, 1, 1);
        region.add(BodyStart.hull(ONE, plate.with(region.table()),
                BodyMotion.still(WorldPoint.ORIGIN, Rotation.IDENTITY)));
        region.add(BodyStart.hull(TWO, plate.with(region.table()),
                BodyMotion.still(new WorldPoint(30, 0, 0), Rotation.IDENTITY).moving(new WorldVector(3, 0, 0))));
        live = new LiveRegion(region, Runnable::run);
    }

    private static EngineView view(Activity activity, int steps) {
        return new EngineView(HERE, 9, 27, 9, Map.of(TUG, state(TUG, ONE, activity, steps),
                TOW, state(TOW, TWO, Activity.AWAKE, 3)));
    }

    private static HullState state(ShipId ship, BodyId number, Activity activity, int steps) {
        int o = ShipBand.ORIGIN_XZ;
        var cell = new CellBox(o, 1280, o, o, 1280, o);
        var hull = new HullView(ship, number.value(), 1, 1, 1, cell, Map.of());
        var pose = new HullPose(HERE, 0, 0, 0, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0);
        return new HullState(HERE.world(), hull, List.of(pose, pose, pose), steps, 0, 1000, ShipBand.PIVOT,
                InertiaTensor.rowMajor(1, 0, 0, 0, 1, 0, 0, 0, 1), activity, 0, cell);
    }

    @Test
    void onlySlowedShipsLoseTimeAndAnUnloadedShipCannotSpendSteps() {
        assertEquals(2, rest.stepsPassed(TUG));
        assertEquals(3, rest.stepsPassed(TOW));
        view = view(Activity.AWAKE, 0);
        assertEquals(0, rest.stepsPassed(TUG));
        view = view(Activity.RESTING, 0);
        assertEquals(3, rest.stepsPassed(TUG));
        view = view(Activity.COASTING, 0);
        assertEquals(3, rest.stepsPassed(TUG));
        view = view(Activity.STORED, 0);
        assertEquals(0, rest.stepsPassed(TUG));
    }

    @Test
    void bothShipsShareAllThreeStepsWithoutAnInventedForceUntilUnlinked() {
        rest.link(TUG, TOW);
        rest.link(TOW, TUG);
        for (int tick = 0; tick < 2; tick++) {
            rest.seal(live, EMPTY, true);
            var steps = live.open().orElseThrow().steps();
            assertEquals(3, steps.size());
            for (var step : steps) {
                assertEquals(1, step.groups().size());
                var group = step.groups().get(0);
                assertEquals(List.of(ONE, TWO), group.bodies());
                assertTrue(group.patches().isEmpty());
                assertTrue(group.touches().isEmpty());
                assertEquals(3, step.view().body(TWO).motion().velocity().x(), 1e-12);
            }
        }
        rest.unlink(TOW, TUG);
        rest.seal(live, EMPTY, true);
        assertTrue(live.open().orElseThrow().steps().stream().allMatch(step -> step.groups().isEmpty()));
    }

    @Test
    void aPausedTickKeepsRequestsAndEachIsSpentOnlyOnce() {
        for (int i = 0; i < 3; i++) {
            rest.seal(live, EMPTY, true);
            live.open();
        }
        var coast = dev.voidcraft.engine.body.Activity.COASTING;
        assertEquals(coast, live.view().body(ONE).activity());
        rest.requestWake(TUG, "helm");
        rest.blockRest(TOW, "tether");
        rest.seal(live, EMPTY, false);
        assertTrue(live.open().isEmpty());
        rest.seal(live, EMPTY, true);
        assertThrows(IllegalStateException.class, () -> rest.seal(live, EMPTY, true));
        live.open();
        for (var id : List.of(ONE, TWO)) {
            assertEquals(dev.voidcraft.engine.body.Activity.AWAKE, live.view().body(id).activity());
        }
        rest.seal(live, EMPTY, true);
        live.open();
        assertEquals(coast, live.view().body(ONE).activity());
        assertEquals(coast, live.view().body(TWO).activity());
    }

    @Test
    void rejectedSolverInputDoesNotSpendAOneShotWake() {
        for (int i = 0; i < 3; i++) {
            rest.seal(live, EMPTY, true);
            live.open();
        }
        assertEquals(dev.voidcraft.engine.body.Activity.COASTING, live.view().body(ONE).activity());
        rest.requestWake(TUG, "helm");
        var bad = new ForceFrame(new BodyId(999), 1, WorldVector.ZERO, WorldVector.ZERO,
                WorldVector.ZERO, WorldVector.ZERO);
        rest.seal(live, new StepInput(List.of(bad), BreakRules.ALL_BREAK, List.of(),
                EMPTY.nobodyNear(), new TreeMap<>()), true);
        rest.requestWake(TOW, "after submission");
        assertThrows(IllegalArgumentException.class, live::open);
        rest.seal(live, EMPTY, true);
        live.open();
        for (var id : List.of(ONE, TWO)) {
            assertEquals(dev.voidcraft.engine.body.Activity.AWAKE, live.view().body(id).activity());
        }
    }

    @Test
    void anIdenticalRequestDuringTheSolveSurvivesPublication() {
        for (int n = 0; n < 3; n++) {
            rest.seal(live, EMPTY, true);
            live.open();
        }
        rest.requestWake(TUG, "helm");
        rest.seal(live, EMPTY, true);
        rest.requestWake(TUG, "helm");
        live.open();
        rest.seal(live, EMPTY, true);
        live.open();
        assertEquals(dev.voidcraft.engine.body.Activity.AWAKE, live.view().body(ONE).activity());
        rest.seal(live, EMPTY, true);
        live.open();
        assertEquals(dev.voidcraft.engine.body.Activity.COASTING, live.view().body(ONE).activity());
    }

    @Test
    void retiringAHullDropsItsLinkAndCannotWakeAReplacement() {
        assertThrows(IllegalArgumentException.class, () -> rest.link(TUG, TUG));
        rest.link(TUG, TOW);
        view = new EngineView(HERE, 10, 30, 10, Map.of(TOW, view.hulls().get(TOW)));
        rest.seal(live, EMPTY, true);
        live.open();
        view = view(Activity.AWAKE, 3);
        rest.seal(live, EMPTY, true);
        assertTrue(live.open().orElseThrow().steps().stream().allMatch(step -> step.groups().isEmpty()));
    }
}
