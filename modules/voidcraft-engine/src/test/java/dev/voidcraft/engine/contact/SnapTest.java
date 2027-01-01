package dev.voidcraft.engine.contact;

import static dev.voidcraft.engine.contact.Small.ARMOR;
import static dev.voidcraft.engine.contact.Small.ONE;
import static dev.voidcraft.engine.contact.Small.PLATE;
import static dev.voidcraft.engine.contact.Small.TWO;
import static dev.voidcraft.engine.contact.Small.at;
import static dev.voidcraft.engine.contact.Small.box;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.RegionConfig;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.force.ForceFrame;
import dev.voidcraft.engine.force.Gravity;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.lab.CrashLab;
import dev.voidcraft.engine.lab.CrashRun;
import dev.voidcraft.engine.lab.LabGround;
import dev.voidcraft.engine.lab.LabHull;
import dev.voidcraft.engine.lab.Scene;
import dev.voidcraft.engine.lab.Turn;
import dev.voidcraft.engine.material.MaterialTable;
import dev.voidcraft.engine.rule.BreakRule;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Beams that fly sideways into the end of a long post, worked out by hand.
 *
 * <p>The post is one plate thick and gives way with 4 MN. The beam brings each of its plates, 1,000 kg, to her own
 * speed as well, which takes 1,000 v² N more. The beam is armour: 1,000 kg a block, and across one of its joints it
 * holds 9 MN of pull and 2.3 MN of shear and tears with 32 MJ. One that is 33 long and 2 high has 66 t. Beside the post
 * its shorter end is 16 long, so the plane there has to pass on 16/33 of the push F to slow that end down with the
 * rest, and to hold it straight. For F = 4 MN that is
 * <ul>
 * <li>1.94 MN sideways, of the 4.6 MN it holds: 0.42;
 * <li>1.94 MN x 8 m = 15.5 MNm of bending, of the 9 MN x 2 x 2 / 4 = 9 MNm it holds: 1.72.
 * </ul>
 * Together that is 2.15 times what it holds. So it passes on what comes of 1.864 MN, and all beyond that adds up.
 * After a time t in which the beam became slower by u, that is a push of P = 16/33 (66 t x u - 1.864 MN x t) and a
 * twist of 8 m x P. They would move the end (32 t) and the rest (34 t, 830 t m²) apart with P² x 1.943e-4 J. The two
 * joints of the plane take 64 MJ, so P has to be 574 kNs, and u = 17.9 + 28.2 t.
 *
 * <p>With F = 4 MN + 1,000 v² the speed is 63.2 tan(atan(v / 63.2) - 0.958 t). From 80 m/s both are true after 0.175
 * s, at 57 m/s.
 */
class SnapTest {

    private static final double STEP = 1.0 / 60.0;

    private static LabHull beam(BlockTypeId block, int length, int high) {
        return box(block, length, 1, high);
    }

    /** The beam is in front of the post, its middle block just before the end of it. */
    private static Scene onPost(int length, int high, double speed) {
        return Small.into("beam " + length + " x " + high + " on a post at " + speed + " m/s",
                beam(ARMOR, length, high), at(-(length / 2), 0, -high - 0.01, speed), BodyKind.FIXED,
                box(PLATE, 1, 1, 170), at(0, 0, 0, 0));
    }

    private static List<Change.Split> splits(Stream<Change> changes) {
        return changes.filter(Change.Split.class::isInstance).map(Change.Split.class::cast).toList();
    }

    private static List<Change.Split> splits(List<StepResult> steps) {
        return splits(steps.stream().flatMap(step -> step.changes().stream()));
    }

    private static List<Change.Split> splits(CrashRun run) {
        return splits(run.recording().steps().stream().flatMap(step -> step.changes().stream()));
    }

    @Test
    void aBeamBreaksBesideThePost() {
        CrashRun run = Small.clean(onPost(33, 2, 80));
        List<Change.Split> splits = splits(run);
        assertEquals(1, splits.size(), run.report()::text);
        Change.Split split = splits.get(0);
        assertEquals(32, split.cells().count());
        boolean low = split.cells().contains(new BlockCell(0, 0, 0));
        for (int x = 0; x < 33; x++) {
            assertEquals(low ? x < 16 : x > 16,
                    split.cells().contains(new BlockCell(x, 0, 1)), "layer " + x);
        }
        double seconds = (split.step() - run.report().meeting().touchedAt()) * STEP;
        assertEquals(0.175, seconds, 0.025);
    }

