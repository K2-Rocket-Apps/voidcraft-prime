package dev.voidcraft.persistence.planet;

import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import java.io.IOException;
import java.util.Optional;

/** Blocking writer-only byte storage. A successful write promises forced data, atomic replace and directory sync. */
public interface PlanetJournalStore {
    Optional<Bytes> read() throws IOException;
    void write(Bytes bytes) throws IOException;
}
