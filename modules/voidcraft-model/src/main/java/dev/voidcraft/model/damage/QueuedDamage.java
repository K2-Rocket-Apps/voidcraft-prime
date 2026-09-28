package dev.voidcraft.model.damage;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;
import java.util.Optional;

/** One bounded, durable interaction waiting for a fresh P7 resolve. */
public record QueuedDamage(
        long id,
        DamageRequest request,
        ModelPoint localImpact,
        ModelPoint localOrigin,
        Optional<ModelVector> localIncoming,
        Optional<BlockCell> internalCell,
        long eligibleTick,
        int attempts) {

    public QueuedDamage {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(localImpact, "localImpact");
        Objects.requireNonNull(localOrigin, "localOrigin");
        Objects.requireNonNull(localIncoming, "localIncoming");
        Objects.requireNonNull(internalCell, "internalCell");
        if (id <= 0L || eligibleTick < 0L || attempts < 0) {
            throw new IllegalArgumentException("queued damage identity/tick/attempts are invalid");
        }
        if ((request.ingress() == DamageIngress.INTERNAL_SECONDARY) != internalCell.isPresent()) {
            throw new IllegalArgumentException(
                    "only an internal secondary queue item carries a source cell");
        }
    }

    /** The same durable item after one transient resolve attempt. */
    public QueuedDamage attempted() {
        return attempted(Integer.MAX_VALUE);
    }

    /** Increments the diagnostic retry counter without letting persisted state grow forever. */
    public QueuedDamage attempted(int maximum) {
        if (maximum < 1) {
            throw new IllegalArgumentException("attempt counter maximum must be positive");
        }
        return new QueuedDamage(
                id,
                request,
                localImpact,
                localOrigin,
                localIncoming,
                internalCell,
                eligibleTick,
                attempts >= maximum ? maximum : attempts + 1);
    }

    /** Rebinds a persisted delay to a new process's tick timeline without changing identity. */
    public QueuedDamage eligibleAt(long tick) {
        return new QueuedDamage(
                id, request, localImpact, localOrigin, localIncoming, internalCell, tick, attempts);
    }
}
