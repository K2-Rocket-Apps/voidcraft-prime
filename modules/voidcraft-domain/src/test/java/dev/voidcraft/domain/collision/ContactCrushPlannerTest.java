package dev.voidcraft.domain.collision;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.collision.CollisionMaterialPort.Sample;
import dev.voidcraft.domain.collision.ContactCrushPlanner.Cursor;
import dev.voidcraft.domain.collision.ContactCrushPlanner.Limits;
import dev.voidcraft.domain.collision.ContactCrushView.Revision;
import dev.voidcraft.domain.collision.ContactDamagePlan.Change;
import dev.voidcraft.domain.collision.ContactDamagePlan.Stop;
import dev.voidcraft.domain.collision.ContactPatch.Column;
import dev.voidcraft.domain.component.ComponentDiscoveryCatalog;
import dev.voidcraft.domain.damage.DamageState;
import dev.voidcraft.domain.damage.MechanicalCellDamage;
import dev.voidcraft.domain.damage.MechanicalMaterialCatalog;
import dev.voidcraft.domain.damage.ProductionMaterialCatalog;
import dev.voidcraft.domain.surface.SurfaceCellState;
import dev.voidcraft.model.block.BlockCollisionBox;
import dev.voidcraft.model.block.BlockMutation;
import dev.voidcraft.model.block.BlockTypeId;
import dev.voidcraft.model.collision.CollisionCaps;
import dev.voidcraft.model.collision.CollisionCue;
import dev.voidcraft.model.collision.CollisionCue.Fracture;
import dev.voidcraft.model.collision.CollisionWitness;
import dev.voidcraft.model.collision.ContactTrace;
import dev.voidcraft.model.collision.EpisodeId;
import dev.voidcraft.model.collision.EpisodeRecord;
import dev.voidcraft.model.collision.EpisodeRecord.Slice;
import dev.voidcraft.model.collision.EpisodeRecord.SliceState;
import dev.voidcraft.model.collision.EpisodeState;
import dev.voidcraft.model.collision.Joules;
import dev.voidcraft.model.collision.WorkLedger;
import dev.voidcraft.model.component.ComponentHealth;
import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.damage.BlockIntegrityChange;
import dev.voidcraft.model.damage.DamageBudget;
import dev.voidcraft.model.damage.DamageConfig;
import dev.voidcraft.model.damage.DamageOccupant;
import dev.voidcraft.model.damage.DamageRuntimeConfig;
import dev.voidcraft.model.damage.DamageTier;
import dev.voidcraft.model.fault.FaultCode;
import dev.voidcraft.model.fault.ShipResult;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import dev.voidcraft.model.space.Rotation;
import dev.voidcraft.model.space.ShipFrame;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.space.WorldVector;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Random;
import org.junit.jupiter.api.Test;

class ContactCrushPlannerTest {
    private static final ShipHandle SHIP = EpisodeFixtures.ship(649);
    private static final BlockCell ORIGIN = new BlockCell(0, 0, 0);
    private static final TickStamp TICK = new TickStamp(30);
    private static final long PLATE_J = 4_000_000;
    private static final double PRESSURE = 20_000_000;
    private static final Limits WIDE = new Limits(1024, 640);
    private static final Sample PLATE = solid("hull_plate");
    private static final Sample CAPITAL = solid("capital_armor");
    private static final Sample SLAG = solid("slag");

    @Test
    void aFullyPolarizedCommitHasOnlyAFieldCueAtTheChargedCell() {
        Rig rig = new Rig(PLATE_J, 1);
        var patch = rig.patch(flat(rig, 2, 1), PRESSURE);
        var cell = ORIGIN.offset(1, 0, 0);
        var capacity = new dev.voidcraft.domain.hullfield.PlannedFieldImpact(SHIP, cell.centreInModel(),
                Optional.of(dev.voidcraft.model.shield.ShieldRegion.VENTRAL), Optional.empty(), 4000, 4000, false);
        var debit = new ContactPolarization.Debit(cell, PLATE, capacity, 4000, PLATE_J);
        var cursor = rig.planner.start(rig.episode, patch, rig.revision, Joules.ZERO, Joules.ZERO);
        var plan = new ContactDamagePlan(new ContactEpisodeBook.SliceRef(rig.episode.id(), rig.episode.nextSlice()),
                rig.revision, List.of(), cursor, PLATE_J, Stop.WORK_EXHAUSTED, 2, WIDE, 0, 0, List.of(debit));
        var book = new CollisionCueBook();
        book.committed(plan, PLATE_J, 30, CollisionCue.Against.GROUND);
        var shown = book.drain();
        assertEquals(1, shown.size());
        assertEquals(CollisionCue.Kind.FIELD_ABSORB, shown.get(0).kind());
        assertEquals(cell.centreInModel(), shown.get(0).anchor());
        assertEquals(Fracture.NONE, shown.get(0).fracture());
    }

