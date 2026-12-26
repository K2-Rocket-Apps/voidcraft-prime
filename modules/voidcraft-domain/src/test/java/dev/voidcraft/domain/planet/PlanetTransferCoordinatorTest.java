package dev.voidcraft.domain.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.assertThrows;

import dev.voidcraft.domain.planet.PlanetTransferPorts.Ownership;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.planet.PlanetTransfer.JournalState;
import dev.voidcraft.model.planet.PlanetTransfer.Manifest;
import dev.voidcraft.model.planet.PlanetTransfer.Outcome;
import dev.voidcraft.model.planet.PlanetTransfer.Receipt;
import dev.voidcraft.model.planet.PlanetTransfer.Record;
import dev.voidcraft.model.planet.PlanetTransfer.Request;
import dev.voidcraft.model.planet.PlanetTransfer.Stage;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

class PlanetTransferCoordinatorTest {
    static final Manifest FIXTURE = PlanetTransferFixtures.manifest();
    static final Request REQUEST = FIXTURE.request();

    @Test
    void intentAndInvocationMustBothBeDurableBeforeExactlyOneMove() {
        Rig rig = new Rig();
        assertTrue(rig.coordinator.submit(REQUEST).accepted());
        for (int i = 0; i < 100 && rig.ports.engineCalls == 0; i++) {
            rig.step(false);
            assertEquals(0, rig.ports.engineCalls);
            if (!rig.journal.pending.isEmpty()) {
                Stage next = rig.journal.pending.peek().state().active().map(Record::stage).orElse(null);
                if (next == Stage.INVOKING) {
                    assertEquals(Stage.INTENT_DURABLE, rig.journal.disk.active().orElseThrow().stage());
                    for (int held = 0; held < 3; held++) { rig.step(false); }
                    assertEquals(0, rig.ports.engineCalls, "a queued invocation is not durable authorization");
                    rig.journal.completeWrite(true);
                    rig.step(false);
                    break;
                }
                rig.journal.completeWrite(true);
            }
        }
        rig.finish();
        assertEquals(1, rig.ports.engineCalls);
        assertEquals(Outcome.DESTINATION, rig.coordinator.status(REQUEST.id()).outcome().orElseThrow());
        assertEquals(13, rig.ports.items);
        assertEquals(1, rig.ports.hulls);
        assertEquals(0, rig.ports.inventoryReplays);
        assertEquals(1, rig.ports.released.size());
        assertTrue(rig.journal.disk.active().isEmpty());
        assertTrue(rig.ports.calls.contains("fence:P0_RECONCILE_LIFECYCLE"));
        assertTrue(rig.ports.calls.contains("move:P8_COMMIT"));
        assertTrue(rig.ports.calls.contains("reactivate:P0_RECONCILE_LIFECYCLE"));
    }

    @ParameterizedTest
    @EnumSource(value = Stage.class, mode = EnumSource.Mode.EXCLUDE, names = "QUARANTINED")
    void recoveryAtEveryRecordedStageUsesActualOwnershipAndNeverMovesAgain(Stage stage) {
        for (Ownership side : List.of(Ownership.SOURCE, Ownership.DESTINATION)) {
            JournalState disk = new JournalState(PlanetTransferFixtures.JOURNAL, 4, 1, 0, 0,
                    Optional.of(new Record(FIXTURE, stage, true, 0)), List.of());
            Rig rig = new Rig(disk);
            rig.ports.engine = side;
            rig.ports.stored = side;
            rig.coordinator.recover(disk);
            rig.finish();
            assertEquals(0, rig.ports.engineCalls, stage + " cannot prove that an invocation did not happen");
            assertEquals(side == Ownership.SOURCE ? Outcome.SOURCE : Outcome.DESTINATION,
                    rig.coordinator.status(REQUEST.id()).outcome().orElseThrow());
            assertEquals(13, rig.ports.items);
            assertEquals(0, rig.ports.inventoryReplays);
        }
    }

