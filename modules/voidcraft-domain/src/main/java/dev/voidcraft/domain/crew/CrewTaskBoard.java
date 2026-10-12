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
import java.util.HashSet;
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
import java.util.function.Predicate;

/**
 * Every ship's live crew tasks, indexed so that no planning step scans a board (ADR-0112 D9).
 *
 * <p>Open tasks are indexed per {@code (ship, role)} three ways: by their static priority, by how long they
 * have waited, and by deadline. A planning actor takes the first few it could do from each, so the best-priority
 * work, the most-starved work and the most-pressing work are always among its candidates whatever the board holds.
 * An open task nobody could take as it stands — cut off, or work no role policy has an action for — is
 * <em>parked</em> instead: kept, listed and explained, but out of the three indexes, so a run of them can never
 * hide work an actor could do behind it. Two server-wide indexes, by retry time and by deadline, make the
 * per-tick upkeep cost proportional to what is due rather than to what exists.
 *
 * <p>Tasks are immutable records and every index orders them by their own fields, so a task is always taken out
 * of its indexes before it is replaced and put back after; {@link #put} is the only way in.
 */
public final class CrewTaskBoard {

    /** How many ended tasks each ship keeps for diagnostics. */
    public static final int ENDED_PER_SHIP = 16;

    private final CrewPolicy policy;
    private final Predicate<CrewTask> offerable;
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
        this(policy, task -> true);
    }

    /**
     * @param policy the scheduling policy, whose weights order the priority index
     * @param offerable whether an open task could be taken by somebody as it stands; a function of the task's own
     *     fields only, so a task is always indexed and unindexed alike
     */
    public CrewTaskBoard(CrewPolicy policy, Predicate<CrewTask> offerable) {
        this.policy = Objects.requireNonNull(policy, "policy");
        this.offerable = Objects.requireNonNull(offerable, "offerable");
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

    /** @param next an identity no lower than which will be minted */
    void reserveFrom(long next) {
        nextId = Math.max(nextId, next);
    }

    /** @return the identity {@link #mint} gives next */
    long nextId() {
        return nextId;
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
     * The open tasks one actor should score for one role: the first {@code perIndex} it could take by priority, by
     * age and by deadline, without repeats, in that order. Each index is walked at most {@code scanPerIndex} deep,
     * so a run of tasks this actor cannot take (a tool it lacks) is passed over rather than hiding the rest, and the
     * walk stays bounded.
     *
     * @param ship the ship
     * @param role the role
     * @param perIndex how many to take from each index
     * @param scanPerIndex how deep to walk each index
     * @param takeable whether this actor could take a task; told about each distinct task once
     * @return the candidates
     */
    List<CrewTask> candidates(ShipKey ship, StationRole role, int perIndex, int scanPerIndex,
            Predicate<CrewTask> takeable) {
        ShipBoard board = ships.get(ship);
        if (board == null) {
            return List.of();
        }
        RoleIndex index = board.open.get(role);
        if (index == null) {
            return List.of();
        }
        LinkedHashSet<CrewTask> picked = new LinkedHashSet<>();
        Set<CrewTaskId> seen = new HashSet<>();
        take(index.byPriority, perIndex, scanPerIndex, takeable, seen, picked);
        take(index.byAge, perIndex, scanPerIndex, takeable, seen, picked);
        take(index.byDeadline, perIndex, scanPerIndex, takeable, seen, picked);
        return List.copyOf(picked);
    }

    /**
     * @param ship a ship
     * @param role a role
     * @param limit the most to list
     * @return the first of that role's parked tasks, longest waiting first
     */
    List<CrewTask> parked(ShipKey ship, StationRole role, int limit) {
        ShipBoard board = ships.get(ship);
        TreeSet<CrewTask> held = board == null ? null : board.parked.get(role);
        if (held == null) {
            return List.of();
        }
        List<CrewTask> first = new ArrayList<>();
        for (CrewTask task : held) {
            if (first.size() >= limit) {
                break;
            }
            first.add(task);
        }
        return first;
    }

    /**
     * @param ship a ship
     * @param role a role
     * @return how many of that role's open tasks are parked
     */
    int parkedCount(ShipKey ship, StationRole role) {
        ShipBoard board = ships.get(ship);
        TreeSet<CrewTask> held = board == null ? null : board.parked.get(role);
        return held == null ? 0 : held.size();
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
        for (TreeSet<CrewTask> held : board.parked.values()) {
            if (!held.isEmpty()) {
                oldest = Math.min(oldest, held.first().openSinceTick());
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
        if (task.state() == CrewTaskState.OPEN && !offerable.test(task)) {
            board.parked.computeIfAbsent(task.role(), ignored -> new TreeSet<>(BY_WAIT)).add(task);
        } else if (task.state() == CrewTaskState.OPEN) {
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
        TreeSet<CrewTask> held = board.parked.get(task.role());
        if (held != null && held.remove(task) && held.isEmpty()) {
            board.parked.remove(task.role());
        }
        retries.remove(task);
        if (task.priority().deadlineTick().isPresent()) {
            deadlines.remove(task);
        }
    }

    private static void take(TreeSet<CrewTask> index, int count, int scan, Predicate<CrewTask> takeable,
            Set<CrewTaskId> seen, LinkedHashSet<CrewTask> into) {
        Iterator<CrewTask> tasks = index.iterator();
        int taken = 0;
        for (int walked = 0; taken < count && walked < scan && tasks.hasNext(); walked++) {
            CrewTask task = tasks.next();
            if (into.contains(task)) {
                taken++;
            } else if (seen.add(task.id()) && takeable.test(task)) {
                into.add(task);
                taken++;
            }
        }
    }

    private static final Comparator<CrewTask> BY_WAIT = Comparator.comparingLong(CrewTask::openSinceTick)
            .thenComparingLong(task -> task.id().value());

    /** One ship's tasks. */
    private static final class ShipBoard {
        final LinkedHashMap<CrewTaskId, CrewTask> tasks = new LinkedHashMap<>();
        final Map<String, CrewTaskId> bySource = new HashMap<>();
        final Map<StationRole, RoleIndex> open = new LinkedHashMap<>();
        final Map<StationRole, TreeSet<CrewTask>> parked = new LinkedHashMap<>();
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
