package dev.voidcraft.contract.atmosphere;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;

/** Byte accounting for the existing decompression wire shape, independent of the transport. */
public final class DecompressionWireBudget {

    public static final int MAX_ENCODED_BYTES = 8 * 1024;
    public static final int CLEAR_BYTES = Long.BYTES + 1;
    private static final int STATE_BYTES = 47;
    private static final int SOURCE_BYTES = 38;
    private static final int BULKHEAD_BYTES = 31;
    private static final int TASK_FIXED_BYTES = 17;

    private DecompressionWireBudget() {
    }

    /**
     * Preserve the sources and bulkheads, then the longest task prefix that fits. Production tasks
     * already arrive in DamageControlWork order. This only limits presentation, never server work.
     * Count caps alone cannot bound the six variable UTF-8 strings in a rich task.
     */
    public static DecompressionShipProjection fit(DecompressionShipProjection projection) {
        Objects.requireNonNull(projection, "projection");
        if (!projection.available()) {
            return projection;
        }
        int bytes = fixedBytes(projection);
        int retained = 0;
        for (DamageControlTaskProjection task : projection.tasks()) {
            int next = taskBytes(task);
            if (bytes + next > MAX_ENCODED_BYTES) {
                break;
            }
            bytes += next;
            retained++;
        }
        if (retained == projection.tasks().size()) {
            return projection;
        }
        int omitted = (int) Math.min(Integer.MAX_VALUE, (long) projection.omittedTaskCount()
                + projection.tasks().size() - retained);
        return new DecompressionShipProjection(
                true, projection.stateVersion(), projection.topologyVersion(), projection.degraded(),
                projection.degradeReason(), projection.sources(), projection.bulkheads(),
                projection.tasks().subList(0, retained), projection.affectedEntityCount(),
                projection.omittedSourceCount(), projection.omittedBulkheadCount(), omitted,
                projection.workBudgetExhausted());
    }

    /**
     * Complete state-packet allowance, including the ship id, counts, and UTF-8 length prefixes.
     * Exact for well-formed text; malformed UTF-16 is conservatively charged because Netty may
     * replace an invalid surrogate sequence more compactly than the JDK UTF-8 encoder.
     */
    public static int encodedBytes(DecompressionShipProjection projection) {
        Objects.requireNonNull(projection, "projection");
        if (!projection.available()) {
            throw new IllegalArgumentException("an omitted projection is not a state packet");
        }
        int bytes = fixedBytes(projection);
        for (DamageControlTaskProjection task : projection.tasks()) {
            bytes += taskBytes(task);
        }
        return bytes;
    }

    private static int fixedBytes(DecompressionShipProjection projection) {
        // At the row caps, these fixed-width sections use 3247 bytes, leaving room for tasks.
        return STATE_BYTES + SOURCE_BYTES * projection.sources().size()
                + BULKHEAD_BYTES * projection.bulkheads().size();
    }

    private static int taskBytes(DamageControlTaskProjection task) {
        return TASK_FIXED_BYTES + textBytes(task.causeRef())
                + stringsBytes(task.affectedSystems()) + stringsBytes(task.prerequisites())
                + stringsBytes(task.equipment()) + textBytes(task.accessibility())
                + textBytes(task.recommendedAction());
    }

    private static int stringsBytes(List<String> values) {
        int bytes = 1;
        for (String value : values) {
            bytes += textBytes(value);
        }
        return bytes;
    }

    private static int textBytes(String value) {
        int bytes = value.getBytes(StandardCharsets.UTF_8).length;
        int prefix = 1;
        for (int remaining = bytes >>> 7; remaining != 0; remaining >>>= 7) {
            prefix++;
        }
        return prefix + bytes;
    }
}