    @Test
    void recoveryWaitsPastTheStageDeadlineForAHullTheEngineHasNotLoadedYet() {
        // After a restart with nobody near, VS has not loaded the named hull: the fence answers PENDING. Waiting is
        // safe (nothing was mutated by this run, and the hull stays fenced); quarantining a recoverable world is not.
        JournalState disk = new JournalState(PlanetTransferFixtures.JOURNAL, 4, 1, 0, 0,
                Optional.of(new Record(FIXTURE, Stage.RECONCILING, true, 0)), List.of());
        Rig rig = new Rig(disk);
        rig.ports.engine = Ownership.DESTINATION;
        rig.ports.stored = Ownership.DESTINATION;
        rig.ports.fencePendingCalls = 3_000;
        rig.coordinator.recover(disk);
        for (int i = 0; i < 3_000; i++) { rig.step(true); }
        assertFalse(rig.coordinator.status(REQUEST.id()).contained());
        assertFalse(rig.coordinator.status(REQUEST.id()).fatalWorld());
        assertEquals(0, rig.ports.reactivations);
        rig.finish();
        assertEquals(Outcome.DESTINATION, rig.coordinator.status(REQUEST.id()).outcome().orElseThrow());
        assertEquals(0, rig.ports.engineCalls);
    }

    @ParameterizedTest
    @EnumSource(Stage.class)
    void splitOrUnknownStorageIsContainedAtEveryStageAndContainmentFailureIsFatal(Stage stage) {
        for (boolean canContain : new boolean[] {false, true}) {
            JournalState disk = new JournalState(PlanetTransferFixtures.JOURNAL, 4, 1, 0, 0,
                    Optional.of(new Record(FIXTURE, stage, true, 0)), List.of());
            Rig rig = new Rig(disk);
            rig.ports.engine = Ownership.DESTINATION;
            rig.ports.stored = Ownership.SOURCE;
            rig.ports.canContain = canContain;
            rig.coordinator.recover(disk);
            rig.finish();
            assertEquals(0, rig.ports.engineCalls);
            assertEquals(canContain, rig.coordinator.status(REQUEST.id()).contained());
            assertEquals(!canContain, rig.coordinator.status(REQUEST.id()).fatalWorld());
            assertTrue(rig.journal.disk.active().isPresent(), "unresolved obligation must remain durable");
            assertEquals(0, rig.ports.released.size(), "ownership tickets are not thrown away on quarantine");
            assertEquals(0, rig.ports.reactivations);
        }
    }

    @Test
    void aMoveThatThrowsAfterChangingOwnershipIsObservedRatherThanRetried() {
        Rig rig = new Rig();
        rig.ports.throwAfterMove = true;
        rig.coordinator.submit(REQUEST);
        rig.finish();
        assertEquals(1, rig.ports.engineCalls);
        assertEquals(Outcome.DESTINATION, rig.coordinator.status(REQUEST.id()).outcome().orElseThrow());
        assertEquals(13, rig.ports.items);
    }

    @Test
    void crashAfterNativeMoveBeforeTheNextJournalWriteDoesNotDuplicateTheHull() {
        Rig before = new Rig();
        before.coordinator.submit(REQUEST);
        for (int i = 0; i < 100 && before.ports.engineCalls == 0; i++) { before.step(true); }
        assertEquals(1, before.ports.engineCalls);
        assertEquals(Stage.INVOKING, before.journal.disk.active().orElseThrow().stage());
        Rig after = new Rig(before.journal.disk);
        after.ports.engine = before.ports.engine;
        after.ports.stored = before.ports.stored;
        after.coordinator.recover(before.journal.disk);
        after.finish();
        assertEquals(0, after.ports.engineCalls);
        assertEquals(Outcome.DESTINATION, after.coordinator.status(REQUEST.id()).outcome().orElseThrow());
        assertEquals(1, after.ports.hulls);
    }

    @Test
    void terminalReceiptDeduplicatesAfterRestartAndChangedPayloadIsRefused() {
        Receipt receipt = new Receipt(REQUEST.id(), PlanetTransferFixtures.DIGEST, Outcome.DESTINATION, 0);
        JournalState disk = new JournalState(PlanetTransferFixtures.JOURNAL, 20, 1, 0, 0,
                Optional.empty(), List.of(receipt));
        Rig rig = new Rig(disk);
        rig.coordinator.recover(disk);
        assertTrue(rig.coordinator.submit(REQUEST).accepted());
        Request altered = new Request(REQUEST.id(), REQUEST.expected(), REQUEST.adapterBinding(), REQUEST.binding(),
                REQUEST.direction(), REQUEST.source(), REQUEST.destination(), REQUEST.relative(), 1);
        assertEquals(Fault.CONFLICT, rig.coordinator.submit(altered).fault());
        for (int i = 0; i < 5; i++) { rig.step(true); }
        assertEquals(0, rig.ports.engineCalls);
        assertEquals(0, rig.ports.preparations);
        assertEquals(Outcome.DESTINATION, rig.coordinator.status(REQUEST.id()).outcome().orElseThrow());
    }

