package dev.voidcraft.persistence.crew;

import dev.voidcraft.domain.crew.CrewSystem;
import dev.voidcraft.model.crew.CrewShipSnapshot;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * Restart-safe crew rosters and task boards (ADR-0112 D10).
 *
 * <p>Loaded once at start, before any ship is active, so every stored task and actor identity is reserved before
 * a new one can be minted. Each ship's state is installed only when that ship is active again, and saved from P10
 * when it changed. A file that cannot be read is reported and left in place.
 */
public final class CrewPersister {

    private final CrewStore store;
    private final Map<ShipKey, CrewShipSnapshot> pending = new LinkedHashMap<>();

    /** @param store where crew state is kept */
    public CrewPersister(CrewStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    /**
     * Reads every stored ship.
     *
     * @param onUnreadable told about each file left unread
     * @return how many ships were read
     */
    public int loadAll(BiConsumer<String, RuntimeException> onUnreadable) {
        Objects.requireNonNull(onUnreadable, "onUnreadable");
        int loaded = 0;
        for (CrewStore.StoredShip stored : store.loadAll()) {
            if (stored.failure().isPresent()) {
                onUnreadable.accept(stored.file(), stored.failure().orElseThrow());
            } else {
                CrewShipSnapshot snapshot = stored.snapshot().orElseThrow();
                pending.put(snapshot.ship(), snapshot);
                loaded++;
            }
        }
        return loaded;
    }

    /**
     * Reserves every loaded identity before any ship can mint one.
     *
     * @param crew the crew framework
     */
    public void reservePending(CrewSystem crew) {
        Objects.requireNonNull(crew, "crew");
        for (CrewShipSnapshot snapshot : pending.values()) {
            crew.reserveIdentities(snapshot);
        }
    }

    /**
     * Installs the stored state of every ship that is active now.
     *
     * @param crew the crew framework
     * @param active the active ships
     * @param tick the tick
     * @return how many ships were installed
     */
    public int installPending(CrewSystem crew, Iterable<ShipHandle> active, TickStamp tick) {
        Objects.requireNonNull(crew, "crew");
        Objects.requireNonNull(active, "active");
        Objects.requireNonNull(tick, "tick");
        if (pending.isEmpty()) {
            return 0;
        }
        int installed = 0;
        for (ShipHandle handle : active) {
            CrewShipSnapshot snapshot = pending.remove(handle.ship());
            if (snapshot != null) {
                crew.install(snapshot, tick);
                installed++;
            }
        }
        return installed;
    }

    /** @return how many ships are loaded and waiting to become active */
    public int pendingShips() {
        return pending.size();
    }

    /**
     * Saves every ship whose crew state changed and deletes retired ships' files.
     *
     * @param crew the crew framework
     * @param tick the tick
     * @return how many files were written or deleted
     */
    public int saveDirty(CrewSystem crew, TickStamp tick) {
        Objects.requireNonNull(crew, "crew");
        Objects.requireNonNull(tick, "tick");
        List<CrewShipSnapshot> snapshots = crew.snapshotDirty(tick);
        for (CrewShipSnapshot snapshot : snapshots) {
            store.save(snapshot);
        }
        crew.acknowledge(snapshots);
        Set<ShipKey> retired = new LinkedHashSet<>(crew.retiredShips());
        for (ShipKey ship : retired) {
            pending.remove(ship);
            store.delete(ship);
        }
        crew.acknowledgeRetired(retired);
        return snapshots.size() + retired.size();
    }
}
