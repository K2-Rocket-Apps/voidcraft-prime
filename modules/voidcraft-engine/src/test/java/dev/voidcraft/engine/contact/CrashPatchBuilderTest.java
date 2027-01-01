package dev.voidcraft.engine.contact;

import static dev.voidcraft.engine.contact.Small.ONE;
import static dev.voidcraft.engine.contact.Small.PLATE;
import static dev.voidcraft.engine.contact.Small.TWO;
import static dev.voidcraft.engine.contact.Small.at;
import static dev.voidcraft.engine.contact.Small.box;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.engine.StepInput;
import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.body.BodyKind;
import dev.voidcraft.engine.body.BodyMotion;
import dev.voidcraft.engine.ground.GroundSource;
import dev.voidcraft.engine.ground.GroundWork;
import dev.voidcraft.engine.live.CrashPatchBuilder;
import dev.voidcraft.engine.rule.BreakRule;
import dev.voidcraft.engine.rule.ContactAnswer;
import dev.voidcraft.engine.rule.PairRule;
import dev.voidcraft.model.hull.CrashPatch;
import dev.voidcraft.model.hull.ShipId;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

class CrashPatchBuilderTest {

    private static final ShipId FIRST = new ShipId(44, 10);
    private static final ShipId SECOND = new ShipId(33, 20);
    private static final Map<BodyId, ShipId> IDS = Map.of(ONE, FIRST, TWO, SECOND);
    private static final ModelVector UP = new ModelVector(0, 1, 0);

    private static final CrashPatchBuilder.Grid GRID = new CrashPatchBuilder.Grid(new BlockCell(0, 0, 0));
    private static final Map<BodyId, CrashPatchBuilder.Grid> GRIDS = Map.of(ONE, GRID, TWO, GRID);

    private static ContactPatch patch(int number, boolean ground) {
        ContactId contact = new ContactId(ONE, ground ? Optional.empty() : Optional.of(TWO), number);
        PairRule held = new PairRule(BreakRule.HOLDS, BreakRule.BREAKS, false);
        return new ContactPatch(42, contact, ground ? PatchKind.GROUND : PatchKind.HULL,
                new WorldPoint(number, 5, 6), new WorldVector(0, 1, 0), 2, number, 2, 3, PLATE,
                Small.ARMOR, 1, new ContactAnswer(held, 0.1, 0.9));
    }

    private static CrashPatchBuilder.Surface surface(ContactPatch patch) {
        return new CrashPatchBuilder.Surface(18, (short) patch.contact().number(), UP, (byte) 5);
    }

    private static ContactGroup group(List<ContactPatch> patches) {
        var ledger = new StepLedger(0, 0, 0, Map.of(), 0, WorldVector.ZERO, WorldVector.ZERO,
                WorldVector.ZERO, WorldVector.ZERO);
        return new ContactGroup(List.of(ONE, TWO), ledger, patches, new PatchSum(2, 10, 20, 30, 4),
                List.of(), List.of(), GroundWork.NONE);
    }

    @Test
    void limitAppliesPerGroupAndIncludesWorkAlreadyLeftOutByTheSolver() {
        var many = new ArrayList<ContactPatch>();
        for (int n = 1; n <= 26; n++) {
            many.add(patch(n, false));
        }
        var result = CrashPatchBuilder.build(42, group(many), IDS, CrashPatchBuilderTest::surface);
        assertEquals(24, result.patches().size());
        assertEquals(26, result.patches().get(0).cellA());
        assertEquals(3, result.patches().get(23).cellA());
        assertEquals(new CrashPatch.LeftOut(4, 13, 24, 36, 6), result.leftOut());
        assertThrows(UnsupportedOperationException.class, () -> result.patches().clear());
    }

    @Test
    void theFirstBodyOwnsTheCellAndRuleEvenWhenItsPermanentIdSortsLast() {
        var result = CrashPatchBuilder.build(42, group(List.of(patch(7, false), patch(7, true))), IDS,
                CrashPatchBuilderTest::surface);
        CrashPatch first = result.patches().get(0);
        assertEquals(FIRST, first.shipA());
        assertEquals(Optional.of(SECOND), first.shipB());
        assertEquals(CrashPatch.Kind.HULL, first.kind());
        assertEquals(18, first.sectionA());
        assertEquals(5, first.cause());
        assertTrue(first.rule().holdsA());
        assertEquals(0.1, first.shareA());
        assertEquals(Small.ARMOR, first.materialB());
        assertEquals(Optional.empty(), result.patches().get(1).shipB());
        assertEquals(CrashPatch.Kind.GROUND, result.patches().get(1).kind());
    }