    @Test
    void aPartialDentThrowsNoDebrisAndArmorKeepsItsIdentityAfterBecomingSlag() {
        Rig rig = new Rig(PLATE_J / 2, 1);
        var dent = rig.plan(rig.start(flat(rig, 1, 1), PRESSURE, 0), WIDE);
        assertEquals(Fracture.NONE, CollisionCueBook.of(dent, dent.spent().value(), 30).orElseThrow().fracture());
        Rig armored = new Rig(80_000_000, 1);
        var columns = flat(armored, 1, 1);
        armored.cells.put(ORIGIN, CAPITAL);
        var breach = armored.plan(armored.start(columns, PRESSURE, 0), WIDE);
        var book = new CollisionCueBook();
        armored.commit(breach);
        book.committed(breach, breach.spent().value(), 30, CollisionCue.Against.GROUND);
        assertEquals(Fracture.ARMOR, book.drain().get(0).fracture());
    }

    @Test
    void aCrushBurstComesFromAFailedCellEvenWhenTheCentroidLiesBetweenCells() {
        Rig rig = new Rig(PLATE_J * 2, 1);
        var plan = rig.plan(rig.start(flat(rig, 2, 1), PRESSURE, 0), WIDE);
        assertEquals(2, plan.crushedCells().size());
        var cue = CollisionCueBook.of(plan, plan.spent().value(), 30).orElseThrow();
        assertTrue(plan.crushedCells().stream().map(BlockCell::centreInModel).anyMatch(cue.anchor()::equals),
                "a shard requires a real fracture, got " + cue.anchor());
    }

    @Test
    void oneFourTwentyAndHundredCellsAreDeterministicAndConserved() {
        for (int count : List.of(1, 4, 20, 100)) {
            Rig rig = new Rig(count * PLATE_J + 123, 1);
            List<Column> columns = flat(rig, count, 1);
            Cursor cursor = rig.start(columns, PRESSURE, 123);
            var plan = rig.plan(cursor, WIDE);
            Collections.reverse(columns);
            var repeated = rig.plan(rig.start(columns, PRESSURE, 123), WIDE);
            assertEquals(plan.changes(), repeated.changes());
            assertEquals(count, plan.mutationUnits());
            assertEquals(count, plan.scannedCells());
            assertEquals(count, plan.exitedColumns());
            assertEquals(new ModelVector(0, 1, 0), plan.patch().inwardNormal());
            assertEquals(count, plan.patch().areaSquareMetres());
            assertEquals(Stop.WORK_EXHAUSTED, plan.stop());
            assertEquals(count * PLATE_J, plan.spent().value());
            assertEquals(Joules.ZERO, plan.remaining());
            assertEquals(123, plan.tangentialRemaining().value());
            assertEquals("collision:ce-1-1:1", plan.causeRef());
            assertEquals(0, rig.state.integrityCount(SHIP.ship()));
            assertEquals(count, rig.cells.size(), "preview must leave actual cells in place");
        }
    }

    @Test
    void workTooThinForAWideFrontGoesToItsLeadingCells() {
        // Split nine ways, a ninth of a plate's work dents no cell; the same load on the leading cell does.
        Rig rig = new Rig(PLATE_J / 9, 1);
        List<Column> columns = flat(rig, 9, 1);
        var plan = rig.plan(rig.start(columns, PRESSURE, 0), WIDE);
        assertEquals(1, plan.changes().size());
        assertTrue(plan.spent().value() > 0);
        assertConserved(plan);
        Collections.reverse(columns);
        assertEquals(plan.changes(), rig.plan(rig.start(columns, PRESSURE, 0), WIDE).changes(),
                "the leading cells are chosen by contact order, not by list order");
        // Work that could not dent even one cell stays an honest NO_PROGRESS.
        Rig thin = new Rig(PLATE_J / 400, 1);
        var none = thin.plan(thin.start(flat(thin, 9, 1), PRESSURE, 0), WIDE);
        assertEquals(Stop.NO_PROGRESS, none.stop());
        assertEquals(0, none.spent().value());
    }

    @Test
    void aBeltOuterCellSurvivesAPressureThatYieldsALonePanel() {
        // Issue #677 (D1): hull plate yields at 500 kPa under impact. 750 kPa yields a panel's centre (support 1)
        // and not a 3-deep belt's outer cell (support 1 + 2 x 0.5 for the two cells behind it).
        assertTrue(yields(slab(1, PLATE), 750_000));
        assertFalse(yields(slab(3, PLATE), 750_000));
        assertTrue(yields(slab(3, PLATE), 1_500_000), "the belt still yields to a pressure past its support");
    }

    @Test
    void aRibBehindAPanelStiffensItAndALoneStrutIsWeaker() {
        Map<BlockCell, Sample> plain = slab(2, PLATE);
        Map<BlockCell, Sample> ribbed = slab(2, PLATE);
        ribbed.put(new BlockCell(0, 1, 0), solid("structural_rib"));
        assertTrue(yields(plain, 1_000_000), "plate backing: support 1.5");
        assertFalse(yields(ribbed, 1_000_000), "rib backing: support 2.5");
        Map<BlockCell, Sample> strut = new HashMap<>(Map.of(ORIGIN, PLATE));
        assertTrue(yields(strut, 300_000), "an exposed strut yields at half its pressure");
        assertFalse(yields(slab(1, PLATE), 300_000));
    }

