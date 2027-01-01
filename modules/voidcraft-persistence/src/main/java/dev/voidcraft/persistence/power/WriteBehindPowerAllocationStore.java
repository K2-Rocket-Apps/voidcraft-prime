package dev.voidcraft.persistence.power;

import dev.voidcraft.domain.power.PowerAllocationPersistState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.persistence.io.WriteBehind;
import dev.voidcraft.persistence.io.WriteBehindStore;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Each ship's power allocation file, written on a thread of its own ({@link WriteBehind}, chasestage 2026-12-30):
 * saved from P10 whenever her stored energy changes, with a force each time. A save or delete
 * returns at once and is written soon after, the last of a ship winning; reads see it at once. {@link #flush} at
 * every world save, {@link #close} when the server stops.
 */
public final class WriteBehindPowerAllocationStore implements PowerAllocationStore, WriteBehindStore {

    private final PowerAllocationStore files;
    private final WriteBehind<PowerAllocationPersistState> behind;

    /**
     * @param files the store underneath, which writes and forces each file
     * @param told where a failed write and its recovery are told
     */
    public WriteBehindPowerAllocationStore(PowerAllocationStore files, Consumer<String> told) {
        this.files = Objects.requireNonNull(files, "files");
        this.behind = new WriteBehind<>("voidcraft-allocation-writer", new WriteBehind.Target<>() {
            @Override
            public void save(ShipKey ship, PowerAllocationPersistState state) {
                files.save(state);
            }

            @Override
            public void delete(ShipKey ship) {
                files.delete(ship);
            }
        }, told);
    }

    @Override
    public Optional<PowerAllocationPersistState> load(ShipKey ship) {
        return behind.read(ship, () -> files.load(ship));
    }

    @Override
    public void save(PowerAllocationPersistState state) {
        Objects.requireNonNull(state, "state");
        behind.save(state.ship(), state);
    }

    @Override
    public void delete(ShipKey ship) {
        behind.delete(ship);
    }

    @Override
    public List<PowerAllocationPersistState> loadAll() {
        return behind.readAll(files.loadAll(), PowerAllocationPersistState::ship);
    }

    @Override
    public boolean flush(long timeoutMillis) {
        return behind.flush(timeoutMillis);
    }

    @Override
    public int failing() {
        return behind.failing();
    }

    @Override
    public void close() {
        behind.close();
    }
}
