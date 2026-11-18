package dev.voidcraft.domain.planet;

import dev.voidcraft.model.planet.PlanetTransfer.Fault;
import dev.voidcraft.model.planet.PlanetTransfer.JournalState;
import dev.voidcraft.model.planet.PlanetTransfer.Request;
import java.util.List;

/** Server-thread submission and acknowledgement port. A speculative write never changes the published snapshot. */
public interface PlanetJournal {
    record Submission(boolean accepted, long token, Fault fault) { }
    record WriteCompletion(long token, long generation, boolean durable, Fault fault) { }

    boolean usable();
    Fault fault();
    JournalState snapshot();

    /** Canonical request identity uses the same encoding as retained manifests and receipts. */
    String fingerprint(Request request);

    /** At most two unacknowledged jobs, including completed jobs not drained yet. No mutable input is captured. */
    Submission submit(JournalState next, long expectedGeneration);

    /** At most two completions, published on the caller's authoritative thread only. */
    List<WriteCompletion> drain();

    /** A timeout or external uncertainty permanently disables this instance, including any late acknowledgements. */
    void invalidate(Fault reason);
}
