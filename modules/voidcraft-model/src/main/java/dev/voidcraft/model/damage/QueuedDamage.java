package dev.voidcraft.model.damage;

import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.ModelPoint;
import dev.voidcraft.model.space.ModelVector;
import java.util.Objects;
import java.util.Optional;

/**
 * One bounded, durable interaction waiting for a fresh P7 resolve.
 *
 * <p>{@code localBlastCentre} is the ship-local form of a banded blast's centre ({@link DamageRequest#blastShell}),
 * taken through the frame bound when it was queued: a banded blast belongs to its ship, so a resolve deferred to a
 * later tick strikes the same cells of hers however she has moved. Empty for every other request.
 *
 * <p>{@code localCarryCentre} is the ship-local form of the request's {@link DamageRequest#carryCentre}, taken the same
 * way and for the same reason: the hull cell a round's path met belongs to her, so a resolve on a later tick sends what
 * is left of the round to that cell of hers wherever she has gone (ADR-0108 Amendment 2). Present exactly when the
 * request carries one.
 */
public record QueuedDamage(
        long id,
        DamageRequest request,
        ModelPoint localImpact,
        ModelPoint localOrigin,
        Optional<ModelVector> localIncoming,
        Optional<BlockCell> internalCell,
        long eligibleTick,
        int attempts,
        Optional<ModelPoint> localBlastCentre,
        Optional<ModelPoint> localCarryCentre) {

    public QueuedDamage {
        Objects.requireNonNull(request, "request");
        Objects.requireNonNull(localImpact, "localImpact");
        Objects.requireNonNull(localOrigin, "localOrigin");
        Objects.requireNonNull(localIncoming, "localIncoming");
        Objects.requireNonNull(internalCell, "internalCell");
        Objects.requireNonNull(localBlastCentre, "localBlastCentre");
        if (localBlastCentre.isPresent() && request.blastShell().isEmpty()) {
            throw new IllegalArgumentException("only a banded blast carries a ship-local blast centre");
        }
        Objects.requireNonNull(localCarryCentre, "localCarryCentre");
        if (localCarryCentre.isPresent() != request.carryCentre().isPresent()) {
            throw new IllegalArgumentException("a ship-local carry centre goes with the request's own, and only");
        }
        if (id <= 0L || eligibleTick < 0L || attempts < 0) {
            throw new IllegalArgumentException("queued damage identity/tick/attempts are invalid");
        }
        if ((request.ingress() == DamageIngress.INTERNAL_SECONDARY) != internalCell.isPresent()) {
            throw new IllegalArgumentException(
                    "only an internal secondary queue item carries a source cell");
        }
    }

    /** An item that carries no hull point behind a face: every queued request but a torpedo's that met one. */
    public QueuedDamage(long id, DamageRequest request, ModelPoint localImpact, ModelPoint localOrigin,
            Optional<ModelVector> localIncoming, Optional<BlockCell> internalCell, long eligibleTick, int attempts,
            Optional<ModelPoint> localBlastCentre) {
        this(id, request, localImpact, localOrigin, localIncoming, internalCell, eligibleTick, attempts,
                localBlastCentre, Optional.empty());
    }

    /** An item with no ship-local blast centre: every queued request but a banded blast. */
    public QueuedDamage(long id, DamageRequest request, ModelPoint localImpact, ModelPoint localOrigin,
            Optional<ModelVector> localIncoming, Optional<BlockCell> internalCell, long eligibleTick, int attempts) {
        this(id, request, localImpact, localOrigin, localIncoming, internalCell, eligibleTick, attempts,
                Optional.empty());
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
                attempts >= maximum ? maximum : attempts + 1,
                localBlastCentre,
                localCarryCentre);
    }

    /** Rebinds a persisted delay to a new process's tick timeline without changing identity. */
    public QueuedDamage eligibleAt(long tick) {
        return new QueuedDamage(
                id, request, localImpact, localOrigin, localIncoming, internalCell, tick, attempts,
                localBlastCentre, localCarryCentre);
    }
}