    /**
     * In the step she breaks, the tear work of the plane comes off the motion of the two, and off nothing else. The
     * steel hooked around the post tears in later steps.
     */
    @Test
    void theHitPaysForThePlane() {
        EngineRegion region = Small.region(GroundSource.space());
        Small.add(region, ONE, BodyKind.HULL, beam(ARMOR, 33, 2), at(-16, 0, -2.01, 80));
        Small.add(region, TWO, BodyKind.FIXED, box(PLATE, 1, 1, 170), at(0, 0, 0, 0));
        List<Double> torn = new ArrayList<>();
        for (StepResult step : Small.run(region, StepInput.NONE, 60)) {
            for (ContactGroup group : step.groups()) {
                if (!splits(List.of(step)).isEmpty()) {
                    torn.add(group.ledger().spent(EnergyLine.TEARING));
                    double shown = group.patches().stream().mapToDouble(ContactPatch::tearing).sum();
                    assertEquals(group.ledger().spent(EnergyLine.TEARING), shown + group.rest().tearing(), 1e-6,
                            "the joint work belongs in the contact report too");
                }
                assertEquals(0.0, group.ledger().energyResidual(), 1.0);
            }
        }
        assertEquals(1, torn.size());
        assertEquals(64e6, torn.get(0), 1.0);
    }

    /**
     * The hit has to pay the 64 MJ when the time comes, so 66 t have to have 44 m/s left. From 68 m/s they just have:
     * the sums meet after 0.22 s.
     */
    @Test
    void aHitThatCanNotPayBreaksNothing() {
        assertEquals(List.of(), splits(Small.clean(onPost(33, 2, 40))));
        assertEquals(List.of(), splits(Small.clean(onPost(33, 2, 62))));
        // Later on her outer half breaks a piece off the post.
        assertEquals(1, splits(Small.clean(onPost(33, 2, 75))).stream().filter(split -> split.parent().equals(ONE))
                .count());
    }

    /**
     * 17 long and 4 high: 32 t of 68 t beside the post. At 70 m/s the push is 8.9 MN, so 4.19 of the 9.2 MN sideways
     * and 16.8 of the 36 MNm the plane holds. That is 0.92 and gets less from then on. The 167 MJ could pay the 128 MJ
     * of the plane.
     */
    @Test
    void aBeamThatHoldsThePushNeverBreaks() {
        assertEquals(List.of(), splits(Small.clean(onPost(17, 4, 70))));
    }

    /** Three crashes far apart are solved on several threads, and nothing about them changes, down to the last bit. */
    @Test
    void sheSnapsTheSameOnEveryNumberOfThreads() {
        List<List<Change>> runs = new ArrayList<>();
        for (int workers : new int[] {1, 2, 4, 8}) {
            EngineRegion region = new EngineRegion(RegionConfig.STANDARD.withWorkers(workers), Small.TABLE,
                    GroundSource.space(), List.of());
            for (int at = 0; at < 3; at++) {
                Small.add(region, new BodyId(1 + 2 * at), BodyKind.HULL, beam(ARMOR, 33, 2),
                        at(200 * at - 16, 0, -2.01, 80 + at));
                Small.add(region, new BodyId(2 + 2 * at), BodyKind.FIXED, box(PLATE, 1, 1, 170),
                        at(200 * at, 0, 0, 0));
            }
            runs.add(Small.run(region, StepInput.NONE, 40).stream().flatMap(step -> step.changes().stream())
                    .toList());
        }
        assertEquals(3, splits(runs.get(0).stream()).size());
        runs.forEach(run -> assertEquals(runs.get(0), run));
    }

    /**
     * Where the two are, which way they face and how fast all around them flies means nothing: she snaps in the same
     * step and at the same plane.
     */
    @Test
    void sheSnapsTheSameEverywhere() {
        Scene scene = Small.into("a beam into the end of a bar", beam(ARMOR, 33, 2), at(-16, 0, -2.01, 90),
                BodyKind.HULL, box(PLATE, 3, 3, 170), at(-1, -1, 0, 0));
        List<Change.Split> here = splits(CrashLab.run(scene));
        assertEquals(1, here.size());
        for (Scene other : List.of(scene.flying(new WorldVector(140, -90, 110)),
                scene.renamed("far ", new WorldVector(3e7, 250, -3e7)), scene.turned(Turn.about(1, 2, -1, 73)),
                scene.turned(Turn.about(3, -1, 1, 200)))) {
            List<Change.Split> there = splits(CrashLab.run(other));
            assertEquals(1, there.size(), other.title());
            assertEquals(here.get(0).step(), there.get(0).step(), other.title());
            assertEquals(here.get(0).cells(), there.get(0).cells(), other.title());
        }
    }

    /**
     * The two planes beside the post are loaded alike, and the first of them breaks. The rounding of a crash that was
     * turned may not choose the other one.
     */
    @Test
    void ofTwoPlanesThatAreAlikeTheFirstBreaks() {
        Scene scene = onPost(33, 2, 80);
        List<Change.Split> here = splits(CrashLab.run(scene));
        for (int turn = 1; turn <= 12; turn++) {
            List<Change.Split> there = splits(CrashLab.run(scene.turned(Turn.about(turn, 3 - turn, 2, 29 * turn))));
            assertEquals(here.get(0).step(), there.get(0).step(), "turned the way " + turn);
            assertEquals(here.get(0).cells(), there.get(0).cells(), "turned the way " + turn);
        }
    }

