package dev.voidcraft.domain.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.component.BoundedCausalJournal;
import dev.voidcraft.domain.component.CausalJournalLimits;
import dev.voidcraft.model.fault.ShipApiContractViolation;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.SectorIndex;
import dev.voidcraft.model.space.SectorLayout;
import dev.voidcraft.model.space.SpaceFaultCode;
import dev.voidcraft.model.space.SpaceResult;
import dev.voidcraft.model.space.SpaceTransition;
import dev.voidcraft.model.space.TransitionId;
import dev.voidcraft.model.space.TransitionStage;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.telemetry.CausalEntry;
import dev.voidcraft.model.telemetry.CausalKind;
import dev.voidcraft.model.telemetry.CausalOutcome;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

/**
 * The sector transition transaction: staged, idempotent, journalled, and recoverable from any
 * interruption.
 *
 * <p>The relocation port here is a fixture that can move a hull. The one the live adapter binds
 * cannot, and {@link RelocationRefused} proves the transaction behaves correctly against that too
 * — because on Valkyrien Skies 2.4.11 that is the only behaviour there is.
 */
class SpaceTransitionPipelineTest {

    private static final SectorLayout LAYOUT = SectorLayout.standard();
    private static final ShipKey SHIP = new ShipKey(1);
    private static final ShipKey OTHER = new ShipKey(2);
    private static final SectorIndex ORIGIN = SectorIndex.ORIGIN;
    private static final SectorIndex NEXT = new SectorIndex(1, 0, 0);
    private static final WorldPoint HOME = new WorldPoint(1_000, 64, 1_000);
    private static final WorldPoint ARRIVAL = new WorldPoint(1_000_000, 64, 0);

    private SectorActivity activity;
    private BoundedCausalJournal journal;
    private RecordingPort port;
    private SpaceTransitionPipeline pipeline;

    /** A port that moves the hull exactly where it was asked to, and counts its calls. */
    private static final class RecordingPort implements ShipRelocationPort {
        private int calls;
        private WorldPoint landAt;

        @Override
        public SpaceResult<WorldPoint> relocate(
                ShipKey ship, SectorIndex destination, WorldPoint arrival) {
            calls++;
            return SpaceResult.of(landAt == null ? arrival : landAt);
        }
    }

    @BeforeEach
    void setUp() {
        activity = new SectorActivity(LAYOUT, SectorPolicy.standard());
        journal = new BoundedCausalJournal(CausalJournalLimits.patrol());
        port = new RecordingPort();
        pipeline = new SpaceTransitionPipeline(LAYOUT, activity, port, journal);
        activity.placeShip(SHIP, HOME, new TickStamp(100));
    }

    private SpaceTransition prepared() {
        return pipeline.prepare(SHIP, ARRIVAL, new TickStamp(100)).orElseThrow();
    }

    @Nested
    @DisplayName("the happy path")
    class HappyPath {

        @Test
        @DisplayName("prepare reserves the destination without moving anything")
        void prepare() {
            SpaceTransition transition = prepared();
            assertEquals(TransitionStage.PREPARED, transition.stage());
            assertEquals(ORIGIN, transition.from());
            assertEquals(NEXT, transition.to());
            assertEquals(1, activity.reservationCount(NEXT));
            assertEquals(0, port.calls);
            assertEquals(Optional.of(ORIGIN), activity.sectorOf(SHIP));
        }

        @Test
        @DisplayName("commit moves the hull and records its new sector")
        void commit() {
            SpaceTransition transition = prepared();
            SpaceTransition committed =
                    pipeline.commit(transition.id(), new TickStamp(101)).orElseThrow();
            assertEquals(TransitionStage.COMMITTED, committed.stage());
            assertEquals(1, port.calls);
            assertEquals(Optional.of(NEXT), activity.sectorOf(SHIP));
            assertEquals(1, activity.shipCount(NEXT));
            assertEquals(1, activity.reservationCount(NEXT),
                    "the reservation is held until settle, which over-counts on the safe side");
        }

        @Test
        @DisplayName("settle releases the reservation and closes the transaction")
        void settle() {
            SpaceTransition transition = prepared();
            pipeline.commit(transition.id(), new TickStamp(101));
            SpaceTransition settled =
                    pipeline.settle(transition.id(), new TickStamp(102)).orElseThrow();
            assertEquals(TransitionStage.SETTLED, settled.stage());
            assertEquals(0, activity.reservationCount(NEXT));
            assertTrue(pipeline.unsettled().isEmpty());
        }

