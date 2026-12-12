package dev.voidcraft.persistence.io;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.CopyOption;
import java.nio.file.FileSystemException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The owner's 2026-11-29 rule: the Windows behaviour is exercised by injecting the exceptions
 * Windows throws, the Linux behaviour by the same refusals thrown once.
 */
class FileReplaceTest {

    @TempDir
    Path directory;

    private static final CopyOption[] ATOMIC = {StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING};

    @Test
    void onWindowsAReplaceRefusedWhileAScannerHoldsTheFileIsRetriedUntilItGoesThrough() throws IOException {
        Path source = directory.resolve("ship-1.dat.tmp");
        Path target = directory.resolve("ship-1.dat");
        Files.write(source, new byte[] {2});
        Files.write(target, new byte[] {1});
        AtomicInteger attempts = new AtomicInteger();
        List<Long> slept = new ArrayList<>();
        FileReplace replace = new FileReplace(true, (from, to, options) -> {
            if (attempts.incrementAndGet() <= 3) {
                // The exact refusal from the owner's crash log.
                throw new AccessDeniedException(from + " -> " + to);
            }
            return Files.move(from, to, options);
        }, slept::add);

        replace.moveWith(source, target, ATOMIC);

        assertEquals(4, attempts.get());
        assertEquals(List.of(1L, 2L, 4L), slept);
        assertArrayEquals(new byte[] {2}, Files.readAllBytes(target));
        assertFalse(Files.exists(source));
    }

    @Test
    void onWindowsASharingViolationIsRetriedToo() throws IOException {
        AtomicInteger attempts = new AtomicInteger();
        FileReplace replace = new FileReplace(true, (from, to, options) -> {
            if (attempts.incrementAndGet() == 1) {
                throw new FileSystemException(from.toString(), to.toString(),
                        "The process cannot access the file because it is being used by another process");
            }
            return to;
        }, millis -> { });

        replace.moveWith(directory.resolve("a"), directory.resolve("b"), ATOMIC);

        assertEquals(2, attempts.get());
    }

    @Test
    void onWindowsAHoldThatDoesNotEndIsThrownAfterABoundedWait() {
        AtomicInteger attempts = new AtomicInteger();
        List<Long> slept = new ArrayList<>();
        AccessDeniedException last = new AccessDeniedException("held");
        FileReplace replace = new FileReplace(true, (from, to, options) -> {
            attempts.incrementAndGet();
            throw last;
        }, slept::add);

        AccessDeniedException thrown = assertThrows(AccessDeniedException.class,
                () -> replace.moveWith(directory.resolve("a"), directory.resolve("b"), ATOMIC));

        assertSame(last, thrown);
        assertEquals(6, attempts.get());
        assertEquals(FileReplace.MAX_WAIT_MILLIS, slept.stream().mapToLong(Long::longValue).sum());
    }

    @Test
    void onLinuxARefusedRenameIsThrownAtOnceWithoutWaiting() {
        AtomicInteger attempts = new AtomicInteger();
        List<Long> slept = new ArrayList<>();
        FileReplace replace = new FileReplace(false, (from, to, options) -> {
            attempts.incrementAndGet();
            throw new AccessDeniedException(from.toString());
        }, slept::add);

        assertThrows(AccessDeniedException.class,
                () -> replace.moveWith(directory.resolve("a"), directory.resolve("b"), ATOMIC));

        assertEquals(1, attempts.get());
        assertTrue(slept.isEmpty());
    }

    @Test
    void factsAboutTheFilesAreNeverRetried() {
        for (FileSystemException fact : List.of(new NoSuchFileException("a"),
                new AtomicMoveNotSupportedException("a", "b", "no"))) {
            AtomicInteger attempts = new AtomicInteger();
            FileReplace replace = new FileReplace(true, (from, to, options) -> {
                attempts.incrementAndGet();
                throw fact;
            }, millis -> { });

            assertThrows(fact.getClass(),
                    () -> replace.moveWith(directory.resolve("a"), directory.resolve("b"), ATOMIC));
            assertEquals(1, attempts.get(), fact.getClass().getSimpleName());
        }
    }

    @Test
    void anInterruptStopsTheWaitAndKeepsTheInterruptFlag() {
        FileReplace replace = new FileReplace(true, (from, to, options) -> {
            throw new AccessDeniedException("held");
        }, millis -> {
            throw new InterruptedException();
        });

        try {
            AccessDeniedException thrown = assertThrows(AccessDeniedException.class,
                    () -> replace.moveWith(directory.resolve("a"), directory.resolve("b"), ATOMIC));
            assertEquals(1, thrown.getSuppressed().length);
            assertTrue(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void thePlatformReplaceReplacesARealFile() throws IOException {
        Path source = directory.resolve("x.tmp");
        Path target = directory.resolve("x.dat");
        Files.write(source, new byte[] {9});
        Files.write(target, new byte[] {8});

        FileReplace.atomically(source, target);

        assertArrayEquals(new byte[] {9}, Files.readAllBytes(target));
        assertFalse(Files.exists(source));
    }
}
