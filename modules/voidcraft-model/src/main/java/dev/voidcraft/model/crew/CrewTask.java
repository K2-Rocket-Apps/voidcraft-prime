package dev.voidcraft.model.crew;

import dev.voidcraft.model.actor.ActorKey;
import dev.voidcraft.model.repair.RepairToolId;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.station.StationRole;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.Optional;

/**
 * One unit of crew work on one ship (ADR-0112 D2, D3).
 *
 * <p>Immutable: the board replaces a task to change it, which is what lets a diagnostic or a persistence
 * snapshot hold one without a lock. Two counters are kept apart. {@code revision} moves only when what an action
 * is planned from changes — the work itself, or where it is — and is what an in-flight action is checked
 * against. A new priority or reachability re-scores the task without making an answer already on its way stale:
 * the order or repair it answers is the same one. The state moves with the scheduler and does not bump it.
 *
 * <p>{@code sourceKey} is the producer's stable name for the work ({@code dc:REPAIR_CONDUIT:4,6,2}, or
 * {@code order:17} for a posted order), unique per ship, so a producer that reports the same work again updates
 * the one task rather than adding a second.
 *
 * @param id the task identity
 * @param ship the ship it belongs to
 * @param role the role that does it
 * @param work what is to be done
 * @param priority how much it matters
 * @param location its ship-local cell, when it has one
 * @param reachability whether it can be got to
 * @param sourceKey the producer's stable name for it
 * @param sourceVersion the producer's version of it
 * @param state where it is in its lifecycle
 * @param assignee who holds it, present exactly while it is held
 * @param attempts how many actions have been refused or interrupted on it
 * @param notBeforeTick the tick before which it is not offered again (retry backoff)
 * @param createdTick when it was first posted
 * @param openSinceTick when it last became available, for aging and selection latency
 * @param revision the work's revision
 * @param lastOutcome the last action outcome on it
 * @param endReason why it ended, present exactly once it is terminal
 */
