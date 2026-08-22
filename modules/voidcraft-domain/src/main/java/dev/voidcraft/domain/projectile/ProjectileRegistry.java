package dev.voidcraft.domain.projectile;

import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.projectile.ProjectileState;
import dev.voidcraft.model.ship.ShipKey;
import dev.voidcraft.model.space.DimensionKey;
import dev.voidcraft.model.space.WorldPoint;
import dev.voidcraft.model.thread.CalledOn;
import dev.voidcraft.model.thread.ThreadRole;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * The authoritative live set of world-space projectiles, indexed by identity, by a per-dimension
 * {@link ProjectileSpatialIndex}, and by owning ship.
 *
 * <p>Bounded server-wide across every dimension combined: {@link #spawn} refuses once the live
 * count reaches the declared capacity, rather than growing without limit. A {@link ProjectileState}
 * carries no {@link DimensionKey} of its own (Task 1's design keeps it world-space but
 * dimension-agnostic), so every call that must place a projectile in space names the dimension
 * explicitly.
 *
 * <p>Not thread-safe, matching {@code dev.voidcraft.domain.component.ComponentRegistry}'s
 * discipline of a single authoritative owner. The {@link CalledOn} below is that discipline made
 * explicit rather than left to this sentence: every writer ({@code LauncherSystem},
 * {@code ProjectileSystem}, {@code PointDefenseSystem}) is itself game-thread confined.
 */
@CalledOn(ThreadRole.GAME)
public final class ProjectileRegistry {

    /**
     * Default server-wide cap on live projectiles across every dimension combined. Comfortably above
     * what a single large engagement plausibly needs, and small enough that an unbounded leak is
     * still caught well short of memory pressure.
     */
    public static final int DEFAULT_CAPACITY = 2048;

    private final int capacity;
    private final Map<ProjectileKey, ProjectileState> byId = new LinkedHashMap<>();
    private final Map<ProjectileKey, DimensionKey> dimensionByKey = new LinkedHashMap<>();
    private final Map<DimensionKey, LinkedHashSet<ProjectileKey>> byDimension = new LinkedHashMap<>();
    private final Map<DimensionKey, ProjectileSpatialIndex> spatialByDimension = new LinkedHashMap<>();
    private final Map<ShipKey, LinkedHashSet<ProjectileKey>> byShip = new LinkedHashMap<>();

    /** A registry bounded at {@link #DEFAULT_CAPACITY}. */
    public ProjectileRegistry() {
        this(DEFAULT_CAPACITY);
    }

    /**
     * @param capacity the server-wide cap on live projectiles across every dimension combined; must
     *     be positive
     */
    public ProjectileRegistry(int capacity) {
        if (capacity < 1) {
            throw new IllegalArgumentException("capacity must be at least 1, got " + capacity);
        }
        this.capacity = capacity;
    }

    /**
     * Adds a newly launched projectile.
     *
     * @param dimension the dimension {@code state.position()} is expressed in
     * @param state the projectile's initial live state
     * @return the live state, or {@link ProjectileFaultCode#DUPLICATE_ID} when the key is already
     *     live, or {@link ProjectileFaultCode#CAPACITY_EXCEEDED} when the registry is already at
     *     capacity (nothing is mutated in either refusal)
     */
    public ProjectileRegistryResult<ProjectileState> spawn(DimensionKey dimension, ProjectileState state) {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(state, "state");
        if (byId.containsKey(state.key())) {
            return ProjectileRegistryResult.unavailable(
                    ProjectileFault.of(ProjectileFaultCode.DUPLICATE_ID, state.key(), state.ownerShip()));
        }
        if (byId.size() >= capacity) {
            return ProjectileRegistryResult.unavailable(ProjectileFault.of(ProjectileFaultCode.CAPACITY_EXCEEDED));
        }
        byId.put(state.key(), state);
        dimensionByKey.put(state.key(), dimension);
        byDimension.computeIfAbsent(dimension, ignored -> new LinkedHashSet<>()).add(state.key());
        spatialOf(dimension).put(state.key(), state.position());
        byShip.computeIfAbsent(state.ownerShip(), ignored -> new LinkedHashSet<>()).add(state.key());
        return ProjectileRegistryResult.of(state);
    }

    /**
     * Looks up a projectile by identity.
     *
     * @param key the projectile
     * @return the live state, or {@link ProjectileFaultCode#PROJECTILE_UNKNOWN}
     */
    public ProjectileRegistryResult<ProjectileState> get(ProjectileKey key) {
        Objects.requireNonNull(key, "key");
        ProjectileState state = byId.get(key);
        if (state == null) {
            return ProjectileRegistryResult.unavailable(
                ProjectileFault.of(ProjectileFaultCode.PROJECTILE_UNKNOWN, key));
        }
        return ProjectileRegistryResult.of(state);
    }

    /**
     * Replaces the live state for {@code state.key()}, keeping the identity, spatial, dimension, and
     * owning-ship indexes in sync with whatever changed (position, owner, or dimension).
     *
     * @param dimension the dimension {@code state.position()} is expressed in
     * @param state the new live state
     * @return the updated state, or {@link ProjectileFaultCode#PROJECTILE_UNKNOWN} if the key is not
     *     live
     */
    public ProjectileRegistryResult<ProjectileState> update(DimensionKey dimension, ProjectileState state) {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(state, "state");
        ProjectileState before = byId.get(state.key());
        if (before == null) {
            return ProjectileRegistryResult.unavailable(
                    ProjectileFault.of(ProjectileFaultCode.PROJECTILE_UNKNOWN, state.key(), state.ownerShip()));
        }
        DimensionKey previousDimension = dimensionByKey.get(state.key());
        if (previousDimension != null && !previousDimension.equals(dimension)) {
            removeFromDimensionIndex(previousDimension, state.key());
        }
        byId.put(state.key(), state);
        dimensionByKey.put(state.key(), dimension);
        byDimension.computeIfAbsent(dimension, ignored -> new LinkedHashSet<>()).add(state.key());
        // ProjectileSpatialIndex.put relocates an already-indexed key rather than duplicating it, so
        // when the dimension is unchanged this alone moves the spatial entry to the new position.
        spatialOf(dimension).put(state.key(), state.position());
        if (!before.ownerShip().equals(state.ownerShip())) {
            removeFromShipIndex(before.ownerShip(), state.key());
            byShip.computeIfAbsent(state.ownerShip(), ignored -> new LinkedHashSet<>()).add(state.key());
        }
        return ProjectileRegistryResult.of(state);
    }

    /**
     * Drops a projectile's identity, spatial, dimension, and owning-ship entries. Unknown keys are a
     * no-op, not a throw.
     *
     * @param key the projectile
     */
    public void remove(ProjectileKey key) {
        Objects.requireNonNull(key, "key");
        ProjectileState state = byId.remove(key);
        if (state == null) {
            return;
        }
        DimensionKey dimension = dimensionByKey.remove(key);
        if (dimension != null) {
            removeFromDimensionIndex(dimension, key);
        }
        removeFromShipIndex(state.ownerShip(), key);
    }

    /**
     * Every live projectile in a dimension, in spawn order.
     *
     * @param dimension the dimension
     * @return matching states; empty when none are live there, never null
     */
    public List<ProjectileState> allInDimension(DimensionKey dimension) {
        Objects.requireNonNull(dimension, "dimension");
        LinkedHashSet<ProjectileKey> keys = byDimension.get(dimension);
        if (keys == null || keys.isEmpty()) {
            return List.of();
        }
        List<ProjectileState> states = new ArrayList<>(keys.size());
        for (ProjectileKey key : keys) {
            ProjectileState state = byId.get(key);
            if (state != null) {
                states.add(state);
            }
        }
        return List.copyOf(states);
    }

    /**
     * Live projectiles in a dimension within {@code radiusMetres} of {@code point}.
     *
     * <p>Delegates to that dimension's {@link ProjectileSpatialIndex#nearWorldPoint}, asking for one
     * more than the caller's {@code maxMatches}. If that many or more come back, more candidates
     * exist than the caller declared it could accept, and this method refuses with
     * {@link ProjectileFaultCode#REQUEST_TOO_LARGE} rather than silently returning a partial list.
     *
     * @param dimension the dimension to search
     * @param point the query centre
     * @param radiusMetres the inclusive radius
     * @param maxMatches the maximum number of results the caller will accept, at least one
     * @return the matching states, or {@link ProjectileFaultCode#REQUEST_TOO_LARGE}
     */
    public ProjectileRegistryResult<List<ProjectileState>> nearWorldPoint(
            DimensionKey dimension, WorldPoint point, double radiusMetres, int maxMatches) {
        Objects.requireNonNull(dimension, "dimension");
        Objects.requireNonNull(point, "point");
        if (maxMatches < 1) {
            throw new IllegalArgumentException("maxMatches must be at least 1, got " + maxMatches);
        }
        ProjectileSpatialIndex index = spatialByDimension.get(dimension);
        if (index == null) {
            return ProjectileRegistryResult.of(List.of());
        }
        int probeLimit = maxMatches > Integer.MAX_VALUE - 1 ? Integer.MAX_VALUE : maxMatches + 1;
        List<ProjectileKey> keys = index.nearWorldPoint(point, radiusMetres, probeLimit);
        if (keys.size() > maxMatches) {
            return ProjectileRegistryResult.unavailable(ProjectileFaultCode.REQUEST_TOO_LARGE);
        }
        List<ProjectileState> states = new ArrayList<>(keys.size());
        for (ProjectileKey key : keys) {
            ProjectileState state = byId.get(key);
            if (state != null) {
                states.add(state);
            }
        }
        return ProjectileRegistryResult.of(List.copyOf(states));
    }

    /**
     * Live projectiles owned by a ship, in spawn order.
     *
     * @param ship the owning ship
     * @return matching states; empty when the ship owns none live, never null
     */
    public List<ProjectileState> ownedByShip(ShipKey ship) {
        Objects.requireNonNull(ship, "ship");
        LinkedHashSet<ProjectileKey> keys = byShip.get(ship);
        if (keys == null || keys.isEmpty()) {
            return List.of();
        }
        List<ProjectileState> states = new ArrayList<>(keys.size());
        for (ProjectileKey key : keys) {
            ProjectileState state = byId.get(key);
            if (state != null) {
                states.add(state);
            }
        }
        return List.copyOf(states);
    }

    /**
     * The number of live projectiles across every dimension.
     *
     * @return the live count
     */
    public int size() {
        return byId.size();
    }

    private void removeFromDimensionIndex(DimensionKey dimension, ProjectileKey key) {
        LinkedHashSet<ProjectileKey> keys = byDimension.get(dimension);
        if (keys != null) {
            keys.remove(key);
            if (keys.isEmpty()) {
                byDimension.remove(dimension);
            }
        }
        ProjectileSpatialIndex index = spatialByDimension.get(dimension);
        if (index != null) {
            index.remove(key);
            if (index.size() == 0) {
                spatialByDimension.remove(dimension);
            }
        }
    }

    private void removeFromShipIndex(ShipKey ship, ProjectileKey key) {
        LinkedHashSet<ProjectileKey> keys = byShip.get(ship);
        if (keys != null) {
            keys.remove(key);
            if (keys.isEmpty()) {
                byShip.remove(ship);
            }
        }
    }

    private ProjectileSpatialIndex spatialOf(DimensionKey dimension) {
        return spatialByDimension.computeIfAbsent(dimension, ignored -> new ProjectileSpatialIndex());
    }
}
