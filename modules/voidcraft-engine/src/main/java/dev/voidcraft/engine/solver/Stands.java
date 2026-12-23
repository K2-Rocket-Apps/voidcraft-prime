package dev.voidcraft.engine.solver;

import dev.voidcraft.engine.body.BodyId;
import dev.voidcraft.engine.event.Change;
import dev.voidcraft.model.space.BlockCell;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

/**
 * The ground cells each body stands on. A body stands on a cell from the first step in which it bears her up until she
 * has been off it for a while, or until the cell is gone. So a ship that settles is told of each cell once.
 */
final class Stands {

    /** For each body the cells, each with the steps since the body last touched it. */
    private final Map<BodyId, Map<BlockCell, Integer>> under = new TreeMap<>();

    void forget(BodyId body) {
        under.remove(body);
    }

    /** The cells a body stands on, each with the steps since it last touched it. */
    SortedMap<BlockCell, Integer> of(BodyId body) {
        SortedMap<BlockCell, Integer> cells = new TreeMap<>(GroupStep.BY_CELL);
        cells.putAll(under.getOrDefault(body, Map.of()));
        return cells;
    }

    void put(BodyId body, BlockCell cell, int since) {
        under.computeIfAbsent(body, missing -> new HashMap<>()).put(cell, since);
    }

    /** The bodies that stand on one of these cells, in the order of their numbers. */
    List<BodyId> on(Collection<BlockCell> cells) {
        List<BodyId> bodies = new ArrayList<>();
        under.forEach((body, stood) -> {
            if (cells.stream().anyMatch(stood::containsKey)) {
                bodies.add(body);
            }
        });
        return bodies;
    }

    /** Reads the ground that {@link #step} will need, so that nothing can fail there. */
    void look(BodyId body, Set<BlockCell> touched, GroundCells ground) {
        touched.forEach(ground::there);
        under.getOrDefault(body, Map.of()).keySet().forEach(ground::there);
    }

    /**
     * Takes over what a step found out.
     *
     * @param touched the cells that bore a body up in this step
     * @param ground  the ground after the step
     */
    void step(long step, BodyId body, Set<BlockCell> touched, GroundCells ground, List<Change> changes) {
        if (touched.isEmpty() && !under.containsKey(body)) {
            return;
        }
        Map<BlockCell, Integer> stood = under.computeIfAbsent(body, missing -> new HashMap<>());
        for (BlockCell cell : touched) {
            if (ground.there(cell) && stood.put(cell, 0) == null) {
                changes.add(new Change.OnGround(step, body, cell));
            }
        }
        for (BlockCell cell : List.copyOf(stood.keySet())) {
            int since = touched.contains(cell) ? 0 : stood.get(cell) + 1;
            if (since > LiveContact.APART || !ground.there(cell)) {
                stood.remove(cell);
                changes.add(new Change.OffGround(step, body, cell));
            } else {
                stood.put(cell, since);
            }
        }
        if (stood.isEmpty()) {
            under.remove(body);
        }
    }
}
