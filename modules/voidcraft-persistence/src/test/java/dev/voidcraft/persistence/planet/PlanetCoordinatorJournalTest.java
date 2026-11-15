package dev.voidcraft.persistence.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.planet.PlanetTransferCoordinator;
import dev.voidcraft.domain.planet.PlanetTransferPorts;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.planet.PlanetTransfer.Manifest;
import dev.voidcraft.model.planet.PlanetTransfer.Outcome;
import dev.voidcraft.model.planet.PlanetTransfer.Request;
import dev.voidcraft.model.planet.PlanetTransfer.Stage;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.thread.TickPhase;
import dev.voidcraft.model.time.TickStamp;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;

/** Exercises the actual encoding, asynchronous writer, generation checks and coordinator together. */
class PlanetCoordinatorJournalTest {
    @Test
    void durableIntentAndReceiptSurviveAnActualWriterReopen() throws Exception {
        PlanetJournalTest.MemoryStore store = new PlanetJournalTest.MemoryStore();
        Manifest initial = PlanetJournalTest.manifest(List.of());
        try (AsyncPlanetJournal journal = new AsyncPlanetJournal(store, PlanetJournalTest.SERVER)) {
            assertTrue(journal.submit(journal.snapshot().allocate(), 0).accepted());
            assertTrue(PlanetJournalTest.awaitCompletions(journal, 1).get(0).durable());
            Engine ports = new Engine(initial, journal);
            PlanetTransferCoordinator coordinator = new PlanetTransferCoordinator(journal, ports, () -> 1_000);
            assertTrue(coordinator.submit(initial.request()).accepted());
            drive(coordinator, journal, initial.request().id());
            assertEquals(1, ports.moves);
            assertTrue(ports.released);
            assertEquals(Outcome.DESTINATION, coordinator.status(initial.request().id()).outcome().orElseThrow());
            assertTrue(journal.snapshot().active().isEmpty());
            assertEquals(journal.snapshot(), new PlanetJournalCodec().decode(store.bytes.orElseThrow()));
        }
        try (AsyncPlanetJournal reopened = new AsyncPlanetJournal(store, PlanetJournalTest.SERVER)) {
            Engine ports = new Engine(initial, reopened);
            PlanetTransferCoordinator coordinator = new PlanetTransferCoordinator(reopened, ports);
            coordinator.recover(reopened.snapshot());
            assertTrue(coordinator.submit(initial.request()).accepted());
            Request original = initial.request();
            Request changed = new Request(original.id(), original.expected(), original.adapterBinding(),
                    original.binding(), original.direction(), original.source(), original.destination(),
                    original.relative(), original.bodyTick() + 1);
            assertEquals(Fault.CONFLICT, coordinator.submit(changed).fault());
            drive(coordinator, reopened, initial.request().id());
            assertEquals(0, ports.moves);
            assertFalse(ports.released);
            assertEquals(Outcome.DESTINATION, coordinator.status(initial.request().id()).outcome().orElseThrow());
        }
    }

    private static void drive(PlanetTransferCoordinator coordinator, AsyncPlanetJournal journal, Id id)
            throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        for (long tick = 1; System.nanoTime() < deadline; tick++) {
            for (TickPhase phase : List.of(TickPhase.P0_RECONCILE_LIFECYCLE, TickPhase.P8_COMMIT,
                    TickPhase.P10_PERSIST_AND_PUBLISH)) {
                coordinator.advance(new TickStamp(tick), System.nanoTime(), phase);
            }
            assertTrue(journal.usable(), () -> "real journal refused transition: " + coordinator.status(id));
            assertFalse(coordinator.status(id).fatalWorld());
            assertFalse(coordinator.status(id).contained());
            if (coordinator.status(id).completed() && journal.snapshot().active().isEmpty()) { return; }
            Thread.sleep(2);
        }
        assertTrue(false, "real writer did not finish: " + coordinator.status(id));
    }

    private static final class Engine implements PlanetTransferPorts {
        private final Manifest initial;
        private final AsyncPlanetJournal journal;
        private Ownership engine = Ownership.SOURCE;
        private Ownership stored = Ownership.SOURCE;
        private int moves;
        private boolean released;

        Engine(Manifest initial, AsyncPlanetJournal journal) { this.initial = initial; this.journal = journal; }

        @Override public Preparation prepare(Request request, WorkBudget budget, TickStamp tick) {
            return new Preparation(Progress.READY, Optional.of(initial), Usage.none(), Fault.NONE);
        }
        @Override public Fence fence(Manifest manifest, boolean recovery, TickStamp tick) {
            return new Fence(manifest.request().id(), Progress.READY, manifest.fenced(), Fault.NONE);
        }
        @Override public Preparation checkpoint(Manifest manifest, WorkBudget budget, TickStamp tick) {
            return new Preparation(Progress.READY, Optional.of(manifest), Usage.none(), Fault.NONE);
        }
        @Override public Completion ready(Manifest manifest, ShipHandle handle, WorkBudget budget, TickStamp tick) {
            return done(manifest, handle);
        }
        @Override public Invocation invocation(Manifest manifest, ShipHandle handle, TickStamp tick) {
            return new Invocation(manifest, handle, manifest.request().source(), manifest.request().destination(),
                    tick.tick());
        }
        @Override public Invoked moveOnce(Invocation invocation) {
            assertEquals(Stage.INVOKING, journal.snapshot().active().orElseThrow().stage());
            moves++;
            engine = Ownership.DESTINATION;
            stored = Ownership.DESTINATION;
            return new Invoked(Fault.NONE);
        }
        @Override public OwnershipEvidence observe(Manifest manifest, ShipHandle handle, WorkBudget budget,
                TickStamp tick) {
            return new OwnershipEvidence(manifest.request().id(), handle, manifest.request().adapterBinding(),
                    engine, stored, tick.tick(), Map.of(), true, true, true, Usage.none());
        }
        @Override public Completion placeCrew(Manifest manifest, ShipHandle handle, Ownership owner,
                WorkBudget budget, TickStamp tick) {
            return done(manifest, handle);
        }
        @Override public Completion reactivate(Manifest manifest, ShipHandle handle, Ownership owner, TickStamp tick) {
            return done(manifest, handle);
        }
        @Override public Containment contain(Manifest manifest, ShipHandle handle, TickStamp tick) {
            return new Containment(true, true, true, true);
        }
        @Override public void releaseResources(Id id) {
            assertEquals(Outcome.DESTINATION, journal.snapshot().receipts().get(0).outcome());
            released = true;
        }
        private Completion done(Manifest manifest, ShipHandle handle) {
            return new Completion(manifest.request().id(), handle, Progress.READY, Usage.none(), Fault.NONE);
        }
    }
}
