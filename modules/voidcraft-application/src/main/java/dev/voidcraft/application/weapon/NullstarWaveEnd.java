package dev.voidcraft.application.weapon;

import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.weapon.NullstarLedger;
import java.util.Objects;

/**
 * A Nullstar terrain wave finished.
 *
 * @param key the detonating round
 * @param finalRadius cells the wave reached
 * @param reason the bucket its remainder was booked to
 * @param ledger the detonation's books at the moment the wave ended
 */
public record NullstarWaveEnd(
        ProjectileKey key, int finalRadius, NullstarLedger.Bucket reason, NullstarLedger.Snapshot ledger) {

    public NullstarWaveEnd {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(ledger, "ledger");
    }
}