        @Test
        @DisplayName("a settled hull may transition again")
        void secondTransition() {
            SpaceTransition first = prepared();
            pipeline.commit(first.id(), new TickStamp(101));
            pipeline.settle(first.id(), new TickStamp(102));
            assertTrue(pipeline.prepare(SHIP, HOME, new TickStamp(103)).isAvailable());
        }
    }

    @Nested
    @DisplayName("refusals")
    class Refusals {

        @Test
        @DisplayName("a hull with no recorded sector cannot transition")
        void unknownShip() {
            assertEquals(SpaceFaultCode.SHIP_NOT_LOADED,
                    pipeline.prepare(OTHER, ARRIVAL, new TickStamp(100))
                            .fault().orElseThrow().code());
        }

        @Test
        @DisplayName("an arrival in the hull's own sector is not a transition")
        void sameSector() {
            assertEquals(SpaceFaultCode.SAME_SECTOR,
                    pipeline.prepare(SHIP, new WorldPoint(2_000, 64, 2_000), new TickStamp(100))
                            .fault().orElseThrow().code());
        }

        @Test
        @DisplayName("an arrival outside the envelope is refused")
        void outsideEnvelope() {
            assertEquals(SpaceFaultCode.OUTSIDE_ENVELOPE,
                    pipeline.prepare(SHIP, new WorldPoint(20_000_000, 64, 0), new TickStamp(100))
                            .fault().orElseThrow().code());
        }

        @Test
        @DisplayName("one hull cannot hold two transitions at once")
        void oneAtATime() {
            prepared();
            assertEquals(SpaceFaultCode.TRANSITION_IN_PROGRESS,
                    pipeline.prepare(SHIP, new WorldPoint(2_000_000, 64, 0), new TickStamp(100))
                            .fault().orElseThrow().code());
        }

        @Test
        @DisplayName("a full destination refuses the transition before anything is reserved")
        void destinationFull() {
            SectorActivity tight = new SectorActivity(LAYOUT, new SectorPolicy(1, 8, 10L));
            SpaceTransitionPipeline tightPipeline =
                    new SpaceTransitionPipeline(LAYOUT, tight, port, journal);
            tight.placeShip(SHIP, HOME, new TickStamp(100));
            tight.placeShip(OTHER, ARRIVAL, new TickStamp(100));
            assertEquals(SpaceFaultCode.SECTOR_AT_CAPACITY,
                    tightPipeline.prepare(SHIP, ARRIVAL, new TickStamp(100))
                            .fault().orElseThrow().code());
            assertEquals(0, tight.reservationCount(NEXT));
        }

        @Test
        @DisplayName("an unknown transition id is refused at every stage")
        void unknownTransition() {
            TransitionId stray = new TransitionId(999);
            assertEquals(SpaceFaultCode.TRANSITION_UNKNOWN,
                    pipeline.commit(stray, new TickStamp(1)).fault().orElseThrow().code());
            assertEquals(SpaceFaultCode.TRANSITION_UNKNOWN,
                    pipeline.settle(stray, new TickStamp(1)).fault().orElseThrow().code());
            assertEquals(SpaceFaultCode.TRANSITION_UNKNOWN,
                    pipeline.rollback(stray, new TickStamp(1)).fault().orElseThrow().code());
        }

        @Test
        @DisplayName("settling before committing, and rolling back after, are both refused")
        void stageOrder() {
            SpaceTransition transition = prepared();
            assertEquals(SpaceFaultCode.TRANSITION_STAGE_INVALID,
                    pipeline.settle(transition.id(), new TickStamp(101))
                            .fault().orElseThrow().code());
            pipeline.commit(transition.id(), new TickStamp(101));
            assertEquals(SpaceFaultCode.TRANSITION_STAGE_INVALID,
                    pipeline.rollback(transition.id(), new TickStamp(102))
                            .fault().orElseThrow().code());
        }
    }

    @Nested
    @DisplayName("idempotency")
    class Idempotency {

