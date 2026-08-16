package dev.voidcraft.contract.damage;

import dev.voidcraft.model.damage.PartitionVerdict;
import java.util.Objects;
import java.util.Optional;

/**
 * Aggregate-only damage disclosure for one observer. There is no cell list and no component
 * outcome list: those are server-only.
 *
 * @param available whether the observer is entitled
 * @param sequence last committed hit sequence, zero when omitted
 * @param incomingEnergy energy the last committed hit carried
 * @param residualEnergy energy that reached hull
 * @param mutationUnits block mutations plus component strikes
 * @param partition last connectivity observation
 */
public record DamageShipProjection(
        boolean available,
        long sequence,
        int incomingEnergy,
        int residualEnergy,
        int mutationUnits,
        Optional<PartitionVerdict> partition) {

    public DamageShipProjection {
        Objects.requireNonNull(partition, "partition");
        if (!available && (sequence != 0L || incomingEnergy != 0 || residualEnergy != 0
                || mutationUnits != 0 || partition.isPresent())) {
            throw new IllegalArgumentException("an omitted projection cannot carry any field");
        }
        if (sequence < 0L || incomingEnergy < 0 || residualEnergy < 0 || mutationUnits < 0) {
            throw new IllegalArgumentException("projection counts must not be negative");
        }
    }

    /**
     * An omitted projection: unauthorized observers receive this, not a redacted cell list.
     *
     * @return no sequence, no energy, no partition
     */
    public static DamageShipProjection omitted() {
        return new DamageShipProjection(false, 0L, 0, 0, 0, Optional.empty());
    }
}
