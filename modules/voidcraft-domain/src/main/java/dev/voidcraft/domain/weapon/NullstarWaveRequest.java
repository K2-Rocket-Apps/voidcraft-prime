package dev.voidcraft.domain.weapon;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.weapon.NullstarLedger;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * Hand-off of a detonation's remaining radial pool to the terrain wave (Task 6). The ledger's
 * {@link NullstarLedger#pool()} is the wave's whole budget; the wave books every EU it spends or
 * dissipates into that same ledger.
 *
 * @param pool the pool at hand-off, for diagnostics; the ledger remains authoritative
 * @param provenance who fired, for protection checks and kill credit
 */
public record NullstarWaveRequest(
        ProjectileKey key, ComponentGrade grade, DimensionKey dimension, BlockCell origin, long pool,
        NullstarLedger ledger, Optional<DamageProvenance> provenance) {

    public NullstarWaveRequest {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ledger, "ledger");
        Objects.requireNonNull(provenance, "provenance");
        if (pool < 0) {
            throw new IllegalArgumentException("pool must not be negative");
        }
    }

    /** Where the wave requests go. */
    @FunctionalInterface
    public interface Sink {
        void accept(NullstarWaveRequest request);

        /** Advanced once per server tick in P7, right after the detonations. */
        default void tick(TickStamp now) {
        }

        /**
         * True when this sink reports every wave's end through
         * {@code NullstarDetonationSystem.waveEnded}; the detonation then stays open (and keeps
         * booking outcomes) until the wave ends, and closes the books after the grace.
         */
        default boolean reportsEnd() {
            return false;
        }
    }
}
