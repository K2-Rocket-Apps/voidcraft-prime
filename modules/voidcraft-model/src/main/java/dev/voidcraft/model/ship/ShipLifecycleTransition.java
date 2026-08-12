package dev.voidcraft.model.ship;

import dev.voidcraft.model.time.TickStamp;
import java.util.Objects;

/**
 * One movement of a ship through the lifecycle state machine.
 *
 * <p>The handle before and the handle after are both present because the epoch is what makes a
 * stale reference detectable, and a subscriber that only saw the new one could not tell which of
 * its cached handles has just been invalidated.
 *
 * <p>The record validates that the transition is one ADR-0002 Decision D4 declares and that the
 * epoch actually moved. An undeclared transition is refused at construction rather than logged,
 * because a lifecycle machine that can reach an undeclared state is one that can reach it silently.
 *
 * @param before the handle that has just stopped being valid
 * @param after the handle that is valid from now on; the same ship at a later epoch
 * @param from the state being left
 * @param to the state being entered
 * @param reason why it moved
 * @param tick the tick the transition happened in; ADR-0002 allows only phases P0 and P8
 */
public record ShipLifecycleTransition(
        ShipHandle before,
        ShipHandle after,
        ShipLifecycleState from,
        ShipLifecycleState to,
        LifecycleReason reason,
        TickStamp tick) {

    public ShipLifecycleTransition {
        Objects.requireNonNull(before, "before");
        Objects.requireNonNull(after, "after");
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        Objects.requireNonNull(reason, "reason");
        Objects.requireNonNull(tick, "tick");
        if (!from.canTransitionTo(to)) {
            throw new IllegalArgumentException("ADR-0002 D4 declares no transition " + from + " -> " + to);
        }
        if (!after.supersedes(before)) {
            throw new IllegalArgumentException(
                    "a lifecycle transition bumps the epoch: " + before + " -> " + after);
        }
    }

    /**
     * Whether this transition runs the lifecycle fence described in ADR-0002 Decision D3.
     *
     * @return true when the ship is leaving {@code ACTIVE}
     */
    public boolean runsLifecycleFence() {
        return ShipLifecycleState.requiresLifecycleFence(from, to);
    }
}
