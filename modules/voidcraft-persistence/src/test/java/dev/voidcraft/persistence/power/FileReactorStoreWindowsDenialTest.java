package dev.voidcraft.persistence.power;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.domain.power.ReactorPersistState;
import dev.voidcraft.model.power.PowerNodeId;
import dev.voidcraft.model.power.ReactorMode;
import dev.voidcraft.model.power.ReactorState;
import dev.voidcraft.model.ship.ShipKey;
import java.io.UncheckedIOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The 2026-12-12 Windows crash: {@code Files.move(ship-1.dat.tmp, ship-1.dat, ATOMIC_MOVE,
 * REPLACE_EXISTING)} threw {@link AccessDeniedException} because something held the target open,
 * and the exception ended the integrated server's tick. Runs on every OS by injecting the exception
 * Windows throws.
 */
class FileReactorStoreWindowsDenialTest {

    private static final ShipKey SHIP = new ShipKey(1L);

    @Test
    void deniedReplaceKeepsTheLastGoodFileAndLeavesNoStagingFile(@TempDir Path directory) throws Exception {
        AtomicBoolean denied = new AtomicBoolean(false);
        FileReactorStore store = new FileReactorStore(directory, new ReactorFrameCodec(), (source, target) -> {
            if (denied.get()) {
                throw new AccessDeniedException(source + " -> " + target);
            }
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        });
        store.save(state(100));
        Path target = directory.resolve("ship-1.dat");
        byte[] before = Files.readAllBytes(target);

        denied.set(true);
        UncheckedIOException failure = assertThrows(UncheckedIOException.class, () -> store.save(state(900)));
        assertInstanceOf(AccessDeniedException.class, failure.getCause());
        assertArrayEquals(before, Files.readAllBytes(target), "the last good file is untouched");
        try (Stream<Path> files = Files.list(directory)) {
            assertEquals(1, files.count(), "the staging file was removed after the refused replace");
        }

        denied.set(false);
        store.save(state(900));
        assertEquals(state(900), store.load(SHIP).orElseThrow());
    }

    @Test
    void eachSaveStagesToAFreshFileNotAFixedTmp(@TempDir Path directory) throws Exception {
        Path legacy = Files.writeString(directory.resolve("ship-1.dat.tmp"), "held by a scanner");
        java.util.List<Path> sources = new java.util.ArrayList<>();
        FileReactorStore store = new FileReactorStore(directory, new ReactorFrameCodec(), (source, target) -> {
            sources.add(source);
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        });
        store.save(state(100));
        store.save(state(200));
        assertEquals(2, sources.stream().distinct().count());
        assertTrue(sources.stream().noneMatch(legacy::equals));
        assertEquals("held by a scanner", Files.readString(legacy), "a stale legacy temp is not reused");
        assertEquals(1, store.loadAll().size(), "staging files are never loaded as ships");
    }

    static ReactorPersistState state(int heat) {
        return new ReactorPersistState(
                SHIP,
                Map.of(new PowerNodeId(1L), new ReactorState(
                        ReactorMode.SCRAMMED, 0, ReactorState.TARGET_AUTO, heat, 340, 700, 6, 0)),
                Map.of(),
                Map.of());
    }
}
