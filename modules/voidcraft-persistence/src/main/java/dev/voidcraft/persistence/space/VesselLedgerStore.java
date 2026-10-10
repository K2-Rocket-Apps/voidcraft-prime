package dev.voidcraft.persistence.space;

import dev.voidcraft.model.content.VesselLedgerSnapshot;
import java.util.Optional;

/** Where {@code space-vessels.dat}'s contents live between runs (ADR-0111 D6). */
public interface VesselLedgerStore {

    /**
     * @return the stored ledger, or empty for a world that never built a vessel
     * @throws CorruptSpaceDataException when a file exists and cannot be read as one
     * @throws UnsupportedSpaceSchemaException when it was written by a newer build
     */
    Optional<VesselLedgerSnapshot> load();

    /** @param snapshot what to store, replacing any previous ledger atomically */
    void save(VesselLedgerSnapshot snapshot);
}
