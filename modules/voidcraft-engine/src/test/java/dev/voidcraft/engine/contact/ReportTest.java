package dev.voidcraft.engine.contact;

import static dev.voidcraft.engine.contact.Small.ONE;
import static dev.voidcraft.engine.contact.Small.PLATE;
import static dev.voidcraft.engine.contact.Small.TWO;
import static dev.voidcraft.engine.contact.Small.at;
import static dev.voidcraft.engine.contact.Small.box;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.EngineRegion;
import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.StepResult;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.body.ContactSpeedChange;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.rule.BreakRule;
import dev.voidcraft.engine.rule.ContactAnswer;
import dev.voidcraft.engine.rule.PairRule;
import dev.voidcraft.model.space.BlockFacing;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/** What a step says of a crash: patches, lost cells, speed from contacts, the ledger, and data for later research. */
class ReportTest {

    private static final int STEPS = 40;

    /** A box of 12 x 12 x 8 at an odd angle into another one, 1,152 t each, at 45 m/s. */
    private static EngineRegion region() {
        EngineRegion region = Small.region(GroundSource.space());
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 12, 12, 8), new BodyMotion(new WorldPoint(3, 2, -14),
                Rotation.ofAxisAngle(0.6, 0.8, 0, 0.3), new WorldVector(0, 0, 45), new WorldVector(0, 0.1, 0)));
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 12, 12, 8), at(0, 0, 0, 0));
        return region;
    }

    @Test
    void theBiggestPatchesAreNamedAndTheRestIsSummed() {
        List<StepResult> results = Small.run(region(), StepInput.NONE, STEPS);
        int most = 0;
        for (StepResult result : results) {
            for (ContactGroup group : result.groups()) {
                assertTrue(group.patches().size() <= 24);
                most = Math.max(most, group.patches().size());
                double crushing = group.rest().crushing();
                double tearing = group.rest().tearing();
                double rubbing = group.rest().rubbing();
                int lost = group.rest().cellsLost();
                double last = Double.POSITIVE_INFINITY;
                for (ContactPatch patch : group.patches()) {
                    double work = patch.crushing() + patch.tearing() + patch.rubbing();
                    assertTrue(work <= last, "the biggest comes first");
                    last = work;
                    crushing += patch.crushing();
                    tearing += patch.tearing();
                    rubbing += patch.rubbing();
                    lost += patch.cellsLost();
                    assertEquals(result.step(), patch.step());
                    assertEquals(new ContactId(ONE, Optional.of(TWO), 1), patch.contact());
                    assertEquals(PatchKind.HULL, patch.kind());
                    assertEquals(1, patch.direction().length(), 1e-9);
                    assertEquals(PLATE, patch.first());
                    assertEquals(PLATE, patch.second());
                    assertEquals(1.0, patch.answer().firstShare(), 0.05);
                }
                StepLedger ledger = group.ledger();
                assertEquals(ledger.spent(EnergyLine.CRUSHING), crushing, 1e-6 * crushing + 1e-6);
                assertEquals(ledger.spent(EnergyLine.TEARING), tearing, 1e-6 * tearing + 1e-6);
                assertEquals(ledger.spent(EnergyLine.RUBBING), rubbing, 1e-6 * rubbing + 1e-6);
                assertEquals(result.changes().stream().filter(Change.CellLost.class::isInstance).count(), lost);
            }
        }
        assertTrue(most > 1, "there was only ever " + most + " patch");
    }

    @Test
    void everyLostCellNamesItsContactItsCauseAndItsRule() {
        List<Change.CellLost> gone = Small.run(region(), StepInput.NONE, STEPS).stream()
                .flatMap(result -> result.changes().stream()).filter(Change.CellLost.class::isInstance)
                .map(Change.CellLost.class::cast).toList();
        assertTrue(gone.size() > 50, "only " + gone.size() + " cells were lost");
        for (Change.CellLost cell : gone) {
            assertTrue(cell.cause() != LossCause.TAKEN);
            assertEquals(Optional.of(new ContactId(ONE, Optional.of(TWO), 1)), cell.contact());
            ContactAnswer answer = cell.answer().orElseThrow();
            assertEquals(new PairRule(BreakRule.BREAKS, BreakRule.BREAKS, false), answer.rule());
            assertEquals(0.0, answer.secondShare(), 0.05);
        }
    }

    @Test
    void theLedgerClosesInEveryStep() {
        int ledgers = 0;
        for (StepResult result : Small.run(region(), StepInput.NONE, STEPS)) {
            for (ContactGroup group : result.groups()) {
                StepLedger ledger = group.ledger();
                assertEquals(List.of(ONE, TWO), group.bodies());
                assertEquals(0, ledger.energyResidual(), 0.002 * 0.5 * 576_000 * 45 * 45);
                assertTrue(ledger.momentumResidual().length() < 1e-6 * 1_152_000 * 45, ledger::toString);
                ledgers++;
            }
        }
        assertTrue(ledgers > 20, "there were " + ledgers + " ledgers");
    }

    /** The speed contacts gave each body, times her weight, is what she lost to the other. */
    @Test
    void theSpeedFromContactsIsGivenForEachOtherBody() {
        EngineRegion region = region();
        double mass = region.view().body(ONE).mass().kilograms();
        WorldVector before = region.view().body(ONE).motion().velocity();
        for (StepResult result : Small.run(region, StepInput.NONE, 20)) {
            List<ContactSpeedChange> pushed = result.view().body(ONE).fromContacts();
            if (result.view().body(ONE).mass().kilograms() == mass) {
                WorldVector now = result.view().body(ONE).motion().velocity();
                WorldVector sum = pushed.isEmpty() ? WorldVector.ZERO : pushed.get(0).velocity();
                assertTrue(now.minus(before).minus(sum).length() < 1e-9, () -> "not told: " + now + " " + sum);
            }
            pushed.forEach(change -> assertEquals(Optional.of(TWO), change.other()));
            before = result.view().body(ONE).motion().velocity();
            mass = result.view().body(ONE).mass().kilograms();
        }
        assertTrue(before.z() < 40, "she was not slowed");
    }

    /** Two hulls of 1,152 t at 45 m/s have 583 MJ to lose to each other, and less when they do not meet head on. */
    @Test
    void theClosingEnergyOfTheFirstTouchIsKept() {
        List<FirstTouch> touches = Small.run(region(), StepInput.NONE, STEPS).stream()
                .flatMap(result -> result.groups().stream()).flatMap(group -> group.touches().stream()).toList();
        assertEquals(1, touches.size());
        assertEquals(new ContactId(ONE, Optional.of(TWO), 1), touches.get(0).contact());
        assertEquals(45, touches.get(0).closingSpeed(), 6);
        assertTrue(touches.get(0).closingEnergy() > 100e6 && touches.get(0).closingEnergy() <= 584e6,
                touches::toString);
    }

    @Test
    void theBlocksOfEveryPlaneFollowTheBlocks() {
        EngineRegion region = region();
        PlaneSums before = planes(region, ONE, BlockFacing.SOUTH);
        assertEquals(new PlaneSums(ONE, BlockFacing.SOUTH, 0, Collections.nCopies(8, 144)), before);
        long lost = Small.lost(Small.run(region, StepInput.NONE, STEPS), ONE);
        for (BlockFacing along : List.of(BlockFacing.EAST, BlockFacing.UP, BlockFacing.SOUTH)) {
            assertEquals(1_152 - lost, planes(region, ONE, along).blocks().stream().mapToInt(i -> i).sum());
        }
        assertTrue(lost > 20);
    }

    private static PlaneSums planes(EngineRegion region, BodyId body, BlockFacing along) {
        return region.planes(body).stream().filter(sums -> sums.along() == along).findFirst().orElseThrow();
    }
}
