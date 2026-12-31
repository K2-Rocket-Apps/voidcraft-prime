package dev.voidcraft.model.hull;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * A bounded edit history per ship. The only section storage is the current view. Readers get the final
 * sections, including lighting-only changes, and all intermediate cell edits in application order.
 */
public final class HullChanges {

    public enum Status {
        COMPLETE,
        READ_AGAIN
    }

    public record Result(Status status, int toVersion, Map<Integer, FrozenSection> sections, Set<Integer> removed,
            List<CellChange> cells) {

        public Result {
            sections = Map.copyOf(sections);
            removed = Set.copyOf(removed);
            cells = List.copyOf(cells);
        }
    }

    private record Revision(int from, Set<Integer> changed, List<CellChange> cells) {
    }

    private static final class History {
        final ArrayDeque<Revision> revisions = new ArrayDeque<>();
        HullView current;

        History(HullView view) {
            current = view;
        }
    }

    private final Map<ShipId, History> ships = new HashMap<>();
    private final int limit;

    public HullChanges(int limit) {
        if (limit <= 0) {
            throw new IllegalArgumentException("empty history");
        }
        this.limit = limit;
    }

    /** Start from the saved version. A load cannot join two sessions' edit streams. */
    public synchronized void install(HullView initial) {
        if (ships.putIfAbsent(initial.ship(), new History(initial)) != null) {
            throw new IllegalStateException("ship already loaded");
        }
    }

    public synchronized void remove(ShipId ship) {
        ships.remove(ship);
    }

    public synchronized Optional<HullView> current(ShipId ship) {
        History history = ships.get(ship);
        return history == null ? Optional.empty() : Optional.of(history.current);
    }

    public synchronized void publish(HullView next, List<CellChange> edits) {
        History history = ships.get(next.ship());
        if (history == null) {
            throw new IllegalStateException("ship is not loaded");
        }
        HullView old = history.current;
        if (next.number() != old.number() || next.incarnation() != old.incarnation()
                || next.hullVersion() != (long) old.hullVersion() + 1 || next.shapeVersion() < old.shapeVersion()) {
            throw new IllegalArgumentException("non-contiguous hull update");
        }
        Set<Integer> changed = new HashSet<>();
        old.sections().forEach((i, section) -> {
            if (next.sections().get(i) != section) {
                changed.add(i);
            }
        });
        for (int i : next.sections().keySet()) {
            if (!old.sections().containsKey(i)) {
                changed.add(i);
            }
        }
        history.revisions.addLast(new Revision(old.hullVersion(), changed, List.copyOf(edits)));
        if (history.revisions.size() > limit) {
            history.revisions.removeFirst();
        }
        history.current = next;
    }

    public synchronized Result since(ShipId ship, int version) {
        History history = ships.get(ship);
        int latest = history == null ? -1 : history.current.hullVersion();
        if (history == null || version > latest || version < latest - history.revisions.size()) {
            return new Result(Status.READ_AGAIN, latest, Map.of(), Set.of(), List.of());
        }
        Set<Integer> changed = new HashSet<>();
        List<CellChange> cells = new ArrayList<>();
        for (Revision revision : history.revisions) {
            if (revision.from >= version) {
                changed.addAll(revision.changed);
                cells.addAll(revision.cells);
            }
        }
        Map<Integer, FrozenSection> sections = new HashMap<>();
        Set<Integer> removed = new HashSet<>();
        for (int number : changed) {
            FrozenSection section = history.current.sections().get(number);
            if (section != null) {
                sections.put(number, section);
            } else {
                removed.add(number);
            }
        }
        return new Result(Status.COMPLETE, latest, sections, removed, cells);
    }
}
