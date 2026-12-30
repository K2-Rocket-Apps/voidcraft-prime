package dev.voidcraft.bootstrap;

import dev.voidcraft.adapter.fabric.persist.WorldSaves;
import dev.voidcraft.persistence.io.WriteBehindStore;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;

/**
 * The stores a running world writes on threads of their own (chasestage, 2026-12-30): flushed after every world save,
 * and closed, writing what waits, when the server stops. Only the server thread adds, flushes and closes.
 */
final class WriteBehindStores {

    /** The longest one world save waits for one store. */
    static final long FLUSH_MILLIS = 10_000;

    private final Logger logger;
    private final List<WriteBehindStore> open = new ArrayList<>();

    WriteBehindStores(Logger logger) {
        this.logger = Objects.requireNonNull(logger, "logger");
    }

    /** @param store a store the running world writes through */
    void add(WriteBehindStore store) {
        open.add(Objects.requireNonNull(store, "store"));
        WorldSaves.listen(this::flushAll);
    }

    /** After a world save: every store's waiting writes on disk, or the log says which were not. */
    void flushAll() {
        for (WriteBehindStore store : open) {
            if (!store.flush(FLUSH_MILLIS)) {
                logger.error("Voidcraft {}: {} ships' writes were still not on disk after the world save; they are"
                        + " kept and tried again", store.getClass().getSimpleName(), store.failing());
            }
        }
    }

    /** The server stops: every store writes what waits and stops its thread. */
    void closeAll() {
        WorldSaves.listen(null);
        for (WriteBehindStore store : open) {
            try {
                store.close();
            } catch (RuntimeException failed) {
                logger.error("Voidcraft store did not close during shutdown", failed);
            }
        }
        open.clear();
    }
}
