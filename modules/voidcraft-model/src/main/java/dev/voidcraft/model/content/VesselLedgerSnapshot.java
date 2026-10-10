package dev.voidcraft.model.content;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Everything the vessel ledger holds, in the order it was first written.
 *
 * @param records at most {@value #MAX_RECORDS}, one per {@code (key, revision)}
 */
public record VesselLedgerSnapshot(List<VesselLedgerRecord> records) {

    /** The most records a ledger holds. Each revision of each vessel ever begun is one. */
    public static final int MAX_RECORDS = 1_024;

    public VesselLedgerSnapshot {
        Objects.requireNonNull(records, "records");
        records = List.copyOf(records);
        if (records.size() > MAX_RECORDS) {
            throw new IllegalArgumentException("a ledger holds at most " + MAX_RECORDS + " records, got "
                    + records.size());
        }
        Set<String> seen = new HashSet<>();
        for (VesselLedgerRecord record : records) {
            if (!seen.add(record.key() + "#" + record.revision())) {
                throw new IllegalArgumentException("two records for " + record.key() + " revision "
                        + record.revision());
            }
        }
    }

    /** @return a ledger with nothing in it */
    public static VesselLedgerSnapshot empty() {
        return new VesselLedgerSnapshot(List.of());
    }

    /**
     * @param record the record to add or to put in place of the one with its key and revision
     * @return the ledger with it
     */
    public VesselLedgerSnapshot with(VesselLedgerRecord record) {
        List<VesselLedgerRecord> next = new ArrayList<>(records);
        for (int i = 0; i < next.size(); i++) {
            if (next.get(i).key().equals(record.key()) && next.get(i).revision() == record.revision()) {
                next.set(i, record);
                return new VesselLedgerSnapshot(next);
            }
        }
        next.add(record);
        return new VesselLedgerSnapshot(next);
    }
}
