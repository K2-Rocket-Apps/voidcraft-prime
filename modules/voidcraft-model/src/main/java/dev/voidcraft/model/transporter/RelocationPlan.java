package dev.voidcraft.model.transporter;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/**
 * What P7 decided for one operation at its commit tick, and all P8 may apply: an immutable list of moves, each for a
 * different passenger (ADR-0152 D3, ADR-0153 D1).
 *
 * @param operation the operation
 * @param moves one move per passenger, in the order P8 applies them; never two for the same passenger
 * @param commitTick the server tick the plan is for
 */
public record RelocationPlan(TransportOperationId operation, List<ActorMove> moves, long commitTick) {

    public RelocationPlan {
        Objects.requireNonNull(operation, "operation");
        moves = List.copyOf(Objects.requireNonNull(moves, "moves"));
        Set<UUID> seen = new HashSet<>();
        for (ActorMove move : moves) {
            if (!seen.add(move.actor())) {
                throw new IllegalArgumentException("a plan may move each passenger once, " + move.actor() + " twice");
            }
        }
    }
}
