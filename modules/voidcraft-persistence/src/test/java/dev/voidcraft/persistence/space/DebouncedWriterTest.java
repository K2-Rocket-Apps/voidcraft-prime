package dev.voidcraft.persistence.space;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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

    private static DebouncedWriter.Listener silent() {
        return new DebouncedWriter.Listener() {
            @Override
            public void failed(RuntimeException failure, long failuresInARow) {
            }

            @Override
            public void recovered(long failuresInARow) {
            }
        };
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
        try (DebouncedWriter writer = new DebouncedWriter(recorder::accept, 300, 10_000, 60_000, silent())) {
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
        }, 10, 100, 60_000, silent())) {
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
    @DisplayName("a sink that fails is told about once and then recovered from, and the snapshot is retried "
            + "rather than dropped")
    void failureIsRetried() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        List<Long> failed = Collections.synchronizedList(new ArrayList<>());
        List<Long> recovered = Collections.synchronizedList(new ArrayList<>());
        Recorder recorder = new Recorder();
        DebouncedWriter.Listener listener = new DebouncedWriter.Listener() {
            @Override
            public void failed(RuntimeException failure, long failuresInARow) {
                failed.add(failuresInARow);
            }

            @Override
            public void recovered(long failuresInARow) {
                recovered.add(failuresInARow);
            }
        };
        try (DebouncedWriter writer = new DebouncedWriter(snapshot -> {
            if (calls.incrementAndGet() <= 2) {
                throw new IllegalStateException("disk full");
            }
            recorder.accept(snapshot);
        }, 20, 100, 60_000, listener)) {
            writer.submit(snapshot(7));
            await(() -> !recorder.seeds.isEmpty(), "the retry that works");
            assertEquals(List.of(7L), recorder.seeds);
            assertEquals(3, calls.get());
            assertEquals(List.of(1L), failed, "the second failure is inside the summary interval");
            await(() -> !recovered.isEmpty(), "the recovery");
            assertEquals(List.of(2L), recovered);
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
        }, 150, 5_000, 60_000, silent())) {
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
        }, 20, 100, 60_000, silent())) {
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
    @DisplayName("a disk that stays full is reported once, then once per summary interval with the count, and its "
            + "recovery once (review M6)")
    void aPersistentFailureIsThrottled() throws Exception {
        AtomicInteger sinkCalls = new AtomicInteger();
        java.util.concurrent.atomic.AtomicBoolean healthy = new java.util.concurrent.atomic.AtomicBoolean();
        List<Long> told = Collections.synchronizedList(new ArrayList<>());
        List<Long> recovered = Collections.synchronizedList(new ArrayList<>());
        DebouncedWriter.Listener listener = new DebouncedWriter.Listener() {
            @Override
            public void failed(RuntimeException failure, long failuresInARow) {
                told.add(failuresInARow);
            }

            @Override
            public void recovered(long failuresInARow) {
                recovered.add(failuresInARow);
            }
        };
        try (DebouncedWriter writer = new DebouncedWriter(snapshot -> {
            sinkCalls.incrementAndGet();
            if (!healthy.get()) {
                throw new IllegalStateException("disk full");
            }
        }, 5, 20, 400, listener)) {
            writer.submit(snapshot(1));
            Thread.sleep(1_100);
            int failed = sinkCalls.get();
            assertTrue(failed > 30, "it kept retrying: " + failed);
            assertTrue(told.size() >= 2 && told.size() <= 4, "told " + told.size() + " times for " + failed
                    + " failures");
            assertEquals(1L, told.get(0), "the first failure is told at once");
            assertTrue(told.get(1) > 10, "a later one carries the count so far: " + told);
            assertEquals(List.of(), recovered);
            healthy.set(true);
            await(() -> !recovered.isEmpty(), "the recovery");
            Thread.sleep(100);
            assertEquals(1, recovered.size());
            assertTrue(recovered.get(0) >= failed, "the recovery carries how many failed: " + recovered);
        }
    }

    @Test
    @DisplayName("a writer thread that is interrupted makes one last attempt, then ends; it does not spin, and the "
            + "next submit starts a new one (review M6)")
    void anInterruptedThreadEndsCleanly() throws Exception {
        Recorder recorder = new Recorder();
        DebouncedWriter writer = new DebouncedWriter(recorder::accept, 60_000, 60_000, 60_000, silent());
        writer.submit(snapshot(1));
        Thread worker = writerThread();
        worker.interrupt();
        worker.join(5_000);
        assertFalse(worker.isAlive(), "the interrupted thread is still running");
        assertEquals(List.of(1L), recorder.seeds, "its last attempt wrote what was pending");
        writer.submit(snapshot(2));
        Thread second = writerThread();
        assertTrue(second != worker && second.isAlive());
        writer.close();
        assertEquals(List.of(1L, 2L), recorder.seeds);
    }

    private static Thread writerThread() throws InterruptedException {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            for (Thread thread : Thread.getAllStackTraces().keySet()) {
                if (thread.getName().equals("voidcraft-space-objects-writer") && thread.isAlive()
                        && !thread.isInterrupted()) {
                    return thread;
                }
            }
            Thread.sleep(5);
        }
        throw new AssertionError("no writer thread");
    }

    @Test
    @DisplayName("an observer that never goes quiet is still written, because of the maximum delay")
    void maximumDelay() throws Exception {
        Recorder recorder = new Recorder();
        try (DebouncedWriter writer = new DebouncedWriter(recorder::accept, 300, 700, 60_000, silent())) {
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
        DebouncedWriter writer = new DebouncedWriter(recorder::accept, 60_000, 60_000, 60_000, silent());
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
        DebouncedWriter writer = new DebouncedWriter(recorder::accept, 60_000, 60_000, 60_000, silent());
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
        }, 10, 50, 60_000, silent());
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
