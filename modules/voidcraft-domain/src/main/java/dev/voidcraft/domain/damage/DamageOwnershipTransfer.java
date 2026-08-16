package dev.voidcraft.domain.damage;

import dev.voidcraft.model.damage.DamageCommit;
import dev.voidcraft.model.damage.DamageOwnershipPolicy;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockRegion;
import java.util.Objects;
import java.util.Optional;

/**
 * The one place a committed split observation may become an ownership migration.
 *
 * <p>Valkyrien Skies 2.4.11 emits no identity-level split (ADR-0005 O5), so Voidcraft never mints
 * a successor {@code ShipKey} from its own connectivity observation. The supported outcomes are:
 *
 * <ul>
 *   <li>{@code CONNECTED} or {@code INCONCLUSIVE} — no migration. The topology topic is the whole
 *       consequence, and the existing identity is kept. This is the safe deferral.
 *   <li>{@code DISCONNECTED} with no successor evidence — still no migration, for the same reason.
 *   <li>{@code DISCONNECTED} with a successor the caller already holds — the plan's dirty region
 *       is queued onto Issue #10's bounded migration path.
 * </ul>
 */
public final class DamageOwnershipTransfer {

    private DamageOwnershipTransfer() {
    }

    /**
     * Queue a migration if, and only if, the policy supports one.
     *
     * @param committed the commit proof
     * @param successorEvidence a successor the caller already holds, empty when none exists
     * @param sink Issue #10's migration queue
     * @return the region that was queued, or empty for the safe deferral
     */
    public static Optional<BlockRegion> migrate(
            DamageCommit committed, Optional<ShipKey> successorEvidence, OwnershipMigrationSink sink) {
        Objects.requireNonNull(committed, "committed");
        Objects.requireNonNull(successorEvidence, "successorEvidence");
        Objects.requireNonNull(sink, "sink");
        Optional<ShipKey> successor =
                DamageOwnershipPolicy.successorToMigrate(committed.split(), successorEvidence);
        if (successor.isEmpty()) {
            return Optional.empty();
        }
        Optional<BlockRegion> region = committed.plan().dirtyRegion();
        if (region.isEmpty()) {
            return Optional.empty();
        }
        ShipKey source = committed.plan().ship().ship();
        if (source.equals(successor.get())) {
            // A successor equal to the source is not a split; Issue #10 refuses it outright and
            // the refusal would be an exception rather than a deferral.
            return Optional.empty();
        }
        if (!sink.enqueue(source, successor.get(), region.get(), committed.tick())) {
            return Optional.empty();
        }
        return region;
    }
}