    @Test
    void aMissingShipCannotBecomeGroundAndAnOldStepCannotBePublished() {
        var pair = group(List.of(patch(1, false)));
        assertThrows(IllegalArgumentException.class, () -> CrashPatchBuilder.build(42, pair, Map.of(ONE, FIRST),
                CrashPatchBuilderTest::surface));
        assertThrows(IllegalArgumentException.class, () -> CrashPatchBuilder.build(41, pair, IDS,
                CrashPatchBuilderTest::surface));
    }

    @Test
    void firstShipAtRightAnglesKeepsItsActualBlockAndNormalOnBothSidesOfTheHit() {
        Rotation turn = Rotation.ofAxisAngle(0, 1, 0, Math.PI / 2);
        for (boolean drives : List.of(false, true)) {
            var region = Small.region(GroundSource.space());
            // The first ship's positive local Z is world X. Her nose is the z=7 layer.
            var first = BodyMotion.still(new WorldPoint(0, 0, 0), turn).moving(new WorldVector(60, 0, 0));
            var second = BodyMotion.still(new WorldPoint(9, 0, 0), turn);
            Small.add(region, ONE, BodyKind.HULL, box(drives ? Small.ARMOR : PLATE, 4, 4, 8), first);
            Small.add(region, TWO, BodyKind.HULL, box(drives ? PLATE : Small.ARMOR, 4, 4, 8), second);
            var result = Small.run(region, StepInput.NONE, 5).stream().flatMap(step -> step.groups().stream())
                    .filter(group -> !group.patches().isEmpty()).findFirst().orElseThrow();
            var hit = CrashPatchBuilder.fromStep(result.patches().get(0).step(), result, IDS, GRIDS, (byte) 0)
                    .patches().get(0);
            assertEquals(0, hit.sectionA());
            assertEquals(7, hit.cellA() >> 4 & 15);
            assertEquals(-1, hit.normal().z(), 1e-6);
            assertEquals(drives ? Small.ARMOR : PLATE, hit.materialA());
        }
    }

    @Test
    void aDeferredLossWithoutAValidCellGoesInTheTotals() {
        var result = CrashPatchBuilder.fromStep(42, group(List.of(patch(3, true))), IDS, GRIDS, (byte) 0);
        assertTrue(result.patches().isEmpty());
        assertEquals(new CrashPatch.LeftOut(3, 13, 22, 33, 5), result.leftOut());
    }

    @Test
    void aGridCannotWrapIntoAnotherSectionOrAcceptAnUnalignedOrigin() {
        var grid = new CrashPatchBuilder.Grid(new BlockCell(-2048, -256, -2048));
        var last = grid.locate(new ContactPatch.Impact(new BlockCell(2047, 255, 2047), UP), (byte) 2);
        assertEquals((1 << 21) - 1, last.section());
        assertEquals(4095, last.cell());
        assertThrows(IllegalArgumentException.class, () -> new CrashPatchBuilder.Grid(new BlockCell(0, 1, 0)));
        for (int x : List.of(2048, -2049, Integer.MAX_VALUE, Integer.MIN_VALUE)) {
            var outside = new ContactPatch.Impact(new BlockCell(x, 0, 0), UP);
            assertThrows(IllegalArgumentException.class, () -> grid.locate(outside, (byte) 2));
        }
    }

    @Test
    void patchesFromARealCollisionAccountForAllThreeLinesOfTheLedger() {
        var region = Small.region(GroundSource.space());
        Small.add(region, ONE, BodyKind.HULL, box(PLATE, 6, 6, 8), at(0, 0, -9, 60));
        Small.add(region, TWO, BodyKind.HULL, box(PLATE, 6, 6, 8), at(0, 0, 0, 0));
        int seen = 0;
        for (var step : Small.run(region, StepInput.NONE, 30)) {
            for (var group : step.groups()) {
                var report = CrashPatchBuilder.fromStep(step.step(), group, IDS, GRIDS, (byte) 0);
                double crushed = report.leftOut().crushed();
                double torn = report.leftOut().torn();
                double rubbed = report.leftOut().rubbed();
                for (CrashPatch patch : report.patches()) {
                    seen++;
                    crushed += patch.crushed();
                    torn += patch.torn();
                    rubbed += patch.rubbed();
                }
                assertEquals(group.ledger().spent(EnergyLine.CRUSHING), crushed, 1e-6 * crushed + 1e-6);
                assertEquals(group.ledger().spent(EnergyLine.TEARING), torn, 1e-6 * torn + 1e-6);
                assertEquals(group.ledger().spent(EnergyLine.RUBBING), rubbed, 1e-6 * rubbed + 1e-6);
            }
        }
        assertTrue(seen > 0);
    }
}
