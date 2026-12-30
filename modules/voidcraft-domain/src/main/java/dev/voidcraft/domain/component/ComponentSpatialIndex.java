package dev.voidcraft.domain.component;

import dev.voidcraft.model.component.ComponentKey;
import dev.voidcraft.model.space.BlockCell;
import dev.voidcraft.model.space.BlockRegion;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * A ship-local spatial index over components, hashed by 16-cell cubes.
 *
 * <p>A region query visits occupied cubes that intersect the region, never the region's empty
 * volume and never the whole registry. That is the property that keeps a mega-ship query whose
 * region happens to be large from becoming a block scan. Negative coordinates use
 * {@link Math#floorDiv(int, int)}, so a cell at {@code -1} sits in cube {@code -1}, not cube
 * {@code 0}.
 */
public final class ComponentSpatialIndex {

    /** Cube edge in cells; matches a Minecraft section's X/Z span. */
    public static final int CUBE_EDGE = 16;

    private final Map<Cube, Set<ComponentKey>> keysByCube = new LinkedHashMap<>();
    private final Map<ComponentKey, BlockCell> cellByKey = new LinkedHashMap<>();
    /**
     * The keys at each occupied cell, in the order they were last put there: one {@link ComponentKey}, or an
     * {@code ArrayList} of them when a cell holds more than one. A one-cell query (a breaker reading its own block
     * every few ticks) reads this instead of every key of the cell's cube. Within a cube, the keys at one cell keep
     * the cube's own order, since both move a re-put key to the end, so the answer is the cube scan's.
     */
    private final Map<BlockCell, Object> keysByCell = new HashMap<>();
    /** How many indexed keys queries have read, for the test that a one-cell query reads only its cell. */
    private long keysRead;

    /**
     * Indexes a component at a cell. A key already present is moved.
     *
     * @param key the component
     * @param cell the ship-local cell
     */
    public void put(ComponentKey key, BlockCell cell) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(cell, "cell");
        BlockCell previous = cellByKey.put(key, cell);
        if (previous != null) {
            removeFromCube(key, previous);
            removeFromCell(key, previous);
        }
        keysByCube.computeIfAbsent(Cube.of(cell), ignored -> new LinkedHashSet<>()).add(key);
        addToCell(key, cell);
    }

    /**
     * Drops a component from the index. Unknown keys are ignored.
     *
     * @param key the component
     */
    public void remove(ComponentKey key) {
        Objects.requireNonNull(key, "key");
        BlockCell cell = cellByKey.remove(key);
        if (cell != null) {
            removeFromCube(key, cell);
            removeFromCell(key, cell);
        }
    }

    /**
     * Components whose cells fall inside the inclusive region, in insertion order within each cube.
     *
     * <p>When the region's cube span is smaller than the occupied-cube count, cubes are probed by
     * coordinate so distant occupied cubes are not visited. When the region is large, occupied
     * cubes are scanned and non-intersecting ones skipped, so the region's empty volume is not
     * walked. Either way the empty volume and other ships are never scanned.
     *
     * @param region the query region
     * @return matching keys; never null
     */
    public List<ComponentKey> inRegion(BlockRegion region) {
        return inRegion(region, Integer.MAX_VALUE);
    }

    /**
     * Components whose cells fall inside the inclusive region, stopping after {@code maxMatches}
     * plus one so a caller can tell the bound was exceeded without collecting the rest.
     *
     * @param region the query region
     * @param maxMatches the maximum number of matches the caller will accept
     * @return matching keys, possibly one longer than {@code maxMatches}
     */
    public List<ComponentKey> inRegion(BlockRegion region, int maxMatches) {
        Objects.requireNonNull(region, "region");
        if (maxMatches < 1) {
            throw new IllegalArgumentException("maxMatches must be at least 1, got " + maxMatches);
        }
        List<ComponentKey> found = new ArrayList<>();
        if (region.min().equals(region.max())) {
            collectFromCell(region.min(), maxMatches, found);
            return found;
        }
        long regionCubes = cubeSpan(region);
        if (regionCubes <= keysByCube.size()) {
            collectByProbingCubes(region, maxMatches, found);
        } else {
            collectByScanningOccupied(region, maxMatches, found);
        }
        return found;
    }

    private void collectByProbingCubes(BlockRegion region, int maxMatches, List<ComponentKey> found) {
        int minCx = Math.floorDiv(region.min().x(), CUBE_EDGE);
        int maxCx = Math.floorDiv(region.max().x(), CUBE_EDGE);
        int minCy = Math.floorDiv(region.min().y(), CUBE_EDGE);
        int maxCy = Math.floorDiv(region.max().y(), CUBE_EDGE);
        int minCz = Math.floorDiv(region.min().z(), CUBE_EDGE);
        int maxCz = Math.floorDiv(region.max().z(), CUBE_EDGE);
        for (int cx = minCx; cx <= maxCx; cx++) {
            for (int cy = minCy; cy <= maxCy; cy++) {
                for (int cz = minCz; cz <= maxCz; cz++) {
                    Set<ComponentKey> keys = keysByCube.get(new Cube(cx, cy, cz));
                    if (keys == null) {
                        continue;
                    }
                    if (collectFromCube(keys, region, maxMatches, found)) {
                        return;
                    }
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void collectFromCell(BlockCell cell, int maxMatches, List<ComponentKey> found) {
        Object at = keysByCell.get(cell);
        if (at instanceof ComponentKey key) {
            keysRead++;
            found.add(key);
        } else if (at != null) {
            for (ComponentKey key : (List<ComponentKey>) at) {
                keysRead++;
                found.add(key);
                if (found.size() > maxMatches) {
                    return;
                }
            }
        }
    }

    @SuppressWarnings("unchecked")
    private void addToCell(ComponentKey key, BlockCell cell) {
        Object at = keysByCell.get(cell);
        if (at == null) {
            keysByCell.put(cell, key);
        } else if (at instanceof ComponentKey only) {
            List<ComponentKey> keys = new ArrayList<>(2);
            keys.add(only);
            keys.add(key);
            keysByCell.put(cell, keys);
        } else {
            ((List<ComponentKey>) at).add(key);
        }
    }

    @SuppressWarnings("unchecked")
    private void removeFromCell(ComponentKey key, BlockCell cell) {
        Object at = keysByCell.get(cell);
        if (key.equals(at)) {
            keysByCell.remove(cell);
        } else if (at instanceof List<?>) {
            List<ComponentKey> keys = (List<ComponentKey>) at;
            keys.remove(key);
            if (keys.size() == 1) {
                keysByCell.put(cell, keys.get(0));
            }
        }
    }

    private void collectByScanningOccupied(
            BlockRegion region, int maxMatches, List<ComponentKey> found) {
        for (Map.Entry<Cube, Set<ComponentKey>> entry : keysByCube.entrySet()) {
            if (!entry.getKey().intersects(region)) {
                continue;
            }
            if (collectFromCube(entry.getValue(), region, maxMatches, found)) {
                return;
            }
        }
    }

    private boolean collectFromCube(
            Set<ComponentKey> keys, BlockRegion region, int maxMatches, List<ComponentKey> found) {
        for (ComponentKey key : keys) {
            keysRead++;
            BlockCell cell = cellByKey.get(key);
            if (cell != null && region.contains(cell)) {
                found.add(key);
                if (found.size() > maxMatches) {
                    return true;
                }
            }
        }
        return false;
    }

    private static long cubeSpan(BlockRegion region) {
        long sx = cubeAxis(region.min().x(), region.max().x());
        long sy = cubeAxis(region.min().y(), region.max().y());
        long sz = cubeAxis(region.min().z(), region.max().z());
        try {
            return Math.multiplyExact(Math.multiplyExact(sx, sy), sz);
        } catch (ArithmeticException overflow) {
            return Long.MAX_VALUE;
        }
    }

    private static long cubeAxis(int min, int max) {
        return (long) Math.floorDiv(max, CUBE_EDGE) - Math.floorDiv(min, CUBE_EDGE) + 1L;
    }

    /**
     * The number of indexed components.
     *
     * @return the live count
     */
    public int size() {
        return cellByKey.size();
    }

    long keysRead() {
        return keysRead;
    }

    private void removeFromCube(ComponentKey key, BlockCell cell) {
        Cube cube = Cube.of(cell);
        Set<ComponentKey> keys = keysByCube.get(cube);
        if (keys == null) {
            return;
        }
        keys.remove(key);
        if (keys.isEmpty()) {
            keysByCube.remove(cube);
        }
    }

    /**
     * One 16-cell cube of ship-local block space.
     *
     * @param x the cube index along x
     * @param y the cube index along y
     * @param z the cube index along z
     */
    public record Cube(int x, int y, int z) {

        /**
         * The cube that contains a cell.
         *
         * @param cell the cell
         * @return the cube
         */
        public static Cube of(BlockCell cell) {
            return new Cube(
                    Math.floorDiv(cell.x(), CUBE_EDGE),
                    Math.floorDiv(cell.y(), CUBE_EDGE),
                    Math.floorDiv(cell.z(), CUBE_EDGE));
        }

        /**
         * Whether this cube overlaps an inclusive block region.
         *
         * @param region the region
         * @return true when at least one cell of the cube could fall inside the region
         */
        public boolean intersects(BlockRegion region) {
            int minX = x * CUBE_EDGE;
            int minY = y * CUBE_EDGE;
            int minZ = z * CUBE_EDGE;
            int maxX = minX + CUBE_EDGE - 1;
            int maxY = minY + CUBE_EDGE - 1;
            int maxZ = minZ + CUBE_EDGE - 1;
            return minX <= region.max().x() && maxX >= region.min().x()
                    && minY <= region.max().y() && maxY >= region.min().y()
                    && minZ <= region.max().z() && maxZ >= region.min().z();
        }
    }
}
