package dev.voidcraft.engine.contact;

import static dev.voidcraft.engine.contact.Small.ARMOR;
import static dev.voidcraft.engine.contact.Small.ONE;
import static dev.voidcraft.engine.contact.Small.THREE;
import static dev.voidcraft.engine.contact.Small.TWO;
import static dev.voidcraft.engine.contact.Small.at;
import static dev.voidcraft.engine.contact.Small.box;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.HeldReason;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.ground.GroundState;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class LooseTipTest {
    /**
     * No initial sweep touches the post. The ram behind the beam turns its far end into the post.
     * Removing the narrow neck must not let those eight blocks disappear from this step's retry.
     */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void thePostStopsTheEndOfTheBeamEvenIfItIsComingLoose(boolean cut) {
        var region = Small.region(GroundSource.space());
        Small.add(region, ONE, BodyKind.HULL, box(ARMOR, 21, 1, 1), at(0, 0, 0, 0));
        Small.add(region, TWO, BodyKind.HULL, box(ARMOR, 4, 1, 4), at(17, 0, -4.01, 30));
        Small.add(region, THREE, BodyKind.FIXED, box(ARMOR, 1, 1, 1), at(20, 0, 1.02, 0));
        if (cut) {
            assertTrue(region.removeCell(ONE, new BlockCell(12, 0, 0)));
        }
        var result = region.step(StepInput.NONE);
        var splits = result.changes().stream().filter(Change.Split.class::isInstance).map(Change.Split.class::cast)
                .filter(split -> split.parent().equals(ONE)).toList();
        assertEquals(cut ? 1 : 0, splits.size());
        var tip = result.view().bodies().get(cut ? splits.get(0).child() : ONE);
        assertEquals(cut ? 8 : 21, tip.cells());
        double intoPost = tip.motion().toRegion(new ModelPoint(20.5, 0.5, 1)).z() - 1.02;
        assertTrue(intoPost <= 0.25, () -> "tip into post by " + intoPost + " m");
        assertTrue(result.groups().stream().anyMatch(group -> group.bodies().containsAll(List.of(ONE, TWO, THREE))),
                () -> "the post was never in the solve " + result.groups().stream().map(ContactGroup::bodies).toList());
    }

    @Test
    void aTipAboutToEnterAnUnknownCellWaitsWithItsParentAndTheRam() {
        class MissingPost implements GroundSource {
            boolean ready;

            @Override
            public GroundState state(int x, int y, int z) {
                return !ready && x == 20 && y == 0 && z == 2 ? GroundState.UNKNOWN : GroundState.EMPTY;
            }

            @Override
            public int material(int x, int y, int z) {
                return 0;
            }
        }
        var ground = new MissingPost();
        var region = Small.region(ground);
        var reference = Small.region(GroundSource.space());
        for (var run : List.of(region, reference)) {
            Small.add(run, ONE, BodyKind.HULL, box(ARMOR, 21, 1, 1), at(0, 0, 0.98, 0));
            Small.add(run, TWO, BodyKind.HULL, box(ARMOR, 4, 1, 4), at(17, 0, -3.03, 30));
            assertTrue(run.removeCell(ONE, new BlockCell(12, 0, 0)));
        }
        var expected = reference.step(StepInput.NONE);
        assertTrue(expected.changes().stream().anyMatch(Change.Split.class::isInstance));
        var held = region.step(StepInput.NONE);
        assertEquals(HeldReason.GROUND_UNKNOWN, held.view().body(ONE).held());
        assertEquals(HeldReason.GROUND_UNKNOWN, held.view().body(TWO).held());
        assertTrue(held.changes().stream().noneMatch(Change.Split.class::isInstance));
        ground.ready = true;
        var resumed = region.step(StepInput.NONE);
        assertEquals(expected.view().bodies().keySet(), resumed.view().bodies().keySet());
        expected.view().bodies().forEach((id, body) -> {
            assertEquals(body.motion(), resumed.view().body(id).motion());
            assertEquals(body.cells(), resumed.view().body(id).cells());
        });
    }

    @Test
    void anEmptySectionHintCannotChangeTheTimingOfAnUnrelatedImpact() {
        var checked = Small.region(new GroundSource() {
            @Override
            public GroundState state(int x, int y, int z) {
                return GroundState.EMPTY;
            }

            @Override
            public int material(int x, int y, int z) {
                return 0;
            }
        });
        var empty = Small.region(GroundSource.space());
        for (var run : List.of(checked, empty)) {
            Small.add(run, ONE, BodyKind.HULL, box(ARMOR, 21, 1, 1), at(0, 0, 0.98, 0));
            Small.add(run, TWO, BodyKind.HULL, box(ARMOR, 4, 1, 4), at(17, 0, -3.03, 30));
            assertTrue(run.removeCell(ONE, new BlockCell(12, 0, 0)));
        }
        var expected = empty.step(StepInput.NONE);
        var actual = checked.step(StepInput.NONE);
        assertEquals(expected.view().bodies(), actual.view().bodies());
        assertEquals(expected.changes(), actual.changes());
    }
}
