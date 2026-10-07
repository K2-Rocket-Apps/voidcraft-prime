package dev.voidcraft.domain.content;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.Distribution;
import dev.voidcraft.model.content.SpaceObject;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * A bounded least-recently-used cache of planned cells (ADR-0109 D4).
 *
 * <p>Planning a cell is cheap and pure, so this is not a store: an evicted cell is recomputed
 * identically. The bound is what keeps per-observer interest independent of how much content exists,
 * and the hit and miss counters are what diagnostics report.
 *
 * <p>Thread ownership: the server game thread, like the interest layer that uses it.
 */
public final class PlannedCells {

    private record CellKey(CelestialKey distribution, int cx, int cz) {
    }

    private final ObjectPlanner planner;
    private final int capacity;
    private final Map<CellKey, List<SpaceObject>> cells;
    private long hits;
    private long misses;
    private int quietDepth;

    /**
     * @param planner the planner whose cells are cached
     * @param capacity the most cells held; at least one
     */
    public PlannedCells(ObjectPlanner planner, int capacity) {
        this.planner = Objects.requireNonNull(planner, "planner");
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be at least 1, got " + capacity);
        }
        this.capacity = capacity;
        this.cells = new LinkedHashMap<>(16, 0.75f, true) {
            private static final long serialVersionUID = 1L;

            @Override
            protected boolean removeEldestEntry(Map.Entry<CellKey, List<SpaceObject>> eldest) {
                return size() > PlannedCells.this.capacity;
            }
        };
    }

    /**
     * One cell's objects, planned now or remembered.
     *
     * @param distribution the distribution
     * @param cx the cell's index on the x axis
     * @param cz the cell's index on the z axis
     * @return the objects in ascending slot order
     */
    public List<SpaceObject> cell(Distribution distribution, int cx, int cz) {
        return lookup(distribution, cx, cz, true);
    }

    /**
     * One cell's objects like {@link #cell}, without counting the ask and without remembering a cell it
     * had to plan, so a diagnostic can read the cache without changing any number it reports: not the hits
     * and misses, and not how many cells are held. Planning a cell is cheap and pure, so a diagnostic that
     * misses simply plans it again.
     *
     * @param distribution the distribution
     * @param cx the cell's index on the x axis
     * @param cz the cell's index on the z axis
     * @return the objects in ascending slot order
     */
    public List<SpaceObject> cellQuietly(Distribution distribution, int cx, int cz) {
        return lookup(distribution, cx, cz, false);
    }

    private List<SpaceObject> lookup(Distribution distribution, int cx, int cz, boolean asked) {
        boolean counted = asked && quietDepth == 0;
        CellKey key = new CellKey(distribution.key(), cx, cz);
        List<SpaceObject> known = cells.get(key);
        if (known != null) {
            if (counted) {
                hits++;
            }
            return known;
        }
        List<SpaceObject> planned = planner.planCell(distribution, cx, cz);
        if (counted) {
            misses++;
            cells.put(key, planned);
        }
        return planned;
    }

    /**
     * Run a diagnostic with this cache silent: inside {@code body}, every ask, through {@link #cell} too,
     * is neither counted nor remembered, so looking at the cache changes nothing it reports. Planning a
     * cell is cheap and pure, so an ask that misses simply plans it again. The scope ends when the body
     * does, normally or not.
     *
     * @param body what to run, which may use the cache however it likes
     * @param <T> what it returns
     * @return what {@code body} returned
     */
    public <T> T quietly(Supplier<T> body) {
        quietDepth++;
        try {
            return body.get();
        } finally {
            quietDepth--;
        }
    }

    /** @return how many asks were answered from the cache */
    public long hits() {
        return hits;
    }

    /** @return how many asks had to plan a cell */
    public long misses() {
        return misses;
    }

    /** @return how many cells are held now */
    public int size() {
        return cells.size();
    }

    /** @return the most cells that will ever be held */
    public int capacity() {
        return capacity;
    }
}
