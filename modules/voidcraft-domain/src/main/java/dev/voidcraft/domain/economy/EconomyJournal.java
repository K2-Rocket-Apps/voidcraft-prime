package dev.voidcraft.domain.economy;

import java.io.IOException;
import java.util.List;

/** Where the economy's records are kept. An append returns only once the record is durable. */
public interface EconomyJournal extends AutoCloseable {

    /**
     * @return every record, in the order written
     * @throws IOException when the journal cannot be read or is corrupt (it is then left exactly as found)
     */
    List<EconomyRecord> load() throws IOException;

    /**
     * @param record a record; durable on return
     * @throws IOException when it could not be made durable (nothing may be applied then)
     */
    void append(EconomyRecord record) throws IOException;

    @Override
    void close() throws IOException;
}