    @Test
    void expiredIdentityCannotAllocateOrInvokeAgain() {
        Rig rig = new Rig(new JournalState(PlanetTransferFixtures.JOURNAL, 20, 1, 1, 0,
                Optional.empty(), List.of()));
        assertEquals(Fault.EXPIRED, rig.coordinator.submit(REQUEST).fault());
        assertEquals(0, rig.ports.engineCalls);
        assertEquals(0, rig.journal.pending.size());
    }

    @Test
    void staleOrDuplicateAcknowledgementsCannotAdvanceAnotherGeneration() {
        Rig rig = new Rig();
        rig.coordinator.submit(REQUEST);
        rig.step(false);
        rig.journal.injected.add(new PlanetJournal.WriteCompletion(99, 99, true, Fault.NONE));
        rig.step(false);
        assertEquals(0, rig.ports.engineCalls);
        rig.journal.completeWrite(true);
        rig.step(false);
        rig.journal.injected.add(new PlanetJournal.WriteCompletion(1, 2, true, Fault.NONE));
        rig.finish();
        assertEquals(1, rig.ports.engineCalls);
    }

    @Test
    void writeTimeoutCannotMoveAndDoesNotReleaseUnresolvedResources() {
        Rig rig = new Rig();
        rig.coordinator.submit(REQUEST);
        for (int i = 0; i < 100; i++) {
            rig.step(false);
            if (!rig.journal.pending.isEmpty()) {
                if (rig.journal.pending.peek().state().active().map(Record::stage).orElse(null) == Stage.INVOKING) {
                    break;
                }
                rig.journal.completeWrite(true);
            }
        }
        rig.nano += 10_000_000_000L;
        rig.step(false);
        rig.step(false);
        assertEquals(0, rig.ports.engineCalls);
        assertFalse(rig.journal.usable());
        assertTrue(rig.coordinator.status(REQUEST.id()).fatalWorld());
        assertEquals(0, rig.ports.released.size());
        rig.journal.completeWrite(true);
        rig.step(false);
        assertEquals(0, rig.ports.engineCalls, "late write cannot revive a timed-out transfer");
    }

    @Test
    void staleInvocationFrameAndBudgetViolationsRefuseBeforeEngineMutation() {
        for (boolean badFrame : new boolean[] {false, true}) {
            Rig rig = new Rig();
            rig.ports.staleInvocation = badFrame;
            rig.ports.exceedBudget = !badFrame;
            rig.coordinator.submit(REQUEST);
            rig.finish();
            assertEquals(0, rig.ports.engineCalls);
        }
    }

    @Test
    void cancellationBeforeFencingReleasesOnlyItsOwnResourcesAndRecordsAReceipt() {
        Rig rig = new Rig();
        rig.ports.preparePending = true;
        rig.coordinator.submit(REQUEST);
        for (int i = 0; i < 8; i++) { rig.step(true); }
        rig.coordinator.cancel(REQUEST.id());
        rig.finish();
        assertEquals(0, rig.ports.engineCalls);
        assertEquals(0, rig.ports.fences);
        assertEquals(Set.of(REQUEST.id()), rig.ports.released);
        assertEquals(Outcome.CANCELLED, rig.coordinator.status(REQUEST.id()).outcome().orElseThrow());
    }

    @Test
    void unavailableDestinationCancelsPreparationWithoutFencingOrQuarantiningTheShip() {
        Rig rig = new Rig();
        rig.ports.destinationUnavailable = true;
        rig.coordinator.submit(REQUEST);
        rig.finish();
        assertEquals(Outcome.CANCELLED, rig.coordinator.status(REQUEST.id()).outcome().orElseThrow());
        assertFalse(rig.coordinator.status(REQUEST.id()).contained());
        assertEquals(0, rig.ports.fences);
        assertEquals(0, rig.ports.engineCalls);
        assertEquals(Set.of(REQUEST.id()), rig.ports.released);
    }

    @Test
    void preparationDeadlineStopsWorkAtExactlyTwelveHundredTicksAndCancels() {
        Rig rig = new Rig();
        rig.ports.preparePending = true;
        rig.coordinator.submit(REQUEST);
        rig.step(true); // first work, tick 1: deadline tick 1201
        rig.tick = 1199;
        rig.step(true);
        assertFalse(rig.coordinator.status(REQUEST.id()).completed());
        int inspected = rig.ports.preparations;
        rig.step(true);
        assertEquals(inspected, rig.ports.preparations, "deadline must be checked before more world work");
        rig.finish();
        assertEquals(Outcome.CANCELLED, rig.coordinator.status(REQUEST.id()).outcome().orElseThrow());
        assertEquals(0, rig.ports.engineCalls);
    }

