package dev.voidcraft.persistence.atmosphere;

import dev.voidcraft.domain.atmosphere.CompartmentAtmosphereSystem;
import dev.voidcraft.domain.atmosphere.CompartmentTopologySystem;
import dev.voidcraft.model.atmosphere.AtmosphereShipSnapshot;
import dev.voidcraft.model.ship.ShipKey;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;

/**
 * Writes only ships whose durable atmosphere changed, and re-stages what it reads onto the live
 * systems.
 *
 * <p>One file per ship holds both halves of ADR-0034 D6's durable state — the breach cells the
 * topology system owns and the compartment gas the atmosphere system owns — because they are
 * meaningless apart: breaches without gas describe a hull nobody is losing air through, and gas
 * without breaches describes rooms that are inexplicably emptying. So a save is dirty when
 * <em>either</em> system says so, and it writes both.
 *
 * <p>Loading is deliberately per-ship tolerant. One unreadable file must not stop the other ships
 * on the server from loading, and it must not be deleted: it is reported through the caller's
 * handler and left on disk. The ship it belongs to rebuilds its topology from authored blocks with
 * no breaches and its rooms at the nominal atmosphere — the safe direction, because a lost breach
 * reports a room as merged with the exterior rather than as sealed when it is not, and nominal air
 * is the state a habitable ship is supposed to be in.
 */
public final class AtmospherePersister {

    private final AtmosphereStore store;
    private final Map<ShipKey, AtmosphereShipSnapshot> pendingInstall = new LinkedHashMap<>();

    /**
     * @param store the durable store
     */
    public AtmospherePersister(AtmosphereStore store) {
        this.store = Objects.requireNonNull(store, "store");
    }

    /**
     * Reads every persisted ship, retaining what it finds until the ships are admitted.
     *
     * <p>A ship is normally not tracked yet when the server starts, so its state is held here and
     * applied by {@link #installPending} once the ship exists.
     *
     * @param onUnreadable called once per file this build could not read
     * @return how many ships were read successfully
     */
    public int loadAll(BiConsumer<String, RuntimeException> onUnreadable) {
        Objects.requireNonNull(onUnreadable, "onUnreadable");
        int loaded = 0;
        for (AtmosphereStore.StoredShip stored : store.loadAll()) {
            if (stored.failure().isPresent()) {
                onUnreadable.accept(stored.file(), stored.failure().orElseThrow());
                continue;
            }
            AtmosphereShipSnapshot snapshot = stored.snapshot().orElseThrow();
            pendingInstall.put(snapshot.ship(), snapshot);
            loaded++;
        }
        return loaded;
    }

    /**
     * Stage retained breaches and gas onto every ship both systems now track.
     *
     * <p>A ship is installed only when <em>both</em> systems know about it. Half-installing would
     * leave gas staged against a topology that is about to seed its rooms at nominal, which reads
     * as a ship that quietly refilled itself during the load.
     *
     * @param topology the live topology, which owns breaches
     * @param atmosphere the live gas simulation, which owns compartment gas
     * @return how many ships were staged
     */
    public int installPending(
            CompartmentTopologySystem topology, CompartmentAtmosphereSystem atmosphere) {
        Objects.requireNonNull(topology, "topology");
        Objects.requireNonNull(atmosphere, "atmosphere");
        if (pendingInstall.isEmpty()) {
            return 0;
        }
        Set<ShipKey> tracked = topology.trackedShips();
        int installed = 0;
        for (ShipKey ship : List.copyOf(pendingInstall.keySet())) {
            if (!tracked.contains(ship) || !atmosphere.tracks(ship)) {
                continue;
            }
            AtmosphereShipSnapshot snapshot = pendingInstall.remove(ship);
            topology.installBreaches(ship, snapshot.breaches());
            atmosphere.install(ship, snapshot.gas());
            installed++;
        }
        return installed;
    }

    /** Ships whose persisted state has been read but whose ship is not tracked yet. */
    public int pendingShips() {
        return pendingInstall.size();
    }

    /**
     * Persists ships whose breaches or gas changed and acknowledges them.
     *
     * @param topology the live topology
     * @param atmosphere the live gas simulation
     * @return how many ships were written or deleted
     */
    public int saveDirty(
            CompartmentTopologySystem topology, CompartmentAtmosphereSystem atmosphere) {
        Objects.requireNonNull(topology, "topology");
        Objects.requireNonNull(atmosphere, "atmosphere");
        Set<ShipKey> dirty = new LinkedHashSet<>(topology.dirtyShips());
        dirty.addAll(atmosphere.dirtyShips());
        int written = 0;
        for (ShipKey ship : dirty) {
            // Both halves or neither. Each system answers with an empty list for a ship it does not
            // track, and the file holds both sections, so writing a ship only one of them knows
            // about would silently replace the other's real state with nothing — a ship's whole
            // atmosphere erased because a wiring change admitted it to one system and not the
            // other. The systems are lifecycle listeners on the same directory, so disagreeing is a
            // bug rather than a state; leaving the file untouched is the same safe direction
            // ADR-0033 D4 already takes for a file it cannot read.
            if (!topology.trackedShips().contains(ship) || !atmosphere.tracks(ship)) {
                continue;
            }
            // And its state has to be an account of the ship rather than of this process's memory.
            // A ship that is suspended, or that has returned but not yet rebound its gas onto a
            // published topology, reports no breaches and no gas — both true of memory, neither
            // true of the ship. An independent reviewer found the two halves of that: writing a
            // suspended ship destroyed its hull breach, and writing it again the moment it came
            // back produced an empty snapshot, which the store treats as "nothing durable" and
            // deletes. So a write needs a resident ship whose gas has reconciled at least once
            // since it was admitted, reloaded, or installed. Until then the file keeps its last
            // good state, which is bounded staleness rather than loss.
            if (!topology.resident(ship) || !atmosphere.reconciled(ship)) {
                continue;
            }
            store.save(new AtmosphereShipSnapshot(
                    ship, topology.breachCells(ship), atmosphere.gasRecords(ship)));
            topology.markClean(ship);
            atmosphere.markClean(ship);
            written++;
        }
        // A retired ship is no longer dirty — it is no longer tracked at all — so the delete its
        // last state implied would never happen without this. Same shape ShieldPersister uses.
        Set<ShipKey> retired = new LinkedHashSet<>(topology.retiredShips());
        retired.addAll(atmosphere.retired());
        for (ShipKey ship : retired) {
            forget(ship);
            written++;
        }
        if (!retired.isEmpty()) {
            topology.acknowledgeRetired(retired);
            atmosphere.acknowledgeRetired(retired);
        }
        return written;
    }

    /**
     * Forget a retired ship's durable atmosphere.
     *
     * @param ship the ship
     */
    public void forget(ShipKey ship) {
        pendingInstall.remove(Objects.requireNonNull(ship, "ship"));
        store.delete(ship);
    }
}
