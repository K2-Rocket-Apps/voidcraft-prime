package dev.voidcraft.domain.projectile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import dev.voidcraft.model.projectile.ProjectileKey;
import dev.voidcraft.model.space.WorldPoint;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ProjectileSpatialIndexTest {

    @Test
    @DisplayName("a radius query returns a point exactly at the radius and excludes one just past it")
    void radiusBoundaryIsInclusive() {
        ProjectileSpatialIndex index = new ProjectileSpatialIndex();
        ProjectileKey atRadius = new ProjectileKey(1L);
        ProjectileKey pastRadius = new ProjectileKey(2L);
        WorldPoint centre = new WorldPoint(0, 0, 0);
        index.put(atRadius, new WorldPoint(10, 0, 0));
        index.put(pastRadius, new WorldPoint(10.0001, 0, 0));

        List<ProjectileKey> found = index.nearWorldPoint(centre, 10.0, 10);

        assertEquals(List.of(atRadius), found);
    }

    @Test
    @DisplayName(
        "candidates in a neighbouring cube but within radius are found, and same-cube but out of radius are excluded")
    void trueDistanceOverridesCoarseCubeMembership() {
        ProjectileSpatialIndex index = new ProjectileSpatialIndex();
        // Just across a cube boundary (cube edge 32m) but close to the centre.
        ProjectileKey neighbouringCubeButClose = new ProjectileKey(1L);
        // Same cube as centre, but far enough away to be outside the radius.
        ProjectileKey sameCubeButFar = new ProjectileKey(2L);
        WorldPoint centre = new WorldPoint(31.5, 0, 0);
        index.put(neighbouringCubeButClose, new WorldPoint(32.5, 0, 0));
        index.put(sameCubeButFar, new WorldPoint(1.0, 0, 0));

        List<ProjectileKey> found = index.nearWorldPoint(centre, 2.0, 10);

        assertEquals(List.of(neighbouringCubeButClose), found);
    }

    @Test
    @DisplayName("moving a projectile updates the index so the old position no longer matches")
    void moveUpdatesTheIndex() {
        ProjectileSpatialIndex index = new ProjectileSpatialIndex();
        ProjectileKey key = new ProjectileKey(1L);
        index.put(key, new WorldPoint(0, 0, 0));
        index.put(key, new WorldPoint(500, 0, 0));

        assertTrue(index.nearWorldPoint(new WorldPoint(0, 0, 0), 5.0, 10).isEmpty());
        assertEquals(List.of(key), index.nearWorldPoint(new WorldPoint(500, 0, 0), 5.0, 10));
        assertEquals(1, index.size());

        index.remove(key);
        assertEquals(0, index.size());
    }

    @Test
    @DisplayName("removing an unknown key is silently ignored")
    void removeUnknownKeyIsIgnored() {
        ProjectileSpatialIndex index = new ProjectileSpatialIndex();
        index.remove(new ProjectileKey(99L));
        assertEquals(0, index.size());
    }

    @Test
    @DisplayName("results are capped at maxMatches even when more candidates exist within radius")
    void resultsAreCappedAtMaxMatches() {
        ProjectileSpatialIndex index = new ProjectileSpatialIndex();
        WorldPoint centre = new WorldPoint(0, 0, 0);
        for (int i = 1; i <= 5; i++) {
            index.put(new ProjectileKey(i), new WorldPoint(i, 0, 0));
        }

        List<ProjectileKey> found = index.nearWorldPoint(centre, 100.0, 3);

        assertEquals(3, found.size());
    }

    @Test
    @DisplayName("a seeded random layout matches a brute-force filter, so the index is not a scan of everything")
    void randomLayoutMatchesBruteForce() {
        Random random = new Random(11L);
        ProjectileSpatialIndex index = new ProjectileSpatialIndex();
        List<WorldPoint> points = new ArrayList<>();
        for (int i = 1; i <= 200; i++) {
            WorldPoint point = new WorldPoint(
                    random.nextInt(400) - 200, random.nextInt(100) - 50, random.nextInt(400) - 200);
            points.add(point);
            index.put(new ProjectileKey(i), point);
        }
        WorldPoint centre = new WorldPoint(0, 0, 0);
        double radius = 50.0;
        Set<ProjectileKey> indexed = new HashSet<>(index.nearWorldPoint(centre, radius, 1000));
        Set<ProjectileKey> brute = new HashSet<>();
        for (int i = 0; i < points.size(); i++) {
            if (points.get(i).distanceTo(centre) <= radius) {
                brute.add(new ProjectileKey(i + 1L));
            }
        }
        assertEquals(brute, indexed);
        assertTrue(indexed.size() < 200);
    }
}
