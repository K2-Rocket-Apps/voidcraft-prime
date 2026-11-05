package dev.voidcraft.domain.transporter;

import dev.voidcraft.model.transporter.TransportJournalEntry;
import dev.voidcraft.model.transporter.TransportOperationId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * What a boot does with the journal a previous run left (ADR-0153, plan section 19.4): <b>never move anyone</b>. Each
 * intent with no settlement is settled as {@code RECOVERED_UNCERTAIN}, or {@code RECOVERED_COMMITTED} when a commit
 * record shows a passenger was moved; the player's own saved data is where they are.
 */
public final class TransportRecovery {

    private TransportRecovery() {
    }

    /**
     * The settlements a boot appends.
     *
     * @param entries every record the journal holds, in the order written
     * @param tick the tick to stamp them with
     * @return one settlement for each unsettled intent, in the order the intents were written
     */
    public static List<TransportJournalEntry.Settled> settle(List<TransportJournalEntry> entries, long tick) {
        Objects.requireNonNull(entries, "entries");
        Map<TransportOperationId, Boolean> open = new LinkedHashMap<>();
        Set<TransportOperationId> settled = new LinkedHashSet<>();
        for (TransportJournalEntry entry : entries) {
            if (entry instanceof TransportJournalEntry.Intent intent) {
                open.putIfAbsent(intent.operation(), false);
            } else if (entry instanceof TransportJournalEntry.Committed committed) {
                open.computeIfPresent(committed.operation(), (key, any) -> true);
            } else if (entry instanceof TransportJournalEntry.Settled done) {
                settled.add(done.operation());
            }
        }
        List<TransportJournalEntry.Settled> settlements = new ArrayList<>();
        for (Map.Entry<TransportOperationId, Boolean> intent : open.entrySet()) {
            if (!settled.contains(intent.getKey())) {
                settlements.add(new TransportJournalEntry.Settled(intent.getKey(), intent.getValue()
                        ? TransportJournalEntry.Outcome.RECOVERED_COMMITTED
                        : TransportJournalEntry.Outcome.RECOVERED_UNCERTAIN, tick));
            }
        }
        return List.copyOf(settlements);
    }

    /**
     * @param entries every record of one journal segment
     * @return whether every intent in it is settled, so the segment may be deleted
     */
    public static boolean allSettled(List<TransportJournalEntry> entries) {
        return settle(entries, 0).isEmpty();
    }
}
