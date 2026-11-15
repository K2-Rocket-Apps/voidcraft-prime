package dev.voidcraft.persistence.match;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.match.MatchResults;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class MatchRecordStoreTest {
    @org.junit.jupiter.api.Test
    void aStalledWriterCannotMakeFlushWaitWithoutABudget() throws Exception {
        try (MatchRecordStore store = new MatchRecordStore(temporary.resolve("stalled"), 2)) {
            store.flush();
            var field = MatchRecordStore.class.getDeclaredField("writer");
            field.setAccessible(true);
            var writer = (java.util.concurrent.ThreadPoolExecutor) field.get(store);
            var entered = new java.util.concurrent.CountDownLatch(1);
            var release = new java.util.concurrent.CountDownLatch(1);
            writer.execute(() -> {
                entered.countDown();
                try {
                    release.await();
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                }
            });
            assertTrue(entered.await(5, java.util.concurrent.TimeUnit.SECONDS));
            try {
                assertThrows(IllegalStateException.class,
                        () -> store.flush(20, java.util.concurrent.TimeUnit.MILLISECONDS));
                assertTrue(store.failure().isPresent());
            } finally {
                release.countDown();
            }
            store.flush();
        }
    }

    @TempDir
    Path temporary;

    @Test
    @DisplayName("same match ID is atomically updated with final timings and survives restart")
    void updatesExistingMatchAndReloadsHistory() throws IOException {
        Path directory = temporary.resolve("matches");
        UUID id = UUID.randomUUID();
        MatchResults first = MatchRecordCodecTest.sample(id, 20L);
        MatchResults finished = MatchRecordCodecTest.withHealth(MatchRecordCodecTest.sample(id, 99L));

        try (MatchRecordStore store = new MatchRecordStore(directory, 10)) {
            assertTrue(store.enqueue(first));
            store.flush();
            assertTrue(store.enqueue(finished));
            store.flush();
            assertEquals(Optional.empty(), store.failure());
        }

        Path record = directory.resolve(id + ".json");
        assertEquals(finished, new MatchRecordCodec().decode(Files.readAllBytes(record)));
        try (MatchRecordStore restarted = new MatchRecordStore(directory, 10)) {
            restarted.flush();
            List<String> history = restarted.history(10);
            assertEquals(1, history.size());
            assertTrue(history.get(0).contains(id.toString()));
        }
    }

    @Test
    @DisplayName("retention removes only valid UUID records and leaves corrupt and unrelated files intact")
    void retainsBoundedValidRecordsAndPreservesUnknownFiles() throws IOException {
        Path directory = temporary.resolve("matches");
        Files.createDirectories(directory);
        Path corrupt = directory.resolve(UUID.randomUUID() + ".json");
        byte[] corruptBytes = "{not json".getBytes(StandardCharsets.UTF_8);
        Files.write(corrupt, corruptBytes);
        Path unrelated = directory.resolve("notes.json");
        Files.writeString(unrelated, "keep me");
        UUID one = UUID.randomUUID();
        UUID two = UUID.randomUUID();
        UUID three = UUID.randomUUID();

        try (MatchRecordStore store = new MatchRecordStore(directory, 2)) {
            store.flush();
            assertTrue(store.enqueue(MatchRecordCodecTest.sample(one, 1)));
            assertTrue(store.enqueue(MatchRecordCodecTest.sample(two, 2)));
            assertTrue(store.enqueue(MatchRecordCodecTest.sample(three, 3)));
            store.flush();
            assertTrue(store.failure().isPresent());
            assertEquals(2, store.history(20).size());
        }

        assertFalse(Files.exists(directory.resolve(one + ".json")));
        assertTrue(Files.exists(directory.resolve(two + ".json")));
        assertTrue(Files.exists(directory.resolve(three + ".json")));
        assertTrue(Files.exists(unrelated));
        assertTrue(java.util.Arrays.equals(corruptBytes, Files.readAllBytes(corrupt)));
    }

    @Test
    @DisplayName("a corrupt file for an existing match ID is never overwritten")
    void refusesToOverwriteCorruptExistingId() throws IOException {
        Path directory = temporary.resolve("matches");
        Files.createDirectories(directory);
        UUID id = UUID.randomUUID();
        Path record = directory.resolve(id + ".json");
        byte[] original = "future or damaged data".getBytes(StandardCharsets.UTF_8);
        Files.write(record, original);

        try (MatchRecordStore store = new MatchRecordStore(directory, 10)) {
            store.flush();
            assertTrue(store.enqueue(MatchRecordCodecTest.sample(id, 1)));
            store.flush();
            assertTrue(store.failure().isPresent());
        }

        assertTrue(java.util.Arrays.equals(original, Files.readAllBytes(record)));
    }

    @Test
    void reducingRetentionInspectsAllRecordsAndKeepsTheActualNewest() throws IOException {
        Path directory = temporary.resolve("reduced-history");
        Files.createDirectories(directory);
        UUID newest = new UUID(0, 80);
        for (int i = 1; i <= 80; i++) {
            UUID id = new UUID(0, i);
            Path file = directory.resolve(id + ".json");
            Files.write(file, new MatchRecordCodec().encode(MatchRecordCodecTest.sample(id, i)));
            Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.fromMillis(50_000 + i));
        }
        Path corrupt = directory.resolve(UUID.randomUUID() + ".json");
        Files.writeString(corrupt, "broken data");
        Path unrelated = directory.resolve("notes.json");
        Files.writeString(unrelated, "operator notes");
        try (MatchRecordStore store = new MatchRecordStore(directory, 1)) {
            store.flush();
            assertEquals(1, store.history(10).size());
            assertTrue(store.history(10).get(0).contains(newest.toString()));
            try (var files = Files.list(directory)) {
                assertEquals(3, files.count(), "only newest valid, corrupt and unrelated records remain");
            }
        }
        try (MatchRecordStore restarted = new MatchRecordStore(directory, 1)) {
            restarted.flush();
            assertTrue(restarted.history(10).get(0).contains(newest.toString()));
            assertTrue(Files.exists(corrupt));
            assertTrue(Files.exists(unrelated));
        }
    }

    @Test
    @DisplayName("retention configuration is constrained")
    void validatesRetention() {
        assertThrows(IllegalArgumentException.class, () -> new MatchRecordStore(temporary.resolve("zero"), 0));
        assertThrows(IllegalArgumentException.class, () -> new MatchRecordStore(temporary.resolve("too-many"), 1_001));
    }
}
