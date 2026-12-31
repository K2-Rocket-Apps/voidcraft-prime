package dev.voidcraft.engine.contact;

import static dev.voidcraft.engine.contact.Small.ARMOR;
import static dev.voidcraft.engine.contact.Small.ONE;
import static dev.voidcraft.engine.contact.Small.PLATE;
import static dev.voidcraft.engine.contact.Small.add;
import static dev.voidcraft.engine.contact.Small.box;
import static dev.voidcraft.engine.contact.Small.region;
import static dev.voidcraft.engine.contact.Small.run;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.force.ForceFrame;
import dev.voidcraft.engine.force.Gravity;
import dev.voidcraft.engine.lab.LabGround;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/** Which cells of the ground a body stands on is told once each, and ground that cannot break does not. */
class GroundUnderHerTest {

    private static final WorldVector UP = new WorldVector(0, 1, 0);

    private static BodyMotion above(double height, double speed) {
        return BodyMotion.still(new WorldPoint(0, height, 0), Rotation.IDENTITY).moving(UP.scaled(-speed));
    }

    private static Stream<Change> changes(List<StepResult> results) {
        return results.stream().flatMap(result -> result.changes().stream());
    }

    @Test
    void eachCellSheComesToStandOnIsToldOnce() {
        EngineRegion region = region(LabGround.rock(Small.TABLE), Gravity.DOWN);
        add(region, ONE, BodyKind.HULL, box(PLATE, 3, 1, 2), above(0.5, 0));
        List<StepResult> results = run(region, StepInput.NONE, 5 * 60);
        List<BlockCell> on = changes(results).filter(Change.OnGround.class::isInstance)
                .map(change -> ((Change.OnGround) change).cell()).toList();
        assertEquals(List.of(new BlockCell(0, -1, 0), new BlockCell(1, -1, 0), new BlockCell(2, -1, 0),
                new BlockCell(0, -1, 1), new BlockCell(1, -1, 1), new BlockCell(2, -1, 1)), on);
        assertEquals(0, changes(results).filter(Change.OffGround.class::isInstance).count());
    }

    @Test
    void theCellsSheLeavesAreToldOnce() {
        EngineRegion region = region(LabGround.rock(Small.TABLE), Gravity.DOWN);
        add(region, ONE, BodyKind.HULL, box(PLATE, 3, 1, 2), above(0.02, 0));
        run(region, StepInput.NONE, 5 * 60);
        List<StepResult> results = run(region, StepInput.of(ForceFrame.of(ONE, 1, UP.scaled(2e5))), 60);
        assertEquals(6, changes(results).filter(Change.OffGround.class::isInstance).count());
        assertEquals(0, changes(results).filter(Change.OnGround.class::isInstance).count());
    }

    /** A cell that breaks under her bears her no more, and she says so in that step. */
    @Test
    void aCellThatBreaksUnderHerIsLeft() {
        EngineRegion region = region(LabGround.soil(Small.TABLE), Gravity.DOWN);
        add(region, ONE, BodyKind.HULL, box(ARMOR, 1, 50, 1), above(0.02, 1));
        List<StepResult> results = run(region, StepInput.NONE, 5 * 60);
        long broken = changes(results).filter(Change.GroundLost.class::isInstance).count();
        assertTrue(broken >= 1, "nothing broke under 500 kN");
        assertEquals(broken, changes(results).filter(Change.OffGround.class::isInstance).count());
        assertEquals(broken + 1, changes(results).filter(Change.OnGround.class::isInstance).count());
        for (StepResult result : results) {
            assertEquals(changes(List.of(result)).filter(Change.GroundLost.class::isInstance)
                    .map(change -> ((Change.GroundLost) change).cell()).toList(),
                    changes(List.of(result)).filter(Change.OffGround.class::isInstance)
                            .map(change -> ((Change.OffGround) change).cell()).toList());
        }
    }

    @Test
    void aWallBesideHerIsNotGroundSheStandsOn() {
        EngineRegion region = region(LabGround.wall(Small.TABLE, false));
        add(region, ONE, BodyKind.HULL, box(PLATE, 2, 1, 4), new BodyMotion(new WorldPoint(0, 5, -4.5),
                Rotation.IDENTITY, new WorldVector(0, 0, 5), WorldVector.ZERO));
        List<StepResult> results = run(region, StepInput.NONE, 2 * 60);
        assertTrue(results.stream().anyMatch(result -> !result.groups().isEmpty()), "she did not hit it");
        assertEquals(0, changes(results).filter(Change.OnGround.class::isInstance).count());
    }

    /** Rigid soil: her armor breaks on it, and not one cell of it goes. Soil that may break gives, and she holds. */
    @Test
    void rigidGroundDoesNotBreak() {
        for (LabGround ground : List.of(LabGround.soil(Small.TABLE), LabGround.soil(Small.TABLE).rigid())) {
            EngineRegion region = region(ground);
            add(region, ONE, BodyKind.HULL, box(ARMOR, 1, 9, 1), above(0.1, 150));
            List<StepResult> results = run(region, StepInput.NONE, 60);
            long broken = changes(results).filter(change -> change instanceof Change.GroundLost
                    || change instanceof Change.GroundDamaged).count();
            boolean rigid = ground.toString().contains("cannot");
            assertEquals(rigid, broken == 0, ground + ": " + broken + " cells of it were touched");
            // 101 MJ, and a block of armor takes 80.
            assertEquals(rigid ? 1 : 0, Small.lost(results, ONE), ground.toString());
            assertTrue(region.view().body(ONE).motion().velocity().length() < 0.05 * 150, "she comes off " + ground);
        }
    }
}
