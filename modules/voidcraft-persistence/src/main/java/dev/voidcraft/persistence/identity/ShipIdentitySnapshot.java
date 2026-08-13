package dev.voidcraft.persistence.identity;

import dev.voidcraft.model.ship.ShipKey;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Everything Issue #8 persists about ship identity, as one unit.
 *
 * <p>{@code nextKeyValue} travels with the mapping rather than being reconstructed from it, so a key
 * once minted for a ship that has since been retired and pruned is never handed out again: the
 * counter only ever moves forward, the same guarantee {@link dev.voidcraft.model.ship.ShipEpoch}
 * makes for one ship's own transitions.
 *
 * <p>{@code admissionCursor} carries ADR-0002's and ADR-0003's obligation that a restart resume the
 * same P7 fairness rotation phase. This issue only carries the field through the save schema; no
 * subsystem reads or advances it yet.
 *
 * @param ships every persisted engine-id-to-key binding, defensively copied and immutable
 * @param nextKeyValue the next value {@link ShipKey} minting will use; always strictly greater than
 *     every key currently in {@code ships}
 * @param admissionCursor the reserved P7 admission-cursor value; non-negative
 */
public record ShipIdentitySnapshot(List<ShipIdentityRecord> ships, long nextKeyValue, long admissionCursor) {

    /** The snapshot a server with no prior identity persistence starts from. */
    public static final ShipIdentitySnapshot EMPTY = new ShipIdentitySnapshot(List.of(), 1L, 0L);

    public ShipIdentitySnapshot {
        Objects.requireNonNull(ships, "ships");
        ships = List.copyOf(ships);
        if (nextKeyValue <= 0L) {
            throw new IllegalArgumentException("next key value must be positive, got " + nextKeyValue);
        }
        if (admissionCursor < 0L) {
            throw new IllegalArgumentException("admission cursor must not be negative, got " + admissionCursor);
        }
        Set<ShipKey> seenKeys = new HashSet<>();
        Set<Long> seenEngineIds = new HashSet<>();
        for (ShipIdentityRecord record : ships) {
            if (!seenKeys.add(record.key())) {
                throw new IllegalArgumentException("duplicate ship key in snapshot: " + record.key());
            }
            if (!seenEngineIds.add(record.engineId())) {
                throw new IllegalArgumentException("duplicate engine id in snapshot: " + record.engineId());
            }
            if (record.key().value() >= nextKeyValue) {
                throw new IllegalArgumentException(
                        "next key value " + nextKeyValue + " must be greater than every stored key, found "
                                + record.key());
            }
        }
    }
}
