package dev.voidcraft.model.damage;

/** Production queue, retry telemetry, trace, and secondary-explosion bounds. */
public record DamageRuntimeConfig(
        int maxQueuedPerShip,
        int maxQueuedServer,
        int maxInteractionsPerTick,
        int maxAttempts,
        int maxTraceEntries,
        int secondaryDelayTicks,
        int maxIntegrityEntriesPerShip) {

    public DamageRuntimeConfig {
        if (maxQueuedPerShip < 1 || maxQueuedPerShip > 4096) {
            throw new IllegalArgumentException("per-ship queue cap must be 1..4096");
        }
        if (maxQueuedServer < maxQueuedPerShip || maxQueuedServer > 65536) {
            throw new IllegalArgumentException("server queue cap must cover one ship and be bounded");
        }
        if (maxInteractionsPerTick < 1 || maxInteractionsPerTick > 1024) {
            throw new IllegalArgumentException("interaction budget must be 1..1024");
        }
        if (maxAttempts < 1 || maxAttempts > 1024) {
            throw new IllegalArgumentException("retry counter cap must be 1..1024");
        }
        if (maxTraceEntries < 1 || maxTraceEntries > 4096) {
            throw new IllegalArgumentException("trace retention must be 1..4096");
        }
        if (secondaryDelayTicks < 1 || secondaryDelayTicks > 1200) {
            throw new IllegalArgumentException("secondary delay must be 1..1200 ticks");
        }
        if (maxIntegrityEntriesPerShip < 1
                || maxIntegrityEntriesPerShip > DamageStateSnapshot.MAX_INTEGRITY_ENTRIES) {
            throw new IllegalArgumentException(
                    "integrity entry cap must be 1.."
                            + DamageStateSnapshot.MAX_INTEGRITY_ENTRIES);
        }
    }

    /** Conservative patrol-tier defaults. */
    public static DamageRuntimeConfig defaults() {
        return new DamageRuntimeConfig(256, 4096, 64, 200, 256, 1, 1_000_000);
    }
}