    @Test
    void recoveryPreservesAnAlreadyDurableCancellationReceipt() {
        Receipt cancelled = new Receipt(REQUEST.id(), PlanetTransferFixtures.DIGEST, Outcome.CANCELLED, 0);
        Rig rig = new Rig(new JournalState(PlanetTransferFixtures.JOURNAL, 20, 1, 0, 0,
                Optional.of(new Record(FIXTURE, Stage.TERMINAL, false, 0)), List.of(cancelled)));
        rig.coordinator.recover(rig.journal.disk);
        rig.finish();
        assertEquals(Outcome.CANCELLED, rig.coordinator.status(REQUEST.id()).outcome().orElseThrow());
        assertTrue(rig.journal.disk.active().isEmpty());
        assertEquals(0, rig.ports.engineCalls);
    }

    @Test
    void backwardsWallClockCannotInvalidateAnOtherwiseDurableTransition() {
        FakeJournal journal = new FakeJournal(JournalState.empty(PlanetTransferFixtures.JOURNAL).allocate());
        FakePorts ports = new FakePorts();
        AtomicInteger calls = new AtomicInteger();
        var coordinator = new PlanetTransferCoordinator(journal, ports,
                () -> calls.getAndIncrement() == 0 ? 1_000 : 100);
        coordinator.submit(REQUEST);
        for (int tick = 1; tick < 80; tick++) {
            journal.completeWrite(true);
            for (TickPhase phase : List.of(TickPhase.P0_RECONCILE_LIFECYCLE, TickPhase.P8_COMMIT,
                    TickPhase.P10_PERSIST_AND_PUBLISH)) {
                ports.phase = phase;
                coordinator.advance(new TickStamp(tick), tick * 50_000_000L, phase);
            }
        }
        assertTrue(coordinator.status(REQUEST.id()).completed());
        assertEquals(1_000, journal.disk.clockMillis());
    }

    @Test
    void fencingMustActuallyAdvanceTheIncarnationBeforeAnyMove() {
        Rig rig = new Rig();
        rig.ports.noNewEpoch = true;
        rig.coordinator.submit(REQUEST);
        rig.finish();
        assertEquals(0, rig.ports.engineCalls);
        assertTrue(rig.coordinator.status(REQUEST.id()).contained());
    }

    @Test
    void aFenceRefusedBeforeAnythingIsFencedOrMovedCancelsTheCrossingAndKeepsTheWorldOpen() {
        // Seen live: a block set on her deck in the last seconds before the capture line refused the fence, and the
        // world was quarantined although her hull had not been touched.
        Rig rig = new Rig();
        rig.ports.refuseFence = true;
        rig.coordinator.submit(REQUEST);
        rig.finish();
        var status = rig.coordinator.status(REQUEST.id());
        assertFalse(status.contained(), "nothing was fenced or moved: there is no ownership to doubt");
        assertFalse(status.fatalWorld());
        assertEquals(Outcome.CANCELLED, status.outcome().orElseThrow());
        assertEquals(Fault.CONFLICT, status.fault());
        assertEquals(0, rig.ports.engineCalls);
        assertEquals(0, rig.ports.reactivations, "she was never fenced, so there is nothing to give back");
        assertEquals(Set.of(REQUEST.id()), rig.ports.released);
        assertTrue(rig.journal.disk.active().isEmpty());
    }

    @Test
    void theInvocationIsWrittenWithHerHullAsSheStandsWhenTheMoveIsAskedFor() {
        // The world stays live while she waits, fenced, for the line. The save made in the move's own tick holds the
        // hull of that tick, so that is the hull a recovery after a crash must find written down.
        Rig rig = new Rig();
        rig.ports.changedSinceTheFence = true;
        rig.coordinator.submit(REQUEST);
        rig.finish();
        assertFalse(rig.coordinator.status(REQUEST.id()).contained());
        assertEquals(Outcome.DESTINATION, rig.coordinator.status(REQUEST.id()).outcome().orElseThrow());
        Manifest moved = rig.ports.moved.manifest();
        assertEquals(51, moved.hullBlocks());
        assertEquals("ef".repeat(32), moved.hullFingerprint());
        assertEquals(moved, rig.journal.invoking.orElseThrow(), "written before the move, and the same");
    }

    @Test
    void whatSheStandsAsCannotBeAnotherFenceOrAnotherRoster() {
        Rig rig = new Rig();
        rig.ports.standsAsAnother = true;
        rig.coordinator.submit(REQUEST);
        rig.finish();
        assertTrue(rig.coordinator.status(REQUEST.id()).contained());
        assertEquals(0, rig.ports.engineCalls);
    }

