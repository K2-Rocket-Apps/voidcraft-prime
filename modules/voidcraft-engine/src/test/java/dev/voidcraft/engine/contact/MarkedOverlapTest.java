package dev.voidcraft.engine.contact;

import static dev.voidcraft.engine.contact.Small.ONE;
import static dev.voidcraft.engine.contact.Small.PLATE;
import static dev.voidcraft.engine.contact.Small.TWO;
import static dev.voidcraft.engine.contact.Small.at;
import static dev.voidcraft.engine.contact.Small.box;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.CellUse;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.ground.GroundState;
import dev.voidcraft.engine.lab.LabTables;
import dev.voidcraft.engine.material.Place;
import dev.voidcraft.model.space.BlockCell;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Blocks that are suddenly inside something. No motion put them there, so they push and break nothing. */
class MarkedOverlapTest {

    /** Ground that somebody builds in while the region runs. */
    private static final class Built implements GroundSource {

        private final Set<BlockCell> cells = new HashSet<>();
        private final int stone = Small.TABLE.number(LabTables.block("minecraft:stone"), Place.GROUND);

        @Override
        public GroundState state(int x, int y, int z) {
            return cells.contains(new BlockCell(x, y, z)) ? GroundState.BREAKABLE : GroundState.EMPTY;
        }

        @Override
        public int material(int x, int y, int z) {
            return cells.contains(new BlockCell(x, y, z)) ? stone : 0;
        }
    }

    private static int marked(StepResult result) {
        return result.groups().stream().mapToInt(group -> group.marked().size()).sum();
    }

    /** Runs until the two are apart and checks that nothing was lost and nobody was pushed. */
    private static void nothingHappens(EngineRegion region, BodyId hull, double speed, int steps) {
        StepResult first = region.step(StepInput.NONE);
        assertTrue(marked(first) > 0, "nothing is marked");
        StepResult last = first;
        for (int step = 0; step < steps; step++) {
            for (Change change : last.changes()) {
                assertFalse(change instanceof Change.CellLost || change instanceof Change.CellDamaged
                        || change instanceof Change.GroundLost, change::toString);
            }
            assertEquals(speed, Small.speed(region, hull), 1e-9);
            last = region.step(StepInput.NONE);
        }
        assertEquals(speed > 0 ? 0 : marked(first), marked(last), "the marks");
    }

    @ParameterizedTest
    @ValueSource(doubles = {0, 6})
    void aBlockAppearsInsideAHull(double speed) {
        Built ground = new Built();
        EngineRegion region = Small.region(ground);
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 3, 3, 3), at(0.4, 0.3, 0.2, speed));
        Small.run(region, StepInput.NONE, 2);
        ground.cells.add(new BlockCell(1, 1, 1));
        nothingHappens(region, ONE, speed, 60);
    }

    @ParameterizedTest
    @ValueSource(doubles = {0, 6})
    void aWallAppearsInsideAHull(double speed) {
        Built ground = new Built();
        EngineRegion region = Small.region(ground);
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 3, 3, 3), at(0.4, 0.3, 0.2, speed));
        Small.run(region, StepInput.NONE, 2);
        for (int x = -3; x < 7; x++) {
            for (int y = -3; y < 7; y++) {
                ground.cells.add(new BlockCell(x, y, 0));
            }
        }
        nothingHappens(region, ONE, speed, 60);
    }

    @ParameterizedTest
    @ValueSource(doubles = {0, 6})
    void aSecondShipAppearsInsideAHull(double speed) {
        EngineRegion region = Small.region(GroundSource.space());
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 3, 3, 3), at(0.4, 0.3, 0.2, speed));
        Small.run(region, StepInput.NONE, 2);
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 3, 3, 3), at(0, 0, 0, 0));
        nothingHappens(region, ONE, speed, 60);
        assertEquals(0, Small.speed(region, TWO), 1e-9);
    }

    @Test
    void aBlockTheServerRefusedToBreakIsGivenBack() {
        EngineRegion region = Small.region(GroundSource.space());
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 2, 2, 12), at(0, 0, -12.4, 60));
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 2, 2, 12), at(0, 0, 0, 0));
        Optional<Change.CellLost> gone = Optional.empty();
        for (int step = 0; step < 60 && gone.isEmpty(); step++) {
            gone = region.step(StepInput.NONE).changes().stream().filter(Change.CellLost.class::isInstance)
                    .map(Change.CellLost.class::cast).findFirst();
        }
        assertTrue(gone.isPresent(), "nothing broke");
        Small.run(region, StepInput.NONE, 120);
        double before = Small.speed(region, gone.get().body());
        assertTrue(region.giveBack(gone.get().body(), gone.get().cell(), gone.get().block()));
        assertFalse(region.giveBack(gone.get().body(), gone.get().cell(), gone.get().block()), "it is there already");
        assertEquals(1, region.givenBack());
        List<StepResult> after = Small.run(region, StepInput.NONE, 60);
        assertTrue(marked(after.get(0)) > 0, "it came back into the other hull");
        assertEquals(0, Small.lost(after, ONE) + Small.lost(after, TWO));
        assertEquals(before, Small.speed(region, gone.get().body()), 1e-3);
    }

    @Test
    void aCallerCanAskWhatIsInACell() {
        Built ground = new Built();
        ground.cells.add(new BlockCell(0, 0, 5));
        EngineRegion region = Small.region(ground);
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 1, 1, 2), at(0, 0, 0, 0));
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 1, 1, 1), at(0.4, 0, 3, 0));
        assertEquals(new CellUse(CellUse.Kind.BLOCK, Optional.of(ONE)), region.cellUse(ONE, new BlockCell(0, 0, 1)));
        assertEquals(new CellUse(CellUse.Kind.FREE, Optional.empty()), region.cellUse(ONE, new BlockCell(0, 0, 2)));
        assertEquals(new CellUse(CellUse.Kind.OTHER_BODY, Optional.of(TWO)),
                region.cellUse(ONE, new BlockCell(0, 0, 3)));
        assertEquals(new CellUse(CellUse.Kind.GROUND, Optional.empty()), region.cellUse(ONE, new BlockCell(0, 0, 5)));
    }
}
