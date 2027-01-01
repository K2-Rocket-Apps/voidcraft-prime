package dev.voidcraft.engine.contact;

import static dev.voidcraft.engine.contact.Small.ARMOR;
import static dev.voidcraft.engine.contact.Small.ONE;
import static dev.voidcraft.engine.contact.Small.PLATE;
import static dev.voidcraft.engine.contact.Small.TABLE;
import static dev.voidcraft.engine.contact.Small.at;
import static dev.voidcraft.engine.contact.Small.box;
import static dev.voidcraft.engine.contact.Small.into;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.lab.CrashLab;
import dev.voidcraft.engine.lab.CrashRun;
import dev.voidcraft.engine.lab.LabBody;
import dev.voidcraft.engine.lab.LabGround;
import dev.voidcraft.engine.lab.Meeting;
import dev.voidcraft.engine.lab.Scene;
import dev.voidcraft.engine.lab.Turn;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

/** A crash does not know how fast all around it flies, how far the origin is, or who shares its ground. */
class SameEverywhereTest {

    private static Scene ram() {
        return into("two bars, a bit aside", box(PLATE, 4, 4, 14), at(0, 0, -14.2, 60), BodyKind.HULL,
                box(PLATE, 4, 4, 14), at(0.4, 0.3, 0, 0)).lasting(240);
    }

    private static Scene corner() {
        return into("a corner of armor into a slab", box(ARMOR, 8, 8, 8),
                new BodyMotion(new WorldPoint(0, 0, -16), Turn.about(1, 1, 0, 40), new WorldVector(0, 0, 60),
                        WorldVector.ZERO), BodyKind.HULL, box(PLATE, 20, 20, 8),
                at(-6, -6, 0, 0)).lasting(240);
    }

    private static Scene pile() {
        return Scene.inSpace("three in a row", TABLE, List.of(
                LabBody.ship("one", box(PLATE, 5, 5, 8), at(0, 0, -8.2, 90)),
                LabBody.ship("two", box(PLATE, 5, 5, 8), at(0.4, 0.3, 0, 0)),
                LabBody.ship("three", box(PLATE, 5, 5, 8), at(-0.2, 0.6, 8.4, 0))),
                List.of(new Meeting("one", Optional.of("two"), new WorldVector(0, 0, 1))), 240);
    }

    static Stream<Scene> crashes() {
        return Stream.of(ram(), corner(), pile());
    }

    /** Within 1% of the blocks and of the energy, or one block where 1% is less than one. */
    private static void same(CrashRun still, CrashRun other) {
        int blocks = still.report().blocksLost();
        double damage = still.report().damage();
        System.out.println(String.format(Locale.ROOT, "%s: %d blocks and %.3f MJ, against %d and %.3f:"
                + " %.3f%% and %.3f%%",
                other.scene().title(), other.report().blocksLost(), other.report().damage() / 1e6, blocks, damage / 1e6,
                100.0 * (other.report().blocksLost() - blocks) / blocks,
                100.0 * (other.report().damage() - damage) / damage));
        assertTrue(blocks > 20, "only " + blocks + " blocks broke");
        assertEquals(blocks, other.report().blocksLost(), Math.max(1.0, 0.01 * blocks));
        assertEquals(damage, other.report().damage(), 0.01 * damage);
    }

    @ParameterizedTest
    @MethodSource("crashes")
    void aGroupAtOneSteadySpeedCrashesLikeOneThatStandsStill(Scene scene) {
        CrashRun still = Small.fault(CrashLab.run(scene));
        for (WorldVector speed : List.of(new WorldVector(0, 0, 200), new WorldVector(0, 0, -30),
                new WorldVector(140, -90, 110))) {
            same(still, Small.fault(CrashLab.run(scene.flying(speed))));
        }
    }

    @ParameterizedTest
    @MethodSource("crashes")
    void thirtyMillionBlocksOutACrashIsTheSame(Scene scene) {
        CrashRun near = Small.fault(CrashLab.run(scene));
        same(near, Small.fault(CrashLab.run(scene.renamed("far ", new WorldVector(3e7, 250, -3e7)))));
    }

    static Stream<Scene> turnable() {
        return Stream.of(ram(), into("a corner of armor through a beam", box(ARMOR, 6, 6, 6),
                new BodyMotion(new WorldPoint(0.31, 0.17, -11.7), Turn.about(1, 2, 0.4, 40),
                        new WorldVector(0, 0, 70), new WorldVector(0.3, 0, 1)), BodyKind.HULL, box(PLATE, 33, 3, 3),
                at(-12, 1, 0, -10)).lasting(240), pile());
    }

    /** The axes of the region mean nothing to two ships. Their crash is the same whichever way it faces. */
    @ParameterizedTest
    @MethodSource("turnable")
    void aCrashDoesNotCareWhichWayItFaces(Scene scene) {
        CrashRun still = Small.fault(CrashLab.run(scene));
        for (Rotation by : List.of(Turn.about(0, 0, 1, 30), Turn.about(1, 2, -1, 73), Turn.about(3, -1, 1, 200))) {
            CrashRun other = Small.fault(CrashLab.run(scene.turned(by)));
            same(still, other);
            assertEquals(still.report().blocksLost(), other.report().blocksLost());
            assertEquals(still.report().damage(), other.report().damage(), 1e-4 * still.report().damage());
        }
    }

    @Test
    void neighbouringLandingsKeepTheirSharedPackingOnReload() {
        var ground = LabGround.soil(TABLE);
        var original = Small.region(ground);
        var copy = Small.region(ground);
        for (int i = 0; i < 4; i++) {
            Small.add(original, new BodyId(i + 1), BodyKind.HULL, box(ARMOR, 3, 3, 3),
                    at(0.3 + 3.1 * i, 0.1, 0.4, 0).moving(new WorldVector(0, -30, 0)));
        }
        for (int i = 0; i < 3; i++) {
            original.step(StepInput.NONE);
        }
        var ships = original.view().bodies().keySet();
        ships.forEach(id -> copy.add(original.start(id)));
        ships.forEach(id -> copy.recall(original.remember(id)));
        for (int i = 0; i < 12; i++) {
            var expected = original.step(StepInput.NONE);
            var actual = copy.step(StepInput.NONE);
            for (BodyId id : ships) {
                assertEquals(expected.view().body(id).motion(), actual.view().body(id).motion());
            }
        }
    }

    /** Two boxes dig into the same soil a hand apart. The ground is one, and still they are two crashes. */
    @Test
    void groundNeverJoinsTwoBodies() {
        EngineRegion region = Small.region(LabGround.soil(TABLE));
        WorldVector down = new WorldVector(0, -30, 0);
        for (int at = 0; at < 4; at++) {
            Small.add(region, new BodyId(1 + at), BodyKind.HULL, box(ARMOR, 3, 3, 3),
                    at(0.3 + 3.1 * at, 0.1, 0.4, 0).moving(down));
        }
        Set<BodyId> dug = new HashSet<>();
        for (StepResult step : Small.run(region, StepInput.NONE, 60)) {
            for (ContactGroup group : step.groups()) {
                assertEquals(1, group.bodies().size(), () -> group.bodies() + " in step " + step.step());
                dug.addAll(group.bodies());
            }
        }
        assertEquals(4, dug.size());
        WorldPoint first = region.view().body(ONE).motion().pivot();
        assertTrue(first.y() < -1.0, "she only got to " + first);
    }
}