    @Test
    void aFenceRefusedWhileRecoveringAfterARestartIsStillContained() {
        // A saved record cannot say where the hull is, so a recovery that cannot take her must keep the world closed.
        JournalState disk = new JournalState(PlanetTransferFixtures.JOURNAL, 4, 1, 0, 0,
                Optional.of(new Record(FIXTURE, Stage.PREPARING, true, 0)), List.of());
        Rig rig = new Rig(disk);
        rig.ports.refuseFence = true;
        rig.coordinator.recover(disk);
        rig.finish();
        assertTrue(rig.coordinator.status(REQUEST.id()).contained());
        assertEquals(0, rig.ports.released.size());
    }

    @Test
    void oneOperationAndOneAuthoritativeThreadOwnTheCoordinator() throws Exception {
        Rig rig = new Rig();
        assertTrue(rig.coordinator.submit(REQUEST).accepted());
        assertTrue(rig.coordinator.submit(REQUEST).accepted());
        Request second = new Request(new Id(REQUEST.id().journal(), 2), REQUEST.expected(), REQUEST.adapterBinding(),
                REQUEST.binding(), REQUEST.direction(), REQUEST.source(), REQUEST.destination(), REQUEST.relative(), 0);
        assertEquals(Fault.UNRESOLVED, rig.coordinator.submit(second).fault());
        AtomicReference<Throwable> error = new AtomicReference<>();
        Thread outsider = new Thread(() -> {
            try { rig.coordinator.cancel(REQUEST.id()); } catch (Throwable failure) { error.set(failure); }
        });
        outsider.start();
        outsider.join();
        assertTrue(error.get() instanceof IllegalStateException);
        rig.finish();
        assertEquals(1, rig.ports.engineCalls);
        assertThrows(IllegalArgumentException.class, () -> rig.coordinator.advance(new TickStamp(0), 0,
                TickPhase.P0_RECONCILE_LIFECYCLE));
    }

    @Test
    void everyJournalWriteCanCrashBeforeOrAfterDiskCommitWithoutAnotherNativeInvocation() {
        Rig live = new Rig();
        live.coordinator.submit(REQUEST);
        int writes = 0;
        for (int i = 0; i < 100; i++) {
            live.step(false);
            if (live.journal.pending.isEmpty()) {
                if (live.coordinator.status(REQUEST.id()).completed()) { break; }
                continue;
            }
            writes++;
            for (JournalState disk : List.of(live.journal.disk, live.journal.pending.peek().state())) {
                Rig restarted = new Rig(disk);
                restarted.ports.engine = live.ports.engine;
                restarted.ports.stored = live.ports.stored;
                restarted.coordinator.recover(disk);
                if (disk.active().isPresent()) { restarted.finish(); }
                else { restarted.step(true); }
                assertEquals(0, restarted.ports.engineCalls, "recovery must not replay a possibly completed move");
                assertFalse(restarted.coordinator.status(REQUEST.id()).fatalWorld());
            }
            live.journal.completeWrite(true);
        }
        assertTrue(writes >= Stage.values().length - 1, "cover stage records, terminal receipt and active removal");
        assertTrue(live.coordinator.status(REQUEST.id()).completed());
    }

    @ParameterizedTest
    @EnumSource(value = Stage.class, mode = EnumSource.Mode.EXCLUDE, names = "QUARANTINED")
    void aFailedWriteAtAnyStageDisablesAdmissionAndHoldsRecoveryResources(Stage stage) {
        Rig rig = new Rig();
        rig.coordinator.submit(REQUEST);
        boolean reached = false;
        for (int i = 0; i < 100; i++) {
            rig.step(false);
            if (rig.journal.pending.isEmpty()) { continue; }
            if (rig.journal.pending.peek().state().active().map(Record::stage).orElse(null) == stage) {
                reached = true;
                int moves = rig.ports.engineCalls;
                rig.journal.completeWrite(false);
                rig.step(false);
                assertTrue(rig.coordinator.status(REQUEST.id()).fatalWorld());
                assertEquals(0, rig.ports.released.size());
                assertEquals(moves, rig.ports.engineCalls);
                assertFalse(rig.coordinator.submit(REQUEST).accepted());
                break;
            }
            rig.journal.completeWrite(true);
        }
        assertTrue(reached, "failure was injected at " + stage);
    }

