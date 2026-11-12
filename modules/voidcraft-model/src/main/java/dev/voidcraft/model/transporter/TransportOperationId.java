package dev.voidcraft.model.transporter;

import java.util.Objects;
import java.util.UUID;

/**
 * The identity of one transport operation (ADR-0152, ADR-0153).
 *
 * <p>The epoch is the server boot counter persisted beside the transport journal, so an id issued by an earlier boot
 * or an earlier match can never be accepted again: a replayed request names an epoch the server no longer runs.
 *
 * @param id the operation's random id
 * @param serverEpoch the boot epoch the operation was created in, non-negative
 */
public record TransportOperationId(UUID id, long serverEpoch) {

    public TransportOperationId {
        Objects.requireNonNull(id, "id");
        if (serverEpoch < 0) {
            throw new IllegalArgumentException("server epoch must be non-negative, got " + serverEpoch);
        }
    }

    /**
     * Whether this id was issued in the given epoch.
     *
     * @param epoch the running server's epoch
     * @return true when the id belongs to it
     */
    public boolean isOf(long epoch) {
        return serverEpoch == epoch;
    }
}
