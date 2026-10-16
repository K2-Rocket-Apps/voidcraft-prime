package dev.voidcraft.persistence.shield;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.shield.ShieldColour;
import dev.voidcraft.model.ship.ShipKey;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class FileShieldStoreAtomicTest {

    @Test
    void repeatedReplacementOfMultipleShipsSurvivesNewStoreAndSystem(@TempDir Path directory) throws Exception {
        var system = ShieldSaveFailureTest.system();
        var store = new FileShieldStore(directory, new ShieldCodec());
        var persister = new ShieldPersister(store);
        ShipKey first = new ShipKey(2);
        ShipKey second = new ShipKey(3);
        system.install(ShieldBankSnapshot.charged(first, 20));
        system.install(ShieldBankSnapshot.charged(second, 30));
        persister.saveDirty(system);
        for (int revision = 0; revision < 12; revision++) {
            system.setColour(first, revision, revision % 2 == 0 ? ShieldColour.AMBER : ShieldColour.DEFAULT)
                    .orElseThrow();
            system.setColour(second, revision, revision % 2 == 0 ? ShieldColour.AMBER : ShieldColour.DEFAULT)
                    .orElseThrow();
            persister.saveDirty(system);
        }
        var restarted = ShieldSaveFailureTest.system();
        var reopened = new ShieldPersister(new FileShieldStore(directory, new ShieldCodec()));
        assertEquals(2, reopened.loadAll(restarted));
        assertEquals(system.snapshot(first), restarted.snapshot(first));
        assertEquals(system.snapshot(second), restarted.snapshot(second));
        assertTrue(restarted.snapshotDirty().isEmpty());
        assertEquals(2, filesIn(directory));
    }

    @ParameterizedTest
    @ValueSource(strings = {"denied", "unsupported", "disk error"})
    void failedReplacementPreservesDestinationBytesAndCleansOnlyOwnedTemp(String reason, @TempDir Path directory)
            throws Exception {
        ShieldBankSnapshot original = ShieldBankSnapshot.charged(new ShipKey(2), 20);
        FileShieldStore good = new FileShieldStore(directory, new ShieldCodec());
        good.save(original);
        Path target = directory.resolve("ship-2.dat");
        byte[] before = Files.readAllBytes(target);
        Path foreignTemp = Files.writeString(directory.resolve("ship-2.dat.tmp"), "foreign staging");
        FileShieldStore failing = new FileShieldStore(directory, new ShieldCodec(), (source, destination) -> {
            // The staged file must already hold a complete, independently decodable snapshot.
            assertEquals(90, new ShieldCodec().decode(Files.readAllBytes(source))
                    .region(dev.voidcraft.model.shield.ShieldRegion.FORWARD).charge());
            throw switch (reason) {
                case "denied" -> new AccessDeniedException(source.toString(), destination.toString(), "locked");
                case "unsupported" -> new AtomicMoveNotSupportedException(
                        source.toString(), destination.toString(), "unsupported");
                default -> new IOException("disk error");
            };
        });
        assertThrows(UncheckedIOException.class,
                () -> failing.save(ShieldBankSnapshot.charged(original.ship(), 90)));
        assertArrayEquals(before, Files.readAllBytes(target));
        assertEquals(original, new FileShieldStore(directory, new ShieldCodec()).load(original.ship()).orElseThrow());
        assertEquals("foreign staging", Files.readString(foreignTemp));
        assertEquals(2, filesIn(directory), "only committed data and the unowned legacy temp remain");
        good.save(ShieldBankSnapshot.charged(original.ship(), 90));
        assertEquals(90, good.load(original.ship()).orElseThrow()
                .region(dev.voidcraft.model.shield.ShieldRegion.FORWARD).charge());
    }

    @Test
    void concurrentStoreInstancesNeverShareStagingOrExposePartialFiles(@TempDir Path directory) throws Exception {
        var executor = Executors.newFixedThreadPool(8);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<?>> workers = new ArrayList<>();
        List<Path> staging = java.util.Collections.synchronizedList(new ArrayList<>());
        try {
            for (int worker = 0; worker < 8; worker++) {
                int index = worker;
                workers.add(executor.submit(() -> {
                    assertTrue(start.await(10, TimeUnit.SECONDS));
                    FileShieldStore store = new FileShieldStore(directory, new ShieldCodec(), (source, target) -> {
                        staging.add(source);
                        Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                    });
                    ShipKey ship = new ShipKey(2 + index % 2);
                    for (int save = 0; save < 20; save++) {
                        store.save(ShieldBankSnapshot.charged(ship, 10 + index));
                        assertEquals(ship, store.load(ship).orElseThrow().ship());
                        assertEquals(6, store.load(ship).orElseThrow().regions().size());
                    }
                    return null;
                }));
            }
            start.countDown();
            for (Future<?> worker : workers) {
                worker.get(30, TimeUnit.SECONDS);
            }
        } finally {
            executor.shutdownNow();
            assertTrue(executor.awaitTermination(10, TimeUnit.SECONDS));
        }
        assertEquals(160, new HashSet<>(staging).size());
        assertEquals(2, new FileShieldStore(directory, new ShieldCodec()).loadAll().size());
        assertEquals(2, filesIn(directory));
    }

    private static long filesIn(Path directory) throws IOException {
        try (var files = Files.list(directory)) {
            return files.count();
        }
    }
}
