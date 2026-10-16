package dev.voidcraft.persistence.shield;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.shield.ShieldBankSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import java.nio.file.Files;
import java.nio.file.Path;
import java.io.UncheckedIOException;
import java.io.IOException;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.api.io.TempDir;

@EnabledOnOs(OS.WINDOWS)
class FileShieldStoreWindowsTest {

    @Test
    void lockedDestinationPreservesBytesThenRecoversWhenHandleCloses(@TempDir Path directory) throws Exception {
        ShieldBankSnapshot original = ShieldBankSnapshot.charged(new ShipKey(2), 20);
        ShieldBankSnapshot replacement = ShieldBankSnapshot.charged(original.ship(), 80);
        FileShieldStore store = new FileShieldStore(directory, new ShieldCodec());
        store.save(original);
        Path target = directory.resolve("ship-2.dat");
        byte[] before = Files.readAllBytes(target);
        try (WindowsHandle lock = WindowsHandle.open(target, "Read")) {
            assertTrue(lock.process.isAlive());
            assertThrows(UncheckedIOException.class, () -> store.save(replacement));
            assertArrayEquals(before, Files.readAllBytes(target));
        }
        assertDoesNotThrow(() -> store.save(replacement));
        assertEquals(replacement,
                new FileShieldStore(directory, new ShieldCodec()).load(original.ship()).orElseThrow());
    }

    @Test
    void readOnlyDestinationIsRetainedUntilPermissionsRecover(@TempDir Path directory) throws Exception {
        ShieldBankSnapshot original = ShieldBankSnapshot.charged(new ShipKey(2), 20);
        FileShieldStore store = new FileShieldStore(directory, new ShieldCodec());
        store.save(original);
        Path target = directory.resolve("ship-2.dat");
        byte[] before = Files.readAllBytes(target);
        Files.setAttribute(target, "dos:readonly", true);
        try {
            assertThrows(UncheckedIOException.class, () -> store.save(ShieldBankSnapshot.charged(original.ship(), 80)));
            assertArrayEquals(before, Files.readAllBytes(target));
        } finally {
            Files.setAttribute(target, "dos:readonly", false);
        }
        store.save(ShieldBankSnapshot.charged(original.ship(), 80));
        assertEquals(80, store.load(original.ship()).orElseThrow()
                .region(dev.voidcraft.model.shield.ShieldRegion.FORWARD).charge());
    }

    @Test
    void stagingWriterIsClosedBeforeReplacement(@TempDir Path directory) {
        ShieldBankSnapshot bank = ShieldBankSnapshot.charged(new ShipKey(2), 20);
        FileShieldStore store = new FileShieldStore(directory, new ShieldCodec(), (source, target) -> {
            try (WindowsHandle exclusive = WindowsHandle.open(source, "None")) {
                assertTrue(exclusive.process.isAlive());
            }
            Files.move(source, target, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        });
        assertDoesNotThrow(() -> store.save(bank));
        assertEquals(bank, store.load(bank.ship()).orElseThrow());
    }

    @Test
    void staleLockedLegacyTempDoesNotPreventSaving(@TempDir Path directory) throws Exception {
        Path stale = Files.writeString(directory.resolve("ship-2.dat.tmp"), "stale incomplete write");
        ShieldBankSnapshot bank = ShieldBankSnapshot.charged(new ShipKey(2), 20);
        FileShieldStore store = new FileShieldStore(directory, new ShieldCodec());
        try (WindowsHandle lock = WindowsHandle.open(stale, "Read")) {
            assertTrue(lock.process.isAlive());
            assertDoesNotThrow(() -> store.save(bank));
            assertEquals(bank, store.load(bank.ship()).orElseThrow());
            assertEquals("stale incomplete write", Files.readString(stale));
        }
    }

    /** A real external Windows handle, using .NET sharing flags rather than non-standard JDK APIs. */
    private static final class WindowsHandle implements AutoCloseable {
        private final Process process;

        private WindowsHandle(Process process) {
            this.process = process;
        }

        static WindowsHandle open(Path file, String sharing) throws IOException {
            String script = "$ErrorActionPreference='Stop'; "
                    + "$shieldHandle=[System.IO.File]::Open($env:VOIDCRAFT_TEST_LOCK_PATH, "
                    + "[System.IO.FileMode]::Open,[System.IO.FileAccess]::Read, "
                    + "[System.IO.FileShare]::" + sharing + "); "
                    + "try { [Console]::WriteLine('LOCKED'); $null=[Console]::ReadLine() } "
                    + "finally { $shieldHandle.Dispose() }";
            ProcessBuilder builder = new ProcessBuilder("powershell.exe", "-NoProfile", "-NonInteractive",
                    "-Command", script).redirectErrorStream(true);
            builder.environment().put("VOIDCRAFT_TEST_LOCK_PATH", file.toString());
            Process process = builder.start();
            String reply = process.inputReader().readLine();
            if (!"LOCKED".equals(reply)) {
                process.destroyForcibly();
                throw new IOException("could not acquire Windows test handle: " + reply);
            }
            return new WindowsHandle(process);
        }

        @Override
        public void close() throws IOException {
            try {
                process.outputWriter().write("\n");
                process.outputWriter().flush();
                if (!process.waitFor(10, TimeUnit.SECONDS)) {
                    throw new IOException("Windows test handle did not close");
                }
                assertEquals(0, process.exitValue());
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw new IOException("interrupted closing Windows test handle", interrupted);
            } finally {
                if (process.isAlive()) {
                    process.destroyForcibly();
                }
            }
        }
    }
}
