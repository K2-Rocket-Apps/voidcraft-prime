package dev.voidcraft.adapter.vs;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.planet.PlanetTransferPorts.Progress;
import dev.voidcraft.domain.ship.ShipCheckpointPort;
import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.ship.LifecycleReason;
import dev.voidcraft.model.ship.ShipEpoch;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.ship.ShipLifecycleState;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.persistence.identity.PlanetIdentityPersistence;
import dev.voidcraft.persistence.identity.ShipIdentitySnapshot;
import dev.voidcraft.persistence.identity.ShipIdentityStore;
import java.util.ArrayDeque;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;

class VsIdentityCheckpointDeadlineTest {
    private static final Id ID = new Id(new UUID(39, 7), 1);
    private static final DimensionKey SPACE = new DimensionKey("voidcraft", "space");

    @Test
    void barrierTimeoutIsStickyAndCannotQueueTheWriteOnLateAcknowledgement() {
        var rig = new Rig(false);
        assertEquals(Progress.PENDING, rig.capture().progress());
        rig.clock.set(TimeUnit.SECONDS.toNanos(10));
        assertEquals(Fault.TIMEOUT, rig.capture().fault());
        rig.nextJob();
        assertEquals(Fault.TIMEOUT, rig.capture().fault());
        assertTrue(rig.jobs.isEmpty());
        assertEquals(ShipIdentitySnapshot.EMPTY, rig.stored);
    }

    @Test
    void writeFinishingAfterDeadlineCannotBecomeReadyEvenWithoutAnInterveningPoll() {
        var rig = new Rig(false);
        rig.capture(); rig.nextJob(); rig.capture();
        rig.clock.set(TimeUnit.SECONDS.toNanos(11)); rig.nextJob();
        assertEquals(Fault.TIMEOUT, rig.capture().fault());
        assertTrue(rig.capture().checkpoint().isEmpty());
        var fenced = rig.record.handle();
        assertThrows(IllegalStateException.class, () -> rig.port.release(ID, fenced));
        rig.record.resumeTransfer(ID, fenced, SPACE, true, new TickStamp(4));
        rig.port.release(ID, fenced);
        assertTrue(rig.jobs.isEmpty());
    }

    @Test
    void timelyCompletionStaysUsableWhenGameThreadPollsMuchLater() {
        var rig = new Rig(false);
        rig.capture();
        rig.clock.set(TimeUnit.SECONDS.toNanos(8)); rig.nextJob();
        rig.capture();
        rig.clock.set(TimeUnit.SECONDS.toNanos(16)); rig.nextJob();
        rig.clock.set(TimeUnit.SECONDS.toNanos(60));
        assertEquals(Progress.READY, rig.capture().progress());
        assertEquals(1, rig.stored.ships().size());
    }

    @Test
    void deadlineStartsBeforeSynchronousSubmission() {
        var rig = new Rig(true);
        assertEquals(Fault.TIMEOUT, rig.capture().fault());
        assertEquals(ShipIdentitySnapshot.EMPTY, rig.stored);
        assertTrue(rig.jobs.isEmpty());
    }

    private static final class Rig implements ShipIdentityStore {
        final AtomicLong clock = new AtomicLong();
        final ArrayDeque<Runnable> jobs = new ArrayDeque<>();
        final VsShipRecord record = new VsShipRecord(new ShipKey(39), 700, SPACE, 8, new TickStamp(0));
        final VsIdentityCheckpoint port;
        ShipIdentitySnapshot stored = ShipIdentitySnapshot.EMPTY;
        Rig(boolean slow) {
            var persistence = new PlanetIdentityPersistence(this, work -> {
                if (slow) { clock.addAndGet(TimeUnit.SECONDS.toNanos(11)); work.run(); }
                else { jobs.add(work); }
            });
            port = new VsIdentityCheckpoint(key -> record, () -> 40L, persistence, clock::get);
            record.transitionTo(ShipLifecycleState.DISCOVERED,
                    LifecycleReason.APPEARED_IN_LOADED_SET, new TickStamp(1));
            record.fenceTransfer(ID, record.handle(), ShipEpoch.INITIAL, new TickStamp(2));
        }
        ShipCheckpointPort.Capture capture() { return port.capture(ID, record.handle(), Optional.empty()); }
        void nextJob() { CompletableFuture.runAsync(jobs.remove()).join(); }
        public ShipIdentitySnapshot load() { return stored; }
        public void save(ShipIdentitySnapshot snapshot) { stored = snapshot; }
    }
}
