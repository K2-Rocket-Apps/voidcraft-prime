package dev.voidcraft.model.damage;

/**
 * What a bounded connectivity observation can claim after a plan removes cells.
 *
 * <p>This is a Voidcraft observation, not a Valkyrien Skies identity event. ADR-0005 measured
 * that cutting the qualified fixture changes mass and emits no split. {@link #DISCONNECTED}
 * therefore never mints a {@code ShipKey}.
 */
public enum PartitionVerdict {

    /** Seeded remnants are one 6-connected component. */
    CONNECTED,

    /** At least two remnants were found inside the visit budget. */
    DISCONNECTED,

    /**
     * The visit budget ran out before connectivity was proved. Keep the existing {@code ShipKey}
     * and emit {@code DAMAGE_TOPOLOGY}; do not guess a successor.
     */
    INCONCLUSIVE
}