        @Test
        @DisplayName("committing twice calls the engine once")
        void commitTwice() {
            SpaceTransition transition = prepared();
            pipeline.commit(transition.id(), new TickStamp(101));
            SpaceTransition again =
                    pipeline.commit(transition.id(), new TickStamp(102)).orElseThrow();
            assertEquals(TransitionStage.COMMITTED, again.stage());
            assertEquals(new TickStamp(101), again.stagedAt(), "the stage was not re-entered");
            assertEquals(1, port.calls);
        }

        @Test
        @DisplayName("settling twice releases one reservation")
        void settleTwice() {
            SpaceTransition transition = prepared();
            activity.reserve(NEXT);
            pipeline.commit(transition.id(), new TickStamp(101));
            pipeline.settle(transition.id(), new TickStamp(102));
            pipeline.settle(transition.id(), new TickStamp(103));
            assertEquals(1, activity.reservationCount(NEXT),
                    "the second settle must not release somebody else's reservation");
        }

        @Test
        @DisplayName("rolling back twice releases one reservation")
        void rollbackTwice() {
            SpaceTransition transition = prepared();
            activity.reserve(NEXT);
            pipeline.rollback(transition.id(), new TickStamp(101));
            pipeline.rollback(transition.id(), new TickStamp(102));
            assertEquals(1, activity.reservationCount(NEXT));
        }
    }

    @Nested
    @DisplayName("the engine declines")
    class RelocationRefused {

        @Test
        @DisplayName("the qualified engine's port declines and the hull does not move")
        void unsupportedRelocation() {
            SpaceTransitionPipeline live = new SpaceTransitionPipeline(
                    LAYOUT, activity, ShipRelocationPort.unsupported(), journal);
            SpaceTransition transition =
                    live.prepare(SHIP, ARRIVAL, new TickStamp(100)).orElseThrow();
            assertEquals(SpaceFaultCode.RELOCATION_UNSUPPORTED,
                    live.commit(transition.id(), new TickStamp(101))
                            .fault().orElseThrow().code());
            assertEquals(Optional.of(ORIGIN), activity.sectorOf(SHIP));
            assertEquals(TransitionStage.PREPARED,
                    live.transition(transition.id()).orElseThrow().stage());
        }

        @Test
        @DisplayName("a declined commit can still be rolled back, and gives the reservation back")
        void declinedThenRolledBack() {
            SpaceTransitionPipeline live = new SpaceTransitionPipeline(
                    LAYOUT, activity, ShipRelocationPort.unsupported(), journal);
            SpaceTransition transition =
                    live.prepare(SHIP, ARRIVAL, new TickStamp(100)).orElseThrow();
            live.commit(transition.id(), new TickStamp(101));
            assertTrue(live.rollback(transition.id(), new TickStamp(102)).isAvailable());
            assertEquals(0, activity.reservationCount(NEXT));
            assertTrue(live.unsettled().isEmpty());
        }

        @Test
        @DisplayName("a port that lands the hull somewhere else is a contract violation, not a fault")
        void portLandsElsewhere() {
            SpaceTransition transition = prepared();
            port.landAt = new WorldPoint(3_000_000, 64, 0);
            assertThrows(ShipApiContractViolation.class,
                    () -> pipeline.commit(transition.id(), new TickStamp(101)));
        }
    }

    @Nested
    @DisplayName("recovery")
    class Recovery {

        @Test
        @DisplayName("a prepared transition rolls back, because nothing moved")
        void recoverPrepared() {
            SpaceTransition transition = prepared();
            TransitionRecoveryReport report = pipeline.recover(new TickStamp(200));
            assertEquals(List.of(transition.id()), report.rolledBack());
            assertTrue(report.settled().isEmpty());
            assertEquals(0, activity.reservationCount(NEXT));
            assertEquals(Optional.of(ORIGIN), activity.sectorOf(SHIP));
        }

        @Test
        @DisplayName("a committed transition settles, because something did")
        void recoverCommitted() {
            SpaceTransition transition = prepared();
            pipeline.commit(transition.id(), new TickStamp(101));
            TransitionRecoveryReport report = pipeline.recover(new TickStamp(200));
            assertEquals(List.of(transition.id()), report.settled());
            assertTrue(report.rolledBack().isEmpty());
            assertEquals(0, activity.reservationCount(NEXT));
            assertEquals(Optional.of(NEXT), activity.sectorOf(SHIP));
        }

