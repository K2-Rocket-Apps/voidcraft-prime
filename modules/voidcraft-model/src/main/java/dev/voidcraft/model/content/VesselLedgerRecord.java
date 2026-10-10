package dev.voidcraft.model.content;

import dev.voidcraft.model.celestial.CelestialKey;
import java.util.Objects;

/**
 * One line of the vessel ledger: a decision that cannot be derived from the world (ADR-0111 D6).
 *
 * <p>It names no {@code ShipKey}: a key can be re-minted after a hard stop, and the ship is found by its
 * {@linkplain VesselLabel label} instead.
 *
 * @param key the vessel's content key
 * @param revision the declaration's revision
 * @param state where it is in its life
 * @param specFingerprint what was asked for when it was begun: {@link VesselSpec#fingerprint}
 * @param stateTick the server tick the state was entered
 */
public record VesselLedgerRecord(
        CelestialKey key, int revision, VesselRecordState state, long specFingerprint, long stateTick) {

    public VesselLedgerRecord {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(state, "state");
        if (revision < VesselSpawn.MIN_REVISION || revision > VesselSpawn.MAX_REVISION) {
            throw new IllegalArgumentException("revision out of range: " + revision);
        }
    }

    /**
     * @param next the state it moves to
     * @param tick when
     * @return this record in that state
     */
    public VesselLedgerRecord moved(VesselRecordState next, long tick) {
        return new VesselLedgerRecord(key, revision, next, specFingerprint, tick);
    }
}
