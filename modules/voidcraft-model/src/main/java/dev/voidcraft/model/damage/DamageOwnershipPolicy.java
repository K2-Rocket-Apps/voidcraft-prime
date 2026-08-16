package dev.voidcraft.model.damage;

import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;

/**
 * When a Voidcraft-owned split observation may ask Issue #10 to migrate ownership.
 *
 * <p>This never mints a {@link ShipKey}. {@link PartitionVerdict#DISCONNECTED} is not a Valkyrien
 * Skies identity event (ADR-0005 D6, ADR-0008 D3). Migration happens only when the caller already
 * holds successor evidence.
 */
public final class DamageOwnershipPolicy {

    private DamageOwnershipPolicy() {
    }

    /**
     * Decide whether a committed observation may enqueue {@code enqueueOwnershipMigration}.
     *
     * @param observation the bounded connectivity result
     * @param successorEvidence a successor the caller already holds, empty when none exists
     * @return the successor to migrate onto, or empty for the supported safe deferral
     */
    public static Optional<ShipKey> successorToMigrate(
            SplitObservation observation, Optional<ShipKey> successorEvidence) {
        Objects.requireNonNull(observation, "observation");
        Objects.requireNonNull(successorEvidence, "successorEvidence");
        if (observation.verdict() != PartitionVerdict.DISCONNECTED) {
            return Optional.empty();
        }
        return successorEvidence;
    }
}
