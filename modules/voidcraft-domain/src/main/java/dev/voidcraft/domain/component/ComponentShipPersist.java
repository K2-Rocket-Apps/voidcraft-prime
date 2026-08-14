package dev.voidcraft.domain.component;

import dev.voidcraft.model.component.ComponentRecord;
import dev.voidcraft.model.ship.ShipKey;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** One immutable, possibly chunk-captured per-ship persistence obligation. */
public final class ComponentShipPersist {

    private final ShipKey ship;
    private final long generation;
    private final boolean deleted;
    private final List<ComponentRecordChunk> recordChunks;

    public ComponentShipPersist(
            ShipKey ship,
            long generation,
            boolean deleted,
            List<ComponentRecordChunk> recordChunks) {
        this.ship = Objects.requireNonNull(ship, "ship");
        if (generation < 0L) {
            throw new IllegalArgumentException("generation must be non-negative, got " + generation);
        }
        this.generation = generation;
        this.deleted = deleted;
        Objects.requireNonNull(recordChunks, "recordChunks");
        this.recordChunks = List.copyOf(recordChunks);
        if (deleted && !this.recordChunks.stream()
                .map(ComponentRecordChunk::records)
                .allMatch(List::isEmpty)) {
            throw new IllegalArgumentException("a deleted ship cannot also persist records");
        }
    }

    public ShipKey ship() {
        return ship;
    }

    public long generation() {
        return generation;
    }

    public boolean deleted() {
        return deleted;
    }

    /** Flattens captured chunks on the persistence worker, never during bounded P10 capture. */
    public List<ComponentRecord> records() {
        int size = recordChunks.stream()
                .map(ComponentRecordChunk::records)
                .mapToInt(List::size)
                .sum();
        List<ComponentRecord> records = new ArrayList<>(size);
        recordChunks.stream().map(ComponentRecordChunk::records).forEach(records::addAll);
        return List.copyOf(records);
    }
}