        @Test
        @DisplayName("recovery is idempotent and leaves nothing in flight")
        void recoverTwice() {
            prepared();
            pipeline.recover(new TickStamp(200));
            assertEquals(0, pipeline.recover(new TickStamp(201)).resolved());
            assertTrue(pipeline.unsettled().isEmpty());
        }

        @Test
        @DisplayName("restored transitions retake their reservations and continue their ids")
        void restore() {
            SpaceActivityFixture fixture = new SpaceActivityFixture();
            SpaceTransition persisted = new SpaceTransition(
                    new TransitionId(41), SHIP, ORIGIN, NEXT, ARRIVAL,
                    TransitionStage.PREPARED, new TickStamp(90));
            fixture.pipeline.restore(List.of(persisted), new TickStamp(200));
            assertEquals(1, fixture.activity.reservationCount(NEXT));
            assertEquals(List.of(persisted), fixture.pipeline.unsettled());

            fixture.activity.placeShip(OTHER, HOME, new TickStamp(200));
            SpaceTransition minted =
                    fixture.pipeline.prepare(OTHER, ARRIVAL, new TickStamp(200)).orElseThrow();
            assertEquals(42L, minted.id().value(), "ids must continue past what was restored");
        }

        @Test
        @DisplayName("restoring the same transition twice takes one reservation, not two")
        void restoreTwice() {
            // A review found the unconditional reserve: two restores took two reservations,
            // recovery gave one back, and the destination stayed non-empty — and therefore
            // active, and therefore ticketed — for the life of the process.
            SpaceActivityFixture fixture = new SpaceActivityFixture();
            SpaceTransition persisted = new SpaceTransition(
                    new TransitionId(41), SHIP, ORIGIN, NEXT, ARRIVAL,
                    TransitionStage.PREPARED, new TickStamp(90));
            fixture.pipeline.restore(List.of(persisted), new TickStamp(200));
            fixture.pipeline.restore(List.of(persisted), new TickStamp(200));
            assertEquals(1, fixture.activity.reservationCount(NEXT));
            assertEquals(1, fixture.pipeline.unsettled().size());
            fixture.pipeline.recover(new TickStamp(201));
            assertEquals(0, fixture.activity.reservationCount(NEXT));
            assertEquals(List.of(NEXT),
                    fixture.activity.tick(new TickStamp(1_000)).deactivated(),
                    "a leaked reservation would keep the sector active for ever");
        }

        @Test
        @DisplayName("two unsettled transitions for one hull both survive restore and recovery")
        void restoreTwoForOneShip() {
            // A ship-keyed index silently dropped the first of these: it became unreachable from
            // recover() and unsettled(), so its reservation leaked and the next save omitted it
            // while it was still live in memory. A persisted file can carry this shape.
            SpaceActivityFixture fixture = new SpaceActivityFixture();
            SpaceTransition first = new SpaceTransition(
                    new TransitionId(1), SHIP, ORIGIN, NEXT, ARRIVAL,
                    TransitionStage.PREPARED, new TickStamp(90));
            SpaceTransition second = new SpaceTransition(
                    new TransitionId(2), SHIP, ORIGIN, new SectorIndex(0, 1, 0),
                    new WorldPoint(0, 1_000_000, 0), TransitionStage.PREPARED, new TickStamp(91));
            fixture.pipeline.restore(List.of(first, second), new TickStamp(200));
            assertEquals(2, fixture.pipeline.unsettled().size());
            assertEquals(2, fixture.pipeline.recover(new TickStamp(201)).resolved());
            assertEquals(0, fixture.activity.reservationCount(NEXT));
            assertEquals(0, fixture.activity.reservationCount(new SectorIndex(0, 1, 0)));
            assertTrue(fixture.pipeline.unsettled().isEmpty());
        }

        @Test
        @DisplayName("a hull unloaded between prepare and commit is not resurrected by the commit")
        void commitAfterUnload() {
            // Without a re-check, commit relocated a hull the activity record had already let go
            // and put it back — pinning the destination active with nothing left to remove it.
            SpaceTransition transition = prepared();
            activity.removeShip(SHIP, new TickStamp(101));
            assertEquals(SpaceFaultCode.SHIP_NOT_LOADED,
                    pipeline.commit(transition.id(), new TickStamp(101))
                            .fault().orElseThrow().code());
            assertEquals(Optional.empty(), activity.sectorOf(SHIP));
            assertEquals(0, port.calls);
            assertEquals(TransitionStage.PREPARED,
                    pipeline.transition(transition.id()).orElseThrow().stage());
            assertEquals(1, pipeline.recover(new TickStamp(102)).rolledBack().size());
            assertEquals(0, activity.reservationCount(NEXT));
        }