public record CrewTask(
        CrewTaskId id,
        ShipKey ship,
        StationRole role,
        CrewWork work,
        CrewPriority priority,
        Optional<BlockCell> location,
        CrewReachability reachability,
        String sourceKey,
        long sourceVersion,
        CrewTaskState state,
        Optional<ActorKey> assignee,
        int attempts,
        long notBeforeTick,
        long createdTick,
        long openSinceTick,
        long revision,
        Optional<CrewOutcome> lastOutcome,
        Optional<CrewReason> endReason) {

    /** The longest source key, in UTF-8 bytes. */
    public static final int MAX_SOURCE_KEY_BYTES = 128;

    public CrewTask {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(ship, "ship");
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(work, "work");
        Objects.requireNonNull(priority, "priority");
        Objects.requireNonNull(location, "location");
        Objects.requireNonNull(reachability, "reachability");
        Objects.requireNonNull(sourceKey, "sourceKey");
        Objects.requireNonNull(state, "state");
        Objects.requireNonNull(assignee, "assignee");
        Objects.requireNonNull(lastOutcome, "lastOutcome");
        Objects.requireNonNull(endReason, "endReason");
        int keyBytes = sourceKey.getBytes(StandardCharsets.UTF_8).length;
        if (keyBytes < 1 || keyBytes > MAX_SOURCE_KEY_BYTES) {
            throw new IllegalArgumentException("source key must be 1.." + MAX_SOURCE_KEY_BYTES + " bytes");
        }
        if (state.held() != assignee.isPresent()) {
            throw new IllegalArgumentException("a " + state + " task must" + (state.held() ? "" : " not")
                    + " name an assignee");
        }
        if (state.terminal() != endReason.isPresent()) {
            throw new IllegalArgumentException("a " + state + " task must" + (state.terminal() ? "" : " not")
                    + " name why it ended");
        }
        if (attempts < 0 || notBeforeTick < 0L || createdTick < 0L || openSinceTick < 0L || revision < 0L) {
            throw new IllegalArgumentException("counters and ticks must not be negative");
        }
    }

    /**
     * A newly posted task.
     *
     * @param id its identity
     * @param ship its ship
     * @param role who does it
     * @param work what is done
     * @param priority how much it matters
     * @param location where, if anywhere
     * @param reachability whether it can be got to
     * @param sourceKey the producer's name for it
     * @param sourceVersion the producer's version of it
     * @param tick the posting tick
     * @return an open task at revision zero
     */
    public static CrewTask posted(
            CrewTaskId id,
            ShipKey ship,
            StationRole role,
            CrewWork work,
            CrewPriority priority,
            Optional<BlockCell> location,
            CrewReachability reachability,
            String sourceKey,
            long sourceVersion,
            long tick) {
        return new CrewTask(id, ship, role, work, priority, location, reachability, sourceKey, sourceVersion,
                CrewTaskState.OPEN, Optional.empty(), 0, 0L, tick, tick, 0L, Optional.empty(), Optional.empty());
    }

    /** @return the tool the work needs, when it is physical repair work */
    public Optional<RepairToolId> requiredTool() {
        return work instanceof CrewWork.DamageControl damage ? damage.tool() : Optional.empty();
    }

    /**
     * This task with new work from its source; the revision moves when the work or its location does.
     *
     * @param work the work
     * @param priority the priority
     * @param location the location
     * @param reachability the reachability
     * @param sourceVersion the source's version
     * @return the updated task, or this one when nothing changed
     */
    public CrewTask reported(
            CrewWork work, CrewPriority priority, Optional<BlockCell> location, CrewReachability reachability,
            long sourceVersion) {
        boolean replanned = !this.work.equals(work) || !this.location.equals(location);
        if (!replanned && this.priority.equals(priority) && this.reachability == reachability
                && this.sourceVersion == sourceVersion) {
            return this;
        }
        return new CrewTask(id, ship, role, work, priority, location, reachability, sourceKey, sourceVersion,
                state, assignee, attempts, notBeforeTick, createdTick, openSinceTick,
                replanned ? revision + 1 : revision, lastOutcome, endReason);
    }

    /**
     * This task moved to another state through the state machine.
     *
     * @param next the state
     * @param holder who holds it in the new state, if it is held
     * @param tick the tick it moved
     * @return the moved task
     * @throws IllegalStateException when the state machine does not allow the move
     */
    public CrewTask moved(CrewTaskState next, Optional<ActorKey> holder, long tick) {
        requireMove(next);
        long openSince = next == CrewTaskState.OPEN && state != CrewTaskState.OPEN ? tick : openSinceTick;
        return new CrewTask(id, ship, role, work, priority, location, reachability, sourceKey, sourceVersion,
                next, holder, attempts, notBeforeTick, createdTick, openSince, revision, lastOutcome, endReason);
    }

    /**
     * This task ended.
     *
     * @param next a terminal state
     * @param why why it ended
     * @return the ended task
     */
    public CrewTask ended(CrewTaskState next, CrewReason why) {
        Objects.requireNonNull(why, "why");
        if (!next.terminal()) {
            throw new IllegalArgumentException(next + " is not terminal");
        }
        requireMove(next);
        return new CrewTask(id, ship, role, work, priority, location, reachability, sourceKey, sourceVersion,
                next, Optional.empty(), attempts, notBeforeTick, createdTick, openSinceTick, revision, lastOutcome,
                Optional.of(why));
    }

    /**
     * This task with an action outcome recorded against it.
     *
     * @param outcome the outcome
     * @param countsAsAttempt whether it spends a retry
     * @param notBefore the earliest tick it may be offered again
     * @return the task
     */
    public CrewTask answered(CrewOutcome outcome, boolean countsAsAttempt, long notBefore) {
        Objects.requireNonNull(outcome, "outcome");
        return new CrewTask(id, ship, role, work, priority, location, reachability, sourceKey, sourceVersion,
                state, assignee, countsAsAttempt ? attempts + 1 : attempts, Math.max(notBeforeTick, notBefore),
                createdTick, openSinceTick, revision, Optional.of(outcome), endReason);
    }

    private void requireMove(CrewTaskState next) {
        if (!state.canMoveTo(next)) {
            throw new IllegalStateException(id + " cannot move from " + state + " to " + next);
        }
    }
}
