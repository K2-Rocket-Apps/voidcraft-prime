package dev.voidcraft.persistence.planet;

import dev.voidcraft.model.planet.PlanetTransfer.Bytes;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;

/** One bounded journal file. The bootstrap supplies world/voidcraft/planets/journal.dat. */
public final class FilePlanetJournal implements PlanetJournalStore {
    private final DurablePlanetFile file;
    private Optional<Bytes> predecessor;

    public FilePlanetJournal(Path file) {
        this(file, new DurablePlanetFile.NioOperations());
    }

    FilePlanetJournal(Path file, DurablePlanetFile.NioOperations operations) {
        this.file = new DurablePlanetFile(file, operations);
    }

    @Override public synchronized Optional<Bytes> read() throws IOException {
        predecessor = file.read(PlanetJournalCodec.MAX_FILE_BYTES);
        return predecessor;
    }

    @Override public synchronized void write(Bytes bytes) throws IOException {
        if (predecessor == null) { throw new IOException("planet writer must read its predecessor before writing"); }
        if (bytes.size() > PlanetJournalCodec.MAX_FILE_BYTES) {
            throw new IOException("planet journal exceeds size limit");
        }
        file.compareAndWrite(predecessor, bytes, PlanetJournalCodec.MAX_FILE_BYTES);
        predecessor = Optional.of(bytes);
    }
}