    @Test
    void cancelBetweenPreparationAndLifecycleDoesNotAcquireAFence() {
        Rig rig = new Rig();
        rig.coordinator.submit(REQUEST);
        while (rig.ports.preparations < 2) { rig.step(true); }
        rig.coordinator.cancel(REQUEST.id());
        rig.finish();
        assertEquals(0, rig.ports.fences);
        assertEquals(Outcome.CANCELLED, rig.coordinator.status(REQUEST.id()).outcome().orElseThrow());
    }

    @Test
    void unsupportedHullIsRefusedWithoutBringingDownTheWorld() {
        Rig rig = new Rig();
        rig.ports.unsupportedHull = true;
        rig.coordinator.submit(REQUEST);
        rig.finish();
        assertFalse(rig.coordinator.status(REQUEST.id()).fatalWorld());
        assertEquals(Fault.CAPACITY, rig.coordinator.status(REQUEST.id()).fault());
        assertEquals(Outcome.CANCELLED, rig.coordinator.status(REQUEST.id()).outcome().orElseThrow());
        assertEquals(0, rig.ports.fences);
        assertEquals(0, rig.ports.engineCalls);
    }

    @Test
    void checkpointCannotReplaceTheFencedHullOrRoster() {
        Rig rig = new Rig();
        rig.ports.changedHull = true;
        rig.coordinator.submit(REQUEST);
        rig.finish();
        assertEquals(0, rig.ports.engineCalls);
        assertTrue(rig.coordinator.status(REQUEST.id()).contained());
    }

    @Test
    void unreadyClientTimesOutWithoutInvokingAndProvesSourceBeforeResuming() {
        Rig rig = new Rig();
        rig.ports.clientPending = true;
        rig.coordinator.submit(REQUEST);
        while (rig.ports.readinessChecks == 0) { rig.step(true); }
        rig.tick += 1200;
        rig.step(true);
        rig.finish();
        assertEquals(0, rig.ports.engineCalls);
        assertEquals(Outcome.CANCELLED, rig.coordinator.status(REQUEST.id()).outcome().orElseThrow());
        assertEquals(1, rig.ports.reactivations);
        assertTrue(rig.ports.calls.contains("observe:P8_COMMIT"));
    }

    @Test
    void duplicatedPhaseCallbacksCannotSpendTheWorkBudgetTwice() {
        Rig rig = new Rig();
        rig.ports.preparePending = true;
        rig.coordinator.submit(REQUEST);
        for (int i = 0; i < 5; i++) { rig.step(true); }
        rig.tick++;
        rig.ports.phase = TickPhase.P8_COMMIT;
        for (int i = 0; i < 5; i++) {
            rig.coordinator.advance(new TickStamp(rig.tick), rig.nano, TickPhase.P8_COMMIT);
        }
        int calls = rig.ports.preparations;
        rig.coordinator.advance(new TickStamp(rig.tick), rig.nano, TickPhase.P8_COMMIT);
        assertEquals(calls, rig.ports.preparations);
    }

    @Test
    void ownershipInspectionCannotExceedItsCellBudgetAndThenResumeTheShip() {
        Rig rig = new Rig();
        rig.ports.excessObservation = true;
        rig.coordinator.submit(REQUEST);
        rig.finish();
        assertEquals(0, rig.ports.reactivations);
        assertTrue(rig.coordinator.status(REQUEST.id()).contained());
        assertEquals(0, rig.ports.released.size());
    }

    static final class Rig {
        final FakeJournal journal;
        final FakePorts ports = new FakePorts();
        final PlanetTransferCoordinator coordinator;
        long tick;
        long nano;

        Rig() { this(JournalState.empty(PlanetTransferFixtures.JOURNAL).allocate()); }
        Rig(JournalState disk) {
            journal = new FakeJournal(disk);
            coordinator = new PlanetTransferCoordinator(journal, ports);
        }

        void step(boolean completeWrite) {
            if (completeWrite) { journal.completeWrite(true); }
            tick++;
            nano += 50_000_000;
            for (TickPhase phase : List.of(TickPhase.P0_RECONCILE_LIFECYCLE, TickPhase.P8_COMMIT,
                    TickPhase.P10_PERSIST_AND_PUBLISH)) {
                ports.phase = phase;
                coordinator.advance(new TickStamp(tick), nano, phase);
            }
        }

        void finish() {
            for (int i = 0; i < 100; i++) {
                step(true);
                var status = coordinator.status(REQUEST.id());
                if (status.fatalWorld() || status.contained()
                        || status.completed() && journal.snapshot().active().isEmpty() && journal.pending.isEmpty()) {
                    return;
                }
            }
            assertTrue(false, "coordinator did not finish: " + coordinator.status(REQUEST.id()));
        }
    }

