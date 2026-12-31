package dev.voidcraft.engine.contact;

import static dev.voidcraft.engine.contact.Small.AHEAD;
import static dev.voidcraft.engine.contact.Small.ARMOR;
import static dev.voidcraft.engine.contact.Small.ONE;
import static dev.voidcraft.engine.contact.Small.PLATE;
import static dev.voidcraft.engine.contact.Small.TABLE;
import static dev.voidcraft.engine.contact.Small.THREE;
import static dev.voidcraft.engine.contact.Small.TWO;
import static dev.voidcraft.engine.contact.Small.add;
import static dev.voidcraft.engine.contact.Small.box;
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
import dev.voidcraft.engine.force.ForceFrame;
import dev.voidcraft.engine.force.Gravity;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.lab.Approach;
import dev.voidcraft.engine.lab.CrashLab;
import dev.voidcraft.engine.lab.CrashReport;
import dev.voidcraft.engine.lab.Fault;
import dev.voidcraft.engine.lab.LabBody;
import dev.voidcraft.engine.lab.LabGround;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.Meeting;
import dev.voidcraft.engine.lab.Scene;
import dev.voidcraft.engine.lab.Turn;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Three bodies and more that touch each other. None of them gets anywhere without work, and what is done to two of them
 * may not press a third one into anybody.
 */
class PileTest {

    @Test
    void twoCornersCanBiteBetweenTheEndsOfOneStep() {
        EngineRegion region = region(GroundSource.space());
        LabHull block = box(ARMOR, 1, 1, 1);
        add(region, ONE, BodyKind.HULL, block, Small.at(0, 0, 0, 0));
        add(region, TWO, BodyKind.HULL, block, new BodyMotion(new WorldPoint(-1.02, 0, 0.87),
                Rotation.IDENTITY, new WorldVector(9, 0, 9), WorldVector.ZERO));
        // Both endpoints miss. Halfway through the step the two blocks would overlap by 5.5 cm.
        StepResult hit = region.step(StepInput.NONE);
        assertEquals(1, hit.groups().stream().mapToInt(group -> group.touches().size()).sum());
    }

    @Test
    void returningCornersCanBiteBeforeTheirOldContactExpires() {
        EngineRegion region = region(GroundSource.space());
        LabHull block = box(ARMOR, 1, 1, 1);
        add(region, ONE, BodyKind.HULL, block, Small.at(0, 0, 0, 0));
        add(region, TWO, BodyKind.HULL, block, Small.at(-0.999, 0, 0.936, 0));
        region.step(StepInput.NONE);
        region.step(StepInput.of(new ForceFrame(TWO, 2, WorldVector.ZERO, WorldVector.ZERO,
                new WorldVector(-660, 0, 0), WorldVector.ZERO)));
        // The corner sweeps from x = -0.010 to +0.157. It overlaps by 54 mm on z
        // on entry and passes the edge before the middle of this step.
        region.step(StepInput.of(new ForceFrame(TWO, 3, WorldVector.ZERO, WorldVector.ZERO,
                new WorldVector(10_660, 0, 10_000), WorldVector.ZERO)));
        assertTrue(region.view().body(ONE).motion().velocity().x() > 0.0);
    }

    private static final int SECOND = 60;
    /** How deep the solver may leave two blocks in each other, which is less than the judge allows. */
    private static final double ROOM = 0.2 + 1e-6;

    private static BodyMotion down(double x, double y, double z) {
        return BodyMotion.still(new WorldPoint(x, y, z), Rotation.IDENTITY).moving(new WorldVector(0, -0.5, 0));
    }

    private static double height(EngineRegion region, BodyId body) {
        return region.view().body(body).motion().pivot().y();
    }

    /** A plate of 8 by 8, a smaller block on one half of it and one on top of that, all set down at half a metre. */
    @Test
    void aPileDoesNotSinkIntoTheRockItLiesOn() {
        EngineRegion region = region(LabGround.rock(TABLE), Gravity.DOWN);
        add(region, ONE, BodyKind.HULL, box(PLATE, 8, 2, 8), down(0, 0.02, 0));
        add(region, TWO, BodyKind.HULL, box(PLATE, 4, 2, 4), down(3, 2.04, 1));
        add(region, THREE, BodyKind.HULL, box(PLATE, 2, 2, 2), down(4, 4.06, 2));
        List<StepResult> landing = run(region, StepInput.NONE, 5 * SECOND);
        double[] then = {height(region, ONE), height(region, TWO), height(region, THREE)};
        List<StepResult> lying = run(region, StepInput.NONE, 20 * SECOND);
        BodyId[] ids = {ONE, TWO, THREE};
        for (int body = 0; body < 3; body++) {
            double moved = height(region, ids[body]) - then[body];
            assertEquals(0.0, moved, 1e-3, ids[body] + " moved " + moved + " up in 20 seconds");
            assertEquals(0.0, worn(lying, ids[body]), 1e-3, ids[body] + " is worn by lying still");
        }
        assertTrue(then[0] > -0.2 && worn(landing, ONE) < 1.0, () -> "the lowest one landed at " + then[0]);
    }

