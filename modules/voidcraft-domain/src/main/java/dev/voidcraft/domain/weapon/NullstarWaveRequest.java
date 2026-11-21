package dev.voidcraft.domain.weapon;

import dev.voidcraft.model.component.ComponentGrade;
import dev.voidcraft.model.damage.DamageProvenance;
import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.weapon.NullstarLedger;
import dev.voidcraft.model.time.TickStamp;
import dev.voidcraft.model.ship.ShipKey;
import java.util.Objects;
import java.util.Optional;

/**
 * Hand-off of a detonation's remaining radial pool to the terrain wave (Task 6). The ledger's
 * {@link NullstarLedger#pool()} is the wave's whole budget; the wave books every EU it spends or
 * dissipates into that same ledger.
 *
 * @param pool the pool at hand-off, for diagnostics; the ledger remains authoritative
 * @param provenance who fired, for protection checks and kill credit
 * @param conduit the struck ship, when the wave starts inside her after her own splash: her cells carry the wave
 *     through her structure to whatever lies beyond (the ground under a landed hull) instead of walling it in, and
 *     she is not splashed again by it
 * @param spared a ship the wave strikes nothing of: the launcher of a round that detonated before it armed
 */
public record NullstarWaveRequest(
        ProjectileKey key, ComponentGrade grade, DimensionKey dimension, BlockCell origin, long pool,
        NullstarLedger ledger, Optional<DamageProvenance> provenance, Optional<ShipKey> conduit,
        Optional<ShipKey> spared) {

    /** A wave that spares no ship. */
    public NullstarWaveRequest(
            ProjectileKey key, ComponentGrade grade, DimensionKey dimension, BlockCell origin, long pool,
            NullstarLedger ledger, Optional<DamageProvenance> provenance, Optional<ShipKey> conduit) {
        this(key, grade, dimension, origin, pool, ledger, provenance, conduit, Optional.empty());
    }

    /** A wave with no conduit: ground contact, or a struck ship already gone. */
    public NullstarWaveRequest(
            ProjectileKey key, ComponentGrade grade, DimensionKey dimension, BlockCell origin, long pool,
            NullstarLedger ledger, Optional<DamageProvenance> provenance) {
        this(key, grade, dimension, origin, pool, ledger, provenance, Optional.empty());
    }

    public NullstarWaveRequest {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(grade, "grade");
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(origin, "origin");
        Objects.requireNonNull(ledger, "ledger");
        Objects.requireNonNull(provenance, "provenance");
        Objects.requireNonNull(conduit, "conduit");
        Objects.requireNonNull(spared, "spared");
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
