package dev.voidcraft.bootstrap;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.UncheckedIOException;
import java.nio.file.AccessDeniedException;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.slf4j.helpers.NOPLogger;

class PersistenceGuardTest {

    private static UncheckedIOException windowsDenial() {
        // What FileReactorStore threw into the owner's tick on 2026-12-12.
        return new UncheckedIOException("failed to write ship-1.dat",
                new AccessDeniedException("ship-1.dat.tmp -> ship-1.dat"));
    }

    @Test
    void aStoreFailureNeverReachesTheTickAndIsRetriedAfterABackOff() {
        PersistenceGuard guard = new PersistenceGuard(NOPLogger.NOP_LOGGER);
        AtomicInteger attempts = new AtomicInteger();
        AtomicInteger failing = new AtomicInteger(2);
        Runnable save = () -> {
            attempts.incrementAndGet();
            if (failing.getAndDecrement() > 0) {
                throw windowsDenial();
            }
        };

        guard.tick();
        assertFalse(assertDoesNotThrow(() -> guard.run("reactor state", save)));
        assertEquals(1, guard.failures("reactor state"));
        // Held back for 20 ticks: no attempt, no log line, no stall.
        for (int tick = 1; tick < 20; tick++) {
            guard.tick();
            assertFalse(guard.run("reactor state", save));
        }
        assertEquals(1, attempts.get());
        guard.tick();
        assertFalse(guard.run("reactor state", save));
        assertEquals(2, attempts.get());
        assertEquals(2, guard.failures("reactor state"));
        // The second back-off is 40 ticks.
        for (int tick = 1; tick < 40; tick++) {
            guard.tick();
            guard.run("reactor state", save);
        }
        assertEquals(2, attempts.get());
        guard.tick();
        assertTrue(guard.run("reactor state", save));
        assertEquals(3, attempts.get());
        assertEquals(0, guard.failures("reactor state"));
    }

    @Test
    void oneFailingStoreDoesNotHoldAnotherBack() {
        PersistenceGuard guard = new PersistenceGuard(NOPLogger.NOP_LOGGER);
        AtomicInteger saved = new AtomicInteger();
        guard.tick();
        guard.run("power network state", () -> {
            throw windowsDenial();
        });
        guard.tick();
        assertTrue(guard.run("hazard state", saved::incrementAndGet));
        assertEquals(1, saved.get());
    }

    @Test
    void programmingErrorsStillPropagate() {
        PersistenceGuard guard = new PersistenceGuard(NOPLogger.NOP_LOGGER);
        guard.tick();
        assertThrows(IllegalStateException.class, () -> guard.run("crew state", () -> {
            throw new IllegalStateException("bug");
        }));
    }

    @Test
    void aShutdownFlushLogsEveryFailureAndReturns() {
        PersistenceGuard guard = new PersistenceGuard(NOPLogger.NOP_LOGGER);
        assertDoesNotThrow(() -> guard.flush("power network state", () -> {
            throw windowsDenial();
        }));
        assertDoesNotThrow(() -> guard.flush("power allocation state", () -> {
            throw new IllegalStateException("disk gone");
        }));
    }
}