    /**
     * A beam of ten blocks with a foot under its far end, so it leans, and a weight on the end that lies on the rock.
     * The blocks at the foot are pushed hard while the beam hardly goes up there, because the weight turns it back.
     */
    @Test
    void aBeamThatLeansUnderAWeightLiesStill() {
        LabHull.Builder beam = LabHull.builder("a beam with a foot");
        for (int x = 0; x < 2; x++) {
            for (int z = 0; z < 10; z++) {
                beam.put(x, 1, z, ARMOR);
            }
            beam.put(x, 0, 9, ARMOR);
        }
        Rotation lean = Turn.about(1, 0, 0, -Math.toDegrees(Math.asin(1.0 / 9.0)));
        BodyMotion lying = BodyMotion.still(new WorldPoint(0, -0.95, 0), lean);
        EngineRegion region = region(LabGround.rock(TABLE), Gravity.DOWN);
        add(region, ONE, BodyKind.HULL, beam.build(), lying);
        add(region, TWO, BodyKind.HULL, box(ARMOR, 2, 3, 2),
                BodyMotion.still(lying.toRegion(new ModelPoint(0, 2.02, 1)), lean));
        run(region, StepInput.NONE, 15 * SECOND);
        BodyMotion one = region.view().body(ONE).motion();
        BodyMotion two = region.view().body(TWO).motion();
        run(region, StepInput.NONE, 5 * SECOND);
        assertEquals(0.0, region.view().body(ONE).motion().pivot().minus(one.pivot()).length(), 1e-3,
                "the beam went on in 5 seconds");
        assertEquals(0.0, region.view().body(TWO).motion().pivot().minus(two.pivot()).length(), 1e-3,
                "the weight went on in 5 seconds");
        assertEquals(Activity.RESTING, region.view().body(ONE).activity());
    }

    /**
     * Six hollow boxes run into each other one behind the other, so the ones in the middle are pressed from both sides.
     * How fast any two of them come apart is not asked here, because the others push them; that is for crashes of two.
     */
    @ParameterizedTest(name = "at {0} m/s")
    @ValueSource(doubles = {30.0, 60.0})
    void blocksInAPileHaveRoomWhoeverPushes(double speed) {
        List<String> refused = new ArrayList<>();
        for (int seed = 1; seed <= 20; seed++) {
            CrashReport report = CrashLab.run(row(new Random(seed), speed, "row " + seed)).report();
            if (report.worstOverlap() > ROOM || report.faults().stream().anyMatch(fault -> fault.kind()
                    != Fault.Kind.BOUNCED && fault.kind() != Fault.Kind.BROKE_TOO_LATE)) {
                refused.add(report.text());
            }
        }
        assertEquals(0, refused.size(), () -> refused.size() + " of 20 refused\n" + String.join("\n", refused));
    }

    private static Scene row(Random random, double speed, String title) {
        List<LabBody> boxes = new ArrayList<>();
        List<Meeting> meetings = new ArrayList<>();
        double z = 0.0;
        for (int box = 0; box < 6; box++) {
            LabHull hull = hollow("box " + box, random);
            Rotation turn = Turn.about(0, 1, 0, 60 * random.nextDouble() - 30);
            BodyMotion at = Approach.centredAt(hull, TABLE, turn, new WorldPoint(3 * random.nextDouble() - 1.5,
                    2 * random.nextDouble() - 1, 0));
            if (box > 0) {
                z -= Approach.reach(hull, TABLE, turn, AHEAD) + 1;
                meetings.add(new Meeting("box " + box, Optional.of("box " + (box - 1)), AHEAD));
            }
            boxes.add(LabBody.ship("box " + box, hull, new BodyMotion(new WorldPoint(at.pivot().x(), at.pivot().y(), z),
                    turn, AHEAD.scaled(box == 0 ? 0 : speed), WorldVector.ZERO)));
            z -= Approach.reach(hull, TABLE, turn, AHEAD.scaled(-1));
        }
        return Scene.inSpace(title, TABLE, boxes, meetings, 200);
    }

    private static LabHull hollow(String name, Random random) {
        LabHull.Builder hull = LabHull.builder(name);
        int wide = 4 + random.nextInt(4);
        int high = 3 + random.nextInt(3);
        int deep = 5 + random.nextInt(6);
        for (int x = 0; x < wide; x++) {
            for (int y = 0; y < high; y++) {
                for (int z = 0; z < deep; z++) {
                    if (x == 0 || y == 0 || z == 0 || x == wide - 1 || y == high - 1 || z == deep - 1) {
                        hull.put(x, y, z, random.nextInt(12) == 0 ? ARMOR : PLATE);
                    }
                }
            }
        }
        return hull.build();
    }
}
