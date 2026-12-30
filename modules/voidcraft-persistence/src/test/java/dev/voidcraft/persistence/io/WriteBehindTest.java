package dev.voidcraft.persistence.io;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.ship.ShipKey;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * chasestage, 2026-12-30: a per-tick store's file is forced on a thread of its own, never the server's. The owner's
 * playtest had the server thread wait 854 ms in {@code FileShieldStore}'s force.
 */
class WriteBehindTest {

    private static final ShipKey A = new ShipKey(1L);
    private static final ShipKey B = new ShipKey(2L);

    /** What reached the files, in order, and on which thread. */
    private static final class Files implements WriteBehind.Target<String> {
        final List<String> written = Collections.synchronizedList(new ArrayList<>());
        final List<String> threads = Collections.synchronizedList(new ArrayList<>());
        final AtomicInteger failuresLeft = new AtomicInteger();
        volatile CountDownLatch gate;
        volatile CountDownLatch entered = new CountDownLatch(1);

        @Override
        public void save(ShipKey ship, String state) {
            pass();
            written.add(ship.value() + "=" + state);
        }

        @Override
        public void delete(ShipKey ship) {
            pass();
            written.add(ship.value() + " deleted");
        }

        private void pass() {
            threads.add(Thread.currentThread().getName());
            entered.countDown();
            CountDownLatch wait = gate;
            if (wait != null) {
                try {
                    wait.await(10, TimeUnit.SECONDS);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            }
            if (failuresLeft.getAndDecrement() > 0) {
                throw new UncheckedIOException(new IOException("the disk refused it"));
            }
        }
    }

    private final List<String> told = Collections.synchronizedList(new ArrayList<>());

    @Test
    void aSaveReturnsAtOnceAndIsWrittenOnTheWritersOwnThread() {
        Files files = new Files();
        try (WriteBehind<String> behind = new WriteBehind<>("test-writer", files, told::add)) {
            files.gate = new CountDownLatch(1);
            behind.save(A, "one");
            // The caller is not held while the file is written.
            assertEquals(Optional.of(Optional.of("one")), behind.pending(A));
            files.gate.countDown();
            assertTrue(behind.flush(5_000));
            assertEquals(List.of("1=one"), files.written);
            assertNotEquals(Thread.currentThread().getName(), files.threads.get(0));
            assertEquals("test-writer", files.threads.get(0));
            assertEquals(Optional.empty(), behind.pending(A), "nothing is pending once it is on disk");
        }
    }

    @Test
    void theLastWriteWinsAndADeleteIsAWriteToo() throws InterruptedException {
        Files files = new Files();
        try (WriteBehind<String> behind = new WriteBehind<>("test-writer", files, told::add)) {
            files.gate = new CountDownLatch(1);
            behind.save(A, "one");
            assertTrue(files.entered.await(5, TimeUnit.SECONDS));
            // While "one" is being written: two more of A, and B saved and deleted.
            behind.save(A, "two");
            behind.save(A, "three");
            behind.save(B, "b");
            behind.delete(B);
            assertEquals(Optional.of(Optional.of("three")), behind.pending(A));
            assertEquals(Optional.of(Optional.empty()), behind.pending(B), "a delete pending reads as no file");
            assertEquals(Map.of(A, Optional.of("three"), B, Optional.empty()), behind.pendingAll());
            files.gate.countDown();
            files.gate = null;
            assertTrue(behind.flush(5_000));
        }
        assertEquals(List.of("1=one", "1=three"), files.written.stream().filter(w -> w.startsWith("1")).toList());
        assertEquals(List.of("2 deleted"), files.written.stream().filter(w -> w.startsWith("2")).toList());
        assertFalse(files.written.contains("1=two"), "a save not yet written is replaced, not queued behind");
        assertFalse(files.written.contains("2=b"));
    }

    @Test
    void aFailedWriteIsToldAndTriedAgainUntilItIsWritten() throws InterruptedException {
        Files files = new Files();
        files.failuresLeft.set(2);
        try (WriteBehind<String> behind = new WriteBehind<>("test-writer", files, told::add, 20)) {
            behind.save(A, "one");
            long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (files.written.isEmpty() && System.nanoTime() < until) {
                Thread.sleep(5);
            }
            assertEquals(List.of("1=one"), files.written, "written once the disk takes it");
            assertEquals(3, files.threads.size(), "tried three times");
            assertEquals(0, behind.failing());
        }
        assertTrue(told.size() >= 2, told::toString);
        assertTrue(told.get(0).contains("ship#1") && told.get(0).contains("the disk refused it")
                && told.get(0).contains("tried again"), told::toString);
        assertTrue(told.get(told.size() - 1).contains("written"), told::toString);
    }

    @Test
    void aWriteStillFailingAtAFlushIsLeftPendingAndSaid() {
        Files files = new Files();
        files.failuresLeft.set(1_000);
        WriteBehind<String> behind = new WriteBehind<>("test-writer", files, told::add, 60_000);
        behind.save(A, "one");
        assertFalse(behind.flush(5_000), "the flush says it could not write everything");
        assertEquals(1, behind.failing());
        assertEquals(Optional.of(Optional.of("one")), behind.pending(A), "and keeps it for the next try");
        files.failuresLeft.set(0);
        assertTrue(behind.flush(5_000), "a flush tries a failed write again at once, without its backoff");
        assertEquals(List.of("1=one"), files.written);
        behind.close();
        behind.save(B, "late");
        assertEquals(List.of("1=one", "2=late"), files.written, "after close a save is written where it is made");
    }

    @Test
    void closeWritesWhatIsPending() {
        Files files = new Files();
        WriteBehind<String> behind = new WriteBehind<>("test-writer", files, told::add);
        files.gate = new CountDownLatch(1);
        behind.save(A, "one");
        behind.save(B, "two");
        files.gate.countDown();
        behind.close();
        assertEquals(2, files.written.size(), files.written::toString);
    }
}
