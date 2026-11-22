package dev.voidcraft.persistence.identity;

import dev.voidcraft.model.ship.ShipKey;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Resolves an engine ship id to its stable Voidcraft {@link ShipKey}, minting one the first time an
 * id is seen and reusing it on every later sighting — including a sighting after the id was loaded
 * from a persisted {@link ShipIdentitySnapshot} rather than minted this session.
 *
 * <p>This is the mechanism ADR-0006 D1 and Issue #7's adapter both name and defer: "the adapter
 * mints it and owns the mapping", made durable. Constructed from a snapshot loaded at server start,
 * an adapter that resolves the same engine id it saw before a restart gets back the same key, which
 * is the entire content of "stable Voidcraft IDs survive... save/restart".
 *
 * <p>Not thread-safe. ADR-0002 confines ship identity to the game thread; this class assumes the
 * same and takes no lock.
 */
public final class ShipIdentityRegistry {

    private final Map<Long, ShipKey> keysByEngineId = new LinkedHashMap<>();
    private long nextKeyValue;

    /**
     * @param snapshot the persisted state to resume from; {@link ShipIdentitySnapshot#EMPTY} for a
     *     server with no prior identity persistence
     */
    public ShipIdentityRegistry(ShipIdentitySnapshot snapshot) {
        Objects.requireNonNull(snapshot, "snapshot");
        for (ShipIdentityRecord record : snapshot.ships()) {
            keysByEngineId.put(record.engineId(), record.key());
        }
        this.nextKeyValue = snapshot.nextKeyValue();
    }

    /**
     * The key for an engine id, minting one if this is the first time it has been seen.
     *
     * <p>Never mints into {@link ShipKey#FIRST_RESERVED_VALUE}'s band. Sensor knowledge puts
     * contacts that are not ships in that band, and a hull that was handed a key from it would be a
     * hull every consumer treated as a phantom — no truth, no components, and a round aimed at it
     * passing straight through. The counter cannot reach the band by counting, so this is a
     * statement of the invariant rather than a live risk, and it fails loudly rather than
     * minting the one key that must not exist.
     *
     * @param engineId the engine's own ship id
     * @return the existing key if one is already bound to this engine id, otherwise a newly minted one
     * @throws IllegalStateException if the counter has somehow reached the reserved band
     */
    public ShipKey resolve(long engineId) {
        return keysByEngineId.computeIfAbsent(engineId, ignored -> {
            if (nextKeyValue >= ShipKey.FIRST_RESERVED_VALUE) {
                throw new IllegalStateException(
                        "ship key allocation reached the reserved band at " + nextKeyValue);
            }
            return new ShipKey(nextKeyValue++);
        });
    }

    /**
     * The engine id a key was bound to, this session or a persisted one: what a recovery reads a ship's saved state by
     * before the engine has loaded her (Issue #43).
     *
     * @param key a Voidcraft key
     * @return its engine id, if any is bound to it
     */
    public java.util.Optional<Long> engineIdOf(ShipKey key) {
        Objects.requireNonNull(key, "key");
        for (Map.Entry<Long, ShipKey> entry : keysByEngineId.entrySet()) {
            if (entry.getValue().equals(key)) {
                return java.util.Optional.of(entry.getKey());
            }
        }
        return java.util.Optional.empty();
    }

    /**
     * The counter the next minted key will use.
     *
     * <p>For assembling a {@link ShipIdentitySnapshot} to persist: a caller building the snapshot from
     * this registry's current bindings passes this value so a key minted after the next restart never
     * repeats one already handed out.
     *
     * @return the next key value
     */
    public long nextKeyValue() {
        return nextKeyValue;
    }
}
