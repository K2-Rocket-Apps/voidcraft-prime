package dev.voidcraft.domain.crew;

import dev.voidcraft.model.crew.CrewPolicy;
import dev.voidcraft.model.crew.CrewTask;
import dev.voidcraft.model.crew.CrewTaskId;
import dev.voidcraft.model.crew.CrewTaskState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.station.StationRole;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.TreeSet;

/**
 * Every ship's live crew tasks, indexed so that no planning step scans a board (ADR-0112 D9).
 *
 * <p>Open tasks are indexed per {@code (ship, role)} three ways: by their static priority, by how long they
 * have waited, and by deadline. A planning actor scores the first few of each, so the best-priority work, the
 * most-starved work and the most-pressing work are always among its candidates whatever the board holds. Two
 * server-wide indexes, by retry time and by deadline, make the per-tick upkeep cost proportional to what is due
 * rather than to what exists.
 *
 * <p>Tasks are immutable records and every index orders them by their own fields, so a task is always taken out
 * of its indexes before it is replaced and put back after; {@link #put} is the only way in.
 */
public final class CrewTaskBoard {

    /** How many ended tasks each ship keeps for diagnostics. */
    public static final int ENDED_PER_SHIP = 16;

    private final CrewPolicy policy;
    private final Map<ShipKey, ShipBoard> ships = new LinkedHashMap<>();
    private final Map<CrewTaskId, ShipKey> owners = new HashMap<>();
    private final TreeSet<CrewTask> retries = new TreeSet<>(Comparator
            .comparingLong(CrewTask::notBeforeTick).thenComparingLong(task -> task.id().value()));
    private final TreeSet<CrewTask> deadlines = new TreeSet<>(Comparator
            .comparingLong((CrewTask task) -> task.priority().deadlineTick().orElseThrow())
            .thenComparingLong(task -> task.id().value()));
    private long nextId = 1L;

    /**
     * @param policy the scheduling policy, whose weights order the priority index
     */
    public CrewTaskBoard(CrewPolicy policy) {
        this.policy = Objects.requireNonNull(policy, "policy");
    }

    /** @return a fresh task identity */
    CrewTaskId mint() {
        CrewTaskId id = new CrewTaskId(nextId);
        nextId = Math.addExact(nextId, 1L);
        return id;
    }

    /**
     * Makes sure no identity at or below one is minted again.
     *
     * @param id the highest identity in use
     */
    void reserveThrough(CrewTaskId id) {
        nextId = Math.max(nextId, Math.addExact(id.value(), 1L));
    }

    /**
     * @param id a task
     * @return it, while it is live
     */
    public Optional<CrewTask> task(CrewTaskId id) {
        ShipKey ship = owners.get(Objects.requireNonNull(id, "id"));
        return ship == null ? Optional.empty() : Optional.ofNullable(ships.get(ship).tasks.get(id));
    }

    /**
     * @param ship a ship
     * @return its live tasks, in id order
     */
    public List<CrewTask> live(ShipKey ship) {
        ShipBoard board = ships.get(Objects.requireNonNull(ship, "ship"));
        return board == null ? List.of() : List.copyOf(board.tasks.values());
    }

    /**
     * @param ship a ship
     * @return its most recently ended tasks, newest last
     */
    public List<CrewTask> ended(ShipKey ship) {
        ShipBoard board = ships.get(Objects.requireNonNull(ship, "ship"));
        return board == null ? List.of() : List.copyOf(board.ended);
    }

    /**
     * @param ship a ship
     * @return how many live tasks it has
     */
    public int size(ShipKey ship) {
        ShipBoard board = ships.get(Objects.requireNonNull(ship, "ship"));
        return board == null ? 0 : board.tasks.size();
    }

    /**
     * @param ship a ship
     * @param sourceKey a producer's name for some work
     * @return the live task for it
     */
    public Optional<CrewTask> bySource(ShipKey ship, String sourceKey) {
        ShipBoard board = ships.get(Objects.requireNonNull(ship, "ship"));
        if (board == null) {
            return Optional.empty();
        }
        CrewTaskId id = board.bySource.get(Objects.requireNonNull(sourceKey, "sourceKey"));
        return id == null ? Optional.empty() : Optional.ofNullable(board.tasks.get(id));
    }

    /** @return every ship with a board */
    public Set<ShipKey> ships() {
        return Set.copyOf(ships.keySet());
    }

    /**
     * Inserts or replaces a task. A terminal task leaves the board for the ship's ended list.
     *
     * @param next the task as it now is
     */
    void put(CrewTask next) {
        Objects.requireNonNull(next, "next");
        ShipBoard board = ships.computeIfAbsent(next.ship(), ShipBoard::new);
        CrewTask previous = board.tasks.get(next.id());
        if (previous != null) {
            unindex(board, previous);
        } else if (owners.containsKey(next.id())) {
            throw new IllegalStateException(next.id() + " belongs to another ship");
        }
        if (next.state().terminal()) {
            board.tasks.remove(next.id());
            if (next.id().equals(board.bySource.get(next.sourceKey()))) {
                board.bySource.remove(next.sourceKey());
            }
            owners.remove(next.id());
            board.ended.addLast(next);
            while (board.ended.size() > ENDED_PER_SHIP) {
                board.ended.removeFirst();
            }
            return;
        }
        board.tasks.put(next.id(), next);
        board.bySource.put(next.sourceKey(), next.id());
        owners.put(next.id(), next.ship());
        index(board, next);
    }

