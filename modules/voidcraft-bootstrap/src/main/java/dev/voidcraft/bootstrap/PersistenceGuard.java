package dev.voidcraft.bootstrap;

import java.io.UncheckedIOException;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import org.slf4j.Logger;

/**
 * Keeps a store's I/O failure out of the server tick.
 *
 * <p>Every per-ship persister acknowledges what it wrote only after the write succeeded, so a save
 * that throws leaves its state dirty: nothing is lost by catching the failure, and the next attempt
 * writes it. What must not happen is what did on 2026-12-12, when Windows refused one replace and
 * the {@link UncheckedIOException} ended the integrated server's tick loop. This guard runs one
 * persister's save, and when it fails with an {@code UncheckedIOException} logs it and holds that
 * persister back for 20, 40, 80, 160, 320, then at most 600 calls before it is tried again, so a
 * disk that stays full or read-only costs neither a stalled tick nor a log line every tick. A
 * successful save clears the back-off. Programming and schema errors (any other exception) still
 * propagate.
 */
final class PersistenceGuard {

    private static final int FIRST_DELAY = 20;
    private static final int MAX_DELAY = 600;

    private final Logger logger;
    private final Map<String, Backoff> backoffs = new HashMap<>();
    private long calls;

    private record Backoff(long due, int delay, int failures) {
    }

    PersistenceGuard(Logger logger) {
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /** Counts one tick; call once per tick before the guarded saves. */
    void tick() {
        calls++;
    }

    /**
     * Runs {@code save} unless {@code name} is backing off after a failure.
     *
     * @return whether it ran and succeeded
     */
    boolean run(String name, Runnable save) {
        Backoff backoff = backoffs.get(name);
        if (backoff != null && calls < backoff.due()) {
            return false;
        }
        try {
            save.run();
        } catch (UncheckedIOException failure) {
            int delay = backoff == null ? FIRST_DELAY : Math.min(MAX_DELAY, backoff.delay() * 2);
            int failures = backoff == null ? 1 : backoff.failures() + 1;
            backoffs.put(name, new Backoff(calls + delay, delay, failures));
            logger.error("Voidcraft {} could not be saved (failure {} in a row); its pending state is kept and "
                    + "tried again in {} ticks", name, failures, delay, failure);
            return false;
        }
        if (backoff != null) {
            backoffs.remove(name);
            logger.info("Voidcraft {} saved again after {} failed attempt(s)", name, backoff.failures());
        }
        return true;
    }

    /** Runs {@code save} once, ignoring back-off, and logs a failure: for the server stopping. */
    void flush(String name, Runnable save) {
        try {
            save.run();
        } catch (RuntimeException failure) {
            logger.error("Voidcraft {} did not flush during shutdown; its pending state was not saved", name,
                    failure);
        }
    }

    /** @return how many consecutive failures {@code name} has, zero when its last save succeeded */
    int failures(String name) {
        Backoff backoff = backoffs.get(name);
        return backoff == null ? 0 : backoff.failures();
    }
}
