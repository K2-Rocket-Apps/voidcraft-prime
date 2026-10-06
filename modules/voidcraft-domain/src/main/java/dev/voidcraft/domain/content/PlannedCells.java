package dev.voidcraft.domain.content;

import dev.voidcraft.model.celestial.CelestialKey;
import dev.voidcraft.model.content.Distribution;
import dev.voidcraft.model.content.SpaceObject;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * A bounded least-recently-used cache of planned cells (ADR-0108 D4).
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

    private List<SpaceObject> lookup(Distribution distribution, int cx, int cz, boolean counted) {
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
     * The hit and miss counters at one moment.
     *
     * @param hits asks answered from the cache
     * @param misses asks that had to plan a cell
     */
    public record Counters(long hits, long misses) {
    }

    /** @return the counters now, to hand back to {@link #restore} */
    public Counters counters() {
        return new Counters(hits, misses);
    }

    /**
     * Put the counters back as they were, for a diagnostic that has to use the counted path.
     *
     * @param counters an earlier {@link #counters()}
     */
    public void restore(Counters counters) {
        this.hits = counters.hits();
        this.misses = counters.misses();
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