    /**
     * The open tasks one actor should score for one role: the first {@code perIndex} by priority, by age and by
     * deadline, without repeats, in that order.
     *
     * @param ship the ship
     * @param role the role
     * @param perIndex how many to take from each index
     * @return the candidates
     */
    List<CrewTask> candidates(ShipKey ship, StationRole role, int perIndex) {
        ShipBoard board = ships.get(ship);
        if (board == null) {
            return List.of();
        }
        RoleIndex index = board.open.get(role);
        if (index == null) {
            return List.of();
        }
        LinkedHashSet<CrewTask> picked = new LinkedHashSet<>();
        take(index.byPriority, perIndex, picked);
        take(index.byAge, perIndex, picked);
        take(index.byDeadline, perIndex, picked);
        return List.copyOf(picked);
    }

    /**
     * @param ship a ship
     * @param role a role
     * @return how many tasks of that role are open
     */
    int openCount(ShipKey ship, StationRole role) {
        ShipBoard board = ships.get(ship);
        RoleIndex index = board == null ? null : board.open.get(role);
        return index == null ? 0 : index.byPriority.size();
    }

    /**
     * @param ship a ship
     * @return the tick its longest-waiting open task became open, if it has one
     */
    OptionalLong oldestOpenSince(ShipKey ship) {
        ShipBoard board = ships.get(ship);
        if (board == null) {
            return OptionalLong.empty();
        }
        long oldest = Long.MAX_VALUE;
        for (RoleIndex index : board.open.values()) {
            if (!index.byAge.isEmpty()) {
                oldest = Math.min(oldest, index.byAge.first().openSinceTick());
            }
        }
        return oldest == Long.MAX_VALUE ? OptionalLong.empty() : OptionalLong.of(oldest);
    }

    /**
     * @param tick the tick
     * @return every waiting task whose backoff has run out, in due order
     */
    List<CrewTask> dueRetries(long tick) {
        List<CrewTask> due = new ArrayList<>();
        for (CrewTask task : retries) {
            if (task.notBeforeTick() > tick) {
                break;
            }
            due.add(task);
        }
        return due;
    }

    /**
     * @param tick the tick
     * @return every live task whose deadline has passed, in due order
     */
    List<CrewTask> dueDeadlines(long tick) {
        List<CrewTask> due = new ArrayList<>();
        for (CrewTask task : deadlines) {
            if (task.priority().deadlineTick().orElseThrow() >= tick) {
                break;
            }
            due.add(task);
        }
        return due;
    }

    /**
     * Forgets a ship entirely: it has been destroyed or otherwise retired.
     *
     * @param ship the ship
     * @return how many live tasks it had
     */
    int dropShip(ShipKey ship) {
        ShipBoard board = ships.remove(Objects.requireNonNull(ship, "ship"));
        if (board == null) {
            return 0;
        }
        for (CrewTask task : board.tasks.values()) {
            unindex(board, task);
            owners.remove(task.id());
        }
        return board.tasks.size();
    }

    /**
     * The order the priority index keeps: static score descending, then id.
     *
     * @param task a task
     * @return its static score under this board's policy
     */
    long staticScore(CrewTask task) {
        return (long) policy.urgencyWeight() * task.priority().urgency()
                + (long) policy.consequenceWeight() * task.priority().consequence();
    }

    private void index(ShipBoard board, CrewTask task) {
        if (task.state() == CrewTaskState.OPEN) {
            RoleIndex index = board.open.computeIfAbsent(task.role(), ignored -> new RoleIndex(this));
            index.byPriority.add(task);
            index.byAge.add(task);
            if (task.priority().deadlineTick().isPresent()) {
                index.byDeadline.add(task);
            }
        }
        if (task.state() == CrewTaskState.WAITING_RETRY) {
            retries.add(task);
        }
        if (task.priority().deadlineTick().isPresent()) {
            deadlines.add(task);
        }
    }

    private void unindex(ShipBoard board, CrewTask task) {
        RoleIndex index = board.open.get(task.role());
        if (index != null) {
            index.byPriority.remove(task);
            index.byAge.remove(task);
            if (task.priority().deadlineTick().isPresent()) {
                index.byDeadline.remove(task);
            }
            if (index.byPriority.isEmpty()) {
                board.open.remove(task.role());
            }
        }
        retries.remove(task);
        if (task.priority().deadlineTick().isPresent()) {
            deadlines.remove(task);
        }
    }

    private static void take(TreeSet<CrewTask> index, int count, LinkedHashSet<CrewTask> into) {
        Iterator<CrewTask> tasks = index.iterator();
        for (int taken = 0; taken < count && tasks.hasNext(); taken++) {
            into.add(tasks.next());
        }
    }

    /** One ship's tasks. */
    private static final class ShipBoard {
        final LinkedHashMap<CrewTaskId, CrewTask> tasks = new LinkedHashMap<>();
        final Map<String, CrewTaskId> bySource = new HashMap<>();
        final Map<StationRole, RoleIndex> open = new LinkedHashMap<>();
        final Deque<CrewTask> ended = new ArrayDeque<>();

        ShipBoard(ShipKey ship) {
            Objects.requireNonNull(ship, "ship");
        }
    }

    /** One role's open tasks on one ship, three ways. */
    private static final class RoleIndex {
        final TreeSet<CrewTask> byPriority;
        final TreeSet<CrewTask> byAge = new TreeSet<>(Comparator
                .comparingLong(CrewTask::openSinceTick).thenComparingLong(task -> task.id().value()));
        final TreeSet<CrewTask> byDeadline = new TreeSet<>(Comparator
                .comparingLong((CrewTask task) -> task.priority().deadlineTick().orElseThrow())
                .thenComparingLong(task -> task.id().value()));

        RoleIndex(CrewTaskBoard board) {
            byPriority = new TreeSet<>(Comparator.comparingLong(board::staticScore).reversed()
                    .thenComparingLong(task -> task.id().value()));
        }
    }
}
