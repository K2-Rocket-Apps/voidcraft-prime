package dev.voidcraft.domain.projectile;

import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * A world-space spatial index over live projectiles within one dimension, hashed by 32-metre
 * cubes.
 *
 * <p>Mirrors {@code dev.voidcraft.domain.component.ComponentSpatialIndex} in shape and discipline:
 * two maps (cube to keys, key to point), a probe-vs-scan choice for queries depending on which side
 * is cheaper, and negative coordinates using {@link Math#floorDiv(long, long)} so they hash into
 * their own cube rather than cube zero. It differs where the domains differ: components are keyed
 * by integer {@code BlockCell} in ship-local space; this indexes continuous {@link WorldPoint}
 * coordinates in world space, so a coarse cube-bucket match is only ever a candidate — every
 * candidate is re-checked against the caller's radius with {@link WorldPoint#distanceTo(WorldPoint)}
 * before it is accepted, because a point can sit in a neighbouring cube yet still be within radius,
 * or share a cube with the query centre yet be farther away than the radius allows.
 */
public final class ProjectileSpatialIndex {

    /**
     * Cube edge in metres. 32m keeps candidate counts small for both close-in point-defense queries
     * (tens of metres) and longer guided-weapon lock radii (hundreds of metres), without needing a
     * different bucket size per query. It does not need to match {@code ComponentSpatialIndex}'s
     * 16-cell cube edge: that constant is tuned to a Minecraft section's block span, a concept that
     * does not apply to continuous world-space metres.
     */
    public static final int CUBE_EDGE_METRES = 32;

    private final Map<Cube, Set<ProjectileKey>> keysByCube = new LinkedHashMap<>();
    private final Map<ProjectileKey, WorldPoint> pointByKey = new LinkedHashMap<>();

    /**
     * Indexes a projectile at a position. A key already present is moved.
     *
     * @param key the projectile
     * @param position the world position
     */
    public void put(ProjectileKey key, WorldPoint position) {
        Objects.requireNonNull(key, "key");
        Objects.requireNonNull(position, "position");
        WorldPoint previous = pointByKey.put(key, position);
        if (previous != null) {
            removeFromCube(key, previous);
        }
        keysByCube.computeIfAbsent(Cube.of(position), ignored -> new LinkedHashSet<>()).add(key);
    }

    /**
     * Drops a projectile from the index. Unknown keys are ignored.
     *
     * @param key the projectile
     */
    public void remove(ProjectileKey key) {
        Objects.requireNonNull(key, "key");
        WorldPoint position = pointByKey.remove(key);
        if (position != null) {
            removeFromCube(key, position);
        }
    }

    /**
     * The number of indexed projectiles.
     *
     * @return the live count
     */
    public int size() {
        return pointByKey.size();
    }

    /**
     * Projectiles within {@code radiusMetres} of {@code centre}, nearest-cube candidates only, each
     * re-verified by true Euclidean distance.
     *
     * <p>When the query's cube-bounding-box span is smaller than the occupied-cube count, cubes are
     * probed by coordinate so distant occupied cubes are not visited. When the query volume is
     * large, occupied cubes are scanned and non-intersecting ones skipped, so empty space is not
     * walked. Either way, a coarse cube match is only a candidate: every candidate's true distance to
     * {@code centre} is checked with {@link WorldPoint#distanceTo(WorldPoint)}, and only candidates
     * at or inside {@code radiusMetres} are kept.
     *
     * <p><b>Truncation.</b> This method caps its own result at {@code maxMatches}: once that many
     * matches have been found, collection stops and exactly {@code maxMatches} keys are returned,
     * even if further occupied cubes hold more matches. Unlike {@code ComponentSpatialIndex.inRegion}
     * (which returns one match past its bound so a wrapping caller can detect truncation), this
     * method's cap is a hard truncation with no such signal — a caller that must refuse rather than
     * silently truncate (see {@link ProjectileRegistry#nearWorldPoint}) needs to ask for
     * {@code maxMatches + 1} itself and treat a full-length result as "more may exist".
     *
     * @param centre the query centre
     * @param radiusMetres the inclusive radius, at least zero
     * @param maxMatches the maximum number of keys to return, at least one
     * @return matching keys, capped at {@code maxMatches}; never null
     */
    public List<ProjectileKey> nearWorldPoint(WorldPoint centre, double radiusMetres, int maxMatches) {
        Objects.requireNonNull(centre, "centre");
        if (radiusMetres < 0) {
            throw new IllegalArgumentException("radiusMetres must not be negative, got " + radiusMetres);
        }
        if (maxMatches < 1) {
            throw new IllegalArgumentException("maxMatches must be at least 1, got " + maxMatches);
        }
        List<ProjectileKey> found = new ArrayList<>();
        long candidateCubes = cubeSpan(centre, radiusMetres);
        if (candidateCubes <= keysByCube.size()) {
            collectByProbingCubes(centre, radiusMetres, maxMatches, found);
        } else {
            collectByScanningOccupied(centre, radiusMetres, maxMatches, found);
        }
        return found;
    }

    private void collectByProbingCubes(
            WorldPoint centre, double radiusMetres, int maxMatches, List<ProjectileKey> found) {
        long minCx = cubeAxis(centre.x() - radiusMetres);
        long maxCx = cubeAxis(centre.x() + radiusMetres);
        long minCy = cubeAxis(centre.y() - radiusMetres);
        long maxCy = cubeAxis(centre.y() + radiusMetres);
        long minCz = cubeAxis(centre.z() - radiusMetres);
        long maxCz = cubeAxis(centre.z() + radiusMetres);
        for (long cx = minCx; cx <= maxCx; cx++) {
            for (long cy = minCy; cy <= maxCy; cy++) {
                for (long cz = minCz; cz <= maxCz; cz++) {
                    Set<ProjectileKey> keys = keysByCube.get(new Cube(cx, cy, cz));
                    if (keys == null) {
                        continue;
                    }
                    if (collectFromCube(keys, centre, radiusMetres, maxMatches, found)) {
                        return;
                    }
                }
            }
        }
    }

    private void collectByScanningOccupied(
            WorldPoint centre, double radiusMetres, int maxMatches, List<ProjectileKey> found) {
        double minX = centre.x() - radiusMetres;
        double maxX = centre.x() + radiusMetres;
        double minY = centre.y() - radiusMetres;
        double maxY = centre.y() + radiusMetres;
        double minZ = centre.z() - radiusMetres;
        double maxZ = centre.z() + radiusMetres;
        for (Map.Entry<Cube, Set<ProjectileKey>> entry : keysByCube.entrySet()) {
            if (!entry.getKey().intersectsBounds(minX, maxX, minY, maxY, minZ, maxZ)) {
                continue;
            }
            if (collectFromCube(entry.getValue(), centre, radiusMetres, maxMatches, found)) {
                return;
            }
        }
    }

    /**
     * @return true once {@code found} has reached {@code maxMatches}, signalling the caller to stop
     *     visiting further cubes
     */
    private boolean collectFromCube(
            Set<ProjectileKey> keys,
            WorldPoint centre,
            double radiusMetres,
            int maxMatches,
            List<ProjectileKey> found) {
        for (ProjectileKey key : keys) {
            WorldPoint point = pointByKey.get(key);
            if (point != null && point.distanceTo(centre) <= radiusMetres) {
                found.add(key);
                if (found.size() == maxMatches) {
                    return true;
                }
            }
        }
        return false;
    }

    private static long cubeSpan(WorldPoint centre, double radiusMetres) {
        long sx = axisSpan(centre.x(), radiusMetres);
        long sy = axisSpan(centre.y(), radiusMetres);
        long sz = axisSpan(centre.z(), radiusMetres);
        try {
            return Math.multiplyExact(Math.multiplyExact(sx, sy), sz);
        } catch (ArithmeticException overflow) {
            return Long.MAX_VALUE;
        }
    }

    private static long axisSpan(double centre, double radiusMetres) {
        return cubeAxis(centre + radiusMetres) - cubeAxis(centre - radiusMetres) + 1L;
    }

    private static long cubeAxis(double coordinate) {
        return Math.floorDiv((long) Math.floor(coordinate), (long) CUBE_EDGE_METRES);
    }

    private void removeFromCube(ProjectileKey key, WorldPoint position) {
        Cube cube = Cube.of(position);
        Set<ProjectileKey> keys = keysByCube.get(cube);
        if (keys == null) {
            return;
        }
        keys.remove(key);
        if (keys.isEmpty()) {
            keysByCube.remove(cube);
        }
    }

    /**
     * One 32-metre cube of world space.
     *
     * @param x the cube index along x
     * @param y the cube index along y
     * @param z the cube index along z
     */
    public record Cube(long x, long y, long z) {

        /**
         * The cube that contains a world point.
         *
         * @param position the world position
         * @return the cube
         */
        public static Cube of(WorldPoint position) {
            return new Cube(
                    Math.floorDiv((long) Math.floor(position.x()), (long) CUBE_EDGE_METRES),
                    Math.floorDiv((long) Math.floor(position.y()), (long) CUBE_EDGE_METRES),
                    Math.floorDiv((long) Math.floor(position.z()), (long) CUBE_EDGE_METRES));
        }

        /**
         * Whether this cube's world-space extent overlaps an axis-aligned bounding box.
         *
         * @param minX the box's minimum x
         * @param maxX the box's maximum x
         * @param minY the box's minimum y
         * @param maxY the box's maximum y
         * @param minZ the box's minimum z
         * @param maxZ the box's maximum z
         * @return true when the cube and the box share any volume
         */
        public boolean intersectsBounds(
                double minX, double maxX, double minY, double maxY, double minZ, double maxZ) {
            double cubeMinX = x * (double) CUBE_EDGE_METRES;
            double cubeMinY = y * (double) CUBE_EDGE_METRES;
            double cubeMinZ = z * (double) CUBE_EDGE_METRES;
            double cubeMaxX = cubeMinX + CUBE_EDGE_METRES;
            double cubeMaxY = cubeMinY + CUBE_EDGE_METRES;
            double cubeMaxZ = cubeMinZ + CUBE_EDGE_METRES;
            return cubeMinX <= maxX && cubeMaxX >= minX
                    && cubeMinY <= maxY && cubeMaxY >= minY
                    && cubeMinZ <= maxZ && cubeMaxZ >= minZ;
        }
    }
}
