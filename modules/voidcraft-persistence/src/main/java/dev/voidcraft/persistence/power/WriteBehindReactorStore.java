package dev.voidcraft.persistence.power;

import dev.voidcraft.domain.power.ReactorPersistState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.persistence.io.WriteBehind;
import dev.voidcraft.persistence.io.WriteBehindStore;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;

/**
 * Each ship's reactor file, written on a thread of its own ({@link WriteBehind}, chasestage 2026-12-30): the server
 * thread waited 65 to 98 ms in its forces three times while the owner's chase built its ships. A save or delete
 * returns at once and is written soon after, the last of a ship winning; reads see it at once. {@link #flush} at
 * every world save, {@link #close} when the server stops.
 */
public final class WriteBehindReactorStore implements ReactorStore, WriteBehindStore {

    private final ReactorStore files;
    private final WriteBehind<ReactorPersistState> behind;

    /**
     * @param files the store underneath, which writes and forces each file
     * @param told where a failed write and its recovery are told
     */
    public WriteBehindReactorStore(ReactorStore files, Consumer<String> told) {
        this.files = Objects.requireNonNull(files, "files");
        this.behind = new WriteBehind<>("voidcraft-reactor-writer", new WriteBehind.Target<>() {
            @Override
            public void save(ShipKey ship, ReactorPersistState state) {
                files.save(state);
            }

            @Override
            public void delete(ShipKey ship) {
                files.delete(ship);
            }
        }, told);
    }

    @Override
    public Optional<ReactorPersistState> load(ShipKey ship) {
        return behind.read(ship, () -> files.load(ship));
    }

    @Override
    public void save(ReactorPersistState state) {
        Objects.requireNonNull(state, "state");
        behind.save(state.ship(), state);
    }

    @Override
    public void delete(ShipKey ship) {
        behind.delete(ship);
    }

    @Override
    public List<ReactorPersistState> loadAll() {
        return behind.readAll(files.loadAll(), ReactorPersistState::ship);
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