        @Test
        @DisplayName("a terminal restored transition is not treated as in flight")
        void restoreTerminal() {
            SpaceActivityFixture fixture = new SpaceActivityFixture();
            fixture.pipeline.restore(List.of(new SpaceTransition(
                    new TransitionId(7), SHIP, ORIGIN, NEXT, ARRIVAL,
                    TransitionStage.SETTLED, new TickStamp(90))), new TickStamp(200));
            assertTrue(fixture.pipeline.unsettled().isEmpty());
            assertEquals(0, fixture.activity.reservationCount(NEXT));
        }

        @Test
        @DisplayName("pruning drops terminal records and keeps in-flight ones")
        void prune() {
            SpaceTransition first = prepared();
            pipeline.commit(first.id(), new TickStamp(101));
            pipeline.settle(first.id(), new TickStamp(102));
            activity.placeShip(OTHER, HOME, new TickStamp(103));
            SpaceTransition second =
                    pipeline.prepare(OTHER, ARRIVAL, new TickStamp(103)).orElseThrow();
            assertEquals(1, pipeline.pruneTerminal());
            assertEquals(List.of(second), pipeline.all());
        }
    }

    @Nested
    @DisplayName("causal record")
    class Causal {

        @Test
        @DisplayName("every stage is journalled once with its sectors and stage")
        void stagesAreJournalled() {
            SpaceTransition transition = prepared();
            pipeline.commit(transition.id(), new TickStamp(101));
            pipeline.settle(transition.id(), new TickStamp(102));
            List<CausalEntry> entries = journal.details(SHIP).stream()
                    .filter(entry -> entry.kind() == CausalKind.SPACE_TRANSITION)
                    .toList();
            assertEquals(3, entries.size());
            List<TransitionStage> stages = entries.stream()
                    .map(entry -> ((CausalOutcome.SectorTransition) entry.outcome())
                            .stage().orElseThrow())
                    .toList();
            assertEquals(
                    List.of(TransitionStage.PREPARED, TransitionStage.COMMITTED,
                            TransitionStage.SETTLED),
                    stages);
            CausalOutcome.SectorTransition first =
                    (CausalOutcome.SectorTransition) entries.get(0).outcome();
            assertEquals(transition.id().value(), first.transitionId());
            assertEquals(Optional.of(ORIGIN), first.from());
            assertEquals(Optional.of(NEXT), first.to());
            assertEquals(Optional.empty(), first.reason());
        }

        @Test
        @DisplayName("a refusal is journalled with its reason and no stage")
        void refusalsAreJournalled() {
            pipeline.prepare(SHIP, new WorldPoint(2_000, 64, 2_000), new TickStamp(100));
            CausalOutcome.SectorTransition outcome = journal.details(SHIP).stream()
                    .filter(entry -> entry.kind() == CausalKind.SPACE_TRANSITION)
                    .map(entry -> (CausalOutcome.SectorTransition) entry.outcome())
                    .findFirst()
                    .orElseThrow();
            assertEquals(Optional.of(SpaceFaultCode.SAME_SECTOR), outcome.reason());
            assertEquals(Optional.empty(), outcome.stage());
            assertEquals(0L, outcome.transitionId());
        }

        @Test
        @DisplayName("a hull that never transitions appends nothing at all")
        void quietShipsAppendNothing() {
            assertFalse(journal.details(SHIP).stream()
                    .anyMatch(entry -> entry.kind() == CausalKind.SPACE_TRANSITION));
        }
    }

    /** A second pipeline over its own activity record, for the restore cases. */
    private final class SpaceActivityFixture {
        private final SectorActivity activity =
                new SectorActivity(LAYOUT, SectorPolicy.standard());
        private final SpaceTransitionPipeline pipeline = new SpaceTransitionPipeline(
                LAYOUT, activity, port, journal);
    }
}
