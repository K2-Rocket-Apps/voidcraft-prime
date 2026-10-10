package dev.voidcraft.persistence.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.space.SectorLayout;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ADR-0109 D8: writes are debounced, atomic, off the server thread, from an immutable snapshot. */
class DebouncedWriterTest {

    private static final SectorLayout LAYOUT = SectorLayout.standard();

    private static SpaceObjectsSnapshot snapshot(long seed) {
        return SpaceObjectsSnapshot.of(LAYOUT, seed, 1);
    }

    private static void await(java.util.function.BooleanSupplier condition, String what) throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > deadline) {
                throw new AssertionError("timed out waiting for " + what);
            }
            Thread.sleep(5);
        }
    }

    /** A sink that records what it was given and on which thread. */
    private static final class Recorder {

        final List<Long> seeds = Collections.synchronizedList(new ArrayList<>());
        final List<Thread> threads = Collections.synchronizedList(new ArrayList<>());

        void accept(SpaceObjectsSnapshot snapshot) {
            seeds.add(snapshot.spaceSeed());
            threads.add(Thread.currentThread());
        }
    }

    @Test
    @DisplayName("fifty submits inside the quiet window are one write, and it is the last snapshot")
    void burstCoalesces() throws Exception {
        Recorder recorder = new Recorder();
        try (DebouncedWriter writer = new DebouncedWriter(recorder::accept, 300, 10_000, failure -> { })) {
            for (long i = 0; i < 50; i++) {
                writer.submit(snapshot(i));
            }
            assertTrue(recorder.seeds.isEmpty(), "nothing is written inside the quiet window");
            await(() -> !recorder.seeds.isEmpty(), "the write");
            Thread.sleep(350);
            assertEquals(List.of(49L), recorder.seeds);
        }
    }

    @Test
    @DisplayName("the write happens on the writer's own thread, and submit never waits for a slow sink")
    void offTheCallersThread() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        Recorder recorder = new Recorder();
        try (DebouncedWriter writer = new DebouncedWriter(snapshot -> {
            started.countDown();
            try {
                release.await(10, TimeUnit.SECONDS);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
            recorder.accept(snapshot);
        }, 10, 100, failure -> { })) {
            writer.submit(snapshot(1));
            assertTrue(started.await(10, TimeUnit.SECONDS), "the sink was never called");
            long before = System.nanoTime();
            writer.submit(snapshot(2));
            writer.submit(snapshot(3));
            assertTrue(System.nanoTime() - before < TimeUnit.MILLISECONDS.toNanos(500),
                    "submit waited for the sink");
            release.countDown();
            await(() -> recorder.seeds.contains(3L), "the last snapshot");
            for (Thread thread : recorder.threads) {
                assertNotEquals(Thread.currentThread(), thread);
            }
        }
    }

    @Test
    @DisplayName("a sink that fails is told about, and the snapshot is retried rather than dropped")
    void failureIsRetried() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        AtomicInteger failures = new AtomicInteger();
        Recorder recorder = new Recorder();
        try (DebouncedWriter writer = new DebouncedWriter(snapshot -> {
            if (calls.incrementAndGet() <= 2) {
                throw new IllegalStateException("disk full");
            }
            recorder.accept(snapshot);
        }, 20, 100, failure -> failures.incrementAndGet())) {
            writer.submit(snapshot(7));
            await(() -> !recorder.seeds.isEmpty(), "the retry that works");
            assertEquals(List.of(7L), recorder.seeds);
            assertEquals(2, failures.get());
            assertEquals(3, calls.get());
        }
    }

    @Test
    @DisplayName("a submit that arrives while a failed one waits to be retried replaces it")
    void newerReplacesAFailedOne() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        Recorder recorder = new Recorder();
        try (DebouncedWriter writer = new DebouncedWriter(snapshot -> {
            if (calls.incrementAndGet() == 1) {
                throw new IllegalStateException("disk full");
            }
            recorder.accept(snapshot);
        }, 150, 5_000, failure -> { })) {
            writer.submit(snapshot(1));
            await(() -> calls.get() >= 1, "the failing write");
            writer.submit(snapshot(2));
            await(() -> !recorder.seeds.isEmpty(), "the next write");
            Thread.sleep(250);
            assertEquals(List.of(2L), recorder.seeds, "the old snapshot must not be written after the new one");
        }
    }

    @Test
    @DisplayName("a newer snapshot that arrives WHILE a write is failing is not overwritten by the failed one: the "
            + "file only ever moves forward (review M7)")
    void newerArrivingDuringTheFailingWriteWins() throws Exception {
        CountDownLatch inTheSink = new CountDownLatch(1);
        CountDownLatch letItFail = new CountDownLatch(1);
        AtomicInteger calls = new AtomicInteger();
        Recorder recorder = new Recorder();
        try (DebouncedWriter writer = new DebouncedWriter(snapshot -> {
            if (calls.incrementAndGet() == 1) {
                inTheSink.countDown();
                try {
                    letItFail.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
                throw new IllegalStateException("disk full");
            }
            recorder.accept(snapshot);
        }, 20, 100, failure -> { })) {
            writer.submit(snapshot(1));
            assertTrue(inTheSink.await(10, TimeUnit.SECONDS), "the failing write never started");
            writer.submit(snapshot(2));
            letItFail.countDown();
            await(() -> !recorder.seeds.isEmpty(), "the newer snapshot's write");
            Thread.sleep(300);
            assertEquals(List.of(2L), recorder.seeds, "the failed older snapshot must never be written after it");
        }
    }

    @Test
    @DisplayName("an observer that never goes quiet is still written, because of the maximum delay")
    void maximumDelay() throws Exception {
        Recorder recorder = new Recorder();
        try (DebouncedWriter writer = new DebouncedWriter(recorder::accept, 300, 700, failure -> { })) {
            long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(2_500);
            long seed = 0;
            while (System.nanoTime() < end) {
                writer.submit(snapshot(seed++));
                Thread.sleep(40);
            }
            assertTrue(recorder.seeds.size() >= 2, "only " + recorder.seeds.size() + " writes in 2.5 s");
            assertTrue(recorder.seeds.size() <= 5, recorder.seeds.size() + " writes: it is not debouncing");
        }
    }

    @Test
    @DisplayName("flush writes the pending snapshot now, on the caller's thread, and a second flush writes nothing")
    void flushIsSynchronous() {
        Recorder recorder = new Recorder();
        DebouncedWriter writer = new DebouncedWriter(recorder::accept, 60_000, 60_000, failure -> { });
        writer.submit(snapshot(5));
        writer.flush();
        assertEquals(List.of(5L), recorder.seeds);
        assertEquals(List.of(Thread.currentThread()), recorder.threads);
        writer.flush();
        assertEquals(List.of(5L), recorder.seeds);
        writer.close();
        assertEquals(List.of(5L), recorder.seeds);
    }

    @Test
    @DisplayName("close flushes what is pending, and a submit after close is refused")
    void closeFlushes() {
        Recorder recorder = new Recorder();
        DebouncedWriter writer = new DebouncedWriter(recorder::accept, 60_000, 60_000, failure -> { });
        writer.submit(snapshot(9));
        writer.close();
        assertEquals(List.of(9L), recorder.seeds);
        org.junit.jupiter.api.Assertions.assertThrows(IllegalStateException.class, () -> writer.submit(snapshot(10)));
    }

    @Test
    @DisplayName("a flush that arrives while the writer thread is mid-write waits, so an old snapshot never lands "
            + "after a new one")
    void flushDoesNotInvertTheOrder() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch started = new CountDownLatch(1);
        Recorder recorder = new Recorder();
        DebouncedWriter writer = new DebouncedWriter(snapshot -> {
            if (snapshot.spaceSeed() == 1L) {
                started.countDown();
                try {
                    release.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            recorder.accept(snapshot);
        }, 10, 50, failure -> { });
        writer.submit(snapshot(1));
        assertTrue(started.await(10, TimeUnit.SECONDS));
        writer.submit(snapshot(2));
        Thread flusher = new Thread(writer::flush);
        flusher.start();
        Thread.sleep(150);
        assertTrue(recorder.seeds.isEmpty(), "the flush wrote while the first write was still in flight");
        release.countDown();
        flusher.join(10_000);
        writer.close();
        assertEquals(List.of(1L, 2L), recorder.seeds);
    }
}