    static final class FakeJournal implements PlanetJournal {
        record Write(long token, JournalState state) { }
        JournalState disk;
        JournalState published;
        final ArrayDeque<Write> pending = new ArrayDeque<>();
        final ArrayDeque<Write> written = new ArrayDeque<>();
        final ArrayDeque<WriteCompletion> injected = new ArrayDeque<>();
        long token;
        Fault fault = Fault.NONE;
        Optional<Manifest> invoking = Optional.empty();

        FakeJournal(JournalState disk) { this.disk = disk; published = disk; }
        @Override public boolean usable() { return fault == Fault.NONE; }
        @Override public Fault fault() { return fault; }
        @Override public JournalState snapshot() { return published; }
        @Override public String fingerprint(Request request) {
            return REQUEST.equals(request) ? PlanetTransferFixtures.DIGEST : "cd".repeat(32);
        }
        @Override public Submission submit(JournalState next, long expected) {
            if (!usable()) { return new Submission(false, 0, fault); }
            assertEquals(published.generation(), expected);
            assertEquals(expected + 1, next.generation());
            assertTrue(pending.isEmpty(), "coordinator has one outstanding journal decision");
            pending.add(new Write(++token, next));
            return new Submission(true, token, Fault.NONE);
        }
        void completeWrite(boolean success) {
            Write write = pending.poll();
            if (write == null) { return; }
            if (success) {
                disk = write.state(); written.add(write);
                disk.active().filter(record -> record.stage() == Stage.INVOKING)
                        .ifPresent(record -> invoking = Optional.of(record.manifest()));
            }
            else { fault = Fault.DURABILITY_UNAVAILABLE; }
        }
        @Override public List<WriteCompletion> drain() {
            List<WriteCompletion> result = new ArrayList<>();
            while (!injected.isEmpty()) { result.add(injected.poll()); }
            while (!written.isEmpty()) {
                Write write = written.poll();
                if (usable()) { published = write.state(); }
                result.add(new WriteCompletion(write.token(), write.state().generation(), usable(), fault));
            }
            return List.copyOf(result);
        }
        @Override public void invalidate(Fault reason) { fault = reason; }
    }

    static final class FakePorts implements PlanetTransferPorts {
        Ownership engine = Ownership.SOURCE;
        Ownership stored = Ownership.SOURCE;
        TickPhase phase;
        boolean throwAfterMove;
        boolean canContain = true;
        boolean staleInvocation;
        boolean exceedBudget;
        boolean preparePending;
        boolean destinationUnavailable;
        boolean noNewEpoch;
        boolean refuseFence;
        boolean changedSinceTheFence;
        boolean standsAsAnother;
        Invocation moved;
        boolean unsupportedHull;
        boolean changedHull;
        boolean clientPending;
        boolean excessObservation;
        int readinessChecks;
        int engineCalls;
        int fences;
        int preparations;
        int reactivations;
        int inventoryReplays;
        int hulls = 1;
        int items = 13;
        final Set<Id> released = new HashSet<>();
        final List<String> calls = new ArrayList<>();