    /**
     * One number in the config makes every plane dearer. It may not make them cheaper, or a landing could pay for one.
     */
    @Test
    void theWorkOfAPlaneMayBeRaisedAndNotLowered() {
        Scene scene = onPost(33, 2, 80);
        assertEquals(1, splits(Small.fault(CrashLab.run(scene.with(RegionConfig.STANDARD.withSnapWork(1.2))))).size());
        // 57 m/s of 66 t are 107 MJ, and the plane takes 128.
        assertEquals(List.of(), splits(Small.fault(CrashLab.run(scene.with(RegionConfig.STANDARD.withSnapWork(2))))));
        assertThrows(IllegalArgumentException.class, () -> RegionConfig.STANDARD.withSnapWork(0.99));
        assertThrows(IllegalArgumentException.class, () -> RegionConfig.STANDARD.withSnapWork(Double.NaN));
    }

    /** End on, a bar of plates is squeezed with 4 MN where it holds 0.75. That crushes it and does not part it. */
    @ParameterizedTest
    @ValueSource(doubles = {30, 60, 100})
    void aPushThatOnlySqueezesBreaksNothing(double speed) {
        CrashRun run = Small.clean(Small.into("bar end on at " + speed, box(PLATE, 1, 1, 40),
                at(0, 0, -40.01, speed), BodyKind.FIXED, box(ARMOR, 1, 1, 4), at(0, 0, 0, 0)));
        assertEquals(List.of(), splits(run));
        assertTrue(run.report().meeting().damage() > 10e6, run.report()::text);
    }

    /**
     * A beam of plates 33 long and 2 high lies on two stones under its ends. Its weight bends it with 2.67 MNm, and it
     * holds 0.75.
     */
    @Test
    void weightNeverBreaksABeam() {
        MaterialTable table = Small.TABLE;
        EngineRegion region = Small.region(LabGround.rock(table), Gravity.DOWN);
        BlockTypeId stone = ARMOR;
        LabHull.Builder bridge = LabHull.builder("bridge");
        for (int z = 0; z < 33; z++) {
            bridge.put(0, 1, z, PLATE).put(0, 2, z, PLATE);
        }
        bridge.put(0, 0, 0, stone).put(0, 0, 32, stone);
        Small.add(region, ONE, BodyKind.HULL, bridge.build(), at(0.5, 0.01, 0.5, 0));
        List<StepResult> steps = Small.run(region, StepInput.NONE, 1200);
        assertEquals(List.of(), splits(steps));
        assertEquals(68, region.view().body(ONE).cells());
    }

    /**
     * An engine presses the beam on the post with 8 MN, twice what the post holds. So the post is crushed as in the
     * crash and loads the beam as much, for as long as it takes. But the two met at 0.5 m/s, and no engine pays for a
     * plane.
     */
    @Test
    void anEngineNeverBreaksABeam() {
        EngineRegion region = Small.region(GroundSource.space());
        Small.add(region, ONE, BodyKind.HULL, beam(ARMOR, 33, 2), at(-16, 0, -2.01, 0.5));
        Small.add(region, TWO, BodyKind.FIXED, box(PLATE, 1, 1, 170), at(0, 0, 0, 0));
        List<StepResult> steps = new ArrayList<>();
        for (int step = 0; step < 100; step++) {
            steps.add(region.step(StepInput.of(ForceFrame.of(ONE, region.view().step() + 1,
                    new WorldVector(0, 0, 8e6)))));
        }
        assertTrue(Small.speed(region, ONE) > 50, "the engine did not get it going");
        assertTrue(Small.lost(steps, TWO) > 40, "the post did not give way");
        assertEquals(List.of(), splits(steps));
    }

    /** The same crash, and the post flies. Then a beam breaks as well, unless the rules say that it does not. */
    @Test
    void aProtectedShipDoesNotSnap() {
        assertEquals(1, posted(110, 0, BreakRule.BREAKS));
        assertEquals(0, posted(110, 0, BreakRule.HOLDS));
        assertEquals(1, posted(0, 110, BreakRule.BREAKS));
        assertEquals(0, posted(0, 110, BreakRule.HOLDS));
        // She is protected as long as she did not drive into the other one.
        assertEquals(1, posted(110, 0, BreakRule.HOLDS_UNLESS_SHE_DROVE));
        assertEquals(0, posted(0, 110, BreakRule.HOLDS_UNLESS_SHE_DROVE));
    }

    private static int posted(double beam, double post, BreakRule rule) {
        EngineRegion region = Small.region(GroundSource.space());
        Small.add(region, ONE, BodyKind.HULL, beam(ARMOR, 33, 2), at(-16, 0, -2.01, beam));
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 1, 1, 170), at(0, 0, 0, -post));
        return splits(Small.run(region, Small.rules(Map.of(ONE, rule)), 60)).size();
    }
}
