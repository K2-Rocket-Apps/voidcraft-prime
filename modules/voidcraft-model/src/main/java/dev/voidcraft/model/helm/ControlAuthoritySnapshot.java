package dev.voidcraft.model.helm;

import dev.voidcraft.model.physics.Wrench;
import dev.voidcraft.model.propulsion.AllocationOutcome;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;
import java.util.Optional;

/**
 * Low-rate control-authority snapshot: outcome, residual, assists, and session status.
 *
 * <p>Replicated as a dirty delta on ADR-0003's {@code durable-delta} class (coalesce superseded).
 * It does not carry per-actuator commands — those stay on the diagnostic inspector — so a mega
 * ship's authority packet stays a fixed size.
 *
 * @param ship the ship
 * @param tick the tick this snapshot was committed
 * @param sequence a per-ship authority sequence, strictly increasing on material change
 * @param status the session/allocator label
 * @param outcome the last allocation outcome, empty when no solve has run
 * @param residual the last residual wrench, zero when none
 * @param saturated whether any actuator was pinned
 * @param feasibleCount actuators the solver saw
 * @param excludedCount actuators removed before solving
 * @param assists the last admitted assist flags
 * @param tokenId the live token id, empty when none
 */
public record ControlAuthoritySnapshot(
        ShipKey ship,
        TickStamp tick,
        long sequence,
        HelmStatus status,
        Optional<AllocationOutcome> outcome,
        Wrench residual,
        boolean saturated,
        int feasibleCount,
        int excludedCount,
        AssistFlags assists,
        Optional<Long> tokenId) {

    public ControlAuthoritySnapshot {
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(tick, "tick");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(outcome, "outcome");
        Objects.requireNonNull(residual, "residual");
        Objects.requireNonNull(assists, "assists");
        Objects.requireNonNull(tokenId, "tokenId");
        if (sequence <= 0L) {
            throw new IllegalArgumentException("authority sequence must be positive, got " + sequence);
        }
        if (feasibleCount < 0 || excludedCount < 0) {
            throw new IllegalArgumentException("actuator counts must not be negative");
        }
        tokenId.ifPresent(id -> {
            if (id <= 0L) {
                throw new IllegalArgumentException("token id must be positive, got " + id);
            }
        });
    }
}