    @Test
    void supportReadsABoundedNeighbourhoodAndChangesNoWork() {
        Rig rig = new Rig(PLATE_J, 1);
        rig.cells.putAll(slab(3, PLATE));
        int before = rig.reads;
        double multiplier = new LocalSupport().yieldMultiplier(rig, rig.patch(List.of(column(rig)), PRESSURE),
                rig.revision, ORIGIN, TICK);
        assertEquals(2.0, multiplier, "two plate cells behind it");
        assertTrue(rig.reads - before <= LocalSupport.MAX_READS);
        var plan = supported(rig).plan(rig.episode, rig.start(List.of(column(rig)), PRESSURE, 0), WIDE, TICK);
        assertConserved(plan);
    }

    /** A square slab three cells wide, {@code depth} cells deep along +y, of one material. */
    private static Map<BlockCell, Sample> slab(int depth, Sample material) {
        Map<BlockCell, Sample> cells = new HashMap<>();
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                for (int y = 0; y < depth; y++) {
                    cells.put(new BlockCell(x, y, z), material);
                }
            }
        }
        return cells;
    }

    private static Column column(Rig rig) {
        return new Column(ORIGIN, rig.witness.bodyA().contactFrame().toWorld(new ModelPoint(.5, 0, .5)), 1, 1, .5);
    }

    private static ContactCrushPlanner supported(Rig rig) {
        return new ContactCrushPlanner(rig, rig.mechanical, (patch, column, cell) -> 1, new LocalSupport());
    }

    private static boolean yields(Map<BlockCell, Sample> cells, double pressure) {
        Rig rig = new Rig(PLATE_J, 1);
        rig.cells.putAll(cells);
        var plan = supported(rig).plan(rig.episode, rig.start(List.of(column(rig)), pressure, 0), WIDE, TICK);
        return !plan.changes().isEmpty();
    }

    @Test
    void patchBindsTheCounterpartIncarnationOnEitherSide() {
        var a = EpisodeFixtures.ship(1);
        var b = EpisodeFixtures.ship(2);
        var witness = EpisodeFixtures.shipOnShip(a, b, 2, 30, 64, ORIGIN);
        var bodyB = (CollisionWitness.Body) witness.bodyB();
        var mark = new EpisodeRecord.Mark(1, 3);
        var id = new EpisodeId(witness.dimension(), a.ship(), Optional.of(b.ship()), 1, 1, 3, ORIGIN);
        var anchor = new EpisodeRecord.Patch(ORIGIN, witness.bodyA().point(), bodyB.cell(), Optional.of(bodyB.point()),
                witness.point(), witness.normal());
        var entry = new EpisodeRecord.Entry(EpisodeRecord.EntryType.IMPACT, 1, mark, PLATE_J, 0,
                ContactTrace.Basis.IDEAL_ONLY, 1);
        var ledger = WorkLedger.EMPTY.admit(PLATE_J, Long.MAX_VALUE).orElseThrow();
        var column = new Column(ORIGIN, witness.point(), 1, 1, .5);
        for (boolean stale : List.of(false, true)) {
            var boundB = stale ? EpisodeFixtures.ship(2, 2) : b;
            var episode = new EpisodeRecord(id, a, Optional.of(boundB), EpisodeState.VALIDATED, EpisodeState.VALIDATED,
                    List.of(anchor), mark, mark, mark, 0, false, false, 1, 0, List.of(entry), List.of(), 1,
                    ledger, 1, List.of(), 1, 1, -1);
            for (ShipHandle target : List.of(a, b)) {
                if (stale) {
                    assertThrows(IllegalArgumentException.class,
                            () -> ContactPatch.capture(episode, 0, target, witness, PRESSURE, List.of(column)));
                } else {
                    var patch = ContactPatch.capture(episode, 0, target, witness, PRESSURE, List.of(column));
                    assertEquals(Optional.of(target.equals(a) ? b : a), patch.source().otherShip());
                }
            }
        }
    }

    @Test
    void normalPressureAndPermanentWorkAreIndependentOfWeaponEnergy() {
        Rig fresh = new Rig(PLATE_J / 2, 1);
        var cols = flat(fresh, 1, 1);
        var wear = fresh.plan(fresh.start(cols, PRESSURE, 0), WIDE);
        assertEquals(6, wear.changes().get(0).integrity().after());
        assertTrue(wear.changes().get(0).block().isEmpty());

        Rig worn = new Rig(PLATE_J / 2, 1);
        cols = flat(worn, 1, 1);
        worn.state.applyIntegrity(SHIP.ship(), List.of(new BlockIntegrityChange(ORIGIN, PLATE.type(), 12, 12, 6)));
        assertEquals(List.of(ORIGIN), worn.plan(worn.start(cols, PRESSURE, 0), WIDE).openedCells());

        Rig capital = new Rig(PLATE_J + 7, 1);
        cols = flat(capital, 1, 1);
        capital.cells.put(ORIGIN, CAPITAL);
        var noYield = capital.plan(capital.start(cols, 600_000, 0), WIDE);
        assertEquals(Stop.FRONT_STOPPED, noYield.stop());
        assertEquals(1, noYield.stoppedColumns());
        assertEquals(PLATE_J + 7, noYield.unspentAtStop().value());
        assertEquals(Joules.ZERO, noYield.spent());
        var yielding = capital.plan(capital.start(cols, PRESSURE, 0), WIDE);
        assertTrue(yielding.crushedCells().isEmpty());
        assertTrue(yielding.remaining().value() > 0);
        assertConserved(yielding);
        var weapon = ProductionMaterialCatalog.create();
        assertEquals(72, weapon.profileOf(PLATE.type()).destroyCost());
        assertEquals(212, weapon.profileOf(solid("capital_hull_plate").type()).destroyCost());
        assertEquals(2368, weapon.profileOf(CAPITAL.type()).destroyCost());
    }

    @Test
    void slagMustCommitBeforeAirAndADeepWallAreVisited() {
        long work = 80_000_000 + 720_000 + PLATE_J + 71;
        Rig rig = new Rig(work, 1);
        var columns = flat(rig, 1, 4);
        rig.cells.put(ORIGIN, CAPITAL);
        BlockCell rear = ORIGIN.offset(0, 3, 0);
        rig.cells.put(rear, PLATE);
        rig.cells.put(rear.offset(0, 1, 0), PLATE);
        Cursor cursor = rig.start(columns, PRESSURE, 0);
        var armor = rig.plan(cursor, WIDE);
        assertEquals(List.of(ORIGIN), armor.crushedCells());
        assertTrue(armor.openedCells().isEmpty());
        assertEquals(new BlockMutation.SetBlock(ORIGIN, SLAG.type()), armor.changes().get(0).block().orElseThrow());
        assertThrows(IllegalArgumentException.class, () -> armor.afterCommit(rig.revision, rig.episode));
        cursor = rig.commit(armor);

        var slag = rig.plan(cursor, WIDE);
        assertEquals(SLAG, slag.changes().get(0).expected());
        assertEquals(720_000, slag.spent().value());
        cursor = rig.commit(slag);
        for (int y = 1; y <= 2; y++) {
            var gap = rig.plan(cursor, new Limits(1, 1));
            assertEquals(1, gap.scannedCells());
            assertEquals(Joules.ZERO, gap.spent());
            cursor = rig.commit(gap);
        }
        var wall = rig.plan(cursor, WIDE);
        assertEquals(List.of(rear), wall.openedCells());
        assertEquals(71, wall.unspentAtStop().value());
        assertEquals(1, wall.exitedColumns());
        assertConserved(wall);
    }

    @Test
    void areaDepthAndSupportWeightWorkAndRebalanceAfterARigidLaneStops() {
        Rig rig = new Rig(PLATE_J + 3, 1);
        var columns = flat(rig, 2, 1);
        var other = columns.get(1);
        columns.set(1, new Column(other.exterior(), other.centroid(), 0.5, 0.5, other.firstFraction()));
        var weights = new ContactCrushPlanner(rig, rig.mechanical, (p, c, cell) -> cell.equals(ORIGIN) ? 1 : 2);
        var patch = rig.patch(columns, PRESSURE);
        var plan = weights.plan(rig.episode,
                weights.start(rig.episode, patch, rig.revision, new Joules(PLATE_J + 3), Joules.ZERO), WIDE, TICK);
        assertEquals(List.of(8, 4), plan.changes().stream()
                .map(change -> change.integrity().before() - change.integrity().after()).toList());
        assertConserved(plan);

        Rig mixed = new Rig(420_000, 1);
        columns = flat(mixed, 2, 1);
        mixed.cells.put(columns.get(1).exterior(), CAPITAL);
        var initial = mixed.plan(mixed.start(columns, 600_000, 0), WIDE);
        assertEquals(Stop.LAYER_BOUNDARY, initial.stop());
        assertEquals(1, initial.stoppedColumns());
        assertEquals(Joules.ZERO, initial.spent());
        var redistributed = mixed.plan(mixed.commit(initial), WIDE);
        assertEquals(11, redistributed.changes().get(0).integrity().after());
        assertConserved(redistributed);
    }

    @Test
    void measuredCompressionClipsTheHullAndIntruderToARealCrossSection() {
        var first = EpisodeFixtures.frame(EpisodeFixtures.SPACE, 0, 0, 0);
        var compressed = EpisodeFixtures.frame(EpisodeFixtures.SPACE, 0, -.25, 0);
        var hull = new ContactFootprint.Shape(compressed, ORIGIN, BlockCollisionBox.FULL_CELL);
        var intruder = new ContactFootprint.Shape(first, new BlockCell(0, -1, 0),
                new BlockCollisionBox(.25, 0, 0, .75, 1, .5));
        var normal = new ModelVector(0, 1, 0);
        var plane = new ModelPoint(.5, 0, .5);
        var column = ContactFootprint.measure(first, hull, intruder, plane, normal, .5).orElseThrow();
        assertEquals(.25, column.areaSquareMetres(), 1e-12);
        assertEquals(.25, column.depthMetres(), 1e-12);
        assertEquals(new WorldPoint(.5, 0, .25), column.centroid());
        var tangent = new ContactFootprint.Shape(first, ORIGIN, BlockCollisionBox.FULL_CELL);
        assertTrue(ContactFootprint.measure(first, tangent, intruder, plane, normal, .5).isEmpty());
    }

    @Test
    void rotatedAngledAndGlancingContactUseLocalOverlapAndActualPartialShapes() {
        var pose = new ShipFrame(EpisodeFixtures.SPACE, ModelPoint.ORIGIN, new WorldPoint(110, 130, 170),
                Rotation.ofAxisAngle(0, 0, 1, Math.PI / 3), 1);
        var diagonal = new ModelVector(1 / Math.sqrt(2), 1 / Math.sqrt(2), 0);
        var witness = witness(pose, diagonal, new WorldVector(0, 0, 17));
        Rig rig = new Rig(2 * PLATE_J + 1, 1, witness);
        rig.cells.put(ORIGIN, PLATE);
        BlockCell missed = new BlockCell(1, 0, 0);
        rig.cells.put(missed, new Sample(PLATE.type(), true, 2, 6, List.of(
                new BlockCollisionBox(0, 0, .75, 1, 1, 1))));
        BlockCell rear = new BlockCell(1, 1, 0);
        rig.cells.put(rear, PLATE);
        var column = new Column(ORIGIN, pose.toWorld(new ModelPoint(0.5, 0, 0.5)), .18, 2, .5);
        var entry = rig.plan(rig.start(List.of(column), PRESSURE, 0), WIDE);
        assertEquals(List.of(ORIGIN), entry.openedCells());
        assertEquals(.18, entry.patch().areaSquareMetres(), 1e-12);
        assertEquals(17, entry.patch().tangentialVelocity().length(), 1e-9);
        assertEquals(diagonal.x(), entry.patch().inwardNormal().x(), 1e-12);
        assertEquals(diagonal.y(), entry.patch().inwardNormal().y(), 1e-12);
        var pass = rig.plan(rig.commit(entry), WIDE);
        assertEquals(Joules.ZERO, pass.spent());
        var behind = rig.plan(rig.commit(pass), WIDE);
        assertEquals(List.of(rear), behind.openedCells());
        assertTrue(rig.cells.containsKey(missed));
    }

    @Test
    void protectionResidencyEpochAndProfileChangesRefuseWithoutDebitingWork() {
        Rig rig = new Rig(PLATE_J, 1);
        var cursor = rig.start(flat(rig, 1, 1), PRESSURE, 0);
        rig.protectedAt = ORIGIN;
        assertEquals(Stop.PROTECTED, rig.plan(cursor, WIDE).stop());
        rig.protectedAt = null;
        rig.absentAt = ORIGIN;
        assertEquals(Stop.NONRESIDENT, rig.plan(cursor, WIDE).stop());
        rig.absentAt = null;
        rig.liveShip = EpisodeFixtures.ship(649, 2);
        assertEquals(Stop.WRONG_INCARNATION, rig.plan(cursor, WIDE).stop());
        rig.liveShip = SHIP;
        var proposal = rig.plan(cursor, WIDE);
        assertTrue(rig.planner.revalidate(proposal, TICK).isEmpty());
        rig.cells.put(ORIGIN, CAPITAL);
        assertEquals(Optional.of(Stop.CHANGED_PROFILE), rig.planner.revalidate(proposal, TICK));
        assertEquals(PLATE_J, rig.episode.ledger().pending());
        assertEquals(0, rig.episode.ledger().consumed());
    }

    @Test
    void externalRemovalRebasesFromExteriorWithOnlyResidualWorkAndNoDuplicateSlice() {
        Rig rig = new Rig(2 * PLATE_J + 23, 1);
        var original = rig.start(flat(rig, 1, 3), PRESSURE, 0);
        rig.cells.put(ORIGIN.offset(0, 1, 0), PLATE);
        BlockCell rear = ORIGIN.offset(0, 2, 0);
        rig.cells.put(rear, PLATE);
        var first = rig.plan(original, WIDE);
        var next = rig.commit(first);
        assertEquals(Stop.WORK_UNAVAILABLE, rig.plan(original, WIDE).stop());
        rig.cells.remove(ORIGIN.offset(0, 1, 0));
        rig.edit();
        assertEquals(Stop.STALE_REVISION, rig.plan(next, WIDE).stop());
        var replay = rig.planner.reconcile(next, rig.revision);
        for (int i = 0; i < 2; i++) {
            var gap = rig.plan(replay, WIDE);
            assertEquals(Joules.ZERO, gap.spent());
            replay = rig.commit(gap);
        }
        var last = rig.plan(replay, WIDE);
        assertEquals(List.of(rear), last.openedCells());
        assertEquals(PLATE_J, last.spent().value());
        assertEquals(23, last.unspentAtStop().value());
        assertEquals(PLATE_J, rig.episode.ledger().consumed());
    }

    @Test
    void componentStrikeCountsTowardTheCapAndUncommittedPreviewHasNoEffect() {
        Rig rig = new Rig(PLATE_J, 1);
        var cursor = rig.start(flat(rig, 1, 1), PRESSURE, 0);
        rig.occupants = List.of(new DamageOccupant(new ComponentKey(1), ORIGIN, new ComponentHealth(10, 10)));
        var capped = rig.plan(cursor, new Limits(3, 1));
        assertEquals(Stop.MUTATION_LIMIT, capped.stop());
        assertTrue(capped.truncated());
        assertEquals(PLATE_J, capped.pending().value());
        assertTrue(capped.changes().isEmpty());
        var fits = rig.plan(rig.commit(capped), new Limits(3, 2));
        assertEquals(2, fits.mutationUnits());
        assertEquals(0, fits.changes().get(0).components().get(0).healthAfter().current());
        assertEquals(10, rig.occupants.get(0).health().current());
    }

    @Test
    void randomizedLayeredHullSlicingMatchesTheWideReference() {
        var random = new Random(649);
        for (int run = 0; run < 30; run++) {
            long work = 3_000_000L + random.nextLong(50_000_000L);
            Rig wide = new Rig(work, 1);
            Rig sliced = new Rig(work, 1);
            var columns = flat(wide, 12, 4);
            for (var column : columns) {
                for (int layer = 1; layer < 4; layer++) {
                    Sample sample = switch (random.nextInt(4)) {
                        case 0 -> Sample.EMPTY;
                        case 1 -> PLATE;
                        case 2 -> solid("ablative_plate");
                        default -> solid("structural_rib");
                    };
                    wide.cells.put(column.exterior().offset(0, layer, 0), sample);
                }
            }
            sliced.cells.putAll(wide.cells);
            assertEquals(run(wide, wide.start(columns, PRESSURE, 0), WIDE),
                    run(sliced, sliced.start(columns, PRESSURE, 0), new Limits(3, 2)));
            assertEquals(wide.cells, sliced.cells);
            assertEquals(wide.episode.ledger().consumed(), sliced.episode.ledger().consumed());
        }
    }

    @Test
    void sparsePatchCostTracksLocalAreaAndRespectsLiveDamageBudgets() {
        assertEquals(List.of(DamageBudget.of(64, 96), DamageBudget.of(192, 384),
                DamageBudget.of(320, 640), DamageBudget.of(256, 512)),
                List.of(DamageTier.values()).stream().map(DamageBudget::forTier).toList());
        var config = DamageConfig.defaults(DamageTier.S);
        assertEquals(1024, config.maxScanCellsPerHit());
        assertEquals(20_000, DamageConfig.SCAN_CEILING);
        assertEquals(8, config.maxResolvesPerShipPerTick());

        var counts = new ArrayList<Integer>();
        int dirty = 0;
        int mutations = 0;
        int backpressure = 0;
        for (int i = 1; i <= 100; i++) {
            Rig rig = new Rig(i * PLATE_J, i);
            var columns = flat(rig, i, 1);
            // The other occupied island forces a model-space bounding volume over a million cells.
            rig.cells.put(new BlockCell(100_000, 100, 100), CAPITAL);
            var cursor = rig.start(columns, PRESSURE, 0);
            var req = new ContactCrushTick.Request(rig.episode, cursor);
            var plan = ContactCrushTick.plan(rig.planner, config, TICK, 80, 64, List.of(req)).get(0);
            assertEquals(Math.min(i, 64), rig.reads);
            assertEquals(rig.reads, plan.scannedCells());
            assertEquals(Math.min(i, 64), plan.mutationUnits());
            counts.add(plan.scannedCells());
            dirty += plan.affectedRegion().isPresent() ? 1 : 0;
            mutations += plan.mutationUnits();
            backpressure += plan.truncated() ? 1 : 0;
        }
        assertEquals(50, counts.get(49));
        assertEquals(64, counts.get(94));
        assertEquals(64, counts.get(99));
        assertEquals(100, dirty);
        assertEquals(4384, mutations);
        assertEquals(36, backpressure);
        System.out.printf("Crush visits p50/p95/max %d/%d/%d, dirty regions %d, mutations %d, budget stops %d%n",
                counts.get(49), counts.get(94), counts.get(99), dirty, mutations, backpressure);
    }

    @Test
    void previewsAreOrderedAndShareServerAndPerShipTickRoom() {
        Rig early = new Rig(PLATE_J, 1);
        var first = early.start(flat(early, 1, 1), PRESSURE, 0);
        Rig late = new Rig(PLATE_J, 2);
        var second = late.start(flat(late, 1, 1), PRESSURE, 0);
        var pending = List.of(new ContactCrushTick.Request(late.episode, second),
                new ContactCrushTick.Request(early.episode, first));
        var plans = ContactCrushTick.plan(early.planner, DamageConfig.defaults(DamageTier.S), TICK, 1, 1, pending);
        assertEquals(early.episode.id(), plans.get(0).slice().episode());
        assertEquals(1, plans.get(0).scannedCells());
        assertEquals(Stop.TICK_LIMIT, plans.get(1).stop());
        assertEquals(PLATE_J, plans.get(1).pending().value());

        var sameShip = new ArrayList<ContactCrushTick.Request>();
        for (int i = 1; i <= 9; i++) {
            var rig = new Rig(PLATE_J, i);
            sameShip.add(new ContactCrushTick.Request(rig.episode, rig.start(flat(rig, 1, 1), PRESSURE, 0)));
        }
        var rated = ContactCrushTick.plan(early.planner, DamageConfig.defaults(DamageTier.S), TICK, 64, 64, sameShip);
        assertEquals(8, rated.stream().mapToInt(ContactDamagePlan::mutationUnits).sum());
        assertEquals(Stop.TICK_LIMIT, rated.get(8).stop());
    }

    @Test
    void fourThousandCellManifoldTakesTwentyTwoHundredCellSlices() {
        int size = 4000;
        var rig = new Rig(size * PLATE_J, 1);
        var columns = flat(rig, size, 1);
        var caps = new CollisionCaps(CollisionCaps.JOULES_CEILING, size, 1, 1, 100);
        var patch = ContactPatch.capture(rig.episode, 0, SHIP, rig.witness, PRESSURE, columns, caps);
        var cursor = rig.planner.start(rig.episode, patch, rig.revision, new Joules(size * PLATE_J), Joules.ZERO);
        for (int i = 1; i <= 20; i++) {
            var slice = rig.plan(cursor, new Limits(1024, 200));
            assertEquals(200, slice.mutationUnits());
            assertEquals(200, slice.scannedCells());
            assertEquals((size - i * 200) * PLATE_J, slice.remaining().value());
            assertEquals(i, slice.slice().slice());
            assertEquals(i == 20 ? Stop.WORK_EXHAUSTED : Stop.MUTATION_LIMIT, slice.stop());
            cursor = rig.commit(slice);
        }
        assertEquals(size * PLATE_J, rig.episode.ledger().consumed());
        assertTrue(rig.cells.isEmpty());
    }

    private static List<Change> run(Rig rig, Cursor cursor, Limits limits) {
        List<Change> result = new ArrayList<>();
        for (int i = 0; i < 150; i++) {
            var plan = rig.plan(cursor, limits);
            result.addAll(plan.changes());
            assertConserved(plan);
            assertFalse(plan.deferred(), plan.stop().name());
            cursor = rig.commit(plan);
            if (plan.terminal()) {
                return result;
            }
        }
        throw new AssertionError("crush front did not stop");
    }

    private static void assertConserved(ContactDamagePlan plan) {
        assertEquals(plan.authorized().value(),
                plan.spent().value() + plan.pending().value() + plan.unspentAtStop().value());
        assertEquals(plan.spent().value(), plan.changes().stream().mapToLong(c -> c.work().value()).sum());
    }

    private static List<Column> flat(Rig rig, int count, double depth) {
        List<Column> result = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            var cell = new BlockCell(i % 64, 0, i / 64);
            rig.cells.put(cell, PLATE);
            result.add(new Column(cell, rig.witness.bodyA().contactFrame()
                    .toWorld(new ModelPoint(cell.x() + .5, 0, cell.z() + .5)), 1, depth, .5));
        }
        return result;
    }

    private static Sample solid(String path) {
        return new Sample(new BlockTypeId("voidcraft", path), true, 2, 6);
    }

    private static CollisionWitness witness(ShipFrame pose, ModelVector normal, WorldVector tangent) {
        var original = EpisodeFixtures.ontoGround(SHIP, 2, 30);
        var point = new ModelPoint(.5, 0, .5);
        var direction = pose.toWorld(normal);
        var velocity = direction.scaled(-30).plus(tangent);
        var body = new CollisionWitness.Body(original.bodyA().before(), original.bodyA().beforeResponse(),
                original.bodyA().after(), pose, ORIGIN, point, normal, velocity, Optional.empty());
        return new CollisionWitness(pose.dimension(), body, original.bodyB(), pose.toWorld(point), direction,
                .5, 30, Optional.empty(), original.confidence(), original.engine(), original.provenance(), 0);
    }

    private static final class Rig implements ContactCrushView {
        final CollisionWitness witness;
        final Map<BlockCell, Sample> cells = new HashMap<>();
        final DamageState state = new DamageState(DamageRuntimeConfig.defaults());
        final MechanicalCellDamage mechanical = new MechanicalCellDamage(
                new MechanicalMaterialCatalog(new ComponentDiscoveryCatalog()), ProductionMaterialCatalog.create(),
                state);
        final ContactCrushPlanner planner = new ContactCrushPlanner(this, mechanical);
        EpisodeRecord episode;
        Revision revision = new Revision(1, 0);
        ShipHandle liveShip = SHIP;
        BlockCell protectedAt;
        BlockCell absentAt;
        List<DamageOccupant> occupants = List.of();
        int reads;

        Rig(long work, long ordinal) {
            this(work, ordinal, EpisodeFixtures.ontoGround(SHIP, 2, 30));
        }

        Rig(long work, long ordinal, CollisionWitness witness) {
            this.witness = witness;
            long callback = witness.bodyA().after().callback();
            var id = new EpisodeId(witness.dimension(), SHIP.ship(), Optional.empty(), 1, ordinal, callback, ORIGIN);
            var mark = new EpisodeRecord.Mark(1, callback);
            var patch = new EpisodeRecord.Patch(ORIGIN, witness.bodyA().point(),
                    ((CollisionWitness.Terrain) witness.bodyB()).cell(), Optional.empty(), witness.point(),
                    witness.normal());
            var entry = new EpisodeRecord.Entry(EpisodeRecord.EntryType.IMPACT, 1, mark, work, 0,
                    ContactTrace.Basis.IDEAL_ONLY, 1);
            var ledger = WorkLedger.EMPTY.admit(work, Long.MAX_VALUE).orElseThrow();
            episode = new EpisodeRecord(id, SHIP, Optional.empty(), EpisodeState.VALIDATED, EpisodeState.VALIDATED,
                    List.of(patch), mark, mark, mark, 0, false, false, 1, 0, List.of(entry), List.of(), 1, ledger,
                    1, List.of(), 1, 1, -1);
        }

        @Override
        public ShipResult<Revision> revision(ShipHandle target) {
            return target.equals(liveShip) ? ShipResult.of(revision)
                    : ShipResult.unavailable(FaultCode.EPOCH_SUPERSEDED);
        }

        @Override
        public ShipResult<Cell> sample(ShipHandle target, Revision expected, BlockCell cell, TickStamp tick) {
            reads++;
            if (cell.equals(absentAt)) {
                return ShipResult.unavailable(FaultCode.REGION_NOT_RESIDENT);
            }
            Sample material = cells.getOrDefault(cell, Sample.EMPTY);
            SurfaceCellState surface = material.contact() ? cell.y() == 0 ? SurfaceCellState.EXTERIOR
                    : SurfaceCellState.INTERIOR : SurfaceCellState.EMPTY;
            return ShipResult.of(new Cell(surface, material, cell.equals(protectedAt),
                    occupants.stream().filter(o -> o.cell().equals(cell)).toList()));
        }

        ContactPatch patch(List<Column> columns, double pressure) {
            return ContactPatch.capture(episode, 0, SHIP, witness, pressure, columns, CollisionCaps.DEFAULTS);
        }

        Cursor start(List<Column> columns, double pressure, long tangential) {
            return planner.start(episode, patch(columns, pressure), revision,
                    new Joules(episode.ledger().pending() - tangential), new Joules(tangential));
        }

        ContactDamagePlan plan(Cursor cursor, Limits caps) {
            return planner.plan(episode, cursor, caps, TICK);
        }

        Cursor commit(ContactDamagePlan plan) {
            var integrity = plan.changes().stream().map(Change::integrity).toList();
            if (!integrity.isEmpty()) {
                state.applyIntegrity(SHIP.ship(), integrity);
            }
            boolean structural = false;
            for (Change change : plan.changes()) {
                var mutation = change.block().orElse(null);
                if (mutation instanceof BlockMutation.RemoveBlock remove) {
                    cells.remove(remove.cell());
                    structural = true;
                } else if (mutation instanceof BlockMutation.SetBlock set) {
                    cells.put(set.cell(), solid(set.type().path()));
                    structural = true;
                }
            }
            if (structural) {
                edit();
            }
            long spent = plan.spent().value();
            if (spent > 0) {
                var settled = new Slice(episode.nextSlice(), spent, 0, SliceState.COMMITTED, spent, 0, 0,
                        0, 0, 0, TICK.tick());
                var ledger = episode.ledger().reserve(spent).orElseThrow().settle(spent, spent, 0).orElseThrow();
                EpisodeState phase = ledger.pending() == 0 ? EpisodeState.COMMITTED : EpisodeState.PARTIALLY_PENDING;
                episode = new EpisodeRecord(episode.id(), SHIP, Optional.empty(), phase, phase, episode.patches(),
                        episode.first(), episode.last(), episode.watermark(), 0, false, false, 1, 0,
                        episode.entries(), List.of(settled), episode.nextSlice() + 1, ledger,
                        episode.sequence() + 1, List.of(), 1, TICK.tick(), -1);
            }
            return plan.afterCommit(revision, episode).orElse(null);
        }

        void edit() {
            revision = new Revision(revision.lifetime(), revision.structure() + 1);
        }
    }
}
