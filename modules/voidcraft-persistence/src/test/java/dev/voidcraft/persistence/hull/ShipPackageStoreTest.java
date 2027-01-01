package dev.voidcraft.persistence.hull;

import static dev.voidcraft.persistence.hull.ShipPackageCodecTest.header;
import static dev.voidcraft.persistence.hull.ShipPackageCodecTest.parts;
import static dev.voidcraft.persistence.hull.ShipPackageCodecTest.revision;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.persistence.io.FileReplace;
import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class ShipPackageStoreTest {

    private final AtomicLong nanos = new AtomicLong();
    private final List<String> warnings = new ArrayList<>();

    private static ShipPackage ship(long id, long owner, long save) throws IOException {
        return new ShipPackage(header(id, owner, save, Optional.empty()), parts());
    }

    private void advance(long millis) {
        nanos.addAndGet(TimeUnit.MILLISECONDS.toNanos(millis));
    }

    @Test
    void aQueuedSaveCannotBeSupersededByARewind() throws IOException {
        var saved = new ArrayList<ShipPackage>();
        var store = new ShipPackageStore(batch -> {
            saved.addAll(batch);
            return Map.of();
        }, nanos::get, warnings::add);
        var live = revision(30, 4, 80, 5);
        store.submit(live);
        for (var stale : List.of(revision(31, 3, 81, 5), revision(31, 5, 12, 5), revision(31, 4, 80, 3))) {
            assertThrows(IllegalArgumentException.class, () -> store.submit(stale));
        }
        store.writeReady();
        assertEquals(List.of(live), saved);
    }

    @Test
    void oneDeniedFileStaysDirtyRetriesOnceASecondAndDoesNotBlockTheRest() throws IOException {
        var blocked = ship(88, 1, 1);
        var free = ship(89, 1, 1);
        var attempts = new ArrayList<Long>();
        var saved = new ArrayList<ShipPackage>();
        var store = new ShipPackageStore(batch -> {
            var failed = new HashMap<ShipHeader, IOException>();
            for (var ship : batch) {
                if (ship.header().id().equals(blocked.header().id())) {
                    attempts.add(TimeUnit.NANOSECONDS.toSeconds(nanos.get()));
                    if (nanos.get() < TimeUnit.SECONDS.toNanos(5)) {
                        failed.put(ship.header(), new AccessDeniedException("locked"));
                        continue;
                    }
                }
                saved.add(ship);
            }
            return failed;
        }, nanos::get, warnings::add);
        store.submit(blocked);
        store.submit(free);
        var latest = ship(88, 1, 2);
        for (int i = 0; i < 50; i++) {
            store.writeReady();
            assertTrue(store.dirty(blocked.header().id()));
            assertFalse(store.dirty(free.header().id()));
            if (i == 2) {
                store.submit(latest);
            }
            advance(100);
        }
        store.writeReady();
        assertFalse(store.dirty(blocked.header().id()));
        assertEquals(List.of(0L, 1L, 2L, 3L, 4L, 5L), attempts);
        assertEquals(List.of(free, latest), saved);
        assertEquals(1, warnings.size());
        assertTrue(warnings.get(0).contains(blocked.header().name()));
    }

    @Test
    void completionOfAnOlderWriteDoesNotAcknowledgeTheNextTick() throws IOException {
        var first = ship(12, 2, 1);
        var next = ship(12, 2, 2);
        var stale = ship(12, 1, 3);
        var writes = new ArrayList<ShipPackage>();
        var holder = new ShipPackageStore[1];
        var store = new ShipPackageStore(batch -> {
            writes.addAll(batch);
            if (writes.size() == 1) {
                holder[0].submit(next);
            }
            return Map.of();
        }, nanos::get, warnings::add);
        holder[0] = store;
        store.submit(first);
        store.writeReady();
        assertTrue(store.dirty(next.header().id()));
        assertThrows(IllegalArgumentException.class, () -> store.submit(stale));
        assertThrows(IllegalArgumentException.class, () -> store.submit(first));
        store.writeReady();
        assertEquals(List.of(first, next), writes);
        assertFalse(store.dirty(next.header().id()));
        assertTrue(warnings.isEmpty());
    }

    @Test
    void tenSecondsWithNoProgressIsMeasuredFromShutdownOrTheLastFinishedFile() throws IOException {
        var blocked = ship(12, 1, 1);
        var free = ship(13, 1, 1);
        var store = new ShipPackageStore(batch -> {
            var failures = new HashMap<ShipHeader, IOException>();
            for (var entry : batch) {
                if (entry == blocked || nanos.get() < TimeUnit.SECONDS.toNanos(9)) {
                    failures.put(entry.header(), new AccessDeniedException("locked"));
                }
            }
            return failures;
        }, nanos::get, warnings::add);
        store.submit(blocked);
        store.submit(free);
        store.beginStop();
        assertThrows(IllegalStateException.class, () -> store.submit(free));
        for (int i = 0; i < 19; i++) {
            store.writeReady();
            assertFalse(store.finished());
            advance(1000);
        }
        assertTrue(store.finished());
        assertTrue(store.finished());
        assertFalse(store.dirty(free.header().id()));
        assertTrue(store.dirty(blocked.header().id()));
        assertEquals(3, warnings.size());
        assertTrue(warnings.get(2).contains("1 ship"));
    }

    @Test
    void fourHundredSlowButSuccessfulFilesAllFinishDuringShutdown() throws IOException {
        var saved = new HashSet<Long>();
        var store = new ShipPackageStore(batch -> {
            for (var ship : batch) {
                advance(35);
                assertTrue(saved.add(ship.header().id().low()));
            }
            return Map.of();
        }, nanos::get, warnings::add);
        var parts = parts();
        for (int i = 1; i <= 400; i++) {
            store.submit(new ShipPackage(header(i, 1, 1, Optional.empty()), parts));
        }
        store.beginStop();
        for (int i = 0; i < 400 && !store.finished(); i++) {
            store.writeReady();
        }
        assertTrue(store.finished());
        assertEquals(400, saved.size());
        assertEquals(TimeUnit.SECONDS.toNanos(14), nanos.get());
        assertTrue(warnings.isEmpty());
    }

    @Test
    void aPermanentlyBlockedRenameLeavesTheLastGoodShipAndRecoverableStagingFile(@TempDir Path world)
            throws IOException {
        var before = ship(21, 1, 1);
        var after = ship(21, 1, 2);
        var files = new FileShipPackages(world);
        files.save(List.of(before));
        var denied = new FileShipPackages(world, (source, target) -> {
            if (target.getFileName().toString().endsWith(".vship")) {
                throw new AccessDeniedException(target.toString());
            }
            FileReplace.atomically(source, target);
        });
        var store = new ShipPackageStore(denied::writeBatch, nanos::get, warnings::add);
        store.submit(after);
        store.beginStop();
        for (int i = 0; i < 10; i++) {
            store.writeReady();
            assertFalse(store.finished());
            advance(1000);
        }
        assertTrue(store.finished());
        assertTrue(store.dirty(after.header().id()));
        assertEquals(2, warnings.size());
        assertEquals(before, files.load(before.header().id()));
        var temp = world.resolve("voidcraft/engine/ships").resolve(before.header().id() + ".vship.tmp");
        try (var in = Files.newInputStream(temp)) {
            assertEquals(after, ShipPackageCodec.read(in));
        }
        files.save(List.of(after));
        assertEquals(after, files.load(before.header().id()));
        assertFalse(Files.exists(temp));
    }

    @Test
    void aStalledWriterCannotHideTheStopDeadlineFromItsCaller() throws Exception {
        var started = new CountDownLatch(1);
        var parked = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        var ship = ship(81, 1, 10);
        var store = new ShipPackageStore(batch -> {
            started.countDown();
            try {
                parked.await(3, TimeUnit.SECONDS);
            } catch (InterruptedException stopped) {
                interrupted.countDown();
                Thread.currentThread().interrupt();
            }
            return Map.of(ship.header(), new AccessDeniedException("pinned staging file"));
        }, nanos::get, warnings::add);
        store.startWriter();
        try {
            store.submit(ship);
            assertTrue(started.await(2, TimeUnit.SECONDS));
            store.beginStop();
            advance(10_000);
            store.close();
            assertEquals(0, interrupted.getCount(), "the blocked file operation must observe shutdown");
            assertTrue(store.dirty(ship.header().id()));
            assertTrue(warnings.stream().anyMatch(message -> message.contains("1 ship")));
        } finally {
            parked.countDown();
            store.close();
        }
    }

    @Test
    void closingTheActualWriterFlushesBeforeReturning(@TempDir Path world) throws IOException {
        var files = new FileShipPackages(world);
        var saved = ship(97, 1, 1);
        try (var store = ShipPackageStore.start(files, warnings::add)) {
            store.submit(saved);
        }
        assertEquals(saved, files.load(saved.header().id()));
        assertTrue(warnings.isEmpty());
    }
}