        void call(String name, TickPhase required) { assertEquals(required, phase); calls.add(name + ":" + phase); }
        @Override public Preparation prepare(Request request, WorkBudget budget, TickStamp tick) {
            call("prepare", TickPhase.P8_COMMIT);
            preparations++;
            if (unsupportedHull) {
                return new Preparation(Progress.REFUSED, Optional.empty(), Usage.none(), Fault.CAPACITY);
            }
            Usage used = budget.cells() == 0 ? Usage.none()
                    : new Usage(exceedBudget ? WorkBudget.MAX_CELLS + 1 : WorkBudget.MAX_CELLS, 1, 64);
            if (destinationUnavailable && budget.cells() > 0) {
                return new Preparation(Progress.REFUSED, Optional.empty(), used, Fault.UNKNOWN);
            }
            return new Preparation(preparePending ? Progress.PENDING : Progress.READY, Optional.of(FIXTURE), used,
                    Fault.NONE);
        }
        int fencePendingCalls;
        @Override public Fence fence(Manifest manifest, boolean recovery, TickStamp tick) {
            call("fence", TickPhase.P0_RECONCILE_LIFECYCLE);
            if (refuseFence) {
                return new Fence(manifest.request().id(), Progress.REFUSED, manifest.fenced(), Fault.CONFLICT);
            }
            fences++;
            if (fencePendingCalls > 0) {
                fencePendingCalls--;
                return new Fence(manifest.request().id(), Progress.PENDING, manifest.fenced(), Fault.NONE);
            }
            ShipHandle handle = noNewEpoch ? REQUEST.expected()
                    : new ShipHandle(manifest.fenced().ship(), new ShipEpoch(recovery ? 20 : 3));
            return new Fence(manifest.request().id(), Progress.READY, handle, Fault.NONE);
        }
        @Override public Preparation checkpoint(Manifest manifest, WorkBudget budget, TickStamp tick) {
            call("checkpoint", TickPhase.P8_COMMIT);
            if (changedHull) {
                manifest = new Manifest(manifest.request(), manifest.requestFingerprint(), manifest.fenced(),
                        49, 1, "cd".repeat(32), manifest.passengers(), manifest.checkpoints());
            }
            return new Preparation(Progress.READY, Optional.of(manifest), new Usage(WorkBudget.MAX_CELLS, 0, 64),
                    Fault.NONE);
        }
        Completion ready(Manifest manifest, ShipHandle handle) {
            return new Completion(manifest.request().id(), handle, Progress.READY, Usage.none(), Fault.NONE);
        }
        @Override public Completion ready(Manifest manifest, ShipHandle handle, WorkBudget budget, TickStamp tick) {
            call("ready", TickPhase.P8_COMMIT);
            readinessChecks++;
            if (clientPending) {
                return new Completion(manifest.request().id(), handle, Progress.PENDING, Usage.none(), Fault.NONE);
            }
            return ready(manifest, handle);
        }
        @Override public Manifest standing(Manifest manifest, ShipHandle handle, TickStamp tick) {
            if (standsAsAnother) {
                return new Manifest(manifest.request(), manifest.requestFingerprint(),
                        new ShipHandle(handle.ship(), new ShipEpoch(99)), 51, 1, "ef".repeat(32),
                        manifest.passengers(), manifest.checkpoints());
            }
            return !changedSinceTheFence ? manifest : new Manifest(manifest.request(), manifest.requestFingerprint(),
                    manifest.fenced(), 51, 1, "ef".repeat(32), manifest.passengers(), manifest.checkpoints());
        }
        @Override public Invocation invocation(Manifest manifest, ShipHandle handle, TickStamp tick) {
            call("invocation", TickPhase.P8_COMMIT);
            return new Invocation(manifest, handle, manifest.request().source(), manifest.request().destination(),
                    staleInvocation ? tick.tick() - 1 : tick.tick());
        }
        @Override public Invoked moveOnce(Invocation invocation) {
            call("move", TickPhase.P8_COMMIT);
            moved = invocation;
            engineCalls++;
            engine = Ownership.DESTINATION;
            // Fake native persistence is independent from the journal; recovery tests choose each side explicitly.
            stored = Ownership.DESTINATION;
            if (throwAfterMove) { throw new IllegalStateException("native exception after relocation"); }
            return new Invoked(Fault.NONE);
        }
        @Override public OwnershipEvidence observe(Manifest manifest, ShipHandle handle, WorkBudget budget,
                TickStamp tick) {
            call("observe", TickPhase.P8_COMMIT);
            return new OwnershipEvidence(manifest.request().id(), handle, manifest.request().adapterBinding(),
                    engine, stored, tick.tick(), Map.of("components", 17L, "power", 11L), true, true, true,
                    new Usage(excessObservation ? WorkBudget.MAX_CELLS + 1 : WorkBudget.MAX_CELLS, 0, 64));
        }
        @Override public Completion placeCrew(Manifest manifest, ShipHandle handle, Ownership owner,
                WorkBudget budget, TickStamp tick) {
            call("crew", TickPhase.P8_COMMIT);
            assertEquals(engine, owner);
            return ready(manifest, handle);
        }
        @Override public Completion reactivate(Manifest manifest, ShipHandle handle, Ownership owner, TickStamp tick) {
            call("reactivate", TickPhase.P0_RECONCILE_LIFECYCLE);
            reactivations++;
            return ready(manifest, handle);
        }
        @Override public Containment contain(Manifest manifest, ShipHandle handle, TickStamp tick) {
            assertTrue(phase == TickPhase.P0_RECONCILE_LIFECYCLE || phase == TickPhase.P8_COMMIT);
            return new Containment(canContain, canContain, canContain, true);
        }
        @Override public void releaseResources(Id request) {
            call("release", TickPhase.P8_COMMIT);
            released.add(request);
        }
    }
}
