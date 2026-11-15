package dev.voidcraft.persistence.planet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.planet.PlanetTransfer.Id;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayDeque;
import java.util.UUID;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

class PlanetCheckpointFenceTest {
    private static final ShipKey SHIP = new ShipKey(7);
    private static final Id ID = new Id(new UUID(1, 2), 1);

    @Test
    void checkpointWaitsForAnOlderWriteAndCannotBeOverwrittenByItsCompletion() throws Exception {
        var executor = Executors.newSingleThreadExecutor();
        var started = new CountDownLatch(1);
        var unblock = new CountDownLatch(1);
        var storedGeneration = new AtomicInteger();
        try {
            executor.execute(() -> {
                started.countDown();
                await(unblock);
                storedGeneration.set(1);
            });
            assertTrue(started.await(5, TimeUnit.SECONDS));
            var fence = new PlanetCheckpointFence(executor);
            var barrier = fence.hold(ID, SHIP);
            assertFalse(barrier.toCompletableFuture().isDone());
            assertFalse(fence.allows(SHIP));
            assertTrue(fence.allows(new ShipKey(8)));
            assertThrows(IllegalStateException.class, () -> fence.write(ID, SHIP, () -> storedGeneration.set(2)));
            assertThrows(IllegalStateException.class, () -> fence.release(ID, SHIP));
            unblock.countDown();
            barrier.toCompletableFuture().get(5, TimeUnit.SECONDS);
            fence.write(ID, SHIP, () -> storedGeneration.set(2)).toCompletableFuture().get(5, TimeUnit.SECONDS);
            assertEquals(2, storedGeneration.get());
            assertFalse(fence.allows(SHIP));
            fence.release(ID, SHIP);
            assertTrue(fence.allows(SHIP));
        } finally {
            unblock.countDown();
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    @Test
    void oneOwnerAndOneCheckpointWriteCannotBeReplacedByARetry() {
        var jobs = new ArrayDeque<Runnable>();
        var fence = new PlanetCheckpointFence(jobs::add);
        fence.hold(ID, SHIP);
        fence.hold(ID, SHIP);
        assertEquals(1, jobs.size());
        Id other = new Id(ID.journal(), 2);
        assertThrows(IllegalStateException.class, () -> fence.hold(other, SHIP));
        assertThrows(IllegalStateException.class, () -> fence.hold(ID, new ShipKey(8)));
        jobs.remove().run();
        var writes = new AtomicInteger();
        fence.write(ID, SHIP, writes::incrementAndGet);
        assertThrows(IllegalStateException.class, () -> fence.write(ID, SHIP, writes::incrementAndGet));
        assertThrows(IllegalStateException.class, () -> fence.release(ID, SHIP));
        jobs.remove().run();
        assertThrows(IllegalStateException.class, () -> fence.write(ID, SHIP, writes::incrementAndGet));
        assertThrows(IllegalStateException.class, () -> fence.release(other, SHIP));
        assertEquals(1, writes.get());
        fence.release(ID, SHIP);
        fence.hold(other, SHIP);
        assertThrows(IllegalStateException.class, () -> fence.release(ID, SHIP));
        assertFalse(fence.allows(SHIP));
    }

    @Test
    void callersCannotForgeOrCancelTheInternalWriterAcknowledgement() {
        var jobs = new ArrayDeque<Runnable>();
        var fence = new PlanetCheckpointFence(jobs::add);
        CompletionStage<Void> visible = fence.hold(ID, SHIP);
        visible.toCompletableFuture().complete(null);
        assertThrows(IllegalStateException.class, () -> fence.write(ID, SHIP, () -> { }));
        jobs.remove().run();
        var done = fence.write(ID, SHIP, () -> { });
        done.toCompletableFuture().cancel(true);
        assertThrows(IllegalStateException.class, () -> fence.release(ID, SHIP));
        jobs.remove().run();
        fence.release(ID, SHIP);
        assertTrue(fence.allows(SHIP));
    }

    @Test
    void failedWriteKeepsTheFenceUntilExplicitRecoveryRelease() {
        var fence = new PlanetCheckpointFence(Runnable::run);
        fence.hold(ID, SHIP);
        var write = fence.write(ID, SHIP, () -> { throw new IllegalStateException("disk full"); });
        assertTrue(write.toCompletableFuture().isCompletedExceptionally());
        assertFalse(fence.allows(SHIP));
        assertThrows(IllegalStateException.class, () -> fence.write(ID, SHIP, () -> { }));
        fence.release(ID, SHIP);
        assertTrue(fence.allows(SHIP));
    }

    @Test
    void rejectedBarrierCannotAuthorizeACheckpointOrSilentlyUnfence() {
        var fence = new PlanetCheckpointFence(job -> { throw new RejectedExecutionException("stopped"); });
        var barrier = fence.hold(ID, SHIP);
        assertTrue(barrier.toCompletableFuture().isCompletedExceptionally());
        assertFalse(fence.allows(SHIP));
        assertThrows(IllegalStateException.class, () -> fence.write(ID, SHIP, () -> { }));
    }

    @Test
    void onlyTheOwnerThreadMayChangeOrInspectCapturePermission() throws Exception {
        var fence = new PlanetCheckpointFence(Runnable::run);
        var executor = Executors.newSingleThreadExecutor();
        try {
            executor.submit(() -> {
                assertThrows(IllegalStateException.class, () -> fence.hold(ID, SHIP));
                assertThrows(IllegalStateException.class, () -> fence.allows(SHIP));
                assertThrows(IllegalStateException.class, () -> fence.release(ID, SHIP));
            }).get(5, TimeUnit.SECONDS);
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(5, TimeUnit.SECONDS));
        }
    }

    private static void await(CountDownLatch latch) {
        try { assertTrue(latch.await(5, TimeUnit.SECONDS)); }
        catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new AssertionError(interrupted);
        }
    }
}
