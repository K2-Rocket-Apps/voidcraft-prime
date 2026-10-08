package dev.voidcraft.persistence.crew;

import dev.voidcraft.domain.crew.CrewSystem;
import dev.voidcraft.model.crew.CrewIdentities;
import dev.voidcraft.model.crew.CrewShipSnapshot;
import dev.voidcraft.model.ship.ShipHandle;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * Restart-safe crew rosters and task boards (ADR-0112 D10).
 *
 * <p>Loaded once at start, before any ship is active, so every stored task and actor identity — and the identity
 * marks, which cover the ones no file lists any more — is reserved before a new one can be minted. Each ship's
 * state is installed only when that ship is active again, and saved from P10 when it changed; a clean shutdown
 * saves every ship, so a restart rebases by the time the server was down. A ship whose stored state has not been
 * installed yet is never saved over: whatever was posted for her first is merged in when she loads, and written
 * then. A file that cannot be read is reported and set aside.
 */
public final class CrewPersister {

    private final CrewStore store;
    private final Map<ShipKey, CrewShipSnapshot> pending = new LinkedHashMap<>();
    private Optional<CrewIdentities> marks = Optional.empty();
    private Optional<CrewIdentities> savedMarks = Optional.empty();

    /** @param store where crew state is kept */
    public CrewPersister(CrewStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    /**
     * Reads every stored ship and the identity marks.
     *
     * @param onUnreadable told about each file left unread
     * @return how many ships were read
     */
    public int loadAll(BiConsumer<String, RuntimeException> onUnreadable) {
        Objects.requireNonNull(onUnreadable, "onUnreadable");
        try {
            marks = store.loadIdentities();
            savedMarks = marks;
        } catch (UnreadableCrewFileException unreadable) {
            onUnreadable.accept(unreadable.file(), unreadable);
        } catch (CorruptCrewDataException | UnsupportedCrewSchemaException unreadable) {
            onUnreadable.accept("identities", unreadable);
        }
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
        marks.ifPresent(crew::reserve);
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
        return save(crew, crew.snapshotDirty(tick));
    }

    /**
     * Saves every ship, changed or not, and deletes retired ships' files: what a clean shutdown does.
     *
     * @param crew the crew framework
     * @param tick the tick
     * @return how many files were written or deleted
     */
    public int saveAll(CrewSystem crew, TickStamp tick) {
        Objects.requireNonNull(crew, "crew");
        Objects.requireNonNull(tick, "tick");
        return save(crew, crew.snapshotAll(tick));
    }

    private int save(CrewSystem crew, List<CrewShipSnapshot> snapshots) {
        int written = 0;
        CrewIdentities identities = crew.identities();
        if (!savedMarks.equals(Optional.of(identities))) {
            store.saveIdentities(identities);
            savedMarks = Optional.of(identities);
            written++;
        }
        List<CrewShipSnapshot> saved = new ArrayList<>();
        for (CrewShipSnapshot snapshot : snapshots) {
            if (pending.containsKey(snapshot.ship())) {
                continue;
            }
            store.save(snapshot);
            saved.add(snapshot);
        }
        crew.acknowledge(saved);
        Set<ShipKey> retired = new LinkedHashSet<>(crew.retiredShips());
        for (ShipKey ship : retired) {
            pending.remove(ship);
            store.delete(ship);
        }
        crew.acknowledgeRetired(retired);
        return written + saved.size() + retired.size();
    }
}
